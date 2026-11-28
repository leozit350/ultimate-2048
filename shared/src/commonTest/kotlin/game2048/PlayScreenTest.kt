package game2048

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Layout of [PlayScreen] against reference measurements on a 1080 x 2400, 420 dpi phone, game view
 * 1080 x 2201. Text widths are Android's `Paint.measureText` values for the strings involved.
 */
class PlayScreenTest {
    private val referenceWidths = mapOf(
        "c3717|HIGH SCORE" to 216f, "c3717|SCORE" to 115f,
        "r5300|0" to 30f, "r5300|292" to 90f,
        "a5700|" to 53f, "a5700|" to 53f,
        "a5700| Leaderboard" to 387f, "a5700| Settings" to 271f,
    )

    private val measurer = object : TextMeasurer {
        override fun measure(font: Int, size: Float, text: String): Float {
            val key = "${"cra"[font]}${kotlin.math.round(size * 100).toInt()}|$text"
            return referenceWidths[key] ?: (text.length * size * 0.55f)
        }

        override fun inkTopBottom(font: Int, size: Float, text: String): IntArray =
            intArrayOf(-(size * 0.7f).toInt(), 0)
    }

    private class Recorder : ScreenCanvas {
        val rects = ArrayList<List<Int>>()
        val texts = ArrayList<Pair<String, Pair<Float, Float>>>()
        override fun fill(argb: Int) {}
        override fun roundRect(left: Int, top: Int, right: Int, bottom: Int, radius: Float, argb: Int) {
            rects += listOf(left, top, right, bottom)
        }
        override fun oval(left: Int, top: Int, right: Int, bottom: Int, fill: Int, stroke: Int, strokeWidth: Float) {
            rects += listOf(left, top, right, bottom)
        }
        override fun text(text: String, x: Float, y: Float, font: Int, size: Float, argb: Int, align: Int) {
            texts += text to (x to y)
        }
        override fun tile(value: Int, left: Int, top: Int, right: Int, bottom: Int) {}
        override fun beginLayer(alpha: Int, left: Int, top: Int, right: Int, bottom: Int) {}
        override fun endLayer() {}
    }

    private fun drawn(columns: Int, rows: Int, highScore: Long): Pair<PlayScreen, Recorder> {
        val screen = PlayScreen(1080, 2201, 1080, 2400, 2.625f, columns, rows, measurer)
        val rec = Recorder()
        val state = ScreenState(IntArray(columns * rows), 0, highScore, 0, false, true, false, false, true, false)
        screen.draw(rec, state, PlayTouch(), BoardAnimator(columns, rows), false)
        return screen to rec
    }

    @Test
    fun classicLayoutMatchesReference() {
        val (s, rec) = drawn(4, 4, 292)
        // L dump: J=502 K=918 L=739 M=108 T=1748; m n o p = 54 722 1026 1694; z0..C0 = 54 502 141 610.
        assertEquals(108, s.buttonSize)
        assertEquals(502, s.buttonTop)
        assertEquals(918, s.newGameLeft)
        assertEquals(739, s.undoLeft)
        assertEquals(1748, s.lowerTop)
        assertEquals(PixelRect(54, 502, 141, 610), s.starRect)
        val expected = listOf(
            listOf(54, 722, 1026, 1694), // board frame
            listOf(918, 502, 1026, 610), // new game
            listOf(739, 502, 847, 610), // undo
            listOf(54, 502, 141, 610), // star
            listOf(54, 1764, 475, 1872), // Leaderboard (J0 K0 L0 M0)
            listOf(721, 1764, 1026, 1872), // Settings (N0 O0 P0 Q0)
            listOf(758, 227, 1026, 390), // HIGH SCORE panel (screenshot 758..1026, D=227, G=390)
            listOf(565, 227, 732, 390), // SCORE panel (screenshot 565..732)
            listOf(815, 470, 879, 534), // undo badge: L + M - N/2 = 815, N = 64
        )
        for (r in expected) assertTrue(r in rec.rects, "missing $r in ${rec.rects}")
        // Title baseline D - 2a(171) = 227 + 136, at uiLeft.
        assertTrue(rec.texts.any { it.first == "2048" && it.second == (54f to 363f) })
        // Panel baselines E = 285 and F = 358.
        assertTrue(rec.texts.any { it.first == "HIGH SCORE" && it.second.second == 285f })
        assertTrue(rec.texts.any { it.first == "292" && it.second.second == 358f })
    }

    @Test
    fun wideBoardLaysPanelsAroundTheVisualSquare() {
        // 5x3: the L dump gives uiLeft 54, uiRight 1027, uiTop 722, frame 53 912 1026 1503, J=502 K=919 L=740.
        val (s, rec) = drawn(5, 3, 0)
        assertEquals(54, s.uiLeft)
        assertEquals(1027, s.uiRight)
        assertEquals(722, s.uiTop)
        assertEquals(919, s.newGameLeft)
        assertEquals(740, s.undoLeft)
        assertEquals(1749, s.lowerTop)
        assertTrue(listOf(53, 912, 1026, 1503) in rec.rects)
        assertTrue(listOf(54, 1765, 475, 1873) in rec.rects) // Leaderboard K0=1765
    }

    @Test
    fun restartPromptMatchesReferenceViews() {
        // Reference view bounds (screen y minus the 136 px status bar): Yes [311,1289][502,1458],
        // No [615,1289][768,1458]. "Restart?" measures 639 at 164.25 px there.
        val m = object : TextMeasurer by measurer {
            override fun measure(font: Int, size: Float, text: String): Float = when (text) {
                "Restart?" -> 638.5f
                "Yes" -> 190.4f
                "No" -> 152.6f
                else -> measurer.measure(font, size, text)
            }
        }
        val s = PlayScreen(1080, 2201, 1080, 2400, 2.625f, 4, 4, m)
        assertEquals(PixelRect(311, 1289, 502, 1458), s.promptYesRect())
        assertEquals(PixelRect(615, 1289, 768, 1458), s.promptNoRect())
    }

    @Test
    fun rgb565MatchesThePlayScreen() {
        // Screenshot pixels of the background bitmap: background, frame, cells, title text.
        assertEquals(0xFFF7F7EF.toInt(), PlayScreen.rgb565(0xFFFAF8EF.toInt()))
        assertEquals(0xFFBDAE9C.toInt(), PlayScreen.rgb565(0xFFBBADA0.toInt()))
        assertEquals(0xFFD6CEC5.toInt(), PlayScreen.rgb565(0xFFD6CDC4.toInt()))
        assertEquals(0xFF736D63.toInt(), PlayScreen.rgb565(0xFF776E65.toInt()))
    }
}
