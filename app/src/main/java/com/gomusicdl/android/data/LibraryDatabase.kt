package com.gomusicdl.android.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.gomusicdl.android.model.DownloadStatus
import com.gomusicdl.android.model.DownloadTask
import com.gomusicdl.android.model.ListeningStats
import com.gomusicdl.android.model.LocalCollection
import com.gomusicdl.android.model.LyricOverride
import com.gomusicdl.android.model.PlayMode
import com.gomusicdl.android.model.Playlist
import com.gomusicdl.android.model.SavedPlaybackState
import com.gomusicdl.android.model.Song
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal data class LegacyLibrarySnapshot(
    val favorites: List<Song> = emptyList(),
    val recentPlayed: List<Song> = emptyList(),
    val collections: List<Pair<LocalCollection, List<Song>>> = emptyList(),
    val boundPlaylists: List<Playlist> = emptyList(),
    val listeningStats: ListeningStats? = null,
    val lyricOffsets: Map<String, Long> = emptyMap(),
    val lyricOverrides: Map<String, LyricOverride> = emptyMap(),
    val downloadHistory: List<DownloadTask> = emptyList(),
    val playbackState: SavedPlaybackState? = null,
) {
    val isEmpty: Boolean
        get() = favorites.isEmpty() &&
            recentPlayed.isEmpty() &&
            collections.isEmpty() &&
            boundPlaylists.isEmpty() &&
            listeningStats == null &&
            lyricOffsets.isEmpty() &&
            lyricOverrides.isEmpty() &&
            downloadHistory.isEmpty() &&
            playbackState == null
}

/**
 * Pure JVM-testable reader & archiver for legacy v1.0–v1.6.4 `filesDir/library/` JSON files.
 */
internal object LegacyLibraryMigrator {

    private val KNOWN_ROOT_JSON_FILES = listOf(
        "favorites.json",
        "recent.json",
        "collections.json",
        "bound_playlists.json",
        "listening_stats.json",
        "lyric_offsets.json",
        "lyric_overrides.json",
        "downloads.json",
        "playback_state.json",
    )

    fun hasAnyLegacyJsonFiles(dataDir: File): Boolean {
        if (!dataDir.exists() || !dataDir.isDirectory) return false
        return dataDir.listFiles()?.any { f ->
            f.isFile && (f.name in KNOWN_ROOT_JSON_FILES || (f.name.startsWith("col_") && f.name.endsWith(".json")))
        } == true
    }

    fun readLegacyDirectory(
        dataDir: File,
        savedPlaybackSongKey: String? = null,
        savedPlaybackPositionMs: Long? = null,
    ): LegacyLibrarySnapshot {
        if (!dataDir.exists() || !dataDir.isDirectory) return LegacyLibrarySnapshot()

        val favorites = readSongListFile(File(dataDir, "favorites.json"))
        val recent = readSongListFile(File(dataDir, "recent.json")).take(100)

        val colMetas = readCollectionsMetaFile(File(dataDir, "collections.json"))
        val collections = colMetas.map { col ->
            val songs = readSongListFile(File(dataDir, "col_${col.id}.json"))
            val fixedMeta = col.copy(
                trackCount = songs.size,
                cover = col.cover.ifBlank { songs.firstOrNull()?.cover.orEmpty() },
            )
            fixedMeta to songs
        }

        val boundPlaylists = readBoundPlaylistsFile(File(dataDir, "bound_playlists.json"))
        val listeningStats = readListeningStatsFile(File(dataDir, "listening_stats.json"))
        val lyricOffsets = readLyricOffsetsFile(File(dataDir, "lyric_offsets.json"))
        val lyricOverrides = readLyricOverridesFile(File(dataDir, "lyric_overrides.json"))
        val downloads = readDownloadsFile(File(dataDir, "downloads.json"))
        val playback = readPlaybackStateFile(
            file = File(dataDir, "playback_state.json"),
            savedSongKey = savedPlaybackSongKey,
            savedPosMs = savedPlaybackPositionMs,
        )

        return LegacyLibrarySnapshot(
            favorites = favorites,
            recentPlayed = recent,
            collections = collections,
            boundPlaylists = boundPlaylists,
            listeningStats = listeningStats,
            lyricOffsets = lyricOffsets,
            lyricOverrides = lyricOverrides,
            downloadHistory = downloads,
            playbackState = playback,
        )
    }

    fun archiveLegacyJsonFiles(dataDir: File): Int {
        if (!dataDir.exists() || !dataDir.isDirectory) return 0
        var archived = 0
        dataDir.listFiles()?.forEach { file ->
            if (!file.isFile) return@forEach
            val name = file.name
            if (name.endsWith(".json.tmp")) {
                runCatching { file.delete() }
                return@forEach
            }
            val isLegacyJson = name in KNOWN_ROOT_JSON_FILES ||
                (name.startsWith("col_") && name.endsWith(".json"))
            if (isLegacyJson) {
                val bak = File(dataDir, "$name.migrated.bak")
                runCatching {
                    if (bak.exists()) bak.delete()
                    if (!file.renameTo(bak)) {
                        file.copyTo(bak, overwrite = true)
                        file.delete()
                    }
                    archived++
                }
            }
        }
        return archived
    }

    private fun readSongListFile(file: File): List<Song> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            (0 until arr.length()).mapNotNull { idx ->
                arr.optJSONObject(idx)?.let(AppRepository::jsonToSong)
            }
        }.getOrDefault(emptyList())
    }

    private fun readCollectionsMetaFile(file: File): List<LocalCollection> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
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

    private fun readBoundPlaylistsFile(file: File): List<Playlist> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                AppRepository.jsonToPlaylist(obj)?.let { pl ->
                    pl.copy(extra = pl.extra + ("bound" to "true"))
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun readListeningStatsFile(file: File): ListeningStats? {
        if (!file.exists()) return null
        return runCatching {
            AppRepository.jsonToListeningStats(JSONObject(file.readText(Charsets.UTF_8)))
        }.getOrNull()
    }

    private fun readLyricOffsetsFile(file: File): Map<String, Long> {
        if (!file.exists()) return emptyMap()
        return runCatching {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            val out = LinkedHashMap<String, Long>()
            for (k in obj.keys()) {
                val v = obj.optLong(k, 0L).coerceIn(-30_000L, 30_000L)
                if (k.isNotBlank() && v != 0L) out[k] = v
            }
            out
        }.getOrDefault(emptyMap())
    }

    private fun readLyricOverridesFile(file: File): Map<String, LyricOverride> {
        if (!file.exists()) return emptyMap()
        return runCatching {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            val out = LinkedHashMap<String, LyricOverride>()
            for (k in obj.keys()) {
                val item = obj.optJSONObject(k) ?: continue
                val songObj = item.optJSONObject("targetSong") ?: continue
                out[k] = LyricOverride(
                    targetSong = AppRepository.jsonToSong(songObj),
                    updatedAtMs = item.optLong("updatedAtMs", 0L),
                )
            }
            out
        }.getOrDefault(emptyMap())
    }

    private fun readDownloadsFile(file: File): List<DownloadTask> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            (0 until arr.length()).mapNotNull { idx ->
                arr.optJSONObject(idx)?.let(LibraryDatabase::jsonToDownloadTask)
            }
        }.getOrDefault(emptyList())
    }

    private fun readPlaybackStateFile(
        file: File,
        savedSongKey: String?,
        savedPosMs: Long?,
    ): SavedPlaybackState? {
        if (!file.exists()) return null
        return runCatching {
            LibraryDatabase.jsonToPlaybackState(
                obj = JSONObject(file.readText(Charsets.UTF_8)),
                savedSongKey = savedSongKey,
                savedPosMs = savedPosMs,
            )
        }.getOrNull()
    }
}

/**
 * WAL-mode relational SQLite storage engine replacing full-file JSON rewrites.
 * Provides ACID transactions, indexed queries, incremental single-row mutations,
 * and automatic one-time migration from legacy `library/` JSON files.
 */
class LibraryDatabase(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS song_lists (
                list_type TEXT NOT NULL,
                song_key TEXT NOT NULL,
                sort_order INTEGER NOT NULL,
                song_json TEXT NOT NULL,
                PRIMARY KEY (list_type, song_key)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_song_lists_order ON song_lists(list_type, sort_order ASC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS collections (
                id INTEGER PRIMARY KEY,
                name TEXT NOT NULL,
                description TEXT NOT NULL,
                cover TEXT NOT NULL,
                track_count INTEGER NOT NULL,
                created_at INTEGER NOT NULL,
                sort_order INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_collections_order ON collections(sort_order ASC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS collection_songs (
                collection_id INTEGER NOT NULL,
                song_key TEXT NOT NULL,
                sort_order INTEGER NOT NULL,
                song_json TEXT NOT NULL,
                PRIMARY KEY (collection_id, song_key),
                FOREIGN KEY (collection_id) REFERENCES collections(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_collection_songs_order ON collection_songs(collection_id, sort_order ASC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS bound_playlists (
                playlist_key TEXT PRIMARY KEY,
                sort_order INTEGER NOT NULL,
                playlist_json TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_bound_playlists_order ON bound_playlists(sort_order ASC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS lyric_offsets (
                song_key TEXT PRIMARY KEY,
                offset_ms INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS lyric_overrides (
                song_key TEXT PRIMARY KEY,
                target_song_json TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS download_history (
                task_id TEXT PRIMARY KEY,
                sort_order INTEGER NOT NULL,
                task_json TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_download_history_order ON download_history(sort_order ASC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS kv_documents (
                doc_key TEXT PRIMARY KEY,
                payload_json TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Schema v1 baseline; future schema evolutions add incremental ALTER TABLE / migration blocks here.
        onCreate(db)
    }

    // ==================== Automatic One-Time Legacy JSON Migration ====================

    fun migrateFromLegacyJsonIfNeeded(
        legacyDir: File,
        savedPlaybackSongKey: String?,
        savedPlaybackPositionMs: Long?,
    ) {
        if (getDocument(DOC_LEGACY_MIGRATED_V1) == "1") return
        val hasLegacy = LegacyLibraryMigrator.hasAnyLegacyJsonFiles(legacyDir)
        if (!hasLegacy) {
            putDocument(DOC_LEGACY_MIGRATED_V1, "1")
            return
        }

        val snapshot = LegacyLibraryMigrator.readLegacyDirectory(
            dataDir = legacyDir,
            savedPlaybackSongKey = savedPlaybackSongKey,
            savedPlaybackPositionMs = savedPlaybackPositionMs,
        )

        val db = writableDatabase
        db.beginTransaction()
        try {
            if (snapshot.favorites.isNotEmpty()) {
                replaceSongListInTx(db, LIST_FAVORITES, snapshot.favorites)
            }
            if (snapshot.recentPlayed.isNotEmpty()) {
                replaceSongListInTx(db, LIST_RECENT, snapshot.recentPlayed)
            }
            if (snapshot.collections.isNotEmpty()) {
                replaceAllCollectionsInTx(db, snapshot.collections)
            }
            if (snapshot.boundPlaylists.isNotEmpty()) {
                replaceBoundPlaylistsInTx(db, snapshot.boundPlaylists)
            }
            if (snapshot.listeningStats != null) {
                putDocumentInTx(
                    db,
                    DOC_LISTENING_STATS,
                    AppRepository.listeningStatsToJson(snapshot.listeningStats).toString(),
                )
            }
            if (snapshot.lyricOffsets.isNotEmpty()) {
                replaceLyricOffsetsInTx(db, snapshot.lyricOffsets)
            }
            if (snapshot.lyricOverrides.isNotEmpty()) {
                replaceLyricOverridesInTx(db, snapshot.lyricOverrides)
            }
            if (snapshot.downloadHistory.isNotEmpty()) {
                replaceDownloadHistoryInTx(db, snapshot.downloadHistory)
            }
            if (snapshot.playbackState != null) {
                putDocumentInTx(
                    db,
                    DOC_PLAYBACK_STATE,
                    playbackStateToJson(snapshot.playbackState).toString(),
                )
            }
            putDocumentInTx(db, DOC_LEGACY_MIGRATED_V1, "1")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        val archivedFiles = LegacyLibraryMigrator.archiveLegacyJsonFiles(legacyDir)
        DiagnosticLogger.info(
            "LibraryDB",
            "Migrated legacy JSON files ($archivedFiles archived) -> SQLite WAL: " +
                "favorites=${snapshot.favorites.size}, recent=${snapshot.recentPlayed.size}, " +
                "collections=${snapshot.collections.size}, downloads=${snapshot.downloadHistory.size}",
        )
    }

    // ==================== Favorites & Recent Song Lists ====================

    fun loadSongList(listType: String): List<Song> {
        val out = mutableListOf<Song>()
        readableDatabase.rawQuery(
            "SELECT song_json FROM song_lists WHERE list_type = ? ORDER BY sort_order ASC",
            arrayOf(listType),
        ).use { c ->
            while (c.moveToNext()) {
                val raw = c.getString(0) ?: continue
                runCatching { AppRepository.jsonToSong(JSONObject(raw)) }
                    .getOrNull()
                    ?.let { out.add(it) }
            }
        }
        return out
    }

    /**
     * Incremental O(K) front insertion without rewriting untouched rows in the list.
     */
    fun prependSongs(listType: String, songs: List<Song>, maxCap: Int = 0) {
        if (songs.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            var minOrder = 0L
            db.rawQuery(
                "SELECT COALESCE(MIN(sort_order), 0) FROM song_lists WHERE list_type = ?",
                arrayOf(listType),
            ).use { c ->
                if (c.moveToFirst()) minOrder = c.getLong(0)
            }

            val stmt = db.compileStatement(
                "INSERT OR REPLACE INTO song_lists (list_type, song_key, sort_order, song_json) VALUES (?, ?, ?, ?)"
            )
            val startOrder = minOrder - songs.size
            songs.forEachIndexed { idx, song ->
                stmt.clearBindings()
                stmt.bindString(1, listType)
                stmt.bindString(2, song.uniqueKey)
                stmt.bindLong(3, startOrder + idx)
                stmt.bindString(4, AppRepository.songToJson(song).toString())
                stmt.executeInsert()
            }

            if (maxCap > 0) {
                db.execSQL(
                    """
                    DELETE FROM song_lists
                    WHERE list_type = ? AND song_key NOT IN (
                        SELECT song_key FROM song_lists WHERE list_type = ? ORDER BY sort_order ASC LIMIT ?
                    )
                    """.trimIndent(),
                    arrayOf<Any>(listType, listType, maxCap),
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun removeSongs(listType: String, songKeys: Collection<String>) {
        if (songKeys.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            val stmt = db.compileStatement(
                "DELETE FROM song_lists WHERE list_type = ? AND song_key = ?"
            )
            songKeys.forEach { key ->
                stmt.clearBindings()
                stmt.bindString(1, listType)
                stmt.bindString(2, key)
                stmt.executeUpdateDelete()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun replaceSongList(listType: String, songs: List<Song>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            replaceSongListInTx(db, listType, songs)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun replaceSongListInTx(db: SQLiteDatabase, listType: String, songs: List<Song>) {
        db.delete("song_lists", "list_type = ?", arrayOf(listType))
        if (songs.isEmpty()) return
        val stmt = db.compileStatement(
            "INSERT OR REPLACE INTO song_lists (list_type, song_key, sort_order, song_json) VALUES (?, ?, ?, ?)"
        )
        songs.forEachIndexed { idx, song ->
            stmt.clearBindings()
            stmt.bindString(1, listType)
            stmt.bindString(2, song.uniqueKey)
            stmt.bindLong(3, idx.toLong())
            stmt.bindString(4, AppRepository.songToJson(song).toString())
            stmt.executeInsert()
        }
    }

    // ==================== Local Collections (自建歌单) ====================

    fun loadCollections(): List<LocalCollection> {
        val out = mutableListOf<LocalCollection>()
        readableDatabase.rawQuery(
            "SELECT id, name, description, cover, track_count, created_at FROM collections ORDER BY sort_order ASC, created_at DESC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    LocalCollection(
                        id = c.getLong(0),
                        name = c.getString(1).orEmpty(),
                        description = c.getString(2).orEmpty(),
                        cover = c.getString(3).orEmpty(),
                        trackCount = c.getInt(4),
                        createdAt = c.getLong(5),
                    )
                )
            }
        }
        return out
    }

    fun loadCollectionSongs(collectionId: Long): List<Song> {
        val out = mutableListOf<Song>()
        readableDatabase.rawQuery(
            "SELECT song_json FROM collection_songs WHERE collection_id = ? ORDER BY sort_order ASC",
            arrayOf(collectionId.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                val raw = c.getString(0) ?: continue
                runCatching { AppRepository.jsonToSong(JSONObject(raw)) }
                    .getOrNull()
                    ?.let { out.add(it) }
            }
        }
        return out
    }

    fun insertCollectionAtFront(collection: LocalCollection, songs: List<Song>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            var minOrder = 0L
            db.rawQuery("SELECT COALESCE(MIN(sort_order), 0) FROM collections", null).use { c ->
                if (c.moveToFirst()) minOrder = c.getLong(0)
            }
            val cv = ContentValues().apply {
                put("id", collection.id)
                put("name", collection.name)
                put("description", collection.description)
                put("cover", collection.cover)
                put("track_count", collection.trackCount)
                put("created_at", collection.createdAt)
                put("sort_order", minOrder - 1L)
            }
            db.insertWithOnConflict("collections", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            replaceCollectionSongsInTx(db, collection.id, songs)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun updateCollectionMeta(collection: LocalCollection) {
        val cv = ContentValues().apply {
            put("name", collection.name)
            put("description", collection.description)
            put("cover", collection.cover)
            put("track_count", collection.trackCount)
        }
        writableDatabase.update("collections", cv, "id = ?", arrayOf(collection.id.toString()))
    }

    fun updateCollectionSongsAndMeta(collection: LocalCollection, songs: List<Song>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("name", collection.name)
                put("description", collection.description)
                put("cover", collection.cover)
                put("track_count", songs.size)
            }
            db.update("collections", cv, "id = ?", arrayOf(collection.id.toString()))
            replaceCollectionSongsInTx(db, collection.id, songs)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun deleteCollection(collectionId: Long) {
        // Foreign key ON DELETE CASCADE automatically deletes matching rows in collection_songs
        writableDatabase.delete("collections", "id = ?", arrayOf(collectionId.toString()))
    }

    fun replaceAllCollections(items: List<Pair<LocalCollection, List<Song>>>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            replaceAllCollectionsInTx(db, items)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun replaceAllCollectionsInTx(
        db: SQLiteDatabase,
        items: List<Pair<LocalCollection, List<Song>>>,
    ) {
        db.delete("collection_songs", null, null)
        db.delete("collections", null, null)
        items.forEachIndexed { idx, (col, songs) ->
            val cv = ContentValues().apply {
                put("id", col.id)
                put("name", col.name)
                put("description", col.description)
                put("cover", col.cover.ifBlank { songs.firstOrNull()?.cover.orEmpty() })
                put("track_count", songs.size)
                put("created_at", col.createdAt)
                put("sort_order", idx.toLong())
            }
            db.insertWithOnConflict("collections", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            replaceCollectionSongsInTx(db, col.id, songs)
        }
    }

    private fun replaceCollectionSongsInTx(db: SQLiteDatabase, collectionId: Long, songs: List<Song>) {
        db.delete("collection_songs", "collection_id = ?", arrayOf(collectionId.toString()))
        if (songs.isEmpty()) return
        val stmt = db.compileStatement(
            "INSERT OR REPLACE INTO collection_songs (collection_id, song_key, sort_order, song_json) VALUES (?, ?, ?, ?)"
        )
        songs.forEachIndexed { idx, song ->
            stmt.clearBindings()
            stmt.bindLong(1, collectionId)
            stmt.bindString(2, song.uniqueKey)
            stmt.bindLong(3, idx.toLong())
            stmt.bindString(4, AppRepository.songToJson(song).toString())
            stmt.executeInsert()
        }
    }

    // ==================== Bound Platform Playlists ====================

    fun loadBoundPlaylists(): List<Playlist> {
        val out = mutableListOf<Playlist>()
        readableDatabase.rawQuery(
            "SELECT playlist_json FROM bound_playlists ORDER BY sort_order ASC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val raw = c.getString(0) ?: continue
                runCatching { AppRepository.jsonToPlaylist(JSONObject(raw)) }
                    .getOrNull()
                    ?.let { pl -> out.add(pl.copy(extra = pl.extra + ("bound" to "true"))) }
            }
        }
        return out
    }

    fun prependBoundPlaylist(playlist: Playlist) {
        val key = "${playlist.source}::${playlist.id}"
        val marked = playlist.copy(extra = playlist.extra + ("bound" to "true"))
        val db = writableDatabase
        db.beginTransaction()
        try {
            var minOrder = 0L
            db.rawQuery("SELECT COALESCE(MIN(sort_order), 0) FROM bound_playlists", null).use { c ->
                if (c.moveToFirst()) minOrder = c.getLong(0)
            }
            val cv = ContentValues().apply {
                put("playlist_key", key)
                put("sort_order", minOrder - 1L)
                put("playlist_json", AppRepository.playlistToJson(marked).toString())
            }
            db.insertWithOnConflict("bound_playlists", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun updateBoundPlaylist(playlist: Playlist) {
        val key = "${playlist.source}::${playlist.id}"
        val marked = playlist.copy(extra = playlist.extra + ("bound" to "true"))
        val cv = ContentValues().apply {
            put("playlist_json", AppRepository.playlistToJson(marked).toString())
        }
        writableDatabase.update("bound_playlists", cv, "playlist_key = ?", arrayOf(key))
    }

    fun deleteBoundPlaylist(key: String) {
        writableDatabase.delete("bound_playlists", "playlist_key = ?", arrayOf(key))
    }

    fun replaceBoundPlaylists(list: List<Playlist>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            replaceBoundPlaylistsInTx(db, list)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun replaceBoundPlaylistsInTx(db: SQLiteDatabase, list: List<Playlist>) {
        db.delete("bound_playlists", null, null)
        if (list.isEmpty()) return
        val stmt = db.compileStatement(
            "INSERT OR REPLACE INTO bound_playlists (playlist_key, sort_order, playlist_json) VALUES (?, ?, ?)"
        )
        list.forEachIndexed { idx, pl ->
            val marked = pl.copy(extra = pl.extra + ("bound" to "true"))
            stmt.clearBindings()
            stmt.bindString(1, "${marked.source}::${marked.id}")
            stmt.bindLong(2, idx.toLong())
            stmt.bindString(3, AppRepository.playlistToJson(marked).toString())
            stmt.executeInsert()
        }
    }

    // ==================== Lyric Offsets & Overrides ====================

    fun loadLyricOffsets(): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        readableDatabase.rawQuery(
            "SELECT song_key, offset_ms FROM lyric_offsets ORDER BY updated_at ASC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val k = c.getString(0).orEmpty()
                val v = c.getLong(1).coerceIn(-30_000L, 30_000L)
                if (k.isNotBlank() && v != 0L) out[k] = v
            }
        }
        return out
    }

    fun upsertLyricOffset(songKey: String, offsetMs: Long, maxCap: Int = 500) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (offsetMs == 0L) {
                db.delete("lyric_offsets", "song_key = ?", arrayOf(songKey))
            } else {
                val cv = ContentValues().apply {
                    put("song_key", songKey)
                    put("offset_ms", offsetMs)
                    put("updated_at", System.currentTimeMillis())
                }
                db.insertWithOnConflict("lyric_offsets", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                db.execSQL(
                    """
                    DELETE FROM lyric_offsets WHERE song_key NOT IN (
                        SELECT song_key FROM lyric_offsets ORDER BY updated_at DESC LIMIT ?
                    )
                    """.trimIndent(),
                    arrayOf<Any>(maxCap),
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun replaceLyricOffsets(map: Map<String, Long>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            replaceLyricOffsetsInTx(db, map)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun replaceLyricOffsetsInTx(db: SQLiteDatabase, map: Map<String, Long>) {
        db.delete("lyric_offsets", null, null)
        if (map.isEmpty()) return
        val stmt = db.compileStatement(
            "INSERT OR REPLACE INTO lyric_offsets (song_key, offset_ms, updated_at) VALUES (?, ?, ?)"
        )
        val baseNow = System.currentTimeMillis()
        var idx = 0L
        map.forEach { (k, v) ->
            if (k.isNotBlank() && v != 0L) {
                stmt.clearBindings()
                stmt.bindString(1, k)
                stmt.bindLong(2, v.coerceIn(-30_000L, 30_000L))
                stmt.bindLong(3, baseNow + idx++)
                stmt.executeInsert()
            }
        }
    }

    fun loadLyricOverrides(): Map<String, LyricOverride> {
        val out = LinkedHashMap<String, LyricOverride>()
        readableDatabase.rawQuery(
            "SELECT song_key, target_song_json, updated_at FROM lyric_overrides ORDER BY updated_at ASC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val k = c.getString(0).orEmpty()
                val raw = c.getString(1) ?: continue
                val ts = c.getLong(2)
                if (k.isNotBlank()) {
                    runCatching { AppRepository.jsonToSong(JSONObject(raw)) }
                        .getOrNull()
                        ?.let { song -> out[k] = LyricOverride(targetSong = song, updatedAtMs = ts) }
                }
            }
        }
        return out
    }

    fun upsertLyricOverride(songKey: String, override: LyricOverride, maxCap: Int = 300) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("song_key", songKey)
                put("target_song_json", AppRepository.songToJson(override.targetSong).toString())
                put("updated_at", override.updatedAtMs)
            }
            db.insertWithOnConflict("lyric_overrides", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            db.execSQL(
                """
                DELETE FROM lyric_overrides WHERE song_key NOT IN (
                    SELECT song_key FROM lyric_overrides ORDER BY updated_at DESC LIMIT ?
                )
                """.trimIndent(),
                arrayOf<Any>(maxCap),
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun deleteLyricOverride(songKey: String) {
        writableDatabase.delete("lyric_overrides", "song_key = ?", arrayOf(songKey))
    }

    fun replaceLyricOverrides(map: Map<String, LyricOverride>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            replaceLyricOverridesInTx(db, map)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun replaceLyricOverridesInTx(db: SQLiteDatabase, map: Map<String, LyricOverride>) {
        db.delete("lyric_overrides", null, null)
        if (map.isEmpty()) return
        val stmt = db.compileStatement(
            "INSERT OR REPLACE INTO lyric_overrides (song_key, target_song_json, updated_at) VALUES (?, ?, ?)"
        )
        map.forEach { (k, v) ->
            if (k.isNotBlank()) {
                stmt.clearBindings()
                stmt.bindString(1, k)
                stmt.bindString(2, AppRepository.songToJson(v.targetSong).toString())
                stmt.bindLong(3, v.updatedAtMs)
                stmt.executeInsert()
            }
        }
    }

    // ==================== Download History ====================

    fun loadDownloadHistory(): List<DownloadTask> {
        val out = mutableListOf<DownloadTask>()
        readableDatabase.rawQuery(
            "SELECT task_json FROM download_history ORDER BY sort_order ASC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val raw = c.getString(0) ?: continue
                runCatching { jsonToDownloadTask(JSONObject(raw)) }
                    .getOrNull()
                    ?.let { out.add(it) }
            }
        }
        return DownloadFiles.markPreviewAliases(out)
    }

    fun replaceDownloadHistory(tasks: List<DownloadTask>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            replaceDownloadHistoryInTx(db, tasks)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun replaceDownloadHistoryInTx(db: SQLiteDatabase, tasks: List<DownloadTask>) {
        db.delete("download_history", null, null)
        val capped = tasks.take(200)
        if (capped.isEmpty()) return
        val stmt = db.compileStatement(
            "INSERT OR REPLACE INTO download_history (task_id, sort_order, task_json) VALUES (?, ?, ?)"
        )
        capped.forEachIndexed { idx, task ->
            stmt.clearBindings()
            stmt.bindString(1, task.id)
            stmt.bindLong(2, idx.toLong())
            stmt.bindString(3, downloadTaskToJson(task).toString())
            stmt.executeInsert()
        }
    }

    // ==================== Key-Value Structured Documents ====================

    fun getDocument(docKey: String): String? {
        readableDatabase.rawQuery(
            "SELECT payload_json FROM kv_documents WHERE doc_key = ?",
            arrayOf(docKey),
        ).use { c ->
            return if (c.moveToFirst()) c.getString(0) else null
        }
    }

    fun putDocument(docKey: String, payloadJson: String) {
        putDocumentInTx(writableDatabase, docKey, payloadJson)
    }

    fun deleteDocument(docKey: String) {
        writableDatabase.delete("kv_documents", "doc_key = ?", arrayOf(docKey))
    }

    private fun putDocumentInTx(db: SQLiteDatabase, docKey: String, payloadJson: String) {
        val cv = ContentValues().apply {
            put("doc_key", docKey)
            put("payload_json", payloadJson)
            put("updated_at", System.currentTimeMillis())
        }
        db.insertWithOnConflict("kv_documents", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    companion object {
        const val DATABASE_NAME = "go_music_library.db"
        const val DATABASE_VERSION = 1

        const val LIST_FAVORITES = "favorites"
        const val LIST_RECENT = "recent"

        const val DOC_LEGACY_MIGRATED_V1 = "legacy_json_migrated_v1"
        const val DOC_LISTENING_STATS = "listening_stats"
        const val DOC_PLAYBACK_STATE = "playback_state"
        const val DOC_SEARCH_HISTORY = "search_history"

        internal fun downloadTaskToJson(t: DownloadTask): JSONObject = JSONObject()
            .put("id", t.id)
            .put("song", AppRepository.songToJson(t.song))
            .put("requestedQuality", t.requestedQuality)
            .put("status", t.status.name)
            .put("bytesDownloaded", t.bytesDownloaded)
            .put("totalBytes", t.totalBytes)
            .put("savedPath", t.savedPath)
            .put("savedUri", t.savedUri)
            .put("lyricPath", t.lyricPath)
            .put("ext", t.ext)
            .put("resolvedBitrate", t.resolvedBitrate)
            .put("resolvedSource", t.resolvedSource)
            .put("isPreview", t.isPreview)
            .put("message", t.message)
            .put("warning", t.warning)
            .put("createdAt", t.createdAt)

        internal fun jsonToDownloadTask(obj: JSONObject): DownloadTask? {
            val songObj = obj.optJSONObject("song") ?: return null
            val rawStatus = runCatching { DownloadStatus.valueOf(obj.optString("status")) }
                .getOrDefault(DownloadStatus.CANCELLED)
            val restoredStatus = if (rawStatus.isActive) DownloadStatus.CANCELLED else rawStatus
            val restoredMsg = if (rawStatus.isActive) {
                "上次下载未完成，可点击重试"
            } else {
                obj.optString("message")
            }
            return DownloadTask(
                id = obj.optString("id"),
                song = AppRepository.jsonToSong(songObj),
                requestedQuality = obj.optString("requestedQuality", "auto"),
                status = restoredStatus,
                progress = if (restoredStatus.isPlayable) 1f else 0f,
                bytesDownloaded = obj.optLong("bytesDownloaded"),
                totalBytes = obj.optLong("totalBytes"),
                savedPath = obj.optString("savedPath"),
                savedUri = obj.optString("savedUri"),
                lyricPath = obj.optString("lyricPath"),
                ext = obj.optString("ext"),
                resolvedBitrate = obj.optInt("resolvedBitrate", 0),
                resolvedSource = obj.optString("resolvedSource", ""),
                isPreview = obj.optBoolean("isPreview", obj.optString("warning").contains(DownloadFiles.PREVIEW_WARNING)),
                message = restoredMsg,
                warning = obj.optString("warning"),
                createdAt = obj.optLong("createdAt"),
            )
        }

        internal fun playbackStateToJson(state: SavedPlaybackState): JSONObject = JSONObject().apply {
            val arr = JSONArray()
            state.queue.take(300).forEach { arr.put(AppRepository.songToJson(it)) }
            put("queue", arr)
            put("currentIndex", state.currentIndex)
            put("positionMs", state.positionMs.coerceAtLeast(0L))
            put("playMode", state.playMode.name)
            put("playbackSpeed", state.playbackSpeed.toDouble())
        }

        internal fun jsonToPlaybackState(
            obj: JSONObject,
            savedSongKey: String?,
            savedPosMs: Long?,
        ): SavedPlaybackState {
            val qArr = obj.optJSONArray("queue") ?: JSONArray()
            val queue = (0 until qArr.length()).mapNotNull { idx ->
                qArr.optJSONObject(idx)?.let(AppRepository::jsonToSong)
            }
            val idx = obj.optInt("currentIndex", -1).let {
                if (it in queue.indices) it else if (queue.isNotEmpty()) 0 else -1
            }
            val currentKey = queue.getOrNull(idx)?.uniqueKey
            val jsonPos = obj.optLong("positionMs", 0L).coerceAtLeast(0L)
            val pos = if (currentKey != null && savedSongKey == currentKey && savedPosMs != null) {
                savedPosMs.coerceAtLeast(0L)
            } else {
                jsonPos
            }
            val mode = runCatching { PlayMode.valueOf(obj.optString("playMode", PlayMode.ORDER.name)) }
                .getOrDefault(PlayMode.ORDER)
            val speed = obj.optDouble("playbackSpeed", 1.0).toFloat().coerceIn(0.5f, 2.0f)
            return SavedPlaybackState(
                queue = queue,
                currentIndex = idx,
                positionMs = pos,
                playMode = mode,
                playbackSpeed = speed,
            )
        }
    }
}
