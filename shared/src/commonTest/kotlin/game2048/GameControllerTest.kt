package game2048

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GameControllerTest {

    @AfterTest
    fun resetStatics() {
        GameRules.configure(GameRules.GAME_2048)
        GameRules.configureModifiers(null)
    }

    private val noSpawn: GameModifiers =
        GameModifiers.builder().enableSpawnModifier(GameModifiers.SPAWN_NONE, true).build()

    /** Starts a game and replaces the board, so the expected results are fully determined. */
    private fun scripted(
        modeId: Int = 4,
        game: Int = GameRules.GAME_2048,
        modifiers: GameModifiers = noSpawn,
        board: IntArray,
        score: Long = 0L,
        stored: Int = GameController.DEFAULT_STORED_TARGET,
    ): GameController {
        val c = GameController()
        c.newGame(GameConfig(modeId = modeId, game = game, modifiers = modifiers, seed = 7L, storedTargetTile = stored))
        c.loadBoardForTest(board, score, GameController.STATE_PLAYING)
        return c
    }

    private fun row0(vararg v: Int): IntArray {
        val b = IntArray(16)
        for (i in v.indices) b[i] = v[i]
        return b
    }

    private fun GameSnapshot.row(r: Int) = List(columns) { tileAt(r, it) }

    // Direction indices: 0 = (0,-1), 1 = (1,0), 2 = (0,1), 3 = (-1,0). On screen: 0 up, 1 right, 2 down, 3 left.
    @Test
    fun rowOfFourTwosMergesPairwiseToTheLeft() {
        // Direction 0: y=1 merges into (0,0) (+4); y=2 slides into the gap; y=3 merges into (0,1) (+4).
        val c = scripted(board = row0(2, 2, 2, 2))
        val r = c.move(0)
        assertTrue(r.moved)
        assertEquals(listOf(4, 4, 0, 0), c.snapshot().row(0))
        assertEquals(8L, c.snapshot().score)
        assertEquals(8L, c.snapshot().highScore)
        assertTrue(r.spawnedTiles.isEmpty())
    }

    @Test
    fun rightMoveMergesFromTheLeadingEdgeAndScoresTheNewValue() {
        val c = scripted(board = row0(4, 4, 0, 0), score = 8)
        val r = c.move(2)
        assertTrue(r.moved)
        assertEquals(listOf(0, 0, 0, 8), c.snapshot().row(0))
        // mergeScoreGain(8) = 8, added to the existing 8.
        assertEquals(16L, c.snapshot().score)
        assertEquals(8L, r.scoreGained)
    }

    @Test
    fun aMergedTileDoesNotMergeAgainInTheSameMove() {
        // y=1 merges (+4) into (0,0). y=2's tile slides to (0,1) and is blocked by the merged 4
        // (merged marker), so it does not merge again.
        val c = scripted(board = row0(2, 2, 4, 0))
        c.move(0)
        assertEquals(listOf(4, 4, 0, 0), c.snapshot().row(0))
        assertEquals(4L, c.snapshot().score)
    }

    @Test
    fun noOpMoveReportsNotMovedAndKeepsState() {
        val c = scripted(board = row0(8, 0, 0, 0))
        val before = c.snapshot()
        val r = c.move(3) // up: nothing can move
        assertFalse(r.moved)
        assertContentEquals(before.board, c.snapshot().board)
        assertEquals(before.score, c.snapshot().score)
        assertFalse(c.canUndo())
    }

    @Test
    fun threesMovesOneCellAndMergesOnePlusTwo() {
        // Threes: tile 1 is blocked by the edge; tile 2 merges into the 1 (mergeResult 3, score 3).
        val c = scripted(game = GameRules.GAME_THREES, board = row0(1, 2, 0, 0))
        c.move(0)
        assertEquals(listOf(3, 0, 0, 0), c.snapshot().row(0))
        assertEquals(3L, c.snapshot().score)
    }

    @Test
    fun reachingTheTargetLocksMovesUntilContinued() {
        // Classic 2048 target: 1024 + 1024 = 2048 on a left swipe. State goes 0 -> 1 (win pending).
        val persisted = mutableListOf<Long>()
        val c = GameController { persisted.add(it) }
        c.newGame(GameConfig(modeId = 4, modifiers = noSpawn, seed = 7L))
        c.loadBoardForTest(row0(1024, 1024, 0, 0), 0L, 0)
        val r = c.move(0)
        assertTrue(r.reachedTarget)
        assertTrue(r.highScorePersistRequested)
        assertEquals(2048L, c.snapshot().score)
        assertEquals(2048L, persisted.last())
        assertTrue(c.snapshot().isAwaitingWinChoice)
        assertFalse(c.move(2).moved) // blocked while awaiting the choice

        c.continueAfterWin() // state 2, target becomes 2^30
        assertTrue(c.snapshot().continuedPastWin)
        assertTrue(c.snapshot().canMove)
        assertTrue(c.move(2).moved)
    }

    @Test
    fun multipleSpawnsPerMoveAddOnePlusAdditional() {
        // One unconditional spawn, then additionalSpawnCount() = spawnsPerMove - 1 more.
        val mods = GameModifiers.builder().enableSpawnModifier(GameModifiers.SPAWN_MULTIPLE, true)
            .spawnsPerMove(3).build()
        val c = GameController()
        c.newGame(GameConfig(modeId = 4, modifiers = mods, seed = 99L))
        // Early moves always have empty cells, so exactly 3 spawns. Later, spawns stop at a full board.
        var changedMoves = 0
        for ((index, dir) in listOf(0, 1, 2, 3, 0, 1, 2, 3, 0, 2, 1, 3).withIndex()) {
            val r = c.move(dir)
            if (r.moved) {
                changedMoves++
                if (index < 4) assertEquals(3, r.spawnedTiles.size)
                assertTrue(r.spawnedTiles.size <= 3)
            }
        }
        assertTrue(changedMoves >= 4)
    }

    @Test
    fun seededGameIsDeterministicAcrossRuns() {
        val script = listOf(0, 3, 2, 1)
        fun run(): List<String> {
            val c = GameController()
            c.newGame(GameConfig(modeId = 4, seed = 20240601L))
            val trace = mutableListOf<String>()
            for (i in 0 until 400) {
                val snap = c.snapshot()
                if (snap.isGameOver) break
                val r = c.move(script[i % script.size])
                trace.add("${r.moved} ${snap.board.toList()} ${c.snapshot().score}")
            }
            trace.add("final ${c.snapshot().board.toList()} ${c.snapshot().score} ${c.snapshot().highScore}")
            return trace
        }
        val first = run()
        assertEquals(first, run())
        // Regression pin, recorded from a run of this controller (not derived by hand): seed
        // 20240601, classic 4x4, the 0,3,2,1 cycle until game over.
        val pinned = GameController().also { it.newGame(GameConfig(modeId = 4, seed = 20240601L)) }
        assertEquals(listOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2, 0, 0, 2, 0, 0), pinned.snapshot().board.toList())
        assertEquals(
            "final [2, 8, 32, 2, 16, 2, 16, 8, 8, 32, 4, 128, 2, 4, 64, 4] 1440 1440",
            first.last(),
        )
    }

    @Test
    fun undoRestoresPreviousPositionAndRedoesTheSameSpawns() {
        val c = GameController()
        c.newGame(GameConfig(modeId = 4, seed = 555L))
        val script = listOf(0, 1, 2, 3, 2, 0, 1)
        val snaps = mutableListOf(c.snapshot())
        for (d in script) {
            if (c.move(d).moved) snaps.add(c.snapshot())
        }
        val moves = snaps.size - 1
        assertTrue(moves >= 2)
        assertEquals(moves, c.cursor())
        // Undo back to the opening position one step at a time.
        for (k in moves - 1 downTo 0) {
            assertTrue(c.undo())
            assertContentEquals(snaps[k].board, c.snapshot().board)
            assertEquals(snaps[k].score, c.snapshot().score)
        }
        assertFalse(c.canUndo())
        assertTrue(c.canRedo())
        // Replaying the same direction after undo gives the same spawns (RNG rewound).
        val replay = c.move(script[0])
        assertTrue(replay.moved)
        assertContentEquals(snaps[1].board, c.snapshot().board)
    }

    @Test
    fun moveToBrowsesAndRedoesWithinTheRecordedFuture() {
        val c = GameController()
        c.newGame(GameConfig(modeId = 4, seed = 808L))
        val snaps = mutableListOf(c.snapshot())
        for (d in listOf(0, 2, 1, 3, 0, 2)) {
            if (c.move(d).moved) snaps.add(c.snapshot())
        }
        val n = snaps.size - 1
        assertTrue(c.moveTo(1))
        assertContentEquals(snaps[1].board, c.snapshot().board)
        assertTrue(c.moveTo(n))
        assertContentEquals(snaps[n].board, c.snapshot().board)
        assertFalse(c.moveTo(n + 1))
    }

    @Test
    fun gameOverIsDetectedOnlyWhenNoPlacementOrMergeRemains() {
        // Random seeded play until game over. At that point the board must be full with no
        // equal neighbours (no placement or merge), and no win is pending.
        val c = GameController()
        c.newGame(GameConfig(modeId = 4, seed = 31337L))
        // Strategy: take the first direction (from a rotating offset) that changes the board.
        var ended = false
        for (n in 0 until 5000) {
            var r: MoveResult? = null
            for (d in 0..3) {
                val attempt = c.move((n + d) % 4)
                if (attempt.moved) { r = attempt; break }
            }
            if (r == null) break
            if (r.gameOver) {
                ended = true
                val s = c.snapshot()
                assertTrue(s.board.all { it != 0 }, "game over requires a full board")
                for (row in 0 until s.rows) for (col in 0 until s.columns) {
                    val v = s.tileAt(row, col)
                    if (col + 1 < s.columns) assertTrue(v != s.tileAt(row, col + 1))
                    if (row + 1 < s.rows) assertTrue(v != s.tileAt(row + 1, col))
                }
                assertTrue(s.isGameOver)
                assertFalse(c.move(0).moved)
                break
            }
        }
        assertTrue(ended, "seeded play should reach game over")
    }

    @Test
    fun saveAndLoadResumesAnIdenticalFutureGame() {
        for (seeded in listOf(true, false)) {
            val original = GameController()
            original.newGame(GameConfig(modeId = 4, seed = 4242L, seeded = seeded))
            val prefix = listOf(0, 1, 0, 2, 3, 1, 2, 0, 3)
            for (d in prefix) original.move(d)
            original.undo()
            original.undo() // a save taken with a retained future
            val save = original.save()

            val resumed = GameController()
            resumed.load(save)
            assertEquals(original.cursor(), resumed.cursor())
            assertEquals(original.historyLength(), resumed.historyLength())
            assertContentEquals(original.snapshot().board, resumed.snapshot().board)
            assertEquals(original.snapshot().score, resumed.snapshot().score)

            val future = listOf(2, 2, 1, 0, 3, 1, 0, 2, 2, 3, 1, 0)
            for (d in future) {
                val a = original.move(d)
                val b = resumed.move(d)
                assertEquals(a.moved, b.moved)
                assertEquals(a.spawnedTiles.map { Triple(it.row, it.column, it.value) },
                    b.spawnedTiles.map { Triple(it.row, it.column, it.value) })
                assertContentEquals(original.snapshot().board, resumed.snapshot().board)
                assertEquals(original.snapshot().score, resumed.snapshot().score)
            }
            // The retained future is also identical: undo from the resumed game matches the original.
            assertTrue(original.undo() == resumed.undo())
            assertContentEquals(original.snapshot().board, resumed.snapshot().board)
        }
    }

    @Test
    fun saveBeforeAnyMoveHasNoJournalAndStillResumes() {
        val original = GameController()
        original.newGame(GameConfig(modeId = 4, seed = 9L))
        val save = original.save()
        assertEquals(0, save.journalPayload.size)
        val resumed = GameController()
        resumed.load(save)
        for (d in listOf(0, 1, 2, 3, 0)) {
            assertEquals(original.move(d).moved, resumed.move(d).moved)
            assertContentEquals(original.snapshot().board, resumed.snapshot().board)
        }
    }

    @Test
    fun blackjackAndOtherModesRunWithoutErrorAndSaveRoundTrips() {
        val games = listOf(
            GameRules.GAME_THREES, GameRules.GAME_FIBONACCI, GameRules.GAME_NEGATIVE, GameRules.GAME_BLACKJACK,
        )
        for (game in games) {
            val c = GameController()
            c.newGame(GameConfig(modeId = 4, game = game, seed = 12345L))
            for (i in 0 until 120) {
                if (c.snapshot().isGameOver) break
                c.move((i * 7 + i / 3) % 4)
            }
            val resumed = GameController()
            resumed.load(c.save())
            assertContentEquals(c.snapshot().board, resumed.snapshot().board)
            if (game == GameRules.GAME_THREES) {
                // Threes restore recalculates the score from the board (GameOptions.synchronizeRestoredThreesScore).
                assertEquals(GameRules.threesBoardScore(c.snapshot().board), resumed.snapshot().score)
            } else {
                assertEquals(c.snapshot().score, resumed.snapshot().score)
            }
            assertEquals(c.move(1).moved, resumed.move(1).moved)
            assertContentEquals(c.snapshot().board, resumed.snapshot().board)
        }
    }

    @Test
    fun customRectangularModeUsesRowsAndColumnsFromTheMode() {
        // Mode 34: columnsForMode = 3 (rows here), rowsForMode = 4 (columns here).
        val c = GameController()
        c.newGame(GameConfig(modeId = 34, seed = 77L))
        val s = c.snapshot()
        assertEquals(3, s.rows)
        assertEquals(4, s.columns)
        assertEquals(12, s.board.size)
    }
}
