package game2048

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * SeededRandom checks: stream replay, spawn generation modes, variant spawn rules and the Threes
 * deck preview. Golden values were computed by an independent Python implementation of the
 * algorithms.
 */
class SeededRandomTest {
    /** Golden: first 20 nextDouble() values for configure(true, 0x2048). */
    private val goldenDoubles = doubleArrayOf(
        0.9685640546050857, 0.22265660401206644, 0.7631145231552672, 0.16999741537914048,
        0.5227271928788475, 0.1591585917292998, 0.9250615752912424, 0.4289292375587568,
        0.712754857729911, 0.4017267685244921, 0.5879248958758221, 0.3727742942712675,
        0.8809464813580028, 0.5691256384068235, 0.3860921068837827, 0.63023810669964,
        0.778045710170063, 0.3258601494079547, 0.19649657958476252, 0.02229172268870605,
    )

    @Test
    fun seededStreamMatchesGoldenDoubles() {
        SeededRandom.configure(true, 0x2048L)
        for (i in goldenDoubles.indices) {
            assertEquals(goldenDoubles[i], SeededRandom.nextDouble(), "draw $i")
        }
    }

    @Test
    fun rewindReplaysTheExactStreamPosition() {
        SeededRandom.configure(true, 0x2048L)
        SeededRandom.rewindToMove(0)
        assertEquals(goldenDoubles[4], SeededRandom.nextDouble(), "two opening spawns = 4 draws")
        SeededRandom.rewindToMove(3)
        assertEquals(goldenDoubles[10], SeededRandom.nextDouble(), "cursor 5 placements = 10 draws")
        SeededRandom.configure(true, 0x2049L)
        assertNotEquals(goldenDoubles[0], SeededRandom.nextDouble())
    }

    @Test
    fun firstFutureFourGenerationMatchesTable() {
        assertEquals(8L, SeededRandom.firstFutureFourGeneration(4L, 2L, 4, 4))
        assertEquals(7L, SeededRandom.firstFutureFourGeneration(6L, 2L, 4, 4))
        assertEquals(6L, SeededRandom.firstFutureFourGeneration(8L, 2L, 4, 4))
        assertEquals(6L, SeededRandom.firstFutureFourGeneration(4L, 2L, 3, 3))
        assertEquals(5L, SeededRandom.firstFutureFourGeneration(6L, 2L, 3, 3))
        assertEquals(4L, SeededRandom.firstFutureFourGeneration(8L, 2L, 3, 3))
        assertEquals(7L, SeededRandom.firstFutureFourGeneration(6L, 2L, 2, 2))
    }

    @Test
    fun openingFourGenerationParity() {
        assertEquals(2, SeededRandom.openingFourGeneration(4, 4))
        assertEquals(6, SeededRandom.openingFourGeneration(3, 3))
    }

    @Test
    fun twoByTwoSnakeMassLandsOnFourAtPlacementTwelve() {
        var firstFour = SeededRandom.firstFutureFourGeneration(6L, 2L, 2, 2)
        var sum = 6L
        var lastValue = 0
        for (generation in 3L..12L) {
            lastValue = if (generation >= firstFour && (generation - firstFour) % 5L == 0L) 4 else 2
            sum += lastValue
        }
        assertEquals(7L, firstFour)
        assertEquals(30L, sum)
        assertEquals(4, lastValue)
        firstFour = SeededRandom.firstFutureFourGeneration(4L, 2L, 3, 3)
        sum = 4L
        lastValue = 0
        for (generation in 3L..426L) {
            lastValue = if (generation >= firstFour && (generation - firstFour) % 5L == 0L) 4 else 2
            sum += lastValue
        }
        assertEquals(6L, firstFour)
        assertEquals(1022L, sum)
        assertEquals(4, lastValue)
    }

    @Test
    fun fourEveryFifthEvenAreaSchedule() {
        SeededRandom.configure(true, 0x2048L, SeededRandom.MODE_FOUR_EVERY_FIFTH, 4, 4)
        assertEquals(2, SeededRandom.nextTileValue())
        assertEquals(4, SeededRandom.nextTileValue())
        repeat(4) { assertEquals(2, SeededRandom.nextTileValue()) }
        assertEquals(4, SeededRandom.nextTileValue())
        assertEquals(2, SeededRandom.nextTileValue())
        assertEquals(2, SeededRandom.nextTileValue())
        assertEquals(2, SeededRandom.nextTileValue())
        assertEquals(2, SeededRandom.nextTileValue())
        assertEquals(4, SeededRandom.nextTileValue())
        SeededRandom.rewindToMove(3)
        assertEquals(5L, SeededRandom.spawnOrdinal())
        assertEquals(2, SeededRandom.nextTileValue())
    }

    @Test
    fun fourEveryFifthOddAreaSchedule() {
        SeededRandom.configure(true, 0x2048L, SeededRandom.MODE_FOUR_EVERY_FIFTH, 3, 3)
        repeat(5) { assertEquals(2, SeededRandom.nextTileValue()) }
        assertEquals(4, SeededRandom.nextTileValue())
        repeat(4) { assertEquals(2, SeededRandom.nextTileValue()) }
        assertEquals(4, SeededRandom.nextTileValue())
        val restoredBoard = intArrayOf(2, 2, 2, 2, 2, 0, 0, 0, 0)
        SeededRandom.rewindToMove(3, restoredBoard)
        assertEquals(5L, SeededRandom.spawnOrdinal())
        assertEquals(4, SeededRandom.nextTileValue())
    }

    @Test
    fun cycleModePreservesTheRandomLocationStream() {
        SeededRandom.configure(true, 0x2048L, SeededRandom.MODE_RANDOM, 4, 4)
        SeededRandom.nextTileValue()
        val randomModePosition = SeededRandom.nextDouble()
        SeededRandom.configure(true, 0x2048L, SeededRandom.MODE_FOUR_EVERY_FIFTH, 4, 4)
        SeededRandom.nextTileValue()
        assertEquals(randomModePosition, SeededRandom.nextDouble())
    }

    @Test
    fun threesGoldenPreviewAndSnapshotForSeedA551() {
        SeededRandom.configure(true, 0xA551L, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_THREES)
        assertContentEquals(intArrayOf(2), SeededRandom.previewOptions())
        // Golden values: state|ordinal|bagIndex|bag|preview.
        assertEquals(
            "-3719345503411635656|0|1|2,1,1,1,3,3,2,2,3,2,3,1|2",
            SeededRandom.snapshotThreesState(),
        )
    }

    @Test
    fun threesPreviewAndNextCardRestoreExactly() {
        SeededRandom.configure(true, 0xA551L, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_THREES)
        val preview = SeededRandom.previewOptions()
        val beforeDraw = SeededRandom.snapshotThreesState()
        val first = SeededRandom.nextTileValue()
        SeededRandom.afterTileSpawned(3)
        val afterDraw = SeededRandom.snapshotThreesState()
        val nextPreview = SeededRandom.previewOptions()
        SeededRandom.restoreThreesState(beforeDraw)
        assertContentEquals(preview, SeededRandom.previewOptions())
        assertEquals(first, SeededRandom.nextTileValue())
        SeededRandom.afterTileSpawned(3)
        assertEquals(afterDraw, SeededRandom.snapshotThreesState())
        assertContentEquals(nextPreview, SeededRandom.previewOptions())
    }

    @Test
    fun threesBonusPoolBeginsAtSixAndTripletIsConsecutive() {
        var sawSingleBonus = false
        for (seed in 0L until 2000L) {
            if (sawSingleBonus) break
            SeededRandom.configure(true, seed, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_THREES)
            SeededRandom.afterTileSpawned(48)
            val choices = SeededRandom.previewOptions()
            sawSingleBonus = choices.size == 1 && choices[0] == 6
        }
        assertTrue(sawSingleBonus, "bonus pool begins at 6 when the high card is 48")

        var sawTriplet = false
        for (seed in 0L until 2000L) {
            if (sawTriplet) break
            SeededRandom.configure(true, seed, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_THREES)
            SeededRandom.afterTileSpawned(384)
            val choices = SeededRandom.previewOptions()
            if (choices.size == 3) {
                assertEquals(choices[0] * 2, choices[1])
                assertEquals(choices[1] * 2, choices[2])
                assertTrue(choices[0] >= 6 && choices[2] <= 48)
                sawTriplet = true
            }
        }
        assertTrue(sawTriplet, "three consecutive bonus choices are exposed when available")
    }

    @Test
    fun threesBasicDeckDealsFourOfEachAndCountsOpening() {
        SeededRandom.configure(true, 0x3344L, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_THREES)
        val counts = IntArray(4)
        for (spawn in 0 until 12) {
            val value = SeededRandom.nextTileValue()
            assertTrue(value in 1..3, "Threes basic deck deals only 1/2/3")
            counts[value]++
            SeededRandom.nextDouble()
            SeededRandom.afterTileSpawned(3)
        }
        assertEquals(4, counts[1])
        assertEquals(4, counts[2])
        assertEquals(4, counts[3])
        assertEquals(12L, SeededRandom.spawnOrdinal())
    }

    @Test
    fun threesEdgeSpawnIsLimitedToEdgeCellOnMovedLine() {
        // 2 rows x 3 columns, left swipe (direction 0) targets the right edge.
        val previous = arrayOf(intArrayOf(2, 2, 2), intArrayOf(2, 2, 2))
        val current = arrayOf(intArrayOf(2, 2, 2), intArrayOf(4, 0, 0))
        val empty = listOf(Pair(0, 2), Pair(1, 1), Pair(1, 2))
        SeededRandom.configure(false, 0L, SeededRandom.MODE_RANDOM, 3, 2, GameRules.GAME_THREES)
        SeededRandom.setSpawnDirection(0)
        val selected = SeededRandom.chooseSpawnCell(
            empty, current, previous, 2, 3,
            rowOf = { it.first }, columnOf = { it.second },
        )
        assertEquals(Pair(1, 2), selected)
        SeededRandom.finishSpawnBatch()
        SeededRandom.configure(false, 0L)
    }

    @Test
    fun fibonacciAddGeneratesFibonacciSeeds() {
        SeededRandom.configure(true, 0xF1B0L, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_FIBONACCI)
        repeat(40) {
            val value = SeededRandom.nextTileValue()
            assertTrue(value == 1 || value == 2, "Fibonacci seeds are 1 or 2, got $value")
        }
    }

    @Test
    fun afterTileSpawnedUsesHighestTileOnlyInThrees() {
        SeededRandom.configure(true, 1L, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_2048)
        SeededRandom.afterTileSpawned(384)
        assertEquals(0, SeededRandom.previewOptions().size)
        SeededRandom.configure(false, 0L)
    }
}
