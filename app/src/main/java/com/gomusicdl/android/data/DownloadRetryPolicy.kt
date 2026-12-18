package com.gomusicdl.android.data

import com.gomusicdl.android.player.NetworkTransport
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

enum class DownloadFailureAction {
    WAIT_NETWORK,
    RETRY_WITH_REFRESH,
    RETRY_SAME_URL,
    FAIL_PERMANENT,
}

enum class RangeResumeMode {
    APPEND,
    OVERWRITE_FROM_ZERO,
    INVALID_TRUNCATED,
}

data class ContentRangeInfo(
    val start: Long,
    val end: Long,
    val total: Long?,
)

data class RangeResumeDecision(
    val mode: RangeResumeMode,
    val expectedTotalBytes: Long,
)

/**
 * Pure retry, network-gating, and HTTP Range resume validation policy for [DownloadManager].
 */
object DownloadRetryPolicy {

    const val MAX_TRANSIENT_RETRIES = 3

    private val CONTENT_RANGE_REGEX = Regex("""^bytes\s+(\d+)-(\d+)/(\d+|\*)$""", RegexOption.IGNORE_CASE)

    fun retryDelayMs(attempt: Int): Long = when (attempt.coerceAtLeast(0)) {
        0 -> 1_200L
        1 -> 3_000L
        2 -> 6_000L
        else -> 10_000L
    }

    fun canDownloadOnTransport(transport: NetworkTransport, wifiOnly: Boolean): Boolean = when (transport) {
        NetworkTransport.OFFLINE -> false
        NetworkTransport.CELLULAR -> !wifiOnly
        NetworkTransport.WIFI, NetworkTransport.OTHER -> true
    }

    fun waitingNetworkMessage(transport: NetworkTransport, wifiOnly: Boolean): String = when {
        transport == NetworkTransport.OFFLINE -> "当前无网络，恢复联网后将自动续传"
        wifiOnly && transport == NetworkTransport.CELLULAR -> "已开启「仅 Wi-Fi 下载」，连接 Wi-Fi 后将自动续传"
        else -> "等待网络恢复后自动续传"
    }

    fun classifyHttpStatus(code: Int, hasPartialFile: Boolean): DownloadFailureAction = when {
        code == 401 || code == 403 || code == 410 -> DownloadFailureAction.RETRY_WITH_REFRESH
        code == 416 -> if (hasPartialFile) DownloadFailureAction.RETRY_WITH_REFRESH else DownloadFailureAction.FAIL_PERMANENT
        code == 408 || code == 429 || code in 500..599 -> DownloadFailureAction.RETRY_SAME_URL
        else -> DownloadFailureAction.FAIL_PERMANENT
    }

    fun classifyException(
        error: Throwable,
        transport: NetworkTransport,
        wifiOnly: Boolean,
    ): DownloadFailureAction {
        if (!canDownloadOnTransport(transport, wifiOnly)) {
            return DownloadFailureAction.WAIT_NETWORK
        }
        return when (error) {
            is SocketTimeoutException,
            is ConnectException,
            is UnknownHostException,
            is InterruptedIOException,
            is EOFException,
            is SocketException,
            is IOException -> DownloadFailureAction.RETRY_SAME_URL
            else -> DownloadFailureAction.FAIL_PERMANENT
        }
    }

    fun parseContentRange(header: String?): ContentRangeInfo? {
        val trimmed = header?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val match = CONTENT_RANGE_REGEX.matchEntire(trimmed) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        val totalRaw = match.groupValues[3]
        val total = if (totalRaw == "*") null else totalRaw.toLongOrNull() ?: return null
        if (start < 0L || end < start) return null
        if (total != null && end >= total) return null
        return ContentRangeInfo(start = start, end = end, total = total)
    }

    fun validateRangeResponse(
        statusCode: Int,
        expectedStart: Long,
        contentRangeHeader: String?,
        contentLength: Long,
    ): RangeResumeDecision {
        val safeStart = expectedStart.coerceAtLeast(0L)
        if (safeStart > 0L) {
            return when (statusCode) {
                206 -> {
                    val range = parseContentRange(contentRangeHeader)
                    if (range == null || range.start != safeStart) {
                        RangeResumeDecision(RangeResumeMode.INVALID_TRUNCATED, -1L)
                    } else {
                        val expectedTotal = range.total
                            ?: if (contentLength > 0L) safeStart + contentLength else -1L
                        RangeResumeDecision(RangeResumeMode.APPEND, expectedTotal)
                    }
                }
                200 -> RangeResumeDecision(
                    mode = RangeResumeMode.OVERWRITE_FROM_ZERO,
                    expectedTotalBytes = contentLength,
                )
                else -> RangeResumeDecision(RangeResumeMode.INVALID_TRUNCATED, -1L)
            }
        }
        return if (statusCode in 200..299) {
            RangeResumeDecision(
                mode = RangeResumeMode.OVERWRITE_FROM_ZERO,
                expectedTotalBytes = contentLength,
            )
        } else {
            RangeResumeDecision(RangeResumeMode.INVALID_TRUNCATED, -1L)
        }
    }

    fun isDownloadComplete(bytesOnDisk: Long, expectedTotalBytes: Long): Boolean {
        if (bytesOnDisk <= 0L) return false
        return if (expectedTotalBytes > 0L) bytesOnDisk >= expectedTotalBytes else true
    }
}
