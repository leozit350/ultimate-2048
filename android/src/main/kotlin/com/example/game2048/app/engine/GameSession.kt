package com.example.game2048.app.engine

import game2048.BoardDimensions
import game2048.GameController as EngineController
import game2048.GameConfig as EngineConfig
import game2048.GameModifiers
import game2048.GameRules
import game2048.GameSavePayload
import game2048.GameSnapshot
import game2048.MoveResult
import game2048.SeededRandom
import game2048.UndoJournal

/** Undo-depth choices exposed by the setup screen, mapped to the engine's depth encoding. */
enum class UndoDepth(val engineValue: Int, val label: String) {
    UNLIMITED(0, "Unlimited"),
    OFF(-1, "No undo"),
    ONE(1, "1 move"),
    FIVE(5, "5 moves"),
}

/** Everything the app needs to start or restore one run. Width is columns, height is rows. */
data class GameConfig(
    val gameType: Int,
    val columns: Int,
    val rows: Int,
    val undoDepth: UndoDepth,
    val seed: Long,
    val seeded: Boolean,
    val spawnMode: Int,
    /** [SeededRandom.RNG_STREAM] (one stream per run), [SeededRandom.RNG_BOARD] or [SeededRandom.RNG_FRESH]. */
    val rngMode: Int = SeededRandom.RNG_STREAM,
) {
    init {
        require(GameRules.isValidGame(gameType)) { "Unknown game type $gameType" }
        require(columns in 2..8 && rows in 2..8) { "Board must be 2-8 on each side" }
        require(spawnMode == SeededRandom.MODE_RANDOM || spawnMode == SeededRandom.MODE_FOUR_EVERY_FIFTH) {
            "Unknown spawn mode $spawnMode"
        }
        require(rngMode in SeededRandom.RNG_STREAM..SeededRandom.RNG_FRESH) { "Unknown seed option $rngMode" }
    }

    val cellCount: Int get() = columns * rows

    /** Legacy-compatible mode id (classic squares keep their single-digit ids). Not the engine's mode id. */
    val boardMode: Int get() = BoardDimensions.modeFor(columns, rows)
}

/**
 * The app's game session. A thin adapter over the shared engine's [EngineController], which owns
 * every move, spawn, undo record and journal append. This class only maps app actions onto
 * controller calls and exposes the controller's snapshot to the UI.
 *
 * The engine keeps undo depth in a process-wide setting, so every call first applies this
 * session's [GameConfig.undoDepth]. Only one session should be driven at a time.
 */
class GameSession private constructor(
    val config: GameConfig,
    private val controller: EngineController,
) {
    /** Current engine state. A copy: read it again after each action. */
    val snapshot: GameSnapshot get() = engine().snapshot()

    /** True when [undo] would succeed under the undo depth. */
    val canUndo: Boolean get() = engine().canUndo()

    /** Moves applied along the history (the engine's cursor). */
    val cursor: Int get() = engine().cursor()

    /** Recorded moves, including any retained future after an undo. */
    val historyLength: Int get() = engine().historyLength()

    val canRedo: Boolean get() = engine().canRedo()

    /** Applies one swipe. Direction: 0 = up, 1 = right, 2 = down, 3 = left ([game2048.SwipeDirection]). */
    fun move(direction: Int): MoveResult = engine().move(direction)

    /** Steps back one recorded move. False when there is nothing to undo. */
    fun undo(): Boolean = engine().undo()

    /** Moves the history cursor to [index] (0 = opening position). */
    fun moveTo(index: Int): Boolean = engine().moveTo(index)

    /** The player chose to keep playing after the target tile. No-op unless that choice is pending. */
    fun continueAfterWin(): Boolean {
        val controller = engine()
        if (!controller.snapshot().isAwaitingWinChoice) return false
        controller.continueAfterWin()
        return true
    }

    /** Activity start: restore the run from its own save, on every start. */
    fun restoreOnStart() = engine().restoreOnStart()

    /** Engine save: the journal payload (uncompressed), the live board and the run metadata. */
    fun save(): GameSavePayload = engine().save()

    /**
     * The engine itself, for the shared game screen ([game2048.GameScreenSession]), with this session's
     * undo depth applied. Only one session is driven at a time, so the depth stays in place.
     */
    val engineController: EngineController get() = engine()

    private fun engine(): EngineController {
        UndoJournal.setMaxUndoDepth(config.undoDepth.engineValue)
        return controller
    }

    companion object {
        /** Starts a new run. [storedHighScore] is the saved best for this mode and size. */
        fun start(
            config: GameConfig,
            storedHighScore: Long = 0L,
            onBestScore: (Long) -> Unit = {},
        ): GameSession {
            val session = GameSession(config, EngineController(persistHighScore = onBestScore))
            session.engine().newGame(config.toEngineConfig(storedHighScore))
            return session
        }

        /** Restores a run from an engine save. The save's metadata and journal fully determine play. */
        fun restore(
            config: GameConfig,
            save: GameSavePayload,
            onBestScore: (Long) -> Unit = {},
        ): GameSession {
            require(save.metadata.game == config.gameType) { "Save belongs to a different game type" }
            val session = GameSession(config, EngineController(persistHighScore = onBestScore))
            session.engine().load(save)
            return session
        }

        /**
         * The engine's mode id for [config]: columns first. The engine
         * then has `rows = columns` (screen width) and `columns = rows` (screen height).
         */
        fun engineModeFor(config: GameConfig): Int = BoardDimensions.modeFor(config.columns, config.rows)

        /**
         * Engine configuration for a new run. The app always supplies a seed (SecureRandom when the
         * player did not set one); [GameConfig.rngMode] decides how spawns use it.
         */
        private fun GameConfig.toEngineConfig(storedHighScore: Long) = EngineConfig(
            modeId = engineModeFor(this),
            game = gameType,
            modifiers = GameModifiers.defaults(),
            seed = seed,
            seeded = seeded,
            spawnMode = spawnMode,
            rngMode = rngMode,
            storedTargetTile = EngineController.DEFAULT_STORED_TARGET,
            storedHighScore = storedHighScore,
        )
    }
}
