package game2048

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Tests for [BoardAnimator]: the record grid, the frame clock and the tile pass. Every expected
 * value is worked out by hand from the animation rules, not taken from the code under test.
 *
 * Layout used below: a 2 x 2 board in a 200 x 200 view, 50 px cells and 10 px gaps. Pitch 60, frame
 * left/top 35, so cell x=0 is at 45 and x=1 at 105 (same for y). Engine index = x * rows + y.
 */
class BoardAnimatorTest {
    private val layout = BoardLayout(200, 200, 2, 2, CellMetrics(cellSize = 50, gap = 10), centreYPx = 100)

    private data class Drawn(val value: Int, val left: Int, val top: Int, val right: Int, val bottom: Int)

    private fun BoardAnimator.frame(board: IntArray, layout: BoardLayout = this@BoardAnimatorTest.layout): List<Drawn> {
        val out = ArrayList<Drawn>()
        drawTiles(board, layout) { v, l, t, r, b -> out.add(Drawn(v, l, t, r, b)) }
        return out
    }

    private fun moved(
        motions: List<TileMotion> = emptyList(),
        spawns: List<SpawnedTile> = emptyList(),
        reachedTarget: Boolean = false,
        gameOver: Boolean = false,
        motionsReplaced: Boolean = false,
    ) = MoveResult(
        moved = true, scoreGained = 0L, spawnedTiles = spawns, reachedTarget = reachedTarget,
        gameOver = gameOver, highScorePersistRequested = false, motions = motions, motionsReplaced = motionsReplaced,
    )

    private val blocked = MoveResult(
        moved = false, scoreGained = 0L, spawnedTiles = emptyList(), reachedTarget = false,
        gameOver = false, highScorePersistRequested = false,
    )

    private val t0 = 5_000_000_000L
    private val vsync = 16_666_667L

    @Test
    fun first_frame_after_a_move_draws_elapsed_zero_and_each_frame_shows_the_previous_frame_time() {
        val a = BoardAnimator(2, 2)
        val after = intArrayOf(2, 0, 0, 0)
        // Tile slides left from x=1 to x=0 (engine cell 2 -> 0).
        a.onSwipe(moved(listOf(TileMotion(2, 0, merged = false))), gateOpen = true, nowNs = t0)

        // Frame 0, drawn whenever it comes: elapsed 0, p = 0, offset (0 - 1) * 60 * (0 - 1) = 60.
        assertEquals(listOf(Drawn(2, 105, 45, 155, 95)), a.frame(after))
        assertTrue(a.endFrame(t0 + vsync))

        // Frame 1 shows elapsed 16_666_667 (frame 0's clock), p = 0.16666667:
        // -60 * (p - 1) = 49.9999998, truncated to 49.
        assertEquals(listOf(Drawn(2, 94, 45, 144, 95)), a.frame(after))
        assertTrue(a.endFrame(t0 + 2 * vsync))
    }

    @Test
    fun merge_slide_copy_shows_the_merged_value_and_the_partner_is_not_drawn() {
        val a = BoardAnimator(2, 2)
        // [2 at x=0, 2 at x=1] swiped left: the tile from x=1 merges into x=0, the board holds a 4.
        val after = intArrayOf(4, 0, 0, 0)
        a.onSwipe(moved(listOf(TileMotion(2, 0, merged = true))), gateOpen = true, nowNs = t0)

        // Cell (0,0) holds [slide, merge]. Reversed: the merge has not started (delay 100 ms), the
        // slide has. A slide without its own value shows the cell's current value 4. A started
        // record suppresses the static tile, so the stationary 2 is not drawn.
        assertEquals(listOf(Drawn(4, 105, 45, 155, 95)), a.frame(after))

        // Advance to 150 ms in one step: the slide expires (150 > 100) and is removed.
        assertTrue(a.endFrame(t0 + 150_000_000L))
        // Merge p = 0.5: s = (0.375 * 0.5 + 1) + (-0.5 * 0.5 * 0.5) / 2 = 1.125.
        // inset = 25f * (1f - 1.125f) = -3.125: left 41.875 -> 41, right 98.125 -> 98.
        assertEquals(listOf(Drawn(4, 41, 41, 98, 98)), a.frame(after))
    }

    @Test
    fun spawn_hides_its_cell_until_it_starts_then_grows_centred_then_the_static_tile_returns() {
        val a = BoardAnimator(2, 2)
        val after = intArrayOf(0, 0, 0, 2)
        // Engine SpawnedTile(row, column) is the record grid's (x, y): cell (1, 1) at 105..155.
        a.onSwipe(moved(spawns = listOf(SpawnedTile(row = 1, column = 1, value = 2))), gateOpen = true, nowNs = t0)

        assertEquals(emptyList(), a.frame(after), "spawn record before its delay: nothing drawn")
        assertTrue(a.endFrame(t0 + 150_000_000L))
        // p = 0.5: inset = 25f * 0.5f = 12.5: 117.5 -> 117, 142.5 -> 142.
        assertEquals(listOf(Drawn(2, 117, 117, 142, 142)), a.frame(after))
        assertTrue(a.endFrame(t0 + 250_000_000L))
        assertEquals(listOf(Drawn(2, 105, 105, 155, 155)), a.frame(after))
    }

    @Test
    fun spawn_bounds_use_float_arithmetic_on_the_half_cell() {
        val a = BoardAnimator(2, 2)
        val after = intArrayOf(2, 0, 0, 0)
        a.onSwipe(moved(spawns = listOf(SpawnedTile(row = 0, column = 0, value = 2))), gateOpen = true, nowNs = t0)
        a.frame(after)
        // Elapsed 133_333_333: p = 0.33333333 (double), (float) p = 0.33333334f.
        // 1f - p = 0.6666666f; 25f * 0.6666666f = 16.666666f; left = (int)(45f + 16.666666f) = 61,
        // right = (int)(95f - 16.666666f) = (int) 78.333336f = 78.
        assertTrue(a.endFrame(t0 + 133_333_333L))
        assertEquals(listOf(Drawn(2, 61, 61, 78, 78)), a.frame(after))
    }

    @Test
    fun cells_are_drawn_column_major_and_records_last_added_first() {
        // Column-major: board [x0y0=0, x0y1=2, x1y0=4, x1y1=0] draws (0,1) before (1,0).
        val a = BoardAnimator(2, 2)
        assertEquals(listOf(2, 4), a.frame(intArrayOf(0, 2, 4, 0)).map { it.value })

        // Three cells in one row: two slides into x=0 (the second merges). Cell list [slide from 1,
        // slide from 2, merge]; walked backwards, the copy from x=2 is drawn before the one from x=1.
        val wide = BoardLayout(300, 100, 3, 1, CellMetrics(cellSize = 50, gap = 10), centreYPx = 50)
        val b = BoardAnimator(3, 1)
        b.onSwipe(
            moved(listOf(TileMotion(1, 0, merged = false), TileMotion(2, 0, merged = true))),
            gateOpen = true, nowNs = t0,
        )
        val left0 = wide.cellLeft(0)
        assertEquals(listOf(left0 + 120, left0 + 60), b.frame(intArrayOf(4, 0, 0), wide).map { it.left })
    }

    @Test
    fun records_in_a_cell_that_ends_empty_are_not_drawn() {
        // A slide into cell 0 whose tile was then removed (a bomb, a recycled card): j(Canvas) only
        // visits cells that hold a tile.
        val a = BoardAnimator(2, 2)
        a.onSwipe(moved(listOf(TileMotion(2, 0, merged = false))), gateOpen = true, nowNs = t0)
        assertEquals(emptyList(), a.frame(intArrayOf(0, 0, 0, 0)))
    }

    @Test
    fun frames_continue_once_more_after_the_last_record_expires() {
        val a = BoardAnimator(2, 2)
        val after = intArrayOf(2, 0, 0, 0)
        a.onSwipe(moved(spawns = listOf(SpawnedTile(row = 0, column = 0, value = 2))), gateOpen = true, nowNs = t0)
        // The spawn expires once elapsed > 200 ms: after frame k the elapsed is (k + 1) * vsync, so the
        // advance at the end of frame 11 removes it (12 * vsync = 200.000004 ms). isActive() then reports true
        // once more (the sticky flag), so frame 12 is drawn and advances nothing; frame 13 stops.
        val requested = ArrayList<Boolean>()
        for (k in 0..14) {
            a.frame(after)
            requested.add(a.endFrame(t0 + (k + 1) * vsync))
        }
        assertEquals(List(13) { true } + listOf(false, false), requested)
    }

    @Test
    fun every_fired_direction_clears_the_running_animation() {
        val a = BoardAnimator(2, 2)
        val after = intArrayOf(2, 0, 0, 0)
        a.onSwipe(moved(listOf(TileMotion(2, 0, merged = false))), gateOpen = true, nowNs = t0)
        assertEquals(105, a.frame(after).single().left)

        // A blocked move (nothing moves) still clears the records first: the slide snaps to its end.
        a.onSwipe(blocked, gateOpen = true, nowNs = t0 + 5_000_000L)
        assertEquals(listOf(Drawn(2, 45, 45, 95, 95)), a.frame(after))
        assertFalse(a.endFrame(t0 + vsync), "no record left, no frame requested")

        // A rejected move (win prompt or game over) also clears, and leaves the clock alone.
        val c = BoardAnimator(2, 2)
        c.onSwipe(moved(listOf(TileMotion(2, 0, merged = false))), gateOpen = true, nowNs = t0)
        c.onSwipe(moved(listOf(TileMotion(2, 0, merged = false))), gateOpen = false, nowNs = t0 + 1L)
        assertEquals(t0, c.clockNs)
        assertEquals(0, c.grid.count)
    }

    @Test
    fun game_over_keep_alive_delays_the_ended_flag_by_700_ms() {
        val a = BoardAnimator(2, 2)
        val after = intArrayOf(2, 4, 4, 2)
        a.onSwipe(moved(gameOver = true), gateOpen = true, nowNs = t0)
        assertEquals(1, a.grid.global.size)
        // While the global record lives, p(Canvas, Z) gets false.
        var now = t0
        var flag = a.beginFrame(inputOpen = false)
        while (!flag) {
            a.frame(after)
            now += vsync
            a.endFrame(now)
            flag = a.beginFrame(inputOpen = false)
            assertTrue(now - t0 < 800_000_000L, "flag must turn on after the 700 ms keep-alive")
        }
        // Expired at the first advance past 700 ms (42 * vsync = 700.000014 ms). The next isActive() still
        // reports true once (the sticky flag), so the flag turns on one frame later.
        assertEquals(t0 + 43 * vsync, now)
    }

    @Test
    fun overlay_fades_in_after_200_ms_over_500_ms() {
        val a = BoardAnimator(2, 2)
        assertEquals(255, a.overlayAlpha(), "no record: a loaded finished game shows the overlay at once")
        a.onSwipe(moved(gameOver = true), gateOpen = true, nowNs = t0)
        assertEquals(AnimationType.OVERLAY_FADE, a.grid.global.single().type)
        assertEquals(0, a.overlayAlpha(), "elapsed 0: before the 200 ms delay")
        a.endFrame(t0 + 199_000_000L)
        assertEquals(0, a.overlayAlpha())
        a.endFrame(t0 + 450_000_000L)
        // p = 250 / 500 = 0.5: (int) 127.5 = 127.
        assertEquals(127, a.overlayAlpha())
        a.endFrame(t0 + 700_000_000L)
        assertEquals(255, a.overlayAlpha(), "p = 1 at 700 ms, still alive")
        a.endFrame(t0 + 700_000_001L)
        assertEquals(0, a.grid.global.size)
        assertEquals(255, a.overlayAlpha())
    }

    @Test
    fun win_keep_alive_is_dropped_when_blackjack_motions_replace_the_loop() {
        val a = BoardAnimator(2, 2)
        a.onSwipe(moved(reachedTarget = true), gateOpen = true, nowNs = t0)
        assertEquals(1, a.grid.global.size)
        a.onSwipe(moved(reachedTarget = true, motionsReplaced = true), gateOpen = true, nowNs = t0)
        assertEquals(0, a.grid.global.size)
    }

    @Test
    fun float_rounding_matches_float32_casts() {
        assertEquals(0.10000000149011612, f32(0.1))
        assertEquals(16.66666603088379, f32(25.0 * f32(1.0 - f32(33_333_333.0 / 100_000_000.0))))
    }
}
