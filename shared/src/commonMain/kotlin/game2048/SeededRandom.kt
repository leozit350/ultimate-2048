package game2048

/**
 * Deterministic RNG and tile-generation hooks for the engine.
 *
 *  - Every draw comes from a SplitMix64 stream. The platform layer passes a freshly generated
 *    seed for unseeded play; apart from [RNG_FRESH], the engine itself never reads entropy.
 *  - A grid is `Array<IntArray>` indexed [row][column] with 0 for an empty cell.
 *  - Persistence (save files) belongs to the platform layer. The snapshot/restore functions here
 *    are the pure data functions it should call.
 *
 * Depends on [GameRules] and [GameModifiers].
 */
object SeededRandom {
    const val MODE_RANDOM: Int = 0
    const val MODE_FOUR_EVERY_FIFTH: Int = 1

    /**
     * How draws are produced after the opening deal.
     *  - [RNG_STREAM]: one stream per run. Draw n of the run is fixed by the seed and the placement
     *    count, so a different move after an undo still gets the same draws.
     *  - [RNG_BOARD]: every spawn batch reseeds from the seed, the placement count, the direction and
     *    the board the move left. Replaying the same moves gives the same tiles; a different move
     *    rolls new ones. The opening deal comes from the seed alone.
     *  - [RNG_FRESH]: every spawn batch and opening deal reseeds from [entropy], so nothing repeats
     *    and an undo rerolls.
     */
    const val RNG_STREAM: Int = 0
    const val RNG_BOARD: Int = 1
    const val RNG_FRESH: Int = 2

    /** Entropy for [RNG_FRESH]. Tests may replace it. */
    var entropy: () -> Long = { kotlin.random.Random.Default.nextLong() }

    private const val BOARD_SALT: Long = 0x424F415244534545L // "BOARDSEE"

    private const val GOLDEN_GAMMA: Long = -7046029254386353131L // 0x9E3779B97F4A7C15
    private const val NEGATIVE_SIGN_SALT: Long = 0x4E45474154495645L
    private const val MIX1: Long = -4658895280553007687L // 0xBF58476D1CE4E5B9
    private const val MIX2: Long = -7723592293110705685L // 0x94D049BB133111EB
    private const val SPECIAL_SALT: Long = -3335678366873096957L // 0xD1B54A32D192ED03
    private const val UNIT_DIVISOR: Double = 9007199254740992.0 // 2^53, so x * 2^-53 == x / 2^53

    private const val EXP_BIT_MASK: Long = 0x7FF0000000000000L
    private const val SIGNIF_BIT_MASK: Long = 0x000FFFFFFFFFFFFFL

    private var enabled = false
    private var initialSeed = 0L
    private var state = 0L
    private var negativeSignState = 0L
    private var spawnMode = MODE_RANDOM
    private var rngMode = RNG_STREAM
    private var gameType = GameRules.GAME_2048
    private var boardColumns = 4
    private var boardRows = 4
    private var spawnOrdinal = 0L
    private var spawnedBoardSum = 0L
    private var nextFourGeneration = -1L
    private var spawnDirection = -1
    private val threesBag = IntArray(12)
    private var threesBagIndex = 0
    private var threesPreview = IntArray(0)
    private var lastSpawnWasOpening = false

    /** One function with defaults for the optional arguments. */
    fun configure(
        useSeed: Boolean,
        seed: Long,
        mode: Int = MODE_RANDOM,
        columns: Int = 4,
        rows: Int = 4,
        type: Int = GameRules.GAME_2048,
        rng: Int = RNG_STREAM,
    ) {
        enabled = useSeed
        rngMode = if (rng == RNG_BOARD || rng == RNG_FRESH) rng else RNG_STREAM
        gameType = if (GameRules.isValidGame(type)) type else GameRules.GAME_2048
        initialSeed = seed
        spawnMode = if (mode == MODE_FOUR_EVERY_FIFTH) MODE_FOUR_EVERY_FIFTH else MODE_RANDOM
        boardColumns = if (columns >= 2 && columns <= 8) columns else 4
        boardRows = if (rows >= 2 && rows <= 8) rows else 4
        reset()
    }

    fun reset() {
        if (rngMode == RNG_FRESH) {
            state = entropy()
            negativeSignState = entropy()
        } else {
            state = initialSeed
            negativeSignState = initialSeed xor NEGATIVE_SIGN_SALT
        }
        spawnOrdinal = 0L
        spawnedBoardSum = 0L
        nextFourGeneration = -1L
        spawnDirection = -1
        lastSpawnWasOpening = false
        threesBagIndex = 0
        threesPreview = IntArray(0)
        if (gameType == GameRules.GAME_THREES) {
            shuffleThreesBag()
            prepareThreesPreview(3)
        } else if (gameType == GameRules.GAME_BLACKJACK) {
            BlackjackDeck.reset(initialSeed)
        }
    }

    /** Restore RNG and schedule state after the current board has been restored. */
    fun rewindToMove(moves: Int) {
        val acceptedMoves = maxOf(0, moves)
        val openingTiles = GameRules.openingTileCount(gameType, boardRows, boardColumns)
        rewindToPlacements(openingTiles + acceptedMoves)
    }

    /** Compatibility overload for old callers where every accepted move spawned one tile. */
    fun rewindToMove(moves: Int, board: IntArray?) {
        val acceptedMoves = maxOf(0, moves)
        val openingTiles = GameRules.openingTileCount(gameType, boardRows, boardColumns)
        rewindToPlacements(openingTiles + acceptedMoves, board)
    }

    /** Rewinds RNG streams by actual placements, supporting zero and multiple spawns per move. */
    fun rewindToPlacements(placementCount: Int) {
        spawnOrdinal = maxOf(0, placementCount).toLong()
        rebuildScheduledState(spawnOrdinal)
        restoreRandomStream(spawnOrdinal)
        spawnDirection = -1
    }

    fun rewindToPlacements(placementCount: Int, board: IntArray?) {
        spawnOrdinal = maxOf(0, placementCount).toLong()
        spawnedBoardSum = sum(board)
        nextFourGeneration = if (gameType == GameRules.GAME_2048 && spawnMode == MODE_FOUR_EVERY_FIFTH) {
            firstFutureFourGeneration(spawnedBoardSum, spawnOrdinal, boardColumns, boardRows)
        } else {
            -1L
        }
        restoreRandomStream(spawnOrdinal)
        spawnDirection = -1
    }

    /** Returns [positive, negative] mass of a grid, or zeros for a null grid. */
    private fun negativeBoardMass(grid: Array<IntArray>?): LongArray {
        var positive = 0L
        var negative = 0L
        if (grid == null) return longArrayOf(positive, negative)
        for (row in grid) {
            for (value in row) {
                val signed = GameRules.negativeSignedValue(value)
                if (signed > 0) positive += signed.toLong()
                else if (signed < 0) negative -= signed.toLong()
            }
        }
        return longArrayOf(positive, negative)
    }

    /** (nextNegativeLongInternal() >>> 11) * 2^-53. */
    private fun nextNegativeSignDouble(): Double = (nextNegativeLongInternal() ushr 11).toDouble() * (1.0 / UNIT_DIVISOR)

    private fun nextNegativeLongInternal(): Long {
        negativeSignState += GOLDEN_GAMMA
        var z = negativeSignState
        z = (z xor (z ushr 30)) * MIX1
        z = (z xor (z ushr 27)) * MIX2
        return z xor (z ushr 31)
    }

    private fun restoreRandomStream(placements: Long) {
        // Board-keyed and fresh draws reseed at every spawn batch (beginSpawnBatch).
        if (rngMode != RNG_STREAM) return
        negativeSignState = (initialSeed xor NEGATIVE_SIGN_SALT) + GOLDEN_GAMMA * placements
        if (!enabled) return
        state = initialSeed
        val draws = 2L * placements
        var i = 0L
        while (i < draws) {
            nextLongInternal()
            i++
        }
    }

    private fun rebuildScheduledState(placements: Long) {
        spawnedBoardSum = 0L
        nextFourGeneration = -1L
        if (gameType != GameRules.GAME_2048 || spawnMode != MODE_FOUR_EVERY_FIFTH) return
        val openingTiles = GameRules.openingTileCount(gameType, boardRows, boardColumns)
        val openingFour = openingFourGeneration(boardColumns, boardRows).toLong()
        var generation = 1L
        while (generation <= placements) {
            val value: Int
            if (generation <= openingTiles) {
                value = if (generation >= openingFour && (generation - openingFour) % 5L == 0L) 4 else 2
            } else {
                if (nextFourGeneration < generation) {
                    nextFourGeneration = firstFutureFourGeneration(
                        spawnedBoardSum, generation - 1L, boardColumns, boardRows,
                    )
                }
                value = if (generation == nextFourGeneration) 4 else 2
                if (value == 4) nextFourGeneration += 5L
            }
            spawnedBoardSum += value.toLong()
            generation++
        }
        if (nextFourGeneration < 0L) {
            nextFourGeneration = firstFutureFourGeneration(spawnedBoardSum, placements, boardColumns, boardRows)
        }
    }

    /** Generates tile values; the grid argument is used only for Negative's mild balance bias. */
    fun nextTileValue(): Int = nextTileValue(null)

    fun nextTileValue(grid: Array<IntArray>?): Int {
        if (gameType == GameRules.GAME_BLACKJACK) {
            spawnOrdinal++
            return BlackjackDeck.draw()
        }
        if (GameRules.isSignedGame(gameType)) {
            val magnitudeDraw = nextDouble()
            val mass = negativeBoardMass(grid)
            val signDraw = nextNegativeSignDouble()
            val generation = ++spawnOrdinal
            val value = if (gameType == GameRules.GAME_NEGATIVE_POSITIVE) {
                GameRules.negativePositiveSpawnValue(magnitudeDraw, signDraw, mass[0], mass[1])
            } else {
                GameRules.negativeSpawnValue(magnitudeDraw, signDraw, mass[0], mass[1])
            }
            return applySpawnModifiers(value, magnitudeDraw, generation, signDraw)
        }
        if (GameRules.isLightGame(gameType)) {
            val valueDraw = nextDouble()
            ++spawnOrdinal
            return GameRules.lightSpawn(valueDraw, grid)
        }
        if (GameRules.usesElementTiles(gameType)) {
            // One main-stream draw for the value, as the additive modes; the element comes from the
            // side stream Negative uses for signs, so restores rewind both by the placement count.
            val valueDraw = nextDouble()
            val elementDraw = nextNegativeSignDouble()
            ++spawnOrdinal
            return GameRules.elementsSpawnValue(valueDraw, elementDraw)
        }
        if (gameType == GameRules.GAME_THREES) {
            lastSpawnWasOpening = spawnDirection < 0 &&
                spawnOrdinal < GameRules.openingTileCount(gameType, boardRows, boardColumns)
            val generation = ++spawnOrdinal
            if (threesPreview.isEmpty()) prepareThreesPreview(3)
            val value = threesPreview[nextThreesInt(threesPreview.size)]
            val draw = if (modifiersActive()) nextDouble() else 0.0
            return applySpawnModifiers(value, draw, generation, draw)
        }
        val valueDraw = nextDouble()
        val generation = ++spawnOrdinal
        val value: Int
        if (gameType != GameRules.GAME_2048) {
            value = GameRules.additiveSpawnValue(gameType, valueDraw)
        } else if (spawnMode == MODE_FOUR_EVERY_FIFTH) {
            val openingTiles = GameRules.openingTileCount(gameType, boardRows, boardColumns)
            if (generation <= openingTiles) {
                val openingFour = openingFourGeneration(boardColumns, boardRows).toLong()
                value = if (generation >= openingFour && (generation - openingFour) % 5L == 0L) 4 else 2
            } else {
                if (modifiersActive()) {
                    nextFourGeneration = firstFutureFourGeneration(
                        boardMass(grid), generation - 1L, boardColumns, boardRows,
                    )
                } else if (nextFourGeneration < generation) {
                    nextFourGeneration = firstFutureFourGeneration(
                        spawnedBoardSum, generation - 1L, boardColumns, boardRows,
                    )
                }
                value = if (generation == nextFourGeneration) 4 else 2
                if (value == 4) nextFourGeneration += 5L
            }
        } else {
            value = if (valueDraw < 0.9) 2 else 4
        }
        spawnedBoardSum += value.toLong()
        return applySpawnModifiers(value, valueDraw, generation, valueDraw)
    }

    private fun modifiersActive(): Boolean = GameRules.activeModifiers().spawnMask != 0

    private fun applySpawnModifiers(
        original: Int,
        valueDraw: Double,
        generation: Long,
        auxiliaryDraw: Double,
    ): Int {
        val options = GameRules.activeModifiers()
        if (options.spawnMask == 0) return original
        val draw = unitFromBits(valueDraw.toBits() xor GOLDEN_GAMMA)

        if (gameType == GameRules.GAME_PARTY) {
            // Party: no specials among the opening tiles; afterwards each type by its weight.
            if (spawnDirection < 0 || draw >= options.specialSpawnPercent / 100.0) return original
            return GameRules.partySpecialTile(unitFromBits(auxiliaryDraw.toBits() xor SPECIAL_SALT))
        }
        if (options.hasSpawnModifier(GameModifiers.SPAWN_SPECIAL) &&
            draw < options.specialSpawnPercent / 100.0 && options.specialMask != 0
        ) {
            val count = options.specialMask.countOneBits()
            var selected = minOf(
                count - 1,
                (unitFromBits(auxiliaryDraw.toBits() xor SPECIAL_SALT) * count).toInt(),
            )
            for (type in 0 until GameModifiers.SPECIAL_TILE_COUNT) {
                if (!options.hasSpecial(type)) continue
                if (selected-- == 0) return GameModifiers.specialTile(type)
            }
        }

        var magnitude: Long = if (GameRules.isSignedGame(gameType)) {
            javaAbs(GameRules.negativeSignedValue(original).toLong())
        } else {
            original.toLong()
        }
        if (options.hasSpawnModifier(GameModifiers.SPAWN_FIXED)) {
            magnitude = options.fixedValue.toLong()
        } else {
            if (options.hasSpawnModifier(GameModifiers.SPAWN_VALUE_LIST)) {
                val index = chooseSpawnListIndex(options, draw)
                magnitude = options.spawnValues[index].toLong()
            }
            if (options.hasSpawnModifier(GameModifiers.SPAWN_RARE_SMALL) &&
                draw < options.rareSmallPercent / 100.0
            ) {
                magnitude = options.rareSmallValue.toLong()
            } else if (options.hasSpawnModifier(GameModifiers.SPAWN_RARE_LARGE) &&
                draw < ((if (options.hasSpawnModifier(GameModifiers.SPAWN_RARE_SMALL)) options.rareSmallPercent else 0) +
                    options.rareLargePercent) / 100.0
            ) {
                magnitude = options.rareLargeValue.toLong()
            }
        }
        if (options.hasSpawnModifier(GameModifiers.SPAWN_INCREASING)) {
            val increments = maxOf(0L, (generation - 1L) / options.increasingEvery.toLong())
            magnitude += increments * options.increasingStep.toLong()
        }
        if (options.hasSpawnModifier(GameModifiers.SPAWN_RANDOMIZED)) {
            val spread = options.randomnessPercent / 100.0
            val factor = 1.0 - spread + 2.0 * spread * unitFromBits(
                auxiliaryDraw.toBits() xor (generation * GOLDEN_GAMMA),
            )
            magnitude = maxOf(1L, javaRound(magnitude.toDouble() * factor))
        }
        if (magnitude < 1L || magnitude > 0x07ffffffL) {
            magnitude = minOf(0x07ffffffL, maxOf(1L, magnitude))
        }

        if (GameRules.isSignedGame(gameType)) {
            var sign = if (GameRules.negativeSignedValue(original) < 0) -1 else 1
            if (options.hasSpawnModifier(GameModifiers.SPAWN_NEGATIVE)) {
                sign = if (draw < options.negativePercent / 100.0) -1 else 1
            }
            return GameModifiers.signedValueTile(magnitude.toInt() * sign)
        }
        if (options.hasSpawnModifier(GameModifiers.SPAWN_NEGATIVE) &&
            draw < options.negativePercent / 100.0
        ) {
            return GameModifiers.signedValueTile(-magnitude.toInt())
        }
        return magnitude.toInt()
    }

    private fun chooseSpawnListIndex(options: GameModifiers, draw: Double): Int {
        if (!options.hasSpawnModifier(GameModifiers.SPAWN_WEIGHTED)) {
            return minOf(options.spawnValues.size - 1, (draw * options.spawnValues.size).toInt())
        }
        var total = 0L
        for (weight in options.spawnWeights) total += weight.toLong()
        var target = (draw * total).toLong()
        for (i in options.spawnWeights.indices) {
            target -= options.spawnWeights[i].toLong()
            if (target < 0L) return minOf(i, options.spawnValues.size - 1)
        }
        return options.spawnValues.size - 1
    }

    /** Absolute value of a Long; Long.MIN_VALUE stays negative. */
    private fun javaAbs(a: Long): Long = if (a < 0L) -a else a

    /** Round half up (floor(a + 0.5) without its precision loss), returning Long. */
    private fun javaRound(a: Double): Long {
        val longBits = a.toRawBits()
        val biasedExp = (longBits and EXP_BIT_MASK) shr 52
        val shift = (53 - 2 + 1023) - biasedExp
        return if ((shift and -64L) == 0L) {
            var r = (longBits and SIGNIF_BIT_MASK) or (SIGNIF_BIT_MASK + 1)
            if (longBits < 0L) r = -r
            ((r shr shift.toInt()) + 1) shr 1
        } else {
            a.toLong()
        }
    }

    /** Maps 64 random bits to [0, 1) with the same mixer used for the stream. */
    private fun unitFromBits(bits: Long): Double {
        var z = bits
        z = (z xor (z ushr 30)) * MIX1
        z = (z xor (z ushr 27)) * MIX2
        z = z xor (z ushr 31)
        return (z ushr 11).toDouble() * (1.0 / UNIT_DIVISOR)
    }

    /** Board-specific bootstrap phase retained for generating the opening tiles. */
    fun openingFourGeneration(columns: Int, rows: Int): Int =
        if (((columns * rows) and 1) == 0) 2 else 6

    /**
     * Choose the next 4 placement from the actual board sum so the ideal snake's
     * total lands on a scheduled 4. Merges conserve the sum, so positions do not matter.
     */
    fun firstFutureFourGeneration(
        boardSum: Long,
        placementsSoFar: Long,
        columns: Int,
        rows: Int,
    ): Long {
        val cells = columns * rows
        val nextGeneration = placementsSoFar + 1L
        val targetUnitsModuloSix = if ((cells and 1) == 0) 3L else 1L // (2^cells - 1) mod 6
        val boardUnitsModuloSix = floorMod(boardSum / 2L, 6L)
        // At a final 4 on generation N, future placements contribute (N-k)+F units of 2.
        val phase = floorMod(targetUnitsModuloSix - boardUnitsModuloSix + placementsSoFar + 5L, 6L)
        return nextGeneration + floorMod(phase - nextGeneration, 6L)
    }

    /** Floor modulus of two Longs for a nonzero divisor. */
    private fun floorMod(x: Long, y: Long): Long {
        val r = x % y
        return if (r != 0L && ((r xor y) < 0L)) r + y else r
    }

    private fun sum(board: IntArray?): Long {
        if (board == null) return 0L
        var total = 0L
        for (tile in board) total += tile.toLong()
        return total
    }

    /** Sum of GameRules.massValue over the grid; null grid falls back to the running sum. */
    private fun boardMass(grid: Array<IntArray>?): Long {
        if (grid == null) return spawnedBoardSum
        var total = 0L
        for (row in grid) for (value in row) total += GameRules.massValue(gameType, value)
        return total
    }

    /** Set by the swipe handler; -1 means the opening-board random placement. */
    fun setSpawnDirection(direction: Int) {
        spawnDirection = if (direction >= 0 && direction < 4) direction else -1
    }

    /** Opening deals still occur; No spawning suppresses only post-move placements. */
    fun shouldSpawn(): Boolean {
        if (gameType == GameRules.GAME_BLACKJACK) return BlackjackDeck.remaining() > 0
        return spawnDirection < 0 ||
            !GameRules.activeModifiers().hasSpawnModifier(GameModifiers.SPAWN_NONE)
    }

    fun additionalSpawnCount(): Int {
        val options = GameRules.activeModifiers()
        if (gameType == GameRules.GAME_BLACKJACK || spawnDirection < 0 || !shouldSpawn() ||
            !options.hasSpawnModifier(GameModifiers.SPAWN_MULTIPLE)
        ) return 0
        return maxOf(0, options.spawnsPerMove - 1)
    }

    /**
     * Called once a move has changed the board and before its spawns, with the board the move left
     * (after grid effects). [RNG_BOARD] keys the batch's draws to that board, [RNG_FRESH] takes new
     * entropy, and [RNG_STREAM] keeps the running stream.
     */
    fun beginSpawnBatch(board: IntArray) {
        when (rngMode) {
            RNG_BOARD -> {
                var key = mixKey(initialSeed xor BOARD_SALT)
                key = mixKey(key + GOLDEN_GAMMA * (spawnOrdinal + 1L))
                key = mixKey(key xor (spawnDirection.toLong() + 1L))
                key = mixKey(key xor (board.size.toLong() shl 32))
                for (value in board) key = mixKey(key + GOLDEN_GAMMA + value.toLong())
                state = key
                negativeSignState = mixKey(key xor NEGATIVE_SIGN_SALT)
            }
            RNG_FRESH -> {
                state = entropy()
                negativeSignState = entropy()
            }
        }
    }

    private fun mixKey(bits: Long): Long {
        var z = bits
        z = (z xor (z ushr 30)) * MIX1
        z = (z xor (z ushr 27)) * MIX2
        return z xor (z ushr 31)
    }

    fun finishSpawnBatch() {
        spawnDirection = -1
    }

    /**
     * Selects from the grid's row-major empty-cell list. Threes! restricts the
     * entry cell to the opposite edge of a line that actually changed.
     *
     * The caller supplies the coordinate accessors and the current and previous grids
     * (`previous` is the pre-move grid, used only by Threes).
     */
    fun <T> chooseSpawnCell(
        emptyCells: List<T>?,
        current: Array<IntArray>?,
        previous: Array<IntArray>?,
        rows: Int,
        columns: Int,
        rowOf: (T) -> Int,
        columnOf: (T) -> Int,
    ): T? {
        if (emptyCells == null || emptyCells.isEmpty()) return null
        var candidates: List<T> = emptyCells
        if (gameType == GameRules.GAME_THREES && spawnDirection >= 0) {
            val edgeCells = mutableListOf<T>()
            val changedLineCells = mutableListOf<T>()
            try {
                if (current == null || previous == null) throw IllegalStateException("no grid")
                for (cell in emptyCells) {
                    val row = rowOf(cell)
                    val column = columnOf(cell)
                    val oppositeEdge = when (spawnDirection) {
                        0 -> column == columns - 1 // left swipe -> right edge
                        1 -> row == 0 // down swipe -> top edge
                        2 -> column == 0 // right swipe -> left edge
                        else -> row == rows - 1 // up swipe -> bottom edge
                    }
                    if (!oppositeEdge) continue
                    edgeCells.add(cell)
                    var lineChanged = false
                    val lineLength = if (spawnDirection == 0 || spawnDirection == 2) columns else rows
                    var offset = 0
                    while (offset < lineLength && !lineChanged) {
                        val r = if (spawnDirection == 1 || spawnDirection == 3) offset else row
                        val c = if (spawnDirection == 0 || spawnDirection == 2) offset else column
                        if (previous[r][c] != current[r][c]) lineChanged = true
                        offset++
                    }
                    if (lineChanged) changedLineCells.add(cell)
                }
            } catch (ignored: Exception) {
                edgeCells.clear()
                changedLineCells.clear()
            }
            if (changedLineCells.isNotEmpty()) candidates = changedLineCells
            else if (edgeCells.isNotEmpty()) candidates = edgeCells
        }
        var index = (nextDouble() * candidates.size).toInt()
        if (index >= candidates.size) index = candidates.size - 1
        return candidates[index]
    }

    /** Called after a tile has been placed; the following preview depends on the new high card. */
    fun afterTileSpawned(grid: Array<IntArray>?, rows: Int, columns: Int) {
        if (gameType != GameRules.GAME_THREES) return
        var highest = 3
        if (grid != null) for (row in grid) for (value in row) highest = maxOf(highest, value)
        prepareThreesPreview(highest)
    }

    /** Testable high-card entry point; gameplay calls the grid-reading overload above. */
    fun afterTileSpawned(highestTile: Int) {
        if (gameType == GameRules.GAME_THREES) prepareThreesPreview(maxOf(3, highestTile))
    }

    /** Start a replacement card stream for a pre-v5 save, using its current high card. */
    fun prepareLegacyThreesPreview(highestTile: Int) {
        if (gameType != GameRules.GAME_THREES) return
        if (threesPreview.size == 1 && threesBagIndex > 0 &&
            threesPreview[0] == threesBag[threesBagIndex - 1]
        ) threesBagIndex--
        threesPreview = IntArray(0)
        prepareThreesPreview(maxOf(3, highestTile))
    }

    private fun prepareThreesPreview(highestTile: Int) {
        if (highestTile >= 48 && nextThreesInt(21) == 0) {
            var bonusCount = 1
            var value = 6L
            while (value <= highestTile / 8L && value <= Int.MAX_VALUE.toLong()) {
                bonusCount++
                value *= 2L
            }
            bonusCount = maxOf(1, bonusCount - 1)
            val count = minOf(3, bonusCount)
            val first = nextThreesInt(bonusCount - count + 1)
            threesPreview = IntArray(count) { i -> 6 shl (first + i) }
            return
        }
        if (threesBagIndex >= threesBag.size) shuffleThreesBag()
        threesPreview = intArrayOf(threesBag[threesBagIndex++])
    }

    private fun shuffleThreesBag() {
        for (i in 0 until 4) {
            threesBag[i] = 1
            threesBag[i + 4] = 2
            threesBag[i + 8] = 3
        }
        for (i in threesBag.size - 1 downTo 1) {
            val j = nextThreesInt(i + 1)
            val value = threesBag[i]
            threesBag[i] = threesBag[j]
            threesBag[j] = value
        }
        threesBagIndex = 0
    }

    private fun nextThreesInt(bound: Int): Int {
        if (bound <= 1) return 0
        return minOf(bound - 1, (nextDouble() * bound).toInt())
    }

    fun previewOptions(): IntArray = threesPreview.copyOf()

    fun consumeOpeningSpawnFlag(): Boolean {
        val opening = lastSpawnWasOpening
        lastSpawnWasOpening = false
        return opening
    }

    /** Versioned mode state embedded in each applicable history position and active save. */
    fun snapshotModeState(): String? {
        if (gameType == GameRules.GAME_BLACKJACK) return BlackjackDeck.snapshot()
        return snapshotThreesState()
    }

    fun restoreModeState(snapshot: String?) {
        if (gameType == GameRules.GAME_BLACKJACK) BlackjackDeck.restore(snapshot)
        else restoreThreesState(snapshot)
    }

    /** Versioned state for Threes history positions and active-game saves. */
    fun snapshotThreesState(): String? {
        if (gameType != GameRules.GAME_THREES) return null
        return "$state|$spawnOrdinal|$threesBagIndex|${joinValues(threesBag)}|${joinValues(threesPreview)}"
    }

    fun restoreThreesState(snapshot: String?) {
        if (gameType != GameRules.GAME_THREES || snapshot == null || snapshot.isEmpty()) return
        try {
            val parts = snapshot.split("|")
            if (parts.size != 5) return
            val restoredRandomState = parts[0].toLong()
            val restoredOrdinal = parts[1].toLong()
            val restoredIndex = parts[2].toInt()
            val restoredBag = parseValues(parts[3], 12)
            val restoredPreview = parseValues(parts[4], 3)
            if (restoredOrdinal < 0L || restoredIndex < 0 || restoredIndex > 12 ||
                restoredPreview.isEmpty()
            ) return
            for (value in restoredBag) if (value < 1 || value > 3) return
            for (value in restoredPreview) if (!isThreesTile(value)) return
            state = restoredRandomState
            spawnOrdinal = restoredOrdinal
            threesBagIndex = restoredIndex
            // A short encoded bag throws here; the state above is already assigned at that point.
            if (restoredBag.size < threesBag.size) throw IllegalArgumentException("short bag")
            restoredBag.copyInto(threesBag, 0, 0, threesBag.size)
            threesPreview = restoredPreview
            spawnDirection = -1
            lastSpawnWasOpening = false
        } catch (ignored: IllegalArgumentException) {
        }
    }

    private fun joinValues(values: IntArray): String = values.joinToString(",")

    private fun parseValues(encoded: String, maximum: Int): IntArray {
        if (encoded.isEmpty()) return IntArray(0)
        // Split on "," and drop trailing empty strings.
        val values = encoded.split(",").dropLastWhile { it.isEmpty() }
        if (values.size > maximum) throw IllegalArgumentException("Too many values")
        return IntArray(values.size) { i -> values[i].toInt() }
    }

    private fun isThreesTile(value: Int): Boolean {
        if (value == 1 || value == 2) return true
        val rank = value / 3
        return value >= 3 && value % 3 == 0 && (rank and (rank - 1)) == 0
    }

    fun spawnOrdinal(): Long = spawnOrdinal

    /** (nextLongInternal() >>> 11) * 2^-53. */
    fun nextDouble(): Double = (nextLongInternal() ushr 11).toDouble() * (1.0 / UNIT_DIVISOR)

    private fun nextLongInternal(): Long {
        state += GOLDEN_GAMMA
        var z = state
        z = (z xor (z ushr 30)) * MIX1
        z = (z xor (z ushr 27)) * MIX2
        return z xor (z ushr 31)
    }
}
