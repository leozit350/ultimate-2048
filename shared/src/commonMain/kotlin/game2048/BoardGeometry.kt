package game2048

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Integer pixel rectangle, edges truncated toward zero (left, top, right, bottom). */
data class PixelRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/** Cell size and gap in pixels for one visual mode at one layout scale. */
data class CellMetrics(
    /** Cell (tile) edge in pixels, `h` in the formulas. */
    val cellSize: Int,
    /** Gap between cells in pixels, `g` in the formulas. */
    val gap: Int,
)

/**
 * Screen-scale and cell geometry of the board: the layout scale, the base cell table and its
 * rounding, the board origin and the tile corner radius.
 *
 * Note: the layout scale `j` is NOT multiplied by density. Density only enters the corner radius.
 */
object BoardGeometry {
    /** Design resolution (480 x 800). */
    const val DESIGN_SHORT_PX: Float = 480f
    const val DESIGN_LONG_PX: Float = 800f

    /** Tile corner radius in dp. */
    const val TILE_CORNER_RADIUS_DP: Float = 4f

    /**
     * Layout scale `j = min(shortPx / 480, longPx / 800)` with `short = min(w, h)` and
     * `long = max(w, h)` of the screen, in Float arithmetic.
     */
    fun layoutScale(screenWidthPx: Int, screenHeightPx: Int): Float {
        require(screenWidthPx > 0 && screenHeightPx > 0) { "Screen dimensions must be positive" }
        val shortPx = min(screenWidthPx, screenHeightPx).toFloat()
        val longPx = max(screenWidthPx, screenHeightPx).toFloat()
        return min(shortPx / DESIGN_SHORT_PX, longPx / DESIGN_LONG_PX)
    }

    /**
     * Unscaled base `(h, g)` for a visual mode (3, 4, 5, 6 or 8). Visual modes are the values from
     * [BoardDimensions.visualMode].
     */
    fun baseCellAndGap(visualMode: Int): Pair<Int, Int> = when (visualMode) {
        3 -> 129 to 11
        4 -> 97 to 9
        5 -> 77 to 8
        6 -> 64 to 7
        8 -> 48 to 6
        else -> throw IllegalArgumentException("No base table for visual mode $visualMode")
    }

    /**
     * Visual mode for a mode id. Delegates to [BoardDimensions.visualMode] so the rule lives in one
     * place.
     */
    fun visualModeFor(modeId: Int): Int = BoardDimensions.visualMode(modeId)

    /**
     * `h = round(h_base * j)` and `g = round(g_base * j)`, where `round` is round half up, i.e.
     * `floor(x + 0.5)`.
     */
    fun cellMetrics(visualMode: Int, scale: Float): CellMetrics {
        val (baseCell, baseGap) = baseCellAndGap(visualMode)
        return CellMetrics(
            cellSize = roundHalfUp(baseCell.toFloat() * scale),
            gap = roundHalfUp(baseGap.toFloat() * scale),
        )
    }

    /**
     * Tile corner radius in pixels: `min(4 dp * density, min(w, h) / 2)`. Density, not the layout
     * scale, is used.
     */
    fun tileCornerRadiusPx(density: Float, tileWidthPx: Int, tileHeightPx: Int): Float {
        require(density > 0f) { "Density must be positive" }
        return min(TILE_CORNER_RADIUS_DP * density, min(tileWidthPx, tileHeightPx) / 2f)
    }

    /** Round half up: `floor(x + 0.5)`, evaluated in double so the +0.5 is exact. */
    internal fun roundHalfUp(x: Float): Int = floor(x.toDouble() + 0.5).toInt()

    /**
     * Vertical centre of the framed board in a view of [viewWidthPx] x [viewHeightPx]:
     * `Y0 = H/2 + min(W/5, H/7)/2`, with integer division. The second term moves the board down by
     * 108 px on a 1080 x 2201 view. The view is the whole window content area (below the status
     * bar, above the navigation bar), and the panels do not enter the formula: they are drawn
     * relative to the board.
     */
    fun boardCentreY(viewWidthPx: Int, viewHeightPx: Int): Int =
        viewHeightPx / 2 + min(viewWidthPx / 5, viewHeightPx / 7) / 2
}

/**
 * Board origin and cell rectangles inside the view.
 *
 * `viewWidthPx` and `viewHeightPx` are the board VIEW size (`onSizeChanged` arguments), not the
 * screen. `columns` is the horizontal cell count, `rows` the vertical count.
 *
 * Cell index is the engine's index, which is transposed relative to the screen (x horizontal):
 * `index = column * rows + row`, so `column = index / rows` and
 * `row = index % rows`. The engine's own `index = row * columns + column` uses the engine's row as
 * the screen column; see the `GameController` KDoc.
 */
class BoardLayout(
    val viewWidthPx: Int,
    val viewHeightPx: Int,
    val columns: Int,
    val rows: Int,
    val metrics: CellMetrics,
    /**
     * Vertical centre `Y0` of the framed board in view pixels. The default is the standard value for a
     * view of [viewWidthPx] x [viewHeightPx] ([BoardGeometry.boardCentreY]).
     */
    val centreYPx: Int = BoardGeometry.boardCentreY(viewWidthPx, viewHeightPx),
) {
    init {
        require(columns > 0 && rows > 0) { "Board must have at least one row and column" }
    }

    /** Cell pitch `P = h + g`. */
    val pitch: Int = metrics.cellSize + metrics.gap

    /**
     * `m = trunc(W/2 - P*c/2 - g/2)` (truncation toward zero). `W` and `g` are halved with integer
     * division, and `P*c/2` in double.
     */
    val frameLeft: Int = (viewWidthPx / 2 - pitch * columns / 2.0 - metrics.gap / 2).toInt()

    /** `n = trunc(Y0 - P*d/2 - g/2)` with `Y0` = [centreYPx]. */
    val frameTop: Int = (centreYPx - pitch * rows / 2.0 - metrics.gap / 2).toInt()

    /** `o = trunc(W/2 + P*c/2 + g/2)`. */
    val frameRight: Int = (viewWidthPx / 2 + pitch * columns / 2.0 + metrics.gap / 2).toInt()

    /** `p = trunc(Y0 + P*d/2 + g/2)`. */
    val frameBottom: Int = (centreYPx + pitch * rows / 2.0 + metrics.gap / 2).toInt()

    /** Left edge of column [column]: `m + g + P * x` (int arithmetic). */
    fun cellLeft(column: Int): Int = frameLeft + metrics.gap + pitch * column

    /** Top edge of row [row]: `n + g + P * y`. */
    fun cellTop(row: Int): Int = frameTop + metrics.gap + pitch * row

    /** Screen column of engine [index] (the engine's row, see the class KDoc). */
    fun columnOf(index: Int): Int = index / rows

    /** Screen row of engine [index] (the engine's column). */
    fun rowOf(index: Int): Int = index % rows

    /** Engine index of the cell at screen [column] and [row]: `column * rows + row`. */
    fun indexAt(column: Int, row: Int): Int = column * rows + row

    /** Rectangle of the cell at engine [index] (see the class KDoc for the screen mapping). */
    fun cellRect(index: Int): PixelRect {
        require(index in 0 until rows * columns) { "Cell index $index is outside the board" }
        val left = cellLeft(columnOf(index))
        val top = cellTop(rowOf(index))
        return PixelRect(left, top, left + metrics.cellSize, top + metrics.cellSize)
    }
}
