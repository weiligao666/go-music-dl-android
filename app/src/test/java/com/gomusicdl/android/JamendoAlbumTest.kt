package com.gomusicdl.android

import com.gomusicdl.android.engine.JamendoProvider
import com.gomusicdl.android.model.MusicSource
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JamendoAlbumTest {
    @Test
    fun officialAlbumSearchUsesOnlyConfiguredClientIdAndPaginatesByName() {
        val urls = mutableListOf<String>()
        val provider = JamendoProvider("example=hidden; client_id=test&key", webSearch = { error("web") }) { url ->
            urls.add(url)
            JSONObject(
                """{"headers":{"status":"success","code":0},"results":[
                    {"id":"411","name":"Demo A","artist_name":"Test Artist","image":"//example.invalid/c.jpg"},
                    {"id":411,"name":"Duplicate"},{"id":0,"name":"Invalid"},{"id":"412","name":null}
                ]}"""
            )
        }
        assertTrue(provider.searchAlbums("   ").isEmpty())
        assertTrue(provider.searchAlbums("A", limit = 0).isEmpty())
        val album = provider.searchAlbums(" A & B ", limit = 7, page = 3).single()
        val url = urls.single()
        assertTrue(url.startsWith("https://api.jamendo.com/v3.0/albums/?"))
        assertTrue(url.contains("client_id=test%26key"))
        assertFalse(url.contains("hidden"))
        assertTrue(url.contains("&namesearch=A%20%26%20B&limit=7&offset=14"))
        assertEquals("411", album.id)
        assertEquals("Demo A", album.name)
        assertEquals("Test Artist", album.creator)
        assertEquals(MusicSource.JAMENDO.id, album.source)
        assertTrue(album.isAlbum)
        assertEquals(0, album.trackCount)
        assertEquals("https://example.invalid/c.jpg", album.cover)
        assertEquals("https://www.jamendo.com/album/411", album.link)
    }

    @Test
    fun detailUsesMatchingAlbumOnlyAndOrdersItsTracks() {
        val provider = JamendoProvider("00000000") { url ->
            assertTrue(url.startsWith("https://api.jamendo.com/v3.0/albums/tracks/?client_id=00000000"))
            assertTrue(url.contains("&id=411&order=track_position"))
            JSONObject(
                """{"results":[
                    {"id":412,"name":"Wrong","tracks":[{"id":"99","name":"Other"}]},
                    {"id":"411","name":"Demo A","artist_name":"Test Artist","image":"//example.invalid/p.jpg",
                     "tracks":[
                        {"id":2,"position":"2","name":"Entry B","artist_name":"Test Guest","duration":"12"},
                        {"id":"1","position":1,"name":"Entry A"},
                        {"id":"1","position":3,"name":"Duplicate"},
                        {"id":"3","name":"Entry C"},
                        {"id":"4","name":"Other","album_id":412},
                        {"id":-1,"name":"Invalid"},{"id":"5"}
                    ]}
                ]}"""
            )
        }
        val (album, songs) = requireNotNull(provider.getAlbumDetail("411"))
        assertEquals(3, album.trackCount)
        assertTrue(album.isAlbum)
        assertEquals(listOf("1", "2", "3"), songs.map { it.id })
        assertTrue(songs.all { it.albumId == album.id && it.album == album.name && it.cover == album.cover })
        assertTrue(songs.all { it.source == MusicSource.JAMENDO.id })
        assertEquals("Test Artist", songs.first().artist)
        assertEquals("Test Guest", songs[1].artist)
        assertEquals(12, songs[1].duration)
    }

    @Test
    fun invalidOrMismatchedAlbumAndApiErrorsNeverYieldAnotherRecord() {
        var calls = 0
        val provider = JamendoProvider("00000000") {
            calls++
            JSONObject("""{"results":[{"id":3,"name":"Other","tracks":[]}]}""")
        }
        assertNull(provider.getAlbumDetail("0"))
        assertNull(provider.getAlbumDetail("3&limit=2"))
        assertEquals(0, calls)
        assertNull(provider.getAlbumDetail("2"))
        assertEquals(1, calls)
        val failed = JamendoProvider("00000000") {
            JSONObject("""{"headers":{"status":"failed","code":5},"results":[{"id":3,"name":"Invalid","tracks":[]}]}""")
        }
        assertNull(failed.getAlbumDetail("3"))
        assertTrue(failed.searchAlbums("Invalid").isEmpty())
    }

    @Test
    fun webResultsAreExplicitlyPartialAndNeverGroupedByTitleOrPaddedWithFeaturedSongs() {
        val provider = JamendoProvider(webSearch = { query ->
            when {
                query.contains("query=none") -> JSONArray()
                query.contains("&offset=20") -> JSONArray("""[{"id":4,"name":"D","albumId":80,"albumName":"Demo"}]""")
                else -> JSONArray(
                    """[
                        {"id":1,"name":"A","album":{"id":80,"name":"Demo"},"artist":{"name":"Test Artist"}},
                        {"id":1,"name":"A","albumId":80,"albumName":"Demo"},
                        {"id":2,"name":"B","albumId":81,"albumName":"Demo"},
                        {"id":3,"name":"C","albumName":"Demo"},
                        {"id":5,"name":"E","albumId":82}
                    ]"""
                )
            }
        }) { error("unexpected v3 request") }
        assertNull(provider.getAlbumDetail("80"))
        val albums = provider.searchAlbums("Demo", limit = 20)
        assertEquals(listOf("80", "81"), albums.map { it.id })
        assertTrue(albums.all { it.isAlbum && it.extra["partial"] == "true" && it.description.contains("client_id") })
        assertEquals("Test Artist", albums.first().creator)
        assertEquals(1, albums.first().trackCount)
        assertNull(provider.getAlbumDetail("82"))
        assertTrue(provider.searchAlbums("none").isEmpty())
        provider.searchAlbums("Demo", limit = 20, page = 2)
        val (album, tracks) = requireNotNull(provider.getAlbumDetail("80"))
        assertEquals(2, album.trackCount)
        assertEquals(setOf("1", "4"), tracks.map { it.id }.toSet())
        provider.updateCookie("00000000")
        provider.updateCookie("")
        assertNull(provider.getAlbumDetail("80"))
    }

    @Test
    fun textHasNoInventedTimingAndRealTimestampsArePreserved() {
        val provider = JamendoProvider()
        assertTrue(provider.parseJamendoLyrics("  ").isEmpty)
        val plain = provider.parseJamendoLyrics(" A \r\n\n B ")
        assertFalse(plain.isTimed)
        assertTrue(plain.rawLrc.isEmpty())
        assertEquals(listOf("A", "B"), plain.lines.map { it.text })
        assertTrue(plain.lines.all { it.startMs == 0L && it.endMs == 0L })
        assertEquals(-1, plain.activeLineIndex(5_000L))
        val timed = provider.parseJamendoLyrics("[00:01.25]A\n[00:04.00]B")
        assertTrue(timed.isTimed)
        assertEquals(listOf(1250L, 4000L), timed.lines.map { it.startMs })
    }
}
