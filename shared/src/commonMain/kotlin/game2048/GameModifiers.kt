package game2048

import kotlin.math.abs

/**
 * Serializable per-run settings for optional special tiles and spawn modifiers.
 *
 * Instances are immutable; use [toBuilder] to derive a changed copy. Encoding
 * ([encode]/[decode]) is the versioned `1|...` format written into run metadata and the undo
 * journal.
 *
 * Tile encoding (all Int, zero is reserved for an empty cell):
 * - special tile: `0x40000000 | (type + 1)`, or with payload `0x40000000 | (value << 4) | (type + 1)`
 * - signed spawn value: `0x50000000 | (negative ? 0x08000000 : 0) | magnitude`
 */
class GameModifiers private constructor(b: Builder) {
    val specialMask: Int
    val allowNonstandardResults: Boolean
    val movableBlockers: Boolean
    val addAmount: Int
    val subtractAmount: Int
    val multiplier: Int
    val converterFrom: Int
    val converterTo: Int
    val splitterParts: Int

    val spawnMask: Int
    val spawnsPerMove: Int
    val rareLargeValue: Int
    val rareLargePercent: Int
    val rareSmallValue: Int
    val rareSmallPercent: Int
    val fixedValue: Int
    val negativePercent: Int
    val specialSpawnPercent: Int
    val increasingEvery: Int
    val increasingStep: Int
    val randomnessPercent: Int
    val spawnValues: IntArray
    val spawnWeights: IntArray

    init {
        specialMask = b.specialMaskValue and SPECIAL_MASK
        allowNonstandardResults = b.allowNonstandardResultsValue
        movableBlockers = b.movableBlockersValue
        addAmount = positive(b.addAmountValue, 2, 1, 1_000_000)
        subtractAmount = positive(b.subtractAmountValue, 2, 1, 1_000_000)
        multiplier = positive(b.multiplierValue, 2, 2, 1_000_000)
        converterFrom = positive(b.converterFromValue, 2, 1, 1_000_000)
        converterTo = positive(b.converterToValue, 4, 1, 1_000_000)
        splitterParts = positive(b.splitterPartsValue, 2, 2, 8)
        spawnMask = b.spawnMaskValue and SPAWN_MASK
        spawnsPerMove = positive(b.spawnsPerMoveValue, 2, 1, 8)
        rareLargeValue = positive(b.rareLargeValueValue, 64, 1, 1_000_000)
        rareLargePercent = clamp(b.rareLargePercentValue, 5, 1, 100)
        rareSmallValue = positive(b.rareSmallValueValue, 1, 1, 1_000_000)
        rareSmallPercent = clamp(b.rareSmallPercentValue, 5, 1, 100)
        fixedValue = positive(b.fixedValueValue, 2, 1, 1_000_000)
        negativePercent = clamp(b.negativePercentValue, 50, 0, 100)
        specialSpawnPercent = clamp(b.specialSpawnPercentValue, 5, 1, 100)
        increasingEvery = positive(b.increasingEveryValue, 5, 1, 1_000_000)
        increasingStep = positive(b.increasingStepValue, 1, 1, 1_000_000)
        randomnessPercent = clamp(b.randomnessPercentValue, 50, 0, 100)
        spawnValues = cleanValues(b.spawnValuesValue)
        spawnWeights = cleanWeights(b.spawnWeightsValue, spawnValues.size)
    }

    fun toBuilder(): Builder = Builder()
        .specialMask(specialMask)
        .allowNonstandardResults(allowNonstandardResults)
        .movableBlockers(movableBlockers)
        .addAmount(addAmount)
        .subtractAmount(subtractAmount)
        .multiplier(multiplier)
        .converter(converterFrom, converterTo)
        .splitterParts(splitterParts)
        .spawnMask(spawnMask)
        .spawnsPerMove(spawnsPerMove)
        .rareLarge(rareLargeValue, rareLargePercent)
        .rareSmall(rareSmallValue, rareSmallPercent)
        .fixedValue(fixedValue)
        .negativePercent(negativePercent)
        .specialSpawnPercent(specialSpawnPercent)
        .increasing(increasingEvery, increasingStep)
        .randomnessPercent(randomnessPercent)
        .spawnValues(spawnValues, spawnWeights)

    fun hasSpecial(type: Int): Boolean =
        type >= 0 && type < SPECIAL_TILE_COUNT && (specialMask and (1 shl type)) != 0

    fun hasSpawnModifier(modifier: Int): Boolean =
        modifier >= 0 && modifier < SPAWN_MODIFIER_COUNT && (spawnMask and (1 shl modifier)) != 0

    /** UI-ready explanation when [modifier] cannot coexist with the selected options, else null. */
    fun incompatibility(modifier: Int): String? {
        if (modifier < 0 || modifier >= SPAWN_MODIFIER_COUNT) return "Unknown spawn modifier"
        if (modifier == SPAWN_NONE && (spawnMask and (1 shl SPAWN_NONE).inv()) != 0) {
            return "No spawning cannot be combined with other spawn modifiers."
        }
        if (modifier != SPAWN_NONE && hasSpawnModifier(SPAWN_NONE)) {
            return "Remove No spawning before enabling another spawn modifier."
        }
        val fixed = hasSpawnModifier(SPAWN_FIXED)
        val variableValues = hasSpawnModifier(SPAWN_VALUE_LIST) ||
            hasSpawnModifier(SPAWN_RARE_LARGE) ||
            hasSpawnModifier(SPAWN_RARE_SMALL) ||
            hasSpawnModifier(SPAWN_INCREASING) ||
            hasSpawnModifier(SPAWN_RANDOMIZED)
        if (fixed && variableValues) {
            return "Fixed spawn cannot be combined with other value-changing spawn modifiers."
        }
        if (hasSpawnModifier(SPAWN_WEIGHTED) && !hasSpawnModifier(SPAWN_VALUE_LIST)) {
            return "Weighted spawning requires Multiple spawn values."
        }
        if (modifier == SPAWN_SPECIAL && specialMask == 0) {
            return "Enable at least one special tile type first."
        }
        return null
    }

    /** Stable, versioned format embedded in run metadata and the undo journal. */
    fun encode(): String =
        "1|" + specialMask + '|' + (if (allowNonstandardResults) 1 else 0) + '|' +
            (if (movableBlockers) 1 else 0) + '|' + addAmount + '|' + subtractAmount + '|' +
            multiplier + '|' + converterFrom + '|' + converterTo + '|' + splitterParts + '|' +
            spawnMask + '|' + spawnsPerMove + '|' + rareLargeValue + '|' +
            rareLargePercent + '|' + rareSmallValue + '|' + rareSmallPercent + '|' +
            fixedValue + '|' + negativePercent + '|' + specialSpawnPercent + '|' +
            increasingEvery + '|' + increasingStep + '|' + randomnessPercent + '|' +
            join(spawnValues) + '|' + join(spawnWeights)

    companion object {
        const val TILE_DOUBLE = 0
        const val TILE_HALF = 1
        const val TILE_ADD = 2
        const val TILE_SUBTRACT = 3
        const val TILE_WILDCARD = 4
        const val TILE_JOKER = 5
        const val TILE_BOMB = 6
        const val TILE_BLOCKER = 7
        const val TILE_MULTIPLIER = 8
        const val TILE_CONVERTER = 9
        const val TILE_NULL = 10
        const val TILE_SPLITTER = 11
        const val SPECIAL_TILE_COUNT = 12

        const val SPAWN_MULTIPLE = 0
        const val SPAWN_RARE_LARGE = 1
        const val SPAWN_RARE_SMALL = 2
        const val SPAWN_FIXED = 3
        const val SPAWN_VALUE_LIST = 4
        const val SPAWN_WEIGHTED = 5
        const val SPAWN_NEGATIVE = 6
        const val SPAWN_SPECIAL = 7
        const val SPAWN_INCREASING = 8
        const val SPAWN_RANDOMIZED = 9
        const val SPAWN_NONE = 10
        const val SPAWN_MODIFIER_COUNT = 11

        private const val SPECIAL_MASK = (1 shl SPECIAL_TILE_COUNT) - 1
        private const val SPAWN_MASK = (1 shl SPAWN_MODIFIER_COUNT) - 1
        private const val MAX_LIST_LENGTH = 8

        fun defaults(): GameModifiers = Builder().build()

        fun builder(): Builder = Builder()

        /**
         * Parses [encode] output. Anything malformed (wrong field count, wrong version,
         * unparsable number) yields [defaults].
         */
        fun decode(encoded: String?): GameModifiers {
            if (encoded == null || encoded.isEmpty()) return defaults()
            return try {
                val p = encoded.split("|")
                if (p.size != 24 || p[0] != "1") return defaults()
                builder().specialMask(number(p[1])).allowNonstandardResults(number(p[2]) != 0)
                    .movableBlockers(number(p[3]) != 0).addAmount(number(p[4]))
                    .subtractAmount(number(p[5])).multiplier(number(p[6]))
                    .converter(number(p[7]), number(p[8])).splitterParts(number(p[9]))
                    .spawnMask(number(p[10])).spawnsPerMove(number(p[11]))
                    .rareLarge(number(p[12]), number(p[13]))
                    .rareSmall(number(p[14]), number(p[15])).fixedValue(number(p[16]))
                    .negativePercent(number(p[17])).specialSpawnPercent(number(p[18]))
                    .increasing(number(p[19]), number(p[20])).randomnessPercent(number(p[21]))
                    .spawnValues(parseList(p[22]), parseList(p[23])).build()
            } catch (invalid: RuntimeException) {
                defaults()
            }
        }

        fun specialTile(type: Int): Int {
            if (type < 0 || type >= SPECIAL_TILE_COUNT) throw IllegalArgumentException("Invalid special tile")
            return 0x40000000 or (type + 1)
        }

        fun specialTileEffect(type: Int, value: Int): Int {
            if (type < 0 || type >= SPECIAL_TILE_COUNT || value <= 0 || value > 0x00ffffff) {
                throw IllegalArgumentException("Invalid special tile effect")
            }
            return 0x40000000 or (value shl 4) or (type + 1)
        }

        fun isSpecialTile(value: Int): Boolean {
            val type = value and 0xf
            return (value and 0x70000000) == 0x40000000 && type >= 1 && type <= SPECIAL_TILE_COUNT
        }

        fun specialPayload(value: Int): Int =
            if (isSpecialTile(value)) (value ushr 4) and 0x00ffffff else 0

        /** Encodes a generic signed spawn while keeping zero reserved for an empty cell. */
        fun signedValueTile(value: Int): Int {
            if (abs(value.toLong()) > 0x07ffffffL) {
                throw IllegalArgumentException("Signed spawn value is out of range")
            }
            return 0x50000000 or (if (value < 0) 0x08000000 else 0) or abs(value.toLong()).toInt()
        }

        fun isSignedValueTile(value: Int): Boolean = (value and 0x70000000) == 0x50000000

        fun signedValue(tile: Int): Int {
            if (!isSignedValueTile(tile)) return 0
            val magnitude = tile and 0x07ffffff
            return if ((tile and 0x08000000) != 0) -magnitude else magnitude
        }

        fun specialType(value: Int): Int = if (isSpecialTile(value)) (value and 0xf) - 1 else -1

        fun specialName(type: Int): String = when (type) {
            TILE_DOUBLE -> "×2"
            TILE_HALF -> "÷2"
            TILE_ADD -> "+N"
            TILE_SUBTRACT -> "−N"
            TILE_WILDCARD -> "Wildcard"
            TILE_JOKER -> "Joker"
            TILE_BOMB -> "Bomb"
            TILE_BLOCKER -> "Blocker"
            TILE_MULTIPLIER -> "Multiplier"
            TILE_CONVERTER -> "Converter"
            TILE_NULL -> "Null"
            TILE_SPLITTER -> "Splitter"
            else -> "Unknown"
        }

        private fun positive(value: Int, fallback: Int, min: Int, max: Int): Int =
            if (value < min) fallback else minOf(value, max)

        private fun clamp(value: Int, fallback: Int, min: Int, max: Int): Int =
            if (value < min || value > max) fallback else value

        private fun cleanValues(values: IntArray?): IntArray {
            val clean = mutableListOf<Int>()
            if (values != null) for (value in values) {
                if (value > 0 && value <= 1_000_000 && !clean.contains(value)) {
                    clean.add(value)
                    if (clean.size == MAX_LIST_LENGTH) break
                }
            }
            if (clean.isEmpty()) return intArrayOf(1, 2, 4)
            return clean.toIntArray()
        }

        private fun cleanWeights(weights: IntArray?, count: Int): IntArray {
            val result = IntArray(count)
            for (i in 0 until count) {
                val value = if (weights != null && i < weights.size) weights[i] else 1
                result[i] = if (value > 0) minOf(value, 1_000_000) else 1
            }
            return result
        }

        private fun join(values: IntArray): String {
            val result = StringBuilder()
            for (i in values.indices) {
                if (i > 0) result.append(',')
                result.append(values[i])
            }
            return result.toString()
        }

        /**
         * Splits on "," (trailing empty fields removed) and parses at most [MAX_LIST_LENGTH]
         * fields.
         */
        private fun parseList(value: String): IntArray {
            if (value.isEmpty()) return IntArray(0)
            val parts = value.split(",").dropLastWhile { it.isEmpty() }
            val result = IntArray(minOf(parts.size, MAX_LIST_LENGTH))
            for (i in result.indices) result[i] = number(parts[i])
            return result
        }

        /**
         * Optional sign then ASCII decimal digits, Int range only. Throws NumberFormatException on
         * failure.
         */
        private fun number(value: String): Int =
            value.toIntOrNull() ?: throw NumberFormatException("For input string: \"$value\"")
    }

    class Builder {
        internal var specialMaskValue = 0
        internal var allowNonstandardResultsValue = false
        internal var movableBlockersValue = false
        internal var addAmountValue = 2
        internal var subtractAmountValue = 2
        internal var multiplierValue = 2
        internal var converterFromValue = 2
        internal var converterToValue = 4
        internal var splitterPartsValue = 2
        internal var spawnMaskValue = 0
        internal var spawnsPerMoveValue = 2
        internal var rareLargeValueValue = 64
        internal var rareLargePercentValue = 5
        internal var rareSmallValueValue = 1
        internal var rareSmallPercentValue = 5
        internal var fixedValueValue = 2
        internal var negativePercentValue = 50
        internal var specialSpawnPercentValue = 5
        internal var increasingEveryValue = 5
        internal var increasingStepValue = 1
        internal var randomnessPercentValue = 50
        internal var spawnValuesValue: IntArray? = intArrayOf(1, 2, 4)
        internal var spawnWeightsValue: IntArray? = intArrayOf(70, 20, 10)

        fun specialMask(v: Int): Builder { specialMaskValue = v; return this }

        fun enableSpecial(type: Int, enabled: Boolean): Builder {
            if (type >= 0 && type < SPECIAL_TILE_COUNT) {
                specialMaskValue = if (enabled) specialMaskValue or (1 shl type)
                else specialMaskValue and (1 shl type).inv()
            }
            return this
        }

        fun allowNonstandardResults(v: Boolean): Builder { allowNonstandardResultsValue = v; return this }
        fun movableBlockers(v: Boolean): Builder { movableBlockersValue = v; return this }
        fun addAmount(v: Int): Builder { addAmountValue = v; return this }
        fun subtractAmount(v: Int): Builder { subtractAmountValue = v; return this }
        fun multiplier(v: Int): Builder { multiplierValue = v; return this }
        fun converter(from: Int, to: Int): Builder { converterFromValue = from; converterToValue = to; return this }
        fun splitterParts(v: Int): Builder { splitterPartsValue = v; return this }
        fun spawnMask(v: Int): Builder { spawnMaskValue = v; return this }

        fun enableSpawnModifier(modifier: Int, enabled: Boolean): Builder {
            if (modifier >= 0 && modifier < SPAWN_MODIFIER_COUNT) {
                spawnMaskValue = if (enabled) spawnMaskValue or (1 shl modifier)
                else spawnMaskValue and (1 shl modifier).inv()
            }
            return this
        }

        fun spawnsPerMove(v: Int): Builder { spawnsPerMoveValue = v; return this }
        fun rareLarge(value: Int, percent: Int): Builder { rareLargeValueValue = value; rareLargePercentValue = percent; return this }
        fun rareSmall(value: Int, percent: Int): Builder { rareSmallValueValue = value; rareSmallPercentValue = percent; return this }
        fun fixedValue(v: Int): Builder { fixedValueValue = v; return this }
        fun negativePercent(v: Int): Builder { negativePercentValue = v; return this }
        fun specialSpawnPercent(v: Int): Builder { specialSpawnPercentValue = v; return this }
        fun increasing(every: Int, step: Int): Builder { increasingEveryValue = every; increasingStepValue = step; return this }
        fun randomnessPercent(v: Int): Builder { randomnessPercentValue = v; return this }

        fun spawnValues(values: IntArray?, weights: IntArray?): Builder {
            spawnValuesValue = values?.copyOf() ?: IntArray(0)
            spawnWeightsValue = weights?.copyOf() ?: IntArray(0)
            return this
        }

        fun build(): GameModifiers = GameModifiers(this)
    }
}
