package com.gomusicdl.android.player

import com.gomusicdl.android.engine.LyricParser
import com.gomusicdl.android.engine.MusicAggregator.Companion.needsWordTimings
import com.gomusicdl.android.engine.WordTimingEstimator
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.ParsedLyrics
import com.gomusicdl.android.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

/** Playback-only. Never store generated clocks in the LRC or feed them back as a timing donor. */
internal class PlaybackWordTimings(
    private val enabled: Flow<Boolean>,
    private val durationMs: () -> Long,
    private val match: suspend (Song, ParsedLyrics) -> ParsedLyrics,
) {
    suspend fun enrich(song: Song, primary: ParsedLyrics, online: Boolean, publish: (ParsedLyrics) -> Unit) {
        if (song.source == MusicSource.PODCAST.id || !primary.needsWordTimings()) return
        var estimated: ParsedLyrics? = null
        var finished = false
        enabled.distinctUntilChanged().collectLatest { active ->
            if (!active || finished) return@collectLatest
            // Start sweeping immediately even offline or while another platform is slow.
            if (estimated == null) {
                val duration = durationMs().takeIf { it > 0L } ?: song.duration * 1_000L
                val preview = withContext(Dispatchers.Default) {
                    primary.copy(lines = primary.lines.mapIndexed { index, line ->
                        ensureActive()
                        if (line.words.isNotEmpty() || !LyricParser.isMusicText(line.text)) return@mapIndexed line
                        val next = primary.lines.getOrNull(index + 1)?.startMs
                        val words = WordTimingEstimator.estimate(line, next, duration)
                        if (words.isEmpty()) line else line.copy(words = words, simulated = true)
                    })
                }
                estimated = preview
                if (preview != primary) publish(preview)
            }
            if (online) {
                // Search against the untouched original, not the provisional simulated track.
                val result = try {
                    match(song, primary)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    primary
                }
                currentCoroutineContext().ensureActive()
                if (result != primary) publish(result.withMissingClocksFrom(checkNotNull(estimated)))
            }
            finished = true
        }
    }
}

/** Translation and timing can complete in either order. The receiver owns all text and metadata. */
internal fun ParsedLyrics.withMissingClocksFrom(timing: ParsedLyrics): ParsedLyrics {
    if (!isTimed || lines.size != timing.lines.size) return this
    return copy(lines = lines.mapIndexed { index, line ->
        val clock = timing.lines[index]
        if (line.words.isNotEmpty() || clock.words.isEmpty() || line.startMs != clock.startMs ||
            line.endMs != clock.endMs || line.text != clock.text
        ) line else line.copy(words = clock.words, simulated = clock.simulated, wordTimingSource = clock.wordTimingSource)
    })
}
