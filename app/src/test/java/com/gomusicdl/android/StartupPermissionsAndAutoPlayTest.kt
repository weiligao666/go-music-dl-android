package com.gomusicdl.android

import android.Manifest
import android.os.Build
import android.view.WindowManager
import com.gomusicdl.android.data.AppRepository
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.player.DesktopLyricsService
import com.gomusicdl.android.ui.components.StartupPermissionPlanner
import com.gomusicdl.android.ui.components.StartupPermissionStatus
import com.gomusicdl.android.ui.components.StartupPermissionStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupPermissionsAndAutoPlayTest {

    @Test
    fun requiredRuntimePermissions_android13Plus_includesNotificationsAndAudio() {
        val perms = StartupPermissionPlanner.requiredRuntimePermissions(Build.VERSION_CODES.TIRAMISU)
        assertEquals(
            listOf(Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.READ_MEDIA_AUDIO),
            perms,
        )
    }

    @Test
    fun requiredRuntimePermissions_android12_requestsReadExternalOnly() {
        val perms = StartupPermissionPlanner.requiredRuntimePermissions(Build.VERSION_CODES.S)
        assertEquals(listOf(Manifest.permission.READ_EXTERNAL_STORAGE), perms)
    }

    @Test
    fun requiredRuntimePermissions_android10_requestsReadAndWriteExternal() {
        val perms = StartupPermissionPlanner.requiredRuntimePermissions(Build.VERSION_CODES.Q)
        assertEquals(
            listOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
            perms,
        )
    }

    @Test
    fun nextStep_fullFirstLaunchFlow_runsRuntimeThenBatteryThenOverlayThenComplete() {
        val missingAll = StartupPermissionStatus(
            missingRuntimePermissions = listOf(Manifest.permission.POST_NOTIFICATIONS),
            ignoringBatteryOptimizations = false,
            overlayAllowed = false,
        )
        assertEquals(
            StartupPermissionStep.RUNTIME_PERMISSIONS,
            StartupPermissionPlanner.nextStep(after = null, status = missingAll),
        )
        assertEquals(
            StartupPermissionStep.BATTERY_OPTIMIZATION,
            StartupPermissionPlanner.nextStep(after = StartupPermissionStep.RUNTIME_PERMISSIONS, status = missingAll),
        )
        assertEquals(
            StartupPermissionStep.OVERLAY_PERMISSION,
            StartupPermissionPlanner.nextStep(after = StartupPermissionStep.BATTERY_OPTIMIZATION, status = missingAll),
        )
        assertEquals(
            StartupPermissionStep.COMPLETED,
            StartupPermissionPlanner.nextStep(after = StartupPermissionStep.OVERLAY_PERMISSION, status = missingAll),
        )
    }

    @Test
    fun nextStep_skipsAlreadyGrantedPermissions() {
        val onlyOverlayMissing = StartupPermissionStatus(
            missingRuntimePermissions = emptyList(),
            ignoringBatteryOptimizations = true,
            overlayAllowed = false,
        )
        assertEquals(
            StartupPermissionStep.OVERLAY_PERMISSION,
            StartupPermissionPlanner.nextStep(after = null, status = onlyOverlayMissing),
        )

        val allGranted = StartupPermissionStatus(
            missingRuntimePermissions = emptyList(),
            ignoringBatteryOptimizations = true,
            overlayAllowed = true,
        )
        assertEquals(
            StartupPermissionStep.COMPLETED,
            StartupPermissionPlanner.nextStep(after = null, status = allGranted),
        )
    }

    @Test
    fun autoPlayOnLaunch_defaultsTrueAndRoundTripsThroughSettingsJson() {
        val defaults = AppSettings()
        assertTrue(defaults.autoPlayOnLaunch)

        val disabled = defaults.copy(autoPlayOnLaunch = false)
        val json = AppRepository.settingsToJson(disabled, includeSensitive = false)
        assertFalse(json.getBoolean("autoPlayOnLaunch"))

        val restored = AppRepository.jsonToSettings(json, fallback = defaults)
        assertFalse(restored.autoPlayOnLaunch)
    }

    @Test
    fun desktopLyricsVisibility_hiddenInAppAndVisibleOutsideApp() {
        assertFalse(DesktopLyricsService.shouldShowOverlayWindow(inForeground = true))
        assertTrue(DesktopLyricsService.shouldShowOverlayWindow(inForeground = false))

        val hiddenFlags = DesktopLyricsService.computeWindowFlags(locked = false, hiddenInApp = true)
        assertTrue((hiddenFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0)

        val visibleUnlockedFlags = DesktopLyricsService.computeWindowFlags(locked = false, hiddenInApp = false)
        assertEquals(0, visibleUnlockedFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)

        val visibleLockedFlags = DesktopLyricsService.computeWindowFlags(locked = true, hiddenInApp = false)
        assertTrue((visibleLockedFlags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0)
    }
}
