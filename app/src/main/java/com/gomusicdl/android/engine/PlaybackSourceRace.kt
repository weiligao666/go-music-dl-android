package com.gomusicdl.android.engine

import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.ResolvedStream
import com.gomusicdl.android.model.Song
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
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
private const val START_BUDGET_MS = 8_000L
private const val HEAD_START_MS = 650L
private const val CANDIDATE_BUDGET_MS = 3_400L
private const val UPGRADE_WINDOW_MS = 1_800L
private const val HIGH_QUALITY_GRACE_MS = 450L

// Some synchronous providers ignore interrupts. Bound outstanding calls and keep slow
// speculative lookups off the threads needed by the next primary or an active recovery.
internal enum class PlaybackLane(private val workers: Int) {
    PRIMARY(2), CANDIDATE(PARALLELISM), RECOVERY(PARALLELISM), LYRIC_TIMING(2);

    private val pool by lazy {
        ThreadPoolExecutor(
            workers, workers, 30L, TimeUnit.SECONDS, ArrayBlockingQueue(workers),
            { job -> Thread(job, "playback-$name").apply { isDaemon = true } },
        ).apply { allowCoreThreadTimeOut(true) }
    }

    suspend fun <T> call(block: () -> T): T = suspendCancellableCoroutine { result ->
        val task = FutureTask<Unit> { result.resumeWith(runCatching(block)) }
        result.invokeOnCancellation {
            task.cancel(true)
            pool.remove(task)
        }
        try {
            if (result.isActive) pool.execute(task)
            if (task.isCancelled) pool.remove(task)
        } catch (busy: RejectedExecutionException) {
            result.resumeWith(Result.failure(busy))
        }
    }
}

private data class StartResult(
    val match: Pair<Song, ResolvedStream>?,
    val original: Boolean = false,
    val finished: Boolean = true,
)

/** First playback and preloading only. A preview is never a reason to stop looking. */
internal suspend fun racePlaybackStart(
    sources: List<MusicSource>,
    quality: AudioQuality,
    hedgeSlowPrimary: Boolean,
    retryQuality: Boolean = false,
    primary: suspend () -> Pair<Song, ResolvedStream>?,
    keepOriginal: (ResolvedStream) -> Boolean,
    lookup: suspend (MusicSource, report: (Pair<Song, ResolvedStream>) -> Unit) -> Unit,
): Pair<Song, ResolvedStream>? = coroutineScope {
    if (sources.isEmpty()) return@coroutineScope primary()
    val results = Channel<StartResult>(Channel.UNLIMITED)
    val jobs = mutableListOf<Job>()
    val pending = sources.iterator()
    var primaryPending = true
    var running = 0
    var best: Pair<Song, ResolvedStream>? = null
    var preview: Pair<Song, ResolvedStream>? = null
    var score = -1
    val desired = MusicAggregator.minimumDesiredBitrateKbps(quality)

    fun fillSlots() {
        while (running < PARALLELISM && pending.hasNext()) {
            val source = pending.next()
            running++
            jobs += launch {
                try {
                    withTimeoutOrNull(CANDIDATE_BUDGET_MS) {
                        lookup(source) { results.trySend(StartResult(it, finished = false)) }
                    }
                } finally {
                    results.trySend(StartResult(null))
                }
            }
        }
    }

    suspend fun receive() {
        val result = results.receive()
        if (result.original) primaryPending = false else if (result.finished) running--
        val pair = result.match ?: return
        val stream = pair.second
        if (stream.isPreview) {
            if (result.original) preview = pair
            return
        }
        val rank = MusicAggregator.streamQualityScore(stream)
        if (rank > score || (result.original && rank == score)) {
            best = pair
            score = rank
        }
        if (result.original && keepOriginal(stream)) {
            best = pair
            score = Int.MAX_VALUE
        }
    }

    suspend fun compareUntil(target: Int) {
        while (score < target) {
            fillSlots()
            if (!primaryPending && running == 0) break
            receive()
        }
    }

    // Keep all workers outside the timeout scope: that scope would otherwise wait for a
    // slow primary to finish even after an alternate won. Always cancel the losers below.
    jobs += launch {
        var original: Pair<Song, ResolvedStream>? = null
        try {
            original = primary()
        } finally {
            results.trySend(StartResult(original, original = true))
        }
    }
    val headStart = if (hedgeSlowPrimary) launch {
        delay(HEAD_START_MS)
        results.trySend(StartResult(null, finished = false))
    } else null
    try {
        withTimeoutOrNull(START_BUDGET_MS) {
            receive()
            headStart?.cancel()
            if (score >= desired) return@withTimeoutOrNull
            compareUntil(0)
            if (best == null || score >= desired) return@withTimeoutOrNull
            if (retryQuality) {
                // On an explicit retry the user is asking for a better result, not a fast start.
                withTimeoutOrNull(CANDIDATE_BUDGET_MS) { compareUntil(desired) }
            } else {
                val threshold = if (quality == AudioQuality.AUTO) 300 else desired
                withTimeoutOrNull(UPGRADE_WINDOW_MS) { compareUntil(threshold) }
                if (score in threshold until desired) {
                    withTimeoutOrNull(HIGH_QUALITY_GRACE_MS) { compareUntil(desired) }
                }
            }
        }
    } finally {
        headStart?.cancel()
        jobs.forEach { it.cancel() }
        results.close()
    }
    best ?: preview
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
    val jobs = mutableListOf<Job>()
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
