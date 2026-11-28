package game2048

import kotlin.math.max

/*
 * The board animation: the record list, the frame clock and the tile drawing pass, shared by every
 * platform and every mode.
 *
 * - [AnimationRecord] and [AnimationGrid]: the records.
 * - [BoardAnimator.onSwipe], [BoardAnimator.onRestart], [BoardAnimator.clear]: when records are added
 *   or cleared.
 * - [BoardAnimator.beginFrame], [BoardAnimator.drawTiles], [BoardAnimator.endFrame]: the frame clock
 *   and the tile pass.
 *
 * The animation state is not a function of time: each record carries its own elapsed time, advanced
 * by the wall-clock delta between frames AFTER the frame is drawn. The first frame after a move
 * therefore always draws elapsed 0, and every frame shows the time of the previous frame.
 */

/** Record types. */
object AnimationType {
    /** Slide from a source cell, 100 ms. */
    const val SLIDE: Int = 0

    /** Merge grow. */
    const val MERGE: Int = 1

    /** Spawn scale-in on a cell. */
    const val SPAWN: Int = -1

    /**
     * The win/loss record on the global list (500 ms after a 200 ms delay). It is type 0 like a slide;
     * on the global list it drives the overlay fade ([BoardAnimator.overlayAlpha]).
     */
    const val OVERLAY_FADE: Int = 0

    /**
     * Negative Positive deletion records. They carry the tile value they draw,
     * since the deleted pair is no longer on the board, and they draw even in an empty cell:
     * the stationary partner holds still during the slide, the moving tile slides onto it, and then
     * shrinks away over the merge-grow window.
     */
    const val DELETE_HOLD: Int = 2
    const val DELETE_SLIDE: Int = 3
    const val DELETE_SHRINK: Int = 4

    fun isDeletion(type: Int): Boolean = type == DELETE_HOLD || type == DELETE_SLIDE || type == DELETE_SHRINK

    const val SLIDE_DURATION_NS: Long = 100_000_000L
    const val SLIDE_DELAY_NS: Long = 0L
    const val MERGE_DURATION_NS: Long = 100_000_000L
    const val MERGE_DELAY_NS: Long = 100_000_000L
    const val SPAWN_DURATION_NS: Long = 100_000_000L
    const val SPAWN_DELAY_NS: Long = 100_000_000L
    const val KEEP_ALIVE_DURATION_NS: Long = 500_000_000L
    const val KEEP_ALIVE_DELAY_NS: Long = 200_000_000L
}

/**
 * One animation record. [x] and [y] are the grid coordinates (x is the screen column, y the screen
 * row); (-1, -1) is the global list. Identity equality (removal uses it).
 */
class AnimationRecord internal constructor(
    val x: Int,
    val y: Int,
    val type: Int,
    val durationNs: Long,
    val delayNs: Long,
    /** The slide source {x, y}, or null. */
    val source: IntArray?,
    /** The tile value the record draws (a slide's own tile or a deleted tile); 0 draws the cell's value. */
    val value: Int = 0,
) {
    /** Elapsed nanoseconds, advanced by [AnimationGrid.advance]. */
    var elapsedNs: Long = 0L
        private set

    /** `duration + delay < elapsed`. */
    fun isExpired(): Boolean = durationNs + delayNs < elapsedNs

    /** `max(0, (elapsed - delay) / duration)`, double, no upper clamp. */
    fun progress(): Double = max(0.0, ((elapsedNs - delayNs).toDouble() * 1.0) / durationNs.toDouble())

    /** `elapsed >= delay`. */
    fun isStarted(): Boolean = elapsedNs >= delayNs

    /** `i(J)`. */
    internal fun advance(dtNs: Long) {
        elapsedNs += dtNs
    }
}

/** A global list, one list per cell, a count and a sticky flag. */
class AnimationGrid(val columns: Int, val rows: Int) {
    /** The global list (records added at (-1, -1)). */
    val global: MutableList<AnimationRecord> = ArrayList()
    private val cells: Array<Array<ArrayList<AnimationRecord>>> = Array(columns) { Array(rows) { ArrayList() } }

    /** Live record count. */
    var count: Int = 0
        private set

    /** Set while records exist, so [isActive] reports one extra true after the last expires. */
    private var sticky = false

    /** Clear every list and the count (the sticky flag is left alone). */
    fun clear() {
        for (column in cells) for (list in column) list.clear()
        global.clear()
        count = 0
    }

    /** `c(II)`: the record list of cell ([x], [y]). */
    fun cell(x: Int, y: Int): List<AnimationRecord> = cells[x][y]

    /** True while records exist, and once more after they are gone. Each call consumes the flag. */
    fun isActive(): Boolean {
        if (count != 0) {
            sticky = true
            return true
        }
        if (sticky) {
            sticky = false
            return true
        }
        return false
    }

    /** `e(IIIJJ[I)`: append a record to cell ([x], [y]) or, for (-1, -1), to the global list. */
    fun add(x: Int, y: Int, type: Int, durationNs: Long, delayNs: Long, source: IntArray?, value: Int = 0) {
        val record = AnimationRecord(x, y, type, durationNs, delayNs, source, value)
        if (x == -1 && y == -1) global.add(record) else cells[x][y].add(record)
        count++
    }

    /**
     * `f(J)`: add [dtNs] to every record (global list, then cells x-major), collect the expired ones,
     * then remove them.
     */
    fun advance(dtNs: Long) {
        val expired = ArrayList<AnimationRecord>()
        for (record in global) {
            record.advance(dtNs)
            if (record.isExpired()) {
                expired.add(record)
                count--
            }
        }
        for (column in cells) for (list in column) for (record in list) {
            record.advance(dtNs)
            if (record.isExpired()) {
                expired.add(record)
                count--
            }
        }
        for (record in expired) {
            if (record.x == -1 && record.y == -1) global.remove(record) else cells[record.x][record.y].remove(record)
        }
    }
}

/**
 * The board animation state and drawing pass for one board, shared by every platform.
 *
 * Platform contract:
 * 1. Every direction the input fires: call the engine's `move`, then [onSwipe] with the result and
 *    the clock (`System.nanoTime()` or equivalent) read after the move. Then request a frame.
 * 2. New game opened from setup, resume, load and undo: [clear], then request a frame.
 * 3. Each frame: [beginFrame] (before drawing the panels), [drawTiles], then [endFrame] with the clock
 *    read after drawing. Request another frame while [endFrame] returns true.
 */
class BoardAnimator(val columns: Int, val rows: Int) {
    val grid: AnimationGrid = AnimationGrid(columns, rows)

    /** Clock value of the last move or frame, in nanoseconds. */
    var clockNs: Long = 0L
        private set

    /** Clear every record: restore on screen start, undo, a new game. */
    fun clear() {
        grid.clear()
    }

    /**
     * One fired direction. [result] is the engine's result; [gateOpen] is whether input was accepted
     * before the move (false while the win prompt is pending or the game is over). [nowNs] is read
     * after the move.
     *
     * The records are cleared first, always. A rejected move (gate closed) returns without touching the
     * clock. Otherwise the records of the move are added in move order and the clock is reset.
     */
    fun onSwipe(result: MoveResult, gateOpen: Boolean, nowNs: Long) {
        grid.clear()
        if (!gateOpen) return
        // Slide and merge records, in the classic loop's order: every visited tile gets a slide, a tile
        // that stays put a zero-length one, also when nothing moves. animateResolvedMove (Blackjack
        // with merges) adds slides only for tiles that move.
        for (motion in result.motions) {
            val destX = motion.destinationCell / rows
            val destY = motion.destinationCell % rows
            if (motion.deleted) {
                val source = intArrayOf(motion.sourceCell / rows, motion.sourceCell % rows)
                grid.add(destX, destY, AnimationType.DELETE_HOLD, AnimationType.SLIDE_DURATION_NS, 0L, null, motion.deletedPartner)
                grid.add(destX, destY, AnimationType.DELETE_SLIDE, AnimationType.SLIDE_DURATION_NS, 0L, source, motion.deletedValue)
                grid.add(
                    destX, destY, AnimationType.DELETE_SHRINK, AnimationType.MERGE_DURATION_NS,
                    AnimationType.MERGE_DELAY_NS, null, motion.deletedValue,
                )
                continue
            }
            if (motion.sourceCell != motion.destinationCell || !result.motionsReplaced) {
                val source = intArrayOf(motion.sourceCell / rows, motion.sourceCell % rows)
                grid.add(
                    destX, destY, AnimationType.SLIDE, AnimationType.SLIDE_DURATION_NS, AnimationType.SLIDE_DELAY_NS,
                    source, motion.tileValue,
                )
            }
            if (motion.merged) {
                grid.add(destX, destY, AnimationType.MERGE, AnimationType.MERGE_DURATION_NS, AnimationType.MERGE_DELAY_NS, null)
            }
        }
        if (result.moved) {
            // The win keep-alive is added inside the loop. animateResolvedMove (Blackjack with merges) clears
            // the records after the loop, which drops that keep-alive.
            if (result.reachedTarget && !result.motionsReplaced) addKeepAlive()
            // One spawn record per placed tile, after the loop and the grid effects.
            for (spawn in result.spawnedTiles) {
                // The engine's (row, column) is the record grid's (x, y).
                grid.add(spawn.row, spawn.column, AnimationType.SPAWN, AnimationType.SPAWN_DURATION_NS, AnimationType.SPAWN_DELAY_NS, null)
            }
            // No legal move: game over, with the overlay keep-alive.
            if (result.gameOver) addKeepAlive()
        }
        // The clock origin is the end of the move.
        clockNs = nowNs
    }

    /**
     * New game on the running game (new-game button): a fresh record grid, one spawn record per
     * opening tile ([GameController.restart]), then the clock reset.
     */
    fun onRestart(openingTiles: List<SpawnedTile>, nowNs: Long) {
        grid.clear()
        for (tile in openingTiles) {
            grid.add(tile.row, tile.column, AnimationType.SPAWN, AnimationType.SPAWN_DURATION_NS, AnimationType.SPAWN_DELAY_NS, null)
        }
        clockNs = nowNs
    }

    /** Resets the clock origin without an engine move (tests). */
    internal fun setClock(nowNs: Long) {
        clockNs = nowNs
    }

    private fun addKeepAlive() {
        grid.add(-1, -1, AnimationType.OVERLAY_FADE, AnimationType.KEEP_ALIVE_DURATION_NS, AnimationType.KEEP_ALIVE_DELAY_NS, null)
    }

    /**
     * Start of a frame: the flag for the new-game button drawable, `!inputOpen && !grid.isActive()`.
     * While input is open [AnimationGrid.isActive] is not called here.
     */
    fun beginFrame(inputOpen: Boolean): Boolean = !inputOpen && !grid.isActive()

    /**
     * Every tile drawn this frame, in order. [board] is the engine board
     * (`index = x * rows + y`, value 0 = empty). [layout] supplies the cell bounds. [draw] gets the
     * value and the integer bounds (left, top, right, bottom) of each drawn tile.
     *
     * Rules:
     * - Cells are visited x-major, and only cells holding a tile are visited, so records in an empty
     *   cell are not drawn.
     * - A slide shows its own tile's value; other records show the cell's current value. Once a merge
     *   grow has started in a cell, its slides are hidden so only the result shows.
     * - Records are walked from the last added to the first. A record not yet started draws nothing.
     * - The static tile is drawn last, unless a record in the cell has started or a spawn record exists.
     */
    fun drawTiles(board: IntArray, layout: BoardLayout, draw: (value: Int, left: Int, top: Int, right: Int, bottom: Int) -> Unit) {
        require(board.size == columns * rows) { "Board size ${board.size} does not match $columns x $rows" }
        val h = layout.metrics.cellSize
        val g = layout.metrics.gap
        val pitch = h + g
        val halfH = f32((h / 2).toDouble())
        for (x in 0 until columns) {
            for (y in 0 until rows) {
                val left = layout.frameLeft + g + pitch * x
                val right = left + h
                val top = layout.frameTop + g + pitch * y
                val bottom = top + h
                val value = board[x * rows + y]
                val records = grid.cell(x, y)
                // Deleted pairs first, under whatever tile now occupies the cell.
                for (record in records) {
                    if (!AnimationType.isDeletion(record.type) || !record.isStarted() || record.isExpired()) continue
                    when (record.type) {
                        AnimationType.DELETE_HOLD -> draw(record.value, left, top, right, bottom)
                        AnimationType.DELETE_SLIDE -> {
                            val p = record.progress().coerceAtMost(1.0)
                            val source = record.source!!
                            val dx = (((x - source[0]) * pitch).toDouble() * (p - 1.0)).toInt()
                            val dy = (((y - source[1]) * pitch).toDouble() * (p - 1.0)).toInt()
                            draw(record.value, left + dx, top + dy, right + dx, bottom + dy)
                        }
                        AnimationType.DELETE_SHRINK -> {
                            val p = record.progress().coerceIn(0.0, 1.0)
                            val inset = halfH * (p * p)
                            if (inset < halfH) {
                                draw(
                                    record.value,
                                    (left + inset).toInt(),
                                    (top + inset).toInt(),
                                    (right - inset).toInt(),
                                    (bottom - inset).toInt(),
                                )
                            }
                        }
                    }
                }
                if (value == 0) continue
                // Slides carry their own tile value; once the merge grow has started the result replaces them.
                val mergeStarted = records.any { it.type == AnimationType.MERGE && it.isStarted() }
                var suppressBase = false
                for (i in records.indices.reversed()) {
                    val record = records[i]
                    if (AnimationType.isDeletion(record.type)) continue
                    if (record.type == AnimationType.SPAWN) suppressBase = true
                    if (!record.isStarted()) continue
                    when (record.type) {
                        AnimationType.SPAWN -> {
                            val p = f32(record.progress())
                            val inset = f32(halfH * f32(1.0 - p))
                            draw(
                                value,
                                f32(left.toDouble() + inset).toInt(),
                                f32(top.toDouble() + inset).toInt(),
                                f32(right.toDouble() - inset).toInt(),
                                f32(bottom.toDouble() - inset).toInt(),
                            )
                        }
                        AnimationType.MERGE -> {
                            val p = record.progress()
                            val scale = f32((0.375 * p + 1.0) + ((-0.5 * p) * p) / 2.0)
                            val inset = f32(halfH * f32(1.0 - scale))
                            draw(
                                value,
                                f32(left.toDouble() + inset).toInt(),
                                f32(top.toDouble() + inset).toInt(),
                                f32(right.toDouble() - inset).toInt(),
                                f32(bottom.toDouble() - inset).toInt(),
                            )
                        }
                        AnimationType.SLIDE -> {
                            val p = record.progress()
                            val source = record.source!!
                            val dx = (((x - source[0]) * pitch).toDouble() * (p - 1.0) * 1.0).toInt()
                            val dy = (((y - source[1]) * pitch).toDouble() * (p - 1.0) * 1.0).toInt()
                            if (record.value == 0) {
                                draw(value, left + dx, top + dy, right + dx, bottom + dy)
                            } else if (!mergeStarted) {
                                draw(record.value, left + dx, top + dy, right + dx, bottom + dy)
                            }
                        }
                        else -> Unit
                    }
                    suppressBase = true
                }
                if (!suppressBase) draw(value, left, top, right, bottom)
            }
        }
    }

    /**
     * Alpha of the win or game-over overlay this frame, `(int)(255 * p)` with `p` the
     * progress of the last type-0 record on the global list, or 255 when there is none. After the
     * winning or losing move the overlay is invisible for 200 ms, then fades in over 500 ms. Call it
     * between [drawTiles] and [endFrame], only while the overlay is shown (input closed).
     */
    fun overlayAlpha(): Int {
        var p = 1.0
        for (record in grid.global) if (record.type == AnimationType.OVERLAY_FADE) p = record.progress()
        return (p * 255.0).toInt()
    }

    /**
     * End of a frame: while records are active, advance them and ask for another frame. Returns true when the platform must draw
     * another frame. [nowNs] is read after drawing; the records advance by `nowNs - clockNs`.
     */
    fun endFrame(nowNs: Long): Boolean {
        if (!grid.isActive()) return false
        grid.advance(nowNs - clockNs)
        clockNs = nowNs
        return true
    }
}

/**
 * A `(float)` cast of a double: round to the nearest float32 (ties to even). On Kotlin/JS a `Float` is a
 * plain double, so the rounding goes through the float's bit pattern, which is exact on every target.
 */
internal fun f32(value: Double): Double = Float.fromBits(value.toFloat().toBits()).toDouble()
