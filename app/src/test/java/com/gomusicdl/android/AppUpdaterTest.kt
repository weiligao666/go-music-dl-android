package com.gomusicdl.android

import com.gomusicdl.android.data.ApkArchiveInspection
import com.gomusicdl.android.data.AppUpdater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    @Test
    fun semVerComparison_handlesMultiDigitAndPrefixes() {
        assertTrue(AppUpdater.isNewerVersion("v1.6.10", "1.6.2"))
        assertTrue(AppUpdater.isNewerVersion("1.7.0", "v1.6.99"))
        assertTrue(AppUpdater.isNewerVersion("v2.0.0", "1.99.99"))
        assertTrue(AppUpdater.isNewerVersion("1.6.3", "1.6.3-beta.1"))
        assertTrue(AppUpdater.isNewerVersion("1.6.3-rc.2", "1.6.3-rc.1"))
        assertFalse(AppUpdater.isNewerVersion("v1.6.3", "1.6.3"))
        assertFalse(AppUpdater.isNewerVersion("1.6.2", "v1.6.3"))
        assertFalse(AppUpdater.isNewerVersion("1.6.3-beta.1", "1.6.3"))
        assertEquals(0, AppUpdater.compareVersions("v1.6.0", "1.6"))
    }

    @Test
    fun parseReleaseApiJson_extractsApkAssetAndDigest() {
        val sampleJson = """
            {
              "tag_name": "v1.6.4",
              "name": "Go Music Android v1.6.4",
              "html_url": "https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.6.4",
              "published_at": "2026-12-18T08:00:00Z",
              "body": "## Go Music Android v1.6.4\n\n- **新增自动更新**：支持检测 GitHub 最新版本并应用内一键安装\n- 修复部分问题\n\n---\n- APK SHA-256：`aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa`",
              "assets": [
                {
                  "name": "checksums.txt",
                  "size": 120,
                  "browser_download_url": "https://github.com/weiligao666/go-music-dl-android/releases/download/v1.6.4/checksums.txt"
                },
                {
                  "name": "go-music-dl-android.apk",
                  "size": 5400000,
                  "digest": "sha256:933af3d5511eb6f401a9875327839b6ac0c93531e5e134cea7d6d90793d8d21c",
                  "browser_download_url": "https://github.com/weiligao666/go-music-dl-android/releases/download/v1.6.4/go-music-dl-android.apk"
                }
              ]
            }
        """.trimIndent()

        val parsed = AppUpdater.parseReleaseApiJson(sampleJson)
        assertNotNull(parsed)
        requireNotNull(parsed)
        assertEquals("v1.6.4", parsed.tagName)
        assertEquals("1.6.4", parsed.versionName)
        assertEquals("v1.6.4", parsed.displayTag)
        assertEquals("go-music-dl-android.apk", parsed.apkFileName)
        assertEquals(5400000L, parsed.apkSizeBytes)
        assertEquals("933af3d5511eb6f401a9875327839b6ac0c93531e5e134cea7d6d90793d8d21c", parsed.apkSha256)
        assertTrue(parsed.hasDirectApk)

        val notes = AppUpdater.formatReleaseNotes(parsed.releaseNotes)
        assertTrue(notes.contains("• 新增自动更新：支持检测 GitHub 最新版本并应用内一键安装"))
        assertFalse(notes.contains("APK SHA-256"))
    }

    @Test
    fun parseReleaseApiJson_fallsBackToBodySha256() {
        val sampleJson = """
            {
              "tag_name": "v1.6.5",
              "name": "Go Music Android v1.6.5",
              "body": "更新日志\n---\nAPK SHA-256：`933AF3D5511EB6F401A9875327839B6AC0C93531E5E134CEA7D6D90793D8D21C`",
              "assets": [
                {
                  "name": "go-music-dl-android.apk",
                  "size": 5200000,
                  "browser_download_url": "https://github.com/weiligao666/go-music-dl-android/releases/download/v1.6.5/go-music-dl-android.apk"
                }
              ]
            }
        """.trimIndent()

        val parsed = AppUpdater.parseReleaseApiJson(sampleJson)
        assertNotNull(parsed)
        assertEquals(
            "933af3d5511eb6f401a9875327839b6ac0c93531e5e134cea7d6d90793d8d21c",
            parsed?.apkSha256,
        )
    }

    @Test
    fun parseReleaseRedirectLocation_handlesAbsoluteAndRelativeUrls() {
        val abs = AppUpdater.parseReleaseRedirectLocation(
            "https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.6.6"
        )
        assertNotNull(abs)
        assertEquals("1.6.6", abs?.versionName)
        assertEquals(
            "https://github.com/weiligao666/go-music-dl-android/releases/download/v1.6.6/go-music-dl-android.apk",
            abs?.apkDownloadUrl,
        )

        val rel = AppUpdater.parseReleaseRedirectLocation(
            "/weiligao666/go-music-dl-android/releases/tag/v1.7.0"
        )
        assertNotNull(rel)
        assertEquals("https://github.com/weiligao666/go-music-dl-android/releases/tag/v1.7.0", rel?.htmlUrl)

        assertNull(AppUpdater.parseReleaseRedirectLocation("https://github.com/weiligao666/go-music-dl-android/releases"))
    }

    @Test
    fun validateApkAgainstInstalled_enforcesPackageSignerAndVersionNonDowngrade() {
        val releaseCert = "cd5ab8bd70805b2d01feed8fd197591787cbd7ae44d63048296b211649fc5d00"
        val debugOrAttackerCert = "1111111111111111111111111111111111111111111111111111111111111111"

        // 1. Valid same-signer upgrade (supports colon-formatted / uppercase normalization too)
        val validUpgrade = AppUpdater.validateApkAgainstInstalled(
            archive = ApkArchiveInspection(
                packageName = "com.gomusicdl.android",
                versionCode = 24L,
                versionName = "1.6.4",
                signerSha256Digests = setOf("CD:5A:B8:BD:70:80:5B:2D:01:FE:ED:8F:D1:97:59:17:87:CB:D7:AE:44:D6:30:48:29:6B:21:16:49:FC:5D:00"),
            ),
            installedPackageName = "com.gomusicdl.android",
            installedVersionCode = 23L,
            installedSignerSha256Digests = setOf(releaseCert),
        )
        assertTrue(validUpgrade.isValid)

        // 2. Corrupted / unparseable archive
        val corrupted = AppUpdater.validateApkAgainstInstalled(
            archive = null,
            installedPackageName = "com.gomusicdl.android",
            installedVersionCode = 23L,
            installedSignerSha256Digests = setOf(releaseCert),
        )
        assertFalse(corrupted.isValid)
        assertTrue(corrupted.errorMessage.contains("解析失败"))

        // 3. Wrong package name
        val wrongPkg = AppUpdater.validateApkAgainstInstalled(
            archive = ApkArchiveInspection(
                packageName = "com.evil.trojan",
                versionCode = 24L,
                versionName = "1.6.4",
                signerSha256Digests = setOf(releaseCert),
            ),
            installedPackageName = "com.gomusicdl.android",
            installedVersionCode = 23L,
            installedSignerSha256Digests = setOf(releaseCert),
        )
        assertFalse(wrongPkg.isValid)
        assertTrue(wrongPkg.errorMessage.contains("包名不匹配"))

        // 4. Unsigned APK
        val unsigned = AppUpdater.validateApkAgainstInstalled(
            archive = ApkArchiveInspection(
                packageName = "com.gomusicdl.android",
                versionCode = 24L,
                versionName = "1.6.4",
                signerSha256Digests = emptySet(),
            ),
            installedPackageName = "com.gomusicdl.android",
            installedVersionCode = 23L,
            installedSignerSha256Digests = setOf(releaseCert),
        )
        assertFalse(unsigned.isValid)
        assertTrue(unsigned.errorMessage.contains("缺少有效签名"))

        // 5. Mismatched signing certificate (e.g. debug-signed or MITM-tampered APK)
        val wrongSigner = AppUpdater.validateApkAgainstInstalled(
            archive = ApkArchiveInspection(
                packageName = "com.gomusicdl.android",
                versionCode = 24L,
                versionName = "1.6.4",
                signerSha256Digests = setOf(debugOrAttackerCert),
            ),
            installedPackageName = "com.gomusicdl.android",
            installedVersionCode = 23L,
            installedSignerSha256Digests = setOf(releaseCert),
        )
        assertFalse(wrongSigner.isValid)
        assertTrue(wrongSigner.errorMessage.contains("签名证书与当前版本不一致"))

        // 6. Downgrade versionCode blocked
        val downgrade = AppUpdater.validateApkAgainstInstalled(
            archive = ApkArchiveInspection(
                packageName = "com.gomusicdl.android",
                versionCode = 20L,
                versionName = "1.6.0",
                signerSha256Digests = setOf(releaseCert),
            ),
            installedPackageName = "com.gomusicdl.android",
            installedVersionCode = 23L,
            installedSignerSha256Digests = setOf(releaseCert),
        )
        assertFalse(downgrade.isValid)
        assertTrue(downgrade.errorMessage.contains("低于当前已安装版本"))
    }
}
