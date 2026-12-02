package com.damonridenow.streamingbrowser

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import java.util.Locale

/**
 * Browser a scheda singola per Fire TV.
 *
 * Telecomando:
 *  - Frecce: muovono il cursore (accelera tenendo premuto; al bordo scorre la pagina)
 *  - OK (centrale): clic
 *  - OK tenuto premuto / tasto Menu (≡): menu
 *  - Indietro: pagina precedente (due volte sulla prima pagina = esci)
 *  - Play/Pausa, Riavvolgi, Avanti: controllano il video della pagina
 *  - A schermo intero: ◀ ▶ = -10s / +10s, OK = play/pausa, Indietro = esci dallo schermo intero
 */
class MainActivity : Activity() {

    private lateinit var root: FrameLayout
    private lateinit var webView: WebView
    private lateinit var cursor: CursorView
    private lateinit var prefs: SharedPreferences

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private val handler = Handler(Looper.getMainLooper())
    private val hideCursorRunnable = Runnable { cursor.fadeOut() }

    private var defaultUserAgent = ""
    private var lastBackPress = 0L
    private var centerLongPressHandled = false
    private var toast: Toast? = null

    // ---------------------------------------------------------------- ciclo di vita

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        prefs = getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)

        root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        webView = WebView(this)
        cursor = CursorView(this)
        root.addView(webView, matchParent())
        root.addView(cursor, matchParent())
        setContentView(root)
        hideSystemUi()

        setupWebView()
        webView.requestFocus()

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState)
        } else {
            val home = Prefs.homeUrl(prefs)
            if (home == null) {
                showHomeDialog(firstRun = true)
            } else {
                webView.loadUrl(home)
            }
        }
        showCursor()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
        hideSystemUi()
    }

    override fun onPause() {
        webView.onPause()
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        root.removeView(webView)
        webView.destroy()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemUi()
    }

    // ---------------------------------------------------------------- WebView

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        webView.setBackgroundColor(Color.BLACK)
        webView.isFocusable = true
        webView.isFocusableInTouchMode = true

        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            @Suppress("DEPRECATION")
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(false)
            setSupportMultipleWindows(false)      // i link target=_blank si aprono nella stessa scheda
            javaScriptCanOpenWindowsAutomatically = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            loadsImagesAutomatically = true
        }

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        defaultUserAgent = webView.settings.userAgentString ?: ""
        applyUserAgent()

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean =
                blockNonWebScheme(request?.url?.scheme)

            @Deprecated("Necessario per Fire OS 5 (API 22)")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean =
                blockNonWebScheme(url?.substringBefore(':', ""))
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(view: View?, callback: WebChromeClient.CustomViewCallback?) {
                if (view == null) return
                if (customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback
                root.addView(view, root.indexOfChild(cursor), matchParent())
                cursor.visibility = View.GONE
                hideSystemUi()
            }

            override fun onHideCustomView() {
                exitFullscreen()
            }

            // Evita l'icona grigia di "play" prima che il video parta
            override fun getDefaultVideoPoster(): Bitmap =
                Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)

            // Consente solo i contenuti protetti (DRM), nient'altro (niente microfono/camera)
            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                val drm = request.resources.filter { it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }
                if (drm.isNotEmpty()) request.grant(drm.toTypedArray()) else request.deny()
            }
        }
    }

    /** true = non caricare (intent://, market://, ecc. non hanno senso su Fire TV). */
    private fun blockNonWebScheme(scheme: String?): Boolean {
        val s = scheme?.lowercase(Locale.US) ?: return false
        return s !in setOf("http", "https", "about", "data", "blob", "javascript", "file")
    }

    private fun applyUserAgent() {
        webView.settings.userAgentString = if (Prefs.desktopMode(prefs)) {
            val chrome = Regex("Chrome/([\\d.]+)").find(defaultUserAgent)?.groupValues?.get(1) ?: "120.0.0.0"
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/$chrome Safari/537.36"
        } else {
            defaultUserAgent
        }
    }

    // ---------------------------------------------------------------- telecomando

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // I tasti inviati dalla tastiera a schermo (es. Invio) vanno direttamente al sito
        if (event.deviceId == KeyCharacterMap.VIRTUAL_KEYBOARD) return super.dispatchKeyEvent(event)

        if (customView != null) return handleFullscreenKey(event)

        val down = event.action == KeyEvent.ACTION_DOWN
        val up = event.action == KeyEvent.ACTION_UP

        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (down) moveCursor(event.keyCode, event.repeatCount)
                return true
            }

            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (down) {
                    if (event.repeatCount == 0) {
                        centerLongPressHandled = false
                    } else if (event.repeatCount == LONG_PRESS_REPEATS && !centerLongPressHandled) {
                        centerLongPressHandled = true
                        showMenu()
                    }
                } else if (up && !centerLongPressHandled) {
                    showCursor()
                    clickAtCursor()
                }
                return true
            }

            KeyEvent.KEYCODE_MENU -> {
                if (up) showMenu()
                return true
            }

            KeyEvent.KEYCODE_BACK -> {
                if (up) handleBack()
                return true
            }

            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (down) handleMediaKey(event.keyCode)
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun handleFullscreenKey(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        when (event.keyCode) {
            KeyEvent.KEYCODE_BACK -> {
                if (event.action == KeyEvent.ACTION_UP) {
                    webView.evaluateJavascript(
                        "if(document.fullscreenElement&&document.exitFullscreen)document.exitFullscreen();" +
                            "else if(document.webkitExitFullscreen)document.webkitExitFullscreen();",
                        null
                    )
                    exitFullscreen()
                }
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND ->
                if (down) handleMediaKey(KeyEvent.KEYCODE_MEDIA_REWIND)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD ->
                if (down) handleMediaKey(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE ->
                if (down && event.repeatCount == 0) handleMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            KeyEvent.KEYCODE_MENU -> if (event.action == KeyEvent.ACTION_UP) showMenu()
            else -> return super.dispatchKeyEvent(event)
        }
        return true
    }

    private fun handleBack() {
        if (webView.canGoBack()) {
            webView.goBack()
            return
        }
        val now = SystemClock.uptimeMillis()
        if (now - lastBackPress < 2000) {
            finish()
        } else {
            lastBackPress = now
            showToast("Premi di nuovo Indietro per uscire")
        }
    }

    // ---------------------------------------------------------------- cursore

    private fun moveCursor(keyCode: Int, repeat: Int) {
        showCursor()
        val d = resources.displayMetrics.density
        val step = minOf(6f + repeat * 2.5f, 36f) * d

        var dx = 0f
        var dy = 0f
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> dx = -step
            KeyEvent.KEYCODE_DPAD_RIGHT -> dx = step
            KeyEvent.KEYCODE_DPAD_UP -> dy = -step
            KeyEvent.KEYCODE_DPAD_DOWN -> dy = step
        }

        val maxX = (webView.width - 1).coerceAtLeast(0).toFloat()
        val maxY = (webView.height - 1).coerceAtLeast(0).toFloat()
        val nx = cursor.cx + dx
        val ny = cursor.cy + dy

        // Quello che "esce" dallo schermo diventa scorrimento della pagina
        val overflowX = when {
            nx < 0f -> nx
            nx > maxX -> nx - maxX
            else -> 0f
        }
        val overflowY = when {
            ny < 0f -> ny
            ny > maxY -> ny - maxY
            else -> 0f
        }

        cursor.setPosition(nx.coerceIn(0f, maxX), ny.coerceIn(0f, maxY))
        if (overflowX != 0f || overflowY != 0f) {
            scrollAtCursor(overflowX * SCROLL_FACTOR, overflowY * SCROLL_FACTOR)
        }
    }

    private fun showCursor() {
        if (customView != null) return
        cursor.show()
        handler.removeCallbacks(hideCursorRunnable)
        handler.postDelayed(hideCursorRunnable, CURSOR_HIDE_MS)
    }

    /** Scorre l'elemento scrollabile sotto il cursore (o l'intera pagina). Coordinate in pixel fisici. */
    private fun scrollAtCursor(dx: Float, dy: Float) {
        val js = String.format(
            Locale.US,
            "(function(x,y,dx,dy){var r=window.devicePixelRatio||1;x/=r;y/=r;dx/=r;dy/=r;" +
                "var e=document.elementFromPoint(x,y);" +
                "while(e&&e!==document.body&&e!==document.documentElement){" +
                "var s=getComputedStyle(e);" +
                "var cy=dy&&/(auto|scroll)/.test(s.overflowY)&&e.scrollHeight>e.clientHeight;" +
                "var cx=dx&&/(auto|scroll)/.test(s.overflowX)&&e.scrollWidth>e.clientWidth;" +
                "if(cx||cy){var t=e.scrollTop,l=e.scrollLeft;e.scrollBy(dx,dy);" +
                "if(e.scrollTop!==t||e.scrollLeft!==l)return;}" +
                "e=e.parentElement;}" +
                "window.scrollBy(dx,dy);})(%.1f,%.1f,%.1f,%.1f);",
            cursor.cx, cursor.cy, dx, dy
        )
        webView.evaluateJavascript(js, null)
    }

    /** Simula un tocco sul WebView nella posizione del cursore. */
    private fun clickAtCursor() {
        val x = cursor.cx
        val y = cursor.cy
        val downTime = SystemClock.uptimeMillis()

        val downEv = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
        downEv.source = InputDevice.SOURCE_TOUCHSCREEN
        webView.dispatchTouchEvent(downEv)
        downEv.recycle()

        val upEv = MotionEvent.obtain(downTime, SystemClock.uptimeMillis() + 30, MotionEvent.ACTION_UP, x, y, 0)
        upEv.source = InputDevice.SOURCE_TOUCHSCREEN
        webView.dispatchTouchEvent(upEv)
        upEv.recycle()

        cursor.pulse()
        handler.postDelayed({ showKeyboardIfEditing() }, 350)
    }

    /** Se il clic ha selezionato un campo di testo, apre la tastiera di Fire TV. */
    private fun showKeyboardIfEditing() {
        val js = "(function(){var e=document.activeElement;if(!e)return false;" +
            "if(e.isContentEditable)return true;var t=(e.tagName||'').toLowerCase();" +
            "if(t==='textarea')return true;if(t!=='input')return false;" +
            "var ty=(e.type||'text').toLowerCase();" +
            "return ['button','submit','reset','checkbox','radio','range','color','file','image','hidden'].indexOf(ty)<0;})()"
        webView.evaluateJavascript(js) { result ->
            if (result == "true") {
                webView.requestFocus()
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(webView, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    // ---------------------------------------------------------------- video

    private fun handleMediaKey(keyCode: Int) {
        val (action, label) = when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_REWIND -> "seek:-10" to "-10 s"
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> "seek:10" to "+10 s"
            KeyEvent.KEYCODE_MEDIA_PLAY -> "play" to null
            KeyEvent.KEYCODE_MEDIA_PAUSE -> "pause" to null
            else -> "toggle" to null
        }
        // Agisce sul video più grande presente nella pagina
        val js = "(function(a){var vs=document.getElementsByTagName('video');var v=null,best=-1;" +
            "for(var i=0;i<vs.length;i++){var r=vs[i].getBoundingClientRect();var s=r.width*r.height;" +
            "if(!vs[i].paused)s+=1e9;if(s>best){best=s;v=vs[i];}}" +
            "if(!v)return 'none';" +
            "if(a==='toggle'){if(v.paused){v.play();return 'play';}v.pause();return 'pause';}" +
            "if(a==='play'){v.play();return 'play';}if(a==='pause'){v.pause();return 'pause';}" +
            "if(a.indexOf('seek:')===0){v.currentTime=Math.max(0,v.currentTime+parseFloat(a.substring(5)));return 'seek';}" +
            "return 'none';})('$action')"
        webView.evaluateJavascript(js) { result ->
            when {
                result == "\"none\"" -> {}
                label != null -> showToast(label)
                result == "\"play\"" -> showToast("▶")
                result == "\"pause\"" -> showToast("❚❚")
            }
        }
    }

    private fun exitFullscreen() {
        val v = customView ?: return
        customView = null
        root.removeView(v)
        val cb = customViewCallback
        customViewCallback = null
        cb?.onCustomViewHidden()
        cursor.visibility = View.VISIBLE
        showCursor()
        hideSystemUi()
    }

    // ---------------------------------------------------------------- menu e impostazioni

    private fun showMenu() {
        val desktopLabel = if (Prefs.desktopMode(prefs)) {
            "Versione desktop dei siti: ATTIVA"
        } else {
            "Versione desktop dei siti: DISATTIVA"
        }
        val items = arrayOf(
            "Vai alla pagina iniziale",
            "Ricarica",
            "Imposta pagina iniziale…",
            desktopLabel,
            "Esci"
        )
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(webView.title?.takeIf { it.isNotBlank() } ?: getString(R.string.app_name))
            .setItems(items) { _, which ->
                when (which) {
                    0 -> goHome()
                    1 -> webView.reload()
                    2 -> showHomeDialog(firstRun = false)
                    3 -> {
                        Prefs.setDesktopMode(prefs, !Prefs.desktopMode(prefs))
                        applyUserAgent()
                        webView.reload()
                    }
                    4 -> finish()
                }
            }
            .show()
    }

    private fun goHome() {
        val home = Prefs.homeUrl(prefs)
        if (home == null) showHomeDialog(firstRun = true) else webView.loadUrl(home)
    }

    private fun showHomeDialog(firstRun: Boolean) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSingleLine(true)
            setText(Prefs.homeUrl(prefs) ?: Prefs.DEFAULT_HOME)
            setSelection(text.length)
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val container = FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }

        val builder = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Pagina iniziale")
            .setMessage("Indirizzo da aprire all'avvio (es. raiplay.it)")
            .setView(container)
            .setPositiveButton("Salva") { _, _ ->
                val url = Prefs.normalizeUrl(input.text.toString()) ?: Prefs.DEFAULT_HOME
                Prefs.setHomeUrl(prefs, url)
                webView.loadUrl(url)
            }

        val current = webView.url
        if (firstRun) {
            builder.setCancelable(false)
        } else {
            builder.setNegativeButton("Annulla", null)
            if (current != null && current.startsWith("http")) {
                builder.setNeutralButton("Usa pagina attuale") { _, _ ->
                    Prefs.setHomeUrl(prefs, current)
                    showToast("Pagina iniziale salvata")
                }
            }
        }
        builder.show()
    }

    // ---------------------------------------------------------------- utilità

    private fun showToast(msg: String) {
        toast?.cancel()
        toast = Toast.makeText(this, msg, Toast.LENGTH_SHORT).also { it.show() }
    }

    @Suppress("DEPRECATION")
    private fun hideSystemUi() {
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
    }

    private fun matchParent() = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT
    )

    companion object {
        private const val LONG_PRESS_REPEATS = 12   // ~0,6 s tenendo premuto OK
        private const val SCROLL_FACTOR = 2.5f
        private const val CURSOR_HIDE_MS = 5000L
    }
}
