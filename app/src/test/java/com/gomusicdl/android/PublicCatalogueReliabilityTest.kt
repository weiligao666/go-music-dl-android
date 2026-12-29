package com.gomusicdl.android

import com.gomusicdl.android.engine.AppleProvider
import com.gomusicdl.android.engine.CollectionRef
import com.gomusicdl.android.engine.JamendoProvider
import com.gomusicdl.android.engine.JooxProvider
import com.gomusicdl.android.engine.PublicCollections
import com.gomusicdl.android.model.MusicSource
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicCatalogueReliabilityTest {
    @Test
    fun jamendoWebSearchNeverPadsWithUnrelatedSongs() {
        val requests = mutableListOf<String>()
        val provider = JamendoProvider(webSearch = { query ->
            requests += query
            if (query.contains("offset=5")) JSONArray() else JSONArray(
                """[{"id":5,"name":"Unrelated"},{"id":7,"name":"Demo","artist":{"name":"Example"}},
                   {"id":7,"name":"Demo","artist":{"name":"Example"}},{"id":"0","name":"Demo"}]"""
            )
        })
        assertTrue(provider.searchSongs("虚构检索词", 5, 1).isEmpty())
        assertEquals("7", provider.searchSongs("demo example", 5, 1).single().id)
        assertTrue(provider.searchSongs("Demo", 5, 2).isEmpty())
        assertEquals(3, requests.size)
    }

    @Test
    fun jamendoPlaylistPagesValidateIdentityAndPreserveTrackOrder() {
        val provider = JamendoProvider("00000000") { url ->
            when {
                "/playlists/tracks/" in url -> JSONObject(
                    """{"results":[{"id":"8","name":"Other"},{"id":"9","name":"Demo","tracks":[
                        {"id":72,"name":"B","position":2,"album_id":"3"},
                        {"id":71,"name":"A","position":1,"album_id":"1"}
                    ]}]}"""
                )
                "/playlists/" in url -> {
                    assertTrue(url.contains("namesearch=Demo&limit=2&offset=4"))
                    JSONObject("""{"results":[{"id":9,"name":"Demo","user_name":"Editor"}]}""")
                }
                else -> JSONObject("""{"results":[{"id":99,"name":"Wrong"}]}""")
            }
        }
        assertEquals("Editor", provider.searchPlaylists("Demo", 2, 3).single().creator)
        val (_, songs) = requireNotNull(provider.getPlaylistDetail("9"))
        assertEquals(listOf("71", "72"), songs.map { it.id })
        assertEquals(listOf("1", "3"), songs.map { it.albumId })
        assertNull(provider.getPlaylistDetail("10"))
        assertNull(provider.getSongById("32"))
    }

    @Test
    fun applePrefersDisplayedStorefrontAndChecksReturnedTrackId() {
        val requests = mutableListOf<String>()
        val provider = AppleProvider { url ->
            requests.add(url)
            when {
                "/search?" in url && "country=cn" in url -> JSONArray()
                "country=hk" in url && "/search?" in url -> JSONArray("""[{"trackId":91,"trackName":"Demo HK"}]""")
                "country=hk" in url -> JSONArray(
                    """[{"trackId":33,"trackName":"Wrong"},{"trackId":91,"trackName":"Demo HK"}]"""
                )
                else -> JSONArray("""[{"trackId":91,"trackName":"Demo CN"}]""")
            }
        }
        val song = provider.searchSongs("Demo", 1).single()
        assertEquals("hk", song.extra["country"])
        assertEquals("Demo HK", provider.getSongById(song.id)?.name)
        assertTrue(requests.last().contains("country=hk"))
        assertNull(provider.getSongById("9999"))
    }

    @Test
    fun appleAlbumLinkCarriesStorefrontAndExcludesForeignOrVideoRows() {
        val link = "https://music.apple.com/jp/album/test/901"
        val ref = requireNotNull(CollectionRef.parse(link))
        assertEquals("jp|901", ref.id)
        assertTrue(ref.album)
        assertNull(CollectionRef.parse("$link?i=13"))
        val requests = mutableListOf<String>()
        val provider = AppleProvider { url ->
            requests.add(url)
            JSONArray(
                """[{"wrapperType":"collection","collectionId":901,"collectionName":"Demo"},
                    {"wrapperType":"track","collectionId":901,"trackName":"A","trackId":1,"kind":"song"},
                    {"wrapperType":"track","collectionId":902,"trackName":"B","trackId":2},
                    {"wrapperType":"track","collectionId":901,"trackName":"C","trackId":3,"kind":"music-video"}]"""
            )
        }
        val (album, songs) = requireNotNull(provider.getAlbumDetail(ref.id))
        assertEquals("901", album.id)
        assertEquals("jp", songs.single().extra["country"])
        assertTrue(requests.single().contains("country=jp"))
        assertEquals("1", provider.getAlbumDetail("901")?.second?.single()?.id)
    }

    @Test
    fun fiveSingChecksPageAndPlaylistBeforeReadingOnlyTheMainTrackList() {
        val key = "123456789abcdef123456789"
        val list = """<a class="curr" data-page="1">1</a><a href="/demo/dj/$key.html">Demo</a>"""
        assertTrue(PublicCollections.fiveSingList(list, "Demo", 1, 2).isEmpty())
        val id = PublicCollections.fiveSingList(list, "Demo", 1, 1).single().id
        val ref = CollectionRef(MusicSource.FIVESING, id)
        val html = """
            <title>Demo - Test的歌单 - 5sing</title>
            <script>var GdID = "$key";</script>
            <ul class="c_wap dj_songitems">
              <li><a href="/yc/1.html">A</a><span class="s_soner"><a href="/x">X</a></span></li>
            </ul>
            <a href="/yc/2.html">Other</a><span class="s_soner"><a href="/y">Y</a></span>
        """.trimIndent()
        assertEquals("1|yc", PublicCollections.fiveSing(ref, html)?.second?.single()?.id)
        assertNull(PublicCollections.fiveSing(ref, html.replace(key, "aaaaaaaaaaaaaaaaaaaaaaaa")))
        assertNull(PublicCollections.fiveSing(ref.copy(album = true), html))
    }

    @Test
    fun jooxPagesDistinctResultsAndUsesTheRequestedRegionForLinks() {
        var region = ""
        val provider = JooxProvider { url ->
            region = url.substringAfter("country=").substringBefore('&')
            JSONObject(
                """{"error_code":0,"section_list":[{"item_list":[
                  {"song":[{"song_info":{"id":"one","name":"A"}},{"song_info":{"id":"one","name":"A"}}]},
                  {"song":[{"song_info":{"id":"bad/id","name":"B"}},{"song_info":{"id":"a+b=","name":"C"}}]},
                  {"album":{"id":"first","name":"D"}},{"album":{"id":"second","name":"E"}}
                ]}]}"""
            )
        }
        val song = provider.searchSongs("Example", 1, 2).single()
        assertEquals("a+b=", PublicCollections.jooxSongId(song.link))
        assertEquals("https://www.joox.com/$region/single/a%2Bb%3D", song.link)
        assertEquals("$region|second", provider.searchAlbums("Example", 1, 2).single().id)
        assertTrue(provider.searchSongs("Example", 1, 3).isEmpty())
        assertTrue(provider.searchAlbums("Example", 1, Int.MAX_VALUE).isEmpty())
    }

    @Test
    fun jooxRedirectedHomepageAndUnidentifiedRecommendationsAreNotDetails() {
        val ref = CollectionRef(MusicSource.JOOX, "hk|example")
        val html = """
            <script type="application/ld+json">
              {"@type":"MusicPlaylist","name":"Other","track":[{"name":"A","url":"https://joox.com/hk/song/abc"}]}
            </script>
        """.trimIndent()
        assertNull(PublicCollections.joox(ref, html))
        assertNull(PublicCollections.jooxSongId("https://joox.com/hk/mv/abc"))
    }
}
