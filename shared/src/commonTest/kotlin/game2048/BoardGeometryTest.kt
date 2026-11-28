package game2048

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Expected values derived by hand from TIMING-CATALOG.md section 7 and re-checked with an
 * independent Python script (scratch, run with -I).
 */
class BoardGeometryTest {
    @Test
    fun scaleIsMinOfShortOverFourEightyAndLongOverEightHundred() {
        // 1080x1920: min(1080/480 = 2.25, 1920/800 = 2.4) = 2.25
        assertEquals(2.25f, BoardGeometry.layoutScale(1080, 1920))
        assertEquals(2.25f, BoardGeometry.layoutScale(1920, 1080), "orientation does not matter")
        // 1000x800: short 800 -> 1.6667, long 1000 -> 1.25; min = 1.25
        assertEquals(1.25f, BoardGeometry.layoutScale(1000, 800))
        // 480x800 is the design resolution
        assertEquals(1f, BoardGeometry.layoutScale(480, 800))
        // 480x1000: min(1.0, 1.25) = 1.0
        assertEquals(1f, BoardGeometry.layoutScale(480, 1000))
        assertFailsWith<IllegalArgumentException> { BoardGeometry.layoutScale(0, 800) }
    }

    @Test
    fun baseTableValues() {
        assertEquals(129 to 11, BoardGeometry.baseCellAndGap(3))
        assertEquals(97 to 9, BoardGeometry.baseCellAndGap(4))
        assertEquals(77 to 8, BoardGeometry.baseCellAndGap(5))
        assertEquals(64 to 7, BoardGeometry.baseCellAndGap(6))
        assertEquals(48 to 6, BoardGeometry.baseCellAndGap(8))
        assertFailsWith<IllegalArgumentException> { BoardGeometry.baseCellAndGap(7) }
    }

    @Test
    fun cellMetricsAtScale225() {
        // 129*2.25 = 290.25 -> 290; 11*2.25 = 24.75 -> 25
        assertEquals(CellMetrics(290, 25), BoardGeometry.cellMetrics(3, 2.25f))
        // 97*2.25 = 218.25 -> 218; 9*2.25 = 20.25 -> 20
        assertEquals(CellMetrics(218, 20), BoardGeometry.cellMetrics(4, 2.25f))
        // 77*2.25 = 173.25 -> 173; 8*2.25 = 18
        assertEquals(CellMetrics(173, 18), BoardGeometry.cellMetrics(5, 2.25f))
        // 64*2.25 = 144; 7*2.25 = 15.75 -> 16
        assertEquals(CellMetrics(144, 16), BoardGeometry.cellMetrics(6, 2.25f))
        // 48*2.25 = 108; 6*2.25 = 13.5 -> 14 (round half up)
        assertEquals(CellMetrics(108, 14), BoardGeometry.cellMetrics(8, 2.25f))
    }

    @Test
    fun cellMetricsAtScale125HitsHalfUpTies() {
        // 129*1.25 = 161.25 -> 161; 11*1.25 = 13.75 -> 14
        assertEquals(CellMetrics(161, 14), BoardGeometry.cellMetrics(3, 1.25f))
        // 97*1.25 = 121.25 -> 121; 9*1.25 = 11.25 -> 11
        assertEquals(CellMetrics(121, 11), BoardGeometry.cellMetrics(4, 1.25f))
        // 77*1.25 = 96.25 -> 96; 8*1.25 = 10
        assertEquals(CellMetrics(96, 10), BoardGeometry.cellMetrics(5, 1.25f))
        // 64*1.25 = 80; 7*1.25 = 8.75 -> 9
        assertEquals(CellMetrics(80, 9), BoardGeometry.cellMetrics(6, 1.25f))
        // 48*1.25 = 60; 6*1.25 = 7.5 -> 8 (exact half rounds up)
        assertEquals(CellMetrics(60, 8), BoardGeometry.cellMetrics(8, 1.25f))
    }

    @Test
    fun roundingIsHalfUp() {
        assertEquals(8, BoardGeometry.roundHalfUp(7.5f))
        assertEquals(7, BoardGeometry.roundHalfUp(7.4999f))
        assertEquals(0, BoardGeometry.roundHalfUp(0.49f))
        assertEquals(1, BoardGeometry.roundHalfUp(0.5f))
    }

    @Test
    fun cornerRadiusIsFourDpTimesDensityClampedToHalfTile() {
        // 4 * 2.625 = 10.5, tile 218 so half-tile 109 is not the limit
        assertEquals(10.5f, BoardGeometry.tileCornerRadiusPx(2.625f, 218, 218))
        // 4 * 3 = 12, but half of a 6 px tile is 3
        assertEquals(3f, BoardGeometry.tileCornerRadiusPx(3f, 6, 6))
        // 4 * 1 = 4, half of 20 px is 10
        assertEquals(4f, BoardGeometry.tileCornerRadiusPx(1f, 20, 20))
    }

    @Test
    fun boardLayoutOriginAndCellRects() {
        // Scale 2.25, 4x4 cell 218 gap 20, pitch 238; view 1000x1200 with the centre at H/2 = 600.
        // m = trunc(500 - 476 - 10) = 14; n = trunc(600 - 476 - 10) = 114
        val layout = BoardLayout(1000, 1200, 4, 4, CellMetrics(218, 20), centreYPx = 600)
        assertEquals(238, layout.pitch)
        assertEquals(14, layout.frameLeft)
        assertEquals(114, layout.frameTop)
        assertEquals(986, layout.frameRight)
        assertEquals(1086, layout.frameBottom)
        // cell (0,0): left = 14 + 20 + 0 = 34, top = 114 + 20 = 134
        assertEquals(PixelRect(34, 134, 252, 352), layout.cellRect(0))
        // engine index 12 = screen column 3, row 0: left = 34 + 3*238 = 748
        assertEquals(PixelRect(748, 134, 966, 352), layout.cellRect(12))
        // engine index 3 = screen column 0, row 3: top = 134 + 3*238 = 848
        assertEquals(PixelRect(34, 848, 252, 1066), layout.cellRect(3))
        // engine index 15 = screen column 3, row 3
        assertEquals(PixelRect(748, 848, 966, 1066), layout.cellRect(15))
    }

    @Test
    fun boardOriginTruncatesTowardZero() {
        // view width 899: W is halved with integer division, so m = trunc(449 - 476 - 10) = -37.
        val layout = BoardLayout(899, 1200, 4, 4, CellMetrics(218, 20), centreYPx = 600)
        assertEquals(-37, layout.frameLeft)
        assertEquals(-17, layout.cellLeft(0))
        assertEquals(935, layout.frameRight)
    }

    @Test
    fun boardCentreMatchesTheReferenceBoardTop() {
        // A 1080x2400 phone: status bar 136 px, navigation bar 63 px, so the
        // game view is y = 136..2337 (H = 2201). Y0 = 2201/2 + min(1080/5, 2201/7)/2 = 1100 + 108 = 1208.
        assertEquals(1208, BoardGeometry.boardCentreY(1080, 2201))
        val layout = BoardLayout(1080, 2201, 4, 4, CellMetrics(218, 20))
        assertEquals(722, layout.frameTop) // trunc(1208 - 476 - 10)
        assertEquals(1694, layout.frameBottom)
        // Absolute frame top on the screen: 136 + 722 = 858, bottom 136 + 1694 = 1830.
        assertEquals(858, 136 + layout.frameTop)
        assertEquals(1830, 136 + layout.frameBottom)
    }

    @Test
    fun cellIndexOutOfRangeIsRejected() {
        val layout = BoardLayout(1000, 1000, 4, 4, CellMetrics(97, 9))
        assertFailsWith<IllegalArgumentException> { layout.cellRect(16) }
    }
}
