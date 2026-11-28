package com.example.game2048.app.persistence

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.example.game2048.app.engine.GameConfig
import com.example.game2048.app.engine.GameSession
import com.example.game2048.app.engine.UndoDepth
import game2048.SeededRandom
import game2048.GameController
import game2048.GameModifiers
import game2048.GameRules
import game2048.GameRunMetadata
import game2048.GameSavePayload
import java.util.UUID

/**
 * Saved runs in SharedPreferences:
 *  - `saved_games` holds the index: `run_ids` (every resumable run), `game_ids` (starred runs),
 *    `active_game_id`, `next_number`, plus `run_<id>.<field>` metadata per run.
 *  - `GameSave_<id>` holds one run's journal under `undo_log_v2`.
 *
 * The engine's [GameSavePayload] is stored as: the journal (zlib + Base64 via [JournalCodec]), the
 * run metadata in the `run_<id>` keys, and the live board as a comma list.
 *
 * Every read and write is wrapped, so a failing store never crashes the app. A run that cannot be
 * read is simply not offered for Continue or Load.
 */
class SaveStore(private val context: Context) {

    data class RunInfo(
        val id: String,
        val number: Long,
        val config: GameConfig,
        val score: Long,
        val state: Int,
        val moves: Int,
        val updatedAt: Long,
        val starred: Boolean,
    ) {
        val lost: Boolean get() = state == -1
    }

    private fun library(): SharedPreferences = context.getSharedPreferences(LIBRARY, Context.MODE_PRIVATE)

    private fun runPrefs(id: String): SharedPreferences =
        context.getSharedPreferences(RUN_PREFIX + id, Context.MODE_PRIVATE)

    fun listRuns(): List<RunInfo> = safe(emptyList()) {
        val lib = library()
        val starred = lib.getStringSet(KEY_GAME_IDS, emptySet()).orEmpty()
        lib.getStringSet(KEY_RUN_IDS, emptySet()).orEmpty().mapNotNull { id -> readInfo(id, starred) }
            .sortedByDescending { it.updatedAt }
    }

    fun activeRunId(): String? = safe(null) { library().getString(KEY_ACTIVE_ID, null) }

    fun bestScore(gameType: Int, columns: Int, rows: Int): Long =
        safe(0L) { library().getLong(bestKey(gameType, columns, rows), 0L) }

    /** Keeps [score] as the best for the mode and size of [config] when it is higher. */
    fun recordBest(config: GameConfig, score: Long) = safe(Unit) {
        val lib = library()
        val key = bestKey(config.gameType, config.columns, config.rows)
        if (score > lib.getLong(key, 0L)) lib.edit().putLong(key, score).apply()
    }

    /** Writes the run's journal and metadata. [number] is assigned on first save. */
    fun save(id: String?, session: GameSession, number: Long?): String? = safe(null) {
        val runId = id ?: UUID.randomUUID().toString()
        val lib = library()
        val existingNumber = if (id != null) lib.getLong("${runKey(id)}.number", 0L) else 0L
        val runNumber = number ?: existingNumber.takeIf { it > 0L } ?: lib.getLong(KEY_NEXT_NUMBER, 1L).also {
            lib.edit().putLong(KEY_NEXT_NUMBER, it + 1).apply()
        }
        val save = session.save()
        val meta = save.metadata
        val config = session.config
        runPrefs(runId).edit().putString(KEY_JOURNAL, JournalCodec.encode(save.journalPayload)).apply()

        val run = runKey(runId)
        val runIds = lib.getStringSet(KEY_RUN_IDS, emptySet()).orEmpty() + runId
        val editor = lib.edit()
            .putStringSet(KEY_RUN_IDS, runIds)
            .putString(KEY_ACTIVE_ID, runId)
            .putLong("$run.number", runNumber)
            .putInt("$run.game_type", config.gameType)
            .putInt("$run.columns", config.columns)
            .putInt("$run.rows", config.rows)
            .putInt("$run.undo_depth", config.undoDepth.engineValue)
            .putBoolean("$run.seeded", config.seeded)
            .putLong("$run.seed", config.seed)
            .putInt("$run.spawn_mode", config.spawnMode)
            .putInt("$run.rng_mode", config.rngMode)
            .putLong("$run.score", meta.score)
            .putInt("$run.state", meta.state)
            .putInt("$run.moves", session.cursor)
            .putLong("$run.updated", System.currentTimeMillis())
            .putInt("$run.placements", meta.placementCount)
            .putInt("$run.target", meta.target)
            .putInt("$run.stored_target", meta.storedTargetTile)
            .putLong("$run.high_score", meta.highScore)
            .putBoolean("$run.continued", meta.continuedPastWin)
            .putString("$run.board", save.board.joinToString(","))
        if (meta.modeState != null) editor.putString("$run.mode_state", meta.modeState) else editor.remove("$run.mode_state")
        editor.apply()
        recordBest(config, meta.score)
        runId
    }

    fun load(id: String): GameSession? = safe(null) {
        val lib = library()
        val info = readInfo(id, lib.getStringSet(KEY_GAME_IDS, emptySet()).orEmpty()) ?: return@safe null
        val stored = runPrefs(id).getString(KEY_JOURNAL, null) ?: return@safe null
        val save = storedPayload(id, info.config, JournalCodec.decode(stored))
        GameSession.restore(info.config, save) { recordBest(info.config, it) }
    }

    fun setStarred(id: String, starred: Boolean) = safe(Unit) {
        val lib = library()
        val ids = lib.getStringSet(KEY_GAME_IDS, emptySet()).orEmpty().toMutableSet()
        if (starred) ids += id else ids -= id
        lib.edit().putStringSet(KEY_GAME_IDS, ids).apply()
    }

    fun setActive(id: String) = safe(Unit) {
        library().edit().putString(KEY_ACTIVE_ID, id).apply()
    }

    fun delete(id: String) = safe(Unit) {
        val lib = library()
        val run = runKey(id)
        val runIds = lib.getStringSet(KEY_RUN_IDS, emptySet()).orEmpty() - id
        val ids = lib.getStringSet(KEY_GAME_IDS, emptySet()).orEmpty() - id
        val editor = lib.edit()
            .putStringSet(KEY_RUN_IDS, runIds)
            .putStringSet(KEY_GAME_IDS, ids)
        for (field in RUN_FIELDS) editor.remove("$run.$field")
        if (lib.getString(KEY_ACTIVE_ID, null) == id) editor.remove(KEY_ACTIVE_ID)
        editor.apply()
        runPrefs(id).edit().clear().apply()
    }

    /** Rebuilds the engine save from the `run_<id>` keys and the stored journal. */
    private fun storedPayload(id: String, config: GameConfig, journal: ByteArray): GameSavePayload {
        val lib = library()
        val run = runKey(id)
        return GameSavePayload(
            metadata = GameRunMetadata(
                modeId = GameSession.engineModeFor(config),
                game = config.gameType,
                modifiersEncoded = GameModifiers.defaults().encode(),
                seed = config.seed,
                seeded = config.seeded,
                spawnMode = config.spawnMode,
                rngMode = config.rngMode,
                storedTargetTile = lib.getInt("$run.stored_target", GameController.DEFAULT_STORED_TARGET),
                target = lib.getInt("$run.target", GameController.DEFAULT_STORED_TARGET),
                score = lib.getLong("$run.score", 0L),
                highScore = lib.getLong("$run.high_score", 0L),
                state = lib.getInt("$run.state", 0),
                continuedPastWin = lib.getBoolean("$run.continued", false),
                placementCount = lib.getInt("$run.placements", 0),
                modeState = lib.getString("$run.mode_state", null),
            ),
            board = lib.getString("$run.board", null)?.split(',')?.map { it.toInt() }
                ?: error("Saved board is missing"),
            journalPayload = journal,
        )
    }

    private fun readInfo(id: String, starred: Set<String>): RunInfo? {
        val lib = library()
        val run = runKey(id)
        if (!lib.contains("$run.game_type")) return null
        // Blackjack was removed from the app; its old runs are no longer listed or resumed.
        if (lib.getInt("$run.game_type", GameRules.GAME_2048) == GameRules.GAME_BLACKJACK) return null
        return try {
            val config = GameConfig(
                gameType = lib.getInt("$run.game_type", GameRules.GAME_2048),
                columns = lib.getInt("$run.columns", 4),
                rows = lib.getInt("$run.rows", 4),
                undoDepth = depthFor(lib.getInt("$run.undo_depth", 0)),
                seed = lib.getLong("$run.seed", 0L),
                seeded = lib.getBoolean("$run.seeded", false),
                spawnMode = lib.getInt("$run.spawn_mode", 0),
                rngMode = lib.getInt("$run.rng_mode", SeededRandom.RNG_STREAM),
            )
            RunInfo(
                id = id,
                number = lib.getLong("$run.number", 0L),
                config = config,
                score = lib.getLong("$run.score", 0L),
                state = lib.getInt("$run.state", 0),
                moves = lib.getInt("$run.moves", 0),
                updatedAt = lib.getLong("$run.updated", 0L),
                starred = id in starred,
            )
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    private fun depthFor(engineValue: Int): UndoDepth =
        UndoDepth.entries.firstOrNull { it.engineValue == engineValue } ?: UndoDepth.UNLIMITED

    private fun runKey(id: String) = "run_$id"

    private fun bestKey(gameType: Int, columns: Int, rows: Int) =
        "best_${gameType}_${columns}x$rows"

    private inline fun <T> safe(fallback: T, block: () -> T): T = try {
        block()
    } catch (e: Exception) {
        Log.w(TAG, "Save storage failed", e)
        fallback
    }

    private companion object {
        const val TAG = "SaveStore"
        const val LIBRARY = "saved_games"
        const val RUN_PREFIX = "GameSave_"
        const val KEY_RUN_IDS = "run_ids"
        const val KEY_GAME_IDS = "game_ids"
        const val KEY_ACTIVE_ID = "active_game_id"
        const val KEY_NEXT_NUMBER = "next_number"
        const val KEY_JOURNAL = "undo_log_v2"
        val RUN_FIELDS = listOf(
            "number", "game_type", "columns", "rows", "undo_depth", "seeded", "seed",
            "spawn_mode", "rng_mode", "score", "state", "moves", "updated",
            "placements", "target", "stored_target", "high_score", "continued", "board", "mode_state",
        )
    }
}
