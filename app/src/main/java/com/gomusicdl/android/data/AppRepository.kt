package com.gomusicdl.android.data

import android.content.Context
import com.gomusicdl.android.model.AppIconPreset
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.DesktopLyricsCardStep
import com.gomusicdl.android.model.DownloadDirMode
import com.gomusicdl.android.model.DownloadStatus
import com.gomusicdl.android.model.DownloadTask
import com.gomusicdl.android.model.EqPreset
import com.gomusicdl.android.model.ListeningStats
import com.gomusicdl.android.model.LocalCollection
import com.gomusicdl.android.model.LyricOverride
import com.gomusicdl.android.model.LyricSecondaryMode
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

    private val _lyricOffsets = MutableStateFlow(loadLyricOffsets())
    val lyricOffsets: StateFlow<Map<String, Long>> = _lyricOffsets.asStateFlow()

    private val _lyricOverrides = MutableStateFlow(loadLyricOverrides())
    val lyricOverrides: StateFlow<Map<String, LyricOverride>> = _lyricOverrides.asStateFlow()

    private val _lastWebDavBackupMs = MutableStateFlow(prefs.getLong("last_webdav_backup_ms", 0L))
    val lastWebDavBackupMs: StateFlow<Long> = _lastWebDavBackupMs.asStateFlow()

    @Volatile
    private var lastListeningSaveMs: Long = 0L

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val previous = _settings.value
        val candidate = normalizeSettingsRelations(previous, transform(previous))
        storeSettings(DesktopLyricsCycle.normalize(previous, candidate))
    }

    private fun normalizeSettingsRelations(previous: AppSettings, updated: AppSettings): AppSettings {
        val secondaryChanged = updated.desktopLyricsSecondaryMode != previous.desktopLyricsSecondaryMode
        val showTransChanged = updated.desktopLyricsShowTranslation != previous.desktopLyricsShowTranslation
        val syncedDesktop = when {
            secondaryChanged -> updated.copy(
                desktopLyricsShowTranslation = updated.desktopLyricsSecondaryMode != LyricSecondaryMode.OFF,
            )
            showTransChanged -> updated.copy(
                desktopLyricsSecondaryMode = if (updated.desktopLyricsShowTranslation) {
                    if (previous.desktopLyricsSecondaryMode == LyricSecondaryMode.OFF) LyricSecondaryMode.TRANSLATION
                    else previous.desktopLyricsSecondaryMode
                } else {
                    LyricSecondaryMode.OFF
                },
            )
            else -> updated
        }
        return syncedDesktop.copy(
            audioCacheMaxMb = syncedDesktop.audioCacheMaxMb.coerceIn(128, 4096),
            bassBoostStrength = syncedDesktop.bassBoostStrength.coerceIn(0, 1000),
            crossfadeDurationSec = syncedDesktop.crossfadeDurationSec.coerceIn(0, 10),
            eqBandLevelsMb = syncedDesktop.normalizedEqBands,
        )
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
        val desktopShowTrans = prefs.getBoolean("desktop_lyrics_show_trans", true)
        val desktopSecRaw = prefs.getString("desktop_lyrics_secondary_mode", null)
        val desktopSecMode = if (desktopSecRaw != null) {
            LyricSecondaryMode.fromValue(desktopSecRaw)
        } else {
            if (desktopShowTrans) LyricSecondaryMode.TRANSLATION else LyricSecondaryMode.OFF
        }
        val eqPreset = EqPreset.fromValue(prefs.getString("eq_preset", EqPreset.FLAT.value))
        val eqBands = prefs.getString("eq_bands_mb", null)
            ?.split(',')
            ?.mapNotNull { it.trim().toIntOrNull()?.coerceIn(-1200, 1200) }
            ?.takeIf { it.size == 5 }
            ?: eqPreset.bandLevelsMb
        return AppSettings(
            defaultQuality = AudioQuality.normalize(prefs.getString("default_quality", "auto")),
            preferLocalDownloadedPlayback = prefs.getBoolean("prefer_local_downloaded", true),
            separateNetworkQuality = prefs.getBoolean("separate_network_quality", false),
            wifiPlayQuality = AudioQuality.normalize(prefs.getString("wifi_play_quality", "auto")),
            cellularPlayQuality = AudioQuality.normalize(prefs.getString("cellular_play_quality", "standard")),
            wifiOnlyDownload = prefs.getBoolean("wifi_only_download", false),
            audioCacheMaxMb = prefs.getInt("audio_cache_max_mb", 256).coerceIn(128, 4096),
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
            lyricSecondaryMode = LyricSecondaryMode.fromValue(prefs.getString("lyric_secondary_mode", "translation")),
            desktopLyricsEnabled = lyricsEnabled,
            desktopLyricsLocked = lyricsLocked,
            desktopLyricsCloseOnNextTap = lyricsCloseNext,
            desktopLyricsFontSizeSp = prefs.getInt("desktop_lyrics_font_size", 20).coerceIn(14, 32),
            desktopLyricsColor = prefs.getLong("desktop_lyrics_color", 0xFFEF4444L),
            desktopLyricsShowTranslation = desktopSecMode != LyricSecondaryMode.OFF,
            desktopLyricsSecondaryMode = desktopSecMode,
            desktopLyricsYOffset = prefs.getInt("desktop_lyrics_y_offset", 180),
            eqEnabled = prefs.getBoolean("eq_enabled", false),
            eqPreset = eqPreset,
            eqBandLevelsMb = eqBands,
            bassBoostStrength = prefs.getInt("bass_boost_strength", 0).coerceIn(0, 1000),
            volumeLevelingEnabled = prefs.getBoolean("volume_leveling_enabled", false),
            smoothFadeEnabled = prefs.getBoolean("smooth_fade_enabled", true),
            crossfadeDurationSec = prefs.getInt("crossfade_duration_sec", 0).coerceIn(0, 10),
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
            .putBoolean("prefer_local_downloaded", s.preferLocalDownloadedPlayback)
            .putBoolean("separate_network_quality", s.separateNetworkQuality)
            .putString("wifi_play_quality", s.wifiPlayQuality.value)
            .putString("cellular_play_quality", s.cellularPlayQuality.value)
            .putBoolean("wifi_only_download", s.wifiOnlyDownload)
            .putInt("audio_cache_max_mb", s.audioCacheMaxMb)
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
            .putString("lyric_secondary_mode", s.lyricSecondaryMode.value)
            .putBoolean("desktop_lyrics_enabled", s.desktopLyricsEnabled)
            .putBoolean("desktop_lyrics_locked", s.desktopLyricsLocked)
            .putBoolean("desktop_lyrics_close_next", s.desktopLyricsCloseOnNextTap)
            .putInt("desktop_lyrics_font_size", s.desktopLyricsFontSizeSp)
            .putLong("desktop_lyrics_color", s.desktopLyricsColor)
            .putBoolean("desktop_lyrics_show_trans", s.desktopLyricsShowTranslation)
            .putString("desktop_lyrics_secondary_mode", s.desktopLyricsSecondaryMode.value)
            .putInt("desktop_lyrics_y_offset", s.desktopLyricsYOffset)
            .putBoolean("eq_enabled", s.eqEnabled)
            .putString("eq_preset", s.eqPreset.value)
            .putString("eq_bands_mb", s.normalizedEqBands.joinToString(","))
            .putInt("bass_boost_strength", s.bassBoostStrength)
            .putBoolean("volume_leveling_enabled", s.volumeLevelingEnabled)
            .putBoolean("smooth_fade_enabled", s.smoothFadeEnabled)
            .putInt("crossfade_duration_sec", s.crossfadeDurationSec)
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

    fun addFavoritesBatch(songs: List<Song>): Int {
        if (songs.isEmpty()) return 0
        val existingKeys = _favorites.value.mapTo(HashSet()) { it.uniqueKey }
        val toAdd = songs.filter { existingKeys.add(it.uniqueKey) }
        if (toAdd.isEmpty()) return 0
        val next = toAdd + _favorites.value
        _favorites.value = next
        saveSongList("favorites.json", next)
        return toAdd.size
    }

    fun removeFavoritesBatch(songKeys: Set<String>): Int {
        if (songKeys.isEmpty()) return 0
        val prev = _favorites.value
        val next = prev.filterNot { it.uniqueKey in songKeys }
        val removed = prev.size - next.size
        if (removed > 0) {
            _favorites.value = next
            saveSongList("favorites.json", next)
        }
        return removed
    }

    fun reorderRecentPlayed(songs: List<Song>) {
        _recentPlayed.value = songs
        saveSongList("recent.json", songs)
    }

    fun removeRecentPlayedBatch(songKeys: Set<String>): Int {
        if (songKeys.isEmpty()) return 0
        val prev = _recentPlayed.value
        val next = prev.filterNot { it.uniqueKey in songKeys }
        val removed = prev.size - next.size
        if (removed > 0) {
            _recentPlayed.value = next
            saveSongList("recent.json", next)
        }
        return removed
    }

    // --- Local Collections (自建歌单) ---

    fun createCollection(name: String, description: String = "", songs: List<Song> = emptyList()): LocalCollection {
        var id = System.currentTimeMillis()
        while (_collections.value.any { it.id == id }) id++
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

    fun renameCollection(collectionId: Long, newName: String, newDescription: String? = null): Boolean {
        val cleaned = newName.trim()
        if (cleaned.isEmpty()) return false
        var changed = false
        val next = _collections.value.map { col ->
            if (col.id == collectionId) {
                changed = true
                col.copy(
                    name = cleaned,
                    description = newDescription?.trim() ?: col.description,
                )
            } else col
        }
        if (changed) {
            _collections.value = next
            saveCollections(next)
        }
        return changed
    }

    fun deleteCollection(collectionId: Long) {
        File(dataDir, "col_$collectionId.json").delete()
        val next = _collections.value.filterNot { it.id == collectionId }
        _collections.value = next
        saveCollections(next)
    }

    fun getCollectionSongs(collectionId: Long): List<Song> = loadSongList("col_$collectionId.json")

    fun addSongToCollection(collectionId: Long, song: Song) {
        addSongsToCollection(collectionId, listOf(song))
    }

    fun addSongsToCollection(collectionId: Long, songs: List<Song>): Int {
        if (songs.isEmpty()) return 0
        val cur = getCollectionSongs(collectionId)
        val existingKeys = cur.mapTo(HashSet()) { it.uniqueKey }
        val toAdd = songs.filter { existingKeys.add(it.uniqueKey) }
        if (toAdd.isEmpty()) return 0
        val nextSongs = toAdd + cur
        saveSongList("col_$collectionId.json", nextSongs)
        updateCollectionMeta(collectionId, nextSongs)
        return toAdd.size
    }

    fun removeSongFromCollection(collectionId: Long, songKey: String) {
        removeSongsFromCollection(collectionId, setOf(songKey))
    }

    fun removeSongsFromCollection(collectionId: Long, songKeys: Set<String>): Int {
        if (songKeys.isEmpty()) return 0
        val cur = getCollectionSongs(collectionId)
        val nextSongs = cur.filterNot { it.uniqueKey in songKeys }
        val removed = cur.size - nextSongs.size
        if (removed > 0) {
            saveSongList("col_$collectionId.json", nextSongs)
            updateCollectionMeta(collectionId, nextSongs)
        }
        return removed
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
            jsonToListeningStats(JSONObject(file.readText()))
        }.getOrDefault(ListeningStats())
    }

    @Synchronized
    private fun saveListeningStats(stats: ListeningStats) {
        runCatching {
            val root = listeningStatsToJson(stats)
            val tmp = File(dataDir, "listening_stats.json.tmp")
            val target = File(dataDir, "listening_stats.json")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(target)) {
                target.writeText(root.toString())
                tmp.delete()
            }
        }
    }

    // --- Per-Song Lyric Time Offsets & Manual Lyric Overrides ---

    fun getLyricOffsetMs(songKey: String): Long = _lyricOffsets.value[songKey] ?: 0L

    @Synchronized
    fun setLyricOffsetMs(songKey: String, offsetMs: Long) {
        if (songKey.isBlank()) return
        val clamped = offsetMs.coerceIn(-30_000L, 30_000L)
        val next = LinkedHashMap(_lyricOffsets.value)
        if (clamped == 0L) {
            next.remove(songKey)
        } else {
            next.remove(songKey)
            next[songKey] = clamped
            while (next.size > 500) {
                val eldest = next.keys.firstOrNull() ?: break
                next.remove(eldest)
            }
        }
        _lyricOffsets.value = next
        saveLyricOffsets(next)
    }

    fun replaceLyricOffsets(map: Map<String, Long>) {
        val cleaned = LinkedHashMap<String, Long>()
        map.forEach { (k, v) ->
            val c = v.coerceIn(-30_000L, 30_000L)
            if (k.isNotBlank() && c != 0L) cleaned[k] = c
        }
        _lyricOffsets.value = cleaned
        saveLyricOffsets(cleaned)
    }

    private fun loadLyricOffsets(): Map<String, Long> {
        val file = File(dataDir, "lyric_offsets.json")
        if (!file.exists()) return emptyMap()
        return runCatching {
            val obj = JSONObject(file.readText())
            val out = LinkedHashMap<String, Long>()
            for (k in obj.keys()) {
                val v = obj.optLong(k, 0L).coerceIn(-30_000L, 30_000L)
                if (k.isNotBlank() && v != 0L) out[k] = v
            }
            out
        }.getOrDefault(emptyMap())
    }

    private fun saveLyricOffsets(map: Map<String, Long>) {
        runCatching {
            val obj = JSONObject()
            map.forEach { (k, v) -> if (v != 0L) obj.put(k, v) }
            val tmp = File(dataDir, "lyric_offsets.json.tmp")
            val target = File(dataDir, "lyric_offsets.json")
            tmp.writeText(obj.toString())
            if (!tmp.renameTo(target)) {
                target.writeText(obj.toString())
                tmp.delete()
            }
        }
    }

    fun getLyricOverride(songKey: String): LyricOverride? = _lyricOverrides.value[songKey]

    @Synchronized
    fun setLyricOverride(songKey: String, targetSong: Song) {
        if (songKey.isBlank()) return
        val next = LinkedHashMap(_lyricOverrides.value)
        next.remove(songKey)
        next[songKey] = LyricOverride(targetSong = targetSong, updatedAtMs = System.currentTimeMillis())
        while (next.size > 300) {
            val eldest = next.keys.firstOrNull() ?: break
            next.remove(eldest)
        }
        _lyricOverrides.value = next
        saveLyricOverrides(next)
    }

    @Synchronized
    fun clearLyricOverride(songKey: String) {
        if (songKey !in _lyricOverrides.value) return
        val next = LinkedHashMap(_lyricOverrides.value)
        next.remove(songKey)
        _lyricOverrides.value = next
        saveLyricOverrides(next)
    }

    fun replaceLyricOverrides(map: Map<String, LyricOverride>) {
        val cleaned = LinkedHashMap<String, LyricOverride>()
        map.forEach { (k, v) -> if (k.isNotBlank()) cleaned[k] = v }
        _lyricOverrides.value = cleaned
        saveLyricOverrides(cleaned)
    }

    private fun loadLyricOverrides(): Map<String, LyricOverride> {
        val file = File(dataDir, "lyric_overrides.json")
        if (!file.exists()) return emptyMap()
        return runCatching {
            val obj = JSONObject(file.readText())
            val out = LinkedHashMap<String, LyricOverride>()
            for (k in obj.keys()) {
                val item = obj.optJSONObject(k) ?: continue
                val songObj = item.optJSONObject("targetSong") ?: continue
                out[k] = LyricOverride(
                    targetSong = jsonToSong(songObj),
                    updatedAtMs = item.optLong("updatedAtMs", 0L),
                )
            }
            out
        }.getOrDefault(emptyMap())
    }

    private fun saveLyricOverrides(map: Map<String, LyricOverride>) {
        runCatching {
            val obj = JSONObject()
            map.forEach { (k, v) ->
                obj.put(
                    k,
                    JSONObject()
                        .put("targetSong", songToJson(v.targetSong))
                        .put("updatedAtMs", v.updatedAtMs)
                )
            }
            val tmp = File(dataDir, "lyric_overrides.json.tmp")
            val target = File(dataDir, "lyric_overrides.json")
            tmp.writeText(obj.toString())
            if (!tmp.renameTo(target)) {
                target.writeText(obj.toString())
                tmp.delete()
            }
        }
    }

    // --- Backup & Restore Bulk Helpers ---

    fun setLastWebDavBackupMs(ms: Long) {
        _lastWebDavBackupMs.value = ms
        prefs.edit().putLong("last_webdav_backup_ms", ms).apply()
    }

    fun replaceFavorites(songs: List<Song>) {
        _favorites.value = songs
        saveSongList("favorites.json", songs)
    }

    fun replaceRecentPlayed(songs: List<Song>) {
        val capped = songs.take(100)
        _recentPlayed.value = capped
        saveSongList("recent.json", capped)
    }

    fun replaceCollections(items: List<Pair<LocalCollection, List<Song>>>) {
        val oldIds = _collections.value.map { it.id }.toSet()
        val newIds = items.map { it.first.id }.toSet()
        (oldIds - newIds).forEach { removedId ->
            File(dataDir, "col_$removedId.json").delete()
        }
        val metas = items.map { (col, songs) ->
            saveSongList("col_${col.id}.json", songs)
            col.copy(
                trackCount = songs.size,
                cover = col.cover.ifBlank { songs.firstOrNull()?.cover.orEmpty() },
            )
        }
        _collections.value = metas
        saveCollections(metas)
    }

    fun replaceBoundPlaylists(list: List<Playlist>) {
        val marked = list.map { it.copy(extra = it.extra + ("bound" to "true")) }
        _boundPlaylists.value = marked
        saveBoundPlaylists(marked)
    }

    @Synchronized
    fun replaceListeningStats(stats: ListeningStats) {
        _listeningStats.value = stats
        lastListeningSaveMs = System.currentTimeMillis()
        saveListeningStats(stats)
    }

    fun replaceSearchHistory(history: List<String>) {
        val cleaned = history.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(20)
        _searchHistory.value = cleaned
        val arr = JSONArray()
        cleaned.forEach { arr.put(it) }
        prefs.edit().putString("search_history", arr.toString()).apply()
    }

    fun applyRestoredSettings(restored: AppSettings) {
        updateSettings { restored }
    }

    fun applyRestoredCookies(restored: Map<String, String>, overwrite: Boolean) {
        if (restored.isEmpty()) return
        val editor = cookiePrefs.edit()
        val next = _cookies.value.toMutableMap()
        restored.forEach { (srcId, cookie) ->
            val cleaned = cookie.trim()
            if (cleaned.isNotEmpty() && (overwrite || next[srcId].isNullOrBlank())) {
                editor.putString(srcId, cleaned)
                next[srcId] = cleaned
            }
        }
        editor.apply()
        _cookies.value = next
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

        fun playlistToJson(p: Playlist): JSONObject = JSONObject().apply {
            val extraObj = JSONObject()
            p.extra.forEach { (k, v) -> extraObj.put(k, v) }
            put("id", p.id)
            put("name", p.name)
            put("cover", p.cover)
            put("trackCount", p.trackCount)
            put("playCount", p.playCount)
            put("creator", p.creator)
            put("description", p.description)
            put("source", p.source)
            put("link", p.link)
            put("isAlbum", p.isAlbum)
            put("extra", extraObj)
        }

        fun jsonToPlaylist(obj: JSONObject): Playlist? {
            val id = obj.optString("id").trim()
            val src = obj.optString("source").trim()
            if (id.isEmpty() || src.isEmpty()) return null
            val extraMap = mutableMapOf<String, String>()
            obj.optJSONObject("extra")?.let { ex ->
                for (k in ex.keys()) extraMap[k] = ex.optString(k)
            }
            return Playlist(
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

        fun listeningStatsToJson(stats: ListeningStats): JSONObject {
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
            return JSONObject()
                .put("localTotalSeconds", stats.localTotalSeconds)
                .put("todayDate", stats.todayDate)
                .put("todayLocalSeconds", stats.todayLocalSeconds)
                .put("localBySourceSeconds", bySourceObj)
                .put("includeLocalInTotal", stats.includeLocalInTotal)
                .put("platforms", platformsObj)
        }

        fun jsonToListeningStats(obj: JSONObject): ListeningStats {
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
            return ListeningStats(
                localTotalSeconds = obj.optLong("localTotalSeconds", 0L).coerceAtLeast(0L),
                todayDate = obj.optString("todayDate"),
                todayLocalSeconds = obj.optLong("todayLocalSeconds", 0L).coerceAtLeast(0L),
                localBySourceSeconds = bySource,
                includeLocalInTotal = obj.optBoolean("includeLocalInTotal", true),
                platforms = platforms,
            )
        }

        fun settingsToJson(s: AppSettings, includeSensitive: Boolean = false): JSONObject = JSONObject().apply {
            put("defaultQuality", s.defaultQuality.value)
            put("preferLocalDownloadedPlayback", s.preferLocalDownloadedPlayback)
            put("separateNetworkQuality", s.separateNetworkQuality)
            put("wifiPlayQuality", s.wifiPlayQuality.value)
            put("cellularPlayQuality", s.cellularPlayQuality.value)
            put("wifiOnlyDownload", s.wifiOnlyDownload)
            put("audioCacheMaxMb", s.audioCacheMaxMb)
            put("filenameTemplate", s.filenameTemplate)
            put("exportLyricsLrc", s.exportLyricsLrc)
            put("embedMetadata", s.embedMetadata)
            put("skipExistingFiles", s.skipExistingFiles)
            put("downloadDirMode", s.downloadDirMode.value)
            put("autoSwitchSource", s.autoSwitchSource)
            put("filterVersionKeywords", s.filterVersionKeywords)
            put("versionFilterKeywords", s.versionFilterKeywords)
            put("filterShortTracks", s.filterShortTracks)
            put("maxConcurrentDownloads", s.maxConcurrentDownloads)
            put("lyricFontSizeSp", s.lyricFontSizeSp)
            put("lyricSecondaryMode", s.lyricSecondaryMode.value)
            put("desktopLyricsFontSizeSp", s.desktopLyricsFontSizeSp)
            put("desktopLyricsColor", s.desktopLyricsColor)
            put("desktopLyricsShowTranslation", s.desktopLyricsShowTranslation)
            put("desktopLyricsSecondaryMode", s.desktopLyricsSecondaryMode.value)
            put("desktopLyricsYOffset", s.desktopLyricsYOffset)
            put("eqEnabled", s.eqEnabled)
            put("eqPreset", s.eqPreset.value)
            put("eqBandLevelsMb", JSONArray(s.normalizedEqBands))
            put("bassBoostStrength", s.bassBoostStrength)
            put("volumeLevelingEnabled", s.volumeLevelingEnabled)
            put("smoothFadeEnabled", s.smoothFadeEnabled)
            put("crossfadeDurationSec", s.crossfadeDurationSec)
            put("themeMode", s.themeMode.value)
            put("appIconPreset", s.appIconPreset.value)
            put("splashCoverMode", if (s.splashCoverMode == SplashCoverMode.CUSTOM) SplashCoverMode.GIRL.value else s.splashCoverMode.value)
            put("customAppName", s.customAppName)
            put("selectedSearchSources", JSONArray(s.selectedSearchSources.toList()))
            val davObj = JSONObject()
                .put("enabled", s.webDav.enabled)
                .put("url", s.webDav.url)
                .put("username", s.webDav.username)
                .put("remoteDir", s.webDav.remoteDir)
            if (includeSensitive) {
                davObj.put("password", s.webDav.password)
                put("sodaSignerUrl", s.sodaSignerUrl)
                put("sodaSignerToken", s.sodaSignerToken)
            }
            put("webDav", davObj)
        }

        fun jsonToSettings(obj: JSONObject, fallback: AppSettings = AppSettings()): AppSettings {
            val sourcesArr = obj.optJSONArray("selectedSearchSources")
            val sources = if (sourcesArr != null && sourcesArr.length() > 0) {
                (0 until sourcesArr.length()).mapNotNull { sourcesArr.optString(it).takeIf { id -> id.isNotBlank() } }.toSet()
            } else {
                fallback.selectedSearchSources
            }
            val eqPreset = if (obj.has("eqPreset")) EqPreset.fromValue(obj.optString("eqPreset")) else fallback.eqPreset
            val bandsArr = obj.optJSONArray("eqBandLevelsMb")
            val eqBands = if (bandsArr != null && bandsArr.length() == 5) {
                (0 until 5).map { bandsArr.optInt(it, 0).coerceIn(-1200, 1200) }
            } else {
                fallback.normalizedEqBands
            }
            val desktopSec = if (obj.has("desktopLyricsSecondaryMode")) {
                LyricSecondaryMode.fromValue(obj.optString("desktopLyricsSecondaryMode"))
            } else {
                fallback.desktopLyricsSecondaryMode
            }
            val davObj = obj.optJSONObject("webDav")
            val restoredDav = if (davObj != null) {
                val restoredUrl = davObj.optString("url", "")
                val keepExistingPass = restoredUrl == fallback.webDav.url && davObj.optString("password", "").isEmpty()
                WebDavConfig(
                    enabled = davObj.optBoolean("enabled", fallback.webDav.enabled),
                    url = restoredUrl.ifBlank { fallback.webDav.url },
                    username = davObj.optString("username", "").ifBlank { fallback.webDav.username },
                    password = davObj.optString("password", "").ifBlank { if (keepExistingPass) fallback.webDav.password else "" },
                    remoteDir = davObj.optString("remoteDir", fallback.webDav.remoteDir).ifBlank { "music-dl" },
                )
            } else {
                fallback.webDav
            }
            return fallback.copy(
                defaultQuality = if (obj.has("defaultQuality")) AudioQuality.normalize(obj.optString("defaultQuality")) else fallback.defaultQuality,
                preferLocalDownloadedPlayback = obj.optBoolean("preferLocalDownloadedPlayback", fallback.preferLocalDownloadedPlayback),
                separateNetworkQuality = obj.optBoolean("separateNetworkQuality", fallback.separateNetworkQuality),
                wifiPlayQuality = if (obj.has("wifiPlayQuality")) AudioQuality.normalize(obj.optString("wifiPlayQuality")) else fallback.wifiPlayQuality,
                cellularPlayQuality = if (obj.has("cellularPlayQuality")) AudioQuality.normalize(obj.optString("cellularPlayQuality")) else fallback.cellularPlayQuality,
                wifiOnlyDownload = obj.optBoolean("wifiOnlyDownload", fallback.wifiOnlyDownload),
                audioCacheMaxMb = obj.optInt("audioCacheMaxMb", fallback.audioCacheMaxMb).coerceIn(128, 4096),
                filenameTemplate = obj.optString("filenameTemplate", fallback.filenameTemplate).ifBlank { fallback.filenameTemplate },
                exportLyricsLrc = obj.optBoolean("exportLyricsLrc", fallback.exportLyricsLrc),
                embedMetadata = obj.optBoolean("embedMetadata", fallback.embedMetadata),
                skipExistingFiles = obj.optBoolean("skipExistingFiles", fallback.skipExistingFiles),
                downloadDirMode = if (obj.has("downloadDirMode")) DownloadDirMode.fromValue(obj.optString("downloadDirMode")) else fallback.downloadDirMode,
                autoSwitchSource = obj.optBoolean("autoSwitchSource", fallback.autoSwitchSource),
                filterVersionKeywords = obj.optBoolean("filterVersionKeywords", fallback.filterVersionKeywords),
                versionFilterKeywords = obj.optString("versionFilterKeywords", fallback.versionFilterKeywords),
                filterShortTracks = obj.optBoolean("filterShortTracks", fallback.filterShortTracks),
                maxConcurrentDownloads = obj.optInt("maxConcurrentDownloads", fallback.maxConcurrentDownloads).coerceIn(1, 5),
                lyricFontSizeSp = obj.optInt("lyricFontSizeSp", fallback.lyricFontSizeSp).coerceIn(14, 28),
                lyricSecondaryMode = if (obj.has("lyricSecondaryMode")) LyricSecondaryMode.fromValue(obj.optString("lyricSecondaryMode")) else fallback.lyricSecondaryMode,
                desktopLyricsFontSizeSp = obj.optInt("desktopLyricsFontSizeSp", fallback.desktopLyricsFontSizeSp).coerceIn(14, 32),
                desktopLyricsColor = obj.optLong("desktopLyricsColor", fallback.desktopLyricsColor),
                desktopLyricsShowTranslation = desktopSec != LyricSecondaryMode.OFF,
                desktopLyricsSecondaryMode = desktopSec,
                desktopLyricsYOffset = obj.optInt("desktopLyricsYOffset", fallback.desktopLyricsYOffset),
                eqEnabled = obj.optBoolean("eqEnabled", fallback.eqEnabled),
                eqPreset = eqPreset,
                eqBandLevelsMb = eqBands,
                bassBoostStrength = obj.optInt("bassBoostStrength", fallback.bassBoostStrength).coerceIn(0, 1000),
                volumeLevelingEnabled = obj.optBoolean("volumeLevelingEnabled", fallback.volumeLevelingEnabled),
                smoothFadeEnabled = obj.optBoolean("smoothFadeEnabled", fallback.smoothFadeEnabled),
                crossfadeDurationSec = obj.optInt("crossfadeDurationSec", fallback.crossfadeDurationSec).coerceIn(0, 10),
                themeMode = if (obj.has("themeMode")) ThemeMode.fromValue(obj.optString("themeMode")) else fallback.themeMode,
                appIconPreset = if (obj.has("appIconPreset")) AppIconPreset.fromValue(obj.optString("appIconPreset")) else fallback.appIconPreset,
                customAppName = obj.optString("customAppName", fallback.customAppName),
                webDav = restoredDav,
                sodaSignerUrl = obj.optString("sodaSignerUrl", "").ifBlank { fallback.sodaSignerUrl },
                sodaSignerToken = obj.optString("sodaSignerToken", "").ifBlank { fallback.sodaSignerToken },
                selectedSearchSources = sources,
            )
        }
    }
}
