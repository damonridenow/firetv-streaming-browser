package com.damonridenow.streamingbrowser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** Un riquadro della home. [icon] è il nome del file PNG in filesDir/icons. */
data class Shortcut(val name: String, val url: String, val icon: String? = null)

object ShortcutStore {
    const val SLOTS = 8
    private const val KEY = "shortcuts"

    /** Restituisce sempre una lista di [SLOTS] elementi; null = riquadro vuoto. */
    fun load(ctx: Context): MutableList<Shortcut?> {
        val p = ctx.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
        val list = MutableList<Shortcut?>(SLOTS) { null }
        val raw = p.getString(KEY, null)

        if (raw == null) {
            // Primo avvio di questa versione: riusa la vecchia "pagina iniziale", se c'era
            val old = Prefs.homeUrl(p)
            list[0] = if (old != null) {
                Shortcut(nameFromUrl(old), old)
            } else {
                Shortcut("YouTube", "https://www.youtube.com")
            }
            save(ctx, list)
            return list
        }

        try {
            val arr = JSONArray(raw)
            for (i in 0 until minOf(arr.length(), SLOTS)) {
                val o = arr.optJSONObject(i) ?: continue
                val url = o.optString("url", "")
                if (url.isEmpty()) continue
                val icon = o.optString("icon", "")
                list[i] = Shortcut(
                    o.optString("name", "").ifEmpty { nameFromUrl(url) },
                    url,
                    icon.ifEmpty { null }
                )
            }
        } catch (e: Exception) {
            // dati corrotti: si riparte con la home vuota
        }
        return list
    }

    fun save(ctx: Context, list: List<Shortcut?>) {
        val arr = JSONArray()
        for (s in list) {
            if (s == null) {
                arr.put(JSONObject.NULL)
            } else {
                arr.put(
                    JSONObject()
                        .put("name", s.name)
                        .put("url", s.url)
                        .put("icon", s.icon ?: "")
                )
            }
        }
        ctx.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY, arr.toString()).apply()
    }

    fun iconFile(ctx: Context, name: String): File {
        val dir = File(ctx.filesDir, "icons")
        dir.mkdirs()
        return File(dir, name)
    }

    fun loadIcon(ctx: Context, name: String?): Bitmap? {
        if (name == null) return null
        val f = iconFile(ctx, name)
        return if (f.exists()) BitmapFactory.decodeFile(f.path) else null
    }

    fun deleteIcon(ctx: Context, name: String?) {
        if (name != null) iconFile(ctx, name).delete()
    }

    /** "https://www.raiplay.it/dirette" -> "Raiplay" */
    fun nameFromUrl(url: String): String {
        val host = Uri.parse(url).host ?: return url
        val parts = host.removePrefix("www.").removePrefix("m.").split('.')
        val base = if (parts.size >= 2) parts[parts.size - 2] else parts[0]
        return base.replaceFirstChar { it.titlecase(Locale.ITALIAN) }
    }
}
