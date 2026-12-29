package com.gomusicdl.android

import com.gomusicdl.android.data.ImportedLyricStore
import com.gomusicdl.android.model.MusicSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.charset.Charset

class ImportedLyricStoreTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun keysStayDistinctAcrossProvidersAndSurviveRestart() = runBlocking {
        val root = folder.newFolder()
        val store = ImportedLyricStore(root)
        for (source in MusicSource.entries) {
            val key = source.id + "::../sample/1"
            store.save(key) { ("[00:01.50]test-" + source.id).byteInputStream() }
        }
        val restarted = ImportedLyricStore(root)
        for (source in MusicSource.entries) {
            val key = source.id + "::../sample/1"
            val line = checkNotNull(restarted.read(key)).lines.single()
            assertEquals("test-" + source.id, line.text)
            assertEquals(1500L, line.startMs)
        }
        assertEquals(MusicSource.entries.size, root.listFiles()!!.size)
    }

    @Test
    fun importsWholeSecondsAndBilingualLinesThenClearsOnlyTheCopy() = runBlocking {
        val source = folder.newFile()
        source.writeText("\uFEFF[00:01]A-101\r\n[00:01]测试甲\r\n[00:02.30]A-102")
        val store = ImportedLyricStore(folder.newFolder())
        val key = "local::41"
        assertFalse(store.observe(key).first())
        store.save(key) { source.inputStream() }
        assertTrue(store.observe(key).first())
        val lyrics = checkNotNull(store.read(key))
        assertEquals(listOf(1000L, 2300L), lyrics.lines.map { it.startMs })
        assertEquals("测试甲", lyrics.lines.first().translation)
        store.clear(key)
        assertFalse(store.observe(key).first())
        assertNull(store.read(key))
        assertTrue(source.isFile)
    }

    @Test
    fun readsVttSrtAndLegacyChineseEncoding() = runBlocking {
        val store = ImportedLyricStore(folder.newFolder())
        val key = "apple::track"
        store.save(key) { "WEBVTT\n\n00:02.250 --> 00:04.000\nTest V1\n".byteInputStream() }
        val vtt = checkNotNull(store.read(key)).lines.single()
        assertEquals(2250L, vtt.startMs)
        assertEquals(4000L, vtt.endMs)
        store.save(key) { "1\r\n00:00:03,100 --> 00:00:04,000\r\nTest S1".byteInputStream(Charsets.UTF_16) }
        val srt = checkNotNull(store.read(key)).lines.single()
        assertEquals(3100L, srt.startMs)
        assertEquals("Test S1", srt.text)
        store.save(key) { "[00:12.00]测试乙".byteInputStream(Charset.forName("GB18030")) }
        assertEquals("测试乙", checkNotNull(store.read(key)).lines.single().text)
    }

    @Test
    fun malformedOrOversizeFileCannotReplaceValidImport() = runBlocking {
        val root = folder.newFolder()
        val store = ImportedLyricStore(root)
        val key = "qq::01"
        store.save(key) { "[00:00.00]sample 1".byteInputStream() }
        for (invalid in listOf(
            byteArrayOf(), "no timestamps".toByteArray(), "[00:01.00]\u0000".toByteArray(),
            ByteArray(1024 * 1024 + 1),
        )) {
            val error = runCatching { store.save(key) { invalid.inputStream() } }.exceptionOrNull()
            assertTrue(error is IllegalArgumentException)
            assertEquals("sample 1", checkNotNull(store.read(key)).lines.single().text)
        }
        assertEquals(1, root.listFiles()!!.size)
    }
}
