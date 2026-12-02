package com.damonridenow.streamingbrowser

import android.content.SharedPreferences

object Prefs {
    const val NAME = "settings"
    private const val KEY_HOME = "home_url"
    private const val KEY_DESKTOP = "desktop_mode"
    const val DEFAULT_HOME = "https://www.google.com"

    fun homeUrl(p: SharedPreferences): String? = p.getString(KEY_HOME, null)

    fun setHomeUrl(p: SharedPreferences, url: String) {
        p.edit().putString(KEY_HOME, url).apply()
    }

    /** Di default i siti vengono richiesti in versione desktop (player migliori, niente blocchi "WebView"). */
    fun desktopMode(p: SharedPreferences): Boolean = p.getBoolean(KEY_DESKTOP, true)

    fun setDesktopMode(p: SharedPreferences, on: Boolean) {
        p.edit().putBoolean(KEY_DESKTOP, on).apply()
    }

    /** "rai.it/raiplay" -> "https://rai.it/raiplay". Restituisce null se vuoto. */
    fun normalizeUrl(input: String): String? {
        val s = input.trim()
        if (s.isEmpty()) return null
        return if (s.contains("://")) s else "https://$s"
    }
}
