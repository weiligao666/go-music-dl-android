package com.gomusicdl.android

import com.gomusicdl.android.data.AppAppearanceManager
import com.gomusicdl.android.model.AppIconPreset
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.SplashCoverMode
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class AppAppearanceTest {

    @Test
    fun parsesPresetsAndFallsBackSafely() {
        assertEquals(AppIconPreset.WAVE, AppIconPreset.fromValue("wave"))
        assertEquals(AppIconPreset.GIRL, AppIconPreset.fromValue("girl"))
        assertEquals(AppIconPreset.BOY, AppIconPreset.fromValue("boy"))
        assertEquals(AppIconPreset.CLASSIC, AppIconPreset.fromValue("classic"))
        assertEquals(AppIconPreset.WAVE, AppIconPreset.fromValue("unknown"))
        assertEquals(AppIconPreset.WAVE, AppIconPreset.fromValue(null))

        assertEquals(SplashCoverMode.WAVE, SplashCoverMode.fromValue("wave"))
        assertEquals(SplashCoverMode.GIRL, SplashCoverMode.fromValue("girl"))
        assertEquals(SplashCoverMode.BOY, SplashCoverMode.fromValue("boy"))
        assertEquals(SplashCoverMode.CUSTOM, SplashCoverMode.fromValue("custom"))
        assertEquals(SplashCoverMode.WAVE, SplashCoverMode.fromValue(""))
    }

    @Test
    fun resolvesEffectiveSplashModeWhenCustomFileMissingOrPresent() {
        assertEquals(SplashCoverMode.WAVE, AppAppearanceManager.resolveEffectiveSplashMode(SplashCoverMode.WAVE, ""))
        assertEquals(SplashCoverMode.GIRL, AppAppearanceManager.resolveEffectiveSplashMode(SplashCoverMode.GIRL, ""))
        assertEquals(SplashCoverMode.BOY, AppAppearanceManager.resolveEffectiveSplashMode(SplashCoverMode.BOY, ""))
        assertEquals(
            SplashCoverMode.WAVE,
            AppAppearanceManager.resolveEffectiveSplashMode(SplashCoverMode.CUSTOM, "/nonexistent/custom.webp"),
        )

        val tmp = File.createTempFile("custom_splash_test_", ".webp")
        try {
            tmp.writeBytes(byteArrayOf(1, 2, 3, 4))
            assertEquals(
                SplashCoverMode.CUSTOM,
                AppAppearanceManager.resolveEffectiveSplashMode(SplashCoverMode.CUSTOM, tmp.absolutePath),
            )
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun normalizesAndResolvesCustomAppDisplayName() {
        assertEquals("", AppAppearanceManager.normalizeAppDisplayName(""))
        assertEquals("", AppAppearanceManager.normalizeAppDisplayName("   "))
        assertEquals("", AppAppearanceManager.normalizeAppDisplayName("Go Music"))
        assertEquals("云听音乐", AppAppearanceManager.normalizeAppDisplayName("  云听音乐 \n "))
        assertEquals("我的 随身听", AppAppearanceManager.normalizeAppDisplayName("我的\t  随身听"))
        assertEquals(
            AppAppearanceManager.MAX_APP_NAME_LENGTH,
            AppAppearanceManager.normalizeAppDisplayName("A".repeat(40)).length,
        )

        assertEquals("Go Music", AppAppearanceManager.resolveEffectiveAppName(""))
        assertEquals("云听音乐", AppAppearanceManager.resolveEffectiveAppName("云听音乐"))
        assertEquals("Go Music", AppSettings().effectiveAppName)
        assertEquals("私人点歌台", AppSettings(customAppName = "私人点歌台").effectiveAppName)
    }
}
