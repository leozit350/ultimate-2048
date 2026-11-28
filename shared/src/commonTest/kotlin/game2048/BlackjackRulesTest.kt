package game2048

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Blackjack rule checks. */
class BlackjackRulesTest {
    private val powerOne = BlackjackRules.powerTile(1)
    private val powerTwo = BlackjackRules.powerTile(2)

    @Test
    fun cardValuesLabelsAndSuitsMatchStandardDeck() {
        assertEquals(1, BlackjackRules.cardValue(1))
        assertEquals(10, BlackjackRules.cardValue(10))
        assertEquals(10, BlackjackRules.cardValue(11))
        assertEquals(10, BlackjackRules.cardValue(12))
        assertEquals(10, BlackjackRules.cardValue(13))
        assertEquals("A", BlackjackRules.cardRankLabel(1))
        assertEquals("J", BlackjackRules.cardRankLabel(11))
        assertEquals(1, BlackjackRules.cardSuit(14))
        assertTrue(BlackjackRules.redSuit(14))
        assertEquals("♠", BlackjackRules.suitSymbol(0))
        assertEquals(-1, BlackjackRules.cardSuit(53))
        assertEquals("", BlackjackRules.cardRankLabel(0))
    }

    @Test
    fun onlyEqualPowersMergeAndAdvanceOneRank() {
        assertFalse(BlackjackRules.canMergePair(7, 20))
        assertTrue(BlackjackRules.canMergePair(powerOne, powerOne))
        assertEquals(powerTwo, BlackjackRules.mergePair(powerOne, powerOne))
        assertFailsWith<IllegalArgumentException> { BlackjackRules.mergePair(7, 20) }
    }

    @Test
    fun threeContiguousSevensTotal21AndRecycleAllThree() {
        val r = BlackjackRules.move(intArrayOf(7, 20, 33, 0), 1, 4, 0)
        assertContentEquals(intArrayOf(powerOne, 0, 0, 0), r.board)
        assertContentEquals(intArrayOf(7, 20, 33), r.recycledCards)
        assertEquals(21L, r.scoreGained)
        assertTrue(r.hasMerges)
        assertEquals(1, r.motions.size)
        assertEquals(2, r.motions[0].sourceCell)
        assertEquals(0, r.motions[0].destinationCell)
        assertTrue(r.motions[0].merged)
    }

    @Test
    fun exact21MergeCanConsumeMoreThanThreeCards() {
        val r = BlackjackRules.move(intArrayOf(1, 2, 3, 4, 5, 6, 0), 1, 7, 0)
        assertEquals(powerOne, r.board[0])
        assertEquals(6, r.recycledCards.size)
        assertEquals(21L, r.scoreGained)
    }

    @Test
    fun overCapPrefixStaysIntactWhileLaterSubgroupCanTotal21() {
        val r = BlackjackRules.move(intArrayOf(10, 23, 2, 9), 1, 4, 0)
        assertContentEquals(intArrayOf(10, powerOne, 0, 0), r.board)
        assertContentEquals(intArrayOf(23, 2, 9), r.recycledCards)
    }

    @Test
    fun onePowerMergeAdvancesOneRankWithoutCascading() {
        val r = BlackjackRules.move(intArrayOf(powerOne, powerOne, powerOne), 1, 3, 0)
        assertContentEquals(intArrayOf(powerTwo, powerOne, 0), r.board)
        assertEquals(441L, r.scoreGained)
        assertEquals(2, r.highestPowerRank)
        assertTrue(r.hasMerges)
        assertEquals(2, r.motions.size)
        assertTrue(r.motions[0].merged)
        assertFalse(r.motions[1].merged)
    }

    @Test
    fun fullBoardMoveDetectionRecognizesGroupsAndRejectsDeadRows() {
        assertTrue(BlackjackRules.hasLegalMove(intArrayOf(7, 20, 33, 2), 1, 4))
        assertFalse(BlackjackRules.hasLegalMove(intArrayOf(1, 2, 3, 4), 1, 4))
    }

    @Test
    fun scoreForPowerIsTwentyOneToTheRankWithSaturation() {
        assertEquals(1L, BlackjackRules.scoreForPower(0))
        assertEquals(21L, BlackjackRules.scoreForPower(1))
        assertEquals(441L, BlackjackRules.scoreForPower(2))
        assertEquals(Long.MAX_VALUE, BlackjackRules.scoreForPower(20))
    }

    @Test
    fun saturatedAddClampsAtBothEnds() {
        assertEquals(Long.MAX_VALUE, BlackjackRules.saturatedAdd(Long.MAX_VALUE, 1L))
        assertEquals(Long.MIN_VALUE, BlackjackRules.saturatedAdd(Long.MIN_VALUE, -1L))
        assertEquals(5L, BlackjackRules.saturatedAdd(2L, 3L))
    }

    @Test
    fun invalidMoveArgumentsAreRejected() {
        assertFailsWith<IllegalArgumentException> { BlackjackRules.move(null, 1, 4, 0) }
        assertFailsWith<IllegalArgumentException> { BlackjackRules.move(intArrayOf(1, 2), 1, 4, 0) }
        assertFailsWith<IllegalArgumentException> { BlackjackRules.move(intArrayOf(1, 2, 3, 4), 1, 4, 4) }
    }
}
