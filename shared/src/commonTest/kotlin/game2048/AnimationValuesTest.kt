package game2048

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Every mode draws a sliding tile with its own value, and the merge result only from the merge grow on,
 * so an unequal merge never shows the result twice.
 */
class AnimationValuesTest {
    @AfterTest
    fun restore() {
        GameRules.configure(GameRules.GAME_2048)
        UndoJournal.setMaxUndoDepth(0)
    }

    /** Draws a frame at each elapsed time in [times] (ms); each frame draws the previous call's time. */
    private fun frames(game: Int, board: IntArray, times: List<Long>): List<List<Int>> {
        UndoJournal.setMaxUndoDepth(0)
        val g = GameController().apply { newGame(GameConfig(modeId = 4, game = game, seed = 5, rngMode = SeededRandom.RNG_BOARD)) }
        g.loadBoardForTest(board, 0L)
        val r = g.move(0)
        assertTrue(r.moved)
        val after = g.snapshot().board
        val animator = BoardAnimator(4, 4)
        animator.onSwipe(r, gateOpen = true, nowNs = 0L)
        val layout = BoardLayout(480, 800, 4, 4, CellMetrics(97, 9))
        return times.map { t ->
            val drawn = ArrayList<Int>()
            // Full-size tiles only: the move's new tile starts its scale-in at 100 ms with no size.
            animator.drawTiles(after, layout) { v, l, _, r, _ -> if (r - l >= 90) drawn += v }
            animator.endFrame(t * 1_000_000L)
            drawn
        }
    }

    private fun check(game: Int, a: Int, b: Int, result: Int) {
        val board = IntArray(16).also { it[0] = a; it[1] = b }
        // Draws at elapsed 0, 50 and 100 ms (the frame where the merge grow starts).
        val (start, mid, mergeStart) = frames(game, board, listOf(50, 100, 120))
        for (f in listOf(start, mid)) {
            assertEquals(listOf(a, b).sorted(), f.filter { it == a || it == b }.sorted().take(2), "sliding pair keeps its values: $f")
            assertFalse(result in f && result != a && result != b, "no result while sliding: $f")
        }
        assertTrue(result in mergeStart, "merge grow draws the result: $mergeStart")
        assertEquals(1, mergeStart.count { it == result || it == a || it == b }, "only the result once the grow starts: $mergeStart")
    }

    @Test
    fun classicMerge() = check(GameRules.GAME_2048, 2, 2, 4)

    @Test
    fun threesMerge() = check(GameRules.GAME_THREES, 1, 2, 3)

    @Test
    fun fibonacciMerge() = check(GameRules.GAME_FIBONACCI, 2, 3, 5)
}
