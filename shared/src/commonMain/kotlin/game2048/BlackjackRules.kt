package game2048

/**
 * Pure board rules for Blackjack's exact-21 card groups and ranked 21 tiles.
 *
 * Physical card identifiers are 1-52; power tiles are POWER_BASE + rank.
 */
object BlackjackRules {
    const val POWER_BASE: Int = 0x10000000
    private const val MAX_POWER_RANK: Int = 255
    const val DECK_SIZE: Int = 52

    class MoveResult internal constructor(
        val board: IntArray,
        val recycledCards: IntArray,
        val motions: Array<TileMotion>,
        val scoreGained: Long,
        val highestPowerRank: Int,
        val changed: Boolean,
        val hasMerges: Boolean,
    )

    /** Physical card identifiers are 1-52, suit-major, with A,2...10,J,Q,K per suit. */
    fun isCard(tile: Int): Boolean = tile >= 1 && tile <= DECK_SIZE

    fun cardRankIndex(tile: Int): Int {
        if (!isCard(tile)) return -1
        return (tile - 1) % 13
    }

    /** Blackjack value: Ace is 1, numbered cards keep their number, faces are 10. */
    fun cardValue(tile: Int): Int {
        val rank = cardRankIndex(tile)
        if (rank < 0) return 0
        if (rank == 0) return 1
        return minOf(rank + 1, 10)
    }

    fun cardSuit(tile: Int): Int = if (isCard(tile)) (tile - 1) / 13 else -1

    fun cardRankLabel(tile: Int): String {
        val rank = cardRankIndex(tile)
        if (rank < 0) return ""
        if (rank == 0) return "A"
        if (rank <= 9) return (rank + 1).toString()
        return if (rank == 10) "J" else if (rank == 11) "Q" else "K"
    }

    fun suitSymbol(suit: Int): String = when (suit) {
        0 -> "♠"
        1 -> "♥"
        2 -> "♦"
        3 -> "♣"
        else -> ""
    }

    fun redSuit(tile: Int): Boolean {
        val suit = cardSuit(tile)
        return suit == 1 || suit == 2
    }

    fun isPower(tile: Int): Boolean = tile > POWER_BASE && tile <= POWER_BASE + MAX_POWER_RANK

    fun powerRank(tile: Int): Int = if (isPower(tile)) tile - POWER_BASE else 0

    fun powerTile(rank: Int): Int {
        if (rank < 1 || rank > MAX_POWER_RANK) {
            throw IllegalArgumentException("Unsupported Blackjack power rank")
        }
        return POWER_BASE + rank
    }

    fun canMergePair(left: Int, right: Int): Boolean {
        if (isCard(left) && isCard(right)) {
            return cardValue(left) + cardValue(right) == 21
        }
        return isPower(left) && isPower(right) &&
            powerRank(left) == powerRank(right) &&
            powerRank(left) < MAX_POWER_RANK
    }

    fun mergePair(left: Int, right: Int): Int {
        if (!canMergePair(left, right)) throw IllegalArgumentException("Blackjack tiles cannot merge")
        if (isPower(left)) return powerTile(powerRank(left) + 1)
        return powerTile(1)
    }

    /** Board score gain follows the merge value: 21 for a new 21, then 21^rank. */
    fun scoreForPower(rank: Int): Long {
        var value = 1L
        for (i in 0 until rank) {
            if (value > Long.MAX_VALUE / 21L) return Long.MAX_VALUE
            value *= 21L
        }
        return value
    }

    /**
     * Slide and merge one board in the swipe direction. Only contiguous card runs can
     * contribute to one exact-21 merge; a produced tile cannot merge again this swipe.
     * The caller decides whether to recycle the returned physical cards.
     */
    fun move(original: IntArray?, rows: Int, columns: Int, direction: Int): MoveResult {
        if (original == null || rows <= 0 || columns <= 0 || original.size != rows * columns ||
            direction < 0 || direction > 3
        ) {
            throw IllegalArgumentException("Invalid Blackjack board or direction")
        }
        val moved = IntArray(original.size)
        val recycled = mutableListOf<Int>()
        val motions = mutableListOf<TileMotion>()
        var score = 0L
        var highestRank = 0
        var hasMerges = false
        val vertical = direction == 1 || direction == 3
        val lineCount = if (vertical) columns else rows
        val lineLength = if (vertical) rows else columns
        val line = IntArray(lineLength)
        val lineCells = IntArray(lineLength)
        val compact = IntArray(lineLength)
        val compactCells = IntArray(lineLength)

        for (lineIndex in 0 until lineCount) {
            for (offset in 0 until lineLength) {
                val row: Int
                val column: Int
                when (direction) {
                    0 -> { row = lineIndex; column = offset }
                    1 -> { row = rows - 1 - offset; column = lineIndex }
                    2 -> { row = lineIndex; column = columns - 1 - offset }
                    else -> { row = offset; column = lineIndex }
                }
                val cell = row * columns + column
                line[offset] = original[cell]
                lineCells[offset] = cell
            }

            var count = 0
            for (offset in 0 until lineLength) {
                if (line[offset] != 0) {
                    compact[count] = line[offset]
                    compactCells[count] = lineCells[offset]
                    count++
                }
            }
            var output = 0
            var i = 0
            while (i < count) {
                val value = compact[i]
                if (isCard(value)) {
                    var sum = 0
                    var end = i
                    while (end < count && isCard(compact[end])) {
                        val next = cardValue(compact[end])
                        if (sum + next > 21) break
                        sum += next
                        end++
                        if (sum == 21) break
                    }
                    if (sum == 21) {
                        val destination = lineCells[output]
                        line[output++] = powerTile(1)
                        motions.add(TileMotion(compactCells[end - 1], destination, true))
                        hasMerges = true
                        for (card in i until end) recycled.add(compact[card])
                        score = saturatedAdd(score, 21L)
                        highestRank = maxOf(highestRank, 1)
                        i = end
                        continue
                    }
                    val destination = lineCells[output]
                    line[output++] = value
                    motions.add(TileMotion(compactCells[i], destination, false))
                    i++
                    continue
                }
                if (isPower(value) && i + 1 < count && compact[i + 1] == value &&
                    powerRank(value) < MAX_POWER_RANK
                ) {
                    val rank = powerRank(value) + 1
                    val destination = lineCells[output]
                    line[output++] = powerTile(rank)
                    motions.add(TileMotion(compactCells[i + 1], destination, true))
                    hasMerges = true
                    score = saturatedAdd(score, scoreForPower(rank))
                    highestRank = maxOf(highestRank, rank)
                    i += 2
                    continue
                }
                val destination = lineCells[output]
                line[output++] = value
                motions.add(TileMotion(compactCells[i], destination, false))
                i++
            }
            while (output < lineLength) line[output++] = 0
            for (offset in 0 until lineLength) {
                val row: Int
                val column: Int
                when (direction) {
                    0 -> { row = lineIndex; column = offset }
                    1 -> { row = rows - 1 - offset; column = lineIndex }
                    2 -> { row = lineIndex; column = columns - 1 - offset }
                    else -> { row = offset; column = lineIndex }
                }
                moved[row * columns + column] = line[offset]
            }
        }
        return MoveResult(
            moved,
            recycled.toIntArray(),
            motions.toTypedArray(),
            score,
            highestRank,
            !original.contentEquals(moved),
            hasMerges,
        )
    }

    fun hasLegalMove(board: IntArray?, rows: Int, columns: Int): Boolean {
        if (board == null || rows <= 0 || columns <= 0 || board.size != rows * columns) return false
        for (value in board) if (value == 0) return true
        for (direction in 0 until 4) {
            if (move(board, rows, columns, direction).changed) return true
        }
        return false
    }

    fun saturatedAdd(left: Long, right: Long): Long {
        if (right > 0L && left > Long.MAX_VALUE - right) return Long.MAX_VALUE
        if (right < 0L && left < Long.MIN_VALUE - right) return Long.MIN_VALUE
        return left + right
    }
}
