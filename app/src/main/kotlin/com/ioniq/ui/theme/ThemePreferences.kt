package com.ioniq.ui.theme

import android.content.SharedPreferences
import android.os.Build

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    DARK("Dark"),
    LIGHT("Light");

    companion object {
        fun fromStorage(raw: String?): ThemeMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: SYSTEM
    }
}

/**
 * Persists Material You appearance settings (theme mode + wallpaper dynamic color).
 */
class ThemePreferences(
    private val prefs: SharedPreferences,
    private val sdkInt: Int = Build.VERSION.SDK_INT
) {
    val supportsDynamicColor: Boolean
        get() = sdkInt >= Build.VERSION_CODES.S

    fun loadThemeMode(): ThemeMode =
        ThemeMode.fromStorage(prefs.getString(KEY_THEME_MODE, null))

    fun saveThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.name).apply()
    }

    fun loadDynamicColor(): Boolean =
        supportsDynamicColor && prefs.getBoolean(KEY_DYNAMIC_COLOR, true)

    fun saveDynamicColor(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DYNAMIC_COLOR, enabled).apply()
    }

    companion object {
        internal const val KEY_THEME_MODE = "theme_mode"
        internal const val KEY_DYNAMIC_COLOR = "dynamic_color"
    }
}
