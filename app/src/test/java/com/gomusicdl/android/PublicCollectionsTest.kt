package com.gomusicdl.android

import com.gomusicdl.android.engine.CollectionRef
import com.gomusicdl.android.engine.PublicCollections
import com.gomusicdl.android.model.MusicSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicCollectionsTest {
    private val fiveKey = "0123456789abcdef01234567"

    @Test
    fun publicLinksRoundTripThroughCanonicalPages() {
        val cases = listOf(
            "https://music.apple.com/us/playlist/test/pl.fixture_01?l=en" to
                CollectionRef(MusicSource.APPLE, "us|pl.fixture_01"),
            "https://5sing.kugou.com/demo-1/dj/$fiveKey.html" to
                CollectionRef(MusicSource.FIVESING, "demo-1|$fiveKey"),
            "https://5sing.kugou.com/m/space/zj/demo-1-$fiveKey.html" to
                CollectionRef(MusicSource.FIVESING, "demo-1|$fiveKey", album = true),
            "https://joox.com/hk/playlist/Fixture%2B01%3D%3D" to
                CollectionRef(MusicSource.JOOX, "hk|Fixture+01=="),
            "https://www.jamendo.com/fr/album/751/demo?test=1" to
                CollectionRef(MusicSource.JAMENDO, "751", album = true),
            "https://jamendo.com/playlist/752/demo" to CollectionRef(MusicSource.JAMENDO, "752"),
        )
        cases.forEach { (input, expected) ->
            val ref = requireNotNull(CollectionRef.parse(input))
            assertEquals(input, expected, ref)
            assertEquals(input, expected, CollectionRef.parse(requireNotNull(ref.page())))
        }
        assertEquals("https://www.joox.com/hk/playlist/Fixture%2B01%3D%3D", cases[3].second.page())
        assertEquals("https://www.jamendo.com/album/751", cases[4].second.page())
    }

    @Test
    fun linksWithForeignHostsSongSelectorsOrInvalidIdsAreRejected() {
        listOf(
            "https://music.apple.com.example.invalid/us/playlist/pl.fixture",
            "https://music.apple.com/us/playlist/pl.fixture?i=7",
            "https://music.apple.com/us/playlist/pl.bad%2Fother",
            "https://5sing.kugou.com/demo/dj/1234.html",
            "https://joox.com/en/album/a%2Fb",
            "https://www.jamendo.com/album/0",
            "https://www.jamendo.com/playlist/-5",
            "https://jamendo.com/playlist/999999999999999999999",
            "https://www.jamendo.com/track/41",
            "file:///playlist/41",
        ).forEach { assertNull(it, CollectionRef.parse(it)) }
        assertNull(CollectionRef(MusicSource.JOOX, "hk|../demo").page())
        assertNull(CollectionRef(MusicSource.FIVESING, "../demo|$fiveKey").page())
        assertNull(CollectionRef(MusicSource.JAMENDO, "123?other=1").page())
        assertNull(CollectionRef(MusicSource.APPLE, "us|pl.fixture", album = true).page())
    }

    @Test
    fun catalogueFiltersBeforeDeduplicationAndPagination() {
        val html = """
            <a href="https://www.jamendo.com/album/51">Demo Album</a>
            <a href="https://joox.com/en/playlist/test">Demo Other Platform</a>
            <a href="https://jamendo.com/playlist/51">Unrelated</a>
            <a href="https://jamendo.com/playlist/51">Demo A &amp; B</a>
            <a href='https://www.jamendo.com/en/playlist/51/slug'>Demo Duplicate</a>
            <a href="https://jamendo.com/playlist/52">Demo C</a>
        """.trimIndent()
        val first = PublicCollections.list(html, MusicSource.JAMENDO, " demo ", limit = 1).single()
        assertEquals("51", first.id)
        assertEquals("Demo A & B", first.name)
        assertEquals("https://www.jamendo.com/playlist/51", first.link)
        val second = PublicCollections.list(html, MusicSource.JAMENDO, "DEMO", limit = 5, offset = 1)
        assertEquals(listOf("52"), second.map { it.id })
        assertTrue(PublicCollections.list(html, MusicSource.JAMENDO, "absent", 10).isEmpty())
    }

    @Test
    fun appleChecksPageIdentityAndParsesOnlyAudioTracksWithMatchingArtwork() {
        val ref = CollectionRef(MusicSource.APPLE, "us|pl.fixture")
        val html = """
            <script id="schema:music-playlist">
            {"name":"Fixture","author":{"name":"Editor"},"numTracks":1,"track":[
                {"url":"https://music.apple.com/us/song/701","audio":{"thumbnailUrl":"//example.invalid/cover.jpg"}}
            ]}
            </script>
            <script id="serialized-server-data">
            {"data":[{
                "intent":{"contentDescriptor":{"identifiers":{"storeAdamID":"pl.fixture"}}},
                "data":{"sections":[{"itemKind":"trackLockup","items":[
                    {"title":"Entry A","duration":123400,"subtitleLinks":[{"title":"Artist A"}],
                     "contentDescriptor":{"identifiers":{"storeAdamID":"701"}},
                     "tertiaryLinks":[{"title":"Album A","segue":{"destination":{
                         "contentDescriptor":{"identifiers":{"storeAdamID":"702"}}
                     }}}]},
                    {"title":"Video","contentDescriptor":{"kind":"musicVideo","identifiers":{"storeAdamID":"703"}}},
                    {"title":"Invalid","contentDescriptor":{"identifiers":{"storeAdamID":"bad"}}}
                ]}]}
            }]}
            </script>
        """.trimIndent()
        val (playlist, songs) = requireNotNull(PublicCollections.applePlaylist(ref, html))
        val track = songs.single()
        assertEquals("Editor", playlist.creator)
        assertEquals("701", track.id)
        assertEquals("Artist A", track.artist)
        assertEquals("Album A", track.album)
        assertEquals("702", track.albumId)
        assertEquals(123, track.duration)
        assertEquals("us", track.extra["country"])
        assertEquals("https://example.invalid/cover.jpg", track.cover)
        assertEquals("https://music.apple.com/us/song/701", track.link)
        assertNull(PublicCollections.applePlaylist(ref.copy(id = "us|pl.other"), html))
        assertNull(PublicCollections.applePlaylist(ref, "<html></html>"))
    }

    @Test
    fun fiveSingPreservesSongTypeAndUsesAlbumCreatorOnlyOnAlbumPages() {
        val ref = CollectionRef(MusicSource.FIVESING, "demo|$fiveKey")
        val html = """
            <title>演示合集 - 示例用户的歌单 - 5sing</title>
            <a href="/yc/501.html">A &amp; B</a><span class="s_soner"><a href="/user">作者甲</a></span>
            <a href="https://5sing.kugou.com/fc/501.html">C</a><span class="s_soner"><a href="/user">作者乙</a></span>
            <a href="/yc/501.html">Duplicate</a><span class="s_soner"><a href="/user">作者甲</a></span>
            <a href="https://example.invalid/yc/9.html">Unrelated</a>
            <a href="/bz/502.html">D</a>
        """.trimIndent()
        val (playlist, songs) = requireNotNull(PublicCollections.fiveSing(ref, html))
        assertFalse(playlist.isAlbum)
        assertEquals("演示合集", playlist.name)
        assertEquals(listOf("501|yc", "501|fc"), songs.map { it.id })
        assertEquals("A & B", songs.first().name)
        assertEquals("作者乙", songs.last().artist)
        assertEquals("fc", songs.last().extra["songtype"])
        assertEquals("https://5sing.kugou.com/fc/501.html", songs.last().link)
        val (album, tracks) = requireNotNull(
            PublicCollections.fiveSing(ref.copy(album = true), html.replace("的歌单", "的专辑"))
        )
        assertTrue(album.isAlbum)
        assertEquals(3, album.trackCount)
        assertEquals("502|bz", tracks.last().id)
        assertEquals("示例用户", tracks.last().artist)
    }

    @Test
    fun jooxReadsNestedAlbumEntriesAndRejectsWrongCollection() {
        val ref = CollectionRef(MusicSource.JOOX, "hk|demo_1", album = true)
        val html = """
            <script type="application/ld+json">
            {"@type":"MusicAlbum","name":"Fixture","url":"https://www.joox.com/hk/album/demo_1",
             "track":{"itemListElement":[
                {"item":{"name":"Entry A","url":"https://joox.com/hk/single/a%2Bb%3D","byArtist":{"name":"Artist A"}}},
                {"item":{"name":"Foreign","url":"https://example.invalid/hk/single/c"}}
             ]}}
            </script>
        """.trimIndent()
        val (album, songs) = requireNotNull(PublicCollections.joox(ref, html))
        val song = songs.single()
        assertTrue(album.isAlbum)
        assertEquals("a+b=", song.id)
        assertEquals("Artist A", song.artist)
        assertEquals("Fixture", song.album)
        assertEquals("demo_1", song.albumId)
        assertNull(PublicCollections.joox(ref.copy(id = "hk|demo_2"), html))
        assertNull(PublicCollections.joox(ref.copy(album = false), html))
    }

    @Test
    fun jooxPlaylistReadsDirectTracksAndDropsUnusableSongLinks() {
        val ref = CollectionRef(MusicSource.JOOX, "en|demo")
        val html = """
            <script type="application/ld+json">
            {"@type":"MusicPlaylist","name":"Fixture","url":"https://joox.com/en/playlist/demo","track":[
                {"name":"Entry B","url":"https://www.joox.com/en/song/demo-2"},
                {"name":"Invalid","url":"https://www.joox.com/en/song/demo%2F2"},
                {"name":"","url":"https://www.joox.com/en/song/demo-3"}
            ]}
            </script>
        """.trimIndent()
        val (playlist, songs) = requireNotNull(PublicCollections.joox(ref, html))
        assertFalse(playlist.isAlbum)
        assertEquals(1, playlist.trackCount)
        assertEquals("demo-2", songs.single().extra["songid"])
        assertNull(PublicCollections.jooxSongId("https://joox.com/en/album/demo-2"))
        assertNull(PublicCollections.jooxSongId("https://joox.com.example.invalid/en/song/demo-2"))
    }
}
