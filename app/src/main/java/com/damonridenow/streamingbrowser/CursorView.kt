package com.damonridenow.streamingbrowser

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

/**
 * Overlay trasparente che disegna il puntatore mosso dal telecomando.
 * Non riceve input: i clic vengono simulati da MainActivity direttamente sul WebView.
 */
class CursorView(context: Context) : View(context) {

    var cx = 0f
        private set
    var cy = 0f
        private set

    private var positioned = false
    private var pressed = false
    private val density = resources.displayMetrics.density
    private val radius = 12f * density

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xDDFFFFFF.toInt()
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF202020.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF1E88E5.toInt()
        style = Paint.Style.FILL
    }

    init {
        isFocusable = false
        isClickable = false
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (!positioned) {
            cx = w / 2f
            cy = h / 2f
            positioned = true
        } else {
            cx = cx.coerceIn(0f, (w - 1).toFloat())
            cy = cy.coerceIn(0f, (h - 1).toFloat())
        }
    }

    fun setPosition(x: Float, y: Float) {
        cx = x
        cy = y
        invalidate()
    }

    /** Breve animazione di "pressione" quando si clicca. */
    fun pulse() {
        pressed = true
        invalidate()
        postDelayed({
            pressed = false
            invalidate()
        }, 150)
    }

    fun show() {
        animate().cancel()
        alpha = 1f
    }

    fun fadeOut() {
        animate().alpha(0f).setDuration(400).start()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val r = if (pressed) radius * 0.7f else radius
        canvas.drawCircle(cx, cy, r, fillPaint)
        canvas.drawCircle(cx, cy, r, strokePaint)
        canvas.drawCircle(cx, cy, 3f * density, dotPaint)
    }
}
