package com.gomusicdl.android.player

import com.gomusicdl.android.data.LocalAudioMatch
import com.gomusicdl.android.engine.BilingualLyricTranslator
import com.gomusicdl.android.engine.LyricParser
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.ParsedLyrics
import com.gomusicdl.android.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** The queue owns manual choices and offsets. The resolved recording owns the timeline. */
internal data class PlaybackLyricSource(
    val ownerKey: String,
    val actualSong: Song,
    val localMatch: LocalAudioMatch? = null,
)

/** Called on the player scope. Only the most recent job may publish either stage. */
internal class PlaybackLyricLoader(
    private val scope: CoroutineScope,
    private val readLocal: suspend (Song, LocalAudioMatch?) -> ParsedLyrics?,
    private val fetch: suspend (Song) -> ParsedLyrics,
    private val fetchExact: suspend (Song) -> ParsedLyrics,
    private val translate: suspend (ParsedLyrics, String) -> ParsedLyrics = { lyrics, key ->
        BilingualLyricTranslator.ensureChineseTranslation(lyrics, cacheId = key)
    },
    private val readImported: suspend (String) -> ParsedLyrics? = { null },
    private val timings: PlaybackWordTimings? = null,
) {
    private var job: Job? = null
    private var timingJob: Job? = null
    var source: PlaybackLyricSource? = null
        private set
    val isLoading: Boolean get() = job?.isActive == true

    fun cancel(keepSource: Boolean = false) {
        job?.cancel()
        job = null
        timingJob?.cancel()
        timingJob = null
        if (!keepSource) source = null
    }

    // The background timing search must not keep the lyric loading spinner alive.
    private fun addTimings(song: Song, lyrics: ParsedLyrics, online: Boolean, publish: (ParsedLyrics) -> Unit) {
        val timing = timings ?: return
        timingJob = scope.launch { timing.enrich(song, lyrics, online, publish) }
    }

    fun showManual(song: Song, lyrics: ParsedLyrics, publish: (ParsedLyrics) -> Unit) {
        cancel(keepSource = true)
        val display = lyrics.pairTranslationsForDisplay()
        publish(display)
        addTimings(song, display, online = false, publish)
    }

    fun load(
        target: PlaybackLyricSource,
        manual: Song?,
        online: Boolean,
        delayMs: Long = 0,
        publish: (lyrics: ParsedLyrics, translating: Boolean) -> Unit,
    ) {
        cancel()
        source = target
        job = scope.launch {
            if (delayMs > 0) delay(delayMs)
            val imported = readImported(target.ownerKey)
            ensureActive()
            if (imported != null && !imported.isEmpty) {
                val display = imported.pairTranslationsForDisplay()
                publish(display, false)
                addTimings(target.actualSong, display, online = false) { publish(it, false) }
                return@launch
            }
            val actual = target.actualSong
            val selected = if (manual != null && online) fetchExact(manual).takeUnless { it.isEmpty } else null
            ensureActive()
            val local = if (selected == null && (target.localMatch != null || actual.isLocal)) {
                readLocal(actual, target.localMatch)?.takeUnless { it.isEmpty }
            } else null
            ensureActive()
            val parsed = selected ?: local ?: if (online) {
                val found = fetch(actual)
                // Apple's preview URL has no song-relative start. Don't sync an entire
                // recording's timeline to an arbitrary excerpt; user imports still win.
                if (actual.source == MusicSource.APPLE.id && target.localMatch == null) {
                    LyricParser.withoutTimeline(found)
                } else found
            } else ParsedLyrics()
            // A provider or translator can return after cancellation, even for the same queue key.
            ensureActive()
            val primary = parsed.pairTranslationsForDisplay()
            var translating = online && BilingualLyricTranslator.needsChineseTranslation(primary.lines)
            var display = primary
            var clocks: ParsedLyrics? = null
            publish(primary, translating)
            addTimings(actual, primary, online && selected == null && local == null) { result ->
                clocks = result
                publish(display.withMissingClocksFrom(result), translating)
            }
            if (translating) {
                val cacheId = if (selected != null) checkNotNull(manual).uniqueKey else actual.uniqueKey
                val translated = translate(primary, cacheId)
                ensureActive()
                display = translated
                translating = false
                publish(clocks?.let { translated.withMissingClocksFrom(it) } ?: translated, false)
            }
        }
    }
}
