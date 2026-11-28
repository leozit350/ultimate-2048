package game2048

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Port of testRectangularBoardsAndDimensionModes in UndoJournalTest. */
class BoardDimensionsTest {
    @Test
    fun dimensionModeRoundTripsAndVisualScaleFits() {
        for (columns in 2..8) {
            for (rows in 2..8) {
                val mode = BoardDimensions.modeFor(columns, rows)
                assertEquals(columns, BoardDimensions.columnsForMode(mode), "columns $columns x $rows")
                assertEquals(rows, BoardDimensions.rowsForMode(mode), "rows $columns x $rows")
                assertTrue(BoardDimensions.visualMode(mode) >= maxOf(columns, rows))
            }
        }
    }

    @Test
    fun legacySquareModesStayStableAndCustomModesIsolate() {
        assertEquals(4, BoardDimensions.modeFor(4, 4))
        assertEquals(23, BoardDimensions.modeFor(2, 3))
        assertEquals("TileMode_2x3", BoardDimensions.preferencesName(23))
        assertEquals("TileMode_4", BoardDimensions.preferencesName(4))
        assertTrue(BoardDimensions.isLegacySquareMode(4))
        assertFalse(BoardDimensions.isLegacySquareMode(23))
        assertTrue(BoardDimensions.isCustomMode(23))
        assertFalse(BoardDimensions.isCustomMode(4))
    }

    @Test
    fun invalidDimensionsAreRejected() {
        assertFailsWith<IllegalArgumentException> { BoardDimensions.modeFor(1, 4) }
        assertFailsWith<IllegalArgumentException> { BoardDimensions.modeFor(4, 9) }
    }
}
