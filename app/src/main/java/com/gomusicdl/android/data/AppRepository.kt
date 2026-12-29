package com.gomusicdl.android.data

import android.content.Context
import com.gomusicdl.android.model.AppIconPreset
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.AudioQuality
import com.gomusicdl.android.model.DesktopLyricsCardStep
import com.gomusicdl.android.model.DownloadDirMode
import com.gomusicdl.android.model.DownloadTask
import com.gomusicdl.android.model.EqPreset
import com.gomusicdl.android.model.ListeningStats
import com.gomusicdl.android.model.LocalCollection
import com.gomusicdl.android.model.LyricHighlightMode
import com.gomusicdl.android.model.LyricOverride
import com.gomusicdl.android.model.LyricSecondaryMode
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.PlatformListenStat
import com.gomusicdl.android.model.PlatformListenSyncStatus
import com.gomusicdl.android.model.Playlist
import com.gomusicdl.android.model.SavedPlaybackState
import com.gomusicdl.android.model.Song
import com.gomusicdl.android.model.SplashCoverMode
import com.gomusicdl.android.model.SurroundPreset
import com.gomusicdl.android.model.ThemeMode
import com.gomusicdl.android.model.WaveformMode
import com.gomusicdl.android.model.WaveformStyle
import com.gomusicdl.android.model.WebDavConfig
import com.gomusicdl.android.player.DesktopLyricsCycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

class AppRepository(private val context: Context) {

    private val prefs = context.getSharedPreferences("go_music_dl_prefs", Context.MODE_PRIVATE)
    private val legacyCookiePrefs = context.getSharedPreferences("go_music_dl_cookies", Context.MODE_PRIVATE)
    private val legacyDataDir: File by lazy { File(context.filesDir, "library") }
    internal val importedLyrics by lazy { ImportedLyricStore(File(context.noBackupFilesDir, "imported_lyrics")) }

    // Hardware-backed AndroidKeyStore AES-256-GCM vault (auto-migrates & scrubs legacy plaintext secrets)
    private val credentialVault = CredentialVault(
        context = context,
        legacyCookiePrefs = legacyCookiePrefs,
        legacyAppPrefs = prefs,
    )

    // WAL-mode SQLite relational database (auto-migrates legacy library/*.json on first boot)
    private val database = LibraryDatabase(context).also { db ->
        runCatching {
            db.migrateFromLegacyJsonIfNeeded(
                legacyDir = legacyDataDir,
                savedPlaybackSongKey = prefs.getString("playback_position_song_key", null),
                savedPlaybackPositionMs = if (prefs.contains("playback_position_ms")) {
                    prefs.getLong("playback_position_ms", 0L)
                } else {
                    null
                },
            )
        }.onFailure { err ->
            DiagnosticLogger.error("AppRepository", "Legacy JSON -> SQLite migration failed", err)
        }
    }

    // Dedicated single-thread FIFO persistence queue so mutations never perform disk I/O on the UI thread
    private val dbWriteExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "GoMusicDbWriter").apply { isDaemon = true }
    }

    private val collectionSongsCache = ConcurrentHashMap<Long, List<Song>>()

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _cookies = MutableStateFlow(credentialVault.loadAllCookies())
    val cookies: StateFlow<Map<String, String>> = _cookies.asStateFlow()

    private val _searchHistory = MutableStateFlow(loadSearchHistory())
    val searchHistory: StateFlow<List<String>> = _searchHistory.asStateFlow()

    private val _favorites = MutableStateFlow(database.loadSongList(LibraryDatabase.LIST_FAVORITES))
    val favorites: StateFlow<List<Song>> = _favorites.asStateFlow()

    private val _recentPlayed = MutableStateFlow(database.loadSongList(LibraryDatabase.LIST_RECENT))
    val recentPlayed: StateFlow<List<Song>> = _recentPlayed.asStateFlow()

    private val _collections = MutableStateFlow(database.loadCollections())
    val collections: StateFlow<List<LocalCollection>> = _collections.asStateFlow()

    private val _boundPlaylists = MutableStateFlow(database.loadBoundPlaylists())
    val boundPlaylists: StateFlow<List<Playlist>> = _boundPlaylists.asStateFlow()

    private val _listeningStats = MutableStateFlow(loadListeningStats())
    val listeningStats: StateFlow<ListeningStats> = _listeningStats.asStateFlow()

    private val _lyricOffsets = MutableStateFlow(database.loadLyricOffsets())
    val lyricOffsets: StateFlow<Map<String, Long>> = _lyricOffsets.asStateFlow()

    private val _lyricOverrides = MutableStateFlow(database.loadLyricOverrides())
    val lyricOverrides: StateFlow<Map<String, LyricOverride>> = _lyricOverrides.asStateFlow()

    private val _lastWebDavBackupMs = MutableStateFlow(prefs.getLong("last_webdav_backup_ms", 0L))
    val lastWebDavBackupMs: StateFlow<Long> = _lastWebDavBackupMs.asStateFlow()

    @Volatile
    private var lastListeningSaveMs: Long = 0L

    @Volatile
    private var cachedDownloadHistory: List<DownloadTask>? = null

    @Volatile
    private var cachedPlaybackState: SavedPlaybackState? = null

    private fun enqueueWrite(opName: String, task: () -> Unit) {
        dbWriteExecutor.execute {
            runCatching(task).onFailure { err ->
                DiagnosticLogger.warn("AppRepository", "Async DB write failed ($opName)", err)
            }
        }
    }

    fun isInitialPermissionGuideCompleted(): Boolean =
        prefs.getBoolean("initial_permission_guide_completed_v1", false)

    fun markInitialPermissionGuideCompleted() {
        prefs.edit().putBoolean("initial_permission_guide_completed_v1", true).apply()
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val previous = _settings.value
        val candidate = normalizeSettingsRelations(transform(previous))
        storeSettings(DesktopLyricsCycle.normalize(previous, candidate))
    }

    private fun normalizeSettingsRelations(updated: AppSettings): AppSettings {
        return updated.copy(
            audioCacheMaxMb = AppSettings.normalizeCacheLimitMb(updated.audioCacheMaxMb),
            bassBoostStrength = updated.bassBoostStrength.coerceIn(0, 1000),
            crossfadeDurationSec = updated.crossfadeDurationSec.coerceIn(0, 10),
            eqBandLevelsMb = updated.normalizedEqBands,
        )
    }

    internal fun setDesktopLyricsCardStep(step: DesktopLyricsCardStep) {
        storeSettings(DesktopLyricsCycle.withStep(_settings.value, step))
    }

    private fun storeSettings(updated: AppSettings) {
        _settings.value = updated
        enqueueWrite("saveSettings") {
            saveSettings(updated)
        }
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
        var desktopTwoLine = prefs.getBoolean("desktop_lyrics_show_trans", true)
        val desktopSecRaw = prefs.getString("desktop_lyrics_secondary_mode", null)
        if (!prefs.getBoolean("desktop_lyrics_twoline_decoupled_v161", false)) {
            if (!desktopTwoLine && desktopSecRaw == LyricSecondaryMode.OFF.value) {
                desktopTwoLine = true
                prefs.edit().putBoolean("desktop_lyrics_show_trans", true).apply()
            }
            prefs.edit().putBoolean("desktop_lyrics_twoline_decoupled_v161", true).apply()
        }
        val desktopSecMode = if (desktopSecRaw != null) {
            LyricSecondaryMode.fromValue(desktopSecRaw)
        } else {
            LyricSecondaryMode.TRANSLATION
        }
        val eqPreset = EqPreset.fromValue(prefs.getString("eq_preset", EqPreset.FLAT.value))
        val eqBands = prefs.getString("eq_bands_mb", null)
            ?.split(',')
            ?.mapNotNull { it.trim().toIntOrNull()?.coerceIn(-1200, 1200) }
            ?.takeIf { it.size == 5 }
            ?: eqPreset.bandLevelsMb

        val savedStyle = prefs.getString("waveform_style", null)
        val savedMode = prefs.getString("waveform_mode", null)
        val waveformStyle = WaveformStyle.fromPreferences(savedStyle, savedMode)
        val waveformMode = WaveformMode.fromId(savedMode)
        if (savedMode == null && savedStyle != null) {
            prefs.edit()
                .putString("waveform_style", waveformStyle.id)
                .putString("waveform_mode", waveformMode.id)
                .apply()
        }

        // Sensitive secrets are loaded exclusively from AndroidKeyStore AES-256-GCM CredentialVault
        val encryptedWebDavPass = credentialVault.getSecret(CredentialVault.KEY_WEBDAV_PASSWORD)
        val encryptedSodaToken = credentialVault.getSecret(CredentialVault.KEY_SODA_SIGNER_TOKEN)

        return AppSettings(
            defaultQuality = AudioQuality.normalize(prefs.getString("default_quality", "auto")),
            preferLocalDownloadedPlayback = prefs.getBoolean("prefer_local_downloaded", true),
            separateNetworkQuality = prefs.getBoolean("separate_network_quality", false),
            wifiPlayQuality = AudioQuality.normalize(prefs.getString("wifi_play_quality", "auto")),
            cellularPlayQuality = AudioQuality.normalize(prefs.getString("cellular_play_quality", "standard")),
            wifiOnlyDownload = prefs.getBoolean("wifi_only_download", false),
            audioCacheMaxMb = AppSettings.normalizeCacheLimitMb(
                prefs.getInt("audio_cache_max_mb", AppSettings.DEFAULT_CACHE_LIMIT_MB)
            ),
            filenameTemplate = prefs.getString("filename_template", "{artist} - {name}") ?: "{artist} - {name}",
            exportLyricsLrc = prefs.getBoolean("export_lyrics_lrc", true),
            embedMetadata = prefs.getBoolean("embed_metadata", true),
            skipExistingFiles = prefs.getBoolean("skip_existing_files", true),
            allowPreviewDownload = prefs.getBoolean("allow_preview_download", false),
            downloadDirMode = DownloadDirMode.fromValue(prefs.getString("download_dir_mode", "music")),
            autoSwitchSource = prefs.getBoolean("auto_switch_source", true),
            filterVersionKeywords = prefs.getBoolean("filter_version_keywords", false),
            versionFilterKeywords = prefs.getString("version_filter_keywords", "Live, Remix, Demo, DJ, 伴奏")
                ?: "Live, Remix, Demo, DJ, 伴奏",
            filterShortTracks = prefs.getBoolean("filter_short_tracks", false),
            maxConcurrentDownloads = prefs.getInt("max_concurrent_downloads", 3).coerceIn(1, 5),
            lyricFontSizeSp = prefs.getInt("lyric_font_size", 18).coerceIn(14, 28),
            lyricHighlightMode = LyricHighlightMode.fromValue(prefs.getString("lyric_highlight_mode", null)),
            lyricSecondaryMode = LyricSecondaryMode.fromValue(prefs.getString("lyric_secondary_mode", "translation")),
            waveformStyle = waveformStyle,
            waveformMode = waveformMode,
            waveformEnabled = prefs.getBoolean("waveform_enabled", true),
            desktopLyricsEnabled = lyricsEnabled,
            desktopLyricsLocked = lyricsLocked,
            desktopLyricsCloseOnNextTap = lyricsCloseNext,
            desktopLyricsFontSizeSp = prefs.getInt("desktop_lyrics_font_size", 20).coerceIn(14, 32),
            desktopLyricsColor = prefs.getLong("desktop_lyrics_color", 0xFFEF4444L),
            desktopLyricsShowTranslation = desktopTwoLine,
            desktopLyricsSecondaryMode = desktopSecMode,
            desktopLyricsYOffset = prefs.getInt("desktop_lyrics_y_offset", 180),
            eqEnabled = prefs.getBoolean("eq_enabled", false),
            eqPreset = eqPreset,
            eqBandLevelsMb = eqBands,
            bassBoostStrength = prefs.getInt("bass_boost_strength", 0).coerceIn(0, 1000),
            surroundEnabled = prefs.getBoolean("surround_enabled", false),
            surroundPreset = SurroundPreset.fromValue(prefs.getString("surround_preset", SurroundPreset.SURROUND_51.value)),
            surroundStrength = prefs.getInt("surround_strength", AppSettings.DEFAULT_SURROUND_STRENGTH).coerceIn(0, 100),
            volumeLevelingEnabled = prefs.getBoolean("volume_leveling_enabled", false),
            smoothFadeEnabled = prefs.getBoolean("smooth_fade_enabled", true),
            autoPlayOnLaunch = prefs.getBoolean("auto_play_on_launch", true),
            crossfadeDurationSec = prefs.getInt("crossfade_duration_sec", 0).coerceIn(0, 10),
            themeMode = ThemeMode.fromValue(prefs.getString("theme_mode", "system")),
            appIconPreset = AppIconPreset.fromValue(prefs.getString("app_icon_preset", AppIconPreset.WAVE.value)),
            splashCoverMode = SplashCoverMode.fromValue(prefs.getString("splash_cover_mode", SplashCoverMode.WAVE.value)),
            customSplashPath = prefs.getString("custom_splash_path", "").orEmpty(),
            customAppName = prefs.getString("custom_app_name", "").orEmpty(),
            webDav = WebDavConfig(
                enabled = prefs.getBoolean("webdav_enabled", false),
                url = prefs.getString("webdav_url", "").orEmpty(),
                username = prefs.getString("webdav_user", "").orEmpty(),
                password = encryptedWebDavPass,
                remoteDir = prefs.getString("webdav_dir", "music-dl").orEmpty().ifBlank { "music-dl" },
            ),
            sodaSignerUrl = prefs.getString("soda_signer_url", "").orEmpty(),
            sodaSignerToken = encryptedSodaToken,
            selectedSearchSources = sources,
            autoCheckUpdates = prefs.getBoolean("auto_check_updates", true),
            ignoredUpdateVersion = prefs.getString("ignored_update_version", "").orEmpty(),
        )
    }

    private fun saveSettings(s: AppSettings) {
        // Persist sensitive secrets only inside AndroidKeyStore AES-256-GCM CredentialVault
        credentialVault.setSecret(CredentialVault.KEY_WEBDAV_PASSWORD, s.webDav.password)
        credentialVault.setSecret(CredentialVault.KEY_SODA_SIGNER_TOKEN, s.sodaSignerToken)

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
            .putBoolean("allow_preview_download", s.allowPreviewDownload)
            .putString("download_dir_mode", s.downloadDirMode.value)
            .putBoolean("auto_switch_source", s.autoSwitchSource)
            .putBoolean("filter_version_keywords", s.filterVersionKeywords)
            .putString("version_filter_keywords", s.versionFilterKeywords)
            .putBoolean("filter_short_tracks", s.filterShortTracks)
            .putInt("max_concurrent_downloads", s.maxConcurrentDownloads)
            .putInt("lyric_font_size", s.lyricFontSizeSp)
            .putString("lyric_highlight_mode", s.lyricHighlightMode.value)
            .putString("lyric_secondary_mode", s.lyricSecondaryMode.value)
            .putString("waveform_style", s.waveformStyle.id)
            .putString("waveform_mode", s.waveformMode.id)
            .putBoolean("waveform_enabled", s.waveformEnabled)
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
            .putBoolean("surround_enabled", s.surroundEnabled)
            .putString("surround_preset", s.surroundPreset.value)
            .putInt("surround_strength", s.normalizedSurroundStrength)
            .putBoolean("volume_leveling_enabled", s.volumeLevelingEnabled)
            .putBoolean("smooth_fade_enabled", s.smoothFadeEnabled)
            .putBoolean("auto_play_on_launch", s.autoPlayOnLaunch)
            .putInt("crossfade_duration_sec", s.crossfadeDurationSec)
            .putString("theme_mode", s.themeMode.value)
            .putString("app_icon_preset", s.appIconPreset.value)
            .putString("splash_cover_mode", s.splashCoverMode.value)
            .putString("custom_splash_path", s.customSplashPath)
            .putString("custom_app_name", s.customAppName)
            .putBoolean("webdav_enabled", s.webDav.enabled)
            .putString("webdav_url", s.webDav.url)
            .putString("webdav_user", s.webDav.username)
            .remove("webdav_pass")
            .putString("webdav_dir", s.webDav.remoteDir)
            .putString("soda_signer_url", s.sodaSignerUrl)
            .remove("soda_signer_token")
            .putString("selected_sources", s.selectedSearchSources.joinToString(","))
            .putBoolean("auto_check_updates", s.autoCheckUpdates)
            .putString("ignored_update_version", s.ignoredUpdateVersion)
            .apply()
    }

    @Synchronized
    fun setCookie(sourceId: String, cookie: String) {
        val cleaned = cookie.trim()
        val changed = cleaned != _cookies.value[sourceId].orEmpty()
        if (cleaned.isEmpty()) {
            _cookies.value = _cookies.value - sourceId
        } else {
            _cookies.value = _cookies.value + (sourceId to cleaned)
        }
        enqueueWrite("setCookie") {
            credentialVault.setCookie(sourceId, cleaned)
        }
        if (changed && sourceId in _listeningStats.value.platforms) {
            replaceListeningStats(_listeningStats.value.withoutRemoteAccount(sourceId))
        }
    }

    fun addSearchHistory(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        val next = (listOf(q) + _searchHistory.value.filterNot { it.equals(q, ignoreCase = true) }).take(20)
        _searchHistory.value = next
        persistSearchHistoryAsync(next)
    }

    fun clearSearchHistory() {
        _searchHistory.value = emptyList()
        enqueueWrite("clearSearchHistory") {
            database.deleteDocument(LibraryDatabase.DOC_SEARCH_HISTORY)
            prefs.edit().remove("search_history").apply()
        }
    }

    private fun loadSearchHistory(): List<String> {
        val raw = database.getDocument(LibraryDatabase.DOC_SEARCH_HISTORY)
            ?: prefs.getString("search_history", null)
            ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        }.getOrDefault(emptyList())
    }

    private fun persistSearchHistoryAsync(history: List<String>) {
        enqueueWrite("saveSearchHistory") {
            val arr = JSONArray()
            history.forEach { arr.put(it) }
            database.putDocument(LibraryDatabase.DOC_SEARCH_HISTORY, arr.toString())
        }
    }

    // --- Favorites & Recent Played (Incremental SQLite WAL) ---

    fun toggleFavorite(song: Song): Boolean {
        val current = _favorites.value
        val exists = current.any { it.uniqueKey == song.uniqueKey }
        if (exists) {
            _favorites.value = current.filterNot { it.uniqueKey == song.uniqueKey }
            enqueueWrite("removeFavorite") {
                database.removeSongs(LibraryDatabase.LIST_FAVORITES, listOf(song.uniqueKey))
            }
        } else {
            _favorites.value = listOf(song) + current
            enqueueWrite("addFavorite") {
                database.prependSongs(LibraryDatabase.LIST_FAVORITES, listOf(song))
            }
        }
        return !exists
    }

    fun isFavorite(song: Song?): Boolean {
        if (song == null) return false
        return _favorites.value.any { it.uniqueKey == song.uniqueKey }
    }

    @Synchronized
    fun recordPlayed(song: Song) {
        val played = song.withPlayedAt(System.currentTimeMillis())
        val next = (listOf(played) + _recentPlayed.value.filterNot { it.uniqueKey == song.uniqueKey }).take(100)
        _recentPlayed.value = next
        enqueueWrite("recordPlayed") {
            database.prependSongs(LibraryDatabase.LIST_RECENT, listOf(played), maxCap = 100)
        }
    }

    fun reorderFavorites(songs: List<Song>) {
        _favorites.value = songs
        enqueueWrite("reorderFavorites") {
            database.replaceSongList(LibraryDatabase.LIST_FAVORITES, songs)
        }
    }

    fun addFavoritesBatch(songs: List<Song>): Int {
        if (songs.isEmpty()) return 0
        val existingKeys = _favorites.value.mapTo(HashSet()) { it.uniqueKey }
        val toAdd = songs.filter { existingKeys.add(it.uniqueKey) }
        if (toAdd.isEmpty()) return 0
        _favorites.value = toAdd + _favorites.value
        enqueueWrite("addFavoritesBatch") {
            database.prependSongs(LibraryDatabase.LIST_FAVORITES, toAdd)
        }
        return toAdd.size
    }

    fun removeFavoritesBatch(songKeys: Set<String>): Int {
        if (songKeys.isEmpty()) return 0
        val prev = _favorites.value
        val next = prev.filterNot { it.uniqueKey in songKeys }
        val removed = prev.size - next.size
        if (removed > 0) {
            _favorites.value = next
            enqueueWrite("removeFavoritesBatch") {
                database.removeSongs(LibraryDatabase.LIST_FAVORITES, songKeys)
            }
        }
        return removed
    }

    fun reorderRecentPlayed(songs: List<Song>) {
        val capped = songs.take(100)
        _recentPlayed.value = capped
        enqueueWrite("reorderRecentPlayed") {
            database.replaceSongList(LibraryDatabase.LIST_RECENT, capped)
        }
    }

    fun removeRecentPlayedBatch(songKeys: Set<String>): Int {
        if (songKeys.isEmpty()) return 0
        val prev = _recentPlayed.value
        val next = prev.filterNot { it.uniqueKey in songKeys }
        val removed = prev.size - next.size
        if (removed > 0) {
            _recentPlayed.value = next
            enqueueWrite("removeRecentPlayedBatch") {
                database.removeSongs(LibraryDatabase.LIST_RECENT, songKeys)
            }
        }
        return removed
    }

    // --- Local Collections (自建歌单 — Relational SQLite with Cascade) ---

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
        collectionSongsCache[id] = songs
        _collections.value = listOf(col) + _collections.value
        enqueueWrite("createCollection") {
            database.insertCollectionAtFront(col, songs)
        }
        return col
    }

    fun renameCollection(collectionId: Long, newName: String, newDescription: String? = null): Boolean {
        val cleaned = newName.trim()
        if (cleaned.isEmpty()) return false
        var updatedMeta: LocalCollection? = null
        val next = _collections.value.map { col ->
            if (col.id == collectionId) {
                col.copy(
                    name = cleaned,
                    description = newDescription?.trim() ?: col.description,
                ).also { updatedMeta = it }
            } else col
        }
        val target = updatedMeta ?: return false
        _collections.value = next
        enqueueWrite("renameCollection") {
            database.updateCollectionMeta(target)
        }
        return true
    }

    fun deleteCollection(collectionId: Long) {
        collectionSongsCache.remove(collectionId)
        _collections.value = _collections.value.filterNot { it.id == collectionId }
        enqueueWrite("deleteCollection") {
            database.deleteCollection(collectionId)
        }
    }

    fun getCollectionSongs(collectionId: Long): List<Song> {
        return collectionSongsCache.computeIfAbsent(collectionId) { id ->
            database.loadCollectionSongs(id)
        }
    }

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
        persistCollectionSongsAndMeta(collectionId, nextSongs)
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
            persistCollectionSongsAndMeta(collectionId, nextSongs)
        }
        return removed
    }

    fun reorderCollectionSongs(collectionId: Long, songs: List<Song>) {
        persistCollectionSongsAndMeta(collectionId, songs)
    }

    private fun persistCollectionSongsAndMeta(collectionId: Long, songs: List<Song>) {
        collectionSongsCache[collectionId] = songs
        var updatedCol: LocalCollection? = null
        val next = _collections.value.map { col ->
            if (col.id == collectionId) {
                col.copy(
                    trackCount = songs.size,
                    cover = col.cover.ifBlank { songs.firstOrNull()?.cover.orEmpty() },
                ).also { updatedCol = it }
            } else col
        }
        _collections.value = next
        val meta = updatedCol ?: return
        enqueueWrite("updateCollectionSongs") {
            database.updateCollectionSongsAndMeta(meta, songs)
        }
    }

    // --- Bound Platform Playlists ---

    fun addBoundPlaylist(playlist: Playlist) {
        val marked = playlist.copy(extra = playlist.extra + ("bound" to "true"))
        val key = "${marked.source}::${marked.id}"
        val next = listOf(marked) + _boundPlaylists.value.filterNot { "${it.source}::${it.id}" == key }
        _boundPlaylists.value = next
        enqueueWrite("addBoundPlaylist") {
            database.prependBoundPlaylist(marked)
        }
    }

    fun removeBoundPlaylist(sourceId: String, playlistId: String) {
        val key = "$sourceId::$playlistId"
        val next = _boundPlaylists.value.filterNot { "${it.source}::${it.id}" == key }
        if (next.size != _boundPlaylists.value.size) {
            _boundPlaylists.value = next
            enqueueWrite("removeBoundPlaylist") {
                database.deleteBoundPlaylist(key)
            }
        }
    }

    fun updateBoundPlaylistMeta(playlist: Playlist) {
        val key = "${playlist.source}::${playlist.id}"
        if (_boundPlaylists.value.none { "${it.source}::${it.id}" == key }) return
        val marked = playlist.copy(extra = playlist.extra + ("bound" to "true"))
        _boundPlaylists.value = _boundPlaylists.value.map { if ("${it.source}::${it.id}" == key) marked else it }
        enqueueWrite("updateBoundPlaylist") {
            database.updateBoundPlaylist(marked)
        }
    }

    // --- Listening Duration Stats ---

    @Synchronized
    fun addLocalListenSeconds(
        deltaSeconds: Long,
        sourceId: String,
        nowMs: Long = System.currentTimeMillis(),
        forcePersist: Boolean = false,
    ) {
        if (deltaSeconds <= 0L) {
            if (forcePersist) saveListeningStatsAsync(_listeningStats.value)
            return
        }
        val dateKey = ListeningStats.dateKeyFor(nowMs)
        val next = _listeningStats.value.withLocalDelta(deltaSeconds, sourceId, dateKey)
        _listeningStats.value = next
        if (forcePersist || nowMs - lastListeningSaveMs >= 10_000L) {
            lastListeningSaveMs = nowMs
            saveListeningStatsAsync(next)
        }
    }

    @Synchronized
    fun flushListeningStats() {
        lastListeningSaveMs = System.currentTimeMillis()
        saveListeningStatsAsync(_listeningStats.value)
    }

    @Synchronized
    fun updatePlatformListenStat(stat: PlatformListenStat) {
        val next = _listeningStats.value.withPlatformStat(stat)
        _listeningStats.value = next
        lastListeningSaveMs = System.currentTimeMillis()
        saveListeningStatsAsync(next)
    }

    @Synchronized
    fun setManualPlatformListenSeconds(sourceId: String, manualSeconds: Long) {
        val next = _listeningStats.value.withManualPlatformSeconds(sourceId, manualSeconds)
        _listeningStats.value = next
        lastListeningSaveMs = System.currentTimeMillis()
        saveListeningStatsAsync(next)
    }

    @Synchronized
    fun setPlatformIncludedInTotal(sourceId: String, included: Boolean) {
        val next = _listeningStats.value.withPlatformIncluded(sourceId, included)
        _listeningStats.value = next
        lastListeningSaveMs = System.currentTimeMillis()
        saveListeningStatsAsync(next)
    }

    @Synchronized
    fun setLocalIncludedInTotal(included: Boolean) {
        val next = _listeningStats.value.copy(includeLocalInTotal = included)
        _listeningStats.value = next
        lastListeningSaveMs = System.currentTimeMillis()
        saveListeningStatsAsync(next)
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
        saveListeningStatsAsync(next)
    }

    private fun loadListeningStats(): ListeningStats {
        val raw = database.getDocument(LibraryDatabase.DOC_LISTENING_STATS) ?: return ListeningStats()
        return runCatching {
            jsonToListeningStats(JSONObject(raw))
        }.getOrDefault(ListeningStats())
    }

    private fun saveListeningStatsAsync(stats: ListeningStats) {
        enqueueWrite("saveListeningStats") {
            database.putDocument(
                LibraryDatabase.DOC_LISTENING_STATS,
                listeningStatsToJson(stats).toString(),
            )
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
        enqueueWrite("setLyricOffsetMs") {
            database.upsertLyricOffset(songKey, clamped, maxCap = 500)
        }
    }

    fun replaceLyricOffsets(map: Map<String, Long>) {
        val cleaned = LinkedHashMap<String, Long>()
        map.forEach { (k, v) ->
            val c = v.coerceIn(-30_000L, 30_000L)
            if (k.isNotBlank() && c != 0L) cleaned[k] = c
        }
        _lyricOffsets.value = cleaned
        enqueueWrite("replaceLyricOffsets") {
            database.replaceLyricOffsets(cleaned)
        }
    }

    fun getLyricOverride(songKey: String): LyricOverride? = _lyricOverrides.value[songKey]

    @Synchronized
    fun setLyricOverride(songKey: String, targetSong: Song) {
        if (songKey.isBlank()) return
        val entry = LyricOverride(targetSong = targetSong, updatedAtMs = System.currentTimeMillis())
        val next = LinkedHashMap(_lyricOverrides.value)
        next.remove(songKey)
        next[songKey] = entry
        while (next.size > 300) {
            val eldest = next.keys.firstOrNull() ?: break
            next.remove(eldest)
        }
        _lyricOverrides.value = next
        enqueueWrite("setLyricOverride") {
            database.upsertLyricOverride(songKey, entry, maxCap = 300)
        }
    }

    @Synchronized
    fun clearLyricOverride(songKey: String) {
        if (songKey !in _lyricOverrides.value) return
        val next = LinkedHashMap(_lyricOverrides.value)
        next.remove(songKey)
        _lyricOverrides.value = next
        enqueueWrite("clearLyricOverride") {
            database.deleteLyricOverride(songKey)
        }
    }

    fun replaceLyricOverrides(map: Map<String, LyricOverride>) {
        val cleaned = LinkedHashMap<String, LyricOverride>()
        map.forEach { (k, v) -> if (k.isNotBlank()) cleaned[k] = v }
        _lyricOverrides.value = cleaned
        enqueueWrite("replaceLyricOverrides") {
            database.replaceLyricOverrides(cleaned)
        }
    }

    // --- Backup & Restore Bulk Helpers ---

    fun setLastWebDavBackupMs(ms: Long) {
        _lastWebDavBackupMs.value = ms
        enqueueWrite("setLastWebDavBackupMs") {
            prefs.edit().putLong("last_webdav_backup_ms", ms).apply()
        }
    }

    fun replaceFavorites(songs: List<Song>) {
        _favorites.value = songs
        enqueueWrite("replaceFavorites") {
            database.replaceSongList(LibraryDatabase.LIST_FAVORITES, songs)
        }
    }

    @Synchronized
    fun mergeRecentPlayed(incoming: List<Song>) {
        replaceRecentPlayed(mergePlaybackHistory(_recentPlayed.value, incoming))
    }

    @Synchronized
    fun replaceRecentPlayed(songs: List<Song>) {
        val capped = songs.take(100)
        _recentPlayed.value = capped
        enqueueWrite("replaceRecentPlayed") {
            database.replaceSongList(LibraryDatabase.LIST_RECENT, capped)
        }
    }

    fun replaceCollections(items: List<Pair<LocalCollection, List<Song>>>) {
        collectionSongsCache.clear()
        val normalized = items.map { (col, songs) ->
            val fixed = col.copy(
                trackCount = songs.size,
                cover = col.cover.ifBlank { songs.firstOrNull()?.cover.orEmpty() },
            )
            collectionSongsCache[fixed.id] = songs
            fixed to songs
        }
        _collections.value = normalized.map { it.first }
        enqueueWrite("replaceCollections") {
            database.replaceAllCollections(normalized)
        }
    }

    fun replaceBoundPlaylists(list: List<Playlist>) {
        val marked = list.map { it.copy(extra = it.extra + ("bound" to "true")) }
        _boundPlaylists.value = marked
        enqueueWrite("replaceBoundPlaylists") {
            database.replaceBoundPlaylists(marked)
        }
    }

    @Synchronized
    fun replaceListeningStats(stats: ListeningStats) {
        _listeningStats.value = stats
        lastListeningSaveMs = System.currentTimeMillis()
        saveListeningStatsAsync(stats)
    }

    fun replaceSearchHistory(history: List<String>) {
        val cleaned = history.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(20)
        _searchHistory.value = cleaned
        persistSearchHistoryAsync(cleaned)
    }

    fun applyRestoredSettings(restored: AppSettings) {
        updateSettings { restored }
    }

    fun applyRestoredCookies(restored: Map<String, String>, overwrite: Boolean) {
        if (restored.isEmpty()) return
        val next = _cookies.value.toMutableMap()
        val delta = linkedMapOf<String, String>()
        restored.forEach { (srcId, cookie) ->
            val cleaned = cookie.trim()
            if (cleaned.isNotEmpty() && (overwrite || next[srcId].isNullOrBlank())) {
                next[srcId] = cleaned
                delta[srcId] = cleaned
            }
        }
        if (delta.isEmpty()) return
        _cookies.value = next
        enqueueWrite("applyRestoredCookies") {
            credentialVault.setCookiesBatch(delta)
        }
    }

    // --- Persistent Download History ---

    fun loadDownloadHistory(): List<DownloadTask> {
        cachedDownloadHistory?.let { return it }
        return database.loadDownloadHistory().also { cachedDownloadHistory = it }
    }

    @Synchronized
    fun saveDownloadHistory(tasks: List<DownloadTask>) {
        val snapshot = tasks.take(200)
        cachedDownloadHistory = snapshot
        enqueueWrite("saveDownloadHistory") {
            database.replaceDownloadHistory(snapshot)
        }
    }

    // --- Persistent Playback Queue & Position Resume ---

    fun loadPlaybackState(): SavedPlaybackState {
        cachedPlaybackState?.let { return it }
        val raw = database.getDocument(LibraryDatabase.DOC_PLAYBACK_STATE) ?: return SavedPlaybackState()
        return runCatching {
            LibraryDatabase.jsonToPlaybackState(
                obj = JSONObject(raw),
                savedSongKey = prefs.getString("playback_position_song_key", null),
                savedPosMs = if (prefs.contains("playback_position_ms")) {
                    prefs.getLong("playback_position_ms", 0L)
                } else {
                    null
                },
            )
        }.getOrDefault(SavedPlaybackState()).also { cachedPlaybackState = it }
    }

    /** Lightweight periodic position persistence without re-serializing the full queue. */
    fun savePlaybackPosition(songKey: String, positionMs: Long) {
        val safePos = positionMs.coerceAtLeast(0L)
        cachedPlaybackState?.let { cur ->
            if (cur.queue.getOrNull(cur.currentIndex)?.uniqueKey == songKey) {
                cachedPlaybackState = cur.copy(positionMs = safePos)
            }
        }
        enqueueWrite("savePlaybackPosition") {
            prefs.edit()
                .putString("playback_position_song_key", songKey)
                .putLong("playback_position_ms", safePos)
                .apply()
        }
    }

    @Synchronized
    fun savePlaybackState(state: SavedPlaybackState) {
        val safePos = state.positionMs.coerceAtLeast(0L)
        val compactQueue = state.queue.take(300).mapIndexed { idx, s ->
            val notes = s.extra["shownotes"]
            val limit = if (idx == state.currentIndex) 2_400 else 480
            if (notes != null && notes.length > limit) {
                s.copy(extra = s.extra + ("shownotes" to notes.take(limit)))
            } else {
                s
            }
        }
        val normalized = state.copy(
            queue = compactQueue,
            positionMs = safePos,
        )
        cachedPlaybackState = normalized
        val currentKey = normalized.queue.getOrNull(normalized.currentIndex)?.uniqueKey.orEmpty()
        enqueueWrite("savePlaybackState") {
            prefs.edit()
                .putString("playback_position_song_key", currentKey)
                .putLong("playback_position_ms", safePos)
                .apply()
            database.putDocument(
                LibraryDatabase.DOC_PLAYBACK_STATE,
                LibraryDatabase.playbackStateToJson(normalized).toString(),
            )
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
            put("allowPreviewDownload", s.allowPreviewDownload)
            put("downloadDirMode", s.downloadDirMode.value)
            put("autoSwitchSource", s.autoSwitchSource)
            put("filterVersionKeywords", s.filterVersionKeywords)
            put("versionFilterKeywords", s.versionFilterKeywords)
            put("filterShortTracks", s.filterShortTracks)
            put("maxConcurrentDownloads", s.maxConcurrentDownloads)
            put("lyricFontSizeSp", s.lyricFontSizeSp)
            put("lyricHighlightMode", s.lyricHighlightMode.value)
            put("lyricSecondaryMode", s.lyricSecondaryMode.value)
            put("waveformStyle", s.waveformStyle.id)
            put("waveformMode", s.waveformMode.id)
            put("waveformEnabled", s.waveformEnabled)
            put("desktopLyricsFontSizeSp", s.desktopLyricsFontSizeSp)
            put("desktopLyricsColor", s.desktopLyricsColor)
            put("desktopLyricsShowTranslation", s.desktopLyricsShowTranslation)
            put("desktopLyricsSecondaryMode", s.desktopLyricsSecondaryMode.value)
            put("desktopLyricsYOffset", s.desktopLyricsYOffset)
            put("eqEnabled", s.eqEnabled)
            put("eqPreset", s.eqPreset.value)
            put("eqBandLevelsMb", JSONArray(s.normalizedEqBands))
            put("bassBoostStrength", s.bassBoostStrength)
            put("surroundEnabled", s.surroundEnabled)
            put("surroundPreset", s.surroundPreset.value)
            put("surroundStrength", s.normalizedSurroundStrength)
            put("volumeLevelingEnabled", s.volumeLevelingEnabled)
            put("smoothFadeEnabled", s.smoothFadeEnabled)
            put("autoPlayOnLaunch", s.autoPlayOnLaunch)
            put("crossfadeDurationSec", s.crossfadeDurationSec)
            put("themeMode", s.themeMode.value)
            put("appIconPreset", s.appIconPreset.value)
            put("splashCoverMode", if (s.splashCoverMode == SplashCoverMode.CUSTOM) SplashCoverMode.WAVE.value else s.splashCoverMode.value)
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
                audioCacheMaxMb = AppSettings.normalizeCacheLimitMb(
                    obj.optInt("audioCacheMaxMb", fallback.audioCacheMaxMb)
                ),
                filenameTemplate = obj.optString("filenameTemplate", fallback.filenameTemplate).ifBlank { fallback.filenameTemplate },
                exportLyricsLrc = obj.optBoolean("exportLyricsLrc", fallback.exportLyricsLrc),
                embedMetadata = obj.optBoolean("embedMetadata", fallback.embedMetadata),
                skipExistingFiles = obj.optBoolean("skipExistingFiles", fallback.skipExistingFiles),
                allowPreviewDownload = obj.optBoolean("allowPreviewDownload", fallback.allowPreviewDownload),
                downloadDirMode = if (obj.has("downloadDirMode")) DownloadDirMode.fromValue(obj.optString("downloadDirMode")) else fallback.downloadDirMode,
                autoSwitchSource = obj.optBoolean("autoSwitchSource", fallback.autoSwitchSource),
                filterVersionKeywords = obj.optBoolean("filterVersionKeywords", fallback.filterVersionKeywords),
                versionFilterKeywords = obj.optString("versionFilterKeywords", fallback.versionFilterKeywords),
                filterShortTracks = obj.optBoolean("filterShortTracks", fallback.filterShortTracks),
                maxConcurrentDownloads = obj.optInt("maxConcurrentDownloads", fallback.maxConcurrentDownloads).coerceIn(1, 5),
                lyricFontSizeSp = obj.optInt("lyricFontSizeSp", fallback.lyricFontSizeSp).coerceIn(14, 28),
                lyricHighlightMode = if (obj.has("lyricHighlightMode")) {
                    LyricHighlightMode.fromValue(obj.optString("lyricHighlightMode"))
                } else fallback.lyricHighlightMode,
                lyricSecondaryMode = if (obj.has("lyricSecondaryMode")) LyricSecondaryMode.fromValue(obj.optString("lyricSecondaryMode")) else fallback.lyricSecondaryMode,
                waveformStyle = if (obj.has("waveformStyle")) WaveformStyle.fromId(obj.optString("waveformStyle")) else fallback.waveformStyle,
                waveformMode = if (obj.has("waveformMode")) WaveformMode.fromId(obj.optString("waveformMode")) else fallback.waveformMode,
                waveformEnabled = obj.optBoolean("waveformEnabled", fallback.waveformEnabled),
                desktopLyricsFontSizeSp = obj.optInt("desktopLyricsFontSizeSp", fallback.desktopLyricsFontSizeSp).coerceIn(14, 32),
                desktopLyricsColor = obj.optLong("desktopLyricsColor", fallback.desktopLyricsColor),
                desktopLyricsShowTranslation = obj.optBoolean("desktopLyricsShowTranslation", fallback.desktopLyricsShowTranslation),
                desktopLyricsSecondaryMode = desktopSec,
                desktopLyricsYOffset = obj.optInt("desktopLyricsYOffset", fallback.desktopLyricsYOffset),
                eqEnabled = obj.optBoolean("eqEnabled", fallback.eqEnabled),
                eqPreset = eqPreset,
                eqBandLevelsMb = eqBands,
                bassBoostStrength = obj.optInt("bassBoostStrength", fallback.bassBoostStrength).coerceIn(0, 1000),
                surroundEnabled = obj.optBoolean("surroundEnabled", fallback.surroundEnabled),
                surroundPreset = if (obj.has("surroundPreset")) SurroundPreset.fromValue(obj.optString("surroundPreset")) else fallback.surroundPreset,
                surroundStrength = obj.optInt("surroundStrength", fallback.surroundStrength).coerceIn(0, 100),
                volumeLevelingEnabled = obj.optBoolean("volumeLevelingEnabled", fallback.volumeLevelingEnabled),
                smoothFadeEnabled = obj.optBoolean("smoothFadeEnabled", fallback.smoothFadeEnabled),
                autoPlayOnLaunch = obj.optBoolean("autoPlayOnLaunch", fallback.autoPlayOnLaunch),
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
