package com.gomusicdl.android.engine

import com.gomusicdl.android.model.MusicSource

/** A real, non-overlapping span of active playback. No URLs, credentials or manually entered totals. */
data class PlatformListenEvent(
    val eventId: String,
    val source: MusicSource,
    val songId: String,
    val elapsedMs: Long,
)

/**
 * An official SDK adapter must bind to one account, check consent again on submission
 * and return the event id only after an affirmative provider acknowledgement.
 */
fun interface PlatformListenWriter {
    suspend fun submit(event: PlatformListenEvent): String?
}
