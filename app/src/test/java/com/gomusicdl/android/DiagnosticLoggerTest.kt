package com.gomusicdl.android

import com.gomusicdl.android.data.DiagnosticLogger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DiagnosticLoggerTest {

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("gomusic_diag_test").toFile()
        DiagnosticLogger.initForTestDirectory(tempDir, installCrashHandler = false)
    }

    @After
    fun tearDown() {
        DiagnosticLogger.resetForTest()
        runCatching { tempDir.deleteRecursively() }
    }

    @Test
    fun sanitize_redactsCookiesTokensPasswordsAndBasicAuthUrls() {
        val raw = """
            Cookie: MUSIC_U=deadbeef123456; SESSDATA=secret_sess_999; os=pc
            Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.payload
            {"username":"alice","password":"MySuperSecretPassword!","token":"tok_abc123"}
            GET https://cdn.y.qq.com/M800001.mp3?vkey=987654321ABCDEF&guid=1000&sign=ff00aa
            WebDAV PUT https://admin:webdavPass99@dav.example.com/music/backup.json
        """.trimIndent()

        val cleaned = DiagnosticLogger.sanitize(raw)

        assertFalse(cleaned.contains("deadbeef123456"))
        assertFalse(cleaned.contains("secret_sess_999"))
        assertFalse(cleaned.contains("eyJhbGciOiJIUzI1NiJ9"))
        assertFalse(cleaned.contains("MySuperSecretPassword!"))
        assertFalse(cleaned.contains("tok_abc123"))
        assertFalse(cleaned.contains("987654321ABCDEF"))
        assertFalse(cleaned.contains("ff00aa"))
        assertFalse(cleaned.contains("webdavPass99"))

        assertTrue(cleaned.contains("Cookie: [REDACTED]"))
        assertTrue(cleaned.contains("Authorization: [REDACTED]"))
        assertTrue(cleaned.contains("\"password\":\"***\""))
        assertTrue(cleaned.contains("vkey=***"))
        assertTrue(cleaned.contains("https://***:***@dav.example.com/music/backup.json"))
    }

    @Test
    fun memoryRingBuffer_capsAtMaxEntriesAndPreservesLatest() {
        val total = DiagnosticLogger.MAX_MEMORY_ENTRIES + 45
        for (i in 1..total) {
            DiagnosticLogger.info("Test", "Event #$i")
        }
        val snapshot = DiagnosticLogger.recentEntriesSnapshot()
        assertEquals(DiagnosticLogger.MAX_MEMORY_ENTRIES, snapshot.size)
        assertTrue(snapshot.first().contains("Event #46"))
        assertTrue(snapshot.last().contains("Event #$total"))
    }

    @Test
    fun rollingLogFiles_rotateWhenExceedingThreshold() {
        val smallMaxBytes = 512L
        repeat(20) { idx ->
            DiagnosticLogger.appendLineToDisk(
                dir = tempDir,
                line = "2026-12-18 10:00:00.000 [I/Playback] Track transition step=$idx payload=0123456789abcdef",
                maxBytes = smallMaxBytes,
            )
        }
        val currentFile = File(tempDir, "diagnostic_current.log")
        val prevFile = File(tempDir, "diagnostic_prev.log")
        assertTrue(currentFile.exists())
        assertTrue(prevFile.exists())
        assertTrue(currentFile.length() <= smallMaxBytes)
        assertTrue(prevFile.length() <= smallMaxBytes)
    }

    @Test
    fun crashCapture_writesSanitizedCrashReportWithBreadcrumbsAndClearsCleanly() {
        DiagnosticLogger.info("PlaybackSvc", "playWhenReady=false reason=audio_focus_loss(2)")
        DiagnosticLogger.warn("DesktopLyrics", "Overlay window detached")

        val boom = IllegalStateException("Auth failed for token=super_secret_token_999")
        DiagnosticLogger.recordUnhandledCrashSync(Thread.currentThread(), boom)

        val summary = DiagnosticLogger.getSummary()
        assertTrue(summary.hasCrashLog)
        assertTrue(summary.totalBytes > 0L)

        val report = DiagnosticLogger.buildReportText()
        assertTrue(report.contains("最近一次未捕获崩溃"))
        assertTrue(report.contains("IllegalStateException"))
        assertTrue(report.contains("token=***"))
        assertFalse(report.contains("super_secret_token_999"))
        assertTrue(report.contains("audio_focus_loss"))

        DiagnosticLogger.clearAll()
        val afterClear = DiagnosticLogger.getSummary()
        assertFalse(afterClear.hasCrashLog)
    }
}
