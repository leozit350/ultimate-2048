package game2048

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The controller fields that [GameRules.resolveGridEffects] reads and writes:
 *
 * - [score]: the current score. Blackjack resolution adds the gained score with
 *   [BlackjackRules.saturatedAdd].
 * - [highScore]: raised to [score] whenever the new score exceeds it.
 *
 * The controller's animation list is not touched here. Instead
 * [GameRules.resolveGridEffects] returns [GridAnimationCommand]s, in order, for the
 * platform to replay onto its animation grid: clear the list first, then add each command.
 */
class GridControllerState(
    var score: Long = 0L,
    var highScore: Long = 0L,
)

/**
 * One record that a resolved move adds to the animation grid.
 *
 * - [kind] is [GameRules.ANIMATION_SLIDE] (0) or [GameRules.ANIMATION_MERGE] (1).
 * - [row]/[column] are the destination cell.
 * - [longArg1]/[longArg2] are the duration and delay in nanoseconds (100_000_000L or 0L).
 * - [source] is the `int[] {row, column}` slide origin for slides, null for merge grows.
 */
class GridAnimationCommand(
    val row: Int,
    val column: Int,
    val kind: Int,
    val longArg1: Long,
    val longArg2: Long,
    val source: IntArray?,
)

/**
 * Result of [GameRules.resolveGridEffects].
 *
 * @property board the post-effect board (row-major, 0 = empty).
 * @property animationCommands null when the move did not touch animations. Otherwise
 *   the platform clears its animation list and then applies these commands in order.
 */
class GridEffectOutcome(
    val board: IntArray,
    val animationCommands: List<GridAnimationCommand>?,
    /**
     * Motions that replace the classic loop's motions for this move, or null to keep them. Set only
     * by the Blackjack path when it has merges (the same case that replaces [animationCommands]).
     */
    val motions: List<TileMotion>? = null,
)

/**
 * Selects the rule strategy for the active run.
 *
 * The active game and modifiers are static state, set with [configure]/[configureModifiers] for the
 * 2-argument overloads. Pure callers should use the explicit `game`/`modifiers` overloads.
 *
 * 32-bit arithmetic that can overflow uses [addExact]/[multiplyExact], which throw
 * [ArithmeticException] on overflow.
 */
object GameRules {
    const val GAME_2048 = 0
    const val GAME_THREES = 1
    const val GAME_FIBONACCI = 2
    const val GAME_NEGATIVE = 3
    const val GAME_BLACKJACK = 4

    /**
     * Negative Positive: Negative's signed tiles, where equal opposites (+8 and -8) delete each other
     * and leave the cell empty instead of making a zero tile.
     */
    const val GAME_NEGATIVE_POSITIVE = 5

    /**
     * Elements: every tile is a power of two with an element. Equal tiles of one element merge;
     * a tile that slides into a tile it beats (Fire > Grass > Water > Fire) of equal or lower value
     * converts it to its own element ([conversionResult]).
     */
    const val GAME_ELEMENTS = 6

    /**
     * Party: classic 2048 with a fixed set of special tiles ([partyModifiers]): Wildcards, Bombs,
     * crumbling Blockers and the rest of [PARTY_WEIGHTS], spawned by weight.
     */
    const val GAME_PARTY = 7

    /**
     * Light: tiles are coloured light. Two different primaries (red, green, blue) make a secondary
     * (yellow, cyan, magenta), and two different secondaries make white. Only white levels up: two
     * equal whites make the next level. See [lightTile].
     */
    const val GAME_LIGHT = 8

    /** Prism: Light, where two equal tiles of any colour make the next level of that colour. */
    const val GAME_PRISM = 9

    /**
     * Clash: Elements tiles where nothing converts. Equal tiles of one element merge; equal tiles of
     * different elements merge only when the tile sliding in beats the tile it hits, and the result
     * takes the winner's element. A loser sliding into a winner just stops.
     */
    const val GAME_CLASH = 10

    const val LIGHT_RED = 1
    const val LIGHT_GREEN = 2
    const val LIGHT_BLUE = 4
    const val LIGHT_WHITE = 7

    const val ELEMENT_FIRE = 0
    const val ELEMENT_WATER = 1
    const val ELEMENT_GRASS = 2

    /** Merge result that means "both tiles are deleted" (Negative Positive opposites). */
    const val DELETED = 0

    /** Animation kind for a slide from [GridAnimationCommand.source]. */
    const val ANIMATION_SLIDE = 0

    /** Animation kind for a merge grow. */
    const val ANIMATION_MERGE = 1

    private const val ANIMATION_DURATION = 100_000_000L

    private val CLASSIC_TILE_COLORS = intArrayOf(
        argb(0xffeee4da), argb(0xffede0c8), argb(0xfff2b179), argb(0xfff59563),
        argb(0xfff67c5f), argb(0xfff65e3b), argb(0xffedcf72), argb(0xffedcc61),
        argb(0xffedc850), argb(0xffedc53f), argb(0xffedc22e), argb(0xff3c3a32),
    )
    private val THREES_ONE_COLOR = argb(0xff65cdff)
    private val THREES_TWO_COLOR = argb(0xffff6780)
    private val THREES_WHITE_COLOR = argb(0xffffffff)
    private val THREES_DARK_TEXT = argb(0xff222222)
    private const val SUPERSCRIPT_DIGITS = "⁰¹²³⁴⁵⁶⁷⁸⁹"
    private val NEGATIVE_COOL_COLORS = intArrayOf(
        argb(0xffd7e8f2), argb(0xffb6d8e8), argb(0xff8fc6df), argb(0xff69afd0),
        argb(0xff4a94bd), argb(0xff3879a6), argb(0xff315f8d), argb(0xff344e77),
    )
    private val NEGATIVE_ZERO_COLORS = intArrayOf(
        argb(0xffd8d6e8), argb(0xffbdb9d8), argb(0xffa29cc9), argb(0xff8178b2),
        argb(0xff665d99), argb(0xff514879),
    )
    private val FIBONACCI_TILE_COLORS = intArrayOf(
        argb(0xffe5f0f1), argb(0xffcce5e5), argb(0xffa9d9d6), argb(0xff86cbc4),
        argb(0xff65bdb2), argb(0xff49a99e), argb(0xff398f91), argb(0xff3d7a90),
        argb(0xff496a91), argb(0xff5a6196), argb(0xff725d99), argb(0xff8b5d94),
        argb(0xffa96188), argb(0xffc26d7b), argb(0xffd1846d), argb(0xffdba269),
        argb(0xffc5ac65),
    )

    /** Elements palettes, light to dark by size: Fire (reds), Water (blues), Grass (greens). */
    private val ELEMENT_COLORS = arrayOf(
        intArrayOf(
            argb(0xfffbd9c9), argb(0xfff7b79a), argb(0xfff2926b), argb(0xffeb6f45),
            argb(0xffdc5130), argb(0xffc33b22), argb(0xffa42b1a), argb(0xff7f1f14),
        ),
        intArrayOf(
            argb(0xffd3e6f7), argb(0xffaacdef), argb(0xff7eb1e3), argb(0xff5394d4),
            argb(0xff3478bf), argb(0xff2460a3), argb(0xff1b4b84), argb(0xff153862),
        ),
        intArrayOf(
            argb(0xffd8efcd), argb(0xffb5e0a3), argb(0xff8ecd76), argb(0xff69b64f),
            argb(0xff4d9b37), argb(0xff3a7f2a), argb(0xff2d6522), argb(0xff214a19),
        ),
    )
    private val ELEMENT_DARK_TEXT = intArrayOf(argb(0xff7a2e12), argb(0xff1d4570), argb(0xff2a5a1c))

    private val CLASSIC: RuleSet = Classic2048Rules()
    private val THREES: RuleSet = ThreesRules()
    private val FIBONACCI: RuleSet = FibonacciAddRules()
    private val NEGATIVE: RuleSet = NegativeRules()
    private val BLACKJACK: RuleSet = BlackjackModeRules()
    private val NEGATIVE_POSITIVE: RuleSet = NegativePositiveRules()
    private val ELEMENTS: RuleSet = ElementsRules()
    private val PARTY: RuleSet = PartyRules()
    private val CLASH: RuleSet = ClashRules()
    private val LIGHT: RuleSet = LightRules(everyColourLevels = false)
    private val PRISM: RuleSet = LightRules(everyColourLevels = true)

    private var activeGameValue: Int = GAME_2048
    private var activeModifiersValue: GameModifiers = GameModifiers.defaults()

    fun configure(game: Int) {
        activeGameValue = if (isValidGame(game)) game else GAME_2048
    }

    fun activeGame(): Int = activeGameValue

    fun configureModifiers(modifiers: GameModifiers?) {
        activeModifiersValue = modifiers ?: GameModifiers.defaults()
    }

    fun activeModifiers(): GameModifiers = activeModifiersValue

    fun isValidGame(game: Int): Boolean =
        game == GAME_2048 || game == GAME_THREES || game == GAME_FIBONACCI ||
            isSignedGame(game) || game == GAME_BLACKJACK || game == GAME_ELEMENTS || game == GAME_PARTY ||
            isLightGame(game) || game == GAME_CLASH

    /** Modes that use the signed tile encoding ([negativePositiveTile], [negativeNegativeTile]). */
    fun isSignedGame(game: Int): Boolean = game == GAME_NEGATIVE || game == GAME_NEGATIVE_POSITIVE

    /** True when [left] and [right] merge into nothing ([DELETED]) in [game]. */
    fun deletesPair(game: Int, left: Int, right: Int): Boolean =
        game == GAME_NEGATIVE_POSITIVE && mergeResult(game, left, right) == DELETED

    private fun rules(game: Int): RuleSet = when (if (isValidGame(game)) game else GAME_2048) {
        GAME_THREES -> THREES
        GAME_FIBONACCI -> FIBONACCI
        GAME_NEGATIVE -> NEGATIVE
        GAME_BLACKJACK -> BLACKJACK
        GAME_NEGATIVE_POSITIVE -> NEGATIVE_POSITIVE
        GAME_ELEMENTS -> ELEMENTS
        GAME_CLASH -> CLASH
        GAME_PARTY -> PARTY
        GAME_LIGHT -> LIGHT
        GAME_PRISM -> PRISM
        else -> CLASSIC
    }

    fun gameName(game: Int): String = rules(game).name()

    fun openingTileCount(game: Int, rows: Int, columns: Int): Int =
        rules(game).openingTileCount(max(1, rows * columns))

    fun openingTileCount(rows: Int, columns: Int): Int = openingTileCount(activeGameValue, rows, columns)

    fun canMerge(left: Int, right: Int): Boolean = canMerge(activeGameValue, left, right)

    fun canMerge(game: Int, left: Int, right: Int): Boolean =
        canMerge(game, activeModifiersValue, left, right)

    fun canMerge(game: Int, modifiers: GameModifiers?, left: Int, right: Int): Boolean {
        val options = modifiers ?: GameModifiers.defaults()
        if (game == GAME_BLACKJACK) return BlackjackRules.canMergePair(left, right)
        val leftSigned = GameModifiers.isSignedValueTile(left) ||
            (isSignedGame(game) && GameModifiers.specialType(left) < 0 && isNegativeSignedTile(left))
        val rightSigned = GameModifiers.isSignedValueTile(right) ||
            (isSignedGame(game) && GameModifiers.specialType(right) < 0 && isNegativeSignedTile(right))
        if ((leftSigned || rightSigned) && GameModifiers.specialType(left) < 0 &&
            GameModifiers.specialType(right) < 0
        ) {
            if (!leftSigned || !rightSigned) return false
            val a = if (GameModifiers.isSignedValueTile(left)) GameModifiers.signedValue(left)
            else negativeSignedValue(left)
            val b = if (GameModifiers.isSignedValueTile(right)) GameModifiers.signedValue(right)
            else negativeSignedValue(right)
            if (game == GAME_NEGATIVE_POSITIVE) {
                // Any two same-sign tiles add (-2 and -4 make -6); only exact opposites delete.
                if (a.toLong() == -b.toLong()) return a != 0
                return a != 0 && (a < 0) == (b < 0) && abs(a.toLong()) + abs(b.toLong()) <= 0x07ffffffL
            }
            if (isSignedGame(game)) return abs(a.toLong()) == abs(b.toLong())
            if ((a < 0) != (b < 0)) return false
            val aa = abs(a.toLong())
            val bb = abs(b.toLong())
            return aa <= Int.MAX_VALUE && bb <= Int.MAX_VALUE && rules(game).canMerge(aa.toInt(), bb.toInt())
        }
        val leftType = GameModifiers.specialType(left)
        val rightType = GameModifiers.specialType(right)
        if (leftType >= 0 || rightType >= 0) {
            if (leftType >= 0 && !options.hasSpecial(leftType)) return false
            if (rightType >= 0 && !options.hasSpecial(rightType)) return false
            if (leftType >= 0 && rightType >= 0) return false
            val type = if (leftType >= 0) leftType else rightType
            val value = if (leftType >= 0) right else left
            if (type == GameModifiers.TILE_BLOCKER || type == GameModifiers.TILE_NULL ||
                value <= 0 || GameModifiers.isSpecialTile(value)
            ) return false
            return specialMergeResult(game, options, type, value) > 0
        }
        return rules(game).canMerge(left, right)
    }

    /** Used by the movement loop to decide whether the destination accepts a tile. */
    fun mergeCandidate(left: Int, right: Int): Int = if (canMerge(left, right)) left else -1

    fun mergeResult(left: Int, right: Int): Int = mergeResult(activeGameValue, left, right)

    fun mergeResult(game: Int, left: Int, right: Int): Int =
        mergeResult(game, activeModifiersValue, left, right)

    fun mergeResult(game: Int, modifiers: GameModifiers?, left: Int, right: Int): Int {
        val options = modifiers ?: GameModifiers.defaults()
        if (game == GAME_BLACKJACK) return BlackjackRules.mergePair(left, right)
        val leftSigned = GameModifiers.isSignedValueTile(left) ||
            (isSignedGame(game) && GameModifiers.specialType(left) < 0 && isNegativeSignedTile(left))
        val rightSigned = GameModifiers.isSignedValueTile(right) ||
            (isSignedGame(game) && GameModifiers.specialType(right) < 0 && isNegativeSignedTile(right))
        if ((leftSigned || rightSigned) && GameModifiers.specialType(left) < 0 &&
            GameModifiers.specialType(right) < 0
        ) {
            val a = if (GameModifiers.isSignedValueTile(left)) GameModifiers.signedValue(left)
            else negativeSignedValue(left)
            val b = if (GameModifiers.isSignedValueTile(right)) GameModifiers.signedValue(right)
            else negativeSignedValue(right)
            if (!canMerge(game, options, left, right)) {
                throw IllegalArgumentException("Signed tiles cannot merge")
            }
            if (game == GAME_NEGATIVE_POSITIVE && (a < 0) != (b < 0)) return DELETED
            if (isSignedGame(game) && (a < 0) != (b < 0)) {
                val magnitude = abs(a.toLong()).toInt()
                return if (magnitude != 0 && (magnitude and (magnitude - 1)) == 0) {
                    negativeZeroTile(magnitude.countTrailingZeroBits())
                } else {
                    negativeZeroTile(1)
                }
            }
            val result = abs(a.toLong()) + abs(b.toLong())
            if (isSignedGame(game) && result >= 2L && result <= (1 shl 28).toLong() &&
                (result and (result - 1L)) == 0L
            ) {
                val magnitude = result.toInt()
                return if (a < 0) negativeNegativeTile(magnitude) else negativePositiveTile(magnitude)
            }
            if (result > 0x07ffffffL) throw ArithmeticException("Signed tile overflow")
            return GameModifiers.signedValueTile(if (a < 0) -result.toInt() else result.toInt())
        }
        val leftType = GameModifiers.specialType(left)
        val rightType = GameModifiers.specialType(right)
        if (leftType >= 0 || rightType >= 0) {
            val type = if (leftType >= 0) leftType else rightType
            val value = if (leftType >= 0) right else left
            val result = specialMergeResult(game, options, type, value)
            if (result <= 0) throw IllegalArgumentException("Special tile cannot merge")
            if ((type == GameModifiers.TILE_BOMB || type == GameModifiers.TILE_SPLITTER) &&
                result <= 0x00ffffff
            ) {
                return GameModifiers.specialTileEffect(type, result)
            }
            return result
        }
        return rules(game).mergeResult(left, right)
    }

    fun scoreValue(tileValue: Int): Long = scoreValue(activeGameValue, tileValue)

    fun massValue(game: Int, tileValue: Int): Long {
        if (tileValue == 0 || GameModifiers.isSpecialTile(tileValue)) return 0L
        if (GameModifiers.isSignedValueTile(tileValue)) return GameModifiers.signedValue(tileValue).toLong()
        return if (isSignedGame(game)) negativeSignedValue(tileValue).toLong() else tileValue.toLong()
    }

    fun scoreValue(game: Int, tileValue: Int): Long {
        if (game == GAME_BLACKJACK) {
            return if (BlackjackRules.isPower(tileValue))
                BlackjackRules.scoreForPower(BlackjackRules.powerRank(tileValue)) else 0L
        }
        if (GameModifiers.isSignedValueTile(tileValue)) {
            return abs(GameModifiers.signedValue(tileValue).toLong())
        }
        if (GameModifiers.isSpecialTile(tileValue)) {
            return scoreValue(game, GameModifiers.specialPayload(tileValue))
        }
        return rules(game).scoreValue(tileValue)
    }

    fun victoryValue(tileValue: Int): Int =
        if (GameModifiers.isSpecialTile(tileValue)) GameModifiers.specialPayload(tileValue) else tileValue

    /** The value a tile counts as for the win target: Elements tiles count as their number. */
    fun victoryValue(game: Int, tileValue: Int): Int = when {
        usesElementTiles(game) && isElementTile(tileValue) -> elementValue(tileValue)
        isLightGame(game) && isLightTile(tileValue) -> lightVictoryValue(game, tileValue)
        else -> victoryValue(tileValue)
    }

    /**
     * Threes restore score: the sum of [ThreesRules.scoreValue] over every board cell (3 = 3,
     * 6 = 9, 12 = 27, ...; 1 and 2 are zero). Used only when a saved Threes game is loaded. Live play
     * does not use it: live Threes scores accumulate [mergeScoreGain] per merge.
     */
    fun threesBoardScore(board: IntArray): Long {
        val rules = rules(GAME_THREES)
        var total = 0L
        for (tile in board) total += rules.scoreValue(tile)
        return total
    }

    /** Current-board score gain for a single completed merge. */
    fun mergeScoreGain(mergedTile: Int): Long = mergeScoreGain(activeGameValue, mergedTile)

    /**
     * Score for a Negative Positive deletion of [tile] and its opposite: the pair's combined size,
     * what merging two tiles of that size scores, so larger cancellations pay more.
     */
    fun deletionScoreGain(game: Int, tile: Int): Long = 2L * scoreValue(game, tile)

    fun mergeScoreGain(game: Int, mergedTile: Int): Long {
        // The Blackjack line resolver awards score once for multi-card groups.
        if (game == GAME_BLACKJACK) return 0L
        if (GameModifiers.isSpecialTile(mergedTile)) {
            // Party bombs and splitters are tools, not merges: they score nothing.
            if (game == GAME_PARTY) return 0L
            val payload = GameModifiers.specialPayload(mergedTile)
            return if (payload > 0) scoreValue(game, payload) else 0L
        }
        if (GameModifiers.isSignedValueTile(mergedTile)) return scoreValue(game, mergedTile)
        if (game != GAME_THREES) return rules(game).scoreValue(mergedTile)
        if (mergedTile == 3) return 3L
        return if (mergedTile >= 6 && mergedTile % 6 == 0) {
            rules(game).scoreValue(mergedTile / 2)
        } else {
            rules(game).scoreValue(mergedTile)
        }
    }

    /**
     * A Threes opening board may already contain white 3 cards worth three points each.
     * Consumes the SeededRandom opening flag only while the active game is Threes (the game
     * check short-circuits first).
     */
    fun openingTileScore(value: Int): Long =
        if (activeGameValue == GAME_THREES && SeededRandom.consumeOpeningSpawnFlag() && value >= 3) {
            rules(GAME_THREES).scoreValue(value)
        } else {
            0L
        }

    fun targetTile(game: Int): Int = rules(game).targetTile()

    /** Threes! has a fixed final 12,288 tile; Classic keeps its user-selected target. */
    fun targetTileOverride(): Int {
        if (activeGameValue == GAME_THREES) return rules(GAME_THREES).targetTile()
        return if (isSignedGame(activeGameValue) || activeGameValue == GAME_BLACKJACK) Int.MAX_VALUE else 0
    }

    /** The Threes engine strategy advances a tile by at most one cell per swipe. */
    fun singleCellMovement(): Boolean = rules(activeGameValue).singleCellMovement()

    /** Tile distribution for additive modes; Classic generation remains in SeededRandom. */
    fun additiveSpawnValue(game: Int, valueDraw: Double): Int = rules(game).spawnValue(valueDraw)

    // ---------------------------------------------------------------------------------------
    // Party
    // ---------------------------------------------------------------------------------------

    // Party balance, from bot playtests of many seeded games (see "Party balance" in the README):
    // with these values Party runs a little longer than classic 2048, reaches 2048 a little more
    // often, and shows a special tile about every 14 moves.

    /** Chance (percent) that a new tile in Party is a special tile instead of a 2 or 4. */
    const val PARTY_SPECIAL_PERCENT = 7

    /** Relative spawn weight of each special type in Party (index = [GameModifiers] type id). */
    private val PARTY_WEIGHTS = IntArray(GameModifiers.SPECIAL_TILE_COUNT).also {
        it[GameModifiers.TILE_WILDCARD] = 5
        it[GameModifiers.TILE_BOMB] = 2
        it[GameModifiers.TILE_BLOCKER] = 2
        it[GameModifiers.TILE_CONVERTER] = 1
        it[GameModifiers.TILE_SPLITTER] = 1
    }

    /** Spawn weight of [type] in Party; 0 for types Party never spawns. */
    fun partyWeight(type: Int): Int = PARTY_WEIGHTS.getOrElse(type) { 0 }

    /** Moves a Party blocker stands before it crumbles. */
    const val PARTY_BLOCKER_LIFE = 10

    /** The largest tile a Party wildcard doubles; it does not merge with bigger tiles. */
    const val PARTY_WILDCARD_MAX = 256

    /** Party bombs clear blockers and the four orthogonal neighbours up to this value; bigger tiles survive. */
    const val PARTY_BOMB_MAX_CLEARED = 64

    /**
     * The modifiers a run of [game] plays with: Party always uses [partyModifiers], Elements, Clash,
     * Light and Prism none (their tiles are not plain numbers), and other modes the [requested] ones. New runs and loaded
     * saves both go through this, so a save written without modifiers still plays as Party.
     */
    fun modifiersFor(game: Int, requested: GameModifiers?): GameModifiers = when (game) {
        GAME_ELEMENTS, GAME_CLASH, GAME_LIGHT, GAME_PRISM -> GameModifiers.defaults()
        GAME_PARTY -> partyModifiers()
        else -> requested ?: GameModifiers.defaults()
    }

    /** The modifiers every Party run uses: its special types, fixed blockers and special spawns. */
    fun partyModifiers(): GameModifiers {
        val b = GameModifiers.builder()
        for (type in PARTY_WEIGHTS.indices) if (PARTY_WEIGHTS[type] > 0) b.enableSpecial(type, true)
        return b.enableSpawnModifier(GameModifiers.SPAWN_SPECIAL, true).specialSpawnPercent(PARTY_SPECIAL_PERCENT).build()
    }

    /** The special tile a Party spawn becomes, from a uniform [unit] draw in [0, 1). */
    fun partySpecialTile(unit: Double): Int {
        val total = PARTY_WEIGHTS.sum()
        var pick = min(total - 1, max(0, (unit * total).toInt()))
        for (type in PARTY_WEIGHTS.indices) {
            pick -= PARTY_WEIGHTS[type]
            if (pick < 0) {
                return if (type == GameModifiers.TILE_BLOCKER) {
                    GameModifiers.specialTileEffect(type, PARTY_BLOCKER_LIFE)
                } else {
                    GameModifiers.specialTile(type)
                }
            }
        }
        return GameModifiers.specialTile(GameModifiers.TILE_WILDCARD)
    }

    /** Party's short tile labels: what the tile does, and a blocker's moves left. */
    private fun partySpecialLabel(tile: Int): String? = when (GameModifiers.specialType(tile)) {
        GameModifiers.TILE_WILDCARD -> "Wild"
        GameModifiers.TILE_BOMB -> "Bomb"
        GameModifiers.TILE_BLOCKER -> GameModifiers.specialPayload(tile).let { if (it > 0) "Wall $it" else "Wall" }
        GameModifiers.TILE_CONVERTER -> "2→4"
        GameModifiers.TILE_SPLITTER -> "Split"
        else -> null
    }

    private fun partyBombClears(tile: Int): Boolean {
        if (GameModifiers.specialType(tile) == GameModifiers.TILE_BLOCKER) return true
        return !GameModifiers.isSpecialTile(tile) && tile <= PARTY_BOMB_MAX_CLEARED
    }

    // ---------------------------------------------------------------------------------------
    // Light and Prism
    // ---------------------------------------------------------------------------------------

    /** The highest level a Light or Prism tile reaches. */
    private const val LIGHT_MAX_LEVEL = 24

    fun isLightGame(game: Int): Boolean = game == GAME_LIGHT || game == GAME_PRISM

    /**
     * A Light tile: `(level << 3) | mask`. [mask] is the colour as red, green and blue bits (1 red,
     * 2 green, 4 blue, 3 yellow, 6 cyan, 5 magenta, 7 white); [level] starts at 1.
     */
    fun lightTile(mask: Int, level: Int): Int {
        if (mask !in 1..7) throw IllegalArgumentException("Light colour must be 1 to 7")
        if (level !in 1..LIGHT_MAX_LEVEL) throw IllegalArgumentException("Light level must be 1 to $LIGHT_MAX_LEVEL")
        return (level shl 3) or mask
    }

    fun isLightTile(tile: Int): Boolean =
        tile > 0 && (tile and 7) != 0 && (tile ushr 3) in 1..LIGHT_MAX_LEVEL

    fun lightMask(tile: Int): Int = tile and 7

    fun lightLevel(tile: Int): Int = tile ushr 3

    /**
     * What a Light tile is worth, for the score: a primary is 1, a secondary 2 and
     * white 4 at level 1, and every level doubles. Every merge adds two equal values, as in 2048.
     */
    fun lightValue(tile: Int): Int =
        if (isLightTile(tile)) (1 shl (lightLevel(tile) - 1)) shl (lightMask(tile).countOneBits() - 1) else 0

    /**
     * Light merges, at one level: two different primaries make their secondary, two different
     * secondaries make white, and two equal tiles make the next level when they may level up (white
     * always, any colour in Prism). A primary never merges with a secondary, and white merges only with
     * white.
     */
    fun lightCanMerge(left: Int, right: Int, everyColourLevels: Boolean): Boolean {
        if (!isLightTile(left) || !isLightTile(right) || lightLevel(left) != lightLevel(right)) return false
        val a = lightMask(left)
        val b = lightMask(right)
        if (a == b) return (everyColourLevels || a == LIGHT_WHITE) && lightLevel(left) < LIGHT_MAX_LEVEL
        val bits = a.countOneBits()
        return bits == b.countOneBits() && bits < 3
    }

    fun lightMergeResult(left: Int, right: Int, everyColourLevels: Boolean): Int {
        if (!lightCanMerge(left, right, everyColourLevels)) throw IllegalArgumentException("Tiles cannot merge")
        val a = lightMask(left)
        val b = lightMask(right)
        return if (a == b) lightTile(a, lightLevel(left) + 1) else lightTile(a or b, lightLevel(left))
    }

    /** Light spawns without a board: a level-1 primary, red, green or blue with equal odds. */
    fun lightSpawnValue(valueDraw: Double): Int = lightTile(1 shl min(2, max(0, (valueDraw * 3.0).toInt())), 1)

    // Balance, from bot playtests of many seeded games (see "Light and Prism balance" in the README).
    // With purely random primaries a board fills with colours that cannot pair up: Light games
    // lasted about 180 moves. Favouring the colours the board lacks more than doubles that; spawning
    // secondaries or whites made it worse.

    /** How strongly a spawn favours the primaries (and the parts of the secondaries) the board lacks. */
    private const val LIGHT_BALANCE_STRENGTH = 4

    /** The white level that wins: Light 8, Prism 5 (Prism splits the board into more colours). */
    fun lightWinLevel(game: Int): Int = if (game == GAME_PRISM) 5 else 8

    /**
     * What a Light or Prism tile counts as for the win target (2048, like every mode): only white
     * counts, and white at [lightWinLevel] counts as 2048.
     */
    private fun lightVictoryValue(game: Int, tile: Int): Int {
        if (lightMask(tile) != LIGHT_WHITE) return 0
        val shift = lightLevel(tile) + 11 - lightWinLevel(game)
        return if (shift < 0) 0 else 1 shl min(shift, 30)
    }

    /**
     * A Light or Prism spawn: always a level-1 primary, chosen with one uniform [draw] and weighted
     * toward what the board ([grid], may be null) lacks. Each primary gets weight 1, plus
     * [LIGHT_BALANCE_STRENGTH] for every primary of that colour it is behind the most common one, plus
     * the same for every secondary it helps make that is behind the most common secondary. It depends
     * only on the draw and the board, so seeded replays and undo stay exact.
     */
    fun lightSpawn(draw: Double, grid: Array<IntArray>?): Int {
        if (grid == null) return lightSpawnValue(draw)
        val primaries = IntArray(3) // red, green, blue
        val secondaries = IntArray(3) // yellow (red+green), cyan (green+blue), magenta (red+blue)
        for (row in grid) for (tile in row) {
            if (!isLightTile(tile)) continue
            when (lightMask(tile)) {
                LIGHT_RED -> primaries[0]++
                LIGHT_GREEN -> primaries[1]++
                LIGHT_BLUE -> primaries[2]++
                3 -> secondaries[0]++
                6 -> secondaries[1]++
                5 -> secondaries[2]++
            }
        }
        val weights = IntArray(3) { LIGHT_BALANCE_STRENGTH * (primaries.max() - primaries[it]) + 1 }
        val parts = arrayOf(intArrayOf(0, 1), intArrayOf(1, 2), intArrayOf(0, 2))
        for (k in 0 until 3) for (p in parts[k]) weights[p] += LIGHT_BALANCE_STRENGTH * (secondaries.max() - secondaries[k])
        var pick = draw * weights.sum()
        for (i in 0 until 3) {
            pick -= weights[i]
            if (pick < 0) return lightTile(1 shl i, 1)
        }
        return lightTile(LIGHT_BLUE, 1)
    }

    private val LIGHT_COLORS = intArrayOf(
        0,
        argb(0xffe53935), // red
        argb(0xff43a047), // green
        argb(0xfffdd835), // yellow
        argb(0xff1e88e5), // blue
        argb(0xffd42ad4), // magenta
        argb(0xff26c6da), // cyan
        argb(0xffffffff), // white
    )

    /** Dark text on the light colours (yellow, cyan, white), white text on the rest. */
    private fun lightTextIsDark(mask: Int): Boolean = mask == 3 || mask == 6 || mask == 7

    // ---------------------------------------------------------------------------------------
    // Elements
    // ---------------------------------------------------------------------------------------

    /** The largest Elements power (2^27), the same ceiling as Negative's magnitudes. */
    private const val ELEMENT_MAX_POWER = 27

    /**
     * Whether a tile that slides into a smaller-or-equal tile it beats converts it. Playtest switch:
     * false lets any tile convert any tile it beats, whatever the sizes.
     */
    var elementsConversionNeedsEqualOrLower: Boolean = true

    /** An Elements tile: `(power << 2) | (element + 1)` for value `2^power`, power 1..27. */
    fun elementTile(value: Int, element: Int): Int {
        if (value < 2 || (value and (value - 1)) != 0 || value > (1 shl ELEMENT_MAX_POWER)) {
            throw IllegalArgumentException("Element tile value must be a power of two from 2 to 2^27")
        }
        if (element !in ELEMENT_FIRE..ELEMENT_GRASS) throw IllegalArgumentException("Unknown element")
        return (value.countTrailingZeroBits() shl 2) or (element + 1)
    }

    /** Elements and Clash share the element tiles, spawns, colours and line resolver. */
    fun usesElementTiles(game: Int): Boolean = game == GAME_ELEMENTS || game == GAME_CLASH

    /**
     * Clash merge of [mover] sliding into [stationary]: equal values, and the same element or a
     * mover that beats the stationary tile. Unlike other modes the order matters, so callers pass the
     * moving tile first (the live loop and [resolveElementsLine] both do).
     */
    fun clashCanMerge(mover: Int, stationary: Int): Boolean =
        isElementTile(mover) && isElementTile(stationary) &&
            elementValue(mover) == elementValue(stationary) && (mover ushr 2) < ELEMENT_MAX_POWER &&
            (elementOf(mover) == elementOf(stationary) || elementBeats(elementOf(mover), elementOf(stationary)))

    fun isElementTile(tile: Int): Boolean {
        if (tile <= 0 || GameModifiers.isSpecialTile(tile) || GameModifiers.isSignedValueTile(tile)) return false
        val power = tile ushr 2
        return (tile and 3) != 0 && power in 1..ELEMENT_MAX_POWER
    }

    /** [ELEMENT_FIRE], [ELEMENT_WATER] or [ELEMENT_GRASS]. */
    fun elementOf(tile: Int): Int = (tile and 3) - 1

    /** The number on an Elements tile. */
    fun elementValue(tile: Int): Int = 1 shl (tile ushr 2)

    /** Fire beats Grass, Grass beats Water, Water beats Fire. */
    fun elementBeats(attacker: Int, defender: Int): Boolean = defender == (attacker + 2) % 3

    fun elementName(element: Int): String = when (element) {
        ELEMENT_FIRE -> "Fire"
        ELEMENT_WATER -> "Water"
        else -> "Grass"
    }

    /**
     * The tile [defender] becomes when [attacker] slides into it, or 0 when nothing happens: in
     * Elements, an attacker of the element that beats the defender's converts it to its own element,
     * keeping the defender's value. With [elementsConversionNeedsEqualOrLower], only a defender of
     * equal or lower value converts.
     */
    fun conversionResult(game: Int, attacker: Int, defender: Int): Int {
        if (game != GAME_ELEMENTS || !isElementTile(attacker) || !isElementTile(defender)) return 0
        if (!elementBeats(elementOf(attacker), elementOf(defender))) return 0
        if (elementsConversionNeedsEqualOrLower && elementValue(defender) > elementValue(attacker)) return 0
        return elementTile(elementValue(defender), elementOf(attacker))
    }

    /**
     * Elements game-over test for two neighbours on a full board: true when they can still lead to a
     * merge. Conversions never change a value, so only neighbours of equal value can ever merge. Two
     * of different elements still can: one beats the other, so one conversion makes them mergeable.
     * A conversion between tiles of different values only recolours the board and keeps nothing alive.
     */
    fun elementsMergeReachable(game: Int, a: Int, b: Int): Boolean =
        game == GAME_ELEMENTS && isElementTile(a) && isElementTile(b) && elementValue(a) == elementValue(b)

    /** Elements spawn: 2 (90%) or 4, of an element chosen uniformly by [elementDraw]. */
    fun elementsSpawnValue(valueDraw: Double, elementDraw: Double): Int =
        elementTile(if (valueDraw < 0.9) 2 else 4, min(2, max(0, (elementDraw * 3.0).toInt())))

    /**
     * Resolves one line of an Elements move toward index [start], in place, and returns the score
     * gained. Every tile in turn merges with or converts the last placed tile when that tile has not
     * merged or been converted in this move; otherwise it is placed after it. Same rules as the
     * per-tile loop in [GameController].
     */
    fun resolveElementsLine(line: IntArray, start: Int, end: Int, game: Int, options: GameModifiers): Long {
        if (start > end) return 0L
        val placed = IntArray(end - start + 1)
        val locked = BooleanArray(placed.size)
        var top = 0
        var gain = 0L
        for (i in start..end) {
            val value = line[i]
            if (value == 0) continue
            if (top > 0 && !locked[top - 1]) {
                if (canMerge(game, options, value, placed[top - 1])) {
                    val result = mergeResult(game, options, value, placed[top - 1])
                    placed[top - 1] = result
                    locked[top - 1] = true
                    gain += mergeScoreGain(game, result)
                    continue
                }
                val converted = conversionResult(game, value, placed[top - 1])
                if (converted != 0) {
                    placed[top - 1] = converted
                    locked[top - 1] = true
                }
            }
            placed[top] = value
            locked[top] = false
            top++
        }
        for (i in start..end) line[i] = if (i - start < top) placed[i - start] else 0
        return gain
    }

    /** Encodes visible signed powers as positive, journal-safe tile identifiers. */
    fun negativePositiveTile(magnitude: Int): Int {
        validateNegativeMagnitude(magnitude)
        return magnitude shl 2
    }

    fun negativeNegativeTile(magnitude: Int): Int {
        validateNegativeMagnitude(magnitude)
        return (magnitude shl 2) or 1
    }

    /** Tier 1 is created by +2 and -2; matching zero tiers merge to the next tier. */
    fun negativeZeroTile(tier: Int): Int {
        if (tier < 1 || tier > (Int.MAX_VALUE - 2) / 4) {
            throw IllegalArgumentException("Invalid zero tier")
        }
        return (tier shl 2) or 2
    }

    fun negativeZeroTier(tile: Int): Int = if (isNegativeZeroTile(tile)) tile ushr 2 else 0

    fun isNegativeZeroTile(tile: Int): Boolean = tile >= 6 && (tile and 3) == 2

    private fun isNegativeSignedTile(tile: Int): Boolean {
        if (tile < 8 || ((tile and 3) != 0 && (tile and 3) != 1)) return false
        val magnitude = tile ushr 2
        return magnitude >= 2 && magnitude <= (1 shl 28) && (magnitude and (magnitude - 1)) == 0
    }

    /** Decodes a Negative-mode board value to its signed, visible integer. */
    fun negativeSignedValue(tile: Int): Int {
        if (GameModifiers.isSignedValueTile(tile)) return GameModifiers.signedValue(tile)
        if (tile <= 0 || isNegativeZeroTile(tile)) return 0
        val magnitude = tile ushr 2
        return if ((tile and 3) == 1) -magnitude else magnitude
    }

    /** At most a five-point probability correction steers new mass toward the lighter sign. */
    fun negativeSpawnProbability(positiveMass: Long, negativeMass: Long): Double {
        if (positiveMass < 0 || negativeMass < 0) throw IllegalArgumentException("Negative mass")
        val total = positiveMass + negativeMass
        if (total <= 0) return 0.5
        val imbalance = (positiveMass.toDouble() - negativeMass.toDouble()) / total.toDouble()
        return 0.5 + max(-0.05, min(0.05, imbalance * 0.05))
    }

    fun negativeSpawnValue(
        magnitudeDraw: Double,
        signDraw: Double,
        positiveMass: Long,
        negativeMass: Long,
    ): Int {
        val magnitude = if (magnitudeDraw < 0.9) 2 else 4
        return if (signDraw < negativeSpawnProbability(positiveMass, negativeMass)) {
            negativeNegativeTile(magnitude)
        } else {
            negativePositiveTile(magnitude)
        }
    }

    /**
     * Negative Positive spawn: size 1, 2, 3 or 4 with equal odds (so exact opposites are rarer),
     * sign as in [negativeSpawnValue]. Powers of two use the Negative encoding, 1 and 3 a signed-value tile.
     */
    fun negativePositiveSpawnValue(
        magnitudeDraw: Double,
        signDraw: Double,
        positiveMass: Long,
        negativeMass: Long,
    ): Int {
        val magnitude = 1 + min(3, (magnitudeDraw * 4.0).toInt())
        val negative = signDraw < negativeSpawnProbability(positiveMass, negativeMass)
        return signedTile(if (negative) -magnitude else magnitude)
    }

    /** A signed value as a tile: Negative's power encoding where it applies, else a signed-value tile. */
    fun signedTile(value: Int): Int {
        val magnitude = abs(value)
        if (magnitude >= 2 && magnitude <= (1 shl 28) && (magnitude and (magnitude - 1)) == 0) {
            return if (value < 0) negativeNegativeTile(magnitude) else negativePositiveTile(magnitude)
        }
        return GameModifiers.signedValueTile(value)
    }

    fun tileLabel(game: Int, tile: Int): String {
        if (game == GAME_BLACKJACK) {
            if (BlackjackRules.isCard(tile)) return BlackjackRules.cardRankLabel(tile)
            if (BlackjackRules.isPower(tile)) {
                return "21" + superscriptNumber(BlackjackRules.powerRank(tile))
            }
        }
        if (usesElementTiles(game) && isElementTile(tile)) return elementValue(tile).toString()
        if (isLightGame(game) && isLightTile(tile)) return lightLevel(tile).toString()
        if (game == GAME_NEGATIVE_POSITIVE && !GameModifiers.isSpecialTile(tile)) {
            val visible = negativeSignedValue(tile)
            return if (visible > 0) "+$visible" else visible.toString()
        }
        if (GameModifiers.isSignedValueTile(tile)) return GameModifiers.signedValue(tile).toString()
        if (game == GAME_PARTY && GameModifiers.isSpecialTile(tile)) partySpecialLabel(tile)?.let { return it }
        if (GameModifiers.isSpecialTile(tile)) return GameModifiers.specialName(GameModifiers.specialType(tile))
        if (isSignedGame(game)) {
            if (isNegativeZeroTile(tile)) return "0" + superscriptNumber(negativeZeroTier(tile))
            val visible = negativeSignedValue(tile)
            return if (visible > 0) "+$visible" else visible.toString()
        }
        return if (game == GAME_THREES && tile == 12288) "△" else tile.toString()
    }

    private fun superscriptNumber(value: Int): String {
        val digits = value.toString()
        val superscript = StringBuilder(digits.length)
        for (ch in digits) superscript.append(SUPERSCRIPT_DIGITS[ch - '0'])
        return superscript.toString()
    }

    private fun validateNegativeMagnitude(magnitude: Int) {
        if (magnitude < 2 || magnitude > (1 shl 28) || (magnitude and (magnitude - 1)) != 0) {
            throw IllegalArgumentException("Magnitude must be a supported power of two")
        }
    }

    /** Blockers are on and do not move ([GameModifiers.movableBlockers] is off). */
    fun hasFixedBlockers(options: GameModifiers?): Boolean =
        options != null && options.hasSpecial(GameModifiers.TILE_BLOCKER) && !options.movableBlockers

    /** [tile] is a blocker that stays put under [options]. */
    fun isFixedBlocker(options: GameModifiers?, tile: Int): Boolean =
        hasFixedBlockers(options) && GameModifiers.specialType(tile) == GameModifiers.TILE_BLOCKER

    /** Some direction changes [board] when fixed blockers are walls (see [moveWithFixedBlockers]). */
    fun hasLegalMoveWithFixedBlockers(board: IntArray, rows: Int, columns: Int, game: Int, options: GameModifiers?): Boolean =
        (0 until 4).any { !moveWithFixedBlockers(board, rows, columns, it, game, options).contentEquals(board) }

    /**
     * Compute a move while treating configured fixed blockers as segment boundaries.
     * [direction]: 0 = toward column 0 along rows (left), 1 = toward row rows-1 (down),
     * 2 = toward column columns-1 (right), 3 = toward row 0 (up).
     */
    fun moveWithFixedBlockers(
        original: IntArray?,
        rows: Int,
        columns: Int,
        direction: Int,
        game: Int,
        options: GameModifiers?,
    ): IntArray {
        if (original == null || rows <= 0 || columns <= 0 || original.size != rows * columns ||
            direction < 0 || direction > 3
        ) {
            return original?.copyOf() ?: IntArray(0)
        }
        val settings = options ?: GameModifiers.defaults()
        val moved = IntArray(original.size)
        val vertical = direction == 1 || direction == 3
        val lineCount = if (vertical) columns else rows
        val lineLength = if (vertical) rows else columns
        for (lineIndex in 0 until lineCount) {
            val line = IntArray(lineLength)
            for (offset in 0 until lineLength) {
                val row: Int
                val column: Int
                when (direction) {
                    0 -> { row = lineIndex; column = offset }
                    1 -> { row = rows - 1 - offset; column = lineIndex }
                    2 -> { row = lineIndex; column = columns - 1 - offset }
                    else -> { row = offset; column = lineIndex }
                }
                line[offset] = original[row * columns + column]
            }
            var start = 0
            for (offset in 0..lineLength) {
                val blocker = offset < lineLength && settings.hasSpecial(GameModifiers.TILE_BLOCKER) &&
                    !settings.movableBlockers &&
                    GameModifiers.specialType(line[offset]) == GameModifiers.TILE_BLOCKER
                if (offset < lineLength && !blocker) continue
                moveSegment(line, start, offset - 1, game, settings)
                if (blocker) start = offset + 1
            }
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
        return moved
    }

    private fun moveSegment(line: IntArray, start: Int, end: Int, game: Int, options: GameModifiers) {
        if (start > end) return
        if (game == GAME_THREES) {
            val merged = BooleanArray(line.size)
            for (i in start + 1..end) {
                val value = line[i]
                if (value == 0) continue
                val destination = i - 1
                if (line[destination] == 0) {
                    line[destination] = value
                    line[i] = 0
                } else if (!merged[destination] && canMerge(game, options, line[destination], value)) {
                    line[destination] = mergeResult(game, options, line[destination], value)
                    line[i] = 0
                    merged[destination] = true
                }
            }
            return
        }
        if (usesElementTiles(game)) {
            resolveElementsLine(line, start, end, game, options)
            return
        }
        if (game == GAME_NEGATIVE_POSITIVE) {
            // A deletion frees its cell, so the next tile may merge with the tile before the pair:
            // a stack of placed tiles with merged flags, as the per-tile loop in GameController.
            val placed = IntArray(end - start + 1)
            val merged = BooleanArray(placed.size)
            var top = 0
            for (i in start..end) {
                val value = line[i]
                if (value == 0) continue
                if (top > 0 && !merged[top - 1] && canMerge(game, options, value, placed[top - 1])) {
                    val result = mergeResult(game, options, value, placed[top - 1])
                    if (result == DELETED) {
                        top--
                    } else {
                        placed[top - 1] = result
                        merged[top - 1] = true
                    }
                } else {
                    placed[top] = value
                    merged[top] = false
                    top++
                }
            }
            for (i in start..end) line[i] = if (i - start < top) placed[i - start] else 0
            return
        }
        val compact = IntArray(end - start + 1)
        var count = 0
        for (i in start..end) if (line[i] != 0) compact[count++] = line[i]
        var out = start
        var i = 0
        while (i < count) {
            var value = compact[i]
            if (i + 1 < count && canMerge(game, options, value, compact[i + 1])) {
                value = mergeResult(game, options, value, compact[i + 1])
                i++
            }
            line[out++] = value
            i++
        }
        while (out <= end) line[out++] = 0
    }

    /** Resolve post-merge board effects with the active game and modifiers. */
    fun resolveBoardEffects(board: IntArray?, rows: Int, columns: Int, modifiers: GameModifiers?) {
        resolveBoardEffects(board, rows, columns, activeGameValue, modifiers)
    }

    /** Resolve post-merge board effects in place (bombs clear neighbors, splitters divide). */
    fun resolveBoardEffects(board: IntArray?, rows: Int, columns: Int, game: Int, modifiers: GameModifiers?) {
        if (board == null || rows <= 0 || columns <= 0 || board.size != rows * columns) return
        val options = modifiers ?: GameModifiers.defaults()
        for (index in board.indices) {
            val tile = board[index]
            if (!GameModifiers.isSpecialTile(tile)) continue
            val type = GameModifiers.specialType(tile)
            val payload = GameModifiers.specialPayload(tile)
            if (payload <= 0) continue
            val row = index / columns
            val column = index % columns
            if (type == GameModifiers.TILE_BLOCKER) {
                // A blocker with a countdown crumbles when it runs out; one without stays for good.
                board[index] = if (payload > 1) GameModifiers.specialTileEffect(type, payload - 1) else 0
            } else if (type == GameModifiers.TILE_BOMB && options.hasSpecial(type)) {
                board[index] = payload
                val orthogonalOnly = game == GAME_PARTY
                for (dr in -1..1) {
                    for (dc in -1..1) {
                        if (dr == 0 && dc == 0) continue
                        if (orthogonalOnly && dr != 0 && dc != 0) continue
                        val r = row + dr
                        val c = column + dc
                        if (r < 0 || r >= rows || c < 0 || c >= columns) continue
                        if (game == GAME_PARTY && !partyBombClears(board[r * columns + c])) continue
                        board[r * columns + c] = 0
                    }
                }
            } else if (type == GameModifiers.TILE_SPLITTER && options.hasSpecial(type)) {
                splitTile(board, index, row, column, rows, columns, game, payload, options)
            }
        }
    }

    private fun splitTile(
        board: IntArray,
        center: Int,
        row: Int,
        column: Int,
        rows: Int,
        columns: Int,
        game: Int,
        tileValue: Int,
        options: GameModifiers,
    ) {
        val parts = options.splitterParts
        var value = if (isSignedGame(game)) negativeSignedValue(tileValue)
        else if (GameModifiers.isSignedValueTile(tileValue)) GameModifiers.signedValue(tileValue)
        else tileValue
        if (parts < 2 || value == 0 || abs(value.toLong()) < parts.toLong()) {
            board[center] = tileValue
            return
        }
        val sign = if (value < 0) -1 else 1
        value = abs(value.toLong()).toInt()
        val cells = IntArray(8)
        var count = 0
        var radius = 1
        while (radius <= 2 && count < parts - 1) {
            for (dr in -radius..radius) {
                if (count >= parts - 1) break
                for (dc in -radius..radius) {
                    if (count >= parts - 1) break
                    if (max(abs(dr), abs(dc)) != radius) continue
                    val r = row + dr
                    val c = column + dc
                    if (r >= 0 && r < rows && c >= 0 && c < columns && board[r * columns + c] == 0) {
                        cells[count++] = r * columns + c
                    }
                }
            }
            radius++
        }
        if (count < parts - 1) {
            board[center] = tileValue
            return
        }
        val base = value / parts
        val remainder = value % parts
        val pieces = IntArray(parts)
        pieces[0] = encodeSplitPiece(game, sign * (base + (if (remainder > 0) 1 else 0)))
        for (i in 1 until parts) {
            pieces[i] = encodeSplitPiece(game, sign * (base + (if (i < remainder) 1 else 0)))
        }
        if (!options.allowNonstandardResults) {
            for (piece in pieces) {
                if (!isValidModeValue(game, piece)) {
                    board[center] = tileValue
                    return
                }
            }
        }
        board[center] = pieces[0]
        for (i in 0 until count) board[cells[i]] = pieces[i + 1]
    }

    private fun encodeSplitPiece(game: Int, value: Int): Int {
        if (isSignedGame(game)) {
            val magnitude = abs(value)
            if (magnitude >= 2 && (magnitude and (magnitude - 1)) == 0) {
                return if (value < 0) negativeNegativeTile(magnitude) else negativePositiveTile(magnitude)
            }
            return GameModifiers.signedValueTile(value)
        }
        return if (value < 0) GameModifiers.signedValueTile(value) else value
    }

    /**
     * Applies fixed-blocker movement and post-merge effects to a grid.
     *
     * - [current] is the grid after the engine's move.
     * - [previous] is the grid before that move. Required only for
     *   [direction] >= 0; pass null when it is not available.
     * - [direction] -1 means "no move direction".
     * - [game] and [modifiers] are the active game and modifiers.
     * - [controller] receives score changes. Null means no controller, so no score
     *   or animation is applied.
     *
     * Any runtime failure leaves the board unchanged.
     */
    fun resolveGridEffects(
        current: IntArray,
        previous: IntArray?,
        rows: Int,
        columns: Int,
        game: Int,
        modifiers: GameModifiers?,
        direction: Int = -1,
        controller: GridControllerState? = null,
    ): GridEffectOutcome {
        val unchanged = GridEffectOutcome(current.copyOf(), null)
        if (!hasTiles(current)) return unchanged
        val options = modifiers ?: GameModifiers.defaults()
        if (game == GAME_BLACKJACK && direction >= 0) {
            val oldBoard = previous ?: return unchanged
            val move = try {
                BlackjackRules.move(oldBoard, rows, columns, direction)
            } catch (failure: RuntimeException) {
                return unchanged
            }
            var animations: List<GridAnimationCommand>? = null
            try {
                BlackjackDeck.returnCards(move.recycledCards)
                addBlackjackScore(controller, move.scoreGained)
                if (move.hasMerges && controller != null) {
                    animations = animationCommands(move.motions, columns)
                }
            } catch (failure: RuntimeException) {
                animations = null
            }
            val motions = if (move.hasMerges) move.motions.toList() else null
            return GridEffectOutcome(move.board.copyOf(), animations, motions)
        }
        return try {
            var values = current.copyOf()
            if (direction >= 0 && options.hasSpecial(GameModifiers.TILE_BLOCKER) && !options.movableBlockers) {
                val previousValues = previous ?: return unchanged
                values = moveWithFixedBlockers(previousValues, rows, columns, direction, game, options)
            }
            resolveBoardEffects(values, rows, columns, game, options)
            GridEffectOutcome(values, null)
        } catch (failure: RuntimeException) {
            unchanged
        }
    }

    /** True when the grid holds at least one tile. */
    private fun hasTiles(board: IntArray): Boolean = board.any { it != 0 }

    /**
     * Whether a Blackjack swipe in [direction] would change [previous].
     */
    fun blackjackMoveChanges(previous: IntArray?, rows: Int, columns: Int, direction: Int): Boolean {
        if (previous == null || direction < 0 || direction > 3) return false
        if (!hasTiles(previous)) return false
        return try {
            BlackjackRules.move(previous, rows, columns, direction).changed
        } catch (failure: RuntimeException) {
            false
        }
    }

    /**
     * Whether any Blackjack move is still legal on [current]. A grid with no tiles reports true.
     */
    fun hasBlackjackLegalMove(current: IntArray?, rows: Int, columns: Int): Boolean {
        if (current == null) return false
        if (!hasTiles(current)) return true
        return try {
            BlackjackRules.hasLegalMove(current, rows, columns)
        } catch (failure: RuntimeException) {
            false
        }
    }

    /** Build the animation records from engine-neutral motion descriptors. */
    private fun animationCommands(motions: Array<TileMotion>, columns: Int): List<GridAnimationCommand> {
        val commands = mutableListOf<GridAnimationCommand>()
        for (motion in motions) {
            val sourceRow = motion.sourceCell / columns
            val sourceColumn = motion.sourceCell % columns
            val destinationRow = motion.destinationCell / columns
            val destinationColumn = motion.destinationCell % columns
            if (motion.sourceCell != motion.destinationCell) {
                commands.add(
                    GridAnimationCommand(
                        destinationRow, destinationColumn, ANIMATION_SLIDE,
                        ANIMATION_DURATION, 0L, intArrayOf(sourceRow, sourceColumn),
                    ),
                )
            }
            if (motion.merged) {
                commands.add(
                    GridAnimationCommand(
                        destinationRow, destinationColumn, ANIMATION_MERGE,
                        ANIMATION_DURATION, ANIMATION_DURATION, null,
                    ),
                )
            }
        }
        return commands
    }

    private fun addBlackjackScore(controller: GridControllerState?, gained: Long) {
        if (controller == null || gained <= 0L) return
        val score = BlackjackRules.saturatedAdd(controller.score, gained)
        controller.score = score
        if (score > controller.highScore) controller.highScore = score
    }

    private fun specialMergeResult(game: Int, options: GameModifiers, type: Int, value: Int): Int {
        if (value <= 0 || GameModifiers.isSpecialTile(value) ||
            type == GameModifiers.TILE_BLOCKER || type == GameModifiers.TILE_NULL
        ) return -1
        val raw: Long = when (type) {
            GameModifiers.TILE_DOUBLE -> 2L * numericValue(game, value)
            GameModifiers.TILE_HALF -> {
                if (!options.allowNonstandardResults && (numericValue(game, value) and 1L) != 0L) return -1
                numericValue(game, value) / 2L
            }
            GameModifiers.TILE_ADD -> numericValue(game, value) + options.addAmount.toLong()
            GameModifiers.TILE_SUBTRACT -> numericValue(game, value) - options.subtractAmount.toLong()
            GameModifiers.TILE_MULTIPLIER -> numericValue(game, value) * options.multiplier.toLong()
            GameModifiers.TILE_CONVERTER -> {
                if (options.converterFrom == options.converterTo ||
                    numericValue(game, value) != options.converterFrom.toLong()
                ) return -1
                options.converterTo.toLong()
            }
            GameModifiers.TILE_WILDCARD -> {
                if (game == GAME_PARTY && numericValue(game, value) > PARTY_WILDCARD_MAX) return -1
                wildcardResult(game, numericValue(game, value).toInt()).toLong()
            }
            GameModifiers.TILE_JOKER -> {
                if (!options.allowNonstandardResults && !canMerge(game, options, value, value)) return -1
                2L * numericValue(game, value)
            }
            GameModifiers.TILE_BOMB, GameModifiers.TILE_SPLITTER -> numericValue(game, value)
            else -> return -1
        }
        return encodeSpecialResult(game, options, raw)
    }

    private fun encodeSpecialResult(game: Int, options: GameModifiers, raw: Long): Int {
        if (isSignedGame(game)) {
            val magnitude = abs(raw)
            if (raw == 0L) return if (game == GAME_NEGATIVE_POSITIVE) -1 else negativeZeroTile(1)
            if (magnitude >= 2L && magnitude <= (1 shl 28).toLong() && (magnitude and (magnitude - 1L)) == 0L) {
                val value = magnitude.toInt()
                return if (raw < 0L) negativeNegativeTile(value) else negativePositiveTile(value)
            }
            if (!options.allowNonstandardResults || magnitude > 0x07ffffffL) return -1
            return GameModifiers.signedValueTile(raw.toInt())
        }
        if (raw < -0x07ffffffL || raw > Int.MAX_VALUE.toLong()) return -1
        if (raw <= 0L) {
            return if (options.allowNonstandardResults) GameModifiers.signedValueTile(raw.toInt()) else -1
        }
        val result = raw.toInt()
        if (!options.allowNonstandardResults && !isValidModeValue(game, result)) return -1
        return result
    }

    private fun numericValue(game: Int, tile: Int): Long =
        if (isSignedGame(game)) negativeSignedValue(tile).toLong() else tile.toLong()

    private fun wildcardResult(game: Int, value: Int): Int {
        if (game == GAME_FIBONACCI) {
            var a = 1L
            var b = 2L
            if (value == 1) return 2
            while (b < value && b <= Int.MAX_VALUE) {
                val next = a + b
                a = b
                b = next
            }
            if (b == value.toLong() && b <= Int.MAX_VALUE / 2L) return (b + a).toInt()
            return if (b > value && b <= Int.MAX_VALUE) b.toInt() else -1
        }
        if (game == GAME_THREES) {
            if (value == 1) return 3
            if (value == 2) return 3
            return if (value <= Int.MAX_VALUE / 2) value * 2 else -1
        }
        if (isSignedGame(game)) return if (value <= Int.MAX_VALUE / 2) value * 2 else -1
        return if (value <= Int.MAX_VALUE / 2) value * 2 else -1
    }

    private fun isValidModeValue(game: Int, value: Int): Boolean {
        if (value <= 0 || GameModifiers.isSpecialTile(value)) return false
        if (game == GAME_BLACKJACK) return BlackjackRules.isCard(value) || BlackjackRules.isPower(value)
        if (usesElementTiles(game)) return isElementTile(value)
        if (isLightGame(game)) return isLightTile(value)
        if (isSignedGame(game)) {
            if (isNegativeZeroTile(value)) return game == GAME_NEGATIVE
            val signed = if (GameModifiers.isSignedValueTile(value)) GameModifiers.signedValue(value)
            else negativeSignedValue(value)
            val magnitude = abs(signed.toLong())
            if (game == GAME_NEGATIVE_POSITIVE) return magnitude in 1L..0x07ffffffL
            return magnitude >= 2L && magnitude <= (1 shl 28).toLong() && (magnitude and (magnitude - 1L)) == 0L
        }
        return when (game) {
            GAME_THREES -> {
                if (value == 1 || value == 2) return true
                if (value < 3 || value % 3 != 0) return false
                val rank = value / 3
                (rank and (rank - 1)) == 0
            }
            GAME_FIBONACCI -> isFibonacci(value)
            else -> (value and (value - 1)) == 0
        }
    }

    /** Flat vector-surface color used by the runtime tile drawable (ARGB, as Int bits). */
    fun tileColor(game: Int, value: Int): Int {
        if (game == GAME_NEGATIVE_POSITIVE && isPlainSigned(value)) {
            // Negative's palettes by size band: 2-3 is the 2 colour, 4-7 the 4 colour, and so on.
            val signed = negativeSignedValue(value)
            val palette = if (signed < 0) NEGATIVE_COOL_COLORS else CLASSIC_TILE_COLORS
            return palette[min(sizeRank(signed), palette.size - 1)]
        }
        if (game == GAME_BLACKJACK) {
            if (BlackjackRules.isCard(value)) return argb(0xffeee4da)
            val rank = BlackjackRules.powerRank(value)
            return if (rank > 0) CLASSIC_TILE_COLORS[min(rank + 5, CLASSIC_TILE_COLORS.size - 1)]
            else CLASSIC_TILE_COLORS[0]
        }
        if (GameModifiers.isSignedValueTile(value)) {
            return if (GameModifiers.signedValue(value) < 0) argb(0xff9dc8e5) else argb(0xffffdfc4)
        }
        if (GameModifiers.isSpecialTile(value)) {
            val type = GameModifiers.specialType(value)
            val colors = intArrayOf(
                argb(0xff5b84c4), argb(0xff8a69ad), argb(0xff45a29e), argb(0xffd17863),
                argb(0xffce9c3c), argb(0xffc45a63), argb(0xff31343b), argb(0xff676d75),
                argb(0xffd179b7), argb(0xff55a77c), argb(0xff747474), argb(0xffab7750),
            )
            return colors[max(0, min(type, colors.size - 1))]
        }
        return rules(game).tileColor(value)
    }

    fun tileTextColor(game: Int, value: Int): Int {
        if (game == GAME_NEGATIVE_POSITIVE && isPlainSigned(value)) {
            val signed = negativeSignedValue(value)
            return if (signed > 0 && signed <= 7) argb(0xff776e65) else argb(0xfff9f6f2)
        }
        if (game == GAME_BLACKJACK) {
            return if (BlackjackRules.isPower(value)) argb(0xfff9f6f2) else argb(0xff776e65)
        }
        if (GameModifiers.isSignedValueTile(value)) return argb(0xff514879)
        if (GameModifiers.isSpecialTile(value)) return argb(0xffffffff)
        return rules(game).tileTextColor(value)
    }

    /** A Negative Positive number tile: a signed power ([negativePositiveTile]) or a signed-value tile. */
    private fun isPlainSigned(value: Int): Boolean =
        GameModifiers.isSignedValueTile(value) ||
            (value > 0 && !GameModifiers.isSpecialTile(value) && !isNegativeZeroTile(value))

    /** 0 for magnitudes 1-3, 1 for 4-7, 2 for 8-15, ... (floor(log2) - 1). */
    private fun sizeRank(signed: Int): Int {
        val magnitude = abs(signed.toLong()).toInt()
        return max(0, 31 - magnitude.countLeadingZeroBits() - 1)
    }

    private interface RuleSet {
        fun name(): String
        fun openingTileCount(cells: Int): Int
        fun canMerge(left: Int, right: Int): Boolean
        fun mergeResult(left: Int, right: Int): Int
        fun scoreValue(tileValue: Int): Long
        fun targetTile(): Int
        fun singleCellMovement(): Boolean
        fun spawnValue(valueDraw: Double): Int
        fun tileColor(value: Int): Int
        fun tileTextColor(value: Int): Int
    }

    private abstract class AdditiveRules : RuleSet {
        override fun openingTileCount(cells: Int): Int = min(2, cells)
        override fun mergeResult(left: Int, right: Int): Int {
            if (!canMerge(left, right)) throw IllegalArgumentException("Tiles cannot merge")
            return addExact(left, right)
        }
        override fun scoreValue(tileValue: Int): Long = tileValue.toLong()
        override fun singleCellMovement(): Boolean = false
    }

    /** Party: classic merges, colours and target, with plain 2 (90%) or 4 spawns. */
    private class PartyRules : Classic2048Rules() {
        override fun name(): String = "Party"
        override fun spawnValue(valueDraw: Double): Int = if (valueDraw < 0.9) 2 else 4
    }

    private open class Classic2048Rules : RuleSet {
        override fun name(): String = "2048"
        override fun openingTileCount(cells: Int): Int = min(2, cells)
        override fun canMerge(left: Int, right: Int): Boolean =
            left > 0 && left == right && left <= Int.MAX_VALUE / 2
        override fun mergeResult(left: Int, right: Int): Int {
            if (!canMerge(left, right)) throw IllegalArgumentException("Tiles cannot merge")
            return left * 2
        }
        override fun scoreValue(tileValue: Int): Long = tileValue.toLong()
        override fun targetTile(): Int = 2048
        override fun singleCellMovement(): Boolean = false
        override fun spawnValue(valueDraw: Double): Int =
            throw UnsupportedOperationException("Classic spawn mode belongs to SeededRandom")
        override fun tileColor(value: Int): Int {
            val rank = if (value > 0) 31 - value.countLeadingZeroBits() - 1 else 0
            return CLASSIC_TILE_COLORS[min(max(rank, 0), CLASSIC_TILE_COLORS.size - 1)]
        }
        override fun tileTextColor(value: Int): Int =
            if (value <= 4) argb(0xff776e65) else argb(0xfff9f6f2)
    }

    private class ThreesRules : AdditiveRules() {
        override fun name(): String = "Threes"
        override fun openingTileCount(cells: Int): Int {
            val area = max(1, cells)
            return min(area, max(1, (area * 9 + 8) / 16))
        }
        override fun canMerge(left: Int, right: Int): Boolean =
            left > 0 && right > 0 &&
                ((left == 1 && right == 2) || (left == 2 && right == 1) || (left >= 3 && left == right))
        override fun scoreValue(tileValue: Int): Long {
            if (tileValue < 3 || tileValue % 3 != 0) return 0L
            var rank = 1
            var value = 3
            while (value < tileValue && value <= Int.MAX_VALUE / 2) {
                value *= 2
                rank++
            }
            if (value != tileValue) return 0L
            var score = 1L
            for (i in 0 until rank) score *= 3L
            return score
        }
        override fun targetTile(): Int = 12288
        override fun singleCellMovement(): Boolean = true
        override fun spawnValue(valueDraw: Double): Int = if (valueDraw < 0.5) 1 else 2
        override fun tileColor(value: Int): Int = when (value) {
            1 -> THREES_ONE_COLOR
            2 -> THREES_TWO_COLOR
            else -> THREES_WHITE_COLOR
        }
        override fun tileTextColor(value: Int): Int = if (value < 3) argb(0xffffffff) else THREES_DARK_TEXT
    }

    private class BlackjackModeRules : RuleSet {
        override fun name(): String = "Blackjack"
        override fun openingTileCount(cells: Int): Int = min(2, cells)
        override fun canMerge(left: Int, right: Int): Boolean = BlackjackRules.canMergePair(left, right)
        override fun mergeResult(left: Int, right: Int): Int = BlackjackRules.mergePair(left, right)
        override fun scoreValue(tileValue: Int): Long =
            if (BlackjackRules.isPower(tileValue)) BlackjackRules.scoreForPower(BlackjackRules.powerRank(tileValue)) else 0L
        override fun targetTile(): Int = Int.MAX_VALUE
        override fun singleCellMovement(): Boolean = false
        override fun spawnValue(valueDraw: Double): Int =
            throw UnsupportedOperationException("Blackjack draws from its card deck")
        override fun tileColor(value: Int): Int = argb(0xffeee4da)
        override fun tileTextColor(value: Int): Int = argb(0xff776e65)
    }

    private class NegativeRules : AdditiveRules() {
        override fun name(): String = "Negative"
        override fun canMerge(left: Int, right: Int): Boolean {
            if (isNegativeZeroTile(left) || isNegativeZeroTile(right)) {
                return isNegativeZeroTile(left) &&
                    negativeZeroTier(left) == negativeZeroTier(right) &&
                    negativeZeroTier(left) < (Int.MAX_VALUE - 2) / 4
            }
            if (!isNegativeSignedTile(left) || !isNegativeSignedTile(right)) return false
            val leftMagnitude = left ushr 2
            val rightMagnitude = right ushr 2
            val leftNegative = (left and 3) == 1
            val rightNegative = (right and 3) == 1
            if (leftNegative == rightNegative) {
                return leftMagnitude == rightMagnitude && leftMagnitude <= (1 shl 27)
            }
            return leftMagnitude == rightMagnitude
        }
        override fun mergeResult(left: Int, right: Int): Int {
            if (!canMerge(left, right)) throw IllegalArgumentException("Tiles cannot merge")
            if (isNegativeZeroTile(left)) return negativeZeroTile(negativeZeroTier(left) + 1)
            val leftMagnitude = left ushr 2
            val leftNegative = (left and 3) == 1
            val rightNegative = (right and 3) == 1
            if (leftNegative != rightNegative) {
                return negativeZeroTile(leftMagnitude.countTrailingZeroBits())
            }
            val mergedMagnitude = multiplyExact(leftMagnitude, 2)
            return if (leftNegative) negativeNegativeTile(mergedMagnitude) else negativePositiveTile(mergedMagnitude)
        }
        override fun scoreValue(tileValue: Int): Long = abs(negativeSignedValue(tileValue).toLong())
        override fun targetTile(): Int = Int.MAX_VALUE
        override fun spawnValue(valueDraw: Double): Int = negativePositiveTile(if (valueDraw < 0.9) 2 else 4)
        override fun tileColor(value: Int): Int {
            if (isNegativeZeroTile(value)) {
                val tier = negativeZeroTier(value) - 1
                return NEGATIVE_ZERO_COLORS[min(tier, NEGATIVE_ZERO_COLORS.size - 1)]
            }
            val magnitude = value ushr 2
            val rank = if (magnitude > 0) 31 - magnitude.countLeadingZeroBits() - 1 else 0
            val palette = if ((value and 3) == 1) NEGATIVE_COOL_COLORS else CLASSIC_TILE_COLORS
            return palette[min(max(rank, 0), palette.size - 1)]
        }
        override fun tileTextColor(value: Int): Int {
            if (isNegativeZeroTile(value)) {
                return if (negativeZeroTier(value) <= 2) argb(0xff514879) else argb(0xffffffff)
            }
            return if ((value and 3) == 0 && (value ushr 2) <= 4) argb(0xff776e65) else argb(0xfff9f6f2)
        }
    }

    /** Negative's tiles and colours; opposites of equal size delete each other ([DELETED]). */
    private class NegativePositiveRules : RuleSet by NegativeRules() {
        private val negative = NegativeRules()
        override fun name(): String = "Negative Positive"
        override fun canMerge(left: Int, right: Int): Boolean =
            !isNegativeZeroTile(left) && !isNegativeZeroTile(right) && negative.canMerge(left, right)
        override fun mergeResult(left: Int, right: Int): Int {
            if (!canMerge(left, right)) throw IllegalArgumentException("Tiles cannot merge")
            if ((left and 3) != (right and 3)) return DELETED
            return negative.mergeResult(left, right)
        }
    }

    /** Elements: classic merges within one element; conversions are resolved by [conversionResult]. */
    private class ElementsRules : RuleSet {
        override fun name(): String = "Elements"
        override fun openingTileCount(cells: Int): Int = min(2, cells)
        override fun canMerge(left: Int, right: Int): Boolean =
            isElementTile(left) && left == right && (left ushr 2) < ELEMENT_MAX_POWER
        override fun mergeResult(left: Int, right: Int): Int {
            if (!canMerge(left, right)) throw IllegalArgumentException("Tiles cannot merge")
            return elementTile(elementValue(left) * 2, elementOf(left))
        }
        override fun scoreValue(tileValue: Int): Long =
            if (isElementTile(tileValue)) elementValue(tileValue).toLong() else 0L
        override fun targetTile(): Int = 2048
        override fun singleCellMovement(): Boolean = false
        override fun spawnValue(valueDraw: Double): Int = elementsSpawnValue(valueDraw, 0.0)
        override fun tileColor(value: Int): Int {
            if (!isElementTile(value)) return CLASSIC_TILE_COLORS[0]
            val palette = ELEMENT_COLORS[elementOf(value)]
            return palette[min((value ushr 2) - 1, palette.size - 1)]
        }
        override fun tileTextColor(value: Int): Int =
            if (isElementTile(value) && (value ushr 2) <= 2) ELEMENT_DARK_TEXT[elementOf(value)] else argb(0xffffffff)
    }

    /** Light and Prism: coloured light, see [lightCanMerge]. */
    private class LightRules(private val everyColourLevels: Boolean) : RuleSet {
        override fun name(): String = if (everyColourLevels) "Prism" else "Light"
        override fun openingTileCount(cells: Int): Int = min(2, cells)
        override fun canMerge(left: Int, right: Int): Boolean = lightCanMerge(left, right, everyColourLevels)
        override fun mergeResult(left: Int, right: Int): Int = lightMergeResult(left, right, everyColourLevels)
        override fun scoreValue(tileValue: Int): Long = lightValue(tileValue).toLong()
        override fun targetTile(): Int = 2048
        override fun singleCellMovement(): Boolean = false
        override fun spawnValue(valueDraw: Double): Int = lightSpawnValue(valueDraw)
        override fun tileColor(value: Int): Int =
            if (isLightTile(value)) LIGHT_COLORS[lightMask(value)] else CLASSIC_TILE_COLORS[0]
        override fun tileTextColor(value: Int): Int =
            if (isLightTile(value) && lightTextIsDark(lightMask(value))) argb(0xff3c3a32) else argb(0xffffffff)
    }

    /** Clash: Elements tiles that merge only the right way round, see [clashCanMerge]. */
    private class ClashRules : RuleSet {
        override fun name(): String = "Clash"
        override fun openingTileCount(cells: Int): Int = min(2, cells)
        override fun canMerge(left: Int, right: Int): Boolean = clashCanMerge(left, right)
        override fun mergeResult(left: Int, right: Int): Int {
            if (!canMerge(left, right)) throw IllegalArgumentException("Tiles cannot merge")
            return elementTile(elementValue(left) * 2, elementOf(left))
        }
        override fun scoreValue(tileValue: Int): Long = ELEMENTS.scoreValue(tileValue)
        override fun targetTile(): Int = 2048
        override fun singleCellMovement(): Boolean = false
        override fun spawnValue(valueDraw: Double): Int = elementsSpawnValue(valueDraw, 0.0)
        override fun tileColor(value: Int): Int = ELEMENTS.tileColor(value)
        override fun tileTextColor(value: Int): Int = ELEMENTS.tileTextColor(value)
    }

    private class FibonacciAddRules : AdditiveRules() {
        override fun name(): String = "Fibonacci Add"
        override fun canMerge(left: Int, right: Int): Boolean =
            left > 0 && right > 0 && isFibonacci(left) && isFibonacci(right) && isFibonacciSum(left, right)
        override fun targetTile(): Int = 2584
        override fun spawnValue(valueDraw: Double): Int = if (valueDraw < 0.9) 1 else 2
        override fun tileColor(value: Int): Int =
            FIBONACCI_TILE_COLORS[min(fibonacciRank(value), FIBONACCI_TILE_COLORS.size - 1)]
        override fun tileTextColor(value: Int): Int =
            if (fibonacciRank(value) < 3) argb(0xff334b50) else argb(0xffffffff)
    }

    private fun fibonacciRank(value: Int): Int {
        if (value <= 1) return 0
        var rank = 1
        var previous = 1L
        var current = 2L
        while (current < value && rank < 63) {
            val next = previous + current
            previous = current
            current = next
            rank++
        }
        return rank
    }

    private fun isFibonacci(value: Int): Boolean {
        if (value == 1) return true
        var previous = 1L
        var current = 2L
        while (current < value) {
            val next = previous + current
            previous = current
            current = next
        }
        return current == value.toLong()
    }

    private fun isFibonacciSum(left: Int, right: Int): Boolean {
        val sum = left.toLong() + right.toLong()
        return sum <= Int.MAX_VALUE && isFibonacci(sum.toInt())
    }

    /** 32-bit addition that throws [ArithmeticException] on overflow. */
    private fun addExact(a: Int, b: Int): Int {
        val r = a + b
        if (((a xor r) and (b xor r)) < 0) throw ArithmeticException("integer overflow")
        return r
    }

    /** 32-bit multiplication that throws [ArithmeticException] on overflow. */
    private fun multiplyExact(a: Int, b: Int): Int {
        val r = a.toLong() * b.toLong()
        if (r.toInt().toLong() != r) throw ArithmeticException("integer overflow")
        return r.toInt()
    }

    /** Converts an unsigned 32-bit ARGB literal (`0xffrrggbb`) to the Int with the same bits. */
    private fun argb(value: Long): Int = value.toInt()
}
