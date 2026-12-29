package com.gomusicdl.android

import com.gomusicdl.android.engine.BilibiliProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BilibiliMetadataTest {
    private val provider = BilibiliProvider()
    private val root = "BV1234567890"
    private val other = "BV1234567891"
    private val pages = JSONObject(
        """{
          "bvid":"$root","title":"示例","owner":{"name":"发布者"},"pic":"//image.invalid/a",
          "pages":[
            {"page":1,"cid":13000000001,"part":"甲","duration":30},
            {"page":2,"cid":13000000002,"part":"乙","duration":47}
          ]
        }""",
    )

    @Test fun pageNumberAndCidAddressTheSameRecordingAndUnknownValuesFailClosed() {
        val byId = checkNotNull(provider.songFromView("$root|13000000002", pages))
        val byPage = provider.songFromView("$root?from=sample&p=2", pages)
        assertEquals(byId, byPage)
        assertEquals("$root|13000000002", byId.id)
        assertEquals("示例 - 乙", byId.name)
        assertEquals(47, byId.duration)
        assertEquals("2", byId.extra["page"])
        assertEquals("https://www.bilibili.com/video/$root?p=2", byId.link)
        assertEquals("1", provider.songFromView(root, pages)?.extra?.get("page"))
        for (id in listOf("$root|9", "$root|abc", "$root?p=0", "$root?p=3", "$root|13000000002?p=1", other)) {
            assertNull(id, provider.songFromView(id, pages))
        }
    }

    @Test fun multipartDetailsPreserveOrderAndFallBackToOneBasedPageNumbers() {
        pages.getJSONArray("pages").getJSONObject(1).remove("page")
        val (playlist, songs) = checkNotNull(provider.collectionFromView(root, pages))
        assertEquals("分 P · 示例", playlist.name)
        assertEquals("pages", playlist.extra["collection_kind"])
        assertFalse(playlist.isAlbum)
        assertEquals(2, playlist.trackCount)
        assertEquals(listOf("1", "2"), songs.map { it.extra["page"] })
        assertEquals(songs.last(), provider.songFromView("$root?p=2", pages))
        assertEquals(root, songs.last().albumId)
    }

    @Test fun seasonEpisodesUseTheirOwnVideoPageAndExcludeDuplicatesAndMissingIds() {
        val season = JSONObject(
            """{
              "id":66,"title":"专题","sections":[{"episodes":[
                {"bvid":"$root","cid":13000000002,"title":"甲"},
                {"bvid":"$other","page":{"cid":44,"page":3,"duration":36},"arc":{"title":"乙"}},
                {"bvid":"$other","cid":44,"title":"乙重复"},
                {"cid":55,"title":"无视频编号"},
                {"bvid":"$other","title":"无分段编号"}
              ]}]
            }""",
        )
        val (playlist, songs) = checkNotNull(provider.collectionFromView(root, pages.put("ugc_season", season)))
        assertEquals("视频合集 · 专题", playlist.name)
        assertEquals("66", playlist.extra["season_id"])
        assertEquals("season", playlist.extra["collection_kind"])
        assertEquals(listOf("$root|13000000002", "$other|44"), songs.map { it.id })
        assertEquals(listOf("2", "3"), songs.map { it.extra["page"] })
        assertEquals("https://www.bilibili.com/video/$other?p=3", songs.last().link)
        assertEquals(36, songs.last().duration)
    }

    @Test fun searchChecksAtMostTwoDistinctCandidatesAndRejectsMisleadingTitles() {
        val single = JSONObject("""{"bvid":"$other","title":"合集","cid":11,"duration":50}""")
        assertEquals("$other|11", provider.songFromView(other, single)?.id)
        assertNull(provider.collectionFromView(other, single))
        val candidates = JSONArray(
            """[{"bvid":"BV1234567892"},{"bvid":"$other","title":"合集","videos":8},
                {"bvid":"$other","videos":8},{"bvid":"$root","page_count":2},
                {"bvid":"BV1234567893","videos":3}]""",
        )
        val probes = mutableListOf<String>()
        val results = provider.collectionsFromSearch(candidates, 10) {
            probes.add(it)
            if (it == root) pages else single
        }
        assertEquals(listOf(other, root), probes)
        assertEquals(root, results.single().id)
        assertTrue(provider.collectionsFromSearch(candidates, 0) { error("unexpected probe") }.isEmpty())
    }

    @Test fun searchDeduplicatesDifferentVideosFromOneSeason() {
        val candidates = JSONArray("""[{"bvid":"$root"},{"bvid":"$other"}]""")
        val season = JSONObject(
            """{"id":77,"title":"课程","sections":[{"episodes":[
              {"bvid":"$root","cid":10,"title":"第一节"},
              {"bvid":"$other","cid":20,"title":"第二节"}
            ]}]}""",
        )
        val results = provider.collectionsFromSearch(candidates, 8) {
            JSONObject().put("bvid", it).put("ugc_season", season)
        }
        assertEquals(1, results.size)
        assertEquals("视频合集 · 课程", results.first().name)
        assertFalse(results.first().isAlbum)
    }
}
