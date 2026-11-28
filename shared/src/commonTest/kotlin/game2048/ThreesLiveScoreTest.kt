package game2048

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Threes live-play score, seed 42, 4x4 Threes, continuous play with no relaunch, against a
 * reference score table.
 *
 * Live Threes score accumulates the merge gain of each merge (mergeScoreGain). Restoring a saved game
 * recalculates the score from the board instead.
 */
class ThreesLiveScoreTest {
    private var savedUndoDepth = -1

    @BeforeTest
    fun setUp() {
        savedUndoDepth = UndoJournal.getMaxUndoDepth()
        UndoJournal.setMaxUndoDepth(0) // scenario undo: 0 (unlimited)
    }

    @AfterTest
    fun tearDown() {
        UndoJournal.setMaxUndoDepth(savedUndoDepth)
        GameRules.configure(GameRules.GAME_2048)
        GameRules.configureModifiers(null)
    }

    private val directions = listOf(0, 2, 1, 0, 3, 3, 1, 0, 3, 1, 2, 1) // steps 1..12
    private val liveScores = listOf(9L, 9L, 9L, 12L, 15L, 18L, 27L, 27L, 36L, 36L, 39L, 42L, 45L) // steps 0..12

    private fun startThrees(): GameController {
        val c = GameController()
        c.newGame(GameConfig(modeId = 4, game = GameRules.GAME_THREES, seed = 42L, spawnMode = 1))
        return c
    }

    @Test
    fun liveScoresStepByStep() {
        val c = startThrees()
        assertEquals(liveScores[0], c.snapshot().score, "opening score")
        directions.forEachIndexed { i, d ->
            c.move(d)
            assertEquals(liveScores[i + 1], c.snapshot().score, "score after step ${i + 1} (direction $d)")
        }
    }

    @Test
    fun boardAfterStep12MatchesReferenceBoard() {
        val c = startThrees()
        directions.forEach { c.move(it) }
        // Screen rows of the reference board. GameSnapshot.tileAt(row, column) indexes the
        // engine's board, so screen (row r, column c) is tileAt(c, r).
        val s = c.snapshot()
        val screen = (0 until 4).map { r -> (0 until 4).map { col -> s.tileAt(col, r) } }
        assertEquals(
            listOf(listOf(0, 0, 1, 0), listOf(0, 2, 3, 1), listOf(0, 12, 6, 3), listOf(3, 2, 6, 3)),
            screen,
        )
    }

    @Test
    fun restoreRecalculatesScoreFromBoardAndKeepsHighScore() {
        val c = startThrees()
        directions.forEach { c.move(it) }
        assertEquals(45L, c.snapshot().score)
        val highBefore = c.snapshot().highScore
        // Board sum of scoreValue after step 12: 3 x4 (12) + 6 x2 (18) + 12 (27) = 57.
        val restored = GameController()
        restored.load(c.save())
        assertEquals(57L, restored.snapshot().score, "restored score (a relaunch shows 57)")
        assertEquals(highBefore, restored.snapshot().highScore, "restore does not raise the high score")
    }
}
