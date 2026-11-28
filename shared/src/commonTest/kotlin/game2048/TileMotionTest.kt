package game2048

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TileMotionTest {
    @Test
    fun storesCellsAndRejectsNegativeCells() {
        val m = TileMotion(3, 0, true)
        assertEquals(3, m.sourceCell)
        assertEquals(0, m.destinationCell)
        assertEquals(true, m.merged)
        assertFailsWith<IllegalArgumentException> { TileMotion(-1, 0, false) }
        assertFailsWith<IllegalArgumentException> { TileMotion(0, -1, false) }
    }
}
