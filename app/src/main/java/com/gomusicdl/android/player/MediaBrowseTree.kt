package com.gomusicdl.android.player

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.gomusicdl.android.model.LocalCollection
import com.gomusicdl.android.model.PlaylistSorter
import com.gomusicdl.android.model.Song

data class BrowseLibrarySnapshot(
    val favorites: List<Song>,
    val recentPlayed: List<Song>,
    val collections: List<LocalCollection>,
    val collectionSongsLookup: (Long) -> List<Song>,
)

/**
 * Pure Media3 [MediaLibraryService] browse & search hierarchy for Android Auto,
 * Bluetooth AVRCP media browsers, wearables, and external MediaBrowser clients.
 */
object MediaBrowseTree {

    const val ROOT_ID = "auto_root"
    const val FOLDER_FAVORITES_ID = "auto_folder:favorites"
    const val FOLDER_RECENT_ID = "auto_folder:recent"
    const val FOLDER_COLLECTIONS_ID = "auto_folder:collections"

    private const val COLLECTION_FOLDER_PREFIX = "auto_folder:col:"
    private const val BROWSE_TRACK_PREFIX = "auto_track:"

    const val CTX_FAVORITES = "favorites"
    const val CTX_RECENT = "recent"
    const val CTX_SEARCH = "search"
    private const val CTX_COLLECTION_PREFIX = "col:"

    fun collectionFolderId(collectionId: Long): String = "$COLLECTION_FOLDER_PREFIX$collectionId"

    fun parseCollectionFolderId(folderId: String): Long? {
        if (!folderId.startsWith(COLLECTION_FOLDER_PREFIX)) return null
        return folderId.removePrefix(COLLECTION_FOLDER_PREFIX).toLongOrNull()
    }

    fun encodeBrowseTrackId(contextId: String, songKey: String): String {
        return "$BROWSE_TRACK_PREFIX$contextId|$songKey"
    }

    fun isBrowseTrackId(mediaId: String): Boolean {
        return mediaId.startsWith(BROWSE_TRACK_PREFIX)
    }

    fun decodeBrowseTrackId(mediaId: String): Pair<String, String>? {
        if (!isBrowseTrackId(mediaId)) return null
        val body = mediaId.removePrefix(BROWSE_TRACK_PREFIX)
        val sep = body.indexOf('|')
        if (sep <= 0 || sep >= body.lastIndex) return null
        return body.substring(0, sep) to body.substring(sep + 1)
    }

    fun buildRootItem(appName: String = "Go Music"): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(appName)
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
            .build()
        return MediaItem.Builder()
            .setMediaId(ROOT_ID)
            .setMediaMetadata(metadata)
            .build()
    }

    fun getChildren(
        parentId: String,
        page: Int,
        pageSize: Int,
        snapshot: BrowseLibrarySnapshot,
    ): List<MediaItem>? {
        val items: List<MediaItem> = when {
            parentId == ROOT_ID -> listOf(
                buildFolderItem(
                    mediaId = FOLDER_FAVORITES_ID,
                    title = "我喜欢的音乐",
                    subtitle = "${snapshot.favorites.size} 首",
                    artworkUrl = snapshot.favorites.firstOrNull()?.cover.orEmpty(),
                    mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS,
                ),
                buildFolderItem(
                    mediaId = FOLDER_RECENT_ID,
                    title = "最近播放",
                    subtitle = "${snapshot.recentPlayed.size} 首",
                    artworkUrl = snapshot.recentPlayed.firstOrNull()?.cover.orEmpty(),
                    mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
                ),
                buildFolderItem(
                    mediaId = FOLDER_COLLECTIONS_ID,
                    title = "自建歌单",
                    subtitle = "${snapshot.collections.size} 个歌单",
                    artworkUrl = snapshot.collections.firstOrNull()?.cover.orEmpty(),
                    mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS,
                ),
            )
            parentId == FOLDER_FAVORITES_ID ->
                snapshot.favorites.map { songToPlayableItem(CTX_FAVORITES, it) }
            parentId == FOLDER_RECENT_ID ->
                snapshot.recentPlayed.map { songToPlayableItem(CTX_RECENT, it) }
            parentId == FOLDER_COLLECTIONS_ID ->
                snapshot.collections.map { col ->
                    buildFolderItem(
                        mediaId = collectionFolderId(col.id),
                        title = col.name,
                        subtitle = "${col.trackCount} 首",
                        artworkUrl = col.cover,
                        mediaType = MediaMetadata.MEDIA_TYPE_PLAYLIST,
                    )
                }
            parentId.startsWith(COLLECTION_FOLDER_PREFIX) -> {
                val colId = parseCollectionFolderId(parentId) ?: return null
                val ctx = "$CTX_COLLECTION_PREFIX$colId"
                snapshot.collectionSongsLookup(colId).map { songToPlayableItem(ctx, it) }
            }
            else -> return null
        }
        return paginate(items, page, pageSize)
    }

    fun getItem(
        mediaId: String,
        snapshot: BrowseLibrarySnapshot,
        cachedSearchSongs: List<Song> = emptyList(),
    ): MediaItem? {
        return when {
            mediaId == ROOT_ID -> buildRootItem()
            mediaId == FOLDER_FAVORITES_ID -> buildFolderItem(
                mediaId = FOLDER_FAVORITES_ID,
                title = "我喜欢的音乐",
                subtitle = "${snapshot.favorites.size} 首",
                artworkUrl = snapshot.favorites.firstOrNull()?.cover.orEmpty(),
                mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS,
            )
            mediaId == FOLDER_RECENT_ID -> buildFolderItem(
                mediaId = FOLDER_RECENT_ID,
                title = "最近播放",
                subtitle = "${snapshot.recentPlayed.size} 首",
                artworkUrl = snapshot.recentPlayed.firstOrNull()?.cover.orEmpty(),
                mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
            )
            mediaId == FOLDER_COLLECTIONS_ID -> buildFolderItem(
                mediaId = FOLDER_COLLECTIONS_ID,
                title = "自建歌单",
                subtitle = "${snapshot.collections.size} 个歌单",
                artworkUrl = snapshot.collections.firstOrNull()?.cover.orEmpty(),
                mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS,
            )
            mediaId.startsWith(COLLECTION_FOLDER_PREFIX) -> {
                val colId = parseCollectionFolderId(mediaId) ?: return null
                val col = snapshot.collections.firstOrNull { it.id == colId } ?: return null
                buildFolderItem(
                    mediaId = mediaId,
                    title = col.name,
                    subtitle = "${col.trackCount} 首",
                    artworkUrl = col.cover,
                    mediaType = MediaMetadata.MEDIA_TYPE_PLAYLIST,
                )
            }
            isBrowseTrackId(mediaId) -> {
                val (song, _) = resolveBrowseSelection(mediaId, snapshot, cachedSearchSongs) ?: return null
                val (ctx, _) = decodeBrowseTrackId(mediaId) ?: return null
                songToPlayableItem(ctx, song)
            }
            else -> null
        }
    }

    fun resolveBrowseSelection(
        mediaId: String,
        snapshot: BrowseLibrarySnapshot,
        cachedSearchSongs: List<Song> = emptyList(),
    ): Pair<Song, List<Song>>? {
        val (ctx, songKey) = decodeBrowseTrackId(mediaId) ?: return null
        val queue: List<Song> = when {
            ctx == CTX_FAVORITES -> snapshot.favorites
            ctx == CTX_RECENT -> snapshot.recentPlayed
            ctx == CTX_SEARCH -> cachedSearchSongs
            ctx.startsWith(CTX_COLLECTION_PREFIX) -> {
                val colId = ctx.removePrefix(CTX_COLLECTION_PREFIX).toLongOrNull() ?: return null
                snapshot.collectionSongsLookup(colId)
            }
            else -> emptyList()
        }
        val target = queue.firstOrNull { it.uniqueKey == songKey }
            ?: snapshot.favorites.firstOrNull { it.uniqueKey == songKey }
            ?: snapshot.recentPlayed.firstOrNull { it.uniqueKey == songKey }
            ?: cachedSearchSongs.firstOrNull { it.uniqueKey == songKey }
            ?: return null
        val effectiveQueue = if (queue.any { it.uniqueKey == target.uniqueKey }) queue else listOf(target)
        return target to effectiveQueue
    }

    fun searchLocalLibrary(
        query: String,
        snapshot: BrowseLibrarySnapshot,
        limit: Int = 30,
    ): List<Song> {
        val cleaned = query.trim()
        val pool = buildList {
            addAll(snapshot.favorites)
            addAll(snapshot.recentPlayed)
            snapshot.collections.forEach { col ->
                addAll(snapshot.collectionSongsLookup(col.id))
            }
        }.distinctBy { it.uniqueKey }
        if (cleaned.isEmpty()) return pool.take(limit)
        return PlaylistSorter.filterSongs(pool, cleaned).take(limit)
    }

    fun songToPlayableItem(contextId: String, song: Song): MediaItem {
        val metaBuilder = MediaMetadata.Builder()
            .setTitle(song.name)
            .setArtist(song.artist)
            .setAlbumTitle(song.album)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
        if (song.cover.isNotBlank()) {
            runCatching { Uri.parse(song.cover) }.getOrNull()?.let { uri ->
                metaBuilder.setArtworkUri(uri)
            }
        }
        return MediaItem.Builder()
            .setMediaId(encodeBrowseTrackId(contextId, song.uniqueKey))
            .setMediaMetadata(metaBuilder.build())
            .build()
    }

    private fun buildFolderItem(
        mediaId: String,
        title: String,
        subtitle: String,
        artworkUrl: String,
        mediaType: Int,
    ): MediaItem {
        val metaBuilder = MediaMetadata.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .setMediaType(mediaType)
        if (artworkUrl.isNotBlank()) {
            runCatching { Uri.parse(artworkUrl) }.getOrNull()?.let { uri ->
                metaBuilder.setArtworkUri(uri)
            }
        }
        return MediaItem.Builder()
            .setMediaId(mediaId)
            .setMediaMetadata(metaBuilder.build())
            .build()
    }

    internal fun <T> paginate(items: List<T>, page: Int, pageSize: Int): List<T> {
        if (items.isEmpty()) return emptyList()
        if (pageSize <= 0 || pageSize == Int.MAX_VALUE) return items
        val safePage = page.coerceAtLeast(0)
        val start = safePage.toLong() * pageSize.toLong()
        if (start >= items.size) return emptyList()
        val end = minOf(items.size.toLong(), start + pageSize.toLong()).toInt()
        return items.subList(start.toInt(), end)
    }
}
