package com.gomusicdl.android.data

import android.content.Context
import com.gomusicdl.android.model.AppIconPreset
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.DesktopLyricsCardStep
import com.gomusicdl.android.model.DownloadDirMode
import com.gomusicdl.android.model.DownloadStatus
import com.gomusicdl.android.model.DownloadTask
import com.gomusicdl.android.model.ListeningStats
import com.gomusicdl.android.model.LocalCollection
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.PlayMode
import com.gomusicdl.android.model.PlatformListenStat
import com.gomusicdl.android.model.PlatformListenSyncStatus
import com.gomusicdl.android.model.Playlist
import com.gomusicdl.android.model.SavedPlaybackState
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.model.SplashCoverMode
import com.gomusicdl.android.model.ThemeMode
import com.gomusicdl.android.model.WebDavConfig
import com.gomusicdl.android.player.DesktopLyricsCycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class AppRepository(private val context: Context) {

    private val prefs = context.getSharedPreferences("go_music_dl_prefs", Context.MODE_PRIVATE)
    private val cookiePrefs = context.getSharedPreferences("go_music_dl_cookies", Context.MODE_PRIVATE)
    private val dataDir: File by lazy { File(context.filesDir, "library").apply { mkdirs() } }

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _cookies = MutableStateFlow(loadAllCookies())
    val cookies: StateFlow<Map<String, String>> = _cookies.asStateFlow()

    private val _searchHistory = MutableStateFlow(loadSearchHistory())
    val searchHistory: StateFlow<List<String>> = _searchHistory.asStateFlow()

    private val _favorites = MutableStateFlow(loadSongList("favorites.json"))
    val favorites: StateFlow<List<Song>> = _favorites.asStateFlow()

    private val _recentPlayed = MutableStateFlow(loadSongList("recent.json"))
    val recentPlayed: StateFlow<List<Song>> = _recentPlayed.asStateFlow()

    private val _collections = MutableStateFlow(loadCollections())
    val collections: StateFlow<List<LocalCollection>> = _collections.asStateFlow()

    private val _boundPlaylists = MutableStateFlow(loadBoundPlaylists())
    val boundPlaylists: StateFlow<List<Playlist>> = _boundPlaylists.asStateFlow()

    private val _listeningStats = MutableStateFlow(loadListeningStats())
    val listeningStats: StateFlow<ListeningStats> = _listeningStats.asStateFlow()

    @Volatile
    private var lastListeningSaveMs: Long = 0L

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val previous = _settings.value
        storeSettings(DesktopLyricsCycle.normalize(previous, transform(previous)))
    }

    internal fun setDesktopLyricsCardStep(step: DesktopLyricsCardStep) {
        storeSettings(DesktopLyricsCycle.withStep(_settings.value, step))
    }

    private fun storeSettings(updated: AppSettings) {
        _settings.value = updated
        saveSettings(updated)
    }

    private fun loadSettings(): AppSettings {
        val sourcesStr = prefs.getString("selected_sources", null)
        val sources = if (sourcesStr != null) {
            sourcesStr.split(',').filter { it.isNotBlank() }.toSet()
        } else {
            MusicSource.defaultSearchSources.map { it.id }.toSet()
        }
        val lyricsEnabled = prefs.getBoolean("desktop_lyrics_enabled", false)
        val lyricsLocked = lyricsEnabled && prefs.getBoolean("desktop_lyrics_locked", false)
        val lyricsCloseNext = lyricsEnabled && !lyricsLocked && prefs.getBoolean("desktop_lyrics_close_next", false)
        return AppSettings(
            defaultQuality = AudioQuality.normalize(prefs.getString("default_quality", "auto")),
            filenameTemplate = prefs.getString("filename_template", "{artist} - {name}") ?: "{artist} - {name}",
            exportLyricsLrc = prefs.getBoolean("export_lyrics_lrc", true),
            embedMetadata = prefs.getBoolean("embed_metadata", true),
            skipExistingFiles = prefs.getBoolean("skip_existing_files", true),
            downloadDirMode = DownloadDirMode.fromValue(prefs.getString("download_dir_mode", "music")),
            autoSwitchSource = prefs.getBoolean("auto_switch_source", true),
            filterVersionKeywords = prefs.getBoolean("filter_version_keywords", false),
            versionFilterKeywords = prefs.getString("version_filter_keywords", "Live, Remix, Demo, DJ, 伴奏")
                ?: "Live, Remix, Demo, DJ, 伴奏",
            filterShortTracks = prefs.getBoolean("filter_short_tracks", false),
            maxConcurrentDownloads = prefs.getInt("max_concurrent_downloads", 3).coerceIn(1, 5),
            lyricFontSizeSp = prefs.getInt("lyric_font_size", 18).coerceIn(14, 28),
            desktopLyricsEnabled = lyricsEnabled,
            desktopLyricsLocked = lyricsLocked,
            desktopLyricsCloseOnNextTap = lyricsCloseNext,
            desktopLyricsFontSizeSp = prefs.getInt("desktop_lyrics_font_size", 20).coerceIn(14, 32),
            desktopLyricsColor = prefs.getLong("desktop_lyrics_color", 0xFFEF4444L),
            desktopLyricsShowTranslation = prefs.getBoolean("desktop_lyrics_show_trans", true),
            desktopLyricsYOffset = prefs.getInt("desktop_lyrics_y_offset", 180),
            themeMode = ThemeMode.fromValue(prefs.getString("theme_mode", "system")),
            appIconPreset = AppIconPreset.fromValue(prefs.getString("app_icon_preset", "girl")),
            splashCoverMode = SplashCoverMode.fromValue(prefs.getString("splash_cover_mode", "girl")),
            customSplashPath = prefs.getString("custom_splash_path", "").orEmpty(),
            customAppName = prefs.getString("custom_app_name", "").orEmpty(),
            webDav = WebDavConfig(
                enabled = prefs.getBoolean("webdav_enabled", false),
                url = prefs.getString("webdav_url", "").orEmpty(),
                username = prefs.getString("webdav_user", "").orEmpty(),
                password = prefs.getString("webdav_pass", "").orEmpty(),
                remoteDir = prefs.getString("webdav_dir", "music-dl").orEmpty().ifBlank { "music-dl" },
            ),
            sodaSignerUrl = prefs.getString("soda_signer_url", "").orEmpty(),
            sodaSignerToken = prefs.getString("soda_signer_token", "").orEmpty(),
            selectedSearchSources = sources,
        )
    }

    private fun saveSettings(s: AppSettings) {
        prefs.edit()
            .putString("default_quality", s.defaultQuality.value)
            .putString("filename_template", s.filenameTemplate)
            .putBoolean("export_lyrics_lrc", s.exportLyricsLrc)
            .putBoolean("embed_metadata", s.embedMetadata)
            .putBoolean("skip_existing_files", s.skipExistingFiles)
            .putString("download_dir_mode", s.downloadDirMode.value)
            .putBoolean("auto_switch_source", s.autoSwitchSource)
            .putBoolean("filter_version_keywords", s.filterVersionKeywords)
            .putString("version_filter_keywords", s.versionFilterKeywords)
            .putBoolean("filter_short_tracks", s.filterShortTracks)
            .putInt("max_concurrent_downloads", s.maxConcurrentDownloads)
            .putInt("lyric_font_size", s.lyricFontSizeSp)
            .putBoolean("desktop_lyrics_enabled", s.desktopLyricsEnabled)
            .putBoolean("desktop_lyrics_locked", s.desktopLyricsLocked)
            .putBoolean("desktop_lyrics_close_next", s.desktopLyricsCloseOnNextTap)
            .putInt("desktop_lyrics_font_size", s.desktopLyricsFontSizeSp)
            .putLong("desktop_lyrics_color", s.desktopLyricsColor)
            .putBoolean("desktop_lyrics_show_trans", s.desktopLyricsShowTranslation)
            .putInt("desktop_lyrics_y_offset", s.desktopLyricsYOffset)
            .putString("theme_mode", s.themeMode.value)
            .putString("app_icon_preset", s.appIconPreset.value)
            .putString("splash_cover_mode", s.splashCoverMode.value)
            .putString("custom_splash_path", s.customSplashPath)
            .putString("custom_app_name", s.customAppName)
            .putBoolean("webdav_enabled", s.webDav.enabled)
            .putString("webdav_url", s.webDav.url)
            .putString("webdav_user", s.webDav.username)
            .putString("webdav_pass", s.webDav.password)
            .putString("webdav_dir", s.webDav.remoteDir)
            .putString("soda_signer_url", s.sodaSignerUrl)
            .putString("soda_signer_token", s.sodaSignerToken)
            .putString("selected_sources", s.selectedSearchSources.joinToString(","))
            .apply()
    }

    private fun loadAllCookies(): Map<String, String> {
        val map = linkedMapOf<String, String>()
        MusicSource.onlineSources.forEach { src ->
            val v = cookiePrefs.getString(src.id, "").orEmpty().trim()
            if (v.isNotEmpty()) map[src.id] = v
        }
        return map
    }

    fun setCookie(sourceId: String, cookie: String) {
        val cleaned = cookie.trim()
        if (cleaned.isEmpty()) {
            cookiePrefs.edit().remove(sourceId).apply()
            _cookies.value = _cookies.value - sourceId
        } else {
            cookiePrefs.edit().putString(sourceId, cleaned).apply()
            _cookies.value = _cookies.value + (sourceId to cleaned)
        }
    }

    fun addSearchHistory(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        val next = (listOf(q) + _searchHistory.value.filterNot { it.equals(q, ignoreCase = true) }).take(20)
        _searchHistory.value = next
        val arr = JSONArray()
        next.forEach { arr.put(it) }
        prefs.edit().putString("search_history", arr.toString()).apply()
    }

    fun clearSearchHistory() {
        _searchHistory.value = emptyList()
        prefs.edit().remove("search_history").apply()
    }

    private fun loadSearchHistory(): List<String> {
        val raw = prefs.getString("search_history", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        }.getOrDefault(emptyList())
    }

    fun toggleFavorite(song: Song): Boolean {
        val current = _favorites.value
        val exists = current.any { it.uniqueKey == song.uniqueKey }
        val next = if (exists) current.filterNot { it.uniqueKey == song.uniqueKey } else listOf(song) + current
        _favorites.value = next
        saveSongList("favorites.json", next)
        return !exists
    }

    fun isFavorite(song: Song?): Boolean {
        if (song == null) return false
        return _favorites.value.any { it.uniqueKey == song.uniqueKey }
    }

    fun recordPlayed(song: Song) {
        val next = (listOf(song) + _recentPlayed.value.filterNot { it.uniqueKey == song.uniqueKey }).take(100)
        _recentPlayed.value = next
        saveSongList("recent.json", next)
    }

    fun reorderFavorites(songs: List<Song>) {
        _favorites.value = songs
        saveSongList("favorites.json", songs)
    }

    fun reorderRecentPlayed(songs: List<Song>) {
        _recentPlayed.value = songs
        saveSongList("recent.json", songs)
    }

    // --- Local Collections (自建歌单) ---

    fun createCollection(name: String, description: String = "", songs: List<Song> = emptyList()): LocalCollection {
        val id = System.currentTimeMillis()
        val col = LocalCollection(
            id = id,
            name = name.trim().ifEmpty { "新建歌单" },
            description = description.trim(),
            cover = songs.firstOrNull()?.cover.orEmpty(),
            trackCount = songs.size,
            createdAt = id,
        )
        saveSongList("col_$id.json", songs)
        val next = listOf(col) + _collections.value
        _collections.value = next
        saveCollections(next)
        return col
    }

    fun deleteCollection(collectionId: Long) {
        File(dataDir, "col_$collectionId.json").delete()
        val next = _collections.value.filterNot { it.id == collectionId }
        _collections.value = next
        saveCollections(next)
    }

    fun getCollectionSongs(collectionId: Long): List<Song> = loadSongList("col_$collectionId.json")

    fun addSongToCollection(collectionId: Long, song: Song) {
        val cur = getCollectionSongs(collectionId)
        if (cur.any { it.uniqueKey == song.uniqueKey }) return
        val nextSongs = listOf(song) + cur
        saveSongList("col_$collectionId.json", nextSongs)
        updateCollectionMeta(collectionId, nextSongs)
    }

    fun removeSongFromCollection(collectionId: Long, songKey: String) {
        val nextSongs = getCollectionSongs(collectionId).filterNot { it.uniqueKey == songKey }
        saveSongList("col_$collectionId.json", nextSongs)
        updateCollectionMeta(collectionId, nextSongs)
    }

    fun reorderCollectionSongs(collectionId: Long, songs: List<Song>) {
        saveSongList("col_$collectionId.json", songs)
        updateCollectionMeta(collectionId, songs)
    }

    private fun updateCollectionMeta(collectionId: Long, songs: List<Song>) {
        val next = _collections.value.map { col ->
            if (col.id == collectionId) {
                col.copy(
                    trackCount = songs.size,
                    cover = col.cover.ifBlank { songs.firstOrNull()?.cover.orEmpty() },
                )
            } else col
        }
        _collections.value = next
        saveCollections(next)
    }

    private fun loadCollections(): List<LocalCollection> {
        val file = File(dataDir, "collections.json")
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                LocalCollection(
                    id = obj.optLong("id"),
                    name = obj.optString("name"),
                    description = obj.optString("description"),
                    cover = obj.optString("cover"),
                    trackCount = obj.optInt("trackCount"),
                    createdAt = obj.optLong("createdAt"),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun saveCollections(list: List<LocalCollection>) {
        val arr = JSONArray()
        list.forEach { c ->
            arr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("name", c.name)
                    .put("description", c.description)
                    .put("cover", c.cover)
                    .put("trackCount", c.trackCount)
                    .put("createdAt", c.createdAt)
            )
        }
        File(dataDir, "collections.json").writeText(arr.toString())
    }

    // --- Bound Platform Playlists (通过分享链接绑定的平台歌单) ---

    fun addBoundPlaylist(playlist: Playlist) {
        val marked = playlist.copy(extra = playlist.extra + ("bound" to "true"))
        val key = "${marked.source}::${marked.id}"
        val next = listOf(marked) + _boundPlaylists.value.filterNot { "${it.source}::${it.id}" == key }
        _boundPlaylists.value = next
        saveBoundPlaylists(next)
    }

    fun removeBoundPlaylist(sourceId: String, playlistId: String) {
        val key = "$sourceId::$playlistId"
        val next = _boundPlaylists.value.filterNot { "${it.source}::${it.id}" == key }
        if (next.size != _boundPlaylists.value.size) {
            _boundPlaylists.value = next
            saveBoundPlaylists(next)
        }
    }

    fun updateBoundPlaylistMeta(playlist: Playlist) {
        val key = "${playlist.source}::${playlist.id}"
        if (_boundPlaylists.value.none { "${it.source}::${it.id}" == key }) return
        val marked = playlist.copy(extra = playlist.extra + ("bound" to "true"))
        val next = _boundPlaylists.value.map { if ("${it.source}::${it.id}" == key) marked else it }
        _boundPlaylists.value = next
        saveBoundPlaylists(next)
    }

    private fun loadBoundPlaylists(): List<Playlist> {
        val file = File(dataDir, "bound_playlists.json")
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                val id = obj.optString("id").trim()
                val src = obj.optString("source").trim()
                if (id.isEmpty() || src.isEmpty()) return@mapNotNull null
                val extraMap = mutableMapOf<String, String>("bound" to "true")
                obj.optJSONObject("extra")?.let { ex ->
                    for (k in ex.keys()) extraMap[k] = ex.optString(k)
                }
                Playlist(
                    id = id,
                    name = obj.optString("name"),
                    cover = obj.optString("cover"),
                    trackCount = obj.optInt("trackCount"),
                    playCount = obj.optLong("playCount"),
                    creator = obj.optString("creator"),
                    description = obj.optString("description"),
                    source = src,
                    link = obj.optString("link"),
                    isAlbum = obj.optBoolean("isAlbum", false),
                    extra = extraMap,
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun saveBoundPlaylists(list: List<Playlist>) {
        runCatching {
            val arr = JSONArray()
            list.forEach { p ->
                val extraObj = JSONObject()
                (p.extra + ("bound" to "true")).forEach { (k, v) -> extraObj.put(k, v) }
                arr.put(
                    JSONObject()
                        .put("id", p.id)
                        .put("name", p.name)
                        .put("cover", p.cover)
                        .put("trackCount", p.trackCount)
                        .put("playCount", p.playCount)
                        .put("creator", p.creator)
                        .put("description", p.description)
                        .put("source", p.source)
                        .put("link", p.link)
                        .put("isAlbum", p.isAlbum)
                        .put("extra", extraObj)
                )
            }
            File(dataDir, "bound_playlists.json").writeText(arr.toString())
        }
    }

    // --- Listening Duration Stats (本机听歌时长 + 四平台同步累加) ---

    @Synchronized
    fun addLocalListenSeconds(
        deltaSeconds: Long,
        sourceId: String,
        nowMs: Long = System.currentTimeMillis(),
        forcePersist: Boolean = false,
    ) {
        if (deltaSeconds <= 0L) {
            if (forcePersist) saveListeningStats(_listeningStats.value)
            return
        }
        val dateKey = ListeningStats.dateKeyFor(nowMs)
        val next = _listeningStats.value.withLocalDelta(deltaSeconds, sourceId, dateKey)
        _listeningStats.value = next
        if (forcePersist || nowMs - lastListeningSaveMs >= 10_000L) {
            lastListeningSaveMs = nowMs
            saveListeningStats(next)
        }
    }

    @Synchronized
    fun flushListeningStats() {
        lastListeningSaveMs = System.currentTimeMillis()
        saveListeningStats(_listeningStats.value)
    }

    @Synchronized
    fun updatePlatformListenStat(stat: PlatformListenStat) {
        val next = _listeningStats.value.withPlatformStat(stat)
        _listeningStats.value = next
        lastListeningSaveMs = System.currentTimeMillis()
        saveListeningStats(next)
    }

    @Synchronized
    fun setManualPlatformListenSeconds(sourceId: String, manualSeconds: Long) {
        val next = _listeningStats.value.withManualPlatformSeconds(sourceId, manualSeconds)
        _listeningStats.value = next
        lastListeningSaveMs = System.currentTimeMillis()
        saveListeningStats(next)
    }

    @Synchronized
    fun setPlatformIncludedInTotal(sourceId: String, included: Boolean) {
        val next = _listeningStats.value.withPlatformIncluded(sourceId, included)
        _listeningStats.value = next
        lastListeningSaveMs = System.currentTimeMillis()
        saveListeningStats(next)
    }

    @Synchronized
    fun setLocalIncludedInTotal(included: Boolean) {
        val next = _listeningStats.value.copy(includeLocalInTotal = included)
        _listeningStats.value = next
        lastListeningSaveMs = System.currentTimeMillis()
        saveListeningStats(next)
    }

    @Synchronized
    fun resetLocalListenStats() {
        val next = _listeningStats.value.copy(
            localTotalSeconds = 0L,
            todayDate = ListeningStats.dateKeyFor(),
            todayLocalSeconds = 0L,
            localBySourceSeconds = emptyMap(),
        )
        _listeningStats.value = next
        lastListeningSaveMs = System.currentTimeMillis()
        saveListeningStats(next)
    }

    private fun loadListeningStats(): ListeningStats {
        val file = File(dataDir, "listening_stats.json")
        if (!file.exists()) return ListeningStats()
        return runCatching {
            val obj = JSONObject(file.readText())
            val bySource = linkedMapOf<String, Long>()
            obj.optJSONObject("localBySourceSeconds")?.let { mapObj ->
                for (k in mapObj.keys()) {
                    val v = mapObj.optLong(k, 0L)
                    if (v > 0L) bySource[k] = v
                }
            }
            val platforms = ListeningStats.defaultPlatforms().toMutableMap()
            obj.optJSONObject("platforms")?.let { pObj ->
                for (k in pObj.keys()) {
                    val item = pObj.optJSONObject(k) ?: continue
                    val srcId = item.optString("sourceId", k).trim()
                    if (srcId.isEmpty()) continue
                    platforms[srcId] = PlatformListenStat(
                        sourceId = srcId,
                        syncedSeconds = item.optLong("syncedSeconds", 0L).coerceAtLeast(0L),
                        manualSeconds = item.optLong("manualSeconds", -1L),
                        includeInTotal = item.optBoolean("includeInTotal", true),
                        listenSongsCount = item.optLong("listenSongsCount", 0L).coerceAtLeast(0L),
                        levelText = item.optString("levelText"),
                        accountName = item.optString("accountName"),
                        lastSyncedAtMs = item.optLong("lastSyncedAtMs", 0L),
                        status = PlatformListenSyncStatus.fromId(item.optString("status")),
                        message = item.optString("message"),
                    )
                }
            }
            ListeningStats(
                localTotalSeconds = obj.optLong("localTotalSeconds", 0L).coerceAtLeast(0L),
                todayDate = obj.optString("todayDate"),
                todayLocalSeconds = obj.optLong("todayLocalSeconds", 0L).coerceAtLeast(0L),
                localBySourceSeconds = bySource,
                includeLocalInTotal = obj.optBoolean("includeLocalInTotal", true),
                platforms = platforms,
            )
        }.getOrDefault(ListeningStats())
    }

    @Synchronized
    private fun saveListeningStats(stats: ListeningStats) {
        runCatching {
            val bySourceObj = JSONObject()
            stats.localBySourceSeconds.forEach { (k, v) -> if (v > 0L) bySourceObj.put(k, v) }
            val platformsObj = JSONObject()
            stats.orderedPlatforms().forEach { p ->
                platformsObj.put(
                    p.sourceId,
                    JSONObject()
                        .put("sourceId", p.sourceId)
                        .put("syncedSeconds", p.syncedSeconds)
                        .put("manualSeconds", p.manualSeconds)
                        .put("includeInTotal", p.includeInTotal)
                        .put("listenSongsCount", p.listenSongsCount)
                        .put("levelText", p.levelText)
                        .put("accountName", p.accountName)
                        .put("lastSyncedAtMs", p.lastSyncedAtMs)
                        .put("status", p.status.id)
                        .put("message", p.message)
                )
            }
            val root = JSONObject()
                .put("localTotalSeconds", stats.localTotalSeconds)
                .put("todayDate", stats.todayDate)
                .put("todayLocalSeconds", stats.todayLocalSeconds)
                .put("localBySourceSeconds", bySourceObj)
                .put("includeLocalInTotal", stats.includeLocalInTotal)
                .put("platforms", platformsObj)
            val tmp = File(dataDir, "listening_stats.json.tmp")
            val target = File(dataDir, "listening_stats.json")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(target)) {
                target.writeText(root.toString())
                tmp.delete()
            }
        }
    }

    private fun loadSongList(filename: String): List<Song> {
        val file = File(dataDir, filename)
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { idx -> arr.optJSONObject(idx)?.let(::jsonToSong) }
        }.getOrDefault(emptyList())
    }

    private fun saveSongList(filename: String, songs: List<Song>) {
        val arr = JSONArray()
        songs.forEach { arr.put(songToJson(it)) }
        File(dataDir, filename).writeText(arr.toString())
    }

    // --- Persistent Download History ---

    fun loadDownloadHistory(): List<DownloadTask> {
        val file = File(dataDir, "downloads.json")
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                val songObj = obj.optJSONObject("song") ?: return@mapNotNull null
                val rawStatus = runCatching { DownloadStatus.valueOf(obj.optString("status")) }
                    .getOrDefault(DownloadStatus.CANCELLED)
                val restoredStatus = if (rawStatus.isActive) DownloadStatus.CANCELLED else rawStatus
                val restoredMsg = if (rawStatus.isActive) {
                    "上次下载未完成，可点击重试"
                } else {
                    obj.optString("message")
                }
                DownloadTask(
                    id = obj.optString("id"),
                    song = jsonToSong(songObj),
                    requestedQuality = obj.optString("requestedQuality", "auto"),
                    status = restoredStatus,
                    progress = if (restoredStatus.isPlayable) 1f else 0f,
                    bytesDownloaded = obj.optLong("bytesDownloaded"),
                    totalBytes = obj.optLong("totalBytes"),
                    savedPath = obj.optString("savedPath"),
                    savedUri = obj.optString("savedUri"),
                    lyricPath = obj.optString("lyricPath"),
                    ext = obj.optString("ext"),
                    message = restoredMsg,
                    warning = obj.optString("warning"),
                    createdAt = obj.optLong("createdAt"),
                )
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun saveDownloadHistory(tasks: List<DownloadTask>) {
        runCatching {
            val arr = JSONArray()
            tasks.take(200).forEach { t ->
                arr.put(
                    JSONObject()
                        .put("id", t.id)
                        .put("song", songToJson(t.song))
                        .put("requestedQuality", t.requestedQuality)
                        .put("status", t.status.name)
                        .put("bytesDownloaded", t.bytesDownloaded)
                        .put("totalBytes", t.totalBytes)
                        .put("savedPath", t.savedPath)
                        .put("savedUri", t.savedUri)
                        .put("lyricPath", t.lyricPath)
                        .put("ext", t.ext)
                        .put("message", t.message)
                        .put("warning", t.warning)
                        .put("createdAt", t.createdAt)
                )
            }
            val tmp = File(dataDir, "downloads.json.tmp")
            val dst = File(dataDir, "downloads.json")
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(dst)) {
                dst.writeText(arr.toString())
                tmp.delete()
            }
        }
    }

    // --- Persistent Playback Queue & Position Resume ---

    fun loadPlaybackState(): SavedPlaybackState {
        val file = File(dataDir, "playback_state.json")
        if (!file.exists()) return SavedPlaybackState()
        return runCatching {
            val obj = JSONObject(file.readText())
            val qArr = obj.optJSONArray("queue") ?: JSONArray()
            val queue = (0 until qArr.length()).mapNotNull { idx -> qArr.optJSONObject(idx)?.let(::jsonToSong) }
            val idx = obj.optInt("currentIndex", -1).let { if (it in queue.indices) it else if (queue.isNotEmpty()) 0 else -1 }
            val currentKey = queue.getOrNull(idx)?.uniqueKey
            val jsonPos = obj.optLong("positionMs", 0L).coerceAtLeast(0L)
            val pos = if (currentKey != null && prefs.getString("playback_position_song_key", null) == currentKey) {
                prefs.getLong("playback_position_ms", jsonPos).coerceAtLeast(0L)
            } else {
                jsonPos
            }
            val mode = runCatching { PlayMode.valueOf(obj.optString("playMode", PlayMode.ORDER.name)) }
                .getOrDefault(PlayMode.ORDER)
            val speed = obj.optDouble("playbackSpeed", 1.0).toFloat().coerceIn(0.5f, 2.0f)
            SavedPlaybackState(
                queue = queue,
                currentIndex = idx,
                positionMs = pos,
                playMode = mode,
                playbackSpeed = speed,
            )
        }.getOrDefault(SavedPlaybackState())
    }

    /** Lightweight periodic position persistence without re-serializing the full queue JSON. */
    fun savePlaybackPosition(songKey: String, positionMs: Long) {
        prefs.edit()
            .putString("playback_position_song_key", songKey)
            .putLong("playback_position_ms", positionMs.coerceAtLeast(0L))
            .apply()
    }

    @Synchronized
    fun savePlaybackState(state: SavedPlaybackState) {
        runCatching {
            val safePos = state.positionMs.coerceAtLeast(0L)
            val currentKey = state.queue.getOrNull(state.currentIndex)?.uniqueKey.orEmpty()
            prefs.edit()
                .putString("playback_position_song_key", currentKey)
                .putLong("playback_position_ms", safePos)
                .apply()
            val obj = JSONObject().apply {
                val arr = JSONArray()
                state.queue.take(300).forEach { arr.put(songToJson(it)) }
                put("queue", arr)
                put("currentIndex", state.currentIndex)
                put("positionMs", safePos)
                put("playMode", state.playMode.name)
                put("playbackSpeed", state.playbackSpeed.toDouble())
            }
            val tmp = File(dataDir, "playback_state.json.tmp")
            val dst = File(dataDir, "playback_state.json")
            tmp.writeText(obj.toString())
            if (!tmp.renameTo(dst)) {
                dst.writeText(obj.toString())
                tmp.delete()
            }
        }
    }

    companion object {
        fun songToJson(s: Song): JSONObject = JSONObject().apply {
            put("id", s.id)
            put("name", s.name)
            put("artist", s.artist)
            put("album", s.album)
            put("albumId", s.albumId)
            put("duration", s.duration)
            put("size", s.size)
            put("bitrate", s.bitrate)
            put("source", s.source)
            put("url", s.url)
            put("ext", s.ext)
            put("cover", s.cover)
            put("link", s.link)
            put("isVip", s.isVip)
            put("isLocal", s.isLocal)
            put("localUri", s.localUri)
            val extraObj = JSONObject()
            s.extra.forEach { (k, v) -> extraObj.put(k, v) }
            put("extra", extraObj)
        }

        fun jsonToSong(obj: JSONObject): Song {
            val extraMap = mutableMapOf<String, String>()
            obj.optJSONObject("extra")?.let { ex ->
                for (k in ex.keys()) extraMap[k] = ex.optString(k)
            }
            return Song(
                id = obj.optString("id"),
                name = obj.optString("name"),
                artist = obj.optString("artist"),
                album = obj.optString("album"),
                albumId = obj.optString("albumId"),
                duration = obj.optInt("duration"),
                size = obj.optLong("size"),
                bitrate = obj.optInt("bitrate"),
                source = obj.optString("source"),
                url = obj.optString("url"),
                ext = obj.optString("ext"),
                cover = obj.optString("cover"),
                link = obj.optString("link"),
                extra = extraMap,
                isVip = obj.optBoolean("isVip"),
                isLocal = obj.optBoolean("isLocal"),
                localUri = obj.optString("localUri"),
            )
        }
    }
}
