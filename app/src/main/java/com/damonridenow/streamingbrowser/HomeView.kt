package com.damonridenow.streamingbrowser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Schermata iniziale: 8 riquadri (2 righe x 4) navigabili con le frecce, senza cursore.
 */
class HomeView(context: Context, private val listener: Listener) : FrameLayout(context) {

    interface Listener {
        fun onTileClick(index: Int)
        fun onTileLongClick(index: Int)
    }

    private val density = resources.displayMetrics.density
    private val tiles = ArrayList<TileView>()
    private val hint: TextView

    /** Indice del riquadro in fase di spostamento, -1 se nessuno. */
    var moveIndex = -1
        private set

    init {
        setBackgroundColor(0xFF0B1426.toInt())
        clipChildren = false

        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            setPadding(px(48), px(36), px(48), px(24))
        }

        val title = TextView(context).apply {
            text = context.getString(R.string.app_name)
            setTextColor(Color.WHITE)
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
        }
        column.addView(title, LinearLayout.LayoutParams(WRAP, WRAP).apply { bottomMargin = px(20) })

        for (r in 0 until 2) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
            }
            for (c in 0 until 4) {
                val i = r * 4 + c
                val t = TileView(context, i)
                t.setOnClickListener { listener.onTileClick(i) }
                t.setOnLongClickListener {
                    listener.onTileLongClick(i)
                    true
                }
                tiles.add(t)
                row.addView(t, LinearLayout.LayoutParams(0, px(170), 1f).apply {
                    setMargins(px(12), px(12), px(12), px(12))
                })
            }
            column.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
        }

        hint = TextView(context).apply {
            setTextColor(0x99FFFFFF.toInt())
            textSize = 14f
            gravity = Gravity.CENTER
        }
        column.addView(hint, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = px(20) })
        updateHint()

        addView(column, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    fun render(list: List<Shortcut?>) {
        for (i in tiles.indices) {
            val s = list.getOrNull(i)
            tiles[i].bind(s, ShortcutStore.loadIcon(context, s?.icon))
        }
    }

    fun focusTile(index: Int) {
        tiles[index.coerceIn(0, tiles.size - 1)].requestFocus()
    }

    fun focusedIndex(): Int = tiles.indexOfFirst { it.isFocused }

    fun setMoveMode(index: Int) {
        moveIndex = index
        tiles.forEachIndexed { k, t -> t.setMoving(k == index) }
        updateHint()
    }

    private fun updateHint() {
        hint.text = if (moveIndex >= 0) {
            "Sposta il riquadro con le frecce  ·  OK per confermare"
        } else {
            "OK: apri   ·   Tieni premuto OK o ≡: modifica   ·   Indietro due volte: esci"
        }
    }

    private fun px(dp: Int) = (dp * density).toInt()

    companion object {
        private const val MATCH = android.view.ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
    }
}

/** Un singolo riquadro: icona del sito in un quadrato bianco + nome. */
class TileView(context: Context, index: Int) : LinearLayout(context) {

    private val density = resources.displayMetrics.density
    private val baseColor = COLORS[index % COLORS.size]
    private val bg = GradientDrawable()
    private val iconBox = FrameLayout(context)
    private val iconBoxBg = GradientDrawable()
    private val icon = ImageView(context)
    private val letter = TextView(context)
    private val plus = TextView(context)
    private val label = TextView(context)
    private var empty = true
    private var moving = false

    init {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        isFocusable = true
        isClickable = true
        clipChildren = false

        bg.cornerRadius = 18f * density
        background = bg

        iconBoxBg.cornerRadius = 16f * density
        iconBoxBg.setColor(Color.WHITE)
        iconBox.background = iconBoxBg
        val pad = px(12)
        iconBox.setPadding(pad, pad, pad, pad)

        icon.scaleType = ImageView.ScaleType.FIT_CENTER
        iconBox.addView(icon, FrameLayout.LayoutParams(MATCH, MATCH))

        letter.gravity = Gravity.CENTER
        letter.textSize = 34f
        letter.typeface = Typeface.DEFAULT_BOLD
        letter.setTextColor(baseColor)
        iconBox.addView(letter, FrameLayout.LayoutParams(MATCH, MATCH))

        addView(iconBox, LinearLayout.LayoutParams(px(84), px(84)))

        plus.text = "+"
        plus.textSize = 56f
        plus.setTextColor(0xCCFFFFFF.toInt())
        plus.gravity = Gravity.CENTER
        addView(plus, LinearLayout.LayoutParams(px(84), px(84)))

        label.setTextColor(Color.WHITE)
        label.textSize = 18f
        label.gravity = Gravity.CENTER
        label.maxLines = 1
        label.ellipsize = TextUtils.TruncateAt.END
        label.setPadding(px(8), px(12), px(8), 0)
        addView(label, LinearLayout.LayoutParams(MATCH, WRAP))

        setOnFocusChangeListener { _, has ->
            val s = if (has) 1.08f else 1f
            animate().scaleX(s).scaleY(s).setDuration(120).start()
            updateLook()
        }
    }

    fun bind(s: Shortcut?, bmp: Bitmap?) {
        empty = s == null
        if (s == null) {
            iconBox.visibility = View.GONE
            plus.visibility = View.VISIBLE
            label.text = "Aggiungi"
            label.alpha = 0.7f
        } else {
            iconBox.visibility = View.VISIBLE
            plus.visibility = View.GONE
            label.text = s.name
            label.alpha = 1f
            if (bmp != null) {
                icon.setImageBitmap(bmp)
                icon.visibility = View.VISIBLE
                letter.visibility = View.GONE
            } else {
                icon.setImageDrawable(null)
                icon.visibility = View.GONE
                letter.visibility = View.VISIBLE
                letter.text = s.name.take(1).uppercase()
            }
        }
        updateLook()
    }

    fun setMoving(m: Boolean) {
        moving = m
        updateLook()
    }

    private fun updateLook() {
        bg.setColor(if (empty) 0x1FFFFFFF else baseColor)
        when {
            moving -> bg.setStroke(px(4), 0xFFFFC107.toInt())
            isFocused -> bg.setStroke(px(4), Color.WHITE)
            else -> bg.setStroke(0, Color.TRANSPARENT)
        }
    }

    private fun px(dp: Int) = (dp * density).toInt()

    companion object {
        private const val MATCH = android.view.ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        private val COLORS = intArrayOf(
            0xFFC62828.toInt(), 0xFF1565C0.toInt(), 0xFF2E7D32.toInt(), 0xFF6A1B9A.toInt(),
            0xFFEF6C00.toInt(), 0xFF00838F.toInt(), 0xFFAD1457.toInt(), 0xFF4E342E.toInt()
        )
    }
}
