package game2048

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** [GameController.restoreOnStart]: the screen-start restore of the live run. */
class RestoreOnStartTest {
    @AfterTest
    fun reset() {
        GameRules.configure(GameRules.GAME_2048)
        GameRules.configureModifiers(null)
    }

    private fun play(game: Int, moves: Int): GameController {
        val c = GameController()
        c.newGame(GameConfig(modeId = BoardDimensions.modeFor(4, 4), game = game, seed = 42L))
        var d = 0
        repeat(moves) { c.move(d); d = (d + 1) % 4 }
        return c
    }

    @Test
    fun restoreOnStartPlaysOnLikeARelaunch() {
        for (game in listOf(GameRules.GAME_2048, GameRules.GAME_THREES, GameRules.GAME_FIBONACCI, GameRules.GAME_NEGATIVE)) {
            val live = play(game, 12)
            val relaunched = GameController().apply { load(live.save()) }
            live.restoreOnStart()
            assertContentEquals(relaunched.snapshot().board, live.snapshot().board, "game $game board")
            assertEquals(relaunched.snapshot().score, live.snapshot().score, "game $game score")
            repeat(10) { i ->
                val d = (i * 3) % 4
                assertEquals(relaunched.move(d).moved, live.move(d).moved)
                assertContentEquals(relaunched.snapshot().board, live.snapshot().board, "game $game after move $i")
            }
        }
    }

    @Test
    fun threesScoreBecomesTheBoardScore() {
        val live = play(GameRules.GAME_THREES, 12)
        live.restoreOnStart()
        assertEquals(GameRules.threesBoardScore(live.snapshot().board), live.snapshot().score)
    }
}
