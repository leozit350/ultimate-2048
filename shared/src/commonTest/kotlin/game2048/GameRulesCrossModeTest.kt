package game2048

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Golden tests for GameRules across all five modes.
 *
 * Every expected board, score and tile code below was produced by an independent Python
 * implementation of the rules. Its key names are given in comments next to each value. Rows are 1-by-N lines moved toward index 0
 * (direction 0) unless stated otherwise.
 */
class GameRulesCrossModeTest {

    /**
     * Blackjack resolution returns recycled cards to the shared deck. Draining the pile first
     * (remaining = 0) lets the returned physical cards be accepted, as in a played game.
     */
    @BeforeTest
    fun drainDeck() {
        BlackjackDeck.reset(1L)
        repeat(BlackjackRules.DECK_SIZE) { BlackjackDeck.draw() }
    }

    @AfterTest
    fun resetRules() {
        GameRules.configure(GameRules.GAME_2048)
        GameRules.configureModifiers(null)
    }

    private fun line(game: Int, board: IntArray, modifiers: GameModifiers? = null): IntArray =
        GameRules.moveWithFixedBlockers(board, 1, board.size, 0, game, modifiers)

    /** Sum of the score gains of the merged tiles listed (the journal sums these per merge). */
    private fun gains(game: Int, vararg mergedTiles: Int): Long =
        mergedTiles.sumOf { GameRules.mergeScoreGain(game, it) }

    // ---- Classic 2048 -------------------------------------------------------------

    @Test
    fun goldenClassicSlides() {
        // CLASSIC_2222_BOARD / CLASSIC_2222_SCORE
        assertTrue(line(GameRules.GAME_2048, intArrayOf(2, 2, 2, 2)).contentEquals(intArrayOf(4, 4, 0, 0)))
        assertEquals(8L, gains(GameRules.GAME_2048, 4, 4))
        // CLASSIC_4440_BOARD / CLASSIC_4440_SCORE: the leftmost pair merges first
        assertTrue(line(GameRules.GAME_2048, intArrayOf(4, 4, 4, 0)).contentEquals(intArrayOf(8, 4, 0, 0)))
        assertEquals(8L, gains(GameRules.GAME_2048, 8))
        // CLASSIC_2448_BOARD / CLASSIC_2448_SCORE: a merged tile never merges again in one swipe
        assertTrue(line(GameRules.GAME_2048, intArrayOf(2, 4, 4, 8)).contentEquals(intArrayOf(2, 8, 8, 0)))
        assertEquals(8L, gains(GameRules.GAME_2048, 8))
    }

    // ---- Threes ---------------------------------------------------------------------

    @Test
    fun goldenThreesOneCellShiftsAndMerges() {
        // THREES_1233_BOARD / THREES_1233_SCORE: a single left-to-right pass, one cell per tile
        assertTrue(line(GameRules.GAME_THREES, intArrayOf(1, 2, 3, 3)).contentEquals(intArrayOf(3, 3, 3, 0)))
        assertEquals(3L, gains(GameRules.GAME_THREES, 3))
        // THREES_330_BOARD / THREES_330_SCORE
        assertTrue(line(GameRules.GAME_THREES, intArrayOf(3, 3, 0, 0)).contentEquals(intArrayOf(6, 0, 0, 0)))
        assertEquals(3L, gains(GameRules.GAME_THREES, 6))
        // THREES_660_BOARD / THREES_660_SCORE
        assertTrue(line(GameRules.GAME_THREES, intArrayOf(6, 6, 0, 0)).contentEquals(intArrayOf(12, 0, 0, 0)))
        assertEquals(9L, gains(GameRules.GAME_THREES, 12))
        // THREES_110_BOARD / THREES_110_SCORE: equal 1s never merge
        assertTrue(line(GameRules.GAME_THREES, intArrayOf(1, 1, 0, 0)).contentEquals(intArrayOf(1, 1, 0, 0)))
        assertEquals(0L, gains(GameRules.GAME_THREES))
    }

    @Test
    fun goldenThreesScoring() {
        // THREES_SCORE_3 = 3, THREES_SCORE_6 = 3, THREES_SCORE_12 = 9
        assertEquals(3L, GameRules.mergeScoreGain(GameRules.GAME_THREES, 3))
        assertEquals(3L, GameRules.mergeScoreGain(GameRules.GAME_THREES, 6))
        assertEquals(9L, GameRules.mergeScoreGain(GameRules.GAME_THREES, 12))
        // THREES_SCORE_12288_TILE = 1594323 (3^13), THREES_GAIN_12288 = 531441 (3^12)
        assertEquals(1_594_323L, GameRules.scoreValue(GameRules.GAME_THREES, 12288))
        assertEquals(531_441L, GameRules.mergeScoreGain(GameRules.GAME_THREES, 12288))
    }

    @Test
    fun goldenThreesOpeningDeal() {
        // THREES_OPEN_4X4 = 9, THREES_OPEN_2X2 = 2, THREES_OPEN_3X2 = 3, THREES_OPEN_8X8 = 36, THREES_OPEN_5X3 = 8
        assertEquals(9, GameRules.openingTileCount(GameRules.GAME_THREES, 4, 4))
        assertEquals(2, GameRules.openingTileCount(GameRules.GAME_THREES, 2, 2))
        assertEquals(3, GameRules.openingTileCount(GameRules.GAME_THREES, 2, 3))
        assertEquals(36, GameRules.openingTileCount(GameRules.GAME_THREES, 8, 8))
        assertEquals(8, GameRules.openingTileCount(GameRules.GAME_THREES, 3, 5))
    }

    // ---- Fibonacci Add -----------------------------------------------------------------

    @Test
    fun goldenFibonacciMerges() {
        // FIB_1235_BOARD / FIB_1235_SCORE: 1+2 then 3+5 in one swipe
        assertTrue(line(GameRules.GAME_FIBONACCI, intArrayOf(1, 2, 3, 5)).contentEquals(intArrayOf(3, 8, 0, 0)))
        assertEquals(11L, gains(GameRules.GAME_FIBONACCI, 3, 8))
        // FIB_1123_BOARD / FIB_1123_SCORE
        assertTrue(line(GameRules.GAME_FIBONACCI, intArrayOf(1, 1, 2, 3)).contentEquals(intArrayOf(2, 5, 0, 0)))
        assertEquals(7L, gains(GameRules.GAME_FIBONACCI, 2, 5))
        // FIB_NOMERGE_2_5 = false, FIB_NOMERGE_3_3 = false
        assertFalse(GameRules.canMerge(GameRules.GAME_FIBONACCI, 2, 5))
        assertFalse(GameRules.canMerge(GameRules.GAME_FIBONACCI, 3, 3))
    }

    // ---- Negative ----------------------------------------------------------------------

    private val plusTwo = 8        // GameRules.negativePositiveTile(2): 2 << 2
    private val minusTwo = 9       // GameRules.negativeNegativeTile(2): (2 << 2) | 1
    private val plusFour = 16      // negativePositiveTile(4)
    private val minusFour = 17     // negativeNegativeTile(4)
    private val zeroOne = 6        // negativeZeroTile(1): (1 << 2) | 2
    private val zeroTwo = 10       // negativeZeroTile(2)

    @Test
    fun goldenNegativeCancellationAndZeroTiers() {
        // NEG_P2M2_BOARD / NEG_P2M2_SCORE: +2 and -2 cancel into tier-1 zero, no score
        assertTrue(line(GameRules.GAME_NEGATIVE, intArrayOf(plusTwo, minusTwo, 0, 0))
            .contentEquals(intArrayOf(zeroOne, 0, 0, 0)))
        assertEquals(0L, gains(GameRules.GAME_NEGATIVE, zeroOne))
        // NEG_P4M4_BOARD / NEG_P4M4_SCORE
        assertTrue(line(GameRules.GAME_NEGATIVE, intArrayOf(plusFour, minusFour, 0, 0))
            .contentEquals(intArrayOf(zeroTwo, 0, 0, 0)))
        assertEquals(0L, gains(GameRules.GAME_NEGATIVE, zeroTwo))
        // NEG_P2P2M2_BOARD / NEG_P2P2M2_SCORE: +2+2 makes +4, the -2 stays
        assertTrue(line(GameRules.GAME_NEGATIVE, intArrayOf(plusTwo, plusTwo, minusTwo, 0))
            .contentEquals(intArrayOf(plusFour, minusTwo, 0, 0)))
        assertEquals(4L, gains(GameRules.GAME_NEGATIVE, plusFour))
        // NEG_P2M4_BOARD / NEG_P2M4_SCORE: unequal magnitudes do not cancel
        assertTrue(line(GameRules.GAME_NEGATIVE, intArrayOf(plusTwo, minusFour, 0, 0))
            .contentEquals(intArrayOf(plusTwo, minusFour, 0, 0)))
        // NEG_Z1Z1_BOARD / NEG_Z1Z1_SCORE: matching zero tiers merge to the next tier
        assertTrue(line(GameRules.GAME_NEGATIVE, intArrayOf(zeroOne, zeroOne, 0, 0))
            .contentEquals(intArrayOf(zeroTwo, 0, 0, 0)))
        assertEquals(0L, gains(GameRules.GAME_NEGATIVE))
        // NEG_LABEL_ZERO12 = "0¹²"
        assertEquals("0¹²", GameRules.tileLabel(GameRules.GAME_NEGATIVE, GameRules.negativeZeroTile(12)))
        // NEG_PROB_100_0 = 0.55, NEG_PROB_0_1000 = 0.45
        assertEquals(0.55, GameRules.negativeSpawnProbability(100, 0), 1e-12)
        assertEquals(0.45, GameRules.negativeSpawnProbability(0, 1000), 1e-12)
    }

    // ---- Blackjack -----------------------------------------------------------------------

    private val powerOne = BlackjackRules.powerTile(1)   // 268435457 = 0x10000001
    private val powerTwo = BlackjackRules.powerTile(2)   // 268435458

    @Test
    fun goldenBlackjackExactTwentyOneGroups() {
        // BJ_777_BOARD / BJ_777_SCORE / BJ_777_RECYCLED: 7+7+7 = 21 forms one 21^1 tile
        val move = BlackjackRules.move(intArrayOf(7, 20, 33, 0), 1, 4, 0)
        assertTrue(move.board.contentEquals(intArrayOf(268435457, 0, 0, 0)))
        assertEquals(21L, move.scoreGained)
        assertTrue(move.recycledCards.contentEquals(intArrayOf(7, 20, 33)))
        assertTrue(move.hasMerges)
        // BJ_A1010_BOARD / BJ_A1010_SCORE / BJ_A1010_RECYCLED: A(1)+10+10 = 21
        val ace = BlackjackRules.move(intArrayOf(1, 10, 23, 0), 1, 4, 0)
        assertTrue(ace.board.contentEquals(intArrayOf(268435457, 0, 0, 0)))
        assertEquals(21L, ace.scoreGained)
        assertTrue(ace.recycledCards.contentEquals(intArrayOf(1, 10, 23)))
        // BJ_77_BOARD / BJ_77_SCORE: 7+7 = 14 is not a group
        val short = BlackjackRules.move(intArrayOf(7, 20, 0, 0), 1, 4, 0)
        assertTrue(short.board.contentEquals(intArrayOf(7, 20, 0, 0)))
        assertEquals(0L, short.scoreGained)
        assertFalse(short.hasMerges)
        // BJ_7777_BOARD / BJ_7777_SCORE / BJ_7777_RECYCLED: the fourth 7 is left alone
        val four = BlackjackRules.move(intArrayOf(7, 20, 33, 46), 1, 4, 0)
        assertTrue(four.board.contentEquals(intArrayOf(268435457, 46, 0, 0)))
        assertEquals(21L, four.scoreGained)
        assertTrue(four.recycledCards.contentEquals(intArrayOf(7, 20, 33)))
    }

    @Test
    fun goldenBlackjackPowersAndLabels() {
        // BJ_P1P1_BOARD / BJ_P1P1_SCORE: 21^1 + 21^1 -> 21^2, scored 441
        val pair = BlackjackRules.move(intArrayOf(powerOne, powerOne, 0, 0), 1, 4, 0)
        assertTrue(pair.board.contentEquals(intArrayOf(268435458, 0, 0, 0)))
        assertEquals(441L, pair.scoreGained)
        assertEquals(powerTwo, GameRules.mergeResult(GameRules.GAME_BLACKJACK, powerOne, powerOne))
        assertEquals(441L, GameRules.scoreValue(GameRules.GAME_BLACKJACK, powerTwo))
        assertEquals("21¹", GameRules.tileLabel(GameRules.GAME_BLACKJACK, powerOne))
        assertEquals("21²", GameRules.tileLabel(GameRules.GAME_BLACKJACK, powerTwo))
        // BJ_CAN_7_20 = False: two cards never make exactly 21
        assertFalse(GameRules.canMerge(GameRules.GAME_BLACKJACK, 7, 20))
    }

    @Test
    fun blackjackResolutionUpdatesControllerAndAnimations() {
        val controller = GridControllerState(score = 100L, highScore = 50L)
        // Resolution moves the previous board and writes the result into the current board.
        val outcome = GameRules.resolveGridEffects(
            current = intArrayOf(7, 20, 33, 0), previous = intArrayOf(7, 20, 33, 0),
            rows = 1, columns = 4, game = GameRules.GAME_BLACKJACK, modifiers = null,
            direction = 0, controller = controller,
        )
        assertTrue(outcome.board.contentEquals(intArrayOf(268435457, 0, 0, 0)))
        assertEquals(121L, controller.score)
        assertEquals(121L, controller.highScore)
        val commands = assertNotNull(outcome.animationCommands)
        // Motion: source cell 2 -> destination 0, merged. Slide from (0,2), then merge grow at (0,0).
        assertEquals(2, commands.size)
        assertEquals(GameRules.ANIMATION_SLIDE, commands[0].kind)
        assertEquals(0, commands[0].row)
        assertEquals(0, commands[0].column)
        assertEquals(100_000_000L, commands[0].longArg1)
        assertEquals(0L, commands[0].longArg2)
        assertTrue(commands[0].source!!.contentEquals(intArrayOf(0, 2)))
        assertEquals(GameRules.ANIMATION_MERGE, commands[1].kind)
        assertEquals(100_000_000L, commands[1].longArg2)
        assertNull(commands[1].source)
    }

    @Test
    fun blackjackHighScoreIsKeptAndScoreSaturates() {
        val high = GridControllerState(score = 0L, highScore = 500L)
        GameRules.resolveGridEffects(intArrayOf(1, 10, 23, 0), intArrayOf(1, 10, 23, 0), 1, 4,
            GameRules.GAME_BLACKJACK, null, 0, high)
        assertEquals(21L, high.score)
        assertEquals(500L, high.highScore)

        val saturated = GridControllerState(score = Long.MAX_VALUE - 5L, highScore = Long.MAX_VALUE - 5L)
        GameRules.resolveGridEffects(intArrayOf(7, 20, 33, 0), intArrayOf(7, 20, 33, 0), 1, 4,
            GameRules.GAME_BLACKJACK, null, 0, saturated)
        assertEquals(Long.MAX_VALUE, saturated.score)
        assertEquals(Long.MAX_VALUE, saturated.highScore)
    }

    @Test
    fun blackjackWithoutControllerChangesBoardOnly() {
        val outcome = GameRules.resolveGridEffects(
            current = intArrayOf(7, 20, 33, 0), previous = intArrayOf(7, 20, 33, 0),
            rows = 1, columns = 4, game = GameRules.GAME_BLACKJACK, modifiers = null, direction = 0,
        )
        assertTrue(outcome.board.contentEquals(intArrayOf(268435457, 0, 0, 0)))
        assertNull(outcome.animationCommands)
    }

    @Test
    fun blackjackNoMergeLeavesAnimationsAlone() {
        val controller = GridControllerState()
        val outcome = GameRules.resolveGridEffects(
            current = intArrayOf(7, 20, 0, 0), previous = intArrayOf(7, 20, 0, 0),
            rows = 1, columns = 4, game = GameRules.GAME_BLACKJACK, modifiers = null,
            direction = 0, controller = controller,
        )
        assertTrue(outcome.board.contentEquals(intArrayOf(7, 20, 0, 0)))
        assertNull(outcome.animationCommands)
        assertEquals(0L, controller.score)
    }

    @Test
    fun blackjackMoveChangeAndLegalMoveQueries() {
        assertFalse(GameRules.blackjackMoveChanges(intArrayOf(7, 20, 0, 0), 1, 4, 0))
        assertTrue(GameRules.blackjackMoveChanges(intArrayOf(7, 20, 0, 0), 1, 4, 2))
        assertFalse(GameRules.blackjackMoveChanges(intArrayOf(0, 0, 0, 0), 1, 4, 0))
        assertTrue(GameRules.hasBlackjackLegalMove(intArrayOf(7, 20, 33, 0), 1, 4))
        assertTrue(GameRules.hasBlackjackLegalMove(intArrayOf(0, 0, 0, 0), 2, 2))
        // A full 2x2 board of non-matching cards has no legal move.
        assertFalse(GameRules.hasBlackjackLegalMove(intArrayOf(2, 3, 4, 5), 2, 2))
    }

    // ---- Non-Blackjack effect resolution ----------------------------------------------------

    @Test
    fun resolveGridEffectsWithoutDirectionOnlyAppliesBoardEffects() {
        val outcome = GameRules.resolveGridEffects(
            current = intArrayOf(2, 2, 0, 0), previous = null, rows = 1, columns = 4,
            game = GameRules.GAME_2048, modifiers = null,
        )
        assertTrue(outcome.board.contentEquals(intArrayOf(2, 2, 0, 0)))
        assertNull(outcome.animationCommands)
    }

    @Test
    fun resolveGridEffectsUsesFixedBlockersFromPreviousBoard() {
        val blocker = GameModifiers.specialTile(GameModifiers.TILE_BLOCKER)
        val fixed = GameModifiers.builder()
            .enableSpecial(GameModifiers.TILE_BLOCKER, true).movableBlockers(false).build()
        val outcome = GameRules.resolveGridEffects(
            current = intArrayOf(2, 2, blocker, 2, 2), previous = intArrayOf(2, 2, blocker, 2, 2),
            rows = 1, columns = 5, game = GameRules.GAME_2048, modifiers = fixed, direction = 0,
        )
        assertTrue(outcome.board.contentEquals(intArrayOf(4, 0, blocker, 4, 0)))
    }

    @Test
    fun resolveGridEffectsEmptyBoardIsUnchanged() {
        val outcome = GameRules.resolveGridEffects(
            current = IntArray(4), previous = IntArray(4), rows = 1, columns = 4,
            game = GameRules.GAME_BLACKJACK, modifiers = null, direction = 0,
            controller = GridControllerState(),
        )
        assertTrue(outcome.board.contentEquals(IntArray(4)))
        assertNull(outcome.animationCommands)
    }
}
