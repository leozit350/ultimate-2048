package game2048

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Undo journal, spawn rule and modifier scenarios. [verify] is the assertion helper; grids are the
 * `Array<IntArray>` grids SeededRandom uses, and [BigNat] covers the exact big-integer arithmetic.
 */
class UndoJournalTest {

    private class Expected(board: IntArray, val state: Int, val score: Long) {
        val board: IntArray = board.copyOf()
    }

    /** A 48-bit LCG (the java.util.Random algorithm), so seeded scenarios are reproducible. */
    private class JavaRandom(seed: Long) {
        private var state = (seed xor 0x5DEECE66DL) and ((1L shl 48) - 1)

        private fun next(bits: Int): Int {
            state = (state * 0x5DEECE66DL + 0xBL) and ((1L shl 48) - 1)
            return (state ushr (48 - bits)).toInt()
        }

        fun nextInt(bound: Int): Int {
            var r = next(31)
            val m = bound - 1
            if ((bound and m) == 0) {
                return ((bound.toLong() * r.toLong()) shr 31).toInt()
            }
            var u = r
            while (true) {
                r = u % bound
                if (u - r + m >= 0) break
                u = next(31)
            }
            return r
        }
    }

    /**
     * Minimal non-negative arbitrary-precision integer (base 10^9 limbs, little-endian).
     * Used by testSpawnGenerationModes, because
     * 2^(cells+1) overflows Long for 8x8 boards. Only the operations that test needs.
     */
    private class BigNat private constructor(private val limbs: List<Long>) {
        companion object {
            private const val BASE = 1_000_000_000L

            fun of(value: Long): BigNat {
                require(value >= 0L) { "BigNat is non-negative" }
                val digits = ArrayList<Long>()
                var v = value
                while (v > 0L) {
                    digits.add(v % BASE)
                    v /= BASE
                }
                return BigNat(digits)
            }

            fun pow2(exponent: Int): BigNat {
                var result = of(1L)
                repeat(exponent) { result = result.mulSmall(2L) }
                return result
            }
        }

        fun isZero(): Boolean = limbs.isEmpty()

        fun add(other: BigNat): BigNat {
            val out = ArrayList<Long>()
            var carry = 0L
            for (i in 0 until maxOf(limbs.size, other.limbs.size)) {
                val sum = (limbs.getOrElse(i) { 0L }) + (other.limbs.getOrElse(i) { 0L }) + carry
                out.add(sum % BASE)
                carry = sum / BASE
            }
            if (carry > 0L) out.add(carry)
            return BigNat(trim(out))
        }

        fun addSigned(value: Long): BigNat = if (value >= 0L) add(of(value)) else sub(of(-value))

        fun sub(other: BigNat): BigNat {
            check(compareTo(other) >= 0) { "BigNat subtraction would be negative" }
            val out = ArrayList<Long>()
            var borrow = 0L
            for (i in limbs.indices) {
                var diff = limbs[i] - (other.limbs.getOrElse(i) { 0L }) - borrow
                if (diff < 0L) {
                    diff += BASE
                    borrow = 1L
                } else {
                    borrow = 0L
                }
                out.add(diff)
            }
            return BigNat(trim(out))
        }

        fun mulSmall(multiplier: Long): BigNat {
            val out = ArrayList<Long>()
            var carry = 0L
            for (limb in limbs) {
                val product = limb * multiplier + carry
                out.add(product % BASE)
                carry = product / BASE
            }
            while (carry > 0L) {
                out.add(carry % BASE)
                carry /= BASE
            }
            return BigNat(trim(out))
        }

        /** Floor division by a small positive divisor. */
        fun divSmall(divisor: Long): BigNat {
            val out = MutableList(limbs.size) { 0L }
            var remainder = 0L
            for (i in limbs.indices.reversed()) {
                val current = remainder * BASE + limbs[i]
                out[i] = current / divisor
                remainder = current % divisor
            }
            return BigNat(trim(out))
        }

        fun compareTo(other: BigNat): Int {
            if (limbs.size != other.limbs.size) return limbs.size.compareTo(other.limbs.size)
            for (i in limbs.indices.reversed()) {
                if (limbs[i] != other.limbs[i]) return limbs[i].compareTo(other.limbs[i])
            }
            return 0
        }

        override fun equals(other: Any?): Boolean = other is BigNat && compareTo(other) == 0

        override fun hashCode(): Int = limbs.hashCode()

        private fun trim(digits: MutableList<Long>): List<Long> {
            var end = digits.size
            while (end > 0 && digits[end - 1] == 0L) end--
            return digits.subList(0, end).toList()
        }
    }

    private fun verify(condition: Boolean, description: String) {
        assertTrue(condition, description)
    }

    private fun apply(journal: UndoJournal, board: IntArray, direction: Int): UndoJournal.MoveOutcome =
        journal.applyMove(board, direction)

    private fun firstEmpty(board: IntArray): Int {
        for (i in board.indices) if (board[i] == 0) return i
        throw AssertionError("no empty cell for spawn")
    }

    private fun legacyV4Threes(): ByteArray {
        val out = UndoJournalWriter()
        out.writeInt(MAGIC); out.writeInt(4); out.writeInt(4); out.writeInt(4)
        out.writeInt(GameRules.GAME_THREES); out.writeInt(0); out.writeLong(0L)
        out.writeInt(2); out.writeShort(2); out.writeInt(3); out.writeShort(3); out.writeInt(3)
        out.writeInt(1); out.writeInt(1)
        out.writeByte(2); out.writeShort(0); out.writeInt(1)
        out.writeInt(0); out.writeLong(0L); out.writeInt(0); out.writeLong(9L)
        out.writeInt(1); out.writeInt(0)
        val initial = IntArray(16)
        initial[2] = 3
        initial[3] = 3
        for (value in initial) out.writeInt(value)
        out.writeLong(0L); out.writeInt(0)
        return out.toByteArray()
    }

    private fun legacyV1(initial: IntArray): ByteArray {
        val out = UndoJournalWriter()
        out.writeInt(MAGIC); out.writeInt(1); out.writeInt(2); out.writeInt(2)
        out.writeInt(5); out.writeLong(7L)
        for (value in initial) out.writeInt(value)
        out.writeInt(1)
        out.writeByte(0); out.writeShort(1); out.writeByte(0); out.writeInt(5); out.writeLong(7L)
        out.writeInt(1); out.writeInt(0)
        for (value in initial) out.writeInt(value)
        return out.toByteArray()
    }

    private fun legacyV3(): ByteArray {
        val out = UndoJournalWriter()
        out.writeInt(MAGIC); out.writeInt(3); out.writeInt(2); out.writeInt(2)
        out.writeInt(0); out.writeLong(0L)
        out.writeInt(2); out.writeShort(0); out.writeInt(2); out.writeShort(1); out.writeInt(2)
        out.writeInt(1); out.writeInt(1)
        out.writeByte(0); out.writeShort(2); out.writeByte(0)
        out.writeInt(0); out.writeLong(0L); out.writeInt(0); out.writeLong(4L)
        out.writeInt(1); out.writeInt(0)
        out.writeByte(1); out.writeByte(1); out.writeByte(0); out.writeByte(0)
        out.writeLong(0L); out.writeInt(0)
        return out.toByteArray()
    }

    private fun legacyV2(): ByteArray {
        val out = UndoJournalWriter()
        out.writeInt(MAGIC); out.writeInt(2); out.writeInt(2); out.writeInt(2)
        out.writeInt(0); out.writeLong(0L)
        out.writeInt(1); out.writeShort(1); out.writeInt(2)
        out.writeInt(1)
        out.writeByte(0); out.writeShort(1); out.writeByte(0); out.writeInt(0); out.writeLong(0L)
        return out.toByteArray()
    }

    @Test
    fun testReplayAnchorsCacheUndoAndBranch() {
        val n = 8
        val journal = UndoJournal(n, n)
        var board = IntArray(n * n)
        board[0] = 2
        board[5] = 2
        journal.initializeIfNeeded(board, 0, 0L)
        val expected = ArrayList<Expected>()
        expected.add(Expected(board, 0, 0L))
        val random = JavaRandom(2048)
        var score = 0L
        var accepted = 0
        while (accepted < 180) {
            val directions = intArrayOf(0, 1, 2, 3)
            for (i in 3 downTo 1) {
                val j = random.nextInt(i + 1)
                val t = directions[i]; directions[i] = directions[j]; directions[j] = t
            }
            var moved = false
            for (direction in directions) {
                val trial = board.copyOf()
                val outcome = apply(journal, trial, direction)
                if (trial.contentEquals(board)) continue
                val empty = ArrayList<Int>()
                for (i in trial.indices) if (trial[i] == 0) empty.add(i)
                if (empty.isEmpty()) continue
                val spawn = empty[random.nextInt(empty.size)]
                val spawnValue = if (random.nextInt(10) == 0) 4 else 2
                val stateBefore = if (accepted % 11 == 0) 2 else 0
                val scoreBefore = score
                score += outcome.scoreGained
                trial[spawn] = spawnValue
                val stateAfter = stateBefore
                journal.append(direction, spawn, spawnValue, stateBefore, scoreBefore, stateAfter, score)
                board = trial
                accepted++
                expected.add(Expected(board, stateAfter, score))
                moved = true
                break
            }
            if (!moved) throw AssertionError("could not generate 180 legal events")
        }

        verify(journal.size() == 180 && journal.totalSize() == 180, "initial cursor and length")
        verify(journal.anchorCount() == 3, "anchors at 0, 64 and 128")
        for (i in 0..180) {
            val state = journal.stateAt(i)
            val want = expected[i]
            verify(state.board.contentEquals(want.board), "stateAt board $i")
            verify(state.state == want.state && state.score == want.score, "stateAt metadata $i")
        }
        verify(journal.cachedChunkCount() <= 2, "only two packed chunks retained")

        val restored = UndoJournal.fromPayload(journal.toPayload(), n, n, 1 shl 30)
        verify(restored.size() == 180 && restored.totalSize() == 180, "v3 history round-trip")
        for (i in 0 until 100) {
            val state = assertNotNull(restored.undo(), "undo step $i")
            val want = expected[179 - i]
            verify(state.board.contentEquals(want.board), "undo board step $i")
            verify(state.state == want.state && state.score == want.score, "undo metadata step $i")
        }
        verify(restored.cursor() == 80 && restored.totalSize() == 180, "undo preserves redo future")
        val paused = UndoJournal.fromPayload(restored.toPayload(), n, n, 1 shl 30)
        verify(paused.cursor() == 80 && paused.totalSize() == 180, "cursor and future persist")
        verify(paused.stateAt(180).board.contentEquals(expected[180].board), "future remains browsable")

        val branchStart = paused.moveTo(70)
        var branchBoard = branchStart.board.copyOf()
        var branchDirection = -1
        var branchOutcome: UndoJournal.MoveOutcome? = null
        for (direction in 0 until 4) {
            val candidate = branchBoard.copyOf()
            val outcome = apply(paused, candidate, direction)
            if (!candidate.contentEquals(branchBoard)) {
                branchDirection = direction
                branchOutcome = outcome
                branchBoard = candidate
                break
            }
        }
        verify(branchDirection >= 0, "branch has legal move")
        val spawn = firstEmpty(branchBoard)
        branchBoard[spawn] = 2
        val branchScore = branchStart.score + branchOutcome!!.scoreGained
        paused.append(branchDirection, spawn, 2, branchStart.state, branchStart.score, branchStart.state, branchScore)
        verify(paused.cursor() == 71 && paused.totalSize() == 71, "new move truncates abandoned future")
        verify(paused.anchorCount() == 2, "future sparse anchors truncated")
        val branched = UndoJournal.fromPayload(paused.toPayload(), n, n, 1 shl 30)
        verify(branched.totalSize() == 71 && branched.cursor() == 71, "branched journal persists")
    }

    @Test
    fun testLegacyV1AndV2Migration() {
        val initial = intArrayOf(0, 2, 0, 0)
        val v1 = UndoJournal.fromPayload(legacyV1(initial), 2, 2, 2048)
        verify(v1.totalSize() == 1 && v1.cursor() == 1, "v1 checkpoint journal migrates")
        val old = assertNotNull(v1.undo())
        verify(old.board.contentEquals(initial) && old.state == 5 && old.score == 7L,
            "v1 migration restores the seed metadata")
        verify(v1.anchorCount() == 1, "v1 checkpoints replaced by new seed anchor")

        val v2 = UndoJournal.fromPayload(legacyV2(), 2, 2, 2048)
        verify(v2.totalSize() == 1 && v2.size() == 1, "v2 snapshot-free journal migrates")
        verify(assertNotNull(v2.undo()).board.contentEquals(initial), "v2 migration restores seed board")

        val v3 = UndoJournal.fromPayload(legacyV3(), 2, 2)
        verify(v3.cursor() == 1 && v3.stateAt(1).board.contentEquals(intArrayOf(4, 0, 2, 0)),
            "v3 exponent-packed journal migrates to v4 tiles")
    }

    @Test
    fun testDirectionAndMergeRules() {
        val board = IntArray(16)
        board[0] = 2; board[1] = 2; board[2] = 4
        val result = UndoJournal(4, 4).applyMove(board, 0)
        verify(board[0] == 4 && board[1] == 4, "up slides along second coordinate and does not double-merge")
        verify(result.scoreGained == 4L, "merge score uses resulting tile value")
        val right = IntArray(16)
        right[0] = 2; right[4] = 2
        UndoJournal(4, 4).applyMove(right, 1)
        verify(right[12] == 4, "right follows the first-coordinate convention")
    }

    @Test
    fun testUndoDepthLimits() {
        val journal = UndoJournal(3, 3)
        var board = IntArray(9)
        board[0] = 2
        board[8] = 2
        journal.initializeIfNeeded(board, 0, 0L)
        var accepted = 0
        while (accepted < 6) {
            var moved = false
            var direction = 0
            while (direction < 4 && !moved) {
                val candidate = board.copyOf()
                apply(journal, candidate, direction)
                if (!candidate.contentEquals(board)) {
                    val spawn = firstEmpty(candidate)
                    candidate[spawn] = 2
                    journal.append(direction, spawn, 2, 0, accepted.toLong(), 0, (accepted + 1).toLong())
                    board = candidate
                    accepted++
                    moved = true
                }
                direction++
            }
            if (!moved) throw AssertionError("could not build legal undo-depth fixture")
        }

        try {
            UndoJournal.setMaxUndoDepth(1)
            verify(journal.availableUndoCount() == 1 && journal.canUndo(), "one-move depth available")
            verify(journal.undo() != null && journal.cursor() == 5, "one-move depth permits one rewind")
            verify(!journal.canUndo() && journal.undo() == null, "one-move depth blocks older moves")
            assertFailsWith<IndexOutOfBoundsException>("one-move depth allowed history restore beyond limit") {
                journal.moveTo(0)
            }

            UndoJournal.setMaxUndoDepth(5)
            verify(journal.minimumUndoIndex() == 1 && journal.availableUndoCount() == 4,
                "five-move depth tracks range from timeline tip")
            verify(journal.moveTo(1).score == 1L, "five-move range allows its oldest state")
            assertFailsWith<IndexOutOfBoundsException>("five-move depth allowed older restore") {
                journal.moveTo(0)
            }
            UndoJournal.setMaxUndoDepth(0)
            verify(journal.moveTo(0).score == 0L && journal.availableUndoCount() == 0,
                "unlimited depth restores the full timeline")
            UndoJournal.setMaxUndoDepth(-1)
            verify(journal.minimumUndoIndex() == 6 && journal.availableUndoCount() == 0 && !journal.canUndo(),
                "zero-undo mode blocks every rewind")
            verify(journal.moveTo(6).score == 6L, "zero-undo mode can remain at current position")
            assertFailsWith<IndexOutOfBoundsException>("zero-undo mode allowed history restoration") {
                journal.moveTo(5)
            }
            verify(journal.undo() == null, "zero-undo mode returns no restored state")
        } finally {
            UndoJournal.setMaxUndoDepth(0)
        }
    }

    @Test
    fun testRectangularBoardsAndDimensionModes() {
        for (columns in 2..8) {
            for (rows in 2..8) {
                val mode = BoardDimensions.modeFor(columns, rows)
                verify(BoardDimensions.columnsForMode(mode) == columns && BoardDimensions.rowsForMode(mode) == rows,
                    "dimension mode round-trip ${columns}x$rows")
                verify(BoardDimensions.visualMode(mode) >= maxOf(columns, rows), "visual scale fits ${columns}x$rows")
            }
        }
        verify(BoardDimensions.modeFor(4, 4) == 4, "legacy 4x4 mode remains stable")
        verify(BoardDimensions.modeFor(2, 3) == 23 && BoardDimensions.preferencesName(23) == "TileMode_2x3",
            "rectangular dimensions have an isolated preference key")

        val journal = UndoJournal(2, 3)
        val board = intArrayOf(2, 2, 0, 0, 0, 0)
        journal.initializeIfNeeded(board, 0, 0L)
        val up = board.copyOf()
        apply(journal, up, 0)
        verify(up.contentEquals(intArrayOf(4, 0, 0, 0, 0, 0)), "rectangular vertical move traverses the three-cell axis")
        val right = intArrayOf(2, 0, 0, 2, 0, 0)
        apply(journal, right, 1)
        verify(right.contentEquals(intArrayOf(0, 0, 0, 4, 0, 0)),
            "rectangular horizontal move traverses the two-cell axis")
        val spawn = 5
        up[spawn] = 2
        journal.append(0, spawn, 2, 0, 0L, 0, 4L)
        val restored = UndoJournal.fromPayload(journal.toPayload(), 2, 3)
        verify(restored.stateAt(1).board.contentEquals(up), "rectangular journal serialization preserves all cells")
    }

    @Test
    fun testSeededRandomReplay() {
        val expected = DoubleArray(20)
        SeededRandom.configure(true, 0x2048L)
        for (i in expected.indices) expected[i] = SeededRandom.nextDouble()

        SeededRandom.configure(true, 0x2048L)
        for (value in expected) verify(value == SeededRandom.nextDouble(), "seed repeats stream")
        SeededRandom.rewindToMove(0)
        verify(SeededRandom.nextDouble() == expected[4], "rewind resets after two opening spawns")
        SeededRandom.rewindToMove(3)
        verify(SeededRandom.nextDouble() == expected[10], "rewind restores cursor random position")
        SeededRandom.configure(true, 0x2049L)
        verify(SeededRandom.nextDouble() != expected[0], "different seed changes random stream")
        SeededRandom.configure(false, 0L)
    }

    @Test
    fun testSpawnGenerationModes() {
        for (columns in 2..8) {
            for (rows in 2..8) {
                val cells = columns * rows
                val openingSum = if ((cells and 1) == 0) 6L else 4L
                val expectedFirstFour = if ((cells and 1) == 0) 7L else 6L
                val actualOffset = SeededRandom.firstFutureFourGeneration(openingSum, 2L, columns, rows)
                verify(actualOffset == expectedFirstFour,
                    "snake offset is computed from the generated opening board for ${columns}x$rows")
                val target = BigNat.pow2(cells + 1).sub(BigNat.of(2L))
                for (initialSum in longArrayOf(4L, 6L, 8L)) {
                    val firstFour = SeededRandom.firstFutureFourGeneration(initialSum, 2L, columns, rows)
                    val extraUnits = target.sub(BigNat.of(initialSum)).divSmall(2L)
                    val fourCount = extraUnits.addSigned(7L - firstFour).divSmall(6L)
                    val ok = if (fourCount.isZero()) {
                        false
                    } else {
                        val finalGeneration = BigNat.of(firstFour)
                            .add(fourCount.sub(BigNat.of(1L)).mulSmall(5L))
                        val resultingSum = BigNat.of(initialSum)
                            .add(finalGeneration.sub(BigNat.of(2L)).mulSmall(2L))
                            .add(fourCount.mulSmall(2L))
                        resultingSum == target
                    }
                    verify(ok, "computed offset reaches ideal snake sum for ${columns}x$rows from opening sum $initialSum")
                }
            }
        }

        verify(SeededRandom.firstFutureFourGeneration(4L, 2L, 4, 4) == 8L
                && SeededRandom.firstFutureFourGeneration(6L, 2L, 4, 4) == 7L
                && SeededRandom.firstFutureFourGeneration(8L, 2L, 4, 4) == 6L,
            "even-area offset adapts to the actual opening board sum")
        verify(SeededRandom.firstFutureFourGeneration(4L, 2L, 3, 3) == 6L
                && SeededRandom.firstFutureFourGeneration(6L, 2L, 3, 3) == 5L
                && SeededRandom.firstFutureFourGeneration(8L, 2L, 3, 3) == 4L,
            "odd-area offset adapts to the actual opening board sum")
        var firstFour = SeededRandom.firstFutureFourGeneration(6L, 2L, 2, 2)
        var twoByTwoSum = 6L
        var lastValue = 0
        for (generation in 3L..12L) {
            lastValue = if (generation >= firstFour && (generation - firstFour) % 5L == 0L) 4 else 2
            twoByTwoSum += lastValue
        }
        verify(firstFour == 7L && twoByTwoSum == 30L && lastValue == 4,
            "2x2 snake mass 30 lands on the 4 at global placement twelve")
        firstFour = SeededRandom.firstFutureFourGeneration(4L, 2L, 3, 3)
        var threeByThreeSum = 4L
        lastValue = 0
        for (generation in 3L..426L) {
            lastValue = if (generation >= firstFour && (generation - firstFour) % 5L == 0L) 4 else 2
            threeByThreeSum += lastValue
        }
        verify(firstFour == 6L && threeByThreeSum == 1022L && lastValue == 4,
            "3x3 snake mass 1022 lands on a 4 at global placement 426")

        SeededRandom.configure(true, 0x2048L, SeededRandom.MODE_FOUR_EVERY_FIFTH, 4, 4)
        verify(SeededRandom.nextTileValue() == 2 && SeededRandom.nextTileValue() == 4,
            "opening board retains its current even-area tile generation")
        for (generation in 3..6) {
            verify(SeededRandom.nextTileValue() == 2, "computed even-area offset delays its next 4 until generation seven")
        }
        verify(SeededRandom.nextTileValue() == 4 && SeededRandom.nextTileValue() == 2
                && SeededRandom.nextTileValue() == 2 && SeededRandom.nextTileValue() == 2
                && SeededRandom.nextTileValue() == 2 && SeededRandom.nextTileValue() == 4,
            "even-area 4 cycle repeats every five placements after its computed offset")
        SeededRandom.rewindToMove(3)
        verify(SeededRandom.spawnOrdinal() == 5L && SeededRandom.nextTileValue() == 2,
            "rewinding recomputes the offset from the board sum at that cursor")

        SeededRandom.configure(true, 0x2048L, SeededRandom.MODE_FOUR_EVERY_FIFTH, 3, 3)
        for (generation in 1..5) {
            verify(SeededRandom.nextTileValue() == 2, "odd-area generated opening and early spawns remain 2s")
        }
        verify(SeededRandom.nextTileValue() == 4, "odd-area computed first 4 is generation six")
        for (generation in 7..10) {
            verify(SeededRandom.nextTileValue() == 2, "odd-area cycle has four 2s between scheduled 4s")
        }
        verify(SeededRandom.nextTileValue() == 4, "odd-area 4 cycle repeats at generation eleven")
        val restoredBoard = intArrayOf(2, 2, 2, 2, 2, 0, 0, 0, 0)
        SeededRandom.rewindToMove(3, restoredBoard)
        verify(SeededRandom.spawnOrdinal() == 5L && SeededRandom.nextTileValue() == 4,
            "restoring a cursor derives its future offset from the restored board sum")

        SeededRandom.configure(true, 0x2048L, SeededRandom.MODE_RANDOM, 4, 4)
        SeededRandom.nextTileValue()
        val randomModePosition = SeededRandom.nextDouble()
        SeededRandom.configure(true, 0x2048L, SeededRandom.MODE_FOUR_EVERY_FIFTH, 4, 4)
        SeededRandom.nextTileValue()
        val cycleModePosition = SeededRandom.nextDouble()
        verify(randomModePosition == cycleModePosition, "cycle mode preserves the seed's random empty-cell location stream")
        SeededRandom.configure(false, 0L)
    }

    @Test
    fun testVariantMergeRulesAndReplay() {
        GameRules.configure(GameRules.GAME_THREES)
        SeededRandom.configure(true, 0x735L, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_THREES)
        verify(GameRules.canMerge(1, 2) && GameRules.mergeResult(1, 2) == 3
                && GameRules.mergeCandidate(2, 1) == 2 && GameRules.mergeCandidate(2, 2) == -1,
            "Threes combines 1 and 2 into 3 and rejects equal low tiles")
        verify(GameRules.canMerge(3, 3) && GameRules.mergeResult(3, 3) == 6
                && !GameRules.canMerge(1, 1) && !GameRules.canMerge(2, 2),
            "Threes doubles equal tiles from 3 upward only")
        verify(GameRules.scoreValue(GameRules.GAME_THREES, 1) == 0L
                && GameRules.scoreValue(GameRules.GAME_THREES, 2) == 0L
                && GameRules.scoreValue(GameRules.GAME_THREES, 3) == 3L
                && GameRules.scoreValue(GameRules.GAME_THREES, 6) == 9L
                && GameRules.mergeScoreGain(GameRules.GAME_THREES, 3) == 3L
                && GameRules.mergeScoreGain(GameRules.GAME_THREES, 6) == 3L
                && GameRules.mergeScoreGain(GameRules.GAME_THREES, 12) == 9L,
            "Threes scores the increase in rank-based value, with 1/2 worth zero")
        verify(GameRules.singleCellMovement()
                && GameRules.tileColor(GameRules.GAME_THREES, 1) == 0xff65cdff.toInt()
                && GameRules.tileColor(GameRules.GAME_THREES, 2) == 0xffff6780.toInt()
                && GameRules.tileColor(GameRules.GAME_THREES, 3) == 0xffffffff.toInt()
                && GameRules.tileColor(GameRules.GAME_THREES, 6144) == 0xffffffff.toInt()
                && GameRules.tileTextColor(GameRules.GAME_THREES, 1) == 0xffffffff.toInt()
                && GameRules.tileTextColor(GameRules.GAME_THREES, 3) == 0xff222222.toInt()
                && GameRules.targetTileOverride() == 12288,
            "Threes uses official blue/red/white ranks, contrast and 12288 endpoint")
        verify(GameRules.tileColor(GameRules.GAME_2048, 2) == 0xffeee4da.toInt(),
            "Classic tiles are generated from the runtime vector palette too")
        val threesBoard = IntArray(16)
        threesBoard[0] = 1
        threesBoard[1] = 2
        val threes = UndoJournal(4, 4)
        threes.initializeIfNeeded(threesBoard, 0, 0L)
        val threesOutcome = apply(threes, threesBoard, 0)
        verify(threesBoard[0] == 3 && threesOutcome.scoreGained == 3L,
            "Threes 1+2 merge awards the new tile's three points")
        val equalThrees = IntArray(16)
        equalThrees[0] = 3; equalThrees[1] = 3
        val equalOutcome = apply(UndoJournal(4, 4), equalThrees, 0)
        verify(equalThrees[0] == 6 && equalOutcome.scoreGained == 3L,
            "Threes 3+3 awards only the board-score increase, not all nine tile points")
        val oneStep = IntArray(16)
        oneStep[3] = 1
        apply(UndoJournal(4, 4), oneStep, 0)
        verify(oneStep[2] == 1 && oneStep[0] == 0, "Threes moves a tile one cell rather than sliding it to the wall")
        threesBoard[3] = 1
        threes.append(0, 3, 1, 0, 0L, 0, 3L)
        val loadedThrees = UndoJournal.fromPayload(threes.toPayload(), 4, 4)
        verify(loadedThrees.stateAt(1).board[0] == 3 && loadedThrees.stateAt(1).board[3] == 1,
            "v5 history preserves Threes values, preview state and game rules")
        assertContentEquals(intArrayOf(1, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
            assertNotNull(loadedThrees.undo()).board,
            "Threes history rewinds to its non-power-of-two seed board")

        GameRules.configure(GameRules.GAME_FIBONACCI)
        verify(GameRules.canMerge(1, 1) && GameRules.mergeResult(1, 1) == 2
                && GameRules.canMerge(1, 2) && GameRules.mergeResult(1, 2) == 3
                && GameRules.canMerge(2, 3) && GameRules.mergeResult(2, 3) == 5
                && GameRules.mergeCandidate(3, 2) == 3 && GameRules.mergeCandidate(3, 3) == -1,
            "Fibonacci Add combines consecutive Fibonacci values")
        verify(!GameRules.canMerge(3, 3) && !GameRules.canMerge(2, 5) && !GameRules.canMerge(3, 8),
            "Fibonacci Add rejects nonconsecutive and non-Fibonacci sums")
        verify(!GameRules.singleCellMovement()
                && GameRules.tileColor(GameRules.GAME_FIBONACCI, 5) != GameRules.tileColor(GameRules.GAME_FIBONACCI, 8)
                && GameRules.tileTextColor(GameRules.GAME_FIBONACCI, 5) == 0xffffffff.toInt(),
            "Fibonacci strategy keeps full-slide movement and value-ranked vector tiles")
        val fibBoard = IntArray(16)
        fibBoard[0] = 1; fibBoard[1] = 2; fibBoard[2] = 3; fibBoard[3] = 5
        val fibonacci = UndoJournal(4, 4)
        fibonacci.initializeIfNeeded(fibBoard, 0, 0L)
        val fibOutcome = apply(fibonacci, fibBoard, 0)
        verify(fibBoard[0] == 3 && fibBoard[1] == 8 && fibOutcome.scoreGained == 11L,
            "Fibonacci move merges adjacent pairs once per swipe")
        fibBoard[15] = 1
        fibonacci.append(0, 15, 1, 0, 0L, 0, 11L)
        val loadedFib = UndoJournal.fromPayload(fibonacci.toPayload(), 4, 4)
        verify(loadedFib.stateAt(1).board[0] == 3 && loadedFib.stateAt(1).board[1] == 8
                && loadedFib.stateAt(1).board[15] == 1,
            "Fibonacci history serializes large and non-power-of-two tiles")
        GameRules.configure(GameRules.GAME_2048)
    }

    @Test
    fun testNegativeModeRulesAndReplay() {
        GameRules.configure(GameRules.GAME_NEGATIVE)
        val plusTwo = GameRules.negativePositiveTile(2)
        val minusTwo = GameRules.negativeNegativeTile(2)
        val plusFour = GameRules.negativePositiveTile(4)
        val minusFour = GameRules.negativeNegativeTile(4)
        val zeroOne = GameRules.negativeZeroTile(1)
        val zeroTwo = GameRules.negativeZeroTile(2)
        verify(GameRules.isValidGame(GameRules.GAME_NEGATIVE)
                && GameRules.negativeSignedValue(plusTwo) == 2
                && GameRules.negativeSignedValue(minusTwo) == -2
                && GameRules.tileLabel(GameRules.GAME_NEGATIVE, plusTwo) == "+2"
                && GameRules.tileLabel(GameRules.GAME_NEGATIVE, minusTwo) == "-2",
            "Negative stores signed tiles safely and displays their signs")
        verify(GameRules.canMerge(GameRules.GAME_NEGATIVE, plusTwo, plusTwo)
                && GameRules.mergeResult(GameRules.GAME_NEGATIVE, plusTwo, plusTwo) == plusFour
                && GameRules.canMerge(GameRules.GAME_NEGATIVE, minusTwo, minusTwo)
                && GameRules.mergeResult(GameRules.GAME_NEGATIVE, minusTwo, minusTwo) == minusFour,
            "same-sign Negative tiles double while retaining their sign")
        verify(GameRules.canMerge(GameRules.GAME_NEGATIVE, plusTwo, minusTwo)
                && GameRules.mergeResult(GameRules.GAME_NEGATIVE, plusTwo, minusTwo) == zeroOne
                && GameRules.canMerge(GameRules.GAME_NEGATIVE, plusFour, minusFour)
                && GameRules.mergeResult(GameRules.GAME_NEGATIVE, plusFour, minusFour) == zeroTwo
                && !GameRules.canMerge(GameRules.GAME_NEGATIVE, plusTwo, minusFour),
            "opposite equal magnitudes cancel into magnitude-ranked zero tiers")
        verify(GameRules.canMerge(GameRules.GAME_NEGATIVE, zeroOne, zeroOne)
                && GameRules.mergeResult(GameRules.GAME_NEGATIVE, zeroOne, zeroOne) == zeroTwo
                && !GameRules.canMerge(GameRules.GAME_NEGATIVE, zeroOne, zeroTwo)
                && GameRules.tileLabel(GameRules.GAME_NEGATIVE, zeroOne) == "0¹"
                && GameRules.tileLabel(GameRules.GAME_NEGATIVE, zeroTwo) == "0²"
                && GameRules.tileLabel(GameRules.GAME_NEGATIVE, GameRules.negativeZeroTile(12)) == "0¹²",
            "only matching zero tiers merge, producing the next tier")
        verify(GameRules.mergeScoreGain(GameRules.GAME_NEGATIVE, plusFour) == 4L
                && GameRules.mergeScoreGain(GameRules.GAME_NEGATIVE, minusFour) == 4L
                && GameRules.mergeScoreGain(GameRules.GAME_NEGATIVE, zeroOne) == 0L
                && GameRules.targetTileOverride() == Int.MAX_VALUE,
            "Negative scores signed merges by magnitude, zeros score zero, and has no tile target")
        verify(abs(GameRules.negativeSpawnProbability(100L, 100L) - 0.5) < 1e-12
                && abs(GameRules.negativeSpawnProbability(100L, 0L) - 0.55) < 1e-12
                && abs(GameRules.negativeSpawnProbability(0L, 100L) - 0.45) < 1e-12
                && abs(GameRules.negativeSpawnProbability(0L, 1000L) - 0.45) < 1e-12,
            "Negative sign spawns stay near even with a capped 5-point balance nudge")
        verify(GameRules.negativeSpawnValue(0.5, 0.1, 100L, 0L) == minusTwo
                && GameRules.negativeSpawnValue(0.95, 0.9, 0L, 100L) == plusFour,
            "Negative spawn draws retain the 90/10 magnitude mix and favor the lighter sign")
        verify(GameRules.tileColor(GameRules.GAME_NEGATIVE, minusTwo) != GameRules.tileColor(GameRules.GAME_NEGATIVE, plusTwo)
                && GameRules.tileColor(GameRules.GAME_NEGATIVE, zeroOne) != GameRules.tileColor(GameRules.GAME_NEGATIVE, zeroTwo),
            "Negative signs and zero tiers have distinct vector colors")

        val board = IntArray(16)
        board[0] = plusTwo
        board[1] = minusTwo
        val journal = UndoJournal(4, 4)
        journal.initializeIfNeeded(board, 0, 0L)
        val outcome = apply(journal, board, 0)
        verify(board[0] == zeroOne && board[1] == 0 && outcome.scoreGained == 0L,
            "Negative opposite merge produces a zero tile without score gain")
        board[2] = plusTwo
        journal.append(0, 2, plusTwo, 0, 0L, 0, 0L)
        val loaded = UndoJournal.fromPayload(journal.toPayload(), 4, 4)
        verify(loaded.stateAt(1).board.contentEquals(board)
                && assertNotNull(loaded.undo()).board.contentEquals(intArrayOf(
                    plusTwo, minusTwo, 0, 0, 0, 0, 0, 0,
                    0, 0, 0, 0, 0, 0, 0, 0)),
            "Negative signed and zero-tier board values survive journal save and undo")

        SeededRandom.configure(false, 0L, SeededRandom.MODE_RANDOM, 3, 1, GameRules.GAME_NEGATIVE)
        val negativeGrid = arrayOf(intArrayOf(plusFour, minusTwo, zeroOne))
        val generated = SeededRandom.nextTileValue(negativeGrid)
        verify(generated == GameRules.negativePositiveTile(2) || generated == GameRules.negativeNegativeTile(2)
                || generated == GameRules.negativePositiveTile(4) || generated == GameRules.negativeNegativeTile(4),
            "Negative spawn scans the board and generates only signed 2s or 4s")

        SeededRandom.configure(true, 0x4e454741L, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_2048)
        SeededRandom.nextTileValue()
        val classicLocationDraw = SeededRandom.nextDouble()
        SeededRandom.configure(true, 0x4e454741L, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_NEGATIVE)
        SeededRandom.nextTileValue()
        val negativeLocationDraw = SeededRandom.nextDouble()
        verify(classicLocationDraw == negativeLocationDraw,
            "Negative sign generation does not perturb the seeded spawn-location stream")

        SeededRandom.configure(true, 0x5eedL, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_NEGATIVE)
        for (i in 0 until 5) {
            SeededRandom.nextTileValue()
            SeededRandom.nextDouble()
        }
        val expectedNext = SeededRandom.nextTileValue()
        val expectedLocation = SeededRandom.nextDouble()
        SeededRandom.configure(true, 0x5eedL, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_NEGATIVE)
        for (i in 0 until 5) {
            SeededRandom.nextTileValue()
            SeededRandom.nextDouble()
        }
        SeededRandom.rewindToMove(3)
        verify(SeededRandom.nextTileValue() == expectedNext && SeededRandom.nextDouble() == expectedLocation,
            "Negative seeded tile and location streams replay exactly after undo/load")
        SeededRandom.configure(false, 0L)
        GameRules.configure(GameRules.GAME_2048)
    }

    @Test
    fun testVariantSpawnRules() {
        for (rows in 2..8) {
            for (columns in 2..8) {
                val cells = rows * columns
                val expected = minOf(cells, maxOf(1, (cells * 9 + 8) / 16))
                verify(GameRules.openingTileCount(GameRules.GAME_THREES, rows, columns) == expected,
                    "Threes opening deal scales with area for ${columns}x$rows")
            }
        }
        verify(GameRules.openingTileCount(GameRules.GAME_THREES, 4, 4) == 9
                && GameRules.openingTileCount(GameRules.GAME_THREES, 2, 2) == 2
                && GameRules.openingTileCount(GameRules.GAME_THREES, 2, 3) == 3
                && GameRules.openingTileCount(GameRules.GAME_THREES, 8, 8) == 36
                && GameRules.openingTileCount(GameRules.GAME_FIBONACCI, 4, 4) == 2,
            "Threes opening deal keeps 9 on 4x4 and adapts to small and large boards")

        val previousGrid = arrayOf(intArrayOf(2, 2, 2), intArrayOf(2, 2, 2))
        val currentGrid = arrayOf(intArrayOf(2, 2, 2), intArrayOf(4, 0, 0))
        val emptySpawnCells = listOf(Pair(0, 2), Pair(1, 1), Pair(1, 2))
        GameRules.configure(GameRules.GAME_THREES)
        SeededRandom.configure(false, 0L, SeededRandom.MODE_RANDOM, 3, 2, GameRules.GAME_THREES)
        SeededRandom.setSpawnDirection(0)
        val selected = SeededRandom.chooseSpawnCell(emptySpawnCells, currentGrid, previousGrid, 2, 3,
            { it.first }, { it.second })
        verify(selected != null && selected.first == 1 && selected.second == 2,
            "Threes edge spawn is limited to an edge cell on a moved line")

        SeededRandom.configure(true, 0x3344L, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_THREES)
        val basicCounts = IntArray(4)
        for (spawn in 0 until 12) {
            val value = SeededRandom.nextTileValue()
            verify(value in 1..3, "Threes basic deck deals only 1/2/3 cards")
            basicCounts[value]++
            SeededRandom.nextDouble() // the spawn-cell draw is independent of card face
            SeededRandom.afterTileSpawned(3)
        }
        verify(basicCounts[1] == 4 && basicCounts[2] == 4 && basicCounts[3] == 4,
            "Threes shuffled bag contains four of each basic card")
        verify(SeededRandom.spawnOrdinal() == 12L, "Threes card generation counts its nine-card opening and later draws")

        GameRules.configure(GameRules.GAME_FIBONACCI)
        SeededRandom.configure(true, 0xF1B0L, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_FIBONACCI)
        for (i in 0 until 40) {
            val value = SeededRandom.nextTileValue()
            verify(value == 1 || value == 2, "Fibonacci Add generates Fibonacci seeds")
        }
        GameRules.configure(GameRules.GAME_2048)
        SeededRandom.configure(false, 0L)
    }

    @Test
    fun testThreesDeckPreviewAndPersistence() {
        GameRules.configure(GameRules.GAME_THREES)
        SeededRandom.configure(true, 0xA551L, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_THREES)
        val preview = SeededRandom.previewOptions()
        verify(preview.size == 1 && preview[0] in 1..3, "Threes starts with one previewed basic card")
        val beforeDraw = SeededRandom.snapshotThreesState()
        val first = SeededRandom.nextTileValue()
        SeededRandom.afterTileSpawned(3)
        val afterDraw = SeededRandom.snapshotThreesState()
        val nextPreview = SeededRandom.previewOptions()
        SeededRandom.restoreThreesState(beforeDraw)
        verify(SeededRandom.previewOptions().contentEquals(preview) && SeededRandom.nextTileValue() == first,
            "Threes preview and upcoming card restore exactly from a saved deck snapshot")
        SeededRandom.afterTileSpawned(3)
        verify(SeededRandom.snapshotThreesState() == afterDraw
                && SeededRandom.previewOptions().contentEquals(nextPreview),
            "Threes card bag PRNG and next-card preview replay deterministically")

        var sawSingleBonus = false
        var seed = 0L
        while (seed < 2000L && !sawSingleBonus) {
            SeededRandom.configure(true, seed, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_THREES)
            SeededRandom.afterTileSpawned(48)
            val choices = SeededRandom.previewOptions()
            sawSingleBonus = choices.size == 1 && choices[0] == 6
            seed++
        }
        verify(sawSingleBonus, "Threes bonus pool begins at 6 when the high card is 48")

        var sawBonusTriplet = false
        seed = 0L
        while (seed < 2000L && !sawBonusTriplet) {
            SeededRandom.configure(true, seed, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_THREES)
            SeededRandom.afterTileSpawned(384)
            val choices = SeededRandom.previewOptions()
            if (choices.size == 3) {
                verify(choices[1] == choices[0] * 2 && choices[2] == choices[1] * 2
                        && choices[0] >= 6 && choices[2] <= 48,
                    "Threes bonus preview is a consecutive eligible triplet")
                sawBonusTriplet = true
            }
            seed++
        }
        verify(sawBonusTriplet, "Threes exposes three consecutive bonus choices when available")

        SeededRandom.configure(true, 0xBADA55L, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_THREES)
        val board = IntArray(16)
        board[0] = 1; board[1] = 2
        val journal = UndoJournal(4, 4)
        journal.initializeIfNeeded(board, 0, 0L)
        val seedState = SeededRandom.snapshotThreesState()
        val outcome = apply(journal, board, 0)
        val spawned = SeededRandom.nextTileValue()
        board[15] = spawned
        SeededRandom.nextDouble()
        SeededRandom.afterTileSpawned(3)
        journal.append(0, 15, spawned, 0, 0L, 0, outcome.scoreGained)
        val tipState = SeededRandom.snapshotThreesState()
        val restored = UndoJournal.fromPayload(journal.toPayload(), 4, 4)
        verify(seedState == restored.stateAt(0).threesState && tipState == restored.stateAt(1).threesState,
            "Threes journal v5 stores the deck and preview at both history positions")
        SeededRandom.configure(false, 0L, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_THREES)
        SeededRandom.restoreThreesState(restored.stateAt(1).threesState!!)
        verify(SeededRandom.snapshotThreesState() == tipState,
            "Threes history restoration reinstates the exact next-card stream")

        val legacyThrees = UndoJournal.fromPayload(legacyV4Threes(), 4, 4)
        verify(legacyThrees.stateAt(0).score == 6L && legacyThrees.stateAt(1).score == 9L,
            "v4 Threes history migrates cumulative awards to official board-score values")
        GameRules.configure(GameRules.GAME_2048)
        SeededRandom.configure(false, 0L)
    }

    @Test
    fun testBlackjackRulesDeckAndReplay() {
        GameRules.configure(GameRules.GAME_BLACKJACK)
        verify(GameRules.isValidGame(GameRules.GAME_BLACKJACK)
                && GameRules.gameName(GameRules.GAME_BLACKJACK) == "Blackjack"
                && GameRules.openingTileCount(GameRules.GAME_BLACKJACK, 4, 4) == 2
                && GameRules.targetTileOverride() == Int.MAX_VALUE,
            "Blackjack is a valid two-card-opening mode without a premature 2048 win target")
        verify(BlackjackRules.cardValue(1) == 1 && BlackjackRules.cardValue(10) == 10
                && BlackjackRules.cardValue(11) == 10 && BlackjackRules.cardValue(12) == 10
                && BlackjackRules.cardValue(13) == 10
                && BlackjackRules.cardRankLabel(1) == "A"
                && BlackjackRules.cardRankLabel(11) == "J"
                && BlackjackRules.cardSuit(14) == 1
                && BlackjackRules.redSuit(14)
                && BlackjackRules.suitSymbol(0) == "♠",
            "standard Blackjack ranks and decorative suits map to the 52 physical cards")

        val powerOne = BlackjackRules.powerTile(1)
        val powerTwo = BlackjackRules.powerTile(2)
        verify(!GameRules.canMerge(GameRules.GAME_BLACKJACK, 7, 20)
                && GameRules.canMerge(GameRules.GAME_BLACKJACK, powerOne, powerOne)
                && GameRules.mergeResult(GameRules.GAME_BLACKJACK, powerOne, powerOne) == powerTwo
                && GameRules.tileLabel(GameRules.GAME_BLACKJACK, powerOne) == "21¹"
                && GameRules.tileLabel(GameRules.GAME_BLACKJACK, powerTwo) == "21²",
            "only equal 21 powers merge pairwise, advancing one power per move")

        val threeSevens = BlackjackRules.move(intArrayOf(7, 20, 33, 0), 1, 4, 0)
        verify(threeSevens.board.contentEquals(intArrayOf(powerOne, 0, 0, 0))
                && threeSevens.recycledCards.contentEquals(intArrayOf(7, 20, 33))
                && threeSevens.scoreGained == 21L && threeSevens.hasMerges
                && threeSevens.motions.size == 1
                && threeSevens.motions[0].sourceCell == 2
                && threeSevens.motions[0].destinationCell == 0
                && threeSevens.motions[0].merged,
            "three contiguous sevens total exactly 21 and recycle all three physical cards")
        val sixCards = BlackjackRules.move(intArrayOf(1, 2, 3, 4, 5, 6, 0), 1, 7, 0)
        verify(sixCards.board[0] == powerOne && sixCards.recycledCards.size == 6 && sixCards.scoreGained == 21L,
            "an exact-21 merge can consume more than three consecutive cards")
        val overflowWindow = BlackjackRules.move(intArrayOf(10, 23, 2, 9), 1, 4, 0)
        verify(overflowWindow.board.contentEquals(intArrayOf(10, powerOne, 0, 0))
                && overflowWindow.recycledCards.contentEquals(intArrayOf(23, 2, 9)),
            "an over-21 prefix stays intact while a later contiguous subgroup can total 21")
        val powers = BlackjackRules.move(intArrayOf(powerOne, powerOne, powerOne), 1, 3, 0)
        verify(powers.board.contentEquals(intArrayOf(powerTwo, powerOne, 0))
                && powers.scoreGained == 441L && powers.highestPowerRank == 2
                && powers.hasMerges && powers.motions.size == 2
                && powers.motions[0].merged && !powers.motions[1].merged,
            "one power merge advances one rank without cascading into a second merge")
        verify(BlackjackRules.hasLegalMove(intArrayOf(7, 20, 33, 2), 1, 4)
                && !BlackjackRules.hasLegalMove(intArrayOf(1, 2, 3, 4), 1, 4),
            "full-board move detection recognizes multi-card 21 groups but rejects dead rows")

        BlackjackDeck.reset(0xB1ACL)
        val shuffled = BlackjackDeck.snapshot()
        val firstCard = BlackjackDeck.draw()
        BlackjackDeck.reset(0xB1ACL)
        verify(BlackjackDeck.snapshot() == shuffled && BlackjackDeck.draw() == firstCard
                && BlackjackDeck.remaining() == 51,
            "a seeded Blackjack deck shuffles reproducibly and draws from its top")
        val partial = BlackjackDeck.snapshot()
        val nextCard = BlackjackDeck.draw()
        verify(BlackjackDeck.restore(partial) && BlackjackDeck.draw() == nextCard,
            "the ordered remaining deck survives an exact snapshot and restore")
        verify(BlackjackDeck.restore("1|0|") && BlackjackDeck.remaining() == 0,
            "an empty draw pile is represented and restored cleanly")
        BlackjackDeck.returnCards(intArrayOf(1, 14))
        verify(BlackjackDeck.remaining() == 2 && BlackjackDeck.draw() == 1 && BlackjackDeck.draw() == 14,
            "merged physical cards return in order at the bottom of an empty deck")
        verify(!BlackjackDeck.restore("bad") && BlackjackDeck.remaining() == 0,
            "invalid deck snapshots are rejected without corrupting the active pile")

        GameRules.configure(GameRules.GAME_BLACKJACK)
        SeededRandom.configure(true, 0xC4D5L, SeededRandom.MODE_RANDOM, 4, 1, GameRules.GAME_BLACKJACK)
        val used = intArrayOf(1, 10, 23)
        val remainder = StringBuilder("1|49|")
        val excluded = BooleanArray(53)
        for (card in used) excluded[card] = true
        var separator = false
        for (card in 1..52) if (!excluded[card]) {
            if (separator) remainder.append(',')
            remainder.append(card)
            separator = true
        }
        verify(BlackjackDeck.restore(remainder.toString()),
            "test setup constructs a valid draw pile with the opening cards held on board")
        val board = intArrayOf(1, 10, 23, 0)
        val journal = UndoJournal(1, 4)
        journal.initializeIfNeeded(board, 0, 0L)
        val seedDeck = BlackjackDeck.snapshot()
        val move = BlackjackRules.move(board, 1, 4, 0)
        move.board.copyInto(board)
        BlackjackDeck.returnCards(move.recycledCards)
        val spawned = BlackjackDeck.draw()
        board[3] = spawned
        journal.append(0, 3, spawned, 0, 0L, 0, move.scoreGained)
        val tipDeck = BlackjackDeck.snapshot()
        val restored = UndoJournal.fromPayload(journal.toPayload(), 1, 4)
        verify(restored.stateAt(1).board.contentEquals(board)
                && seedDeck == restored.stateAt(0).threesState
                && tipDeck == restored.stateAt(1).threesState,
            "Blackjack journal v8 replays the board and stores the draw pile at every cursor")
        val back = assertNotNull(restored.undo())
        SeededRandom.restoreModeState(back.threesState!!)
        verify(back.board.contentEquals(intArrayOf(1, 10, 23, 0)) && BlackjackDeck.snapshot() == seedDeck,
            "undo restores both the pre-merge cards and the exact draw-pile order")
        val forward = restored.moveTo(1)
        SeededRandom.restoreModeState(forward.threesState!!)
        verify(forward.board.contentEquals(board) && BlackjackDeck.snapshot() == tipDeck,
            "history browsing forward restores recycled cards and the exact next draw")
        GameRules.configure(GameRules.GAME_2048)
        SeededRandom.configure(false, 0L, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_2048)
    }

    @Test
    fun testGameModifierConfiguration() {
        val configured = GameModifiers.builder()
            .enableSpecial(GameModifiers.TILE_BOMB, true)
            .enableSpecial(GameModifiers.TILE_BLOCKER, true)
            .allowNonstandardResults(true).movableBlockers(true)
            .addAmount(7).multiplier(3).converter(5, 21).splitterParts(4)
            .enableSpawnModifier(GameModifiers.SPAWN_MULTIPLE, true)
            .enableSpawnModifier(GameModifiers.SPAWN_WEIGHTED, true)
            .spawnsPerMove(3).spawnValues(intArrayOf(1, 3, 9), intArrayOf(60, 30, 10))
            .build()
        val restored = GameModifiers.decode(configured.encode())
        verify(restored.specialMask == configured.specialMask
                && restored.allowNonstandardResults && restored.movableBlockers
                && restored.addAmount == 7 && restored.multiplier == 3
                && restored.converterFrom == 5 && restored.converterTo == 21
                && restored.splitterParts == 4,
            "special-tile options survive settings serialization")
        verify(restored.spawnMask == configured.spawnMask && restored.spawnsPerMove == 3
                && restored.spawnValues.contentEquals(intArrayOf(1, 3, 9))
                && restored.spawnWeights.contentEquals(intArrayOf(60, 30, 10)),
            "spawn values, weights and count survive settings serialization")
        verify(GameModifiers.isSpecialTile(GameModifiers.specialTile(GameModifiers.TILE_BOMB))
                && GameModifiers.specialType(GameModifiers.specialTile(GameModifiers.TILE_BOMB)) == GameModifiers.TILE_BOMB
                && !GameModifiers.isSpecialTile(0x40000020),
            "special tiles use disjoint journal-safe identifiers")
        verify(GameModifiers.builder().enableSpawnModifier(GameModifiers.SPAWN_NONE, true)
                .enableSpawnModifier(GameModifiers.SPAWN_MULTIPLE, true).build()
                .incompatibility(GameModifiers.SPAWN_NONE) != null,
            "no-spawn conflicts are reported for the setup UI")
        verify(GameModifiers.builder().enableSpawnModifier(GameModifiers.SPAWN_FIXED, true)
                .enableSpawnModifier(GameModifiers.SPAWN_VALUE_LIST, true).build()
                .incompatibility(GameModifiers.SPAWN_VALUE_LIST) != null,
            "fixed and multiple-valued spawns are reported as incompatible")
        verify(GameModifiers.decode("broken").specialMask == 0,
            "invalid modifier data safely falls back to base gameplay")
        val doubling = GameModifiers.builder().enableSpecial(GameModifiers.TILE_DOUBLE, true).build()
        val doubleTile = GameModifiers.specialTile(GameModifiers.TILE_DOUBLE)
        verify(GameRules.canMerge(GameRules.GAME_2048, doubling, doubleTile, 2)
                && GameRules.mergeResult(GameRules.GAME_2048, doubling, doubleTile, 2) == 4,
            "×2 special tiles double the numeric tile they merge with")
        val strictAdd = GameModifiers.builder().enableSpecial(GameModifiers.TILE_ADD, true).addAmount(2).build()
        val looseAdd = strictAdd.toBuilder().allowNonstandardResults(true).build()
        val addTile = GameModifiers.specialTile(GameModifiers.TILE_ADD)
        verify(!GameRules.canMerge(GameRules.GAME_FIBONACCI, strictAdd, addTile, 2)
                && GameRules.canMerge(GameRules.GAME_FIBONACCI, looseAdd, addTile, 2)
                && GameRules.mergeResult(GameRules.GAME_FIBONACCI, looseAdd, addTile, 2) == 4,
            "strict special merges reject non-Fibonacci outputs while permissive mode allows them")
        val wildcard = GameModifiers.builder().enableSpecial(GameModifiers.TILE_WILDCARD, true).build()
        val wildcardTile = GameModifiers.specialTile(GameModifiers.TILE_WILDCARD)
        verify(GameRules.canMerge(GameRules.GAME_FIBONACCI, wildcard, wildcardTile, 3)
                && GameRules.mergeResult(GameRules.GAME_FIBONACCI, wildcard, wildcardTile, 3) == 5,
            "Fibonacci wildcard supplies the matching value to reach the next Fibonacci tile")
        val half = GameModifiers.builder().enableSpecial(GameModifiers.TILE_HALF, true).build()
        val halfTile = GameModifiers.specialTile(GameModifiers.TILE_HALF)
        verify(GameRules.canMerge(GameRules.GAME_THREES, half, halfTile, 4)
                && GameRules.mergeResult(GameRules.GAME_THREES, half, halfTile, 4) == 2,
            "divide-by-two tile halves a value when the result is legal in Threes")
        val joker = GameModifiers.builder().enableSpecial(GameModifiers.TILE_JOKER, true).build()
        val jokerTile = GameModifiers.specialTile(GameModifiers.TILE_JOKER)
        verify(GameRules.mergeResult(GameRules.GAME_2048, joker, jokerTile, 4) == 8,
            "Joker matches its partner value for the active merge rule")
        val converter = GameModifiers.builder()
            .enableSpecial(GameModifiers.TILE_CONVERTER, true).converter(3, 5).build()
        val converterTile = GameModifiers.specialTile(GameModifiers.TILE_CONVERTER)
        verify(GameRules.canMerge(GameRules.GAME_FIBONACCI, converter, converterTile, 3)
                && GameRules.mergeResult(GameRules.GAME_FIBONACCI, converter, converterTile, 3) == 5
                && !GameRules.canMerge(GameRules.GAME_FIBONACCI, converter, converterTile, 5)
                && !GameRules.canMerge(GameRules.GAME_FIBONACCI,
                    converter.toBuilder().allowNonstandardResults(true).build(), converterTile, 5)
                && !GameRules.canMerge(GameRules.GAME_2048,
                    converter.toBuilder().converter(3, 3).build(), converterTile, 3),
            "converter only consumes its configured input instead of silently absorbing any other tile")
        val negativeAdd = GameModifiers.builder().enableSpecial(GameModifiers.TILE_ADD, true).addAmount(2).build()
        val negativeAddTile = GameModifiers.specialTile(GameModifiers.TILE_ADD)
        verify(GameRules.mergeResult(GameRules.GAME_NEGATIVE, negativeAdd, negativeAddTile,
                GameRules.negativeNegativeTile(2)) == GameRules.negativeZeroTile(1),
            "special arithmetic can cancel signed Negative tiles into a zero tier")
        val nullTile = GameModifiers.builder().enableSpecial(GameModifiers.TILE_NULL, true).build()
        verify(!GameRules.canMerge(GameRules.GAME_2048, nullTile, GameModifiers.specialTile(GameModifiers.TILE_NULL), 2),
            "legacy Null tiles remain non-mergeable")
        GameRules.configure(GameRules.GAME_2048)
        GameRules.configureModifiers(nullTile)
        val nullBoard = intArrayOf(GameModifiers.specialTile(GameModifiers.TILE_NULL), 2, 0)
        apply(UndoJournal(1, 3), nullBoard, 0)
        verify(nullBoard.contentEquals(intArrayOf(GameModifiers.specialTile(GameModifiers.TILE_NULL), 2, 0)),
            "legacy Null does not collapse into or erase its neighboring numeric tile")
        val matchingConverter = converter.toBuilder().converter(2, 4).build()
        val unmatchedConverterBoard = intArrayOf(GameModifiers.specialTile(GameModifiers.TILE_CONVERTER), 4, 0)
        GameRules.configureModifiers(matchingConverter)
        apply(UndoJournal(1, 3), unmatchedConverterBoard, 0)
        verify(unmatchedConverterBoard.contentEquals(
                intArrayOf(GameModifiers.specialTile(GameModifiers.TILE_CONVERTER), 4, 0)),
            "an unmatched Converter and its partner remain separate instead of vanishing into a no-op merge")
        GameRules.configureModifiers(GameModifiers.defaults())
        val x2 = GameModifiers.builder().enableSpecial(GameModifiers.TILE_DOUBLE, true).build()
        val multiplier2 = GameModifiers.builder()
            .enableSpecial(GameModifiers.TILE_MULTIPLIER, true).multiplier(2).build()
        verify(GameRules.mergeResult(GameRules.GAME_2048, x2, GameModifiers.specialTile(GameModifiers.TILE_DOUBLE), 8)
                == GameRules.mergeResult(GameRules.GAME_2048, multiplier2,
                    GameModifiers.specialTile(GameModifiers.TILE_MULTIPLIER), 8),
            "fixed ×2 and configurable Multiplier are equivalent when the factor is two")
        val wildcardAndJoker = GameModifiers.builder()
            .enableSpecial(GameModifiers.TILE_WILDCARD, true)
            .enableSpecial(GameModifiers.TILE_JOKER, true).build()
        verify(GameRules.mergeResult(GameRules.GAME_2048, wildcardAndJoker, GameModifiers.specialTile(GameModifiers.TILE_WILDCARD), 8)
                == GameRules.mergeResult(GameRules.GAME_2048, wildcardAndJoker, GameModifiers.specialTile(GameModifiers.TILE_JOKER), 8),
            "Wildcard and Joker duplicate one another under standard Classic 2048 rules")
        val negativeTwo = GameModifiers.signedValueTile(-2)
        val negativeFour = GameModifiers.signedValueTile(-4)
        verify(GameRules.tileLabel(GameRules.GAME_2048, negativeTwo) == "-2"
                && GameRules.canMerge(GameRules.GAME_2048, negativeTwo, negativeTwo)
                && GameRules.mergeResult(GameRules.GAME_2048, negativeTwo, negativeTwo) == negativeFour,
            "negative spawns render and merge as signed values without using empty-cell zero")
        testBombAndSplitterEffects()
    }

    private fun testBombAndSplitterEffects() {
        GameRules.configure(GameRules.GAME_2048)
        val bombRules = GameModifiers.builder().enableSpecial(GameModifiers.TILE_BOMB, true).build()
        GameRules.configureModifiers(bombRules)
        verify(GameRules.victoryValue(GameRules.mergeResult(GameRules.GAME_2048, bombRules,
                GameModifiers.specialTile(GameModifiers.TILE_BOMB), 2)) == 2,
            "bomb's temporary effect marker does not count as an instant target win")
        val bombBoard = IntArray(9)
        bombBoard[4] = GameModifiers.specialTile(GameModifiers.TILE_BOMB)
        bombBoard[5] = 2
        bombBoard[1] = 4
        bombBoard[3] = 8
        bombBoard[7] = 16
        val bombJournal = UndoJournal(3, 3)
        apply(bombJournal, bombBoard, 2)
        verify(bombBoard[5] == 2 && bombBoard[1] == 0 && bombBoard[3] == 0 && bombBoard[4] == 0 && bombBoard[7] == 0,
            "bomb detonation on merge clears all neighboring tiles, preserving its merge result")

        val splitterRules = GameModifiers.builder()
            .enableSpecial(GameModifiers.TILE_SPLITTER, true).splitterParts(2).build()
        GameRules.configureModifiers(splitterRules)
        val splitBoard = IntArray(9)
        splitBoard[4] = GameModifiers.specialTile(GameModifiers.TILE_SPLITTER)
        splitBoard[5] = 8
        apply(UndoJournal(3, 3), splitBoard, 2)
        var fours = 0
        var sum = 0
        for (value in splitBoard) {
            if (value == 4) fours++
            sum += value
        }
        verify(fours == 2 && sum == 8, "splitter divides a merged tile into configured smaller pieces")

        GameRules.configure(GameRules.GAME_FIBONACCI)
        val fibSplitBoard = IntArray(9)
        fibSplitBoard[4] = GameModifiers.specialTile(GameModifiers.TILE_SPLITTER)
        fibSplitBoard[5] = 8
        GameRules.configureModifiers(splitterRules)
        apply(UndoJournal(3, 3), fibSplitBoard, 2)
        var invalidFours = 0
        for (value in fibSplitBoard) if (value == 4) invalidFours++
        verify(fibSplitBoard[5] == 8 && invalidFours == 0,
            "strict Fibonacci splitting preserves a legal result rather than creating dead 4 tiles")
        val permissiveSplitter = splitterRules.toBuilder().allowNonstandardResults(true).build()
        val permissiveFibSplitBoard = IntArray(9)
        permissiveFibSplitBoard[4] = GameModifiers.specialTile(GameModifiers.TILE_SPLITTER)
        permissiveFibSplitBoard[5] = 8
        GameRules.configureModifiers(permissiveSplitter)
        apply(UndoJournal(3, 3), permissiveFibSplitBoard, 2)
        var permissiveFours = 0
        for (value in permissiveFibSplitBoard) if (value == 4) permissiveFours++
        verify(permissiveFours == 2, "permissive Fibonacci splitting may explicitly create nonstandard pieces")

        GameRules.configure(GameRules.GAME_NEGATIVE)
        val negativeSplitter = GameModifiers.builder()
            .enableSpecial(GameModifiers.TILE_SPLITTER, true).splitterParts(2).build()
        GameRules.configureModifiers(negativeSplitter)
        val negativeSplitBoard = IntArray(9)
        negativeSplitBoard[4] = GameModifiers.specialTile(GameModifiers.TILE_SPLITTER)
        negativeSplitBoard[5] = GameRules.negativeNegativeTile(8)
        apply(UndoJournal(3, 3), negativeSplitBoard, 2)
        var negativeEights = 0
        for (value in negativeSplitBoard) {
            if (GameRules.negativeSignedValue(value) == -4) negativeEights++
        }
        verify(negativeEights == 2, "splitter decodes and re-encodes negative-mode tile magnitudes correctly")

        GameRules.configure(GameRules.GAME_2048)
        val blocker = GameModifiers.specialTile(GameModifiers.TILE_BLOCKER)
        val fixed = GameModifiers.builder()
            .enableSpecial(GameModifiers.TILE_BLOCKER, true).movableBlockers(false).build()
        GameRules.configureModifiers(fixed)
        val fixedBoard = intArrayOf(2, 2, blocker, 2, 2)
        apply(UndoJournal(1, 5), fixedBoard, 0)
        verify(fixedBoard.contentEquals(intArrayOf(4, 0, blocker, 4, 0)),
            "fixed blockers divide a swipe into independent movement segments")
        val movable = fixed.toBuilder().movableBlockers(true).build()
        GameRules.configureModifiers(movable)
        val movableBoard = intArrayOf(2, 2, blocker, 2, 2)
        apply(UndoJournal(1, 5), movableBoard, 0)
        verify(movableBoard.contentEquals(intArrayOf(4, blocker, 4, 0, 0)),
            "movable blockers slide as non-merging tiles")
        GameRules.configureModifiers(GameModifiers.defaults())
    }

    @Test
    fun testConfiguredSpawnModifiers() {
        GameRules.configure(GameRules.GAME_2048)
        val fixed = GameModifiers.builder()
            .enableSpawnModifier(GameModifiers.SPAWN_FIXED, true).fixedValue(7).build()
        GameRules.configureModifiers(fixed)
        SeededRandom.configure(true, 44L, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_2048)
        verify(SeededRandom.nextTileValue() == 7, "fixed spawn modifier emits its configured value")

        val list = GameModifiers.builder()
            .enableSpawnModifier(GameModifiers.SPAWN_VALUE_LIST, true)
            .enableSpawnModifier(GameModifiers.SPAWN_WEIGHTED, true)
            .spawnValues(intArrayOf(3, 9), intArrayOf(1, 1)).build()
        GameRules.configureModifiers(list)
        SeededRandom.configure(true, 44L, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_2048)
        val listedValue = SeededRandom.nextTileValue()
        verify(list.spawnValues.size == 2 && (listedValue == 3 || listedValue == 9),
            "weighted list spawns only configured values")

        val specialSpawn = GameModifiers.builder()
            .enableSpecial(GameModifiers.TILE_BOMB, true)
            .enableSpawnModifier(GameModifiers.SPAWN_SPECIAL, true)
            .specialSpawnPercent(100).build()
        GameRules.configureModifiers(specialSpawn)
        SeededRandom.configure(true, 44L, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_2048)
        verify(GameModifiers.specialType(SeededRandom.nextTileValue()) == GameModifiers.TILE_BOMB,
            "special-spawn modifier selects an enabled special tile")

        val signed = GameModifiers.builder()
            .enableSpawnModifier(GameModifiers.SPAWN_NEGATIVE, true)
            .negativePercent(100).build()
        GameRules.configureModifiers(signed)
        SeededRandom.configure(true, 44L, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_2048)
        val negative = SeededRandom.nextTileValue()
        verify(GameModifiers.isSignedValueTile(negative) && GameModifiers.signedValue(negative) < 0,
            "negative-spawn modifier creates an encoded negative tile")

        val multiple = GameModifiers.builder()
            .enableSpawnModifier(GameModifiers.SPAWN_MULTIPLE, true)
            .spawnsPerMove(3).build()
        GameRules.configureModifiers(multiple)
        SeededRandom.setSpawnDirection(0)
        verify(SeededRandom.shouldSpawn() && SeededRandom.additionalSpawnCount() == 2,
            "multiple-spawn option requests the configured extra placements")
        SeededRandom.finishSpawnBatch()
        val none = GameModifiers.builder().enableSpawnModifier(GameModifiers.SPAWN_NONE, true).build()
        GameRules.configureModifiers(none)
        SeededRandom.setSpawnDirection(1)
        verify(!SeededRandom.shouldSpawn() && SeededRandom.additionalSpawnCount() == 0,
            "no-spawn option suppresses post-move placements")
        SeededRandom.finishSpawnBatch()
        verify(SeededRandom.shouldSpawn(), "no-spawn mode retains the opening deal")
        GameRules.configureModifiers(GameModifiers.defaults())
        SeededRandom.configure(false, 0L, SeededRandom.MODE_RANDOM, 4, 4, GameRules.GAME_2048)
    }

    @Test
    fun testMultipleAndNoSpawnJournalEvents() {
        GameRules.configure(GameRules.GAME_2048)
        GameRules.configureModifiers(GameModifiers.defaults())
        val initial = intArrayOf(2, 2, 0, 0)
        val journal = UndoJournal(1, 4)
        journal.initializeIfNeeded(initial, 0, 0L)
        val board = initial.copyOf()
        apply(journal, board, 0)
        journal.appendSpawns(0, intArrayOf(2, 3), intArrayOf(2, 4), 0, 0L, 0, 4L)
        val restored = UndoJournal.fromPayload(journal.toPayload(), 1, 4)
        verify(restored.stateAt(1).board.contentEquals(intArrayOf(4, 0, 2, 4)),
            "journal v7 replays multiple distinct spawns after a merge")

        val noSpawn = UndoJournal(1, 4)
        noSpawn.initializeIfNeeded(initial, 0, 0L)
        val merged = initial.copyOf()
        apply(noSpawn, merged, 0)
        noSpawn.appendSpawns(0, IntArray(0), IntArray(0), 0, 0L, 0, 4L)
        val noSpawnReload = UndoJournal.fromPayload(noSpawn.toPayload(), 1, 4)
        verify(noSpawnReload.stateAt(1).board.contentEquals(intArrayOf(4, 0, 0, 0)),
            "journal v7 replays a legal move without a spawn")
        verify(journal.spawnCountAtCursor() == 4 && noSpawn.spawnCountAtCursor() == 2,
            "journal cursor counts actual tile placements for deterministic RNG rewind")
    }

    @Test
    fun testModifierAwareJournalRoundTrip() {
        GameRules.configure(GameRules.GAME_FIBONACCI)
        val rules = GameModifiers.builder()
            .enableSpecial(GameModifiers.TILE_ADD, true)
            .allowNonstandardResults(true).addAmount(2).build()
        GameRules.configureModifiers(rules)
        val special = GameModifiers.specialTile(GameModifiers.TILE_ADD)
        val initial = intArrayOf(special, 2)
        val journal = UndoJournal(1, 2)
        journal.initializeIfNeeded(initial, 0, 0L)
        val restored = UndoJournal.fromPayload(journal.toPayload(), 1, 2)
        val moved = restored.stateAt(0).board
        apply(restored, moved, 0)
        verify(moved.contentEquals(intArrayOf(4, 0)), "journal v6 keeps permissive special merge rules through reload")
        GameRules.configure(GameRules.GAME_2048)
        GameRules.configureModifiers(GameModifiers.defaults())
    }

    companion object {
        private const val MAGIC = 0x554e444f
    }
}
