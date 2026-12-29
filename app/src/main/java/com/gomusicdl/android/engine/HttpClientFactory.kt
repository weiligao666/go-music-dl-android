package com.gomusicdl.android.engine

import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit
import kotlin.random.Random

object HttpClientFactory {

    const val UA_CHROME =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36"
    const val UA_CHROME_LEGACY =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/91.0.4472.124 Safari/537.36"
    const val UA_MOBILE_IPHONE =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 9_1 like Mac OS X) AppleWebKit/601.1.46 (KHTML, like Gecko) Version/9.0 Mobile/13B143 Safari/601.1"
    const val UA_MOBILE_KUGOU =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 13_2_3 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/13.0.3 Mobile/15E148 Safari/604.1"
    const val UA_ANDROID_SEARCH =
        "Mozilla/5.0 (Linux; Android 10; SM-G981B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/80.0.3987.162 Mobile Safari/537.36"

    private val CHINA_IP_PREFIXES = arrayOf(
        "116.255", "116.228", "218.192", "124.0",
        "14.132", "183.14", "58.14", "113.116", "120.230"
    )

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    val downloadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    val noRedirectClient: OkHttpClient by lazy {
        client.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    fun randomChinaIp(): String {
        val prefix = CHINA_IP_PREFIXES[Random.nextInt(CHINA_IP_PREFIXES.size)]
        val c = Random.nextInt(1, 255)
        val d = Random.nextInt(1, 255)
        return "$prefix.$c.$d"
    }

    fun randomIpHeaders(): Map<String, String> {
        val ip = randomChinaIp()
        return mapOf("X-Forwarded-For" to ip, "X-Real-IP" to ip)
    }

    fun getBytes(
        url: String,
        headers: Map<String, String> = emptyMap(),
        randomIp: Boolean = false,
        okHttp: OkHttpClient = client,
        accept2xx: Boolean = false,
    ): ByteArray {
        val req = buildRequest(url, headers, randomIp).get().build()
        okHttp.newCall(req).execute().use { resp ->
            val ok = if (accept2xx) resp.code in 200..299 else resp.code == 200
            if (!ok) throw IOException("HTTP ${resp.code} for $url")
            return resp.body?.bytes() ?: ByteArray(0)
        }
    }

    fun getString(
        url: String,
        headers: Map<String, String> = emptyMap(),
        randomIp: Boolean = false,
        charset: Charset = Charsets.UTF_8,
        accept2xx: Boolean = false,
    ): String {
        return String(getBytes(url, headers, randomIp, accept2xx = accept2xx), charset)
    }

    fun getResponse(
        url: String,
        headers: Map<String, String> = emptyMap(),
        randomIp: Boolean = false,
        okHttp: OkHttpClient = client,
    ): Response {
        val req = buildRequest(url, headers, randomIp).get().build()
        return okHttp.newCall(req).execute()
    }

    fun postForm(
        url: String,
        formParams: Map<String, String>,
        headers: Map<String, String> = emptyMap(),
        randomIp: Boolean = false,
        deadlineNs: Long? = null,
    ): Pair<String, List<String>> {
        val bodyBuilder = FormBody.Builder()
        for ((k, v) in formParams) bodyBuilder.add(k, v)
        val req = buildRequest(url, headers, randomIp)
            .post(bodyBuilder.build())
            .build()
        val call = client.newCall(req)
        if (deadlineNs != null) call.timeout().deadlineNanoTime(deadlineNs)
        call.execute().use { resp ->
            if (resp.code != 200) throw IOException("HTTP ${resp.code} for $url")
            val text = resp.body?.string() ?: ""
            return text to resp.headers("Set-Cookie")
        }
    }

    fun postRaw(
        url: String,
        rawBody: String,
        contentType: String = "application/json; charset=utf-8",
        headers: Map<String, String> = emptyMap(),
        randomIp: Boolean = false,
    ): ByteArray {
        val body = rawBody.toRequestBody(contentType.toMediaType())
        val req = buildRequest(url, headers, randomIp)
            .post(body)
            .build()
        client.newCall(req).execute().use { resp ->
            if (resp.code !in 200..299) throw IOException("HTTP ${resp.code} for $url")
            return resp.body?.bytes() ?: ByteArray(0)
        }
    }

    fun postJson(
        url: String,
        jsonBody: String,
        headers: Map<String, String> = emptyMap(),
        randomIp: Boolean = false,
    ): String {
        return String(postRaw(url, jsonBody, "application/json; charset=utf-8", headers, randomIp), Charsets.UTF_8)
    }

    fun headOk(url: String, headers: Map<String, String> = emptyMap()): Boolean {
        return try {
            val req = buildRequest(url, headers, randomIp = false).head().build()
            client.newCall(req).execute().use { it.code in 200..299 }
        } catch (_: Exception) {
            false
        }
    }

    fun probeRange64(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): Pair<ByteArray, Long>? {
        return try {
            val allHeaders = headers.toMutableMap()
            allHeaders["Range"] = "bytes=0-63"
            val probeClient = client.newBuilder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
            val req = buildRequest(url, allHeaders, randomIp = false).get().build()
            probeClient.newCall(req).execute().use { resp ->
                if (resp.code !in 200..299) return null
                val stream = resp.body?.byteStream() ?: return null
                val buf = ByteArray(64)
                var read = 0
                while (read < buf.size) {
                    val n = stream.read(buf, read, buf.size - read)
                    if (n <= 0) break
                    read += n
                }
                if (read <= 0) return null
                val contentRange = resp.header("Content-Range").orEmpty()
                val totalSize = Regex("/(\\d+)$").find(contentRange)?.groupValues?.get(1)?.toLongOrNull()
                    ?: resp.header("Content-Length")?.toLongOrNull()
                    ?: 0L
                buf.copyOf(read) to totalSize
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun buildRequest(
        url: String,
        headers: Map<String, String>,
        randomIp: Boolean,
    ): Request.Builder {
        val builder = Request.Builder().url(url)
        var hasUa = false
        for ((k, v) in headers) {
            if (v.isBlank() && k.equals("Cookie", ignoreCase = true)) continue
            if (k.equals("User-Agent", ignoreCase = true)) hasUa = true
            builder.header(k, v)
        }
        if (!hasUa) {
            builder.header("User-Agent", UA_CHROME_LEGACY)
        }
        if (randomIp) {
            val ip = randomChinaIp()
            builder.header("X-Forwarded-For", ip)
            builder.header("X-Real-IP", ip)
        }
        return builder
    }

    fun urlEncode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    fun parseCookieMap(cookie: String): MutableMap<String, String> {
        val map = linkedMapOf<String, String>()
        cookie.split(';').forEach { part ->
            val trimmed = part.trim()
            if (trimmed.isEmpty()) return@forEach
            val idx = trimmed.indexOf('=')
            if (idx > 0) {
                val k = trimmed.substring(0, idx).trim()
                val v = trimmed.substring(idx + 1).trim()
                if (k.isNotEmpty()) map[k] = v
            }
        }
        return map
    }

    fun parseSetCookieHeaders(headers: List<String>): MutableMap<String, String> {
        val map = linkedMapOf<String, String>()
        headers.forEach { header ->
            val firstPart = header.substringBefore(';').trim()
            val idx = firstPart.indexOf('=')
            if (idx > 0) {
                val k = firstPart.substring(0, idx).trim()
                val v = firstPart.substring(idx + 1).trim()
                if (k.isNotEmpty()) map[k] = v
            }
        }
        return map
    }

    fun joinCookieMap(map: Map<String, String>): String =
        map.entries
            .filter { it.key.isNotBlank() && it.value.isNotBlank() }
            .sortedBy { it.key }
            .joinToString("; ") { "${it.key}=${it.value}" }

    fun unwrapJsonp(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) return trimmed
        val start = trimmed.indexOf('(')
        val end = trimmed.lastIndexOf(')')
        return if (start >= 0 && end > start) trimmed.substring(start + 1, end).trim() else trimmed
    }

    fun htmlUnescape(input: String): String {
        if (input.isEmpty() || !input.contains('&')) return input
        var s = input
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#34;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
            .replace("&#10;", "\n")
            .replace("&#13;", "\r")
        s = Regex("&#(\\d+);").replace(s) { m ->
            val code = m.groupValues[1].toIntOrNull()
            if (code != null && code in 1..0xFFFF) code.toChar().toString() else m.value
        }
        s = Regex("&#[xX]([0-9a-fA-F]+);").replace(s) { m ->
            val code = m.groupValues[1].toIntOrNull(16)
            if (code != null && code in 1..0xFFFF) code.toChar().toString() else m.value
        }
        return s
    }

    fun stripHtmlTags(input: String): String =
        htmlUnescape(input).replace(Regex("<[^>]*>"), "").trim()

    fun sanitizeFilename(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t]"), "_").trim()
        return cleaned.ifEmpty { "unknown" }
    }

    fun decodeUtf8OrGb18030(bytes: ByteArray): String {
        val utf8 = String(bytes, Charsets.UTF_8)
        return if (!utf8.contains('\uFFFD')) {
            utf8
        } else {
            try {
                String(bytes, Charset.forName("GB18030"))
            } catch (_: Exception) {
                utf8
            }
        }
    }
}
