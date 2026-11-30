package game2048

import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Light and Prism: coloured light that mixes into white, and levels up. */
class LightTest {
    private val light = GameRules.GAME_LIGHT
    private val prism = GameRules.GAME_PRISM
    private fun t(mask: Int, level: Int = 1) = GameRules.lightTile(mask, level)
    private val red = 1; private val green = 2; private val blue = 4
    private val yellow = 3; private val cyan = 6; private val magenta = 5; private val white = 7

    @AfterTest
    fun restore() {
        GameRules.configure(GameRules.GAME_2048)
        GameRules.configureModifiers(null)
        UndoJournal.setMaxUndoDepth(0)
    }

    private fun controller(game: Int, seed: Long = 7): GameController {
        UndoJournal.setMaxUndoDepth(0)
        return GameController().apply { newGame(GameConfig(modeId = 0, game = game, seed = seed, rngMode = SeededRandom.RNG_BOARD)) }
    }

    @Test
    fun primariesMakeSecondariesAndSecondariesMakeWhite() {
        for (g in listOf(light, prism)) {
            assertEquals(t(yellow), GameRules.mergeResult(g, null, t(red), t(green)))
            assertEquals(t(cyan), GameRules.mergeResult(g, null, t(blue), t(green)))
            assertEquals(t(magenta), GameRules.mergeResult(g, null, t(red), t(blue)))
            assertEquals(t(white), GameRules.mergeResult(g, null, t(yellow), t(cyan)))
            assertEquals(t(white), GameRules.mergeResult(g, null, t(magenta), t(yellow)))
            assertEquals(t(white, 2), GameRules.mergeResult(g, null, t(white), t(white)))
            // Forbidden: a primary with a secondary (no shortcut to white), and white with a colour.
            assertFalse(GameRules.canMerge(g, null, t(yellow), t(blue)))
            assertFalse(GameRules.canMerge(g, null, t(red), t(yellow)))
            assertFalse(GameRules.canMerge(g, null, t(white), t(cyan)))
            // Different levels never merge.
            assertFalse(GameRules.canMerge(g, null, t(white), t(white, 2)))
        }
    }

    @Test
    fun onlyPrismLevelsUpColours() {
        assertFalse(GameRules.canMerge(light, null, t(red), t(red)))
        assertFalse(GameRules.canMerge(light, null, t(yellow), t(yellow)))
        assertEquals(t(red, 2), GameRules.mergeResult(prism, null, t(red), t(red)))
        assertEquals(t(yellow, 3), GameRules.mergeResult(prism, null, t(yellow, 2), t(yellow, 2)))
        // Colours mix at their own level.
        assertEquals(t(yellow, 2), GameRules.mergeResult(prism, null, t(red, 2), t(green, 2)))
        assertFalse(GameRules.canMerge(prism, null, t(red, 2), t(green)))
    }

    @Test
    fun labelsColoursValuesAndTheWin() {
        assertEquals("1", GameRules.tileLabel(light, t(red)))
        assertEquals("3", GameRules.tileLabel(light, t(white, 3)))
        val fills = (1..7).map { GameRules.tileColor(light, t(it)) }.toSet()
        assertEquals(7, fills.size, "every colour has its own fill")
        assertEquals(GameRules.tileColor(light, t(white)), GameRules.tileColor(light, t(white, 5)), "the fill is the colour itself")
        // Values double with every merge, so merges score like 2048.
        assertEquals(1, GameRules.lightValue(t(red)))
        assertEquals(2, GameRules.lightValue(t(cyan)))
        assertEquals(4, GameRules.lightValue(t(white)))
        assertEquals(8, GameRules.lightValue(t(white, 2)))
        assertEquals(4L, GameRules.mergeScoreGain(light, t(white)))
        // Only white counts for the win: white 8 in Light and white 5 in Prism count as 2048.
        assertEquals(2048, GameRules.victoryValue(light, t(white, 8)))
        assertEquals(1024, GameRules.victoryValue(light, t(white, 7)))
        assertEquals(2048, GameRules.victoryValue(prism, t(white, 5)))
        assertEquals(0, GameRules.victoryValue(prism, t(red, 20)))
    }

    @Test
    fun spawnsArePrimariesFavouringWhatTheBoardLacks() {
        val grid = arrayOf(intArrayOf(t(red), t(red), t(red), t(green)), IntArray(4), IntArray(4), IntArray(4))
        val counts = IntArray(8)
        for (i in 0 until 1000) counts[GameRules.lightMask(GameRules.lightSpawn((i + 0.5) / 1000, grid))]++
        assertEquals(1000, counts[red] + counts[green] + counts[blue], "only primaries spawn")
        assertTrue(counts[blue] > counts[green] && counts[green] > counts[red], "blue is missing most: ${counts.toList()}")
        val g = controller(light)
        var d = 0
        repeat(200) {
            val r = g.move(d++ % 4)
            for (s in r.spawnedTiles) assertTrue(GameRules.lightMask(s.value) in listOf(red, green, blue) && GameRules.lightLevel(s.value) == 1)
            if (r.gameOver) return@repeat
        }
    }

    @Test
    fun liveLoopAndJournalAgreeAndAFullBoardWithoutPairsIsOver() {
        val random = Random(808)
        for (g in listOf(light, prism)) {
            val values = intArrayOf(0, 0, 0, t(red), t(green), t(blue), t(yellow), t(cyan), t(magenta), t(white), t(white, 2), t(red, 2))
            repeat(400) {
                val start = IntArray(16) { values[random.nextInt(values.size)] }
                val direction = random.nextInt(4)
                val c = controller(g)
                c.loadBoardForTest(start.copyOf(), 0L)
                val r = c.move(direction)
                if (!r.moved) return@repeat
                val live = c.snapshot().board.copyOf()
                for (s in r.spawnedTiles) live[s.row * 4 + s.column] = 0
                GameRules.configure(g)
                val replay = start.copyOf()
                val outcome = UndoJournal(4, 4).applyMove(replay, direction)
                assertEquals(live.toList(), replay.toList(), "game $g start ${start.toList()} dir $direction")
                assertEquals(r.scoreGained, outcome.scoreGained)
            }
        }
        // Rows of red/yellow and blue/magenta: no neighbours can merge in Light, so the game is over.
        val stuck = IntArray(16) { i -> if ((i / 4 + i % 4) % 2 == 0) t(red) else t(yellow) }
        val c = controller(light)
        c.loadBoardForTest(stuck, 0L)
        for (d in 0 until 4) assertFalse(c.move(d).moved)
        GameRules.configure(light)
        assertFalse(UndoJournal(4, 4).hasLegalMove(stuck))
    }

    @Test
    fun undoReplayAndSaveLoad() {
        for (g in listOf(light, prism)) {
            val c = controller(g, 31)
            val route = List(60) { (it * 5 + it / 3) % 4 }
            fun spawns(r: MoveResult) = r.spawnedTiles.map { Triple(it.row, it.column, it.value) }
            val first = route.map { c.move(it) }.filter { it.moved }.map(::spawns)
            val end = c.snapshot().board.copyOf()
            repeat(first.size) { assertTrue(c.undo()) }
            val again = route.map { c.move(it) }.filter { it.moved }.map(::spawns)
            assertEquals(first, again)
            val resumed = GameController().also { it.load(c.save()) }
            assertTrue(end.contentEquals(resumed.snapshot().board))
            for (d in listOf(0, 1, 2, 3)) assertEquals(spawns(c.move(d)), spawns(resumed.move(d)))
        }
    }
}
