package game2048

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The three seed options: [SeededRandom.RNG_BOARD] (set or random seed) and [SeededRandom.RNG_FRESH]. */
class SeedModesTest {
    private val savedEntropy = SeededRandom.entropy

    @AfterTest
    fun restore() {
        SeededRandom.entropy = savedEntropy
        UndoJournal.setMaxUndoDepth(0)
    }

    private fun game(seed: Long, rng: Int, spawnMode: Int = SeededRandom.MODE_RANDOM, mode: Int = 4): GameController {
        UndoJournal.setMaxUndoDepth(0)
        return GameController().apply {
            newGame(GameConfig(modeId = mode, seed = seed, rngMode = rng, spawnMode = spawnMode))
        }
    }

    private fun spawns(r: MoveResult) = r.spawnedTiles.map { Triple(it.row, it.column, it.value) }

    /** Plays [directions], skipping blocked ones; returns the spawns of each accepted move. */
    private fun play(g: GameController, directions: List<Int>): List<List<Triple<Int, Int, Int>>> =
        directions.map { g.move(it) }.filter { it.moved }.map(::spawns)

    private val route = listOf(0, 1, 2, 3, 0, 2, 1, 3, 0, 0, 2, 1, 3, 3, 2, 0, 1, 2, 3, 1)

    @Test
    fun sameSeedSameMovesSameGame() {
        val a = game(42, SeededRandom.RNG_BOARD)
        val b = game(42, SeededRandom.RNG_BOARD)
        assertTrue(a.snapshot().board.contentEquals(b.snapshot().board))
        assertEquals(play(a, route), play(b, route))
        assertTrue(a.snapshot().board.contentEquals(b.snapshot().board))
    }

    @Test
    fun undoingSeveralMovesAndReplayingThemGivesTheSameSpawns() {
        val g = game(7, SeededRandom.RNG_BOARD)
        val first = play(g, route)
        val boardAfter = g.snapshot().board.copyOf()
        val moves = first.size
        repeat(moves) { assertTrue(g.undo()) }
        assertEquals(first, play(g, route))
        assertTrue(boardAfter.contentEquals(g.snapshot().board))
    }

    @Test
    fun aDifferentMoveAfterAnUndoRerollsTheSpawn() {
        // Over many seeds, a different direction from the same position must not keep reusing the
        // same draw (which RNG_STREAM does): the spawned value or its place in the empty
        // list changes in most positions.
        var differ = 0
        var trials = 0
        for (seed in 1L..60L) {
            for (rng in listOf(SeededRandom.RNG_STREAM, SeededRandom.RNG_BOARD)) {
                val g = game(seed, rng)
                val a = g.move(0)
                if (!a.moved) continue
                g.undo()
                val b = g.move(2)
                if (!b.moved) continue
                val ia = emptyIndex(g, a)
                val ib = emptyIndex(g, b)
                if (rng == SeededRandom.RNG_STREAM) {
                    // RNG_STREAM: the same draw picks the same index and value.
                    assertEquals(a.spawnedTiles[0].value, b.spawnedTiles[0].value)
                } else {
                    trials++
                    if (ia != ib || a.spawnedTiles[0].value != b.spawnedTiles[0].value) differ++
                }
            }
        }
        assertTrue(trials > 30 && differ > trials * 2 / 3, "differ $differ of $trials")
    }

    /** Index of the spawned cell among the board's empty cells before the spawn (rank in row-major order). */
    private fun emptyIndex(g: GameController, r: MoveResult): Int {
        val s = g.snapshot()
        val t = r.spawnedTiles[0]
        val cell = t.row * s.columns + t.column
        var rank = 0
        for (i in 0 until cell) if (s.board[i] == 0) rank++
        return rank
    }

    @Test
    fun boardKeyDependsOnTheBoardAlone() {
        SeededRandom.configure(true, 99, rng = SeededRandom.RNG_BOARD)
        val boardA = intArrayOf(2, 0, 0, 0, 0, 4, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2)
        val boardB = intArrayOf(0, 0, 0, 2, 0, 0, 4, 0, 0, 0, 0, 0, 2, 0, 0, 0)
        SeededRandom.beginSpawnBatch(boardA)
        val x = SeededRandom.nextDouble()
        SeededRandom.nextDouble()
        SeededRandom.beginSpawnBatch(boardA)
        assertEquals(x, SeededRandom.nextDouble())
        SeededRandom.beginSpawnBatch(boardB)
        assertNotEquals(x, SeededRandom.nextDouble())
        SeededRandom.configure(true, 100, rng = SeededRandom.RNG_BOARD)
        SeededRandom.beginSpawnBatch(boardA)
        assertNotEquals(x, SeededRandom.nextDouble())
    }

    @Test
    fun randomModeRerollsAfterAnUndo() {
        val source = kotlin.random.Random(5)
        SeededRandom.entropy = { source.nextLong() }
        val g = game(0, SeededRandom.RNG_FRESH)
        val seen = HashSet<Triple<Int, Int, Int>>()
        var moved = 0
        repeat(20) {
            val r = g.move(0).takeIf { it.moved } ?: g.move(2)
            if (r.moved) {
                moved++
                seen += spawns(r)[0]
                g.undo()
            }
        }
        assertTrue(moved >= 10)
        assertTrue(seen.size > 1, "undo did not reroll: $seen")
    }

    @Test
    fun randomModeOpeningsDiffer() {
        val source = kotlin.random.Random(9)
        SeededRandom.entropy = { source.nextLong() }
        val openings = (1..8).map { game(0, SeededRandom.RNG_FRESH).snapshot().board.toList() }.toSet()
        assertTrue(openings.size > 1)
    }

    @Test
    fun saveAndLoadKeepTheBoardKeyedReplay() {
        val g = game(1234, SeededRandom.RNG_BOARD)
        play(g, route.take(6))
        val save = g.save()
        assertEquals(SeededRandom.RNG_BOARD, save.metadata.rngMode)
        val expected = play(g, route.drop(6))
        val h = GameController().apply { load(save) }
        assertEquals(expected, play(h, route.drop(6)))
    }

    @Test
    fun scheduledFoursKeepTheirCadence() {
        // 8x8 so the board does not fill: after the opening, every fifth placement is a 4.
        val g = game(3, SeededRandom.RNG_BOARD, SeededRandom.MODE_FOUR_EVERY_FIFTH, mode = 8)
        val values = ArrayList<Int>()
        var d = 0
        while (values.size < 40) {
            val r = g.move(d % 4)
            d++
            values += r.spawnedTiles.map { it.value }
            if (d > 400) break
        }
        val fours = values.withIndex().filter { it.value == 4 }.map { it.index }
        assertTrue(fours.size >= 7, "fours at $fours")
        for (i in 1 until fours.size) assertEquals(5, fours[i] - fours[i - 1], "fours at $fours")
    }
}
