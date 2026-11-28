package com.example.game2048.app.ui.board

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import game2048.GameScreenSession
import game2048.ScreenCanvas
import game2048.ScreenFont
import game2048.TextAlign
import game2048.TextMeasurer

/**
 * The game screen as one classic [View]: layout, panels, buttons, tiles, overlays and the restart
 * prompt all come from the shared [GameScreenSession]. [onDraw] draws a frame, then requests the next
 * while the animation runs, so frames are paced by vsync. Touches go to the session in view pixels,
 * and the arrow keys move.
 */
@SuppressLint("ViewConstructor")
class PlayScreenView(context: Context, private val session: GameScreenSession, private val gameType: Int) : View(context) {
    private val painter = TilePainter(context)
    private val clearSans: Typeface = asset(context, "fonts/ClearSans-Bold.ttf") ?: Typeface.DEFAULT_BOLD
    private val awesome: Typeface = asset(context, "fonts/fontawesome-webfont.ttf") ?: Typeface.DEFAULT
    private val textPaint = Paint().apply { isAntiAlias = true }
    private val measurePaint = Paint()
    private val fillPaint = Paint()
    private val bounds = Rect()
    private val shape = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE }
    private val oval = GradientDrawable().apply { shape = GradientDrawable.OVAL }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        setBackgroundColor(0)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        requestFocus()
    }

    private fun typeface(font: Int): Typeface = when (font) {
        ScreenFont.CLEAR_SANS -> clearSans
        ScreenFont.ROBOTO -> Typeface.DEFAULT
        else -> awesome
    }

    private val measurer = object : TextMeasurer {
        override fun measure(font: Int, size: Float, text: String): Float {
            measurePaint.typeface = typeface(font)
            measurePaint.textSize = size
            return measurePaint.measureText(text)
        }

        override fun inkTopBottom(font: Int, size: Float, text: String): IntArray {
            measurePaint.typeface = typeface(font)
            measurePaint.textSize = size
            measurePaint.getTextBounds(text, 0, text.length, bounds)
            return intArrayOf(bounds.top, bounds.bottom)
        }
    }

    private inner class Sink(val canvas: Canvas) : ScreenCanvas {
        override fun fill(argb: Int) {
            // Only the view's own bounds: the Compose host does not clip its children.
            fillPaint.color = argb
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fillPaint)
        }

        override fun roundRect(left: Int, top: Int, right: Int, bottom: Int, radius: Float, argb: Int) {
            shape.cornerRadius = radius
            shape.setColor(argb)
            shape.setBounds(left, top, right, bottom)
            shape.draw(canvas)
        }

        override fun oval(left: Int, top: Int, right: Int, bottom: Int, fill: Int, stroke: Int, strokeWidth: Float) {
            oval.setColor(fill)
            oval.setStroke(Math.round(strokeWidth), stroke)
            oval.setBounds(left, top, right, bottom)
            oval.draw(canvas)
        }

        override fun text(text: String, x: Float, y: Float, font: Int, size: Float, argb: Int, align: Int) {
            textPaint.typeface = typeface(font)
            textPaint.textSize = size
            textPaint.color = argb
            textPaint.textAlign = if (align == TextAlign.CENTER) Paint.Align.CENTER else Paint.Align.LEFT
            canvas.drawText(text, x, y, textPaint)
        }

        override fun tile(value: Int, left: Int, top: Int, right: Int, bottom: Int) =
            painter.draw(canvas, gameType, value, left, top, right, bottom)

        override fun beginLayer(alpha: Int, left: Int, top: Int, right: Int, bottom: Int) {
            canvas.saveLayerAlpha(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(), alpha.coerceIn(0, 255))
        }

        override fun endLayer() = canvas.restore()
    }

    /** Lays the screen out for the new size, with the layout scale taken from the display metrics. */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val (displayW, displayH) = displaySize()
        session.layout(w, h, displayW, displayH, resources.displayMetrics.density, measurer)
        invalidate()
    }

    private fun displaySize(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = context.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
            return b.width() to b.height()
        }
        val m = resources.displayMetrics
        return m.widthPixels to m.heightPixels
    }

    override fun onDraw(canvas: Canvas) {
        if (session.screen == null) return
        if (session.frame(Sink(canvas)) { System.nanoTime() }) invalidate()
    }

    // ACTION_DOWN, ACTION_MOVE and ACTION_UP with pointer 0; every other action is ignored.
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> session.pointerDown(event.x, event.y)
            MotionEvent.ACTION_MOVE -> session.pointerMove(event.x, event.y, System.nanoTime())
            MotionEvent.ACTION_UP -> session.pointerUp(event.x, event.y, System.nanoTime())
            else -> return true
        }
        invalidate()
        return true
    }

    /** The D-pad moves; the menu key is swallowed. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val direction = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> 0
            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
            KeyEvent.KEYCODE_DPAD_DOWN -> 2
            KeyEvent.KEYCODE_DPAD_LEFT -> 3
            KeyEvent.KEYCODE_MENU -> return true
            else -> return super.onKeyDown(keyCode, event)
        }
        session.key(direction, System.nanoTime())
        invalidate()
        return true
    }

    private companion object {
        fun asset(context: Context, path: String): Typeface? =
            try {
                Typeface.createFromAsset(context.assets, path)
            } catch (e: RuntimeException) {
                null
            }
    }
}
