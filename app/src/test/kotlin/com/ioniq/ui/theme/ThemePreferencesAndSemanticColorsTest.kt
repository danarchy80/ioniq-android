package com.ioniq.ui.theme

import android.content.SharedPreferences
import androidx.compose.ui.graphics.Color
import com.ioniq.ui.screens.resolveCellColor
import com.ioniq.ui.screens.resolveSocColor
import com.ioniq.ui.screens.resolveTempColor
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.`when`
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock

class ThemePreferencesAndSemanticColorsTest {

    private fun inMemoryPrefs(): SharedPreferences {
        val store = mutableMapOf<String, Any?>()
        val prefs = mock<SharedPreferences>()
        val editor = mock<SharedPreferences.Editor>()

        `when`(prefs.getString(any(), anyOrNull())).thenAnswer { inv ->
            (store[inv.getArgument<String>(0)] as? String) ?: inv.getArgument(1)
        }
        `when`(prefs.getBoolean(any(), any())).thenAnswer { inv ->
            (store[inv.getArgument<String>(0)] as? Boolean) ?: inv.getArgument(1)
        }
        `when`(prefs.edit()).thenReturn(editor)
        `when`(editor.putString(any(), anyOrNull())).thenAnswer { inv ->
            store[inv.getArgument(0)] = inv.getArgument<String?>(1)
            editor
        }
        `when`(editor.putBoolean(any(), any())).thenAnswer { inv ->
            store[inv.getArgument(0)] = inv.getArgument<Boolean>(1)
            editor
        }
        return prefs
    }

    @Test
    fun defaultsToSystemAndDynamicColorOnAndroid12PlusAndPersistsUpdates() {
        val prefs = inMemoryPrefs()
        val themePrefs = ThemePreferences(prefs, sdkInt = 34)

        assertTrue(themePrefs.supportsDynamicColor)
        assertEquals(ThemeMode.SYSTEM, themePrefs.loadThemeMode())
        assertTrue(themePrefs.loadDynamicColor())

        themePrefs.saveThemeMode(ThemeMode.LIGHT)
        themePrefs.saveDynamicColor(false)

        assertEquals(ThemeMode.LIGHT, themePrefs.loadThemeMode())
        assertFalse(themePrefs.loadDynamicColor())
    }

    @Test
    fun disablesDynamicColorBelowAndroid12AndFallsBackOnUnknownMode() {
        val prefs = inMemoryPrefs()
        val legacyPrefs = ThemePreferences(prefs, sdkInt = 30)

        assertFalse(legacyPrefs.supportsDynamicColor)
        assertFalse(legacyPrefs.loadDynamicColor())
        legacyPrefs.saveDynamicColor(true)
        assertFalse("API < 31 must never report dynamicColor=true", legacyPrefs.loadDynamicColor())

        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromStorage("corrupted_value"))
    }

    @Test
    fun semanticHealthResolversUseContrastSafeTokensInLightAndDarkModes() {
        val neutral = Color(0xFF777777)
        val wallpaperPrimary = Color(0xFF8C4A60)

        val dark = IoniqSemanticColors.forDarkTheme(isDark = true)
        val light = IoniqSemanticColors.forDarkTheme(isDark = false)
        assertNotEquals(dark.good, light.good)
        assertNotEquals(dark.warn, light.warn)
        assertNotEquals(dark.bad, light.bad)

        // SOC thresholds
        assertEquals(light.good, resolveSocColor(80f, light, neutral))
        assertEquals(light.warn, resolveSocColor(45f, light, neutral))
        assertEquals(light.bad, resolveSocColor(18f, light, neutral))
        assertEquals(neutral, resolveSocColor(null, light, neutral))

        // Temp thresholds: sub-zero uses dynamic wallpaper primary accent
        assertEquals(wallpaperPrimary, resolveTempColor(-5f, dark, wallpaperPrimary, neutral))
        assertEquals(dark.good, resolveTempColor(25f, dark, wallpaperPrimary, neutral))
        assertEquals(dark.warn, resolveTempColor(38f, dark, wallpaperPrimary, neutral))
        assertEquals(dark.bad, resolveTempColor(50f, dark, wallpaperPrimary, neutral))

        // Cell mV thresholds
        assertEquals(dark.good, resolveCellColor(3950, dark, neutral))
        assertEquals(dark.warn, resolveCellColor(3200, dark, neutral))
        assertEquals(dark.bad, resolveCellColor(2850, dark, neutral))
    }
}
