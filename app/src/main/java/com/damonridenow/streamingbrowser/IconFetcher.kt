package com.damonridenow.streamingbrowser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Scarica l'icona di un sito (servizio favicon di Google, fino a 128 px) e la salva come PNG.
 * Se il download non riesce usa [fallback] (l'icona ricevuta dal WebView durante la navigazione).
 */
object IconFetcher {
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    fun fetch(ctx: Context, pageUrl: String, fallback: Bitmap?, done: (String?) -> Unit) {
        val app = ctx.applicationContext
        val host = Uri.parse(pageUrl).host

        executor.execute {
            val downloaded = if (host != null) download(host) else null
            // Preferisce l'icona scaricata, a meno che sia minuscola e il fallback sia migliore
            val chosen: Bitmap? = when {
                downloaded == null -> fallback
                fallback != null && downloaded.width < 32 && fallback.width > downloaded.width -> fallback
                else -> downloaded
            }

            var name: String? = null
            if (chosen != null) {
                try {
                    val n = "icon_" + System.currentTimeMillis() + ".png"
                    FileOutputStream(ShortcutStore.iconFile(app, n)).use {
                        chosen.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                    name = n
                } catch (e: Exception) {
                    name = null
                }
            }
            val result = name
            main.post { done(result) }
        }
    }

    private fun download(host: String): Bitmap? {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL("https://www.google.com/s2/favicons?sz=128&domain=" + Uri.encode(host))
            conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            conn.instanceFollowRedirects = true
            if (conn.responseCode == 200) {
                conn.inputStream.use { BitmapFactory.decodeStream(it) }
            } else {
                null
            }
        } catch (e: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
