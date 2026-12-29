package com.gomusicdl.android

import com.gomusicdl.android.data.ApkArchiveInspection
import com.gomusicdl.android.data.ApkDelta
import com.gomusicdl.android.data.AppUpdater
import com.gomusicdl.android.data.ReleaseUpdateInfo
import com.gomusicdl.android.data.UpdateStage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.DeflaterOutputStream

class ApkDeltaTest {
    @get:Rule val folder = TemporaryFolder()
    private val original = byteArrayOf(80, 75, 3, 4) + ByteArray(80_000) { it.toByte() }
    private val target = original.copyOf(70_000) + "new".toByteArray()
    private val installed by lazy { folder.newFile("base.apk").apply { writeBytes(original) } }
    private val staging by lazy { File(folder.root, "staging.apk") }
    private val baseHash = AppUpdater.sha256Hex(original)
    private val targetHash = AppUpdater.sha256Hex(target)
    private val prefix = "${AppUpdater.RELEASES_PAGE_URL}/download/v1.9.1/"
    private val name = "go-music-android-from-$baseHash.gmpatch"
    private val calls = mutableListOf<UpdateStage>()
    private val events = mutableListOf<UpdateStage>()
    private val failures = mutableListOf<Exception>()

    private fun patch(writeOps: DataOutputStream.() -> Unit = {
        writeByte(0); writeInt(0); writeInt(70_000)
        writeByte(1); writeInt(3); writeBytes("new")
    }): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(DeflaterOutputStream(out)).use {
            it.writeBytes("GMDIFF01")
            it.write(MessageDigest.getInstance("SHA-256").digest(original))
            it.write(MessageDigest.getInstance("SHA-256").digest(target))
            it.writeInt(target.size)
            it.writeOps()
        }
        return out.toByteArray()
    }

    private fun json(bytes: ByteArray) = """{"tag_name":"v1.9.1","assets":[
        {"name":"$name","size":${bytes.size},"digest":"sha256:${AppUpdater.sha256Hex(bytes)}",
         "browser_download_url":"$prefix$name"},
        {"name":"go-music-android.apk","size":${target.size},"digest":"sha256:$targetHash",
         "browser_download_url":"${prefix}go-music-android.apk"}]}"""

    private fun release(bytes: ByteArray) = requireNotNull(AppUpdater.parseReleaseApiJson(json(bytes), installed))

    private fun prepare(
        bytes: ByteArray,
        info: ReleaseUpdateInfo = release(bytes),
        full: ByteArray = target,
        verify: (File) -> Unit = {},
        beforeDownload: (UpdateStage) -> Unit = {},
    ) = runBlocking {
        AppUpdater.prepareUpdate(installed, staging, info, { events.add(it.stage) },
            download = { url, file, size, stage ->
                calls.add(stage)
                beforeDownload(stage)
                val isDelta = stage == UpdateStage.PATCH
                assertEquals(prefix + (if (isDelta) name else "go-music-android.apk"), url)
                val content = if (isDelta) bytes else full
                assertEquals(content.size.toLong(), size)
                file.writeBytes(content)
            }, verify = verify, onFallback = { failures.add(it) })
    }

    @Test fun onlySelectsExactBaseOnSameReleaseWithDigestsAndSavings() {
        val bytes = patch()
        val assets = json(bytes)
        assertEquals(baseHash, release(bytes).delta?.baseSha256)
        assertNull(AppUpdater.parseReleaseApiJson(assets, installed, "1.9.1")?.delta)
        assertNull(AppUpdater.parseReleaseApiJson(assets)?.delta)
        listOf(
            assets.replace(baseHash, "c".repeat(64)),
            assets.replace(prefix + name, "https://example.org/$name"),
            assets.replace(prefix + name, prefix.replace("1.9.1", "1.9.0") + name),
            assets.replace("sha256:$targetHash", ""),
            assets.replace("sha256:${AppUpdater.sha256Hex(bytes)}", ""),
            assets.replace("\"size\":${bytes.size}", "\"size\":64000"),
            assets.replace("\"size\":${bytes.size}", "\"size\":0"),
        ).forEach { assertNull(requireNotNull(AppUpdater.parseReleaseApiJson(it, installed)).delta) }
    }

    @Test fun rebuildsSignedBytesAndChecksFinalArchiveWithoutDownloadingFull() {
        var verified = 0
        prepare(patch(), verify = { assertArrayEquals(target, it.readBytes()); verified++ })
        assertEquals(1, verified)
        assertEquals(listOf(UpdateStage.PATCH), calls)
        assertEquals(listOf(UpdateStage.APPLYING), events)
        assertArrayEquals(original, installed.readBytes())
        assertFalse(File(folder.root, "staging.apk.gmpatch").exists())
    }

    @Test fun noMatchDownloadsOnlyTheFullApk() {
        val bytes = patch()
        prepare(bytes, release(bytes).copy(delta = null))
        assertEquals(listOf(UpdateStage.FULL), calls)
        assertArrayEquals(target, staging.readBytes())
    }

    @Test fun validatesLengthsAndOperandsAndRejectsTrailingData() {
        val valid = patch()
        listOf(
            patch { writeByte(0); writeInt(-1); writeInt(1) },
            patch { writeByte(0); writeInt(original.size); writeInt(1) },
            patch { writeByte(1); writeInt(0) },
            patch { writeByte(1); writeInt(Int.MAX_VALUE) },
            patch { writeByte(42) },
            patch { writeByte(0); writeInt(0); writeInt(target.size); writeByte(0) },
            valid.copyOf(valid.size - 1), valid + byteArrayOf(1),
        ).forEach { bytes ->
            calls.clear()
            prepare(bytes)
            assertEquals(listOf(UpdateStage.PATCH, UpdateStage.FALLBACK), calls)
            assertArrayEquals(target, staging.readBytes())
        }
    }

    @Test fun baseChangedSinceCheckDoesNotCorruptTheInstall() {
        val bytes = patch()
        val info = release(bytes)
        installed.writeBytes(original + byteArrayOf(1))
        prepare(bytes, info)
        assertEquals(listOf(UpdateStage.PATCH, UpdateStage.FALLBACK), calls)
        assertArrayEquals(original + byteArrayOf(1), installed.readBytes())
    }

    @Test fun corruptPatchOrWrongReconstructedHashRetriesOnce() {
        val bytes = patch()
        val corrupt = bytes.clone().apply { this[0] = 1 }
        prepare(corrupt, release(bytes))
        val wrong = patch { writeByte(0); writeInt(0); writeInt(target.size) }
        prepare(wrong)
        assertEquals(2, failures.size)
        assertEquals(2, calls.count { it == UpdateStage.FALLBACK })
        assertArrayEquals(target, staging.readBytes())
    }

    @Test fun rejectsBadFallbackAndNeverBypassesArchiveVerifier() {
        var inspected = 0
        assertThrows(SecurityException::class.java) {
            prepare(patch(), verify = { inspected++; throw SecurityException("bad signer") })
        }
        assertEquals(2, inspected)
        assertEquals(listOf(UpdateStage.PATCH, UpdateStage.FALLBACK), calls)
        assertThrows(IOException::class.java) {
            prepare(patch(), full = original.copyOf(target.size)) { if (it == UpdateStage.PATCH) throw IOException("offline") }
        }
    }

    @Test fun cancellationDoesNotStartFallbackOrLeaveAPatch() {
        assertThrows(CancellationException::class.java) { prepare(patch(), verify = { throw CancellationException() }) }
        assertEquals(listOf(UpdateStage.PATCH), calls)
        assertFalse(File(folder.root, "staging.apk.gmpatch").exists())
        assertEquals(0, failures.size)
    }

    @Test fun absenceOfInstalledSigningInfoOrVersionFailsClosed() {
        val archive = ApkArchiveInspection("com.gomusic.android", 43L, "1.9.1", setOf("ab".repeat(32)))
        assertFalse(AppUpdater.validateApkAgainstInstalled(archive, archive.packageName, 42L, emptySet()).isValid)
        assertFalse(AppUpdater.validateApkAgainstInstalled(archive, archive.packageName, 0L, archive.signerSha256Digests).isValid)
    }
}
