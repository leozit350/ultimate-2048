package game2048

import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Elements: same-element merges, and conversions around the Fire > Grass > Water > Fire cycle. */
class ElementsTest {
    private val el = GameRules.GAME_ELEMENTS

    @AfterTest
    fun restore() {
        GameRules.configure(GameRules.GAME_2048)
        GameRules.configureModifiers(null)
        GameRules.elementsConversionNeedsEqualOrLower = true
        UndoJournal.setMaxUndoDepth(0)
    }

    private fun fire(v: Int) = GameRules.elementTile(v, GameRules.ELEMENT_FIRE)
    private fun water(v: Int) = GameRules.elementTile(v, GameRules.ELEMENT_WATER)
    private fun grass(v: Int) = GameRules.elementTile(v, GameRules.ELEMENT_GRASS)

    @Test
    fun encodingMergesAndTheCycle() {
        assertEquals(8, GameRules.elementValue(fire(8)))
        assertEquals(GameRules.ELEMENT_WATER, GameRules.elementOf(water(64)))
        assertEquals("16", GameRules.tileLabel(el, grass(16)))
        assertTrue(GameRules.canMerge(el, null, fire(8), fire(8)))
        assertEquals(fire(16), GameRules.mergeResult(el, null, fire(8), fire(8)))
        assertFalse(GameRules.canMerge(el, null, fire(8), water(8)))
        assertFalse(GameRules.canMerge(el, null, fire(8), fire(4)))
        // Fire beats Grass, Grass beats Water, Water beats Fire.
        assertTrue(GameRules.elementBeats(GameRules.ELEMENT_FIRE, GameRules.ELEMENT_GRASS))
        assertTrue(GameRules.elementBeats(GameRules.ELEMENT_GRASS, GameRules.ELEMENT_WATER))
        assertTrue(GameRules.elementBeats(GameRules.ELEMENT_WATER, GameRules.ELEMENT_FIRE))
        assertFalse(GameRules.elementBeats(GameRules.ELEMENT_GRASS, GameRules.ELEMENT_FIRE))
        assertFalse(GameRules.elementBeats(GameRules.ELEMENT_FIRE, GameRules.ELEMENT_FIRE))
        // Conversion keeps the defender's value; a bigger defender is safe.
        assertEquals(fire(8), GameRules.conversionResult(el, fire(8), grass(8)))
        assertEquals(fire(4), GameRules.conversionResult(el, fire(8), grass(4)))
        assertEquals(0, GameRules.conversionResult(el, fire(4), grass(8)))
        assertEquals(0, GameRules.conversionResult(el, grass(8), fire(8)))
        assertEquals(0, GameRules.conversionResult(GameRules.GAME_2048, 8, 8))
        // The playtest switch lets any tile convert a tile it beats.
        GameRules.elementsConversionNeedsEqualOrLower = false
        assertEquals(fire(8), GameRules.conversionResult(el, fire(2), grass(8)))
        // Elements count as their number for the win target, and score their number.
        assertEquals(2048, GameRules.victoryValue(el, water(2048)))
        assertEquals(16L, GameRules.mergeScoreGain(el, fire(16)))
        // Palettes differ by element.
        assertTrue(GameRules.tileColor(el, fire(8)) != GameRules.tileColor(el, water(8)))
    }

    private fun controller(): GameController {
        UndoJournal.setMaxUndoDepth(0)
        return GameController().apply { newGame(GameConfig(modeId = 4, game = el, seed = 11, rngMode = SeededRandom.RNG_BOARD)) }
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
    fun lineCases() {
        val g = controller()
        // Direction 0 moves toward index 0 of each engine row.
        val cases = listOf(
            // Fire slides into Grass and converts it; the attacker stops next to it.
            intArrayOf(grass(8), fire(8), 0, 0) to intArrayOf(fire(8), fire(8), 0, 0),
            intArrayOf(grass(8), 0, 0, fire(8)) to intArrayOf(fire(8), fire(8), 0, 0),
            // A converted tile is locked for this move: the next tile neither merges with it nor converts it.
            intArrayOf(grass(8), fire(8), fire(8), 0) to intArrayOf(fire(8), fire(16), 0, 0),
            // The attacker that just stopped is not locked: Water converts it in turn.
            intArrayOf(grass(8), fire(8), water(8), 0) to intArrayOf(fire(8), water(8), water(8), 0),
            // A loser just stops; a bigger defender is safe.
            intArrayOf(fire(8), grass(8), 0, 0) to intArrayOf(fire(8), grass(8), 0, 0),
            intArrayOf(grass(16), fire(8), 0, 0) to intArrayOf(grass(16), fire(8), 0, 0),
            // A merged tile is locked too.
            intArrayOf(grass(4), grass(4), fire(8), 0) to intArrayOf(grass(8), fire(8), 0, 0),
            // Chains go around the cycle: Water converts Fire, then Grass converts the Water attacker.
            intArrayOf(fire(4), water(4), grass(4), 0) to intArrayOf(water(4), grass(4), grass(4), 0),
        )
        for ((line, expected) in cases) {
            val start = IntArray(16).also { line.copyInto(it) }
            start[15] = fire(64)
            val (board, _) = movedBoard(g, start, 0)
            assertEquals(expected.toList(), board.take(4), "line ${line.toList()}")
        }
    }

    @Test
    fun aConversionIsAMoveAndScoresNothing() {
        val g = controller()
        val start = IntArray(16)
        start[0] = grass(8); start[1] = fire(8); start[15] = water(64)
        val (board, r) = movedBoard(g, start, 0)
        assertTrue(r.moved, "a conversion with no tile moving still counts as a move")
        assertEquals(0L, r.scoreGained)
        assertEquals(fire(8), board[0])
        val conversion = r.motions.single { it.merged }
        assertEquals(0, conversion.sourceCell)
        assertEquals(0, conversion.destinationCell)
        assertEquals(grass(8), conversion.tileValue)
    }

    /** A full checkerboard of Fire 2s and 4s, with one cell replaced. */
    private fun fullBoard(at1: Int) = IntArray(16) { if ((it + it / 4) % 2 == 0) fire(2) else fire(4) }.also { it[1] = at1 }

    @Test
    fun aFullBoardWhereOnlyConversionsRemainIsOver() {
        // Water 4 can convert its Fire 2 neighbours, but no two neighbours share a value, so no merge
        // can ever happen: the conversion move ends the game.
        val g = controller()
        g.loadBoardForTest(fullBoard(water(4)), 0L)
        val r = (0 until 4).map { g.move(it) }.first { it.moved }
        assertTrue(r.gameOver, "only conversions are left")
        assertTrue(g.snapshot().isGameOver)
        assertFalse(UndoJournal(4, 4).also { GameRules.configure(el) }.hasLegalMove(fullBoard(water(4))))
    }

    @Test
    fun aFullBoardWithEqualNeighboursOfDifferentElementsIsNotOver() {
        // Water 2 next to Fire 2s: one conversion makes a mergeable pair, so the game goes on.
        val g = controller()
        g.loadBoardForTest(fullBoard(water(2)), 0L)
        val r = (0 until 4).map { g.move(it) }.first { it.moved }
        assertFalse(r.gameOver)
        assertTrue(UndoJournal(4, 4).also { GameRules.configure(el) }.hasLegalMove(fullBoard(water(2))))
        // After that conversion a real merge is available.
        assertTrue((0 until 4).any { g.move(it).scoreGained > 0 })
    }

    @Test
    fun aFullBoardWithNoInteractionIsOver() {
        val board = IntArray(16) { if ((it + it / 4) % 2 == 0) fire(2) else fire(4) }
        GameRules.configure(el)
        assertFalse(UndoJournal(4, 4).hasLegalMove(board))
        val g = controller()
        g.loadBoardForTest(board.copyOf(), 0L)
        for (d in 0 until 4) assertFalse(g.move(d).moved, "fire-only checkerboard is stuck")
    }

    @Test
    fun liveLoopJournalReplayAndLineResolverAgree() {
        val random = Random(2027)
        GameRules.configure(el)
        GameRules.configureModifiers(null)
        val journal = UndoJournal(4, 4)
        val values = intArrayOf(0, 0, 0, fire(2), fire(4), water(2), water(4), grass(2), grass(4), fire(8), grass(8), water(16))
        var interactions = 0
        repeat(500) {
            val start = IntArray(16) { values[random.nextInt(values.size)] }
            if (start.all { it == 0 }) start[0] = fire(2)
            val direction = random.nextInt(4)
            val (live, result) = movedBoard(controller(), start, direction)
            GameRules.configure(el)
            if (!result.moved) return@repeat
            if (result.motions.any { it.merged }) interactions++
            val replay = start.copyOf()
            val outcome = journal.applyMove(replay, direction)
            assertEquals(live.toList(), replay.toList(), "journal, start ${start.toList()} dir $direction")
            assertEquals(result.scoreGained, outcome.scoreGained, "journal score, start ${start.toList()}")
            val segment = GameRules.moveWithFixedBlockers(start, 4, 4, direction, el, GameModifiers.defaults())
            assertEquals(live.toList(), segment.toList(), "line resolver, start ${start.toList()} dir $direction")
        }
        assertTrue(interactions > 100, "enough merges and conversions were exercised: $interactions")
    }

    @Test
    fun spawnsAreTwosAndFoursOfEveryElement() {
        val g = controller()
        val seen = HashSet<Pair<Int, Int>>()
        var d = 0
        repeat(300) {
            val r = g.move(d++ % 4)
            for (t in r.spawnedTiles) seen += GameRules.elementValue(t.value) to GameRules.elementOf(t.value)
            if (r.gameOver) return@repeat
        }
        assertEquals(setOf(0, 1, 2), seen.map { it.second }.toSet())
        assertTrue(seen.all { it.first == 2 || it.first == 4 })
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
        // A save restores the same run.
        val resumed = GameController().also { it.load(g.save()) }
        assertTrue(end.contentEquals(resumed.snapshot().board))
    }

    @Test
    fun specialCellsAreOffInElements() {
        val g = GameController()
        val modifiers = GameModifiers.builder().enableSpecial(GameModifiers.TILE_BLOCKER, true).build()
        g.newGame(GameConfig(modeId = 4, game = el, seed = 3, modifiers = modifiers))
        assertEquals(GameModifiers.defaults().encode(), GameModifiers.decode(g.save().metadata.modifiersEncoded).encode())
    }

    @Test
    fun conversionAnimationShowsTheOldElementThenTheNew() {
        val g = controller()
        val start = IntArray(16)
        start[0] = grass(8); start[2] = fire(8); start[15] = water(64)
        g.loadBoardForTest(start, 0L)
        val r = g.move(0)
        val board = g.snapshot().board
        assertEquals(fire(8), board[0])
        val animator = BoardAnimator(4, 4)
        animator.onSwipe(r, gateOpen = true, nowNs = 0L)
        val layout = BoardLayout(480, 800, 4, 4, CellMetrics(97, 9))
        fun drawnAt(t: Long): List<Int> {
            val values = ArrayList<Int>()
            animator.drawTiles(board, layout) { v, l, _, rr, _ -> if (rr - l >= 90) values += v }
            animator.endFrame(t)
            return values
        }
        val sliding = drawnAt(50_000_000L)
        assertTrue(grass(8) in sliding, "the defender keeps its old element while the attacker slides: $sliding")
        drawnAt(100_000_000L)
        val popped = drawnAt(120_000_000L)
        assertFalse(grass(8) in popped, "after the slide the defender shows its new element: $popped")
        assertEquals(2, popped.count { it == fire(8) }, "converted defender and attacker: $popped")
    }
}
