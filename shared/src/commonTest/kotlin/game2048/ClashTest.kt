package game2048

import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Clash: Elements tiles that never convert; different elements merge only when the winner slides in. */
class ClashTest {
    private val clash = GameRules.GAME_CLASH
    private fun fire(v: Int) = GameRules.elementTile(v, GameRules.ELEMENT_FIRE)
    private fun water(v: Int) = GameRules.elementTile(v, GameRules.ELEMENT_WATER)
    private fun grass(v: Int) = GameRules.elementTile(v, GameRules.ELEMENT_GRASS)

    @AfterTest
    fun restore() {
        GameRules.configure(GameRules.GAME_2048)
        GameRules.configureModifiers(null)
        UndoJournal.setMaxUndoDepth(0)
    }

    private fun controller(seed: Long = 5): GameController {
        UndoJournal.setMaxUndoDepth(0)
        return GameController().apply { newGame(GameConfig(modeId = 0, game = clash, seed = seed, rngMode = SeededRandom.RNG_BOARD)) }
    }

    private fun movedRow(start: List<Int>, direction: Int = 0): Pair<List<Int>, MoveResult> {
        val g = controller()
        val board = IntArray(16).also { start.toIntArray().copyInto(it) }
        board[12] = water(1024) // a bystander in row 3: a left move leaves it where it is
        g.loadBoardForTest(board, 0L)
        val r = g.move(direction)
        val after = g.snapshot().board.copyOf()
        for (s in r.spawnedTiles) after[s.row * 4 + s.column] = 0
        return after.take(4) to r
    }

    @Test
    fun mergeRules() {
        // Mover first, stationary second.
        assertTrue(GameRules.canMerge(clash, null, fire(8), grass(8)))
        assertEquals(fire(16), GameRules.mergeResult(clash, null, fire(8), grass(8)))
        assertFalse(GameRules.canMerge(clash, null, grass(8), fire(8)), "the loser cannot merge into the winner")
        assertTrue(GameRules.canMerge(clash, null, water(8), fire(8)))
        assertTrue(GameRules.canMerge(clash, null, grass(8), water(8)))
        assertEquals(water(16), GameRules.mergeResult(clash, null, water(8), water(8)))
        assertFalse(GameRules.canMerge(clash, null, fire(8), grass(4)), "values must match")
        assertEquals(0, GameRules.conversionResult(clash, fire(8), grass(8)), "nothing converts")
        assertEquals("Clash", GameRules.gameName(clash))
        assertEquals("16", GameRules.tileLabel(clash, fire(16)))
        assertEquals(GameRules.tileColor(GameRules.GAME_ELEMENTS, fire(16)), GameRules.tileColor(clash, fire(16)))
    }

    @Test
    fun directionDecidesTheMerge() {
        // Direction 0 moves toward index 0: the tile at index 1 slides into the one at index 0.
        val (left, r) = movedRow(listOf(grass(8), fire(8), 0, 0), 0)
        assertEquals(listOf(fire(16), 0, 0, 0), left)
        assertEquals(16L, r.scoreGained)
        // The other way round the grass slides into the fire and just stops.
        val (right, r2) = movedRow(listOf(grass(8), fire(8), 0, 0), 2)
        assertEquals(listOf(0, 0, grass(8), fire(8)), right)
        assertEquals(0L, r2.scoreGained)
        // A loser that cannot move is not converted.
        val (stuck, r3) = movedRow(listOf(fire(8), grass(8), 0, 0), 0)
        assertEquals(listOf(fire(8), grass(8), 0, 0), stuck)
        assertFalse(r3.moved)
        // A merged tile is locked for the rest of the move.
        val (chain, _) = movedRow(listOf(grass(8), fire(8), fire(16), 0), 0)
        assertEquals(listOf(fire(16), fire(16), 0, 0), chain)
    }

    @Test
    fun aFullBoardWithAnEqualPairIsNotOverButOneWithoutIs() {
        // Equal neighbours always merge one way or the other, so only a board with none is over.
        val noPairs = IntArray(16) { i -> if ((i / 4 + i % 4) % 2 == 0) fire(2) else grass(4) }
        GameRules.configure(clash)
        assertFalse(UndoJournal(4, 4).hasLegalMove(noPairs))
        val g = controller()
        g.loadBoardForTest(noPairs.copyOf(), 0L)
        for (d in 0 until 4) assertFalse(g.move(d).moved)
        // Grass 4 next to Fire 4: only the Fire may slide in, but that is enough.
        val onePair = noPairs.copyOf().also { it[0] = fire(4) }
        assertTrue(UndoJournal(4, 4).also { GameRules.configure(clash) }.hasLegalMove(onePair))
        val h = controller()
        h.loadBoardForTest(onePair, 0L)
        assertTrue((0 until 4).any { h.move(it).moved })
    }

    @Test
    fun liveLoopResolverAndJournalAgree() {
        val random = Random(1010)
        val values = intArrayOf(0, 0, 0, fire(2), fire(4), water(2), water(4), grass(2), grass(4), fire(8), grass(8), water(8))
        var merges = 0
        repeat(600) {
            val start = IntArray(16) { values[random.nextInt(values.size)] }
            if (start.all { it == 0 }) start[0] = fire(2)
            val direction = random.nextInt(4)
            val g = controller()
            g.loadBoardForTest(start.copyOf(), 0L)
            val r = g.move(direction)
            val resolved = GameRules.moveWithFixedBlockers(start, 4, 4, direction, clash, GameModifiers.defaults())
            assertEquals(!resolved.contentEquals(start), r.moved, "moved, start ${start.toList()} dir $direction")
            if (!r.moved) return@repeat
            val live = g.snapshot().board.copyOf()
            for (s in r.spawnedTiles) live[s.row * 4 + s.column] = 0
            assertEquals(resolved.toList(), live.toList(), "resolver, start ${start.toList()} dir $direction")
            GameRules.configure(clash)
            val replay = start.copyOf()
            val outcome = UndoJournal(4, 4).applyMove(replay, direction)
            assertEquals(live.toList(), replay.toList(), "journal, start ${start.toList()} dir $direction")
            assertEquals(r.scoreGained, outcome.scoreGained)
            if (r.scoreGained > 0) merges++
        }
        assertTrue(merges > 150, "merges exercised: $merges")
    }

    @Test
    fun undoReplayAndSaveLoad() {
        val g = controller(77)
        val route = List(80) { (it * 3 + it / 4) % 4 }
        fun spawns(r: MoveResult) = r.spawnedTiles.map { Triple(it.row, it.column, it.value) }
        val first = route.map { g.move(it) }.filter { it.moved }.map(::spawns)
        val end = g.snapshot().board.copyOf()
        repeat(first.size) { assertTrue(g.undo()) }
        assertEquals(first, route.map { g.move(it) }.filter { it.moved }.map(::spawns))
        val resumed = GameController().also { it.load(g.save()) }
        assertTrue(end.contentEquals(resumed.snapshot().board))
        for (d in listOf(0, 1, 2, 3)) assertEquals(spawns(g.move(d)), spawns(resumed.move(d)))
    }
}
