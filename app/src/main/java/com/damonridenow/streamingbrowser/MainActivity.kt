package com.damonridenow.streamingbrowser

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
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
import android.widget.LinearLayout
import android.widget.Toast
import java.util.Locale

/**
 * Browser a scheda singola per Fire TV, con una home di 8 riquadri.
 *
 * Home: frecce = scegli riquadro, OK = apri, OK tenuto premuto / ≡ = modifica, Indietro x2 = esci.
 *
 * Nei siti:
 *  - Frecce: muovono il cursore (accelera tenendo premuto; al bordo scorre la pagina)
 *  - OK (centrale): clic
 *  - OK tenuto premuto / tasto Menu (≡): menu
 *  - Indietro: pagina precedente (sulla prima pagina del sito = torna alla home)
 *  - Play/Pausa, Riavvolgi, Avanti: controllano il video della pagina
 *  - A schermo intero: ◀ ▶ = -10s / +10s, OK = play/pausa, Indietro = esci dallo schermo intero
 */
class MainActivity : Activity(), HomeView.Listener {

    private lateinit var root: FrameLayout
    private lateinit var webView: WebView
    private lateinit var cursor: CursorView
    private lateinit var home: HomeView
    private lateinit var prefs: SharedPreferences

    private lateinit var shortcuts: MutableList<Shortcut?>
    private var lastTile = 0
    private var clearHistoryOnBlank = false
    private var lastIcon: Bitmap? = null
    private var lastIconHost: String? = null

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
        home = HomeView(this, this)
        root.addView(webView, matchParent())
        root.addView(cursor, matchParent())
        root.addView(home, matchParent())
        setContentView(root)
        hideSystemUi()

        shortcuts = ShortcutStore.load(this)
        setupWebView()
        showHome()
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

            // Tornando alla home si carica about:blank e si azzera la cronologia:
            // ogni sito aperto da un riquadro parte con la cronologia pulita.
            override fun onPageFinished(view: WebView?, url: String?) {
                if (clearHistoryOnBlank && url == "about:blank") {
                    clearHistoryOnBlank = false
                    view?.clearHistory()
                }
            }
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

            // Icona del sito ricevuta durante la navigazione: riserva se il download non riesce
            override fun onReceivedIcon(view: WebView?, icon: Bitmap?) {
                if (icon == null) return
                lastIcon = icon
                lastIconHost = view?.url?.let { Uri.parse(it).host }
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

        if (isHomeVisible()) return handleHomeKey(event)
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

            KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN,
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_CHANNEL_UP -> {
                if (down) {
                    val sign = if (event.keyCode == KeyEvent.KEYCODE_PAGE_DOWN ||
                        event.keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN) 1f else -1f
                    scrollAtCursor(0f, sign * webView.height * 0.8f)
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

    /** Indietro nei siti: pagina precedente, oppure home se siamo alla prima pagina del sito. */
    private fun handleBack() {
        val history = webView.copyBackForwardList()
        val idx = history.currentIndex
        val previous = if (idx > 0) history.getItemAtIndex(idx - 1)?.url else null
        if (previous != null && previous != "about:blank") {
            webView.goBack()
        } else {
            showHome()
        }
    }

    // ---------------------------------------------------------------- home

    private fun isHomeVisible() = home.visibility == View.VISIBLE

    private fun showHome() {
        exitFullscreen()
        home.setMoveMode(-1)
        home.render(shortcuts)
        home.visibility = View.VISIBLE
        cursor.visibility = View.GONE
        webView.visibility = View.INVISIBLE   // non deve ricevere il fuoco sotto la home
        clearHistoryOnBlank = true
        webView.loadUrl("about:blank")         // ferma video e audio del sito
        home.post { home.focusTile(lastTile) }
    }

    private fun hideHome() {
        home.setMoveMode(-1)
        home.visibility = View.GONE
        webView.visibility = View.VISIBLE
        cursor.visibility = View.VISIBLE
        webView.requestFocus()
        showCursor()
    }

    private fun openTile(index: Int) {
        val s = shortcuts[index] ?: return
        lastTile = index
        hideHome()
        webView.loadUrl(s.url)
    }

    private fun handleHomeKey(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        val up = event.action == KeyEvent.ACTION_UP
        val code = event.keyCode

        // Modalità "sposta riquadro"
        if (home.moveIndex >= 0) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (down) moveTileBy(-1)
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) moveTileBy(1)
                KeyEvent.KEYCODE_DPAD_UP -> if (down) moveTileBy(-4)
                KeyEvent.KEYCODE_DPAD_DOWN -> if (down) moveTileBy(4)
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_MENU -> if (up) {
                    lastTile = home.moveIndex
                    home.setMoveMode(-1)
                    showToast("Posizione salvata")
                }
                else -> return super.dispatchKeyEvent(event)
            }
            return true
        }

        when (code) {
            KeyEvent.KEYCODE_BACK -> {
                if (up) {
                    val now = SystemClock.uptimeMillis()
                    if (now - lastBackPress < 2000) {
                        finish()
                    } else {
                        lastBackPress = now
                        showToast("Premi di nuovo Indietro per uscire")
                    }
                }
                return true
            }
            KeyEvent.KEYCODE_MENU -> {
                if (up) {
                    val i = home.focusedIndex()
                    if (i >= 0) onTileLongClick(i)
                }
                return true
            }
        }
        // Frecce e OK: navigazione standard tra i riquadri (clic e pressione lunga gestiti da HomeView)
        return super.dispatchKeyEvent(event)
    }

    private fun moveTileBy(delta: Int) {
        val from = home.moveIndex
        val to = from + delta
        if (to !in 0 until ShortcutStore.SLOTS) return
        if ((delta == 1 || delta == -1) && to / 4 != from / 4) return   // niente salti di riga con ◀ ▶
        val tmp = shortcuts[from]
        shortcuts[from] = shortcuts[to]
        shortcuts[to] = tmp
        ShortcutStore.save(this, shortcuts)
        home.render(shortcuts)
        home.setMoveMode(to)
        home.focusTile(to)
    }

    override fun onTileClick(index: Int) {
        if (shortcuts[index] == null) showAddDialog(index) else openTile(index)
    }

    override fun onTileLongClick(index: Int) {
        val s = shortcuts[index]
        if (s == null) {
            showAddDialog(index)
            return
        }
        val items = arrayOf("Apri", "Rinomina", "Cambia indirizzo", "Sposta", "Elimina")
        dialogBuilder()
            .setTitle(s.name)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> openTile(index)
                    1 -> showTextDialog("Rinomina", null, s.name, InputType.TYPE_CLASS_TEXT) { text ->
                        val cur = shortcuts[index] ?: return@showTextDialog
                        shortcuts[index] = cur.copy(name = text.ifBlank { ShortcutStore.nameFromUrl(cur.url) })
                        saveAndRender()
                    }
                    2 -> showTextDialog("Cambia indirizzo", "Es. raiplay.it", s.url, URL_INPUT) { text ->
                        val url = Prefs.normalizeUrl(text) ?: return@showTextDialog
                        val cur = shortcuts[index] ?: return@showTextDialog
                        shortcuts[index] = cur.copy(url = url)
                        saveAndRender()
                        fetchIcon(index, url)
                    }
                    3 -> {
                        home.focusTile(index)
                        home.setMoveMode(index)
                    }
                    4 -> dialogBuilder()
                        .setTitle("Eliminare \"${s.name}\"?")
                        .setPositiveButton("Elimina") { _, _ ->
                            ShortcutStore.deleteIcon(this, shortcuts[index]?.icon)
                            shortcuts[index] = null
                            saveAndRender()
                        }
                        .setNegativeButton("Annulla", null)
                        .show()
                }
            }
            .show()
    }

    /** Riquadro vuoto: chiede indirizzo e nome. */
    private fun showAddDialog(index: Int) {
        val pad = (20 * resources.displayMetrics.density).toInt()
        val urlInput = EditText(this).apply {
            hint = "Indirizzo (es. raiplay.it)"
            inputType = URL_INPUT
            imeOptions = EditorInfo.IME_ACTION_NEXT
            setSingleLine(true)
        }
        val nameInput = EditText(this).apply {
            hint = "Nome (facoltativo)"
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSingleLine(true)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(urlInput)
            addView(nameInput)
        }
        dialogBuilder()
            .setTitle("Nuovo riquadro")
            .setView(box)
            .setPositiveButton("Salva") { _, _ ->
                val url = Prefs.normalizeUrl(urlInput.text.toString()) ?: return@setPositiveButton
                val name = nameInput.text.toString().trim().ifEmpty { ShortcutStore.nameFromUrl(url) }
                shortcuts[index] = Shortcut(name, url)
                saveAndRender()
                home.focusTile(index)
                fetchIcon(index, url)
            }
            .setNegativeButton("Annulla", null)
            .show()
    }

    /** Dal menu del browser: aggiunge la pagina attuale alla home senza digitare l'indirizzo. */
    private fun addCurrentPageToHome() {
        val url = webView.url
        if (url == null || !url.startsWith("http")) {
            showToast("Nessuna pagina da aggiungere")
            return
        }
        if (shortcuts.any { it?.url == url }) {
            showToast("Questa pagina è già nella home")
            return
        }
        val free = shortcuts.indexOfFirst { it == null }
        if (free >= 0) {
            askNameAndSave(free, url)
        } else {
            // Home piena: si sceglie quale riquadro sostituire
            val names = shortcuts.mapIndexed { i, s -> "${i + 1}. ${s?.name ?: ""}" }.toTypedArray()
            dialogBuilder()
                .setTitle("Home piena: quale riquadro sostituire?")
                .setItems(names) { _, which -> askNameAndSave(which, url) }
                .setNegativeButton("Annulla", null)
                .show()
        }
    }

    private fun askNameAndSave(index: Int, url: String) {
        val title = webView.title?.trim().orEmpty()
        val suggested = if (title.isNotEmpty() && title.length <= 20) title else ShortcutStore.nameFromUrl(url)
        showTextDialog("Nome del riquadro", null, suggested, InputType.TYPE_CLASS_TEXT) { text ->
            ShortcutStore.deleteIcon(this, shortcuts[index]?.icon)
            shortcuts[index] = Shortcut(text.ifBlank { ShortcutStore.nameFromUrl(url) }, url)
            lastTile = index
            saveAndRender()
            showToast("Aggiunto alla home")
            fetchIcon(index, url)
        }
    }

    private fun fetchIcon(index: Int, url: String) {
        val host = Uri.parse(url).host
        val fallback = if (host != null && host == lastIconHost) lastIcon else null
        IconFetcher.fetch(this, url, fallback) { name ->
            val cur = shortcuts[index]
            if (name == null) return@fetch
            if (cur == null || cur.url != url || isFinishing) {
                ShortcutStore.deleteIcon(this, name)
                return@fetch
            }
            ShortcutStore.deleteIcon(this, cur.icon)
            shortcuts[index] = cur.copy(icon = name)
            saveAndRender()
        }
    }

    private fun saveAndRender() {
        ShortcutStore.save(this, shortcuts)
        home.render(shortcuts)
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
        if (customView != null || isHomeVisible()) return
        cursor.show()
        handler.removeCallbacks(hideCursorRunnable)
        handler.postDelayed(hideCursorRunnable, CURSOR_HIDE_MS)
    }

    /**
     * Scorre la pagina. Coordinate e distanze in pixel fisici.
     * Ordine dei tentativi (in JavaScript): elemento sotto il cursore, elemento al centro dello
     * schermo (tipico dei popup), pagina intera, il riquadro scorrevole visibile più grande.
     * Se nessuno si muove (es. popup dentro un iframe di un altro sito) simula un trascinamento
     * col dito al centro dello schermo, che Chromium instrada anche dentro gli iframe.
     */
    private fun scrollAtCursor(dx: Float, dy: Float) {
        val args = String.format(Locale.US, "%.1f,%.1f,%.1f,%.1f", cursor.cx, cursor.cy, dx, dy)
        webView.evaluateJavascript(SCROLL_JS.replace("__ARGS__", args)) { result ->
            if (result == null || result == "\"none\"" || result == "null") nativeSwipe(dx, dy)
        }
    }

    /** Trascinamento simulato al centro del WebView (il "dito" va in senso opposto allo scorrimento). */
    private fun nativeSwipe(dx: Float, dy: Float) {
        val d = resources.displayMetrics.density
        val minDist = 24f * d   // oltre la soglia di "tocco", così non diventa un clic
        fun boost(v: Float) = if (v == 0f) 0f else Math.copySign(maxOf(Math.abs(v), minDist), v)
        val mx = boost(dx)
        val my = boost(dy)
        val sx = webView.width / 2f
        val sy = webView.height / 2f
        val t0 = SystemClock.uptimeMillis()

        fun send(action: Int, x: Float, y: Float, t: Long) {
            val e = MotionEvent.obtain(t0, t, action, x, y, 0)
            e.source = InputDevice.SOURCE_TOUCHSCREEN
            webView.dispatchTouchEvent(e)
            e.recycle()
        }

        val steps = 5
        send(MotionEvent.ACTION_DOWN, sx, sy, t0)
        for (i in 1..steps) {
            send(MotionEvent.ACTION_MOVE, sx - mx * i / steps, sy - my * i / steps, t0 + i * 16L)
        }
        // breve pausa prima di "alzare il dito": niente effetto lancio incontrollato
        send(MotionEvent.ACTION_MOVE, sx - mx, sy - my, t0 + steps * 16L + 80L)
        send(MotionEvent.ACTION_UP, sx - mx, sy - my, t0 + steps * 16L + 90L)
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
            "Torna alla home",
            "Ricarica",
            "Aggiungi questa pagina alla home",
            desktopLabel,
            "Esci"
        )
        dialogBuilder()
            .setTitle(webView.title?.takeIf { it.isNotBlank() } ?: getString(R.string.app_name))
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showHome()
                    1 -> webView.reload()
                    2 -> addCurrentPageToHome()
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

    private fun dialogBuilder() = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)

    /** Finestra con un campo di testo; [onOk] riceve il testo già ripulito dagli spazi. */
    private fun showTextDialog(
        title: String,
        message: String?,
        initial: String,
        type: Int,
        onOk: (String) -> Unit
    ) {
        val input = EditText(this).apply {
            inputType = type
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSingleLine(true)
            setText(initial)
            setSelection(text.length)
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val container = FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        val b = dialogBuilder()
            .setTitle(title)
            .setView(container)
            .setPositiveButton("Salva") { _, _ -> onOk(input.text.toString().trim()) }
            .setNegativeButton("Annulla", null)
        if (message != null) b.setMessage(message)
        b.show()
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
        private const val URL_INPUT = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI

        /** Vedi scrollAtCursor. Restituisce 'el' | 'center' | 'page' | 'big' | 'none'. */
        private val SCROLL_JS = """
            (function(x,y,dx,dy){
              var r=window.devicePixelRatio||1;x/=r;y/=r;dx/=r;dy/=r;
              var W=window.innerWidth,H=window.innerHeight;
              function deep(px,py){var e=document.elementFromPoint(px,py);
                while(e&&e.shadowRoot&&e.shadowRoot.elementFromPoint){var i=e.shadowRoot.elementFromPoint(px,py);if(!i||i===e)break;e=i;}
                return e;}
              function up(e){if(e.parentElement)return e.parentElement;var n=e.getRootNode?e.getRootNode():null;return n&&n.host?n.host:null;}
              function can(e){if(!e||e.nodeType!==1)return false;
                var oy=dy&&e.scrollHeight>e.clientHeight+1&&(dy>0?e.scrollTop+e.clientHeight<e.scrollHeight-1:e.scrollTop>0);
                var ox=dx&&e.scrollWidth>e.clientWidth+1&&(dx>0?e.scrollLeft+e.clientWidth<e.scrollWidth-1:e.scrollLeft>0);
                if(!oy&&!ox)return false;var s=getComputedStyle(e);
                return (oy&&/(auto|scroll|overlay)/.test(s.overflowY))||(ox&&/(auto|scroll|overlay)/.test(s.overflowX));}
              function tryEl(e){var t=e.scrollTop,l=e.scrollLeft;e.scrollBy(dx,dy);return e.scrollTop!==t||e.scrollLeft!==l;}
              function fromPoint(px,py){var e=deep(px,py);
                while(e&&e!==document.body&&e!==document.documentElement){if(can(e)&&tryEl(e)){window.__sbEl=e;return true;}e=up(e);}
                return false;}
              function area(e){var b=e.getBoundingClientRect();
                var w=Math.min(b.right,W)-Math.max(b.left,0),h=Math.min(b.bottom,H)-Math.max(b.top,0);
                return (w>0&&h>0)?w*h:0;}
              if(fromPoint(Math.min(Math.max(x,1),W-2),Math.min(Math.max(y,1),H-2)))return 'el';
              if(fromPoint(W/2,H/2))return 'center';
              var sx=window.scrollX,sy=window.scrollY;window.scrollBy(dx,dy);
              if(window.scrollX!==sx||window.scrollY!==sy)return 'page';
              var c=window.__sbEl;if(c&&c.isConnected&&area(c)>0&&can(c)&&tryEl(c))return 'big';
              var best=null,ba=0,n=0;
              (function walk(root){var all=root.querySelectorAll('*');
                for(var i=0;i<all.length&&n<8000;i++){var e=all[i];n++;if(e.shadowRoot)walk(e.shadowRoot);
                  if(e.scrollHeight>e.clientHeight+1||e.scrollWidth>e.clientWidth+1){var a=area(e);if(a>ba&&can(e)){ba=a;best=e;}}}})(document);
              if(best&&tryEl(best)){window.__sbEl=best;return 'big';}
              return 'none';
            })(__ARGS__)
        """.trimIndent()
    }
}
