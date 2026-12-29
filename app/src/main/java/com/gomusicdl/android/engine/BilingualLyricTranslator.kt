package com.gomusicdl.android.engine

import com.gomusicdl.android.model.LyricLine
import com.gomusicdl.android.model.ParsedLyrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Automatic English -> Simplified Chinese bilingual lyric & podcast transcript translator.
 * - Populates [LyricLine.translation] when tracks/episodes provide English original lines without Chinese translations.
 * - Uses multi-endpoint fast batching (Google `dict-chrome-ex` JSON + `clients5` + domestic `m.youdao.com` fallback)
 *   so translation succeeds both with overseas proxy and direct mainland China network.
 * - Caches results in memory LRU and optional persistent disk directory for 0ms repeat playback.
 */
object BilingualLyricTranslator {

    private const val BATCH_MAX_LINES = 18
    private const val BATCH_MAX_CHARS = 1_500
    private const val MAX_TRANSLATED_LINES = 450
    private const val CONCURRENT_BATCHES = 3

    private val memoryCache = TimedLruCache<String, List<String>>(
        maxEntries = 48,
        ttlMs = 60 * 60_000L,
    )

    @Volatile
    private var diskCacheDir: File? = null

    private val translateClient: OkHttpClient by lazy {
        HttpClientFactory.client.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    private val LATIN_WORD_RE = Regex("[A-Za-z]{2,}")
    private val NUMBERED_ITEM_RE = Regex("(?:\\[|\\u3010)\\s*(\\d{1,3})\\s*(?:]|\\u3011)")
    private val YOUDAO_UL_RE = Regex("(?is)<ul\\s+id=[\"']translateResult[\"'][^>]*>(.*?)</ul>")
    private val YOUDAO_LI_RE = Regex("(?is)<li[^>]*>(.*?)</li>")

    fun initDiskCache(cacheRoot: File) {
        val dir = File(cacheRoot, "bilingual_lyrics_v1")
        runCatching { dir.mkdirs() }
        diskCacheDir = dir
    }

    private fun needsLine(line: LyricLine) = line.translation.isBlank() &&
        LATIN_WORD_RE.containsMatchIn(line.text) && line.text.none {
            it in '\u4E00'..'\u9FFF' || it in '\u3040'..'\u30FF' || it in '\uAC00'..'\uD7A3'
        }

    /** Fill gaps in primarily English tracks without replacing any supplied captions. */
    fun needsChineseTranslation(lines: List<LyricLine>): Boolean {
        if (lines.none(::needsLine)) return false
        val meaningful = lines.map { it.text.trim() }.filter { it.length >= 2 }
        if (meaningful.isEmpty()) return false
        val englishCount = meaningful.count { text ->
            LATIN_WORD_RE.containsMatchIn(text) && text.count { c -> c in '\u4E00'..'\u9FFF' } <= 1
        }
        val hanHeavyCount = meaningful.count { text ->
            text.count { c -> c in '\u4E00'..'\u9FFF' } >= 2
        }
        return englishCount * 10 >= meaningful.size * 6 && hanHeavyCount * 4 < meaningful.size
    }

    suspend fun ensureChineseTranslation(
        lyrics: ParsedLyrics,
        cacheId: String = "",
        translator: (suspend (List<String>) -> List<String>)? = null,
    ): ParsedLyrics = withContext(Dispatchers.IO) {
        if (!needsChineseTranslation(lyrics.lines)) return@withContext lyrics
        val targets = lyrics.lines.indices.asSequence().filter { needsLine(lyrics.lines[it]) }
            .take(MAX_TRANSLATED_LINES).toList()
        val originals = targets.map { lyrics.lines[it].text.trim() }
        val hashKey = buildCacheKey(cacheId, originals)

        val cached = memoryCache.get(hashKey) ?: readDiskCache(hashKey, originals.size)
        val translatedList = if (cached != null && cached.size == originals.size && cached.none { it.isBlank() }) {
            cached
        } else {
            val fresh = if (translator != null) {
                runCatching { translator(originals) }.getOrDefault(emptyList())
            } else {
                translateLinesParallel(originals)
            }
            if (fresh.size == originals.size && fresh.none { it.isBlank() }) {
                memoryCache.put(hashKey, fresh)
                writeDiskCache(hashKey, fresh)
            }
            fresh
        }

        if (translatedList.size != originals.size || translatedList.all { it.isBlank() }) {
            return@withContext lyrics
        }

        val updatedLines = lyrics.lines.toMutableList()
        targets.forEachIndexed { idx, originalIndex ->
            val zh = translatedList[idx].trim()
            if (zh.isNotBlank() && !zh.equals(originals[idx], ignoreCase = true)) {
                updatedLines[originalIndex] = lyrics.lines[originalIndex].copy(translation = zh)
            }
        }
        ParsedLyrics(
            lines = updatedLines,
            rawLrc = if (lyrics.isTimed) LyricParser.exportStandardLrc(updatedLines) else "",
            isTimed = lyrics.isTimed,
        )
    }

    private suspend fun translateLinesParallel(lines: List<String>): List<String> = coroutineScope {
        val batches = splitIntoBatches(lines)
        if (batches.isEmpty()) return@coroutineScope emptyList()
        val semaphore = Semaphore(CONCURRENT_BATCHES)
        batches.map { batch ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    translateSingleBatch(batch)
                }
            }
        }.awaitAll().flatten()
    }

    internal fun splitIntoBatches(lines: List<String>): List<List<String>> {
        if (lines.isEmpty()) return emptyList()
        val result = mutableListOf<List<String>>()
        val current = mutableListOf<String>()
        var charCount = 0
        for (line in lines) {
            val clean = line.replace('\n', ' ').trim()
            if (current.isNotEmpty() && (current.size >= BATCH_MAX_LINES || charCount + clean.length > BATCH_MAX_CHARS)) {
                result.add(current.toList())
                current.clear()
                charCount = 0
            }
            current.add(clean)
            charCount += clean.length + 4
        }
        if (current.isNotEmpty()) result.add(current.toList())
        return result
    }

    private fun translateSingleBatch(batch: List<String>): List<String> {
        if (batch.isEmpty()) return emptyList()
        val nonBlankIndices = batch.indices.filter { index ->
            val t = batch[index]
            t.isNotBlank() && LATIN_WORD_RE.containsMatchIn(t)
        }
        if (nonBlankIndices.isEmpty()) return List(batch.size) { "" }
        val toTranslate = nonBlankIndices.map { batch[it] }

        val translatedSub = tryGoogleSingleEndpoint(toTranslate)
            ?: tryGoogleClients5Endpoint(toTranslate)
            ?: tryYoudaoMobileEndpoint(toTranslate)
            ?: return List(batch.size) { "" }

        if (translatedSub.size != toTranslate.size) return List(batch.size) { "" }
        val out = MutableList(batch.size) { "" }
        nonBlankIndices.forEachIndexed { subIdx, origIdx ->
            out[origIdx] = translatedSub[subIdx].trim()
        }
        return out
    }

    private fun tryGoogleSingleEndpoint(lines: List<String>): List<String>? = runCatching {
        val joined = lines.joinToString("\n")
        val encoded = URLEncoder.encode(joined, "UTF-8")
        val url = "https://translate.googleapis.com/translate_a/single?client=dict-chrome-ex&sl=en&tl=zh-CN&dt=t&q=$encoded"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", HttpClientFactory.UA_CHROME)
            .get()
            .build()
        val body = translateClient.newCall(req).execute().use { resp ->
            if (resp.code != 200) return null
            String(resp.body?.bytes() ?: return null, Charsets.UTF_8)
        }
        parseGoogleSingleResponse(body, lines.size)
    }.getOrNull()

    internal fun parseGoogleSingleResponse(rawJson: String, expectedCount: Int): List<String>? = runCatching {
        val outer = JSONArray(rawJson)
        val sentences = outer.optJSONArray(0) ?: return null
        val sb = StringBuilder()
        for (i in 0 until sentences.length()) {
            val seg = sentences.optJSONArray(i)?.optString(0).orEmpty()
            sb.append(seg)
        }
        val split = sb.toString().split('\n').map { it.trim() }
        alignTranslatedCount(split, expectedCount)
    }.getOrNull()

    private fun tryGoogleClients5Endpoint(lines: List<String>): List<String>? = runCatching {
        val joined = lines.joinToString("\n")
        val encoded = URLEncoder.encode(joined, "UTF-8")
        val url = "https://clients5.google.com/translate_a/t?client=dict-chrome-ex&sl=en&tl=zh-CN&q=$encoded"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", HttpClientFactory.UA_CHROME)
            .get()
            .build()
        val body = translateClient.newCall(req).execute().use { resp ->
            if (resp.code != 200) return null
            String(resp.body?.bytes() ?: return null, Charsets.UTF_8)
        }
        val arr = JSONArray(body)
        val text = if (arr.optJSONArray(0) != null) {
            arr.optJSONArray(0)?.optString(0).orEmpty()
        } else {
            arr.optString(0)
        }
        val split = text.split('\n').map { it.trim() }
        alignTranslatedCount(split, lines.size)
    }.getOrNull()

    private fun tryYoudaoMobileEndpoint(lines: List<String>): List<String>? = runCatching {
        val markedInput = lines.mapIndexed { idx, line -> "[${idx + 1}] $line" }.joinToString("\n")
        val form = FormBody.Builder()
            .add("inputtext", markedInput)
            .add("type", "EN2ZH_CN")
            .build()
        val req = Request.Builder()
            .url("https://m.youdao.com/translate")
            .header("User-Agent", HttpClientFactory.UA_ANDROID_SEARCH)
            .post(form)
            .build()
        val html = translateClient.newCall(req).execute().use { resp ->
            if (resp.code != 200) return null
            String(resp.body?.bytes() ?: return null, Charsets.UTF_8)
        }
        parseYoudaoMarkedHtml(html, lines.size)
    }.getOrNull()

    internal fun parseYoudaoMarkedHtml(html: String, expectedCount: Int): List<String>? {
        val ulBody = YOUDAO_UL_RE.find(html)?.groupValues?.get(1) ?: return null
        val combined = YOUDAO_LI_RE.findAll(ulBody)
            .map { LyricParser.cleanTranscriptHtml(it.groupValues[1]).trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
        if (combined.isBlank()) return null

        val matches = NUMBERED_ITEM_RE.findAll(combined).toList()
        if (matches.isEmpty()) {
            return if (expectedCount == 1) listOf(combined.trim()) else null
        }
        val byIndex = HashMap<Int, String>(expectedCount)
        for (i in matches.indices) {
            val num = matches[i].groupValues[1].toIntOrNull() ?: continue
            val start = matches[i].range.last + 1
            val end = if (i + 1 < matches.size) matches[i + 1].range.first else combined.length
            if (start <= end && num in 1..expectedCount) {
                byIndex[num - 1] = combined.substring(start, end).trim()
            }
        }
        if (byIndex.isEmpty()) return null
        return List(expectedCount) { idx -> byIndex[idx].orEmpty() }
    }

    private fun alignTranslatedCount(split: List<String>, expectedCount: Int): List<String>? {
        if (split.size == expectedCount) return split
        val trimmedTrailing = if (split.size == expectedCount + 1 && split.last().isEmpty()) {
            split.dropLast(1)
        } else {
            split
        }
        if (trimmedTrailing.size == expectedCount) return trimmedTrailing
        val nonBlank = split.filter { it.isNotBlank() }
        if (nonBlank.size == expectedCount) return nonBlank
        return null
    }

    private fun buildCacheKey(cacheId: String, originals: List<String>): String {
        val md = MessageDigest.getInstance("SHA-256")
        if (cacheId.isNotBlank()) {
            md.update(cacheId.toByteArray(Charsets.UTF_8))
            md.update(0)
        }
        originals.forEach {
            md.update(it.toByteArray(Charsets.UTF_8))
            md.update('\n'.code.toByte())
        }
        return md.digest().joinToString("") { "%02x".format(it) }.take(32)
    }

    private fun readDiskCache(hashKey: String, expectedCount: Int): List<String>? = runCatching {
        val dir = diskCacheDir ?: return null
        val file = File(dir, "$hashKey.json")
        if (!file.isFile) return null
        val arr = JSONArray(file.readText(Charsets.UTF_8))
        if (arr.length() != expectedCount) return null
        List(expectedCount) { idx -> arr.optString(idx) }.also {
            memoryCache.put(hashKey, it)
        }
    }.getOrNull()

    private fun writeDiskCache(hashKey: String, lines: List<String>) {
        runCatching {
            val dir = diskCacheDir ?: return
            if (!dir.exists()) dir.mkdirs()
            val arr = JSONArray()
            lines.forEach { arr.put(it) }
            val file = File(dir, "$hashKey.json")
            file.writeText(arr.toString(), Charsets.UTF_8)
            val files = dir.listFiles()
            if (files != null && files.size > 120) {
                files.sortedByDescending { it.lastModified() }.drop(100).forEach { it.delete() }
            }
        }
    }
}
