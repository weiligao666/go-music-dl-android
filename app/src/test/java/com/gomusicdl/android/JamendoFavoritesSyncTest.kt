package com.gomusicdl.android

import com.gomusicdl.android.data.*
import com.gomusicdl.android.model.MusicSource
import com.gomusicdl.android.model.Song
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class JamendoFavoritesSyncTest {
    private fun song(id: String) = Song(id, "Sample $id", "Test", source = MusicSource.JAMENDO.id)
    private class Api(var rows: List<String>) : JamendoFavoriteApi {
        var account = "7"
        var repeated = false
        var reject = false
        val writes = mutableListOf<String>()
        val offsets = mutableListOf<Int>()
        override fun page(offset: Int): JSONObject {
            offsets += offset
            val tracks = JSONArray()
            rows.drop(if (repeated) 0 else offset).take(200).forEach { id ->
                tracks.put(JSONObject().put("id",id).put("name","Sample $id")
                    .put("audio","https://test.invalid/discard").put("relations",JSONObject().put("favorite","1")))
            }
            val person = JSONObject().put("id",account).put("name","tester").put("tracks",tracks)
            return JSONObject().put("headers",JSONObject().put("status","success").put("code",0))
                .put("results",JSONArray().put(person))
        }
        override fun add(trackId: String) {
            writes += trackId
            if (!reject) rows = rows + trackId
        }
    }

    @Test fun previewIsReadOnlyAndNeverIncludesOtherPlatformsOrLocalFiles() = runBlocking {
        val api = Api(listOf("1","2"))
        val local = mutableListOf(song("2"),song("3"),song("4").copy(isLocal=true),song("5").copy(source="qq"))
        val sync = JamendoFavoritesSync(api,{local},{local.addAll(it);it.size})
        val plan = sync.preview()
        assertTrue(api.writes.isEmpty())
        assertEquals(listOf("3"), plan.toUpload.map { it.id })
        assertEquals("1", plan.toImport.single().id)
        assertEquals("", plan.toImport.single().url)
        sync.apply(plan,false)
        assertTrue(api.writes.isEmpty())
        assertEquals(5, local.size)
        assertTrue(runCatching { sync.apply(plan,true) }.isFailure)
    }

    @Test fun recheckDoesNotUploadRemovedOrNewlyAddedItemsAndDoesNotAssumeSuccess() = runBlocking {
        val api = Api(listOf("1"))
        val local = mutableListOf(song("1"),song("2"),song("3"))
        val sync = JamendoFavoritesSync(api,{local},{it.size})
        val plan = sync.preview()
        local.removeAt(2)
        local += song("4")
        api.reject = true
        assertTrue(sync.apply(plan,true).contains("0 / 1"))
        assertEquals(listOf("2"),api.writes)
        api.reject = false
        assertTrue(sync.apply(sync.preview(),true).contains("2 / 2"))
        assertTrue(sync.preview().toUpload.isEmpty())
    }

    @Test fun accountChangesAbortBeforeWritesOnBothSides() = runBlocking {
        val api = Api(listOf("1"))
        val sync = JamendoFavoritesSync(api,{listOf(song("3"))},{error("must not import")})
        val preview = sync.preview()
        api.account = "8"
        assertTrue(runCatching { sync.apply(preview,true) }.isFailure)
        assertTrue(api.writes.isEmpty())
    }

    @Test fun paginationRejectsStuckPages() = runBlocking {
        val api = Api((1..202).map(Int::toString))
        assertEquals(202,api.readFavorites().tracks.size)
        assertEquals(listOf(0,200),api.offsets)
        api.repeated=true
        assertTrue(runCatching { api.readFavorites() }.isFailure)
    }
}
