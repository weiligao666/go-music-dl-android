package com.gomusicdl.android.engine

import com.gomusicdl.android.data.DiagnosticLogger
import com.gomusicdl.android.model.MusicSource

enum class CircuitState {
    CLOSED,
    OPEN,
    HALF_OPEN,
}

data class SourceHealthSnapshot(
    val source: MusicSource,
    val state: CircuitState,
    val consecutiveFailures: Int,
    val openRemainingMs: Long,
    val emaLatencyMs: Long,
    val lastError: String,
)

/**
 * Sliding-window Circuit Breaker (`CLOSED -> OPEN -> HALF_OPEN`) with exponential cooldown
 * and EMA latency tracking for the 12 third-party music providers.
 *
 * - Prevents dead, rate-limited, or timed-out upstream platforms from stalling aggregate
 *   multi-source search and automatic cross-source playback fallback.
 * - Direct single-source user actions (`isExplicitSingleSource = true`) are still allowed through
 *   as live recovery probes so explicit user clicks are never permanently blocked.
 */
class SourceCircuitBreaker(
    private val failureThreshold: Int = DEFAULT_FAILURE_THRESHOLD,
    private val failureWindowMs: Long = DEFAULT_FAILURE_WINDOW_MS,
    private val baseCooldownMs: Long = DEFAULT_BASE_COOLDOWN_MS,
    private val maxCooldownMs: Long = DEFAULT_MAX_COOLDOWN_MS,
    private val slowLatencyThresholdMs: Long = DEFAULT_SLOW_LATENCY_MS,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {

    private class Entry {
        var state: CircuitState = CircuitState.CLOSED
        var consecutiveFailures: Int = 0
        var tripCount: Int = 0
        var lastFailureAtMs: Long = 0L
        var openUntilMs: Long = 0L
        var halfOpenProbeActive: Boolean = false
        var emaLatencyMs: Long = 0L
        var lastError: String = ""
    }

    private val lock = Any()
    private val entries = HashMap<MusicSource, Entry>()

    private fun entryLocked(source: MusicSource): Entry {
        return entries.getOrPut(source) { Entry() }
    }

    fun allowRequest(source: MusicSource, isExplicitSingleSource: Boolean = false): Boolean {
        if (source == MusicSource.LOCAL || source == MusicSource.PODCAST) return true
        val now = clockMs()
        synchronized(lock) {
            val e = entryLocked(source)
            return when (e.state) {
                CircuitState.CLOSED -> true
                CircuitState.OPEN -> {
                    if (now >= e.openUntilMs) {
                        e.state = CircuitState.HALF_OPEN
                        e.halfOpenProbeActive = true
                        true
                    } else {
                        isExplicitSingleSource
                    }
                }
                CircuitState.HALF_OPEN -> {
                    if (!e.halfOpenProbeActive) {
                        e.halfOpenProbeActive = true
                        true
                    } else {
                        isExplicitSingleSource
                    }
                }
            }
        }
    }

    fun onRequestCancelled(source: MusicSource) {
        synchronized(lock) {
            entries[source]?.halfOpenProbeActive = false
        }
    }

    fun recordSuccess(source: MusicSource, latencyMs: Long) {
        if (source == MusicSource.LOCAL || source == MusicSource.PODCAST) return
        val safeLatency = latencyMs.coerceAtLeast(1L)
        var recoveredFrom: CircuitState? = null
        synchronized(lock) {
            val e = entryLocked(source)
            if (e.state != CircuitState.CLOSED) {
                recoveredFrom = e.state
            }
            e.emaLatencyMs = if (e.emaLatencyMs <= 0L) {
                safeLatency
            } else {
                (e.emaLatencyMs * 7L + safeLatency * 3L) / 10L
            }
            e.state = CircuitState.CLOSED
            e.consecutiveFailures = 0
            e.tripCount = 0
            e.openUntilMs = 0L
            e.halfOpenProbeActive = false
            e.lastError = ""
        }
        if (recoveredFrom != null) {
            DiagnosticLogger.info(
                "CircuitBreaker",
                "Source [${source.id}] recovered ($recoveredFrom -> CLOSED, latency=${safeLatency}ms)",
            )
        }
    }

    fun recordFailure(source: MusicSource, reason: String) {
        if (source == MusicSource.LOCAL || source == MusicSource.PODCAST) return
        val now = clockMs()
        val cleanReason = reason.trim().ifBlank { "unknown error" }.take(160)
        var trippedCooldownMs: Long? = null
        var failureCountAfter = 0

        synchronized(lock) {
            val e = entryLocked(source)
            if (e.state == CircuitState.CLOSED &&
                e.lastFailureAtMs > 0L &&
                now - e.lastFailureAtMs > failureWindowMs
            ) {
                e.consecutiveFailures = 0
            }
            e.lastFailureAtMs = now
            e.consecutiveFailures++
            e.lastError = cleanReason
            e.halfOpenProbeActive = false
            failureCountAfter = e.consecutiveFailures

            val shouldTrip = e.state == CircuitState.HALF_OPEN || e.consecutiveFailures >= failureThreshold
            if (shouldTrip) {
                e.tripCount = (e.tripCount + 1).coerceAtMost(4)
                val shift = (e.tripCount - 1).coerceIn(0, 3)
                val cooldown = (baseCooldownMs shl shift).coerceAtMost(maxCooldownMs)
                e.state = CircuitState.OPEN
                e.openUntilMs = now + cooldown
                trippedCooldownMs = cooldown
            }
        }

        if (trippedCooldownMs != null) {
            DiagnosticLogger.warn(
                "CircuitBreaker",
                "Source [${source.id}] tripped -> OPEN for ${trippedCooldownMs!! / 1000}s " +
                    "(failures=$failureCountAfter): $cleanReason",
            )
        }
    }

    /**
     * Orders candidate sources so healthy fast providers are tried before degraded/half-open/open ones,
     * while preserving original relative preference order within each health tier.
     */
    fun rankSources(candidates: List<MusicSource>): List<MusicSource> {
        if (candidates.size <= 1) return candidates
        val now = clockMs()
        return synchronized(lock) {
            candidates.withIndex()
                .sortedWith(
                    compareBy<IndexedValue<MusicSource>> { (_, src) ->
                        val e = entries[src]
                        when {
                            e == null -> 0
                            e.state == CircuitState.CLOSED && (e.emaLatencyMs <= 0L || e.emaLatencyMs < slowLatencyThresholdMs) -> 0
                            e.state == CircuitState.CLOSED -> 1
                            e.state == CircuitState.HALF_OPEN || (e.state == CircuitState.OPEN && now >= e.openUntilMs) -> 2
                            else -> 3
                        }
                    }.thenBy { it.index }
                )
                .map { it.value }
        }
    }

    fun snapshot(source: MusicSource): SourceHealthSnapshot {
        val now = clockMs()
        return synchronized(lock) {
            val e = entries[source]
            if (e == null) {
                SourceHealthSnapshot(
                    source = source,
                    state = CircuitState.CLOSED,
                    consecutiveFailures = 0,
                    openRemainingMs = 0L,
                    emaLatencyMs = 0L,
                    lastError = "",
                )
            } else {
                val effectiveState = if (e.state == CircuitState.OPEN && now >= e.openUntilMs) {
                    CircuitState.HALF_OPEN
                } else {
                    e.state
                }
                val rem = if (effectiveState == CircuitState.OPEN) {
                    (e.openUntilMs - now).coerceAtLeast(0L)
                } else {
                    0L
                }
                SourceHealthSnapshot(
                    source = source,
                    state = effectiveState,
                    consecutiveFailures = e.consecutiveFailures,
                    openRemainingMs = rem,
                    emaLatencyMs = e.emaLatencyMs,
                    lastError = e.lastError,
                )
            }
        }
    }

    fun snapshotAll(): List<SourceHealthSnapshot> {
        return MusicSource.searchableSources.map { snapshot(it) }
    }

    fun reset(source: MusicSource) {
        synchronized(lock) {
            entries.remove(source)
        }
    }

    fun resetAll() {
        synchronized(lock) {
            entries.clear()
        }
    }

    companion object {
        const val DEFAULT_FAILURE_THRESHOLD = 3
        const val DEFAULT_FAILURE_WINDOW_MS = 120_000L
        const val DEFAULT_BASE_COOLDOWN_MS = 45_000L
        const val DEFAULT_MAX_COOLDOWN_MS = 180_000L
        const val DEFAULT_SLOW_LATENCY_MS = 3_500L
    }
}
