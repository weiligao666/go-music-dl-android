package com.gomusicdl.android

import com.gomusicdl.android.data.AppAppearanceManager
import com.gomusicdl.android.model.AppIconPreset
import com.gomusicdl.android.model.SplashCoverMode
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class AppAppearanceTest {

    @Test
    fun parsesPresetsAndFallsBackSafely() {
        assertEquals(AppIconPreset.GIRL, AppIconPreset.fromValue("girl"))
        assertEquals(AppIconPreset.BOY, AppIconPreset.fromValue("boy"))
        assertEquals(AppIconPreset.CLASSIC, AppIconPreset.fromValue("classic"))
        assertEquals(AppIconPreset.GIRL, AppIconPreset.fromValue("unknown"))
        assertEquals(AppIconPreset.GIRL, AppIconPreset.fromValue(null))

        assertEquals(SplashCoverMode.GIRL, SplashCoverMode.fromValue("girl"))
        assertEquals(SplashCoverMode.BOY, SplashCoverMode.fromValue("boy"))
        assertEquals(SplashCoverMode.CUSTOM, SplashCoverMode.fromValue("custom"))
        assertEquals(SplashCoverMode.GIRL, SplashCoverMode.fromValue(""))
    }

    @Test
    fun resolvesEffectiveSplashModeWhenCustomFileMissingOrPresent() {
        assertEquals(SplashCoverMode.GIRL, AppAppearanceManager.resolveEffectiveSplashMode(SplashCoverMode.GIRL, ""))
        assertEquals(SplashCoverMode.BOY, AppAppearanceManager.resolveEffectiveSplashMode(SplashCoverMode.BOY, ""))
        assertEquals(
            SplashCoverMode.GIRL,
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
}
