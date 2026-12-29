package com.gomusicdl.android.data

import com.gomusicdl.android.model.Song
import java.util.Locale

/** Build the searchable text once per scan, only if the user searches. Keep original queue order. */
internal class LocalAudioSearch(private val songs: List<Song>) {
    private val spaces = Regex("""[\s\p{Z}]+""")
    private val texts by lazy {
        songs.map { song ->
            val file = song.extra["display_name"].orEmpty().ifBlank {
                song.extra["file_path"].orEmpty().substringAfterLast('/')
            }
            "${song.name}\n${song.artist}\n${song.album}\n$file".lowercase(Locale.ROOT)
        }
    }

    fun filter(query: String): List<Song> {
        val words = query.lowercase(Locale.ROOT).split(spaces).filter { it.isNotBlank() }
        if (words.isEmpty()) return songs
        return songs.filterIndexed { index, _ -> words.all { word -> texts[index].contains(word) } }
    }
}

/** Resolve destructive actions against the displayed rows, even during a rescan or a query change. */
internal fun selectedLocalAudio(visible: List<Song>, keys: Set<String>): List<Song> =
    if (keys.isEmpty()) emptyList() else visible.filter { it.uniqueKey in keys }
