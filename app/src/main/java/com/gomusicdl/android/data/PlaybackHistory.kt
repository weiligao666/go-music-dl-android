package com.gomusicdl.android.data

import com.gomusicdl.android.model.Song

// Stored in the existing song JSON for SQLite and backups. Ordinary song metadata stays untouched.
private const val PLAYED_AT = "go_recent_played_at_ms"
private const val LEGACY_RANK = "go_recent_legacy_rank"

internal fun Song.withPlayedAt(timeMs: Long): Song =
    copy(extra = (extra - LEGACY_RANK) + (PLAYED_AT to timeMs.toString()))

/** Legacy backups only have list order. Store that rank so a repeated merge stays stable at the cap. */
internal fun mergePlaybackHistory(
    local: List<Song>,
    incoming: List<Song>,
    nowMs: Long = System.currentTimeMillis(),
): List<Song> {
    if (incoming.isEmpty()) return local
    fun Song.time() = extra[PLAYED_AT]?.toLongOrNull()?.takeIf { it in 1..nowMs } ?: 0L
    fun Song.rank() = extra[LEGACY_RANK]?.toIntOrNull()?.takeIf { it in 0..99 }
    val merged = linkedMapOf<String, Song>()
    for (list in listOf(local, incoming)) {
        list.forEachIndexed { index, song ->
            val known = merged[song.uniqueKey]
            val time = maxOf(song.time(), known?.time() ?: 0L)
            // Never substitute an incoming device's URI for a known local song.
            val base = known ?: song
            merged[song.uniqueKey] = when {
                time > 0 -> base.withPlayedAt(time)
                known != null -> known
                else -> song.copy(extra = (song.extra - PLAYED_AT) +
                    (LEGACY_RANK to (song.rank() ?: index).toString()))
            }
        }
    }
    return merged.values.sortedWith(compareByDescending<Song> { it.time() }.thenBy { it.rank() ?: 0 }).take(100)
}
