package com.example.game2048.app.engine

import game2048.GameRules
import game2048.SeededRandom
import java.security.SecureRandom

/** Raw values from the setup screen. */
data class SetupChoice(
    val gameType: Int = GameRules.GAME_2048,
    val width: Int = 4,
    val height: Int = 4,
    val undoDepth: UndoDepth = UndoDepth.UNLIMITED,
    val spawnMode: Int = SeededRandom.MODE_FOUR_EVERY_FIFTH,
    val seedOption: SeedOption = SeedOption.RANDOM_SEED,
    val seedText: String = "",
) {
    /** The spawn selector applies to 2048 only; other modes use their own spawn rules. */
    val showsSpawnMode: Boolean get() = gameType == GameRules.GAME_2048
}

/**
 * How a run draws its tiles. Both seeded options key each spawn to the seed and the board the move
 * left ([SeededRandom.RNG_BOARD]): replaying the same moves gives the same tiles, also after any
 * number of undos, and a different move rolls new ones. [RANDOM] rolls every tile fresh.
 */
enum class SeedOption(val label: String, val note: String, val rngMode: Int) {
    SET("Set seed", "Your seed. The same moves always give the same tiles, also after an undo. A different move gives different tiles.", SeededRandom.RNG_BOARD),
    RANDOM_SEED("Random seed", "A new seed for each run, then the same as Set seed: undo and repeat a move to get the same tiles.", SeededRandom.RNG_BOARD),
    RANDOM("Random", "No seed. Every tile is rolled fresh, so an undo rerolls the next tile.", SeededRandom.RNG_FRESH),
}

object GameSetup {
    val MODES: List<Pair<Int, String>> = listOf(
        GameRules.GAME_2048 to "2048",
        GameRules.GAME_THREES to "Threes",
        GameRules.GAME_FIBONACCI to "Fibonacci Add",
        GameRules.GAME_NEGATIVE to "Negative",
        GameRules.GAME_NEGATIVE_POSITIVE to "Negative Positive",
        GameRules.GAME_ELEMENTS to "Elements",
        GameRules.GAME_CLASH to "Clash",
        GameRules.GAME_PARTY to "Party",
        GameRules.GAME_LIGHT to "Light",
        GameRules.GAME_PRISM to "Prism",
    )

    /** The main modes, shown as buttons; every other mode is under More. */
    val MAIN_MODES: Set<Int> = setOf(
        GameRules.GAME_2048, GameRules.GAME_THREES, GameRules.GAME_FIBONACCI, GameRules.GAME_NEGATIVE,
    )

    /** The modes under More, in menu order, with a one-line description each. */
    val MORE_MODES: List<Triple<Int, String, String>> = MODES.filter { it.first !in MAIN_MODES }.map { (type, name) ->
        Triple(type, name, MORE_TAGLINES[type] ?: "")
    }

    private val MORE_TAGLINES: Map<Int, String>
        get() = mapOf(
            GameRules.GAME_NEGATIVE_POSITIVE to "Signed tiles. Exact opposites cancel out.",
            GameRules.GAME_ELEMENTS to "Fire, Water, Grass: convert the tiles you beat.",
            GameRules.GAME_CLASH to "Fire, Water, Grass: merge only the winning way round.",
            GameRules.GAME_PARTY to "Classic with Wild, Bomb, Wall and more.",
            GameRules.GAME_LIGHT to "Mix red, green and blue into white.",
            GameRules.GAME_PRISM to "Light where every colour levels up.",
        )

    /** Short rules shown under the mode buttons for modes that need them. */
    val MODE_NOTES: Map<Int, String> = mapOf(
        GameRules.GAME_ELEMENTS to "Fire beats Grass, Grass beats Water, Water beats Fire. Equal tiles of one " +
            "element merge. Slide a tile into a tile it beats, of equal or lower value, to turn it into your element.",
        GameRules.GAME_CLASH to "Fire beats Grass, Grass beats Water, Water beats Fire. Equal tiles of one " +
            "element merge. Equal tiles of different elements merge only when the winner slides into the " +
            "loser, and the result takes the winner's element.",
        GameRules.GAME_PARTY to "Special tiles join the party. Wild doubles any tile up to 256. Bomb clears " +
            "walls and tiles of 64 or less beside it. Wall blocks the way and crumbles after 10 moves. 2→4 turns " +
            "a 2 into a 4. Split breaks a tile into two halves.",
        GameRules.GAME_LIGHT to "Red, green and blue tiles. Two different ones make yellow, cyan or magenta, and two " +
            "different of those make white. Only white levels up: two equal whites make the next " +
            "level. Reach white 8.",
        GameRules.GAME_PRISM to "Light where every colour levels up: two equal tiles of any colour make the next level, " +
            "and colours mix only at the same level. Reach white 5.",
    )

    const val MIN_SIDE = 2
    const val MAX_SIDE = 8

    /**
     * Builds the engine config. Only [SeedOption.SET] uses the typed seed (`seeded = true`); the
     * others take a fresh seed from [entropy] (SecureRandom on Android). A blank or invalid seed
     * text raises IllegalArgumentException so the UI can show it.
     */
    fun toConfig(choice: SetupChoice, entropy: () -> Long = { SecureRandom().nextLong() }): GameConfig {
        require(choice.width in MIN_SIDE..MAX_SIDE && choice.height in MIN_SIDE..MAX_SIDE) {
            "Width and height must be $MIN_SIDE to $MAX_SIDE"
        }
        val typedSeed = choice.seedText.trim()
        val seeded = choice.seedOption == SeedOption.SET
        val seed = if (seeded) {
            require(typedSeed.isNotEmpty()) { "Type a seed, or pick Random seed" }
            typedSeed.toLongOrNull() ?: throw IllegalArgumentException("Seed must be a whole number")
        } else {
            entropy()
        }
        return GameConfig(
            gameType = choice.gameType,
            columns = choice.width,
            rows = choice.height,
            undoDepth = choice.undoDepth,
            seed = seed,
            seeded = seeded,
            spawnMode = if (choice.showsSpawnMode) choice.spawnMode else SeededRandom.MODE_RANDOM,
            rngMode = choice.seedOption.rngMode,
        )
    }
}
