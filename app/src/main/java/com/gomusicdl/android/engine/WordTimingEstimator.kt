package com.gomusicdl.android.engine

import com.gomusicdl.android.model.LyricLine
import com.gomusicdl.android.model.LyricWord
import java.lang.Character.UnicodeScript
import java.text.BreakIterator
import java.util.Locale

/** A display-only estimate for a timed vocal without source word markers. */
internal object WordTimingEstimator {
    private enum class Kind { CJK, WORD, NUMBER }
    private data class Part(val text: String, val weight: Int, val pause: Int)

    fun estimate(line: LyricLine, nextStartMs: Long?, durationMs: Long): List<LyricWord> {
        val start = line.startMs
        if (start < 0 || line.words.isNotEmpty()) return emptyList()
        val end = minOf(
            line.endMs.takeUnless { it == 0L } ?: Long.MAX_VALUE,
            nextStartMs ?: Long.MAX_VALUE,
            durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE,
        )
        if (end <= start) return emptyList()
        val parts = split(line.text)
        if (parts.isEmpty()) return emptyList()

        // Ten weight units ≈ one sung syllable. LyricParser supplies a synthetic 5 s
        // end for the last LRC line; don't stretch a short phrase over that or a long break.
        val weight = parts.sumOf { (it.weight + it.pause).toLong() }
        val natural = (weight * 35 + 300).coerceIn(1_000L, 12_000L)
        val defaultTail = nextStartMs == null && (line.endMs == 0L || line.endMs - start == 5_000L)
        val available = end - start
        val span = if (defaultTail || available > maxOf(6_000L, natural * 2)) {
            minOf(available, natural)
        } else available
        if (span < parts.size) return emptyList()

        // Reserve 1 ms per part. Use cumulative boundaries so rounding cannot drift
        // past the line end, even when several words share a very short window.
        val spare = span - parts.size
        var consumed = 0L
        fun boundary(count: Int) = start + count + spare * consumed / weight
        return parts.mapIndexed { i, part ->
            val from = boundary(i)
            consumed += part.weight
            val to = boundary(i + 1)
            consumed += part.pause
            LyricWord(from, to, part.text)
        }
    }

    private fun kind(cp: Int): Kind? = when {
        Character.isDigit(cp) -> Kind.NUMBER
        !Character.isLetter(cp) && cp != 0x3007 -> null
        cp == 0x30FC || cp == 0xFF70 -> Kind.CJK // Kana prolonged sound marks
        else -> when (UnicodeScript.of(cp)) {
            UnicodeScript.HAN, UnicodeScript.HIRAGANA, UnicodeScript.KATAKANA,
            UnicodeScript.HANGUL, UnicodeScript.BOPOMOFO -> Kind.CJK
            else -> Kind.WORD
        }
    }

    private fun split(text: String): List<Part> {
        val chars = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(text) }
        val parts = mutableListOf<Part>()
        var i = chars.first()
        while (i < text.length) {
            val type = kind(text.codePointAt(i))
            if (type == null) {
                i = chars.next()
                continue
            }
            val start = if (parts.isEmpty()) 0 else i
            var length = 1
            i = chars.next()
            while (type != Kind.CJK && i < text.length) {
                if (kind(text.codePointAt(i)) == type) length++
                else {
                    val joiners = if (type == Kind.WORD) "'’-‑" else ".,٫٬"
                    if (text[i] !in joiners || i + 1 >= text.length || kind(text.codePointAt(i + 1)) != type) break
                }
                i = chars.next()
            }
            val weight = when (type) {
                Kind.CJK -> 10
                Kind.WORD -> 8 + 2 * length.coerceAtMost(14)
                Kind.NUMBER -> 10 * length.coerceAtMost(6)
            }

            // Keep separators on the preceding word, not as standalone sung syllables.
            var pause = 0
            while (i < text.length && kind(text.codePointAt(i)) == null) {
                pause = maxOf(pause, when (text[i]) {
                    in "。.!！?？…—؟" -> 9
                    in "，,、;；:：،؛" -> 5
                    else -> 0
                })
                i = chars.next()
            }
            parts += Part(text.substring(start, i), weight, if (i < text.length) pause else 0)
        }
        return parts
    }
}
