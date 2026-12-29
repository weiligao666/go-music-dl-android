package com.gomusicdl.android.data

import com.gomusicdl.android.engine.HttpClientFactory
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal data class JamendoFavoritePlan(
    val userId: String,
    val userName: String,
    val toImport: List<Song>,
    val toUpload: List<Song>,
)

internal data class JamendoFavoriteSnapshot(val id: String, val name: String, val tracks: List<Song>) {
    fun plan(local: List<Song>): JamendoFavoritePlan {
        val own = local.filter {
            it.source == MusicSource.JAMENDO.id && !it.isLocal && it.id.matches(Regex("[1-9][0-9]{0,17}"))
        }.distinctBy { it.id }
        val ids = own.mapTo(hashSetOf()) { it.id }
        val remote = tracks.mapTo(hashSetOf()) { it.id }
        return JamendoFavoritePlan(id, "$name ($id)", tracks.filterNot { it.id in ids }, own.filterNot { it.id in remote })
    }
}

internal interface JamendoFavoriteApi {
    fun page(offset: Int): JSONObject
    fun add(trackId: String)
}

// Credentials belong to this dialog only. No account cookies, redirects, logging or HTTP cache.
private class JamendoOAuth(private val clientId: String, private val token: String) : JamendoFavoriteApi {
    private val client = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(15, TimeUnit.SECONDS).build()

    private fun json(request: Request): JSONObject {
        require(clientId.isNotBlank() && token.isNotBlank())
        return client.newCall(request).execute().use {
            check(it.isSuccessful)
            JSONObject(it.body?.string().orEmpty()).also(::checkJamendoStatus)
        }
    }

    override fun page(offset: Int): JSONObject {
        val url = "https://api.jamendo.com/v3.0/users/tracks/".toHttpUrl().newBuilder()
            .addQueryParameter("client_id", clientId).addQueryParameter("access_token", token)
            .addQueryParameter("relation", "favorite").addQueryParameter("format", "json")
            .addQueryParameter("limit", "200").addQueryParameter("offset", offset.toString()).build()
        return json(Request.Builder().url(url).header("Cache-Control", "no-store").build())
    }

    override fun add(trackId: String) {
        val body = FormBody.Builder().add("client_id", clientId).add("access_token", token)
            .add("format", "json").add("track_id", trackId).build()
        json(Request.Builder().url("https://api.jamendo.com/v3.0/setuser/favorite/").post(body).build())
    }
}

private fun checkJamendoStatus(root: JSONObject) {
    val header = root.getJSONObject("headers")
    check(header.optString("status") == "success" && header.optInt("code", -1) == 0)
}

internal suspend fun JamendoFavoriteApi.readFavorites(): JamendoFavoriteSnapshot {
    val tracks = linkedMapOf<String, Song>()
    var owner = ""
    var display = ""
    var offset = 0
    while (true) {
        currentCoroutineContext().ensureActive()
        val root = page(offset)
        checkJamendoStatus(root)
        val results = root.getJSONArray("results")
        if (results.length() == 0 && offset > 0) break
        check(results.length() == 1)
        val user = results.getJSONObject(0)
        val id = user.optLong("id").also { check(it > 0) }.toString()
        if (owner.isEmpty()) {
            owner = id
            display = user.optString("dispname").ifBlank { user.optString("name") }.ifBlank { "Jamendo" }
        }
        check(owner == id)
        val list = user.getJSONArray("tracks")
        val before = tracks.size
        for (index in 0 until list.length()) {
            val row = list.getJSONObject(index)
            val trackId = row.optLong("id").also { check(it > 0) }.toString()
            val flag = row.optJSONObject("relations")?.optString("favorite").orEmpty()
            check(flag.isEmpty() || flag == "1" || flag == "true")
            val title = row.getString("name").trim()
            check(title.isNotEmpty())
            tracks[trackId] = Song(
                id = trackId, name = HttpClientFactory.htmlUnescape(title),
                artist = HttpClientFactory.htmlUnescape(row.optString("artist_name")),
                album = row.optString("album_name"), albumId = row.optString("album_id"),
                duration = row.optInt("duration").coerceAtLeast(0),
                cover = row.optString("image").takeIf { it.startsWith("https://usercontent.jamendo.com/") }.orEmpty(),
                link = "https://www.jamendo.com/track/$trackId", source = MusicSource.JAMENDO.id,
            )
        }
        if (list.length() < 200) break
        check(tracks.size > before)
        offset += list.length()
    }
    return JamendoFavoriteSnapshot(owner, display, tracks.values.toList())
}

internal class JamendoFavoritesSync(
    private val api: JamendoFavoriteApi,
    private val local: () -> List<Song>,
    private val addLocal: (List<Song>) -> Int,
) {
    constructor(clientId: String, accessToken: String, repository: AppRepository) : this(
        JamendoOAuth(clientId.trim(), accessToken.trim()), { repository.favorites.value }, repository::addFavoritesBatch,
    )
    private var pending: JamendoFavoritePlan? = null

    suspend fun preview(): JamendoFavoritePlan {
        pending = null
        val account = withContext(Dispatchers.IO) { api.readFavorites() }
        return account.plan(local()).also { pending = it }
    }

    suspend fun apply(plan: JamendoFavoritePlan, upload: Boolean): String {
        check(plan === pending)
        pending = null
        val current = withContext(Dispatchers.IO) { api.readFavorites() }
        check(current.id == plan.userId)
        val fresh = current.plan(local())
        val approvedImports = plan.toImport.mapTo(hashSetOf()) { it.id }
        val imported = addLocal(fresh.toImport.filter { it.id in approvedImports })
        val summary = "本机新增 $imported 首"
        if (!upload) return summary
        val approvedUploads = plan.toUpload.mapTo(hashSetOf()) { it.id }
        val additions = fresh.toUpload.filter { it.id in approvedUploads }
        if (additions.isEmpty()) return "$summary，平台无需新增"
        return withContext(Dispatchers.IO) {
            try {
                for (song in additions) {
                    currentCoroutineContext().ensureActive()
                    api.add(song.id)
                }
                // The write API may accept a nonexistent ID. Count only IDs found on re-read.
                val confirmed = api.readFavorites()
                check(confirmed.id == plan.userId)
                val ids = confirmed.tracks.mapTo(hashSetOf()) { it.id }
                val count = additions.count { it.id in ids }
                "$summary，Jamendo 已确认 $count / ${additions.size} 首"
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                "$summary，平台写入或复核中断。请重新预览核对，部分收藏可能已写入。"
            }
        }
    }
}
