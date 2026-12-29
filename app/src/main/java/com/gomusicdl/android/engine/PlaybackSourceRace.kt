package com.gomusicdl.android.engine

import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.ResolvedStream
import com.gomusicdl.android.model.Song
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

private const val PARALLELISM = 3

// A provider can be stuck in a blocking read even after cancellation. Don't let one such
// socket delay the winner or let repeated song changes create unbounded background work.
private val recoveryPool by lazy {
    ThreadPoolExecutor(
        PARALLELISM, PARALLELISM, 30L, TimeUnit.SECONDS, ArrayBlockingQueue(PARALLELISM),
        { job -> Thread(job, "playback-recovery").apply { isDaemon = true } },
    ).apply { allowCoreThreadTimeOut(true) }
}

internal suspend fun <T> runRecoveryCall(block: () -> T): T = suspendCancellableCoroutine { result ->
    val task = FutureTask<Unit> { result.resumeWith(runCatching(block)) }
    result.invokeOnCancellation {
        task.cancel(true)
        recoveryPool.remove(task)
    }
    try {
        if (result.isActive) recoveryPool.execute(task)
        if (task.isCancelled) recoveryPool.remove(task)
    } catch (busy: RejectedExecutionException) {
        result.resumeWith(Result.failure(busy))
    }
}

internal fun ResolvedStream.usableReplacement(failedUrls: Set<String>): Boolean {
    if (isPreview || encryptedMode.isNotEmpty()) return false
    val location = url.toHttpUrlOrNull()?.newBuilder()?.fragment(null)?.build() ?: return false
    return failedUrls.none { it.toHttpUrlOrNull()?.newBuilder()?.fragment(null)?.build() == location }
}

/** Fill vacant slots immediately. Prefer a timely full-length match over a slow quality upgrade. */
internal suspend fun raceRecoverySources(
    sources: List<MusicSource>,
    quality: AudioQuality,
    resolve: suspend (MusicSource) -> Pair<Song, ResolvedStream>?,
): Pair<Song, ResolvedStream>? = coroutineScope {
    val pending = sources.iterator()
    val results = Channel<Pair<Song, ResolvedStream>?>(PARALLELISM)
    val jobs = mutableListOf<kotlinx.coroutines.Job>()
    var active = 0
    fun fillSlots() {
        while (active < PARALLELISM && pending.hasNext()) {
            val source = pending.next()
            active++
            jobs += launch {
                val candidate = withTimeoutOrNull(3_000L) { resolve(source) }
                results.send(candidate)
            }
        }
    }
    val desired = MusicAggregator.minimumDesiredBitrateKbps(quality)
    var best: Pair<Song, ResolvedStream>? = null
    var score = -1
    suspend fun awaitResult() {
        val candidate = results.receive()
        active--
        if (candidate != null) {
            val candidateScore = MusicAggregator.streamQualityScore(candidate.second)
            if (candidateScore > score) {
                best = candidate
                score = candidateScore
            }
        }
    }
    try {
        withTimeoutOrNull(6_000L) {
            fillSlots()
            while (best == null && active > 0) {
                awaitResult()
                if (best == null) fillSlots()
            }
            // Only compare responses already in flight; don't issue more requests for a small gain.
            withTimeoutOrNull(350L) {
                while (active > 0 && score < desired) awaitResult()
            }
        }
    } finally {
        jobs.forEach { it.cancel() }
    }
    best
}
