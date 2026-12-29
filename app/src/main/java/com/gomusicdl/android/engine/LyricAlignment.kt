package com.gomusicdl.android.engine

import com.gomusicdl.android.model.LyricLine
import java.text.Normalizer
import java.util.TreeMap
import kotlin.math.abs

/** All inputs are in playback order. Only compare nearby cues; never zip tracks by row number. */
internal object LyricAlignment {
    const val CAPTION_WINDOW = 900L
    private const val TEXT_WINDOW = 2_500L

    private class Match(val main: Int, val other: Int, val score: Long, val previous: Match?)

    /**
     * Highest scoring chain of strictly increasing pairs. The frontier keeps only the best
     * chain up to each secondary index, not an entire song-length squared matrix. Scanning
     * candidates backwards prevents one main line from extending a match made on itself.
     */
    private inline fun align(
        main: List<LyricLine>, other: List<LyricLine>, window: Long,
        weight: (Int, Int, Long) -> Long,
    ): IntArray {
        val indices = IntArray(main.size) { -1 }
        val best = TreeMap<Int, Match>()
        var lo = 0
        var hi = 0
        for (i in main.indices) {
            val start = main[i].startMs
            while (lo < other.size && other[lo].startMs < start - window) lo++
            hi = maxOf(hi, lo)
            while (hi < other.size && other[hi].startMs - start <= window) hi++
            for (j in hi - 1 downTo lo) {
                val points = weight(i, j, abs(start - other[j].startMs))
                if (points <= 0) continue
                val previous = best.lowerEntry(j)?.value
                val score = points + (previous?.score ?: 0L)
                if ((best[j]?.score ?: 0L) >= score) continue
                best[j] = Match(i, j, score, previous)
                while (true) {
                    val next = best.higherEntry(j) ?: break
                    if (next.value.score > score) break
                    best.remove(next.key)
                }
            }
        }
        var match = best.lastEntry()?.value
        while (match != null) {
            indices[match.main] = match.other
            match = match.previous
        }
        return indices
    }

    fun attach(
        main: List<LyricLine>, translation: List<LyricLine>, romaji: List<LyricLine>,
        lrcStarts: LongArray? = null,
    ): List<LyricLine> {
        if (translation.isEmpty() && romaji.isEmpty()) return main
        fun captions(track: List<LyricLine>): List<String> {
            if (track.isEmpty()) return emptyList()
            val cues = track.filter { it.text.isNotBlank() }.distinctBy { it.startMs to it.text }.sortedBy { it.startMs }
            val window = if (lrcStarts == null) CAPTION_WINDOW else TEXT_WINDOW + CAPTION_WINDOW
            val matched = align(main, cues, window) { i, j, delta ->
                // Standard captions can be timed against LRC rather than the word-timed YRC.
                val distance = if (lrcStarts == null) delta else minOf(delta, abs(lrcStarts[i] - cues[j].startMs))
                when {
                    distance == 0L -> 2_500L // Don't trade an exact anchor for two approximate matches.
                    distance <= CAPTION_WINDOW -> 1_100L - distance
                    else -> 0L
                }
            }
            return main.indices.map { i ->
                val text = cues.getOrNull(matched[i])?.text.orEmpty()
                if (text == main[i].text) "" else text
            }
        }
        val translations = captions(translation)
        val readings = captions(romaji)
        return main.mapIndexed { i, line ->
            line.copy(
                translation = line.translation.ifBlank { translations.getOrNull(i).orEmpty() },
                romaji = line.romaji.ifBlank { readings.getOrNull(i).orEmpty() },
            )
        }
    }

    private fun key(line: LyricLine) = Normalizer.normalize(line.text, Normalizer.Form.NFKC)
        .filter { it.isLetterOrDigit() }.lowercase()

    /** Keep the word track's timing, but recover cues and secondary timestamps from ordinary LRC. */
    fun combine(
        words: List<LyricLine>, plain: List<LyricLine>, translation: List<LyricLine>, romaji: List<LyricLine>,
        wordTranslation: List<LyricLine>, wordRomaji: List<LyricLine>,
    ): List<LyricLine> {
        fun complete(lines: List<LyricLine>, lrcStarts: LongArray? = null): List<LyricLine> {
            // Fill the word track's own captions first, then fill gaps from the standard tracks.
            val primary = attach(lines, wordTranslation, wordRomaji)
            return attach(primary, translation, romaji, lrcStarts)
        }
        if (words.isEmpty() || plain.isEmpty()) return complete(words.ifEmpty { plain })
        val wordKeys = words.map(::key)
        val plainKeys = plain.map(::key)
        val matches = align(words, plain, TEXT_WINDOW) { i, j, delta ->
            when {
                wordKeys[i].isNotEmpty() && wordKeys[i] == plainKeys[j] -> 6_000L - delta
                delta <= 500L -> 1_000L - delta
                else -> 0L
            }
        }
        // Proximity alone isn't evidence that two versions share a timeline.
        if (matches.indices.none { i ->
                matches[i] >= 0 && wordKeys[i].isNotEmpty() && wordKeys[i] == plainKeys[matches[i]]
            }) return complete(words)
        val used = BooleanArray(plain.size)
        val timeline = words.mapIndexed { i, line ->
            val j = matches[i]
            val ref = plain.getOrNull(j)
            if (ref == null) line to line.startMs else {
                used[j] = true
                line.copy(
                    translation = line.translation.ifBlank { ref.translation },
                    romaji = line.romaji.ifBlank { ref.romaji },
                ) to ref.startMs
            }
        }.toMutableList()
        var w = 0
        for ((j, line) in plain.withIndex()) {
            if (used[j]) continue
            while (w < words.size && words[w].startMs < line.startMs) w++
            // A split LRC fragment already covered by one longer YRC is not a missing lyric.
            val covered = (maxOf(0, w - 1)..minOf(w, words.lastIndex)).any { i ->
                val word = words[i]
                abs(word.startMs - line.startMs) <= 100L ||
                    (line.startMs in word.startMs until word.endMs && plainKeys[j].isNotEmpty() &&
                        wordKeys[i].contains(plainKeys[j]))
            }
            if (!covered) timeline.add(line to line.startMs)
        }
        timeline.sortBy { it.first.startMs }
        return complete(timeline.map { it.first }, LongArray(timeline.size) { timeline[it].second })
    }
}
