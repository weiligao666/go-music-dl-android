package com.gomusicdl.android

import com.gomusicdl.android.data.AppRepository
import com.gomusicdl.android.model.AppSettings
import com.gomusicdl.android.model.WaveformMode
import com.gomusicdl.android.model.WaveformStyle
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveformStyleTest {
    @Test
    fun blueWhiteWavesAreEnabledByDefault() {
        val settings = AppSettings()
        assertTrue(settings.waveformEnabled)
        assertEquals(WaveformStyle.BLUE_WHITE, settings.waveformStyle)
        assertEquals(WaveformMode.WAVE, settings.waveformMode)
        listOf(null, "", "future").forEach {
            assertEquals(WaveformStyle.BLUE_WHITE, WaveformStyle.fromId(it))
            assertEquals(WaveformMode.WAVE, WaveformMode.fromId(it))
        }
    }

    @Test
    fun stableIdsRoundTripEvenWhenDisabled() {
        val ids = listOf("blue_white", "colorful", "fresh", "minimal", "nature", "tech")
        assertEquals(ids, WaveformStyle.entries.map { it.id })
        assertEquals(listOf("wave", "ripple"), WaveformMode.entries.map { it.id })
        WaveformStyle.entries.forEach { style ->
            assertEquals(style, WaveformStyle.fromId(style.id))
            WaveformMode.entries.forEach { mode ->
                assertEquals(mode, WaveformMode.fromId(mode.id))
                val saved = AppRepository.settingsToJson(
                    AppSettings(waveformStyle = style, waveformMode = mode, waveformEnabled = false),
                )
                assertEquals(style.id, saved.getString("waveformStyle"))
                assertEquals(mode.id, saved.getString("waveformMode"))
                val restored = AppRepository.jsonToSettings(saved)
                assertEquals(style, restored.waveformStyle)
                assertEquals(mode, restored.waveformMode)
                assertFalse(restored.waveformEnabled)
            }
        }
    }

    @Test
    fun onlyLegacyStoredColorfulMigratesToBlueWhite() {
        assertEquals(WaveformStyle.BLUE_WHITE, WaveformStyle.fromPreferences("colorful", null))
        WaveformMode.entries.forEach { mode ->
            assertEquals(WaveformStyle.COLORFUL, WaveformStyle.fromPreferences("colorful", mode.id))
        }
        WaveformStyle.entries.filterNot { it == WaveformStyle.COLORFUL }.forEach { style ->
            assertEquals(style, WaveformStyle.fromPreferences(style.id, null))
        }
    }

    @Test
    fun legacyBackupsKeepTheirStyleOrUseBlueWhiteIfUnset() {
        val empty = AppRepository.jsonToSettings(JSONObject())
        assertEquals(WaveformStyle.BLUE_WHITE, empty.waveformStyle)
        val old = AppRepository.jsonToSettings(JSONObject().put("waveformStyle", "colorful"))
        assertEquals(WaveformStyle.COLORFUL, old.waveformStyle)
        assertEquals(WaveformMode.WAVE, old.waveformMode)
    }

    @Test
    fun missingBackupKeysPreserveLocalPreferencesButUnknownValuesUseDefaults() {
        val local = AppSettings(waveformStyle = WaveformStyle.NATURE, waveformMode = WaveformMode.RIPPLE, waveformEnabled = false)
        val old = AppRepository.jsonToSettings(JSONObject(), local)
        assertEquals(WaveformStyle.NATURE, old.waveformStyle)
        assertEquals(WaveformMode.RIPPLE, old.waveformMode)
        assertFalse(old.waveformEnabled)
        val newer = AppRepository.jsonToSettings(
            JSONObject().put("waveformStyle", "future-style").put("waveformMode", "future-mode"), local,
        )
        assertEquals(WaveformStyle.BLUE_WHITE, newer.waveformStyle)
        assertEquals(WaveformMode.WAVE, newer.waveformMode)
    }
}
