package game2048

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [PlayTouch]: swipes, buttons and pressed flags. */
class PlayTouchTest {
    private val measurer = object : TextMeasurer {
        override fun measure(font: Int, size: Float, text: String): Float = if (text.length == 1) 53f else text.length * 20f
        override fun inkTopBottom(font: Int, size: Float, text: String): IntArray = intArrayOf(-30, 0)
    }
    private val screen = PlayScreen(1080, 2201, 1080, 2400, 2.625f, 4, 4, measurer)

    private class Game(
        override var inputOpen: Boolean = true,
        override var awaitingWinChoice: Boolean = false,
        override var targetActive: Boolean = true,
    ) : TouchGame

    private val boardY = 1200f

    @Test
    fun perEventThresholdFiresOnce() {
        val t = PlayTouch()
        val game = Game()
        t.down(300f, boardY, screen)
        assertEquals(emptyList(), t.move(324f, boardY, game)) // 24 px: below 25
        assertEquals(listOf(1), t.move(350f, boardY, game)) // 26 px: right
        assertEquals(emptyList(), t.move(400f, boardY, game)) // one fire per touch
        assertEquals(TouchAction.NONE, t.up(400f, boardY, screen, game))
    }

    @Test
    fun verticalIsTestedBeforeHorizontalAndBothCanFire() {
        val t = PlayTouch()
        t.down(300f, boardY, screen)
        // dx = dy = 30: Down (|dy| >= |dx|) and Right (|dx| >= |dy|) in the same event, Down first.
        assertEquals(listOf(2, 1), t.move(330f, boardY + 30f, Game()))
    }

    @Test
    fun accumulatedDistanceFires() {
        val t = PlayTouch()
        t.down(300f, boardY, screen)
        var x = 300f
        var fired = emptyList<Int>()
        while (fired.isEmpty() && x > 0f) {
            x -= 20f
            fired = t.move(x, boardY, Game())
        }
        assertEquals(listOf(3), fired)
        assertEquals(40f, x) // 260 px from the anchor: the first step past -250
    }

    @Test
    fun closedGateOnlyTracksThePoint() {
        val t = PlayTouch()
        val game = Game(inputOpen = false)
        t.down(300f, boardY, screen)
        assertEquals(emptyList(), t.move(400f, boardY, game))
        game.inputOpen = true
        // The previous point followed the finger, so the next small step does not fire.
        assertEquals(emptyList(), t.move(410f, boardY, game))
        assertEquals(listOf(1), t.move(440f, boardY, game))
    }

    @Test
    fun touchStartingOnAButtonNeverSwipes() {
        val t = PlayTouch()
        t.down(950f, 550f, screen) // new-game button
        assertEquals(emptyList(), t.move(500f, 550f, Game()))
        assertEquals(TouchAction.NONE, t.up(500f, 550f, screen, Game()))
    }

    @Test
    fun buttonsAndPressedFlags() {
        val t = PlayTouch()
        // Every button starts drawn pressed until a touch ends.
        assertTrue(t.refreshPressed && t.undoPressed && t.starPressed)
        t.down(950f, 550f, screen)
        assertEquals(TouchAction.REFRESH, t.up(950f, 550f, screen, Game()))
        assertFalse(t.refreshPressed || t.undoPressed || t.starPressed)
        t.down(780f, 550f, screen)
        assertTrue(t.undoPressed)
        assertEquals(TouchAction.UNDO, t.up(780f, 550f, screen, Game()))
        t.down(80f, 550f, screen)
        assertEquals(TouchAction.STAR, t.up(80f, 550f, screen, Game()))
    }

    @Test
    fun tapOnBoardContinuesAfterWin() {
        val t = PlayTouch()
        val game = Game(inputOpen = false, awaitingWinChoice = true)
        t.down(500f, boardY, screen)
        assertEquals(TouchAction.CONTINUE, t.up(500f, boardY, screen, game))
        game.targetActive = false // "For now…" prompt: no continue
        t.down(500f, boardY, screen)
        assertEquals(TouchAction.NONE, t.up(500f, boardY, screen, game))
    }

    @Test
    fun notListeningIgnoresEverything() {
        val t = PlayTouch()
        t.listening = false
        t.down(950f, 550f, screen)
        assertEquals(TouchAction.NONE, t.up(950f, 550f, screen, Game()))
        assertTrue(t.refreshPressed)
    }
}
