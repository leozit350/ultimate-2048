package game2048

import kotlin.math.max
import kotlin.math.min

/** Typefaces the game screen draws with. */
object ScreenFont {
    /** `fonts/ClearSans-Bold.ttf`, the tile and title typeface. */
    const val CLEAR_SANS: Int = 0

    /** `Typeface.DEFAULT` (Roboto Regular), the score panels. */
    const val ROBOTO: Int = 1

    /** `fonts/fontawesome-webfont.ttf`; letters fall back to Roboto, as on Android. */
    const val AWESOME: Int = 2
}

/** `Paint.Align`. */
object TextAlign {
    const val LEFT: Int = 0
    const val CENTER: Int = 1
}

/** Text measurement as Android's `Paint` reports it, supplied by the platform. */
interface TextMeasurer {
    /** `Paint.measureText(text)`. */
    fun measure(font: Int, size: Float, text: String): Float

    /**
     * `Paint.getTextBounds(text, ...)`: the integer ink bounds, top and bottom relative to the
     * baseline (top negative above it). Used through `Rect.exactCenterY()`.
     */
    fun inkTopBottom(font: Int, size: Float, text: String): IntArray
}

/** Drawing calls one frame makes, in view pixels. Colours are ARGB. */
interface ScreenCanvas {
    /** Fills the whole view. */
    fun fill(argb: Int)

    /** A `GradientDrawable` rectangle with [radius] corners (already clamped). */
    fun roundRect(left: Int, top: Int, right: Int, bottom: Int, radius: Float, argb: Int)

    /** A `GradientDrawable` oval: [fill] inside an inset of half [strokeWidth], ring of [stroke]. */
    fun oval(left: Int, top: Int, right: Int, bottom: Int, fill: Int, stroke: Int, strokeWidth: Float)

    /** `Canvas.drawText` with an anti-aliased paint. */
    fun text(text: String, x: Float, y: Float, font: Int, size: Float, argb: Int, align: Int)

    /** One tile at integer bounds. */
    fun tile(value: Int, left: Int, top: Int, right: Int, bottom: Int)

    /**
     * Starts an offscreen layer covering [left], [top], [right], [bottom] (drawing outside it is
     * clipped), composited with [alpha] (0-255) at [endLayer].
     */
    fun beginLayer(alpha: Int, left: Int, top: Int, right: Int, bottom: Int)

    fun endLayer()
}

/** Live state the screen shows. */
class ScreenState(
    val board: IntArray,
    val score: Long,
    val highScore: Long,
    /** `UndoJournal.availableUndoCount()`. */
    val undoCount: Int,
    /** The active run is starred. */
    val starred: Boolean,
    /** Moves are accepted. */
    val inputOpen: Boolean,
    /** Win prompt. */
    val awaitingWinChoice: Boolean,
    /** Game over. */
    val gameOver: Boolean,
    /** The target is active (state is not 2 or 3). */
    val targetActive: Boolean,
    /** The restart prompt is visible. */
    val restartPrompt: Boolean,
)

/**
 * The game screen: layout and drawing of the board view, plus the restart prompt laid over it.
 * The static parts are drawn once per layout into a background; buttons, tiles and overlays are
 * drawn every frame.
 *
 * [viewWidth] x [viewHeight] is the board view in pixels. [displayWidth] x [displayHeight] are the
 * display metrics the layout scale comes from. [density] is the display
 * density (dp to px) for drawable corner radii.
 */
class PlayScreen(
    val viewWidth: Int,
    val viewHeight: Int,
    displayWidth: Int,
    displayHeight: Int,
    val density: Float,
    val columns: Int,
    val rows: Int,
    private val measurer: TextMeasurer,
) {
    /** Layout scale. */
    val scale: Float = BoardGeometry.layoutScale(displayWidth, displayHeight)

    /** Long display side over 800. */
    private val longScale: Float = max(displayWidth, displayHeight).toFloat() / BoardGeometry.DESIGN_LONG_PX

    /** The visual mode, also the side of the square the panels are laid around. */
    val visualMode: Int = BoardDimensions.visualMode(BoardDimensions.modeFor(columns, rows))

    val metrics: CellMetrics = BoardGeometry.cellMetrics(visualMode, scale)
    val layout: BoardLayout = BoardLayout(viewWidth, viewHeight, columns, rows, metrics)

    // Text sizes.
    private val i: Float = scale * 38f
    private val labelSize: Float = f32(i.toDouble() / 2.3).toFloat()
    private val smallSize: Float = (i.toDouble() / 1.5).toInt().toFloat()
    private val scoreSize: Float = (i.toDouble() / 1.6).toInt().toFloat()
    private val badgeSize: Float = (scoreSize.toDouble() / 1.3).toInt().toFloat()
    private val titleSize: Float = i * 2f // also the overlay's first line
    private val q: Int = (i.toDouble() / 3.2).toInt()
    private val r: Int = (i / 5f).toInt()

    /** Square button side. */
    val buttonSize: Int = BoardGeometry.roundHalfUp(scale * 48f)

    /** Undo badge diameter. */
    private val badge: Int = BoardGeometry.roundHalfUp(buttonSize / 1.7f)

    // The square of `visualMode` cells the panels are laid around (uiLeft..uiBottom).
    private val uiSide = (metrics.cellSize + metrics.gap) * visualMode + metrics.gap
    val uiLeft: Int = viewWidth / 2 - uiSide / 2
    val uiRight: Int = uiLeft + uiSide
    val uiTop: Int = (viewHeight / 2 + min(viewWidth / 5, viewHeight / 7) / 2) - uiSide / 2
    val uiBottom: Int = uiTop + uiSide

    /** Score panel top, label baseline, value baseline, bottom. */
    private val panelTop: Int = (uiTop.toFloat() - 164.9f * longScale).toInt()
    private val labelBaseline: Int = ((panelTop + q).toFloat() + labelSize / 2f - a(labelSize).toFloat()).toInt()
    private val valueBaseline: Int = ((labelBaseline + q).toFloat() + labelSize / 2f + smallSize / 2f).toInt()
    private val panelBottom: Int = ((valueBaseline + a(smallSize)).toFloat() + smallSize / 2f + q.toFloat()).toInt()

    /** Widths of the panel labels. */
    private val highLabelWidth: Int = measurer.measure(ScreenFont.CLEAR_SANS, labelSize, HIGH_SCORE).toInt()
    private val scoreLabelWidth: Int = measurer.measure(ScreenFont.CLEAR_SANS, labelSize, SCORE).toInt()

    /** Twice the text centre offset at the small size. */
    private val textShiftY: Int = a(smallSize) * 2

    /** Top of the button row. */
    val buttonTop: Int = (uiTop + panelBottom) / 2 - buttonSize / 2

    /** New-game button left. */
    val newGameLeft: Int = uiRight - buttonSize

    /** Undo button left. */
    val undoLeft: Int = newGameLeft - buttonSize * 3 / 2 - r

    /** The area below the board the touch listener tests at the new-game button's x. */
    val lowerTop: Int = uiBottom + buttonSize / 2

    /** Star button, from the width of the current star glyph. */
    var starRect: PixelRect = starRectFor(false)
        private set

    /** Star button width (also the squared-distance limit of a tap on it). */
    val starWidth: Int get() = starRect.width

    private fun starRectFor(starred: Boolean): PixelRect {
        val width = measurer.measure(ScreenFont.AWESOME, smallSize, starLabel(starred)).toInt()
        return PixelRect(uiLeft, buttonTop, uiLeft + width + r * 2, buttonTop + buttonSize)
    }

    /** `(int)((descent + ascent) / 2)` of ClearSans Bold at [size]. */
    private fun a(size: Float): Int {
        val ascent = f32(CLEAR_SANS_ASCENT * size).toFloat()
        val descent = f32(CLEAR_SANS_DESCENT * size).toFloat()
        return ((descent + ascent) / 2f).toInt()
    }

    private fun radius(dp: Float, w: Int, h: Int): Float = min(dp * density, min(w, h) * 0.5f)

    private fun drawable(canvas: ScreenCanvas, l: Int, t: Int, rr: Int, b: Int, argb: Int, dp: Float = PANEL_RADIUS_DP) {
        canvas.roundRect(l, t, rr, b, radius(dp, rr - l, b - t), argb)
    }

    /** `Rect.exactCenterY()` of the text's integer ink bounds. */
    private fun centerY(font: Int, size: Float, text: String): Float {
        val tb = measurer.inkTopBottom(font, size, text)
        return (tb[0] + tb[1]) * 0.5f
    }

    // ---------------------------------------------------------------------------------------
    // Frame
    // ---------------------------------------------------------------------------------------

    /**
     * One frame. [touch] supplies the pressed flags; [animator] the tiles and overlay fade; the
     * caller runs [BoardAnimator.beginFrame] before and [BoardAnimator.endFrame] after.
     * [endedAndIdle] is the flag from [BoardAnimator.beginFrame].
     */
    fun draw(canvas: ScreenCanvas, state: ScreenState, touch: PlayTouch, animator: BoardAnimator, endedAndIdle: Boolean) {
        starRect = starRectFor(state.starred)
        drawBackground(canvas, state)
        drawScores(canvas, state)
        drawNewGameButton(canvas, touch, endedAndIdle, quantize = false)
        drawUndoButton(canvas, state, touch, quantize = false)
        drawStarButton(canvas, state, touch, quantize = false)
        animator.drawTiles(state.board, layout) { value, l, t, rr, b -> canvas.tile(value, l, t, rr, b) }
        if (!state.inputOpen) drawResultOverlay(canvas, state, animator.overlayAlpha())
        if (state.restartPrompt) drawRestartPrompt(canvas)
    }

    /**
     * The RGB_565 background bitmap, drawn once per layout. Its colours are therefore
     * quantised to 16 bits ([rgb565]); the buttons drawn again each frame over it are not.
     */
    private fun drawBackground(canvas: ScreenCanvas, state: ScreenState) {
        canvas.fill(rgb565(BACKGROUND))
        // The title.
        canvas.text(if (visualMode == 3) "1024" else "2048", uiLeft.toFloat(), (panelTop - a(titleSize) * 2).toFloat(),
            ScreenFont.CLEAR_SANS, titleSize, rgb565(TEXT_BLACK), TextAlign.LEFT)
        // The button row as it was when the bitmap was made (all pressed).
        drawNewGameButton(canvas, null, false, quantize = true)
        drawUndoButton(canvas, state, null, quantize = true)
        drawStarButton(canvas, state, null, quantize = true)
        // Board frame and empty cells.
        drawable(canvas, layout.frameLeft, layout.frameTop, layout.frameRight, layout.frameBottom, rgb565(PANEL))
        for (x in 0 until columns) {
            for (y in 0 until rows) {
                val l = layout.cellLeft(x)
                val t = layout.cellTop(y)
                drawable(canvas, l, t, l + metrics.cellSize, t + metrics.cellSize, rgb565(EMPTY_CELL), CELL_RADIUS_DP)
            }
        }
        // Leaderboard and Settings panels: drawn, with no touch handling.
        val leader = measurer.measure(ScreenFont.AWESOME, smallSize, LEADERBOARD).toInt()
        val lowTop = uiBottom - textShiftY + q
        drawable(canvas, uiLeft, lowTop, uiLeft + leader + r * 2, lowTop + buttonSize, rgb565(PANEL))
        canvas.text(LEADERBOARD, (uiLeft + r).toFloat(), (lowTop + buttonSize - q).toFloat(), ScreenFont.AWESOME, smallSize,
            rgb565(TEXT_LIGHT_WHITE), TextAlign.LEFT)
        val settings = measurer.measure(ScreenFont.AWESOME, smallSize, SETTINGS).toInt()
        val settingsLeft = uiRight - settings - r * 2
        drawable(canvas, settingsLeft, lowTop, uiRight, lowTop + buttonSize, rgb565(PANEL))
        canvas.text(SETTINGS, (settingsLeft + r).toFloat(), (lowTop + buttonSize - q).toFloat(), ScreenFont.AWESOME, smallSize,
            rgb565(TEXT_LIGHT_WHITE), TextAlign.LEFT)
    }

    /** SCORE and HIGH SCORE panels, Roboto, sized for the high score's digit count. */
    private fun drawScores(canvas: ScreenCanvas, state: ScreenState) {
        val high = state.highScore
        var sizeFactor = 1f
        var padFactor = 1f
        if (high > 999_999L) {
            sizeFactor = 0.9f
            padFactor = 0.9f
        }
        if (high > 9_999_999L) {
            sizeFactor = 0.9f
            padFactor = 0.6f
        }
        if (high > 99_999_999L) padFactor = 0.6f
        if (high > 999_999_999L) sizeFactor = 0.8f
        val valueSize = scoreSize * sizeFactor
        val pad = BoardGeometry.roundHalfUp(q.toFloat() * padFactor)
        val scoreText = state.score.toString()
        val highText = high.toString()
        val scoreWidth = measurer.measure(ScreenFont.ROBOTO, valueSize, scoreText).toInt()
        val highWidth = max(highLabelWidth, measurer.measure(ScreenFont.ROBOTO, valueSize, highText).toInt()) + pad * 2
        val scoreBox = max(scoreLabelWidth, scoreWidth) + pad * 2
        val highLeft = uiRight - highWidth
        val scoreRight = highLeft - pad
        val scoreLeft = scoreRight - scoreBox
        drawable(canvas, highLeft, panelTop, uiRight, panelBottom, PANEL)
        val highX = (highLeft + highWidth / 2).toFloat()
        canvas.text(HIGH_SCORE, highX, labelBaseline.toFloat(), ScreenFont.ROBOTO, labelSize, TEXT_WHITE, TextAlign.CENTER)
        canvas.text(highText, highX, valueBaseline.toFloat(), ScreenFont.ROBOTO, valueSize, TEXT_WHITE, TextAlign.CENTER)
        drawable(canvas, scoreLeft, panelTop, scoreRight, panelBottom, PANEL)
        val scoreX = (scoreLeft + scoreBox / 2).toFloat()
        canvas.text(SCORE, scoreX, labelBaseline.toFloat(), ScreenFont.ROBOTO, labelSize, TEXT_WHITE, TextAlign.CENTER)
        canvas.text(scoreText, scoreX, valueBaseline.toFloat(), ScreenFont.ROBOTO, valueSize, TEXT_WHITE, TextAlign.CENTER)
    }

    private fun color(argb: Int, quantize: Boolean): Int = if (quantize) rgb565(argb) else argb

    /** The new-game button; gold when the game has ended and nothing animates. */
    private fun drawNewGameButton(canvas: ScreenCanvas, touch: PlayTouch?, endedAndIdle: Boolean, quantize: Boolean) {
        val pressed = touch?.refreshPressed ?: true
        val fill = when {
            pressed -> PANEL_PRESSED
            endedAndIdle -> LIGHT_UP
            else -> PANEL
        }
        val l = newGameLeft
        val t = buttonTop
        drawable(canvas, l, t, l + buttonSize, t + buttonSize, color(fill, quantize))
        iconText(canvas, ICON_REFRESH, l, t, quantize)
    }

    private fun iconText(canvas: ScreenCanvas, icon: String, left: Int, top: Int, quantize: Boolean) {
        val size = (buttonSize * 0.6).toInt().toFloat()
        val cy = centerY(ScreenFont.AWESOME, size, icon)
        canvas.text(icon, (left + buttonSize / 2).toFloat(), (top + buttonSize / 2).toFloat() - cy, ScreenFont.AWESOME, size,
            color(TEXT_WHITE, quantize), TextAlign.CENTER)
    }

    /** The undo button with its count badge. */
    private fun drawUndoButton(canvas: ScreenCanvas, state: ScreenState, touch: PlayTouch?, quantize: Boolean) {
        val l = undoLeft
        val t = buttonTop
        val half = badge / 2
        val stroke = BADGE_STROKE_DP * density
        // The background-coloured disc at the lower right.
        canvas.oval(l + buttonSize - half, t + buttonSize - half, l + buttonSize + half, t + buttonSize + half,
            color(BACKGROUND, quantize), color(BACKGROUND, quantize), stroke)
        val pressed = touch?.undoPressed ?: true
        drawable(canvas, l, t, l + buttonSize, t + buttonSize, color(if (pressed) PANEL_PRESSED else PANEL, quantize))
        iconText(canvas, ICON_UNDO, l, t, quantize)
        // The count badge at the upper right.
        canvas.oval(l + buttonSize - half, t - half, l + buttonSize + half, t + half,
            color(BADGE_ORANGE, quantize), color(BACKGROUND, quantize), stroke)
        val count = if (state.undoCount > 99) "99+" else state.undoCount.toString()
        val cy = centerY(ScreenFont.CLEAR_SANS, badgeSize, count)
        canvas.text(count, (l + buttonSize).toFloat(), t.toFloat() - cy, ScreenFont.CLEAR_SANS, badgeSize,
            color(BACKGROUND, quantize), TextAlign.CENTER)
    }

    /** The star button (there is no share button). */
    private fun drawStarButton(canvas: ScreenCanvas, state: ScreenState, touch: PlayTouch?, quantize: Boolean) {
        val rect = starRect
        val pressed = touch?.starPressed ?: true
        drawable(canvas, rect.left, rect.top, rect.right, rect.bottom, color(if (pressed) PANEL_PRESSED else PANEL, quantize))
        val label = starLabel(state.starred)
        val cy = centerY(ScreenFont.AWESOME, smallSize, label)
        canvas.text(label, (rect.left + rect.width / 2).toFloat(), (rect.top + buttonSize / 2).toFloat() - cy, ScreenFont.AWESOME,
            smallSize, color(TEXT_WHITE, quantize), TextAlign.CENTER)
    }

    /**
     * The win or game-over overlay, the size of the board frame, drawn over
     * it at the fade alpha. Its rectangle is drawn at alpha 127, its text opaque.
     */
    private fun drawResultOverlay(canvas: ScreenCanvas, state: ScreenState, alpha: Int) {
        val won = state.awaitingWinChoice
        if (!won && !state.gameOver) return
        val w = layout.frameRight - layout.frameLeft
        val h = layout.frameBottom - layout.frameTop
        val cx = (layout.frameLeft + w / 2).toFloat()
        val base = layout.frameTop + h / 2 - a(titleSize)
        // The bitmap is the frame's size, so text wider than the board is cut at its edges.
        canvas.beginLayer(alpha, layout.frameLeft, layout.frameTop, layout.frameRight, layout.frameBottom)
        val fill = if (won) LIGHT_UP else FADE
        drawable(canvas, layout.frameLeft, layout.frameTop, layout.frameRight, layout.frameBottom, (fill and 0xFFFFFF) or (127 shl 24))
        if (won) {
            canvas.text(YOU_WIN, cx, base.toFloat(), ScreenFont.CLEAR_SANS, titleSize, TEXT_WHITE, TextAlign.CENTER)
            val second = if (state.targetActive) TAP_TO_CONTINUE else FOR_NOW
            canvas.text(second, cx, (base + q * 2 - a(smallSize) * 2).toFloat(), ScreenFont.CLEAR_SANS, smallSize, TEXT_WHITE,
                TextAlign.CENTER)
        } else {
            canvas.text(GAME_OVER, cx, base.toFloat(), ScreenFont.CLEAR_SANS, titleSize, TEXT_BLACK, TextAlign.CENTER)
        }
        canvas.endLayer()
    }

    // ---------------------------------------------------------------------------------------
    // Restart prompt (scaled with the layout)
    // ---------------------------------------------------------------------------------------

    private val promptMainSize = 73f * scale
    private val promptChoiceSize = 54f * scale

    /** TextView height with font padding: `ceil(bottom) - floor(top)` of ClearSans' bounding box. */
    private fun lineTop(size: Float): Int = kotlin.math.floor(-CLEAR_SANS_Y_MAX * size).toInt()
    private fun lineBottom(size: Float): Int = kotlin.math.ceil(-CLEAR_SANS_Y_MIN * size).toInt()

    private fun textViewWidth(size: Float, text: String): Int =
        kotlin.math.ceil(measurer.measure(ScreenFont.CLEAR_SANS, size, text).toDouble()).toInt()

    /** Bounds of the prompt's "Yes" and "No" texts, which take the taps while it is up. */
    fun promptYesRect(): PixelRect = promptLayout().yes
    fun promptNoRect(): PixelRect = promptLayout().no

    private class PromptLayout(val main: PixelRect, val yes: PixelRect, val no: PixelRect)

    private fun promptLayout(): PromptLayout {
        val mainW = textViewWidth(promptMainSize, RESTART)
        val mainH = lineBottom(promptMainSize) - lineTop(promptMainSize)
        val yesW = textViewWidth(promptChoiceSize, YES)
        val noW = textViewWidth(promptChoiceSize, NO)
        val choiceH = lineBottom(promptChoiceSize) - lineTop(promptChoiceSize)
        val gap = BoardGeometry.roundHalfUp(50f * scale)
        val rowW = yesW + gap + noW
        val boxW = max(mainW, rowW)
        val boxH = mainH + PROMPT_ROW_MARGIN + choiceH
        val bottom = viewHeight - BoardGeometry.roundHalfUp(300f * scale) - BoardGeometry.roundHalfUp(30f * scale)
        val top = bottom - boxH
        val left = (viewWidth - boxW) / 2
        val mainLeft = left + (boxW - mainW) / 2
        val rowLeft = left + (boxW - rowW) / 2
        val rowTop = top + mainH + PROMPT_ROW_MARGIN
        return PromptLayout(
            PixelRect(mainLeft, top, mainLeft + mainW, top + mainH),
            PixelRect(rowLeft, rowTop, rowLeft + yesW, rowTop + choiceH),
            PixelRect(rowLeft + yesW + gap, rowTop, rowLeft + yesW + gap + noW, rowTop + choiceH),
        )
    }

    private fun drawRestartPrompt(canvas: ScreenCanvas) {
        canvas.roundRect(0, 0, viewWidth, viewHeight, 0f, PROMPT_BACKGROUND)
        val p = promptLayout()
        canvas.text(RESTART, p.main.left.toFloat(), (p.main.top - lineTop(promptMainSize)).toFloat(), ScreenFont.CLEAR_SANS,
            promptMainSize, TEXT_BLACK, TextAlign.LEFT)
        canvas.text(YES, p.yes.left.toFloat(), (p.yes.top - lineTop(promptChoiceSize)).toFloat(), ScreenFont.CLEAR_SANS,
            promptChoiceSize, TEXT_BLACK, TextAlign.LEFT)
        canvas.text(NO, p.no.left.toFloat(), (p.no.top - lineTop(promptChoiceSize)).toFloat(), ScreenFont.CLEAR_SANS,
            promptChoiceSize, TEXT_BLACK, TextAlign.LEFT)
    }

    /**
     * Lowest and highest pixel rows the screen draws on (title glyph top to the Leaderboard row
     * bottom), for a platform that must check the layout fits its view.
     */
    fun contentTop(): Int = panelTop - a(titleSize) * 2 - (titleSize * 0.76f).toInt()
    fun contentBottom(): Int = uiBottom - textShiftY + q + buttonSize

    companion object {
        const val HIGH_SCORE = "HIGH SCORE"
        const val SCORE = "SCORE"
        const val YOU_WIN = "You Win!"
        const val GAME_OVER = "Game Over!"
        const val TAP_TO_CONTINUE = "Tap to Continue"
        const val FOR_NOW = "For now…"
        const val RESTART = "Restart?"
        const val YES = "Yes"
        const val NO = "No"
        const val ICON_REFRESH = ""
        const val ICON_UNDO = ""
        const val LEADERBOARD = " Leaderboard"
        const val SETTINGS = " Settings"

        fun starLabel(starred: Boolean): String = if (starred) "" else ""

        // Palette.
        const val BACKGROUND: Int = 0xFFFAF8EF.toInt() // background
        const val TEXT_BLACK: Int = 0xFF776E65.toInt() // text_black
        const val TEXT_WHITE: Int = 0xFFF9F6F2.toInt() // text_white
        const val TEXT_LIGHT_WHITE: Int = 0xFFEDEDED.toInt() // text_light_white
        const val PANEL: Int = 0xFFBBADA0.toInt() // background_rectangle
        const val PANEL_PRESSED: Int = 0xFFD5D1CD.toInt() // background_rectangle_pressed
        const val LIGHT_UP: Int = 0xFFEDCF72.toInt() // light_up_rectangle
        const val FADE: Int = 0xFFD6CDC4.toInt() // fade_rectangle
        const val EMPTY_CELL: Int = 0xFFD6CDC4.toInt() // cell_rectangle
        const val BADGE_ORANGE: Int = 0xFFF59563.toInt() // icon_undo_count (orange_2)
        const val PROMPT_BACKGROUND: Int = 0xD1D6CDC4.toInt() // restart_panel_bk_color

        const val PANEL_RADIUS_DP = 7f // background_rectangle_radius
        const val CELL_RADIUS_DP = 4f // cell_rectangle_radius
        const val BADGE_STROKE_DP = 2f // undo_count_rect_stroke_width

        /** The prompt's Yes/No row top margin: 2 px, not scaled with the layout. */
        private const val PROMPT_ROW_MARGIN = 2

        // ClearSans Bold: hhea ascent 2206, descent -563, head yMax 2206, yMin -629, 2048 units.
        private const val CLEAR_SANS_ASCENT = -2206.0 / 2048.0
        private const val CLEAR_SANS_DESCENT = 563.0 / 2048.0
        private const val CLEAR_SANS_Y_MAX = 2206.0 / 2048.0
        private const val CLEAR_SANS_Y_MIN = -629.0 / 2048.0

        /**
         * A colour as it shows after a trip through an RGB_565 bitmap: each channel rounded to 5 or 6
         * bits and expanded back (the background, frame and cells).
         */
        fun rgb565(argb: Int): Int {
            fun ch(v: Int, max: Int): Int {
                val q = (v * max + 127) / 255
                return (q * 255 + max / 2) / max
            }
            val r = ch((argb shr 16) and 0xFF, 31)
            val g = ch((argb shr 8) and 0xFF, 63)
            val b = ch(argb and 0xFF, 31)
            return (argb and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
        }
    }
}
