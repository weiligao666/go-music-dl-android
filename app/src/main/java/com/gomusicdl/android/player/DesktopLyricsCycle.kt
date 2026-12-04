package com.gomusicdl.android.player

import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.DesktopLyricsCardStep

/**
 * Pure 4-step media-card desktop lyrics cycle:
 * HIDDEN -> SHOWN -> LOCKED -> UNLOCKED -> HIDDEN (repeating).
 */
object DesktopLyricsCycle {

    /** A saved selection is not proof that the system attached the overlay window. */
    fun visibleStep(requested: DesktopLyricsCardStep, windowAttached: Boolean): DesktopLyricsCardStep =
        if (windowAttached) requested else DesktopLyricsCardStep.HIDDEN

    fun nextStep(current: DesktopLyricsCardStep): DesktopLyricsCardStep = when (current) {
        DesktopLyricsCardStep.HIDDEN -> DesktopLyricsCardStep.SHOWN
        DesktopLyricsCardStep.SHOWN -> DesktopLyricsCardStep.LOCKED
        DesktopLyricsCardStep.LOCKED -> DesktopLyricsCardStep.UNLOCKED
        DesktopLyricsCardStep.UNLOCKED -> DesktopLyricsCardStep.HIDDEN
    }

    fun applyCardTap(current: AppSettings): AppSettings = withStep(current, nextStep(current.desktopLyricsCardStep))

    /** Sets the exact result of a card action, not an inferred settings change. */
    fun withStep(current: AppSettings, step: DesktopLyricsCardStep): AppSettings = when (step) {
        DesktopLyricsCardStep.SHOWN -> current.copy(
            desktopLyricsEnabled = true,
            desktopLyricsLocked = false,
            desktopLyricsCloseOnNextTap = false,
        )
        DesktopLyricsCardStep.LOCKED -> current.copy(
            desktopLyricsEnabled = true,
            desktopLyricsLocked = true,
            desktopLyricsCloseOnNextTap = false,
        )
        DesktopLyricsCardStep.UNLOCKED -> current.copy(
            desktopLyricsEnabled = true,
            desktopLyricsLocked = false,
            desktopLyricsCloseOnNextTap = true,
        )
        DesktopLyricsCardStep.HIDDEN -> current.copy(
            desktopLyricsEnabled = false,
            desktopLyricsLocked = false,
            desktopLyricsCloseOnNextTap = false,
        )
    }

    /**
     * Keeps [AppSettings.desktopLyricsCloseOnNextTap] consistent across both media-card taps
     * and external updates (Settings switches, overlay toolbar lock/close, permission revocation).
     */
    fun normalize(previous: AppSettings, candidate: AppSettings): AppSettings {
        if (!candidate.desktopLyricsEnabled) {
            return candidate.copy(
                desktopLyricsLocked = false,
                desktopLyricsCloseOnNextTap = false,
            )
        }
        if (candidate.desktopLyricsLocked) {
            return candidate.copy(desktopLyricsCloseOnNextTap = false)
        }
        return when {
            !previous.desktopLyricsEnabled -> candidate.copy(desktopLyricsCloseOnNextTap = false)
            previous.desktopLyricsLocked -> candidate.copy(desktopLyricsCloseOnNextTap = true)
            else -> candidate
        }
    }
}
