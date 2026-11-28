package game2048

/**
 * A seeded, finite 52-card draw pile. Merged physical cards are appended at its bottom.
 *
 * Plain object state (the engine is single-threaded). The shuffle uses the same SplitMix64-style
 * mixer as SeededRandom with SHUFFLE_SALT and an unsigned remainder.
 *
 * Persistence belongs to the platform layer. snapshot()/restore() are the pure data functions it
 * should use.
 */
object BlackjackDeck {
    private const val SHUFFLE_SALT: Long = 0x424C41434B4A4143L
    private const val GOLDEN_GAMMA: Long = -7046029254386353131L // 0x9E3779B97F4A7C15
    private const val MIX1: Long = -4658895280553007687L // 0xBF58476D1CE4E5B9
    private const val MIX2: Long = -7723592293110705685L // 0x94D049BB133111EB

    private val drawPile = IntArray(BlackjackRules.DECK_SIZE)
    private var remaining = 0

    fun reset(seed: Long) {
        for (i in drawPile.indices) drawPile[i] = i + 1
        var state = seed xor SHUFFLE_SALT
        for (i in drawPile.size - 1 downTo 1) {
            state += GOLDEN_GAMMA
            var z = state
            z = (z xor (z ushr 30)) * MIX1
            z = (z xor (z ushr 27)) * MIX2
            z = z xor (z ushr 31)
            val j = remainderUnsigned(z, i + 1L).toInt()
            val card = drawPile[i]
            drawPile[i] = drawPile[j]
            drawPile[j] = card
        }
        remaining = drawPile.size
    }

    /** Unsigned remainder of [dividend] by a positive divisor. */
    private fun remainderUnsigned(dividend: Long, divisor: Long): Long =
        (dividend.toULong() % divisor.toULong()).toLong()

    fun draw(): Int {
        if (remaining == 0) return 0
        val card = drawPile[0]
        remaining--
        drawPile.copyInto(drawPile, 0, 1, 1 + remaining)
        drawPile[remaining] = 0
        return card
    }

    /** Return consumed cards, preserving their board traversal order at the pile bottom. */
    fun returnCards(cards: IntArray?) {
        if (cards == null || cards.isEmpty()) return
        if (cards.size > drawPile.size - remaining) {
            throw IllegalStateException("Returned cards exceed the 52-card deck")
        }
        val alreadyPresent = BooleanArray(BlackjackRules.DECK_SIZE + 1)
        for (i in 0 until remaining) alreadyPresent[drawPile[i]] = true
        for (card in cards) {
            if (!BlackjackRules.isCard(card) || alreadyPresent[card]) {
                throw IllegalStateException("A physical card was returned more than once")
            }
            alreadyPresent[card] = true
            drawPile[remaining++] = card
        }
    }

    fun remaining(): Int = remaining

    /** Exact ordered draw-pile state for saves, replay, undo and Continue. */
    fun snapshot(): String {
        val out = StringBuilder("1|").append(remaining).append('|')
        for (i in 0 until remaining) {
            if (i > 0) out.append(',')
            out.append(drawPile[i])
        }
        return out.toString()
    }

    fun restore(snapshot: String?): Boolean {
        if (snapshot == null || snapshot.isEmpty()) return false
        try {
            val fields = snapshot.split("|")
            if (fields.size != 3 || fields[0] != "1") return false
            val count = fields[1].toInt()
            if (count < 0 || count > drawPile.size) return false
            val entries: List<String> = if (count == 0 && fields[2].isEmpty()) emptyList()
                else fields[2].split(",")
            if (entries.size != count) return false
            val restored = IntArray(drawPile.size)
            val seen = BooleanArray(BlackjackRules.DECK_SIZE + 1)
            for (i in 0 until count) {
                val card = entries[i].toInt()
                if (!BlackjackRules.isCard(card) || seen[card]) return false
                seen[card] = true
                restored[i] = card
            }
            restored.copyInto(drawPile, 0, 0, drawPile.size)
            remaining = count
            return true
        } catch (invalid: IllegalArgumentException) {
            return false
        }
    }
}
