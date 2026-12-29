package com.gomusicdl.android.player

import com.gomusicdl.android.engine.MusicAggregator
import com.gomusicdl.android.engine.PlatformListenEvent
import com.gomusicdl.android.engine.PlatformListenWriter
import com.gomusicdl.android.model.ListeningSessionClock
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.Song
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** Main-thread playback callbacks only. Never infer listened time from seeks or a queue entry. */
internal class PlaybackListeningTracker(
    private val aggregator: MusicAggregator,
    private val dispatch: (Submission) -> Unit,
) {
    private val local = ListeningSessionClock()
    private var source: MusicSource? = null
    val boundSourceId: String? get() = source?.id
    private var songId = ""
    private var version = -1L
    private var writer: PlatformListenWriter? = null
    private var lastTickMs = -1L
    private var elapsedMs = 0L

    /** Called after closing the previous span, including on gapless transitions. */
    fun bind(song: Song, offline: Boolean, preview: Boolean) {
        val actual = if (offline || song.isLocal) MusicSource.LOCAL else MusicSource.fromId(song.source)
        source = actual
        songId = song.id
        version = actual?.let(aggregator::accountVersionFor) ?: -1L
        writer = if (actual != null && actual != MusicSource.LOCAL && actual in aggregator.accountSources &&
            !preview && song.id.isNotBlank()
        ) runCatching { aggregator.providerFor(actual)?.authorizedListenWriter() }.getOrNull() else null
        lastTickMs = -1L
        elapsedMs = 0L
    }

    fun tick(playing: Boolean, nowMs: Long, fallbackSource: String?): Pair<String, Long>? {
        val actual = source
        val delta = local.onState(playing, actual?.id ?: fallbackSource, nowMs)
        val activeWriter = writer ?: return delta
        if (actual == null || version != aggregator.accountVersionFor(actual)) {
            writer = null
            return delta
        }
        if (lastTickMs >= 0) elapsedMs += (nowMs - lastTickMs).coerceIn(0L, 30_000L)
        lastTickMs = if (playing) nowMs else -1L
        if (!playing && elapsedMs > 0L) {
            val event = PlatformListenEvent(UUID.randomUUID().toString(), actual, songId, elapsedMs)
            elapsedMs = 0L
            dispatch(Submission(event, activeWriter, version))
        }
        return delta
    }

    internal class Submission(
        val event: PlatformListenEvent,
        private val writer: PlatformListenWriter,
        private val version: Long,
    ) {
        suspend fun send(aggregator: MusicAggregator): Boolean {
            if (version != aggregator.accountVersionFor(event.source)) return false
            return try {
                val ack = withTimeoutOrNull(8_000L) { writer.submit(event) }
                version == aggregator.accountVersionFor(event.source) && ack == event.eventId
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
        }
    }
}
