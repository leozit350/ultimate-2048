package game2048

import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Negative Positive: Negative's same-sign merges, and equal opposites delete each other. */
class NegativePositiveTest {
    private val np = GameRules.GAME_NEGATIVE_POSITIVE

    @AfterTest
    fun restore() {
        GameRules.configure(GameRules.GAME_2048)
        GameRules.configureModifiers(null)
        UndoJournal.setMaxUndoDepth(0)
    }

    private fun p(m: Int) = GameRules.negativePositiveTile(m)
    private fun n(m: Int) = GameRules.negativeNegativeTile(m)

    @Test
    fun mergeRules() {
        assertTrue(GameRules.canMerge(np, null, p(4), p(4)))
        assertEquals(p(8), GameRules.mergeResult(np, null, p(4), p(4)))
        assertEquals(n(8), GameRules.mergeResult(np, null, n(4), n(4)))
        assertTrue(GameRules.canMerge(np, null, p(8), n(8)))
        assertEquals(GameRules.DELETED, GameRules.mergeResult(np, null, p(8), n(8)))
        assertEquals(GameRules.DELETED, GameRules.mergeResult(np, null, n(2), p(2)))
        // Any two same-sign tiles add; unequal opposites do not interact.
        assertTrue(GameRules.canMerge(np, null, n(2), n(4)))
        val minusSix = GameRules.mergeResult(np, null, n(2), n(4))
        assertEquals("-6", GameRules.tileLabel(np, minusSix))
        assertEquals("+12", GameRules.tileLabel(np, GameRules.mergeResult(np, null, p(4), p(8))))
        // -6 and -2 make -8, back to a plain power tile; +6 and -6 delete.
        assertEquals(n(8), GameRules.mergeResult(np, null, minusSix, n(2)))
        val plusSix = GameRules.mergeResult(np, null, p(2), p(4))
        assertEquals(GameRules.DELETED, GameRules.mergeResult(np, null, plusSix, minusSix))
        assertFalse(GameRules.canMerge(np, null, p(4), n(2)))
        assertFalse(GameRules.canMerge(np, null, plusSix, n(4)))
        // Plain Negative still makes a zero tile.
        assertTrue(GameRules.isNegativeZeroTile(GameRules.mergeResult(GameRules.GAME_NEGATIVE, null, p(8), n(8))))
        assertEquals("+8", GameRules.tileLabel(np, p(8)))
        assertEquals("-8", GameRules.tileLabel(np, n(8)))
        assertEquals(32L, GameRules.deletionScoreGain(np, n(16)))
        // Sizes between powers use the band colour (-10 like -8, +14 like +8), not the flat signed colour.
        assertEquals(GameRules.tileColor(np, n(8)), GameRules.tileColor(np, GameModifiers.signedValueTile(-10)))
        assertEquals(GameRules.tileColor(np, p(8)), GameRules.tileColor(np, GameModifiers.signedValueTile(14)))
        assertEquals(GameRules.tileTextColor(np, p(8)), GameRules.tileTextColor(np, GameModifiers.signedValueTile(14)))
    }

    private fun controller(rows: Int = 4): GameController {
        UndoJournal.setMaxUndoDepth(0)
        val mode = if (rows == 4) 4 else rows
        return GameController().apply {
            newGame(GameConfig(modeId = mode, game = np, seed = 11, rngMode = SeededRandom.RNG_BOARD))
        }
    }

    /** The board a move leaves before its spawns. */
    private fun movedBoard(g: GameController, start: IntArray, direction: Int): Pair<IntArray, MoveResult> {
        g.loadBoardForTest(start, 0L)
        val r = g.move(direction)
        val board = g.snapshot().board.copyOf()
        val columns = g.snapshot().columns
        for (s in r.spawnedTiles) board[s.row * columns + s.column] = 0
        return board to r
    }

    @Test
    fun deletionFreesTheCellForTheRestOfTheLine() {
        val g = controller()
        val six = GameModifiers.signedValueTile(6)
        // Direction 0 moves toward column 0 of each engine row.
        val cases = listOf(
            intArrayOf(p(2), n(2), 0, 0) to intArrayOf(0, 0, 0, 0),
            intArrayOf(p(2), n(2), p(4), p(4)) to intArrayOf(p(8), 0, 0, 0),
            intArrayOf(p(4), p(2), n(2), p(4)) to intArrayOf(six, n(2), p(4), 0),
            intArrayOf(n(2), n(4), 0, 0) to intArrayOf(GameModifiers.signedValueTile(-6), 0, 0, 0),
            intArrayOf(p(2), p(4), n(2), 0) to intArrayOf(six, n(2), 0, 0),
            intArrayOf(p(4), n(4), p(2), 0) to intArrayOf(p(2), 0, 0, 0),
            intArrayOf(p(4), p(4), n(8), 0) to intArrayOf(p(8), n(8), 0, 0),
            intArrayOf(p(2), 0, n(2), n(2)) to intArrayOf(n(2), 0, 0, 0),
        )
        for ((line, expected) in cases) {
            val start = IntArray(16).also { line.copyInto(it) }
            // Keep a tile elsewhere so the board is never empty after a full deletion.
            start[15] = p(64)
            val (board, _) = movedBoard(g, start, 0)
            assertEquals(expected.toList(), board.take(4), "line ${line.toList()}")
        }
    }

    @Test
    fun deletionScoresThePairAndRecordsAVanishingMotion() {
        val g = controller()
        val start = IntArray(16)
        start[0] = p(8); start[1] = n(8); start[15] = p(64)
        val (board, r) = movedBoard(g, start, 0)
        assertEquals(0, board[0])
        assertEquals(16L, r.scoreGained)
        val deletion = r.motions.single { it.deleted }
        assertEquals(1, deletion.sourceCell)
        assertEquals(0, deletion.destinationCell)
        assertEquals(n(8), deletion.deletedValue)
        assertEquals(p(8), deletion.deletedPartner)
    }

    @Test
    fun aFullBoardWithAnOppositePairCanStillMove() {
        val g = controller()
        // Signs alternate, unequal sizes: stuck, except for the one exact opposite pair.
        val board = IntArray(16) { if ((it + it / 4) % 2 == 0) p(2) else n(4) }
        board[0] = p(4) // next to n(4) at index 1
        g.loadBoardForTest(board, 0L)
        assertTrue(g.move(0).moved)
    }

    @Test
    fun liveLoopJournalReplayAndBlockerPathAgree() {
        val random = Random(2026)
        GameRules.configure(np)
        GameRules.configureModifiers(null)
        val journal = UndoJournal(4, 4)
        val values = intArrayOf(
            0, 0, 0, p(2), n(2), p(4), n(4), p(8), n(8),
            GameModifiers.signedValueTile(6), GameModifiers.signedValueTile(-6), GameModifiers.signedValueTile(-10),
        )
        repeat(400) {
            val start = IntArray(16) { values[random.nextInt(values.size)] }
            if (start.all { it == 0 }) start[0] = p(2)
            val direction = random.nextInt(4)
            // A fresh game each time: swapping the board under a live journal corrupts its history.
            val (live, result) = movedBoard(controller(), start, direction)
            GameRules.configure(np)
            if (!result.moved) return@repeat
            val replay = start.copyOf()
            val outcome = journal.applyMove(replay, direction)
            assertEquals(live.toList(), replay.toList(), "journal, start ${start.toList()} dir $direction")
            assertEquals(result.scoreGained, outcome.scoreGained, "journal score, start ${start.toList()}")
            val segment = GameRules.moveWithFixedBlockers(start, 4, 4, direction, np, GameModifiers.defaults())
            assertEquals(live.toList(), segment.toList(), "blocker path, start ${start.toList()} dir $direction")
        }
    }

    @Test
    fun spawnsAreOneToFourOfEitherSign() {
        val g = controller()
        val seen = HashSet<Int>()
        var d = 0
        repeat(300) {
            val r = g.move(d++ % 4)
            for (t in r.spawnedTiles) seen += GameRules.negativeSignedValue(t.value)
            if (r.gameOver) return@repeat
        }
        for (s in g.snapshot().board) if (s != 0) seen += GameRules.negativeSignedValue(s).let { if (kotlin.math.abs(it) <= 4) it else 1 }
        assertEquals(setOf(-4, -3, -2, -1, 1, 2, 3, 4), seen.filter { kotlin.math.abs(it) <= 4 }.toSet())
        assertTrue(seen.all { it != 0 })
        assertEquals("+1", GameRules.tileLabel(np, GameRules.signedTile(1)))
        assertEquals("-3", GameRules.tileLabel(np, GameRules.signedTile(-3)))
        assertEquals(n(4), GameRules.signedTile(-4))
    }

    @Test
    fun undoAndReplayGiveTheSameGame() {
        val g = controller()
        val route = listOf(0, 1, 2, 3, 0, 0, 2, 1, 3, 3, 2, 0, 1, 2, 3, 1, 0, 2)
        val first = route.map { g.move(it) }.filter { it.moved }.map { r -> r.spawnedTiles.map { Triple(it.row, it.column, it.value) } }
        val end = g.snapshot().board.copyOf()
        repeat(first.size) { assertTrue(g.undo()) }
        val again = route.map { g.move(it) }.filter { it.moved }.map { r -> r.spawnedTiles.map { Triple(it.row, it.column, it.value) } }
        assertEquals(first, again)
        assertTrue(end.contentEquals(g.snapshot().board))
    }

    @Test
    fun unequalMergeSlidesShowEachTilesOwnValue() {
        val g = controller()
        val start = IntArray(16)
        start[0] = p(4); start[1] = p(2); start[15] = p(64)
        g.loadBoardForTest(start, 0L)
        val r = g.move(0)
        val board = g.snapshot().board
        val six = GameModifiers.signedValueTile(6)
        assertEquals(six, board[0])
        val animator = BoardAnimator(4, 4)
        animator.onSwipe(r, gateOpen = true, nowNs = 0L)
        val layout = BoardLayout(480, 800, 4, 4, CellMetrics(97, 9))
        fun drawnAt(t: Long): List<Int> {
            val values = ArrayList<Int>()
            animator.drawTiles(board, layout) { v, _, _, _, _ -> values += v }
            animator.endFrame(t)
            return values
        }
        val sliding = drawnAt(50_000_000L)
        assertTrue(p(4) in sliding && p(2) in sliding, "both tiles keep their value while sliding: $sliding")
        assertFalse(six in sliding, "the result is not drawn before the merge: $sliding")
        // Each frame draws the previous frame's time. This one draws elapsed 100 ms exactly: the merge
        // grow has started and the slides have not expired yet, so only the result may show.
        drawnAt(100_000_000L)
        val grown = drawnAt(120_000_000L)
        assertTrue(six in grown && p(4) !in grown && p(2) !in grown, "merge grow shows the result: $grown")
    }

    @Test
    fun deletionAnimationDrawsThePairThenNothing() {
        val g = controller()
        val start = IntArray(16)
        start[0] = p(8); start[1] = n(8); start[15] = p(64)
        g.loadBoardForTest(start, 0L)
        val r = g.move(0)
        val board = g.snapshot().board
        val animator = BoardAnimator(4, 4)
        animator.onSwipe(r, gateOpen = true, nowNs = 0L)
        val layout = BoardLayout(480, 800, 4, 4, CellMetrics(97, 9))
        fun drawnAt(t: Long): List<Int> {
            val values = ArrayList<Int>()
            animator.drawTiles(board, layout) { v, _, _, _, _ -> values += v }
            animator.endFrame(t)
            return values
        }
        val first = drawnAt(50_000_000L)
        assertTrue(p(8) in first && n(8) in first, "pair drawn at the start: $first")
        drawnAt(150_000_000L) // mid-shrink
        drawnAt(260_000_000L)
        val late = drawnAt(300_000_000L)
        assertFalse(p(8) in late || n(8) in late, "pair gone after 200 ms: $late")
    }
}
