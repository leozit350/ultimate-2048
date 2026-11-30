package game2048

import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Fixed blockers are walls: they never move, a move that changes nothing is not a move, and game over sees through empty cells they wall off. */
class FixedBlockerTest {
    private val blocker = GameModifiers.specialTile(GameModifiers.TILE_BLOCKER)
    private val fixed = GameModifiers.builder().enableSpecial(GameModifiers.TILE_BLOCKER, true).build()

    @AfterTest
    fun restore() {
        GameRules.configure(GameRules.GAME_2048)
        GameRules.configureModifiers(null)
        UndoJournal.setMaxUndoDepth(0)
    }

    private fun controller(game: Int = GameRules.GAME_2048, modifiers: GameModifiers = fixed): GameController {
        UndoJournal.setMaxUndoDepth(0)
        return GameController().apply { newGame(GameConfig(modeId = 0, game = game, seed = 5, modifiers = modifiers)) }
    }

    private fun withoutSpawns(g: GameController, r: MoveResult): IntArray {
        val board = g.snapshot().board.copyOf()
        for (s in r.spawnedTiles) board[s.row * g.snapshot().columns + s.column] = 0
        return board
    }

    @Test
    fun aMoveThatOnlyPushesABlockerIsNotAMove() {
        val g = controller()
        val start = IntArray(16)
        start[1] = blocker; start[2] = 2; start[3] = 4
        g.loadBoardForTest(start.copyOf(), 0L)
        // Direction 0 moves toward index 0 of each engine row.
        val r = g.move(0)
        assertFalse(r.moved, "nothing can move left of the blocker's row")
        assertTrue(r.spawnedTiles.isEmpty())
        assertTrue(start.contentEquals(g.snapshot().board))
    }

    @Test
    fun aWalledOffEmptyCellDoesNotKeepTheGameGoing() {
        // The only empty cell (bottom right) sits behind two blockers; nothing can reach it.
        val board = intArrayOf(2, 4, 2, 4, 4, 2, 4, 2, 2, 4, 2, blocker, 4, 2, blocker, 0)
        assertFalse(GameRules.hasLegalMoveWithFixedBlockers(board, 4, 4, GameRules.GAME_2048, fixed))
        GameRules.configure(GameRules.GAME_2048)
        GameRules.configureModifiers(fixed)
        assertFalse(UndoJournal(4, 4).hasLegalMove(board))
        val g = controller()
        g.loadBoardForTest(board.copyOf(), 0L)
        for (d in 0 until 4) assertFalse(g.move(d).moved, "direction $d")
        // After a real move, game over is exactly "no direction changes the board".
        val before = board.copyOf().also { it[0] = 2; it[1] = 2; it[2] = 4; it[3] = 2 }
        g.loadBoardForTest(before, 0L)
        val r = g.move(0)
        assertTrue(r.moved)
        assertEquals(!GameRules.hasLegalMoveWithFixedBlockers(g.snapshot().board, 4, 4, GameRules.GAME_2048, fixed), r.gameOver)
    }

    /** Live play, the fixed-blocker line resolver and the undo journal agree, and blockers never animate. */
    @Test
    fun liveLoopResolverAndJournalAgreeWithBlockers() {
        val random = Random(77)
        val games = mapOf(
            GameRules.GAME_2048 to intArrayOf(2, 4, 8, 16),
            GameRules.GAME_FIBONACCI to intArrayOf(1, 2, 3, 5, 8),
            GameRules.GAME_THREES to intArrayOf(1, 2, 3, 6, 12),
            GameRules.GAME_NEGATIVE to intArrayOf(
                GameRules.negativePositiveTile(2), GameRules.negativeNegativeTile(2), GameRules.negativePositiveTile(4),
            ),
            GameRules.GAME_NEGATIVE_POSITIVE to intArrayOf(
                GameRules.negativePositiveTile(2), GameRules.negativeNegativeTile(2), GameRules.negativePositiveTile(4),
            ),
        )
        for ((game, values) in games) {
            var moves = 0
            repeat(300) {
                val start = IntArray(16) {
                    when (random.nextInt(10)) {
                        0, 1, 2, 3 -> 0
                        4 -> blocker
                        else -> values[random.nextInt(values.size)]
                    }
                }
                val direction = random.nextInt(4)
                val g = controller(game)
                g.loadBoardForTest(start.copyOf(), 0L)
                val r = g.move(direction)
                val live = withoutSpawns(g, r)
                val resolver = GameRules.moveWithFixedBlockers(start, 4, 4, direction, game, fixed)
                assertEquals(resolver.toList(), live.toList(), "game $game start ${start.toList()} dir $direction")
                assertEquals(!resolver.contentEquals(start), r.moved, "moved flag, game $game start ${start.toList()} dir $direction")
                for (m in r.motions) if (m.tileValue == blocker) assertEquals(m.sourceCell, m.destinationCell, "blocker slid")
                // Every occupied cell is where some motion ends, so the animation matches the board.
                if (r.moved) {
                    moves++
                    val ends = r.motions.map { it.destinationCell }.toSet()
                    for (i in live.indices) if (live[i] != 0) assertTrue(i in ends, "cell $i has no motion, game $game ${start.toList()} dir $direction")
                    GameRules.configure(game)
                    GameRules.configureModifiers(fixed)
                    val replay = start.copyOf()
                    UndoJournal(4, 4).applyMove(replay, direction)
                    assertEquals(live.toList(), replay.toList(), "journal, game $game start ${start.toList()} dir $direction")
                }
            }
            assertTrue(moves > 100, "game $game exercised $moves moves")
        }
    }
}
