package game2048

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * GameRules checks. Checks that drive the UndoJournal (apply/append/undo) live in UndoJournalTest.
 */
class GameRulesTest {

    @AfterTest
    fun resetRules() {
        GameRules.configure(GameRules.GAME_2048)
        GameRules.configureModifiers(null)
    }

    private fun argb(v: Long): Int = v.toInt()

    @Test
    fun threesMergeRulesAndScoring() {
        GameRules.configure(GameRules.GAME_THREES)
        assertTrue(GameRules.canMerge(1, 2) && GameRules.mergeResult(1, 2) == 3 &&
            GameRules.mergeCandidate(2, 1) == 2 && GameRules.mergeCandidate(2, 2) == -1)
        assertTrue(GameRules.canMerge(3, 3) && GameRules.mergeResult(3, 3) == 6 &&
            !GameRules.canMerge(1, 1) && !GameRules.canMerge(2, 2))
        assertEquals(0L, GameRules.scoreValue(GameRules.GAME_THREES, 1))
        assertEquals(0L, GameRules.scoreValue(GameRules.GAME_THREES, 2))
        assertEquals(3L, GameRules.scoreValue(GameRules.GAME_THREES, 3))
        assertEquals(9L, GameRules.scoreValue(GameRules.GAME_THREES, 6))
        assertEquals(3L, GameRules.mergeScoreGain(GameRules.GAME_THREES, 3))
        assertEquals(3L, GameRules.mergeScoreGain(GameRules.GAME_THREES, 6))
        assertEquals(9L, GameRules.mergeScoreGain(GameRules.GAME_THREES, 12))
        assertTrue(GameRules.singleCellMovement())
        assertEquals(0xff65cdff.toInt(), GameRules.tileColor(GameRules.GAME_THREES, 1))
        assertEquals(argb(0xffff6780), GameRules.tileColor(GameRules.GAME_THREES, 2))
        assertEquals(argb(0xffffffff), GameRules.tileColor(GameRules.GAME_THREES, 3))
        assertEquals(argb(0xffffffff), GameRules.tileColor(GameRules.GAME_THREES, 6144))
        assertEquals(argb(0xffffffff), GameRules.tileTextColor(GameRules.GAME_THREES, 1))
        assertEquals(argb(0xff222222), GameRules.tileTextColor(GameRules.GAME_THREES, 3))
        assertEquals(12288, GameRules.targetTileOverride())
        assertEquals("△", GameRules.tileLabel(GameRules.GAME_THREES, 12288))
    }

    @Test
    fun threesOpeningDealScalesWithArea() {
        for (rows in 2..8) for (columns in 2..8) {
            val cells = rows * columns
            val expected = minOf(cells, maxOf(1, (cells * 9 + 8) / 16))
            assertEquals(expected, GameRules.openingTileCount(GameRules.GAME_THREES, rows, columns))
        }
        assertEquals(9, GameRules.openingTileCount(GameRules.GAME_THREES, 4, 4))
        assertEquals(2, GameRules.openingTileCount(GameRules.GAME_THREES, 2, 2))
        assertEquals(3, GameRules.openingTileCount(GameRules.GAME_THREES, 2, 3))
        assertEquals(36, GameRules.openingTileCount(GameRules.GAME_THREES, 8, 8))
        assertEquals(2, GameRules.openingTileCount(GameRules.GAME_FIBONACCI, 4, 4))
        assertEquals(2, GameRules.openingTileCount(GameRules.GAME_2048, 4, 4))
    }

    @Test
    fun fibonacciAddRulesAndStrategy() {
        GameRules.configure(GameRules.GAME_FIBONACCI)
        assertTrue(GameRules.canMerge(1, 1) && GameRules.mergeResult(1, 1) == 2 &&
            GameRules.canMerge(1, 2) && GameRules.mergeResult(1, 2) == 3 &&
            GameRules.canMerge(2, 3) && GameRules.mergeResult(2, 3) == 5 &&
            GameRules.mergeCandidate(3, 2) == 3 && GameRules.mergeCandidate(3, 3) == -1)
        assertTrue(!GameRules.canMerge(3, 3) && !GameRules.canMerge(2, 5) && !GameRules.canMerge(3, 8))
        assertFalse(GameRules.singleCellMovement())
        assertTrue(GameRules.tileColor(GameRules.GAME_FIBONACCI, 5) !=
            GameRules.tileColor(GameRules.GAME_FIBONACCI, 8))
        assertEquals(argb(0xffffffff), GameRules.tileTextColor(GameRules.GAME_FIBONACCI, 5))
        assertEquals(2584, GameRules.targetTile(GameRules.GAME_FIBONACCI))
    }

    @Test
    fun classicRulesAndPalette() {
        assertTrue(GameRules.canMerge(GameRules.GAME_2048, 2, 2) && GameRules.mergeResult(GameRules.GAME_2048, 2, 2) == 4)
        assertFalse(GameRules.canMerge(GameRules.GAME_2048, 2, 4))
        assertEquals(argb(0xffeee4da), GameRules.tileColor(GameRules.GAME_2048, 2))
        assertEquals(2048, GameRules.targetTile(GameRules.GAME_2048))
        assertEquals(0, GameRules.targetTileOverride())
        assertEquals("2", GameRules.tileLabel(GameRules.GAME_2048, 2))
        assertFailsWith<IllegalArgumentException> { GameRules.mergeResult(GameRules.GAME_2048, 2, 4) }
        assertFailsWith<UnsupportedOperationException> { GameRules.additiveSpawnValue(GameRules.GAME_2048, 0.3) }
    }

    @Test
    fun gameNamesAndValidity() {
        assertTrue(GameRules.isValidGame(GameRules.GAME_NEGATIVE))
        assertTrue(GameRules.isValidGame(GameRules.GAME_PARTY))
        assertTrue(GameRules.isValidGame(GameRules.GAME_PRISM))
        assertTrue(GameRules.isValidGame(GameRules.GAME_CLASH))
        assertFalse(GameRules.isValidGame(11))
        assertEquals("Blackjack", GameRules.gameName(GameRules.GAME_BLACKJACK))
        assertEquals("Fibonacci Add", GameRules.gameName(GameRules.GAME_FIBONACCI))
        GameRules.configure(42)
        assertEquals(GameRules.GAME_2048, GameRules.activeGame())
    }

    @Test
    fun negativeModeRulesAndLabels() {
        val plusTwo = GameRules.negativePositiveTile(2)
        val minusTwo = GameRules.negativeNegativeTile(2)
        val plusFour = GameRules.negativePositiveTile(4)
        val minusFour = GameRules.negativeNegativeTile(4)
        val zeroOne = GameRules.negativeZeroTile(1)
        val zeroTwo = GameRules.negativeZeroTile(2)
        val game = GameRules.GAME_NEGATIVE
        assertTrue(GameRules.isValidGame(game) && GameRules.negativeSignedValue(plusTwo) == 2 &&
            GameRules.negativeSignedValue(minusTwo) == -2 &&
            GameRules.tileLabel(game, plusTwo) == "+2" && GameRules.tileLabel(game, minusTwo) == "-2")
        assertTrue(GameRules.canMerge(game, plusTwo, plusTwo) &&
            GameRules.mergeResult(game, plusTwo, plusTwo) == plusFour &&
            GameRules.canMerge(game, minusTwo, minusTwo) &&
            GameRules.mergeResult(game, minusTwo, minusTwo) == minusFour)
        assertTrue(GameRules.canMerge(game, plusTwo, minusTwo) &&
            GameRules.mergeResult(game, plusTwo, minusTwo) == zeroOne &&
            GameRules.canMerge(game, plusFour, minusFour) &&
            GameRules.mergeResult(game, plusFour, minusFour) == zeroTwo &&
            !GameRules.canMerge(game, plusTwo, minusFour))
        assertTrue(GameRules.canMerge(game, zeroOne, zeroOne) &&
            GameRules.mergeResult(game, zeroOne, zeroOne) == zeroTwo &&
            !GameRules.canMerge(game, zeroOne, zeroTwo) &&
            GameRules.tileLabel(game, zeroOne) == "0¹" &&
            GameRules.tileLabel(game, zeroTwo) == "0²" &&
            GameRules.tileLabel(game, GameRules.negativeZeroTile(12)) == "0¹²")
        assertEquals(4L, GameRules.mergeScoreGain(game, plusFour))
        assertEquals(4L, GameRules.mergeScoreGain(game, minusFour))
        assertEquals(0L, GameRules.mergeScoreGain(game, zeroOne))
        assertEquals(Int.MAX_VALUE, GameRules.targetTile(game))
        assertTrue(!GameRules.isNegativeZeroTile(plusTwo) && GameRules.negativeZeroTier(zeroTwo) == 2)
        assertFailsWith<IllegalArgumentException> { GameRules.negativeZeroTile(0) }
        assertFailsWith<IllegalArgumentException> { GameRules.negativePositiveTile(3) }
    }

    @Test
    fun negativeSpawnProbabilityAndValues() {
        // Golden values: GameRules.negativeSpawnProbability, see GameRulesCrossModeTest.
        assertEquals(0.5, GameRules.negativeSpawnProbability(100, 100), 1e-12)
        assertEquals(0.55, GameRules.negativeSpawnProbability(100, 0), 1e-12)
        assertEquals(0.45, GameRules.negativeSpawnProbability(0, 100), 1e-12)
        assertEquals(0.45, GameRules.negativeSpawnProbability(0, 1000), 1e-12)
        assertEquals(0.5, GameRules.negativeSpawnProbability(0, 0), 1e-12)
        assertEquals(
            GameRules.negativeNegativeTile(2),
            GameRules.negativeSpawnValue(0.5, 0.1, 100, 0),
        )
        assertEquals(
            GameRules.negativePositiveTile(4),
            GameRules.negativeSpawnValue(0.95, 0.9, 0, 100),
        )
        assertEquals(
            GameRules.negativePositiveTile(2),
            GameRules.additiveSpawnValue(GameRules.GAME_NEGATIVE, 0.5),
        )
        assertEquals(
            GameRules.negativePositiveTile(4),
            GameRules.additiveSpawnValue(GameRules.GAME_NEGATIVE, 0.95),
        )
        assertFailsWith<IllegalArgumentException> { GameRules.negativeSpawnProbability(-1, 0) }
    }

    @Test
    fun negativeColorsDistinguishSignsAndZeroTiers() {
        val game = GameRules.GAME_NEGATIVE
        assertTrue(GameRules.tileColor(game, GameRules.negativeNegativeTile(2)) !=
            GameRules.tileColor(game, GameRules.negativePositiveTile(2)))
        assertTrue(GameRules.tileColor(game, GameRules.negativeZeroTile(1)) !=
            GameRules.tileColor(game, GameRules.negativeZeroTile(2)))
    }

    @Test
    fun specialTileMergeRulesPerMode() {
        val doubling = GameModifiers.builder().enableSpecial(GameModifiers.TILE_DOUBLE, true).build()
        val doubleTile = GameModifiers.specialTile(GameModifiers.TILE_DOUBLE)
        assertTrue(GameRules.canMerge(GameRules.GAME_2048, doubling, doubleTile, 2) &&
            GameRules.mergeResult(GameRules.GAME_2048, doubling, doubleTile, 2) == 4)

        val strictAdd = GameModifiers.builder()
            .enableSpecial(GameModifiers.TILE_ADD, true).addAmount(2).build()
        val looseAdd = strictAdd.toBuilder().allowNonstandardResults(true).build()
        val addTile = GameModifiers.specialTile(GameModifiers.TILE_ADD)
        assertTrue(!GameRules.canMerge(GameRules.GAME_FIBONACCI, strictAdd, addTile, 2) &&
            GameRules.canMerge(GameRules.GAME_FIBONACCI, looseAdd, addTile, 2) &&
            GameRules.mergeResult(GameRules.GAME_FIBONACCI, looseAdd, addTile, 2) == 4)

        val wildcard = GameModifiers.builder().enableSpecial(GameModifiers.TILE_WILDCARD, true).build()
        val wildcardTile = GameModifiers.specialTile(GameModifiers.TILE_WILDCARD)
        assertTrue(GameRules.canMerge(GameRules.GAME_FIBONACCI, wildcard, wildcardTile, 3) &&
            GameRules.mergeResult(GameRules.GAME_FIBONACCI, wildcard, wildcardTile, 3) == 5)

        val half = GameModifiers.builder().enableSpecial(GameModifiers.TILE_HALF, true).build()
        val halfTile = GameModifiers.specialTile(GameModifiers.TILE_HALF)
        assertTrue(GameRules.canMerge(GameRules.GAME_THREES, half, halfTile, 4) &&
            GameRules.mergeResult(GameRules.GAME_THREES, half, halfTile, 4) == 2)

        val joker = GameModifiers.builder().enableSpecial(GameModifiers.TILE_JOKER, true).build()
        val jokerTile = GameModifiers.specialTile(GameModifiers.TILE_JOKER)
        assertEquals(8, GameRules.mergeResult(GameRules.GAME_2048, joker, jokerTile, 4))

        val converter = GameModifiers.builder()
            .enableSpecial(GameModifiers.TILE_CONVERTER, true).converter(3, 5).build()
        val converterTile = GameModifiers.specialTile(GameModifiers.TILE_CONVERTER)
        assertTrue(GameRules.canMerge(GameRules.GAME_FIBONACCI, converter, converterTile, 3) &&
            GameRules.mergeResult(GameRules.GAME_FIBONACCI, converter, converterTile, 3) == 5 &&
            !GameRules.canMerge(GameRules.GAME_FIBONACCI, converter, converterTile, 5) &&
            !GameRules.canMerge(GameRules.GAME_FIBONACCI,
                converter.toBuilder().allowNonstandardResults(true).build(), converterTile, 5) &&
            !GameRules.canMerge(GameRules.GAME_2048, converter.toBuilder().converter(3, 3).build(),
                converterTile, 3))

        val negativeAdd = GameModifiers.builder()
            .enableSpecial(GameModifiers.TILE_ADD, true).addAmount(2).build()
        assertEquals(
            GameRules.negativeZeroTile(1),
            GameRules.mergeResult(GameRules.GAME_NEGATIVE, negativeAdd, addTile,
                GameRules.negativeNegativeTile(2)),
        )

        val nullTile = GameModifiers.builder().enableSpecial(GameModifiers.TILE_NULL, true).build()
        assertFalse(GameRules.canMerge(GameRules.GAME_2048, nullTile,
            GameModifiers.specialTile(GameModifiers.TILE_NULL), 2))

        val x2 = GameModifiers.builder().enableSpecial(GameModifiers.TILE_DOUBLE, true).build()
        val multiplier2 = GameModifiers.builder()
            .enableSpecial(GameModifiers.TILE_MULTIPLIER, true).multiplier(2).build()
        assertEquals(
            GameRules.mergeResult(GameRules.GAME_2048, x2, GameModifiers.specialTile(GameModifiers.TILE_DOUBLE), 8),
            GameRules.mergeResult(GameRules.GAME_2048, multiplier2,
                GameModifiers.specialTile(GameModifiers.TILE_MULTIPLIER), 8),
        )

        val wildcardAndJoker = GameModifiers.builder()
            .enableSpecial(GameModifiers.TILE_WILDCARD, true)
            .enableSpecial(GameModifiers.TILE_JOKER, true).build()
        assertEquals(
            GameRules.mergeResult(GameRules.GAME_2048, wildcardAndJoker,
                GameModifiers.specialTile(GameModifiers.TILE_WILDCARD), 8),
            GameRules.mergeResult(GameRules.GAME_2048, wildcardAndJoker,
                GameModifiers.specialTile(GameModifiers.TILE_JOKER), 8),
        )

        val negativeTwo = GameModifiers.signedValueTile(-2)
        val negativeFour = GameModifiers.signedValueTile(-4)
        assertEquals("-2", GameRules.tileLabel(GameRules.GAME_2048, negativeTwo))
        assertTrue(GameRules.canMerge(GameRules.GAME_2048, negativeTwo, negativeTwo))
        assertEquals(negativeFour, GameRules.mergeResult(GameRules.GAME_2048, negativeTwo, negativeTwo))
    }

    @Test
    fun blackjackModeBasics() {
        assertEquals(2, GameRules.openingTileCount(GameRules.GAME_BLACKJACK, 4, 4))
        GameRules.configure(GameRules.GAME_BLACKJACK)
        assertEquals(Int.MAX_VALUE, GameRules.targetTileOverride())
        val powerOne = BlackjackRules.powerTile(1)
        val powerTwo = BlackjackRules.powerTile(2)
        assertFalse(GameRules.canMerge(GameRules.GAME_BLACKJACK, 7, 20))
        assertTrue(GameRules.canMerge(GameRules.GAME_BLACKJACK, powerOne, powerOne))
        assertEquals(powerTwo, GameRules.mergeResult(GameRules.GAME_BLACKJACK, powerOne, powerOne))
        assertEquals("21¹", GameRules.tileLabel(GameRules.GAME_BLACKJACK, powerOne))
        assertEquals("21²", GameRules.tileLabel(GameRules.GAME_BLACKJACK, powerTwo))
        assertEquals("Blackjack", GameRules.gameName(GameRules.GAME_BLACKJACK))
    }

    @Test
    fun fixedAndMovableBlockersSegmentTheLine() {
        val blocker = GameModifiers.specialTile(GameModifiers.TILE_BLOCKER)
        val fixed = GameModifiers.builder()
            .enableSpecial(GameModifiers.TILE_BLOCKER, true).movableBlockers(false).build()
        assertTrue(GameRules.moveWithFixedBlockers(intArrayOf(2, 2, blocker, 2, 2), 1, 5, 0,
            GameRules.GAME_2048, fixed).contentEquals(intArrayOf(4, 0, blocker, 4, 0)))
        val movable = fixed.toBuilder().movableBlockers(true).build()
        assertTrue(GameRules.moveWithFixedBlockers(intArrayOf(2, 2, blocker, 2, 2), 1, 5, 0,
            GameRules.GAME_2048, movable).contentEquals(intArrayOf(4, blocker, 4, 0, 0)))
    }

    @Test
    fun bombClearsNeighborsAndKeepsResult() {
        val bomb = GameModifiers.builder().enableSpecial(GameModifiers.TILE_BOMB, true).build()
        val board = IntArray(9)
        board[4] = GameModifiers.specialTileEffect(GameModifiers.TILE_BOMB, 2)
        board[5] = 8
        board[1] = 4
        board[3] = 16
        board[7] = 2
        GameRules.resolveBoardEffects(board, 3, 3, GameRules.GAME_2048, bomb)
        assertTrue(board.contentEquals(intArrayOf(0, 0, 0, 0, 2, 0, 0, 0, 0)))
        assertEquals(2, GameRules.victoryValue(GameModifiers.specialTileEffect(GameModifiers.TILE_BOMB, 2)))
    }

    @Test
    fun splitterDividesIntoAdjacentEmptyCells() {
        val split = GameModifiers.builder().enableSpecial(GameModifiers.TILE_SPLITTER, true).splitterParts(2).build()
        val board = IntArray(9)
        board[4] = GameModifiers.specialTileEffect(GameModifiers.TILE_SPLITTER, 8)
        GameRules.resolveBoardEffects(board, 3, 3, GameRules.GAME_2048, split)
        assertEquals(2, board.count { it == 4 })
        assertEquals(8, board.sum())

        // Strict Fibonacci: a 4 is not a legal Fibonacci value, so the unsplit 8 is kept.
        val fibBoard = IntArray(9)
        fibBoard[4] = GameModifiers.specialTileEffect(GameModifiers.TILE_SPLITTER, 8)
        GameRules.resolveBoardEffects(fibBoard, 3, 3, GameRules.GAME_FIBONACCI, split)
        assertEquals(0, fibBoard.count { it == 4 })
        assertEquals(8, fibBoard[4])

        val permissive = split.toBuilder().allowNonstandardResults(true).build()
        val permissiveBoard = IntArray(9)
        permissiveBoard[4] = GameModifiers.specialTileEffect(GameModifiers.TILE_SPLITTER, 8)
        GameRules.resolveBoardEffects(permissiveBoard, 3, 3, GameRules.GAME_FIBONACCI, permissive)
        assertEquals(2, permissiveBoard.count { it == 4 })

        val negativeBoard = IntArray(9)
        negativeBoard[4] = GameModifiers.specialTileEffect(GameModifiers.TILE_SPLITTER, GameRules.negativeNegativeTile(8))
        GameRules.resolveBoardEffects(negativeBoard, 3, 3, GameRules.GAME_NEGATIVE, split)
        assertEquals(2, negativeBoard.count { GameRules.negativeSignedValue(it) == -4 })
    }

    @Test
    fun wrongSizedBoardsAreLeftAlone() {
        val board = intArrayOf(2, 2, 2)
        GameRules.resolveBoardEffects(board, 2, 2, GameRules.GAME_2048, null)
        assertTrue(board.contentEquals(intArrayOf(2, 2, 2)))
        assertTrue(GameRules.moveWithFixedBlockers(intArrayOf(2, 2), 1, 1, 0, GameRules.GAME_2048, null)
            .contentEquals(intArrayOf(2, 2)))
    }

    @Test
    fun tileValueHelpers() {
        assertEquals(1, GameRules.negativeZeroTier(GameRules.negativeZeroTile(1)))
        assertTrue(GameRules.isNegativeZeroTile(GameRules.negativeZeroTile(5)))
        assertFalse(GameRules.isNegativeZeroTile(GameRules.negativePositiveTile(2)))
        assertEquals(-4, GameRules.negativeSignedValue(GameRules.negativeNegativeTile(4)))
        assertEquals(0, GameRules.negativeSignedValue(GameRules.negativeZeroTile(3)))
    }
}
