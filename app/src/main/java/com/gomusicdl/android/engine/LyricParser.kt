package com.gomusicdl.android.engine

import com.gomusicdl.android.model.LyricLine
import com.gomusicdl.android.model.LyricWord
import com.gomusicdl.android.model.ParsedLyrics
import org.json.JSONObject
import java.util.Locale

object LyricParser {

    private val LRC_TAG_RE = Regex("^\\[([A-Za-z]+):([^\\]]*)\\]$")
    private const val LRC_TIME = """(\d{1,6}):([0-5]?\d)(?:[.,:](\d+))?"""
    private val LRC_INLINE_RE = Regex("""\[$LRC_TIME]""")
    private val LRC_LINE_RE = Regex("^${LRC_INLINE_RE.pattern}(.*)$")
    private val ENHANCED_TIME_RE = Regex("""<$LRC_TIME>""")
    private val OFFSET_RE = Regex("""(?im)^\s*\[offset:\s*([+-]?\d{1,9})\s*]\s*$""")
    private val VERBATIM_LINE_RE = Regex("""^\[(\d{1,12}),(\d{1,10})](.*)$""")
    private val YRC_WORD_RE = Regex("""\((\d{1,12}),(\d{1,10}),-?\d+\)""")
    private val QRC_WORD_RE = Regex("""\((\d{1,12}),(\d{1,10})\)""")
    private val QRC_XML_RE = Regex("""(?is)<Lyric_1\b[^>]*?\bLyricContent\s*=\s*(["'])(.*?)\1""")
    private val ANGLE_WORD_RE = Regex("""<(-?\d{1,12}),(-?\d{1,10})(?:,-?\d+)?>""")
    private val TRC_DURATION = Regex("""<(\d{1,8})>""")
    private val ERROR_PAGE = Regex("""(?i)<(?:!doctype|html|head|body|script|title|error)\b""")
    private val MISSING = Regex(
        """(?i)(?:[暂暫][无無](?:此歌曲?)?(?:歌[词詞]|[译譯][词詞])|暂无匹配歌词|未找到歌[词詞]|歌[词詞](?:加载失败|不存在|未找到)|""" +
            """no lyrics?(?: (?:found|available|yet))?|lyrics? (?:not found|unavailable)|null|undefined|""" +
            """(?:403|404|5\d\d)(?: .*)?|access denied|not found|forbidden|bad gateway)[.。!！…]*"""
    )
    private val MUSIC_MARKUP = Regex("""(?i)</?(?:b|i|u|p|div|span|font|strong|em)(?:\s+[^>]*)?>""")
    private val MILLISECOND_ROW = Regex("""(?m)^\s*\[\d{1,12},\d{1,10}]""")
    private val SUBTITLE_CUE_RE = Regex(
        "(?:(\\d+):)?(\\d{1,2}):(\\d{2})[.,](\\d{1,3})\\s*-->\\s*(?:(\\d+):)?(\\d{1,2}):(\\d{2})[.,](\\d{1,3})"
    )
    private val SHOWNOTE_TIME_RE = Regex(
        "(?m)^\\s*[\\[\\(]?(?:(\\d{1,2}):)?(\\d{1,2}):(\\d{2})[\\]\\)]?\\s*[-–—:|]?\\s*(.+)$"
    )
    private val VTT_VOICE_TAG_RE = Regex("<v\\s+([^>]+)>", RegexOption.IGNORE_CASE)
    private val CDATA_BLOCK_RE = Regex("(?s)<!\\[CDATA\\[(.*?)]]>")
    private val HTML_TAG_RE = Regex("<[^>]+>")
    private val HTML_BREAK_RE = Regex("(?i)<(?:br\\s*/?|/p|/div|/li|/h[1-6]|tr)>")
    private val HTML_NUMERIC_ENTITY_RE = Regex("&#(x?[0-9a-fA-F]+);")
    private val BARE_URL_RE = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
    private val PODCAST_BOILERPLATE_RE = Regex(
        "(?i)(learn more about your ad choices|learn more about sponsor message|hosted on acast|hosted by simplecast|" +
            "acast\\.com/privacy|omnystudio\\.com/listener|omny\\.fm/listener|privacy information|" +
            "megaphone\\.fm/adchoices|podcastchoices\\.com|privacy policy at|visit our website|follow us on|" +
            "subscribe to our|support the show|patreon\\.com|buymeacoffee\\.com|for transcript and|check out our sponsor|" +
            "take our free [a-z -]*quiz|try our other podcasts|sign up for our newsletter|leave us a review|click here to)"
    )

    private fun parseLrcTimeMs(minStr: String, secStr: String, fracStr: String): Long {
        val m = minStr.toLongOrNull() ?: 0L
        val s = secStr.toLongOrNull() ?: 0L
        val ms = when (fracStr.length) {
            1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
            2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
            3 -> fracStr.toLongOrNull() ?: 0L
            else -> fracStr.take(3).toLongOrNull() ?: 0L
        }
        return m * 60_000L + s * 1_000L + ms
    }

    fun formatLrcTimestamp(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val min = safe / 60_000L
        val sec = (safe % 60_000L) / 1_000L
        val cs = (safe % 1_000L) / 10L
        return String.format(Locale.ROOT, "[%02d:%02d.%02d]", min, sec, cs)
    }

    /** Positive file offsets advance both the line and its word clock; player offsets remain separate. */
    private fun applyOffset(raw: String, lines: List<LyricLine>): List<LyricLine> {
        val offset = OFFSET_RE.find(raw.removePrefix("\uFEFF"))?.groupValues?.get(1)?.toLongOrNull() ?: return lines
        if (offset == 0L) return lines
        fun shift(time: Long) = (time - offset).coerceAtLeast(0L)
        return lines.map { row ->
            val words = row.words.map {
                it.copy(startMs = shift(it.startMs), endMs = shift(it.endMs))
            }
            row.copy(startMs = shift(row.startMs), endMs = if (row.endMs == 0L) 0L else shift(row.endMs), words = validWords(words))
        }
    }

    fun parseLrc(raw: String): List<LyricLine> {
        if (raw.isBlank()) return emptyList()
        val result = mutableListOf<LyricLine>()
        for (rawLine in raw.lineSequence()) {
            val trimmed = rawLine.removePrefix("\uFEFF").trim()
            if (trimmed.isEmpty() || LRC_TAG_RE.matches(trimmed)) continue
            // Enhanced LRC can repeat the line start as the first <word> marker.
            val enhanced = '<' in trimmed && ENHANCED_TIME_RE.containsMatchIn(trimmed)
            val line = if (enhanced) ENHANCED_TIME_RE.replace(trimmed) {
                "[${it.value.substring(1, it.value.lastIndex)}]"
            } else trimmed
            val timestamps = LRC_INLINE_RE.findAll(line).toList()
            if (timestamps.isEmpty()) continue
            val lastMatch = timestamps.last()
            // Check if timestamps are stacked at the start (e.g. [00:10.00][01:20.00]Text) vs inline verbatim
            val firstContentAfterPrefix = run {
                var pos = 0
                val prefixTimes = mutableListOf<Long>()
                for (m in timestamps) {
                    if (m.range.first == pos) {
                        prefixTimes.add(parseLrcTimeMs(m.groupValues[1], m.groupValues[2], m.groupValues[3]))
                        pos = m.range.last + 1
                    } else break
                }
                prefixTimes to line.substring(pos)
            }
            val (prefixTimes, remainder) = firstContentAfterPrefix
            if (!enhanced && prefixTimes.isNotEmpty() && !LRC_INLINE_RE.containsMatchIn(remainder)) {
                val text = remainder.trim()
                if (text.isEmpty()) continue
                for (t in prefixTimes.distinct()) {
                    result.add(LyricLine(startMs = t, endMs = 0L, text = text))
                }
            } else {
                // Inline verbatim LRC: [t0]w0[t1]w1[t2]
                val startMs = parseLrcTimeMs(
                    timestamps.first().groupValues[1],
                    timestamps.first().groupValues[2],
                    timestamps.first().groupValues[3]
                )
                val words = mutableListOf<LyricWord>()
                val sb = StringBuilder()
                for (i in timestamps.indices) {
                    val tStart = parseLrcTimeMs(
                        timestamps[i].groupValues[1],
                        timestamps[i].groupValues[2],
                        timestamps[i].groupValues[3]
                    )
                    val textStart = timestamps[i].range.last + 1
                    val textEnd = if (i + 1 < timestamps.size) timestamps[i + 1].range.first else line.length
                    val tEnd = if (i + 1 < timestamps.size) {
                        parseLrcTimeMs(
                            timestamps[i + 1].groupValues[1],
                            timestamps[i + 1].groupValues[2],
                            timestamps[i + 1].groupValues[3]
                        )
                    } else tStart + 500L
                    val seg = line.substring(textStart, textEnd)
                    if (seg.isNotEmpty() && (words.isNotEmpty() || seg.isNotBlank())) {
                        words.add(LyricWord(tStart, tEnd, seg))
                        sb.append(seg)
                    }
                }
                if (sb.isBlank()) continue
                val endMs = maxOf(words.last().endMs, parseLrcTimeMs(lastMatch.groupValues[1], lastMatch.groupValues[2], lastMatch.groupValues[3]))
                result.add(LyricLine(startMs = startMs, endMs = endMs, text = sb.toString().trim(), words = validWords(words)))
            }
        }
        return applyOffset(raw, inferLineEnds(result))
    }

    private fun validWords(words: List<LyricWord>): List<LyricWord> {
        if (words.none { it.endMs > it.startMs && it.text.isNotBlank() }) return emptyList()
        for (i in words.indices) {
            val word = words[i]
            if (word.startMs < 0L || word.endMs < word.startMs ||
                (i > 0 && word.startMs < words[i - 1].startMs)) return emptyList()
        }
        return words
    }

    // QRC annotates the preceding text. YRC, KRC, LRCX and Soda annotate the following text.
    // Split only on complete timing markers so punctuation, spaces and literal brackets survive.
    private fun wordLine(start: Long, duration: Long, content: String, marker: Regex, relative: Boolean? = null): LyricLine {
        val matches = marker.findAll(content).toList()
        val end = if (duration > 0L) start + duration else 0L
        if (matches.isEmpty()) return LyricLine(start, end, content.trim())
        val suffix = marker === QRC_WORD_RE
        val useRelative = relative ?: (matches.first().groupValues[1].toLong() < start)
        val words = mutableListOf<LyricWord>()
        for ((i, m) in matches.withIndex()) {
            val previous = matches.getOrNull(i - 1)
            val next = matches.getOrNull(i + 1)
            val chunk = if (suffix) {
                content.substring(previous?.range?.last?.plus(1) ?: 0, m.range.first) +
                    (if (next == null) content.substring(m.range.last + 1) else "")
            } else {
                (if (previous == null) content.substring(0, m.range.first) else "") +
                    content.substring(m.range.last + 1, next?.range?.first ?: content.length)
            }
            if (chunk.isEmpty()) continue
            val time = (if (useRelative) start else 0L) + m.groupValues[1].toLong()
            words.add(LyricWord(time, time + m.groupValues[2].toLong(), chunk))
        }
        val text = words.joinToString("") { it.text }.trim()
        val usable = validWords(words).takeUnless { list ->
            list.any { it.startMs < start - 100L || (end > 0 && it.startMs > end) }
        }.orEmpty()
        return LyricLine(start, end, text, words = usable)
    }

    // TRC stores successive durations, not absolute timestamps.
    private fun expandDurations(payload: String): String {
        var offset = 0L
        return TRC_DURATION.replace(payload) { mark ->
            val duration = mark.groupValues[1].toLong()
            "<$offset,$duration>".also { offset += duration }
        }
    }

    private fun millisecondRows(raw: String, marker: Regex, relative: Boolean? = false): List<LyricLine> {
        val rows = raw.lineSequence().mapNotNull { rawLine ->
            val m = VERBATIM_LINE_RE.matchEntire(rawLine.removePrefix("\uFEFF").trim()) ?: return@mapNotNull null
            val (start, duration, payload) = m.destructured
            val content = if (marker === ANGLE_WORD_RE && TRC_DURATION.containsMatchIn(payload)) expandDurations(payload) else payload
            wordLine(start.toLong(), duration.toLong(), content, marker, relative)
        }.toList()
        return applyOffset(raw, rows)
    }

    fun parseYrc(raw: String): List<LyricLine> =
        inferLineEnds(millisecondRows(raw, YRC_WORD_RE).filter { it.text.isNotBlank() })

    fun parseQrc(rawXmlOrText: String): List<LyricLine> {
        if (rawXmlOrText.isBlank()) return emptyList()
        val body = QRC_XML_RE.find(rawXmlOrText)?.groupValues?.get(2)
            ?.let { HttpClientFactory.htmlUnescape(it) }
            ?: rawXmlOrText
        val result = millisecondRows(body, QRC_WORD_RE).filter { it.text.isNotBlank() }
        return if (result.isNotEmpty()) inferLineEnds(result) else parseLrc(body)
    }

    fun parseKrc(krcText: String): ParsedLyrics {
        if (krcText.isBlank()) return ParsedLyrics()
        val rows = millisecondRows(krcText, ANGLE_WORD_RE, relative = true).toMutableList()
        if (rows.isEmpty()) return groupedMusic(parseLrc(krcText))
        val language = krcText.removePrefix("\uFEFF").lineSequence().map { it.trim() }
            .firstOrNull { it.startsWith("[language:", ignoreCase = true) && it.endsWith(']') }
            ?.substringAfter(':')?.dropLast(1)
        val tracks = language?.let {
            runCatching { JSONObject(String(CryptoUtils.base64Decode(it), Charsets.UTF_8)).optJSONArray("content") }.getOrNull()
        } ?: return groupedMusic(rows)
        // A given KRC may count empty instrumental rows on one language track but not on the other.
        val vocals = rows.indices.filter { rows[it].text.isNotBlank() }
        for (i in 0 until tracks.length()) {
            val track = tracks.optJSONObject(i) ?: continue
            val type = track.optInt("type", -1)
            if (type !in 0..1) continue
            val cues = track.optJSONArray("lyricContent") ?: continue
            val compact = cues.length() == vocals.size || (type == 0 && cues.length() < vocals.size)
            for ((voice, row) in vocals.withIndex()) {
                val index = if (compact) voice else row
                val parts = cues.optJSONArray(index)
                val value = if (parts == null) (cues.opt(index) as? String).orEmpty() else buildString {
                    for (j in 0 until parts.length()) append((parts.opt(j) as? String).orEmpty())
                }
                val text = value.trim()
                val original = rows[row]
                if (!isMusicText(text) || text == original.text) continue
                rows[row] = if (type == 1) original.copy(translation = original.translation.ifBlank { text })
                    else original.copy(romaji = original.romaji.ifBlank { text })
            }
        }
        return groupedMusic(rows)
    }

    fun parseKuwoLrcx(decodedText: String): ParsedLyrics {
        if (decodedText.isBlank()) return ParsedLyrics()
        val lines = mutableListOf<LyricLine>()
        val captions = mutableListOf<LyricLine>()
        val readings = mutableListOf<LyricLine>()
        for (raw in decodedText.lineSequence()) {
            val line = raw.removePrefix("\uFEFF").trim()
            val m = LRC_LINE_RE.matchEntire(line) ?: continue
            val startMs = parseLrcTimeMs(m.groupValues[1], m.groupValues[2], m.groupValues[3])
            var payload = m.groupValues[4].trim()
            val trc = TRC_DURATION.containsMatchIn(payload)
            if (trc) payload = expandDurations(payload)
            if (!ANGLE_WORD_RE.containsMatchIn(payload)) {
                lines += parseLrc(line).filter { isMusicText(it.text) }.map { if (it.words.isEmpty()) it.copy(endMs = 0L) else it }
                continue
            }
            val entry = wordLine(startMs, 0, payload, ANGLE_WORD_RE)
            if (!isMusicText(entry.text)) continue
            if (!trc && payload.startsWith("<0,0>") && entry.words.isEmpty()) {
                if (entry.text.any { it in 'a'..'z' || it in 'A'..'Z' } && entry.text.none { it in '\u3040'..'\u9FFF' }) {
                    readings += entry
                } else captions += entry
            } else lines += entry
        }
        // <0,0> can also mark a vocal without word timing. Keep those rows when there
        // is no primary cue within the aligner's window, even in mixed LRCX files.
        val main = lines.sortedBy { it.startMs }
        val merged = LyricAlignment.attach(main, captions, readings)
        val starts = main.map { it.startMs }
        val standalone = (captions + readings).filter { cue ->
            val lower = starts.binarySearch(cue.startMs - LyricAlignment.CAPTION_WINDOW)
            lower < 0 && (starts.getOrNull(lower.inv()) ?: Long.MAX_VALUE) > cue.startMs + LyricAlignment.CAPTION_WINDOW
        }
        return groupedMusic(applyOffset(decodedText, merged + standalone))
    }

    fun parseSodaLyric(raw: String): ParsedLyrics = parseMusic(raw)

    fun mergeTracks(
        orig: List<LyricLine>,
        translation: List<LyricLine> = emptyList(),
        romaji: List<LyricLine> = emptyList(),
    ): ParsedLyrics {
        val main = orig.filter { it.text.isNotBlank() }.sortedBy { it.startMs }
        if (main.isEmpty()) return ParsedLyrics()
        val finalized = inferLineEnds(LyricAlignment.attach(main, translation, romaji))
        return ParsedLyrics(lines = finalized, rawLrc = exportStandardLrc(finalized))
    }

    internal fun isMusicText(raw: String): Boolean {
        val text = raw.trim { it.isWhitespace() || it == '\uFEFF' || it == '\u200B' }
        return text.isNotEmpty() && text != "//" && !MISSING.matches(text) && !BARE_URL_RE.matches(text) && !ERROR_PAGE.containsMatchIn(text)
    }

    /** Only music sources accept untimed text. Imports still require a real time axis. */
    fun parseMusic(raw: String): ParsedLyrics = parseMusicInput(raw, allowPlain = true)

    fun parseAuto(raw: String): ParsedLyrics = parseMusicInput(raw, allowPlain = false)
        .takeIf { it.isTimed } ?: ParsedLyrics()

    private fun parseMusicInput(raw: String, allowPlain: Boolean): ParsedLyrics {
        val input = raw.trim().removePrefix("\uFEFF").trim()
        if (input.isEmpty() || '\u0000' in input || ERROR_PAGE.containsMatchIn(input)) return ParsedLyrics()
        // Extract the XML attribute before unescaping embedded quotes. Keep numerical word tags intact.
        if (QRC_XML_RE.containsMatchIn(input)) return groupedMusic(parseQrc(input))
        val decoded = HttpClientFactory.htmlUnescape(CDATA_BLOCK_RE.replace(input) { it.groupValues[1] })
        if (ERROR_PAGE.containsMatchIn(decoded)) return ParsedLyrics()
        val text = MUSIC_MARKUP.replace(HTML_BREAK_RE.replace(decoded, "\n"), "").trim()
        val timed = when {
            SUBTITLE_CUE_RE.containsMatchIn(text) -> groupedMusic(parseCueSubtitles(text))
            MILLISECOND_ROW.containsMatchIn(text) -> when {
                YRC_WORD_RE.containsMatchIn(text) -> groupedMusic(parseYrc(text))
                QRC_WORD_RE.containsMatchIn(text) -> groupedMusic(parseQrc(text))
                text.contains("[language:", ignoreCase = true) -> parseKrc(text)
                else -> groupedMusic(millisecondRows(text, ANGLE_WORD_RE, relative = null))
            }
            ANGLE_WORD_RE.containsMatchIn(text) || TRC_DURATION.containsMatchIn(text) -> parseKuwoLrcx(text)
            else -> groupedMusic(parseLrc(text))
        }
        if (!timed.isEmpty || !allowPlain) return timed
        if (text.startsWith('{') || text.startsWith("[{") || text.startsWith("[\"") ||
            text.startsWith('<') || text.startsWith("WEBVTT") || "-->" in text) return ParsedLyrics()
        val plain = text.lineSequence().map { it.trim() }
            .filter { isMusicText(it) && !it.startsWith('[') && it.any(Char::isLetterOrDigit) }
            .map { LyricLine(0L, 0L, it) }.toList()
        return if (plain.isEmpty()) ParsedLyrics() else ParsedLyrics(lines = plain, isTimed = false)
    }

    private fun groupedMusic(rows: List<LyricLine>): ParsedLyrics {
        val main = rows.filter { isMusicText(it.text) }.sortedBy { it.startMs }
        if (main.isEmpty()) return ParsedLyrics()
        // Recover old sidecars which exported a whole untimed transcript at [00:00.00].
        if (main.size > 3 && main.all { it.startMs == 0L && it.words.isEmpty() }) {
            return ParsedLyrics(main.map { it.copy(endMs = 0L) }, isTimed = false)
        }
        val lines = ParsedLyrics(main).pairTranslationsForDisplay().lines
        // For multiple cues at the same instant, never discard a separately word-timed vocal.
        val merged = lines.groupBy { it.startMs }.values.flatMap { list ->
            if (list.size == 1) return@flatMap list
            val vocals = list.filter { it.words.isNotEmpty() }.distinct()
            if (vocals.size > 1) return@flatMap list.distinct()
            val primary = vocals.firstOrNull() ?: list.firstOrNull { row ->
                row.text.any { it in '\u3040'..'\u30FF' || it in '\uAC00'..'\uD7A3' }
            } ?: list.first()
            val extras = list.map { it.text }.distinct().filter { it != primary.text }
            var trans = primary.translation
            var roma = primary.romaji
            if (extras.size >= 2) {
                for (ex in extras) {
                    val hasHan = ex.any { it in '\u4E00'..'\u9FFF' }
                    val hasKana = ex.any { it in '\u3040'..'\u30FF' || it in '\uFF66'..'\uFF9F' }
                    val hasLatin = ex.any { it in 'a'..'z' || it in 'A'..'Z' }
                    when {
                        hasLatin && !hasHan && !hasKana && roma.isBlank() -> roma = ex
                        trans.isBlank() -> trans = ex
                        roma.isBlank() -> roma = ex
                    }
                }
            } else if (extras.size == 1 && trans.isBlank()) {
                trans = extras.first()
            }
            listOf(primary.copy(translation = trans, romaji = roma, endMs = list.maxOf { it.endMs }))
        }
        val finalized = inferLineEnds(merged)
        return ParsedLyrics(lines = finalized, rawLrc = exportStandardLrc(finalized))
    }

    /** A full-song timeline has no known origin inside an arbitrary preview excerpt. */
    internal fun withoutTimeline(lyrics: ParsedLyrics): ParsedLyrics {
        if (lyrics.isEmpty || !lyrics.isTimed) return lyrics
        return ParsedLyrics(lyrics.lines.map { it.copy(startMs = 0L, endMs = 0L, words = emptyList()) }, isTimed = false)
    }

    internal fun exportMusic(lyrics: ParsedLyrics, title: String, artist: String, album: String): String {
        if (lyrics.isTimed) return exportStandardLrc(lyrics.lines, title, artist, album)
        return lyrics.lines.joinToString("\n") { row ->
            listOf(row.text, row.romaji, row.translation).filter(String::isNotBlank).distinct().joinToString("\n")
        }
    }

    fun exportStandardLrc(lines: List<LyricLine>, title: String = "", artist: String = "", album: String = ""): String {
        val sb = StringBuilder()
        if (title.isNotBlank()) sb.append("[ti:").append(title).append("]\n")
        if (artist.isNotBlank()) sb.append("[ar:").append(artist).append("]\n")
        if (album.isNotBlank()) sb.append("[al:").append(album).append("]\n")
        for (line in lines) {
            val ts = formatLrcTimestamp(line.startMs)
            sb.append(ts).append(line.text).append('\n')
            if (line.translation.isNotBlank() && line.translation != line.text) {
                sb.append(ts).append(line.translation).append('\n')
            }
        }
        return sb.toString()
    }

    private fun inferLineEnds(lines: List<LyricLine>): List<LyricLine> {
        val sorted = lines.sortedBy { it.startMs }
        return sorted.mapIndexed { idx, line ->
            if (line.endMs > line.startMs) line
            else {
                val nextStart = sorted.getOrNull(idx + 1)?.startMs ?: (line.startMs + 5_000L)
                line.copy(endMs = maxOf(nextStart, line.startMs + 500L))
            }
        }
    }

    private fun parseSubtitleTimeMs(hourStr: String, minStr: String, secStr: String, fracStr: String): Long {
        val h = hourStr.toLongOrNull() ?: 0L
        val m = minStr.toLongOrNull() ?: 0L
        val s = secStr.toLongOrNull() ?: 0L
        val ms = when (fracStr.length) {
            1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
            2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
            3 -> fracStr.toLongOrNull() ?: 0L
            else -> fracStr.take(3).toLongOrNull() ?: 0L
        }
        return h * 3_600_000L + m * 60_000L + s * 1_000L + ms
    }

    internal fun cleanTranscriptHtml(raw: String): String {
        if (raw.isBlank()) return ""
        val unwrappedCdata = CDATA_BLOCK_RE.replace(raw) { it.groupValues[1] }
            .replace("<![CDATA[", "")
            .replace("]]>", "")
        val withSpeaker = VTT_VOICE_TAG_RE.replace(unwrappedCdata) { m ->
            val speaker = m.groupValues[1].trim()
            if (speaker.isNotEmpty()) "$speaker: " else ""
        }
        val withBreaks = HTML_BREAK_RE.replace(withSpeaker, "\n")
        val stripped = HTML_TAG_RE.replace(withBreaks, "")
        val decoded = stripped
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
        return HTML_NUMERIC_ENTITY_RE.replace(decoded) { m ->
            val token = m.groupValues[1]
            val cp = if (token.startsWith("x", ignoreCase = true)) {
                token.substring(1).toIntOrNull(16)
            } else {
                token.toIntOrNull(10)
            }
            if (cp != null && cp in 32..0x10FFFF) String(Character.toChars(cp)) else ""
        }
    }

    /** Parses SubRip (.srt) subtitles into synced [LyricLine] entries. */
    fun parseSrt(raw: String): List<LyricLine> = parseCueSubtitles(raw)

    /** Parses WebVTT (.vtt) subtitles into synced [LyricLine] entries. */
    fun parseWebVtt(raw: String): List<LyricLine> = parseCueSubtitles(raw)

    private fun parseCueSubtitles(raw: String): List<LyricLine> {
        if (raw.isBlank()) return emptyList()
        val normalized = raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        val blocks = normalized.split(Regex("\n\\s*\n"))
        val result = mutableListOf<LyricLine>()
        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            val firstUpper = lines.first().uppercase(Locale.ROOT)
            if (firstUpper.startsWith("NOTE") ||
                firstUpper.startsWith("STYLE") || firstUpper.startsWith("REGION")
            ) continue
            val cueIdx = lines.indexOfFirst { SUBTITLE_CUE_RE.containsMatchIn(it) }
            if (cueIdx < 0) continue
            val m = SUBTITLE_CUE_RE.find(lines[cueIdx]) ?: continue
            val startMs = parseSubtitleTimeMs(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4])
            val endMs = parseSubtitleTimeMs(m.groupValues[5], m.groupValues[6], m.groupValues[7], m.groupValues[8])
            val parts = lines.drop(cueIdx + 1).flatMap { cleanTranscriptHtml(it).lines() }
                .map { it.replace(Regex("\\s+"), " ").trim() }.filter(String::isNotEmpty)
            if (parts.isEmpty()) continue
            val cue = LyricLine(startMs, maxOf(endMs, startMs + 500L), parts.joinToString(" "))
            // Keep normal line wrapping; separate only a recognized bilingual pair.
            val pair = if (parts.size == 2) ParsedLyrics(parts.map { cue.copy(text = it) })
                .pairTranslationsForDisplay().lines.singleOrNull() else null
            result.add(pair ?: cue)
        }
        return inferLineEnds(result)
    }

    /**
     * Parses Podcasting 2.0 JSON transcript (`{"segments": [{"startTime": 1.2, "endTime": 4.5, "speaker": "...", "body": "..."}]}`).
     */
    fun parsePodcastJsonTranscript(raw: String): List<LyricLine> {
        if (raw.isBlank()) return emptyList()
        val root = runCatching { JSONObject(raw.trim()) }.getOrNull() ?: return emptyList()
        val segments = root.optJSONArray("segments") ?: root.optJSONArray("transcript") ?: return emptyList()
        val result = mutableListOf<LyricLine>()
        for (i in 0 until segments.length()) {
            val seg = segments.optJSONObject(i) ?: continue
            val body = cleanTranscriptHtml(seg.optString("body").ifBlank { seg.optString("text") })
                .replace(Regex("\\s+"), " ")
                .trim()
            if (body.isEmpty()) continue
            val speaker = seg.optString("speaker").trim()
            val startSec = seg.optDouble("startTime", Double.NaN).takeIf { !it.isNaN() }
                ?: seg.optDouble("start", 0.0)
            val endSec = seg.optDouble("endTime", Double.NaN).takeIf { !it.isNaN() }
                ?: seg.optDouble("end", startSec + 3.0)
            val startMs = (startSec * 1000.0).toLong().coerceAtLeast(0L)
            val endMs = maxOf((endSec * 1000.0).toLong(), startMs + 500L)
            val text = if (speaker.isNotEmpty() && !body.startsWith("$speaker:")) "$speaker: $body" else body
            result.add(LyricLine(startMs = startMs, endMs = endMs, text = text))
        }
        return inferLineEnds(result)
    }

    /**
     * Merges a timed translation track (e.g. TED official `zh-cn/full.vtt` or Podcasting 2.0 ZH VTT/SRT)
     * onto timed primary lines by temporal overlap / nearest timestamp without distorting primary timing.
     */
    fun mergeBilingualTimedLines(
        primary: List<LyricLine>,
        translation: List<LyricLine>,
    ): List<LyricLine> {
        if (primary.isEmpty() || translation.isEmpty()) return primary
        // A subtitle may be split into multiple captions, but each caption belongs to just one cue.
        val order = primary.indices.sortedBy { primary[it].startMs }
        val captions = mutableMapOf<Int, MutableSet<String>>()
        fun LyricLine.end() = maxOf(endMs, startMs + 500L)
        var first = 0
        for (caption in translation.sortedBy { it.startMs }) {
            if (caption.text.isBlank()) continue
            while (first < order.size && primary[order[first]].end() < caption.startMs - 1_100L) first++
            var best = -1
            var bestScore = Long.MIN_VALUE
            for (i in first until order.size) {
                val row = primary[order[i]]
                if (row.startMs > maxOf(caption.end(), caption.startMs + 1_100L)) break
                val delta = kotlin.math.abs(row.startMs - caption.startMs)
                val overlap = minOf(row.end(), caption.end()) - maxOf(row.startMs, caption.startMs)
                val score = when {
                    delta <= 350L -> Long.MAX_VALUE - delta
                    overlap > 0L -> overlap
                    delta <= 1_100L -> -delta
                    else -> continue
                }
                if (score > bestScore) {
                    bestScore = score
                    best = order[i]
                }
            }
            if (best >= 0 && primary[best].translation.isBlank() && caption.text.trim() != primary[best].text) {
                captions.getOrPut(best) { linkedSetOf() }.add(caption.text.trim())
            }
        }
        return primary.mapIndexed { index, row ->
            captions[index]?.let { row.copy(translation = it.joinToString(" ")) } ?: row
        }
    }

    /**
     * Converts any podcast transcript (SRT, WebVTT, Podcasting 2.0 JSON, LRC, or plain/HTML notes) into [ParsedLyrics].
     */
    fun parsePodcastTranscript(raw: String, mimeType: String = "", durationSec: Int = 0): ParsedLyrics {
        val text = raw.removePrefix("\uFEFF").trim()
        if (text.isEmpty()) return ParsedLyrics()
        val mime = mimeType.lowercase(Locale.ROOT)
        val lines = when {
            mime.contains("json") || text.startsWith("{") -> parsePodcastJsonTranscript(text)
            mime.contains("vtt") || text.startsWith("WEBVTT", ignoreCase = true) -> parseWebVtt(text)
            mime.contains("srt") || mime.contains("subrip") || SUBTITLE_CUE_RE.containsMatchIn(text.take(600)) -> parseSrt(text)
            LRC_INLINE_RE.containsMatchIn(text.take(600)) -> parseAuto(text).lines
            else -> emptyList()
        }
        if (lines.isNotEmpty()) {
            return ParsedLyrics(lines = lines, rawLrc = exportStandardLrc(lines), isTimed = true)
        }
        return parsePlainTextAsLyrics(text, durationSec)
    }

    /**
     * Turns episode show notes / plain transcript into readable sentence-level [ParsedLyrics].
     * - When the notes contain explicit chapter timestamps (`01:25 Topic`), preserves those real timestamps (`isTimed = true`).
     * - When no timestamps exist, NEVER fabricates fake time-distributed timestamps across episode duration:
     *   returns static reading lines (`startMs = 0L, endMs = 0L, isTimed = false`) for Show Notes view only.
     */
    fun parsePlainTextAsLyrics(raw: String, durationSec: Int = 0): ParsedLyrics {
        val cleaned = cleanTranscriptHtml(raw)
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .trim()
        if (cleaned.isEmpty()) return ParsedLyrics()

        val timed = mutableListOf<LyricLine>()
        for (m in SHOWNOTE_TIME_RE.findAll(cleaned)) {
            val h = m.groupValues[1].toLongOrNull() ?: 0L
            val min = m.groupValues[2].toLongOrNull() ?: continue
            val sec = m.groupValues[3].toLongOrNull() ?: continue
            if (min > 59 && h == 0L) continue
            if (sec > 59) continue
            val body = BARE_URL_RE.replace(m.groupValues[4], "").replace(Regex("\\s+"), " ").trim()
            if (body.isEmpty()) continue
            val ms = (h * 3600L + min * 60L + sec) * 1000L
            timed.add(LyricLine(startMs = ms, endMs = 0L, text = body))
        }
        val nonTimestampChars = SHOWNOTE_TIME_RE.replace(cleaned, "").trim().length
        if (timed.size >= 5 || (timed.size >= 2 && nonTimestampChars < 240)) {
            val finalized = inferLineEnds(timed)
            return ParsedLyrics(lines = finalized, rawLrc = exportStandardLrc(finalized), isTimed = true)
        }

        val chunks = mutableListOf<String>()
        for (rawLine in cleaned.lines()) {
            val withoutUrls = BARE_URL_RE.replace(rawLine, "")
                .replace(Regex("\\(\\s*\\)|\\[\\s*]"), "")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (withoutUrls.length < 3) continue
            if (PODCAST_BOILERPLATE_RE.containsMatchIn(withoutUrls)) continue

            val sentences = withoutUrls.split(Regex("(?<=[.!?。！？])\\s+"))
            for (sentence in sentences) {
                val s = sentence.trim()
                if (s.isEmpty() || PODCAST_BOILERPLATE_RE.containsMatchIn(s)) continue
                if (s.length <= 140) {
                    chunks.add(s)
                } else {
                    val clauses = s.split(Regex("(?<=[,;—–:])\\s+"))
                    val buf = StringBuilder()
                    for (clause in clauses) {
                        val c = clause.trim()
                        if (c.isEmpty()) continue
                        if (buf.isNotEmpty() && buf.length + 1 + c.length > 130) {
                            chunks.add(buf.toString())
                            buf.setLength(0)
                        }
                        if (buf.isNotEmpty()) buf.append(' ')
                        buf.append(c)
                    }
                    if (buf.isNotEmpty()) chunks.add(buf.toString())
                }
                if (chunks.size >= 160) break
            }
            if (chunks.size >= 160) break
        }
        if (chunks.isEmpty()) {
            if (timed.isNotEmpty()) {
                val finalized = inferLineEnds(timed)
                return ParsedLyrics(lines = finalized, rawLrc = exportStandardLrc(finalized), isTimed = true)
            }
            return ParsedLyrics()
        }

        val staticLines = chunks.map { chunk ->
            LyricLine(startMs = 0L, endMs = 0L, text = chunk)
        }
        return ParsedLyrics(lines = staticLines, rawLrc = "", isTimed = false)
    }
}
