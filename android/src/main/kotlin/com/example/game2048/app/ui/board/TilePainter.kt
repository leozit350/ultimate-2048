package com.example.game2048.app.ui.board

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import game2048.GameRules

/**
 * Draws one tile: a rounded rectangle of the tile colour and the value text fitted to the bounds.
 * Every tile copy (static, sliding, merging, spawning) is drawn through it, so the text is
 * re-fitted to the animated bounds on every frame.
 */
class TilePainter(context: Context) {
    private val density = context.resources.displayMetrics.density

    /** 4 dp tile corner radius in pixels. */
    private val cornerRadius = 4f * density

    /** `TileTextures.typeface`: ClearSans-Bold from the assets, else sans-serif bold. */
    private val tileTypeface: Typeface = try {
        Typeface.createFromAsset(context.assets, "fonts/ClearSans-Bold.ttf")
    } catch (_: RuntimeException) {
        Typeface.create("sans-serif", Typeface.BOLD)
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = tileTypeface
        textAlign = Paint.Align.CENTER
    }
    private val shape = RectF()

    fun draw(canvas: Canvas, game: Int, value: Int, left: Int, top: Int, right: Int, bottom: Int) {
        if (value == 0) return
        val width = (right - left).toFloat()
        val height = (bottom - top).toFloat()
        if (width <= 0f || height <= 0f) return

        shape.set(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
        val radius = minOf(cornerRadius, minOf(width, height) * 0.5f)
        fill.color = GameRules.tileColor(game, value)
        canvas.drawRoundRect(shape, radius, radius, fill)

        val label = GameRules.tileLabel(game, value)
        text.typeface = tileTypeface
        text.textAlign = Paint.Align.CENTER
        var size = height * 0.43f
        text.textSize = size
        val availableWidth = width * 0.82f
        val measured = text.measureText(label)
        if (measured > availableWidth && measured > 0f) {
            size *= availableWidth / measured
            text.textSize = size
        }
        var metrics = text.fontMetrics
        val availableHeight = height * 0.62f
        val glyphHeight = metrics.descent - metrics.ascent
        if (glyphHeight > availableHeight && glyphHeight > 0f) {
            size *= availableHeight / glyphHeight
            text.textSize = size
            metrics = text.fontMetrics
        }
        text.color = GameRules.tileTextColor(game, value)
        val baseline = shape.centerY() - (metrics.ascent + metrics.descent) * 0.5f
        canvas.drawText(label, shape.centerX(), baseline, text)
    }
}
