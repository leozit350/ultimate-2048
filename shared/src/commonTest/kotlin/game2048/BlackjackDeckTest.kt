package game2048

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** BlackjackDeck checks plus the golden shuffle order. */
class BlackjackDeckTest {
    /** Golden: full 52-card order for seed 0xB1AC. */
    private val goldenSeedB1AC = intArrayOf(
        30, 38, 49, 22, 40, 20, 47, 42, 13, 9, 44, 41, 52, 27, 1, 24, 14, 43, 4, 48, 16, 11, 25, 3, 12,
        46, 2, 7, 45, 5, 36, 21, 31, 28, 39, 18, 15, 19, 23, 37, 26, 50, 33, 34, 17, 6, 32, 10, 8, 51,
        29, 35,
    )

    private fun drawAll(): IntArray {
        val out = IntArray(BlackjackDeck.remaining())
        for (i in out.indices) out[i] = BlackjackDeck.draw()
        return out
    }

    @Test
    fun seededShuffleMatchesGoldenOrderAndIsReproducible() {
        BlackjackDeck.reset(0xB1ACL)
        val shuffled = BlackjackDeck.snapshot()
        val firstCard = BlackjackDeck.draw()
        assertEquals(30, firstCard)
        BlackjackDeck.reset(0xB1ACL)
        assertEquals(shuffled, BlackjackDeck.snapshot())
        assertEquals(firstCard, BlackjackDeck.draw())
        assertEquals(51, BlackjackDeck.remaining())
        BlackjackDeck.reset(0xB1ACL)
        assertContentEquals(goldenSeedB1AC, drawAll())
    }

    @Test
    fun snapshotRestoreKeepsExactOrderAndEmptyPileIsRepresentable() {
        BlackjackDeck.reset(0xB1ACL)
        val partial = BlackjackDeck.snapshot()
        val nextCard = BlackjackDeck.draw()
        assertTrue(BlackjackDeck.restore(partial))
        assertEquals(nextCard, BlackjackDeck.draw())
        assertTrue(BlackjackDeck.restore("1|0|"))
        assertEquals(0, BlackjackDeck.remaining())
        assertEquals(0, BlackjackDeck.draw())
    }

    @Test
    fun returnedCardsGoToBottomInOrder() {
        BlackjackDeck.restore("1|0|")
        BlackjackDeck.returnCards(intArrayOf(1, 14))
        assertEquals(2, BlackjackDeck.remaining())
        assertEquals(1, BlackjackDeck.draw())
        assertEquals(14, BlackjackDeck.draw())
    }

    @Test
    fun invalidSnapshotsAreRejectedWithoutCorruptingPile() {
        BlackjackDeck.restore("1|0|")
        assertFalse(BlackjackDeck.restore("bad"))
        assertEquals(0, BlackjackDeck.remaining())
        assertFalse(BlackjackDeck.restore(null))
        assertFalse(BlackjackDeck.restore("2|0|"))
        assertFalse(BlackjackDeck.restore("1|2|5,5"))
        assertFalse(BlackjackDeck.restore("1|1|53"))
        assertFalse(BlackjackDeck.restore("1|53|"))
    }

    @Test
    fun duplicateReturnIsRejected() {
        BlackjackDeck.restore("1|1|7")
        assertFailsWith<IllegalStateException> { BlackjackDeck.returnCards(intArrayOf(7)) }
    }
}
