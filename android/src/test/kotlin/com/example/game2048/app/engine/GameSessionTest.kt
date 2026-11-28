package com.example.game2048.app.engine

import com.example.game2048.app.persistence.JournalCodec
import game2048.BoardLayout
import game2048.GameController
import game2048.CellMetrics
import game2048.GameRules
import game2048.GameSavePayload
import game2048.SeededRandom
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Session behaviour through [GameSession], which delegates every move, spawn and undo to the engine controller. */
class GameSessionTest {

    private fun config(
        gameType: Int = GameRules.GAME_2048,
        width: Int = 4,
        height: Int = 4,
        undo: UndoDepth = UndoDepth.UNLIMITED,
        seed: Long = 12345L,
        spawnMode: Int = SeededRandom.MODE_RANDOM,
    ) = GameConfig(
        gameType = gameType,
        columns = width,
        rows = height,
        undoDepth = undo,
        seed = seed,
        seeded = true,
        spawnMode = spawnMode,
    )

    private fun tiles(board: IntArray) = board.count { it != 0 }

    /** Plays up to [moves] random swipes, returning the board after each accepted move. */
    private fun play(session: GameSession, moves: Int, rng: Random): List<IntArray> {
        val boards = ArrayList<IntArray>()
        var attempts = 0
        while (boards.size < moves && attempts < moves * 50 && !session.snapshot.isGameOver) {
            attempts++
            if (session.move(rng.nextInt(4)).moved) boards += session.snapshot.board
            if (session.snapshot.isAwaitingWinChoice) session.continueAfterWin()
        }
        return boards
    }

    /** Passes the save through the same journal codec the store uses, as a relaunch would read it. */
    private fun storedCopy(save: GameSavePayload): GameSavePayload =
        save.copy(journalPayload = JournalCodec.decode(JournalCodec.encode(save.journalPayload)))

    @Test
    fun opening_deal_matches_engine_rule_for_2048() {
        val session = GameSession.start(config())
        assertEquals(GameRules.openingTileCount(GameRules.GAME_2048, 4, 4), tiles(session.snapshot.board))
        assertEquals(0, session.snapshot.state)
        assertEquals(0L, session.snapshot.score)
    }

    @Test
    fun seed_42_opening_sits_at_its_reference_cells() {
        // Reference opening (Classic 4x4, seed 42, 4 every 5th): 2 at column 0 row 2,
        // 4 at column 1 row 2. Screen column and row come from the layout's index mapping.
        val config = GameSetup.toConfig(SetupChoice(seedOption = SeedOption.SET, seedText = "42"))
        val session = GameSession.start(config)
        val layout = BoardLayout(1000, 1000, config.columns, config.rows, CellMetrics(218, 20))
        val placed = session.snapshot.board.withIndex()
            .filter { it.value != 0 }
            .map { (index, value) -> Triple(layout.columnOf(index), layout.rowOf(index), value) }
        assertEquals(listOf(Triple(0, 2, 2), Triple(1, 2, 4)), placed)
    }

    @Test
    fun engine_mode_is_columns_first() {
        val config = config(width = 5, height = 3)
        assertEquals(53, GameSession.engineModeFor(config))
        assertEquals(config.boardMode, GameSession.engineModeFor(config))
        // The engine's first grid index (its row count) is the screen width.
        assertEquals(5, GameController.dimensionsForMode(GameSession.engineModeFor(config)).first)
    }

    @Test
    fun threes_opening_deal_scales_with_board_area() {
        val session = GameSession.start(config(gameType = GameRules.GAME_THREES))
        assertEquals(9, tiles(session.snapshot.board))
    }

    @Test
    fun same_seed_gives_same_game() {
        val a = GameSession.start(config())
        val b = GameSession.start(config())
        assertArrayEquals(a.snapshot.board, b.snapshot.board)
        val movesA = play(a, 40, Random(7))
        val movesB = play(b, 40, Random(7))
        assertEquals(movesA.size, movesB.size)
        movesA.zip(movesB).forEach { (x, y) -> assertArrayEquals(x, y) }
    }

    @Test
    fun undo_then_repeat_move_reproduces_the_same_spawn() {
        val session = GameSession.start(config())
        val rng = Random(99)
        val directions = ArrayList<Int>()
        val boards = ArrayList<IntArray>()
        while (boards.size < 5) {
            val dir = rng.nextInt(4)
            if (session.move(dir).moved) { directions += dir; boards += session.snapshot.board }
        }
        // Undo the last move, then repeat it: the RNG must rewind so the same tile appears.
        assertTrue(session.undo())
        assertTrue(session.move(directions.last()).moved)
        assertArrayEquals(boards.last(), session.snapshot.board)
    }

    @Test
    fun undo_restores_board_and_score_and_rng_position() {
        val session = GameSession.start(config())
        val rng = Random(3)
        val history = ArrayList<IntArray>()
        val scores = ArrayList<Long>()
        history += session.snapshot.board
        scores += session.snapshot.score
        var accepted = 0
        var guard = 0
        while (accepted < 12 && guard++ < 1000) {
            if (session.move(rng.nextInt(4)).moved) {
                accepted++
                history += session.snapshot.board
                scores += session.snapshot.score
            }
        }
        // Step back to each earlier position; undo must restore the exact board and score.
        for (i in history.size - 2 downTo 0) {
            assertTrue(session.undo())
            assertArrayEquals(history[i], session.snapshot.board)
            assertEquals(scores[i], session.snapshot.score)
        }
        assertFalse(session.undo())
    }

    @Test
    fun undo_depth_one_allows_only_one_step() {
        val session = GameSession.start(config(undo = UndoDepth.ONE))
        val rng = Random(5)
        var accepted = 0
        while (accepted < 3) if (session.move(rng.nextInt(4)).moved) accepted++
        assertTrue(session.undo())
        assertFalse(session.undo())
    }

    @Test
    fun undo_off_blocks_undo() {
        val session = GameSession.start(config(undo = UndoDepth.OFF))
        val rng = Random(5)
        var accepted = 0
        while (accepted < 2) if (session.move(rng.nextInt(4)).moved) accepted++
        assertFalse(session.canUndo)
        assertFalse(session.undo())
    }

    @Test
    fun persisted_journal_restores_board_and_future_spawns() {
        val original = GameSession.start(config())
        play(original, 25, Random(11))
        val restored = GameSession.restore(config(), storedCopy(original.save()))
        assertArrayEquals(original.snapshot.board, restored.snapshot.board)
        assertEquals(original.snapshot.score, restored.snapshot.score)

        // Same next moves must give the same boards in both sessions.
        val next = Random(77)
        repeat(20) {
            val dir = next.nextInt(4)
            val a = original.move(dir).moved
            val b = restored.move(dir).moved
            assertEquals(a, b)
            if (a) assertArrayEquals(original.snapshot.board, restored.snapshot.board)
        }
    }

    @Test
    fun restored_session_can_undo_into_saved_history() {
        val original = GameSession.start(config())
        val rng = Random(21)
        var accepted = 0
        val boards = ArrayList<IntArray>()
        boards += original.snapshot.board
        while (accepted < 6) if (original.move(rng.nextInt(4)).moved) { accepted++; boards += original.snapshot.board }
        val restored = GameSession.restore(config(), storedCopy(original.save()))
        assertTrue(restored.undo())
        assertArrayEquals(boards[boards.size - 2], restored.snapshot.board)
    }

    @Test
    fun seeded_classic_game_continues_identically_after_save_and_load() {
        assertContinuesIdentically(config(gameType = GameRules.GAME_2048), warmupMoves = 30)
    }

    @Test
    fun blackjack_game_continues_identically_after_save_and_load() {
        // This seed ends the Blackjack game after 24 moves, so save while it is still live.
        assertContinuesIdentically(config(gameType = GameRules.GAME_BLACKJACK), warmupMoves = 8)
    }

    /**
     * Saves a live game mid-play, restores it, then drives both sessions with the same swipes.
     * Moves, spawns, scores, boards and undo results must match at every step.
     */
    private fun assertContinuesIdentically(cfg: GameConfig, warmupMoves: Int) {
        val live = GameSession.start(cfg)
        play(live, warmupMoves, Random(2024))
        assertFalse("save point must be a live game", live.snapshot.isGameOver)
        val restored = GameSession.restore(cfg, storedCopy(live.save()))
        assertArrayEquals(live.snapshot.board, restored.snapshot.board)
        assertEquals(live.snapshot.score, restored.snapshot.score)

        val rng = Random(9001)
        var accepted = 0
        repeat(120) { step ->
            val dir = rng.nextInt(4)
            val a = live.move(dir)
            val b = restored.move(dir)
            assertEquals("moved at step $step", a.moved, b.moved)
            assertEquals("score gain at step $step", a.scoreGained, b.scoreGained)
            assertEquals(
                "spawns at step $step",
                a.spawnedTiles.map { Triple(it.row, it.column, it.value) },
                b.spawnedTiles.map { Triple(it.row, it.column, it.value) },
            )
            assertArrayEquals("board at step $step", live.snapshot.board, restored.snapshot.board)
            assertEquals("score at step $step", live.snapshot.score, restored.snapshot.score)
            if (a.moved) accepted++
            if (live.snapshot.isAwaitingWinChoice) {
                assertTrue(live.continueAfterWin())
                assertTrue(restored.continueAfterWin())
            }
        }
        assertTrue("game should accept moves after restore", accepted > 0)

        repeat(5) {
            assertEquals(live.undo(), restored.undo())
            assertArrayEquals(live.snapshot.board, restored.snapshot.board)
        }
    }

    @Test
    fun non_square_board_moves_along_its_own_axes() {
        val session = GameSession.start(config(width = 5, height = 3))
        // Engine rows follow the screen width (5), engine columns the screen height (3).
        assertEquals(5, session.snapshot.rows)
        assertEquals(3, session.snapshot.columns)
        val rng = Random(17)
        var checked = 0
        repeat(200) {
            val dir = rng.nextInt(4)
            val before = session.snapshot.board
            val result = session.move(dir)
            if (!result.moved) return@repeat
            // A swipe keeps each tile on its own line: horizontal swipes keep the row, vertical keep the column.
            // Spawned tiles are excluded, since they may land on an empty line.
            val spawned = result.spawnedTiles.map { it.row to it.column }.toSet()
            val after = session.snapshot.board
            for (row in 0 until 5) for (col in 0 until 3) {
                if (after[row * 3 + col] == 0 || (row to col) in spawned) continue
                val lineHadTile = if (dir == 0 || dir == 2) {
                    (0 until 3).any { before[row * 3 + it] != 0 }
                } else {
                    (0 until 5).any { before[it * 3 + col] != 0 }
                }
                assertTrue("tile left its line at ($row,$col) for direction $dir", lineHadTile)
            }
            checked++
        }
        assertTrue(checked > 0)
    }

    @Test
    fun random_play_keeps_every_mode_consistent() {
        val types = listOf(
            GameRules.GAME_2048, GameRules.GAME_THREES, GameRules.GAME_FIBONACCI,
            GameRules.GAME_NEGATIVE, GameRules.GAME_BLACKJACK,
        )
        val sizes = listOf(2 to 2, 3 to 4, 4 to 4, 8 to 2)
        for (type in types) for ((w, h) in sizes) {
            val cfg = config(gameType = type, width = w, height = h, seed = 1000L + type * 10 + w)
            val session = GameSession.start(cfg)
            val rng = Random(type * 100L + w)
            var steps = 0
            while (!session.snapshot.isGameOver && steps < 400) {
                steps++
                session.move(rng.nextInt(4))
                if (session.snapshot.isAwaitingWinChoice) session.continueAfterWin()
                if (steps % 37 == 0) session.undo()
            }
            // Full undo back to the start must always succeed under unlimited depth.
            var guard = 0
            while (session.undo() && guard++ < 2000) { /* rewind */ }
            assertEquals(
                "type $type ${w}x$h",
                tiles(GameSession.start(cfg).snapshot.board),
                tiles(session.snapshot.board),
            )
            val restored = GameSession.restore(cfg, storedCopy(session.save()))
            assertArrayEquals(session.snapshot.board, restored.snapshot.board)
        }
    }
}
