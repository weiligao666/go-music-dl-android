package com.gomusicdl.android.engine

import com.gomusicdl.android.model.LyricLine
import com.gomusicdl.android.model.LyricWord
import java.text.BreakIterator
import java.text.Normalizer
import java.util.Locale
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

    // Unlike caption matching, a word boundary must account for combining marks and non-BMP letters.
    private val nonVocal = Regex("""[^\p{L}\p{M}\p{Nd}]+""")
    private fun vocalKey(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKC)
        .replace(nonVocal, "").lowercase()

    private class Nearest {
        private var distance = Long.MAX_VALUE
        var index = -1

        fun consider(candidate: Int, delta: Long) {
            if (delta > distance) return
            index = if (delta == distance) -1 else candidate
            distance = delta
        }
    }

    /** The caller has checked the recording. Independently verify that the two lyric clocks agree. */
    fun borrowWordTimings(main: List<LyricLine>, donor: List<LyricLine>, source: String): List<LyricLine> {
        if (source.isBlank() || main.none { it.words.isEmpty() } || donor.none { it.words.isNotEmpty() }) return main
        val originals = main.map { vocalKey(it.text) }
        val references = donor.map { vocalKey(it.text) }
        val forward = Array(main.size) { Nearest() }
        val reverse = Array(donor.size) { Nearest() }
        // Include already-timed and plain rows as anchors: never slide their matches onto a repeat.
        val matches = align(main, donor, CAPTION_WINDOW) { i, j, delta ->
            if (originals[i].isEmpty() || originals[i] != references[j]) return@align 0L
            forward[i].consider(j, delta)
            reverse[j].consider(i, delta)
            if (delta == 0L) 2_500L else 1_100L - delta
        }
        for (i in matches.indices) {
            val j = matches[i]
            if (j >= 0 && (forward[i].index != j || reverse[j].index != i)) matches[i] = -1
        }
        // Even a nearby repeat may be the wrong one if its shift contradicts the other cues.
        val shifts = matches.indices.mapNotNull { i ->
            donor.getOrNull(matches[i])?.let { it.startMs - main[i].startMs }
        }.sorted()
        if (shifts.isEmpty()) return main
        val median = (shifts[shifts.lastIndex / 2] + shifts[shifts.size / 2]) / 2
        for (i in matches.indices) {
            val ref = donor.getOrNull(matches[i]) ?: continue
            if (abs(ref.startMs - main[i].startMs - median) > 600L) matches[i] = -1
        }
        // Tolerate credits and missing lines, but not an isolated shared refrain in a different edit.
        val mainSize = originals.count { it.isNotEmpty() }
        val donorSize = references.count { it.isNotEmpty() }
        val anchors = matches.count { it >= 0 }
        if (anchors < minOf(2, mainSize, donorSize) || anchors * 2 < maxOf(mainSize, donorSize)) return main

        return main.mapIndexed { i, line ->
            val ref = donor.getOrNull(matches[i]) ?: return@mapIndexed line
            if (line.words.isNotEmpty() || ref.words.isEmpty() || ref.simulated || ref.wordTimingSource.isNotBlank()) {
                return@mapIndexed line
            }
            val words = projectWords(line, originals[i], ref) ?: return@mapIndexed line
            line.copy(words = words, wordTimingSource = source)
        }
    }

    private fun originalOffsets(text: String, key: String, chars: BreakIterator): IntArray? {
        // A normalized offset is usable only at a grapheme boundary. Keep separators with the
        // preceding word and never cut a ligature, surrogate pair or decomposed accent in two.
        val offsets = IntArray(key.length + 1) { -1 }
        var start = chars.first()
        var length = 0
        while (start < text.length) {
            val end = chars.next()
            val part = vocalKey(text.substring(start, end))
            if (part.isNotEmpty()) {
                if (!key.startsWith(part, length)) return null
                offsets[length] = if (length == 0) 0 else start
                length += part.length
            }
            start = end
        }
        if (length != key.length) return null
        offsets[length] = text.length
        return offsets
    }

    private fun projectWords(line: LyricLine, key: String, ref: LyricLine): List<LyricWord>? {
        if (line.startMs < 0 || ref.startMs < 0 || line.endMs <= line.startMs || ref.endMs <= ref.startMs) return null
        // Preserve the original pauses relative to the cue start. An LRC cue can include a long
        // instrumental tail, so stretching to its full duration would move real word onsets.
        val duration = line.endMs - line.startMs
        val words = ArrayList<LyricWord>(ref.words.size)
        var previousEnd = ref.startMs
        for (word in ref.words) {
            if (word.text.isEmpty() || (word.endMs == word.startMs && vocalKey(word.text).isEmpty())) continue
            if (word.startMs < previousEnd || word.endMs <= word.startMs || word.endMs > ref.endMs) return null
            val onset = word.startMs - ref.startMs
            val end = word.endMs - ref.startMs
            // Allow small rounding differences at the tail, never clip away a syllable.
            if (end - duration > minOf(250L, (end - onset) / 2)) return null
            words += LyricWord(line.startMs + onset, line.startMs + minOf(end, duration), word.text)
            previousEnd = word.endMs
        }
        val chars = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(line.text) }
        if (words.joinToString("") { it.text } == line.text) {
            var end = 0
            for (word in words) {
                end += word.text.length
                if (!chars.isBoundary(end)) return null
            }
            return words
        }

        val offsets = originalOffsets(line.text, key, chars) ?: return null
        var cursor = 0
        val mapped = words.mapNotNull { word ->
            val part = vocalKey(word.text)
            if (part.isEmpty()) return@mapNotNull null
            if (!key.startsWith(part, cursor)) return null
            val from = offsets[cursor]
            cursor += part.length
            val to = offsets[cursor]
            if (from < 0 || to <= from) return null
            word.copy(text = line.text.substring(from, to))
        }
        return mapped.takeIf { cursor == key.length }
    }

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
