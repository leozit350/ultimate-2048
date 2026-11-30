package game2048

import kotlin.math.max

/**
 * The move/spawn/score/undo orchestration of a game, with the undo journal folded in.
 *
 * Deliberate rule details are marked `QUIRK`.
 *
 * ## Coordinates
 * The engine row is the screen column and the engine column is the screen row:
 * `index = row * columns + column`. Direction indices: 0 = (0,-1) up on screen, 1 = (1,0) right,
 * 2 = (0,1) down, 3 = (-1,0) left.
 *
 * ## Global state
 * The engines [GameRules], [SeededRandom], [BlackjackDeck] and [UndoJournal] keep static state.
 * [newGame] configures them; two controllers must not run at once.
 *
 * ## Platform responsibilities
 * Persistence of the high score is requested through [persistHighScore]. Journal payload storage,
 * the saved-game pause hooks, animations, ads, and preference lookups stay in the platform layer.
 */
class GameController(
    private val persistHighScore: (Long) -> Unit = {},
) {
    companion object {
        /** Field `e` values. `STATE_GAME_OVER` is `e == -1`. */
        const val STATE_GAME_OVER = -1
        const val STATE_PLAYING = 0

        /** Stored target value meaning "the player already continued past the win". */
        const val CONTINUE_SENTINEL_TARGET = -2048

        /** Mode id of the 3x3 classic board. */
        const val MODE_3X3 = 3

        /** Target used for the 3x3 board regardless of the stored value. */
        const val TARGET_3X3 = 1024

        /** Target used when no stored value is supplied. */
        const val DEFAULT_STORED_TARGET = 2048

        /** `2^30`, the target once the player continued. */
        const val CONTINUED_TARGET = 1 shl 30

        /** Initial target before any game resolved one. */
        private const val INITIAL_TARGET = 16

        private val VECTOR_ROW = intArrayOf(0, 1, 0, -1)
        private val VECTOR_COL = intArrayOf(-1, 0, 1, 0)

        /** Board dimensions for a mode id. */
        fun dimensionsForMode(modeId: Int): Pair<Int, Int> {
            var rows = 4
            var columns = 4
            when (modeId) {
                3 -> { rows = 3; columns = 3 }
                4 -> { rows = 4; columns = 4 }
                5 -> { rows = 5; columns = 5 }
                6 -> { rows = 6; columns = 6 }
                8 -> { rows = 8; columns = 8 }
            }
            if (BoardDimensions.isCustomMode(modeId)) {
                rows = BoardDimensions.columnsForMode(modeId)
                columns = BoardDimensions.rowsForMode(modeId)
            }
            return rows to columns
        }
    }

    private var modeId = 4
    private var rows = 0
    private var columns = 0
    private var game = GameRules.GAME_2048
    private var modifiers: GameModifiers = GameModifiers.defaults()
    private var target = INITIAL_TARGET // kept across games
    private var started = false

    // Session parameters kept so that save() can record them.
    private var seed = 0L
    private var seeded = true
    private var spawnMode = SeededRandom.MODE_RANDOM
    private var rngMode = SeededRandom.RNG_STREAM
    private var storedTargetTile = DEFAULT_STORED_TARGET

    // The engines (SeededRandom, BlackjackDeck, Threes bag) are process-wide singletons. Each
    // public operation re-syncs them from this controller's own placement count and mode state
    // on entry and records them again on exit, so several sessions can run in one process.
    private var enginePlacements = 0
    private var engineModeState: String? = null

    private var board = IntArray(0) // d.a, flattened
    private var previous = IntArray(0) // the pre-move snapshot
    private var mergedThisMove = BooleanArray(0) // Tile.d != null: merged during this move

    private var score = 0L
    private var highScore = 0L
    private var state = STATE_PLAYING
    private var continuedPastWin = false

    private var snapshotState = 0
    private var snapshotScore = 0L

    private var journal: UndoJournal? = null
    private var journalPending = false
    private var pendingDirection = -1
    private var pendingState = 0
    private var pendingScore = 0L

    // Per-move trace for MoveResult.
    private var traceReachedTarget = false
    private var traceMotionsReplaced = false
    private var traceEndGame = false
    private var traceSpawns = ArrayList<SpawnedTile>()
    private var traceMotions = ArrayList<TileMotion>()

    // ---------------------------------------------------------------------------------------
    // Public API
    // ---------------------------------------------------------------------------------------

    /**
     * Starts a new game. Also configures [GameRules], [GameModifiers] and
     * [SeededRandom] from [config].
     *
     * RNG draw sequence for a new game: configure and reset, the opening deal, then the game-screen
     * start rewinds the stream. The Threes shuffle and opening draws advance the stream, then the
     * post-opening rewind moves it to `2 * openingTileCount` draws. The first move's journal snapshot
     * starts from there.
     */
    fun newGame(config: GameConfig) {
        start(config, rewindAfterOpening = true)
    }

    /**
     * The new-game button (or "Yes" on the restart prompt) on the running game. Same mode, options
     * and seed (`SeededRandom.reset()` replays the stream from the seed), the high score kept.
     * Unlike [newGame], no screen start follows, so the random stream is not rewound after the
     * opening deal. Returns the opening tiles as (row, column) cells, each of which gets a spawn
     * animation record.
     */
    fun restart(): List<SpawnedTile> {
        check(started) { "newGame has not been called" }
        start(
            GameConfig(
                modeId = modeId,
                game = game,
                modifiers = modifiers,
                seed = seed,
                seeded = seeded,
                spawnMode = spawnMode,
                rngMode = rngMode,
                storedTargetTile = storedTargetTile,
                storedHighScore = highScore,
            ),
            rewindAfterOpening = false,
        )
        val tiles = ArrayList<SpawnedTile>()
        for (index in board.indices) if (board[index] != 0) tiles += SpawnedTile(index / columns, index % columns, board[index])
        return tiles
    }

    /** Moves the undo button can take back (`UndoJournal.availableUndoCount()`). */
    fun availableUndoCount(): Int = journal?.takeIf { it.isInitialized() }?.availableUndoCount() ?: 0

    private fun start(config: GameConfig, rewindAfterOpening: Boolean) {
        val (r, c) = dimensionsForMode(config.modeId)
        modeId = config.modeId
        rows = r
        columns = c
        game = config.game
        // Elements tiles are not plain numbers, so special cells and spawn modifiers do not apply.
        modifiers = if (game == GameRules.GAME_ELEMENTS) GameModifiers.defaults() else config.modifiers
        seed = config.seed
        seeded = config.seeded
        spawnMode = config.spawnMode
        rngMode = config.rngMode
        storedTargetTile = config.storedTargetTile
        activate()
        SeededRandom.configure(config.seeded, config.seed, config.spawnMode, columns, rows, game, config.rngMode)

        val cells = rows * columns
        if (started) {
            // A board exists: drop the history and start from an empty board.
            clearHistory()
            snapshotPreMove()
            journalPreMove() // no-op: clearHistory() left no move pending
            board = IntArray(cells)
        } else {
            // First game: board and snapshot start empty.
            board = IntArray(cells)
            previous = IntArray(cells)
            journal = UndoJournal(rows, columns)
            started = true
        }
        mergedThisMove = BooleanArray(cells)

        // Load the stored high score, then keep the finished score if it is higher.
        highScore = config.storedHighScore
        if (score >= highScore) {
            highScore = score
            persistHighScore(score)
        }
        score = 0L
        state = STATE_PLAYING
        resolveTarget(config.storedTargetTile) // may call continueAfterWin()
        SeededRandom.reset()
        openingSpawns()
        // Game-screen start: with no undo journal yet (the first move has not initialized it), the
        // stream is rewound to the opening tile count. The rewind resets the RNG to 2 * placements
        // draws, which drops the bag shuffle's 11 draws; the first journal snapshot records this
        // position.
        if (rewindAfterOpening) SeededRandom.rewindToPlacements(GameRules.openingTileCount(game, rows, columns))
        recordEngineState()
    }

    /**
     * Applies one swipe. A blocked or no-op move leaves the state unchanged (apart from scratch
     * fields).
     */
    fun move(direction: Int): MoveResult {
        require(direction in 0..3) { "direction must be 0..3" }
        check(started) { "newGame has not been called" }
        syncEngineIn()
        try {
            return moveInternal(direction)
        } finally {
            recordEngineState()
        }
    }

    private fun moveInternal(direction: Int): MoveResult {
        if (!canMove()) return MoveResult(moved = false, scoreGained = 0L, spawnedTiles = emptyList(),
            reachedTarget = false, gameOver = false, highScorePersistRequested = false)

        val scoreBefore = score
        traceReachedTarget = false
        traceMotionsReplaced = false
        traceEndGame = false
        traceSpawns = ArrayList()
        traceMotions = ArrayList()

        snapshotPreMove()
        clearMergeFlags()
        // Threes live play accumulates merge gains inside slideAndMerge (mergeScoreGain). The
        // board-sum score is applied only on restore, see load().
        var changed = slideAndMerge(direction)

        // QUIRK: the Blackjack check only ORs into the changed flag, after the classic loop has
        // already run with the Blackjack merge rules.
        if (game == GameRules.GAME_BLACKJACK &&
            GameRules.blackjackMoveChanges(previous, rows, columns, direction)
        ) {
            changed = true
        }

        var gameOver = false
        if (changed) {
            beginUndoMove(direction)
            journalPreMove()
            SeededRandom.setSpawnDirection(direction)
            val controller = GridControllerState(score = score, highScore = highScore)
            val outcome = GameRules.resolveGridEffects(
                board, previous, rows, columns, game, modifiers, direction, controller,
            )
            board = outcome.board.copyOf()
            // Blackjack with merges replaces the classic loop's motions (animateResolvedMove clears
            // them first). Otherwise the loop's motions stay.
            outcome.motions?.let {
                traceMotions = ArrayList(it)
                traceMotionsReplaced = true
            }
            score = controller.score
            highScore = controller.highScore

            SeededRandom.beginSpawnBatch(board)
            // Spawn count: one unconditional spawn, then one per additional spawn.
            val additional = SeededRandom.additionalSpawnCount()
            spawnOne()
            var remaining = additional
            while (remaining > 0) {
                spawnOne()
                remaining--
            }
            SeededRandom.finishSpawnBatch()

            // No placement or merge left and no win choice pending: game over.
            if (!hasPlacementOrMerge() && !isAwaitingWinChoice()) {
                state = STATE_GAME_OVER
                gameOver = true
                endGame()
            }
        }
        commitUndoMove() // always called; a no-op when unchanged

        return MoveResult(
            moved = changed,
            scoreGained = score - scoreBefore,
            spawnedTiles = traceSpawns.toList(),
            reachedTarget = traceReachedTarget,
            gameOver = gameOver,
            highScorePersistRequested = traceEndGame,
            // The loop's records exist for a blocked move too (they are added before the changed test).
            motions = traceMotions.toList(),
            motionsReplaced = changed && traceMotionsReplaced,
        )
    }

    /**
     * Moves the history cursor to [index] (0 = the opening position). Backward moves rewind the
     * board, score, state and RNG; forward moves redo along the retained future
     * (`UndoJournal.moveTo`). Returns false when [index] is outside the range the journal allows.
     */
    fun moveTo(index: Int): Boolean {
        syncEngineIn()
        try {
            val history = journal ?: return false
            if (!history.isInitialized()) return false
            if (index < history.minimumUndoIndex() || index > history.totalSize()) return false
            val restored = history.moveTo(index)
            SeededRandom.rewindToPlacements(history.spawnCountAtCursor(), restored.board)
            SeededRandom.restoreModeState(restored.threesState)
            board = restored.board.copyOf()
            score = restored.score
            state = restored.state
            return true
        } finally {
            recordEngineState()
        }
    }

    /** Current history cursor (number of moves applied from the journal's start). */
    fun cursor(): Int = journal?.takeIf { it.isInitialized() }?.cursor() ?: 0

    /** Number of moves recorded, including any retained future after an undo. */
    fun historyLength(): Int = journal?.takeIf { it.isInitialized() }?.totalSize() ?: 0

    /** Whether [moveTo] with a larger index would succeed (a retained future exists). */
    fun canRedo(): Boolean = cursor() < historyLength()

    /**
     * Captures everything needed to resume this session later: the raw journal payload (empty
     * when no move has been journaled yet), the live board, and the run metadata. The payload is
     * uncompressed; the platform applies its own Deflate/Base64 wrapper, as for [UndoJournal].
     * Call only between moves (the API is synchronous, so this is always the case).
     */
    fun save(): GameSavePayload {
        check(started) { "newGame has not been called" }
        val history = journal
        val payload = if (history != null && history.isInitialized()) history.toPayload() else ByteArray(0)
        return GameSavePayload(
            metadata = GameRunMetadata(
                modeId = modeId,
                game = game,
                modifiersEncoded = modifiers.encode(),
                seed = seed,
                seeded = seeded,
                spawnMode = spawnMode,
                rngMode = rngMode,
                storedTargetTile = storedTargetTile,
                target = target,
                score = score,
                highScore = highScore,
                state = state,
                continuedPastWin = continuedPastWin,
                placementCount = enginePlacements,
                modeState = engineModeState,
            ),
            board = board.toList(),
            journalPayload = payload,
        )
    }

    /**
     * Restores a session saved by [save], replacing this controller's state. A game resumed this
     * way plays exactly like the uninterrupted run: the RNG is rebuilt from the seed and placement count,
     * and the Blackjack/Threes card state is restored from the saved mode state.
     */
    fun load(save: GameSavePayload) {
        val m = save.metadata
        val (r, c) = dimensionsForMode(m.modeId)
        modeId = m.modeId
        rows = r
        columns = c
        game = m.game
        modifiers = GameModifiers.decode(m.modifiersEncoded)
        seed = m.seed
        seeded = m.seeded
        spawnMode = m.spawnMode
        rngMode = m.rngMode
        storedTargetTile = m.storedTargetTile
        activate()
        SeededRandom.configure(m.seeded, m.seed, m.spawnMode, columns, rows, game, m.rngMode)

        val cells = rows * columns
        require(save.board.size == cells) { "save board does not match mode $modeId" }
        journal = if (save.journalPayload.isEmpty()) {
            UndoJournal(rows, columns)
        } else {
            UndoJournal.fromPayload(save.journalPayload, rows, columns, m.storedTargetTile)
        }
        journalPending = false
        board = save.board.toIntArray()
        previous = IntArray(cells)
        mergedThisMove = BooleanArray(cells)
        target = m.target
        score = m.score
        if (game == GameRules.GAME_THREES) {
            // Restore recalculation: the score becomes the sum of scoreValue over the restored
            // board, and the saved score is ignored. The high score is not raised here.
            score = GameRules.threesBoardScore(board)
        }
        highScore = m.highScore
        state = m.state
        continuedPastWin = m.continuedPastWin
        // Rewind by placements, then restore the mode state.
        SeededRandom.rewindToPlacements(m.placementCount, board)
        SeededRandom.restoreModeState(m.modeState)
        started = true
        recordEngineState()
    }

    /**
     * Game-screen start: the live run is restored from its own save. The random stream is rewound to
     * the placement count and Threes recalculates its score from the board, exactly as after a
     * relaunch. This happens every time the game screen starts, including a return from the
     * background.
     */
    fun restoreOnStart() {
        check(started) { "newGame has not been called" }
        load(save())
    }

    /** Whether [undo] would succeed. */
    fun canUndo(): Boolean = journal?.canUndo() ?: false

    /**
     * Reverts to the position before the last accepted move. Returns false when there is nothing to
     * undo.
     */
    fun undo(): Boolean {
        syncEngineIn()
        try {
            val history = journal ?: return false
            if (!history.canUndo()) return false
            val restored = history.undo() ?: return false
            SeededRandom.rewindToPlacements(history.spawnCountAtCursor(), restored.board)
            SeededRandom.restoreModeState(restored.threesState)
            board = restored.board.copyOf()
            score = restored.score
            state = restored.state
            return true
        } finally {
            recordEngineState()
        }
    }

    /**
     * Player chose to keep playing after reaching the target. Sets state 2 and
     * the continued flag. After this the target becomes [CONTINUED_TARGET] (see [victoryTarget]).
     */
    fun continueAfterWin() {
        state = 2
        continuedPastWin = true
    }

    /** Immutable view of the current state. */
    fun snapshot(): GameSnapshot = GameSnapshot(
        rows = rows,
        columns = columns,
        board = board.copyOf(),
        score = score,
        highScore = highScore,
        state = state,
        target = target,
        continuedPastWin = continuedPastWin,
        canUndo = canUndo(),
        canMove = started && canMove(),
        isGameOver = isGameOver(),
        isAwaitingWinChoice = isAwaitingWinChoice(),
    )

    /**
     * Test hook: replaces the board and score without touching the journal. Internal, so the
     * public surface is unchanged. Used by the scripted-game tests.
     */
    internal fun loadBoardForTest(boardValues: IntArray, scoreValue: Long = score, stateValue: Int = state) {
        check(started)
        require(boardValues.size == rows * columns)
        board = boardValues.copyOf()
        score = scoreValue
        state = stateValue
    }

    // ---------------------------------------------------------------------------------------
    // State predicates
    // ---------------------------------------------------------------------------------------

    /** True while the win target is still the stored target. */
    private fun isTargetActive(): Boolean = state != 2 && state != 3

    /** Game over (e == -1). */
    private fun isGameOver(): Boolean = state == STATE_GAME_OVER

    /** An odd, positive state (win reached, choice pending). */
    private fun isAwaitingWinChoice(): Boolean = state > 0 && state % 2 == 1

    /** Moves are accepted only when not waiting on the win choice and not over. */
    private fun canMove(): Boolean = !isAwaitingWinChoice() && !isGameOver()

    // ---------------------------------------------------------------------------------------
    // Target and high score
    // ---------------------------------------------------------------------------------------

    /** A positive game-specific override wins; otherwise target or the continued value. */
    private fun victoryTarget(): Int {
        val override = GameRules.targetTileOverride()
        if (override > 0) return override
        return if (isTargetActive()) target else CONTINUED_TARGET
    }

    /** Sets the static target from the stored value, or continues on the sentinel. */
    private fun resolveTarget(storedTarget: Int) {
        if (storedTarget == CONTINUE_SENTINEL_TARGET) {
            continueAfterWin()
        } else {
            target = if (modeId == MODE_3X3) TARGET_3X3 else storedTarget
        }
    }

    /**
     * Persists the score when it is at least the high score.
     * The persisted value is the platform's job; [persistHighScore] is that hook.
     */
    private fun endGame() {
        if (score >= highScore) {
            highScore = score
            persistHighScore(score)
        }
        traceEndGame = true
    }

    // ---------------------------------------------------------------------------------------
    // Spawns
    // ---------------------------------------------------------------------------------------

    /** The opening deal, `GameRules.openingTileCount` spawns. */
    private fun openingSpawns() {
        var count = GameRules.openingTileCount(game, rows, columns)
        while (count > 0) {
            spawnOne()
            count--
        }
    }

    /**
     * One spawn attempt.
     *
     * Order matters: shouldSpawn, the Threes state gate, empty-cell check,
     * value draw, cell draw, placement, journal record, afterTileSpawned, then score.
     */
    private fun spawnOne() {
        if (!SeededRandom.shouldSpawn()) return
        // QUIRK: Threes never spawns once state > 0 (e.g. after the win or continue). It also
        // drops the journal history here.
        if (game == GameRules.GAME_THREES && state > 0) {
            clearHistory()
            return
        }
        if (!hasEmptyCell()) return

        val beforeGrid = toGrid(board)
        val value = SeededRandom.nextTileValue(beforeGrid)
        val empties = ArrayList<Int>()
        for (index in board.indices) if (board[index] == 0) empties.add(index)
        val cell = SeededRandom.chooseSpawnCell(
            emptyCells = empties,
            current = beforeGrid,
            previous = toGrid(previous),
            rows = rows,
            columns = columns,
            rowOf = { it / columns },
            columnOf = { it % columns },
        ) ?: return
        board[cell] = value
        recordSpawn(cell, value)
        SeededRandom.afterTileSpawned(toGrid(board), rows, columns)
        // QUIRK: spawns add openingTileScore(value) to the score. This is non-zero only for the
        // Threes opening deal. The high score is NOT raised here.
        score += GameRules.openingTileScore(value)
        traceSpawns.add(SpawnedTile(cell / columns, cell % columns, value))
    }

    // ---------------------------------------------------------------------------------------
    // Movement
    // ---------------------------------------------------------------------------------------

    /** Clears the per-move merge markers (Tile.d) for the current board. */
    private fun clearMergeFlags() {
        mergedThisMove.fill(false)
    }

    /** Snapshot the pre-move board, state and score. */
    private fun snapshotPreMove() {
        previous = board.copyOf()
        snapshotState = state
        snapshotScore = score
    }

    /**
     * The merge loop: every tile in move order slides, merges or stays.
     * Returns true when a tile moved or merged.
     */
    private fun slideAndMerge(direction: Int): Boolean {
        val dRow = VECTOR_ROW[direction]
        val dCol = VECTOR_COL[direction]
        // Row order, reversed when the vector's row component is +1.
        val rowOrder = if (dRow == 1) (rows - 1 downTo 0) else (0 until rows)
        // Column order, reversed when the vector's column component is +1.
        val colOrder = if (dCol == 1) (columns - 1 downTo 0) else (0 until columns)
        var changed = false

        for (row in rowOrder) {
            for (column in colOrder) {
                val origin = row * columns + column
                val tile = board[origin]
                if (tile == 0) continue
                if (isFixedBlocker(tile)) {
                    // A fixed blocker is a wall: it never moves, and tiles stop next to it (it is
                    // not empty and merges with nothing). The zero-length slide keeps it drawn.
                    traceMotions.add(TileMotion(origin, origin, merged = false, tileValue = tile))
                    continue
                }

                val ends = slideEndpoints(row, column, dRow, dCol)
                val destIndex = ends[0] * columns + ends[1]
                val beyondInBounds = inBounds(ends[2], ends[3])
                val beyond = if (beyondInBounds) ends[2] * columns + ends[3] else -1
                val blocker = if (beyond >= 0) board[beyond] else 0

                if (beyond >= 0 && blocker != 0 && !mergedThisMove[beyond] &&
                    GameRules.canMerge(game, modifiers, tile, blocker)
                ) {
                    // Merge into the blocker's cell.
                    val merged = GameRules.mergeResult(game, modifiers, tile, blocker)
                    if (merged == GameRules.DELETED) {
                        // Negative Positive: equal opposites delete each other. The cell is left empty
                        // and unmarked, so later tiles in this line slide into it and may merge past it.
                        board[beyond] = 0
                        board[origin] = 0
                        mergedThisMove[beyond] = false
                        traceMotions.add(
                            TileMotion(origin, beyond, merged = false, deletedValue = tile, deletedPartner = blocker),
                        )
                        score += GameRules.deletionScoreGain(game, blocker)
                        highScore = max(score, highScore)
                        changed = true
                        continue
                    }
                    board[beyond] = merged
                    mergedThisMove[beyond] = true
                    board[origin] = 0
                    traceMotions.add(TileMotion(origin, beyond, merged = true, tileValue = tile))
                    // QUIRK: the merge score uses the NEW tile value, not the moving tile's value.
                    // Threes uses the same accumulated merge gain in live play.
                    score += GameRules.mergeScoreGain(game, merged)
                    highScore = max(score, highScore)
                    if (GameRules.victoryValue(game, merged) >= victoryTarget() && !isAwaitingWinChoice()) {
                        state += 1
                        traceReachedTarget = true
                        endGame()
                    }
                    changed = true
                } else {
                    // Elements: sliding into a tile this tile beats converts it to this tile's element.
                    // The defender keeps its value and is locked for the rest of the move; the attacker
                    // stops next to it. The defender's cell gets a merge grow, so it pops into its new
                    // colour after the slide.
                    val converted = if (beyond >= 0 && blocker != 0 && !mergedThisMove[beyond]) {
                        GameRules.conversionResult(game, tile, blocker)
                    } else {
                        0
                    }
                    if (converted != 0) {
                        board[beyond] = converted
                        mergedThisMove[beyond] = true
                        traceMotions.add(TileMotion(beyond, beyond, merged = true, tileValue = blocker))
                        changed = true
                    }
                    // Slide without merge. A slide record is added for every visited tile, before
                    // the changed test, so a tile that stays put gets a
                    // zero-length slide. It is drawn at its own cell and, as a started record, hides the
                    // static tile there: a stationary merge partner stays visible during the slide.
                    traceMotions.add(TileMotion(origin, destIndex, merged = false, tileValue = tile))
                    if (destIndex != origin) {
                        board[origin] = 0
                        board[destIndex] = tile
                        changed = true
                    }
                }
            }
        }
        return changed
    }

    /**
     * Returns [destRow, destCol, beyondRow, beyondCol].
     *
     * Classic: slide while the next cell is in bounds and empty. Single-cell (Threes): step one
     * cell when the next cell is empty, otherwise stay and report the next cell as the blocker.
     */
    private fun slideEndpoints(row: Int, column: Int, dRow: Int, dCol: Int): IntArray {
        if (GameRules.singleCellMovement()) {
            val stepRow = row + dRow
            val stepCol = column + dCol
            if (inBounds(stepRow, stepCol) && board[stepRow * columns + stepCol] == 0) {
                // QUIRK: beyond is the sentinel (-1, -1) after a plain step.
                return intArrayOf(stepRow, stepCol, -1, -1)
            }
            return intArrayOf(row, column, stepRow, stepCol)
        }
        var r = row
        var c = column
        while (true) {
            val nr = r + dRow
            val nc = c + dCol
            if (!(inBounds(nr, nc) && board[nr * columns + nc] == 0)) {
                return intArrayOf(r, c, nr, nc)
            }
            r = nr
            c = nc
        }
    }

    private fun inBounds(row: Int, column: Int): Boolean =
        row >= 0 && row < rows && column >= 0 && column < columns

    // ---------------------------------------------------------------------------------------
    // Board queries
    // ---------------------------------------------------------------------------------------

    private fun isFixedBlocker(tile: Int): Boolean = GameRules.isFixedBlocker(modifiers, tile)

    /** At least one empty cell. */
    private fun hasEmptyCell(): Boolean = board.any { it == 0 }

    /**
     * A placement or merge is still possible (empty cell, or [hasMergeAvailable]).
     */
    private fun hasPlacementOrMerge(): Boolean {
        // Fixed blockers can wall off empty cells, so an empty cell no longer means a move exists:
        // ask whether any direction changes the board.
        if (GameRules.hasFixedBlockers(modifiers)) {
            return GameRules.hasLegalMoveWithFixedBlockers(board, rows, columns, game, modifiers)
        }
        return hasEmptyCell() || hasMergeAvailable()
    }

    /**
     * Any adjacent pair (neighbor, tile) that [GameRules.canMerge] accepts counts, and in Elements any
     * pair of equal value ([GameRules.elementsMergeReachable]). A conversion that can never lead to
     * a merge does not keep the game going.
     * Blackjack falls back to its own legal-move check.
     */
    private fun hasMergeAvailable(): Boolean {
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                val tile = board[row * columns + column]
                if (tile == 0) continue
                for (dir in 0 until 4) {
                    val nr = row + VECTOR_ROW[dir]
                    val nc = column + VECTOR_COL[dir]
                    if (!inBounds(nr, nc)) continue
                    val neighbor = board[nr * columns + nc]
                    if (neighbor != 0 && GameRules.canMerge(game, modifiers, neighbor, tile)) return true
                    if (neighbor != 0 && GameRules.elementsMergeReachable(game, tile, neighbor)) return true
                }
            }
        }
        if (game == GameRules.GAME_BLACKJACK) {
            return GameRules.hasBlackjackLegalMove(board, rows, columns)
        }
        return false
    }

    // ---------------------------------------------------------------------------------------
    // Undo journal recording
    // ---------------------------------------------------------------------------------------

    /** Starts a pending journal move. */
    private fun beginUndoMove(direction: Int) {
        val history = journal ?: return
        pendingDirection = direction
        journalPending = true
        history.clearPendingSpawns()
    }

    /** Records the pre-move snapshot as the journal seed. */
    private fun journalPreMove() {
        val history = journal ?: return
        if (!journalPending) return
        history.initializeIfNeeded(previous, snapshotState, snapshotScore)
        pendingState = snapshotState
        pendingScore = snapshotScore
    }

    /** Records a spawn, only while a move is pending. */
    private fun recordSpawn(cell: Int, value: Int) {
        if (!journalPending) return
        journal?.recordPendingSpawn(cell, value)
    }

    /** Commits the pending move to the journal. */
    private fun commitUndoMove() {
        val history = journal ?: return
        if (!journalPending) return
        history.appendPendingSpawns(pendingDirection, pendingState, pendingScore, state, score)
        journalPending = false
    }

    /** A fresh, uninitialized journal and no pending move. */
    private fun clearHistory() {
        journal = UndoJournal(rows, columns)
        journalPending = false
    }

    // ---------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------

    /** Re-applies the static engine configuration for this controller's game. */
    private fun activate() {
        GameRules.configure(game)
        GameRules.configureModifiers(modifiers)
    }

    /**
     * Puts the shared engines into this controller's state: configuration, RNG at the saved
     * placement count, and the Threes/Blackjack card state. Called on entry to every operation.
     */
    private fun syncEngineIn() {
        activate()
        SeededRandom.configure(seeded, seed, spawnMode, columns, rows, game, rngMode)
        SeededRandom.rewindToPlacements(enginePlacements, board)
        SeededRandom.restoreModeState(engineModeState)
    }

    /** Captures the shared engines' placement count and mode state for this controller. */
    private fun recordEngineState() {
        enginePlacements = SeededRandom.spawnOrdinal().toInt()
        engineModeState = SeededRandom.snapshotModeState()
    }

    private fun toGrid(flat: IntArray): Array<IntArray> =
        Array(rows) { r -> IntArray(columns) { c -> flat[r * columns + c] } }
}

/**
 * Starting parameters for [GameController.newGame].
 *
 * The engine never reads entropy. For unseeded play the platform draws a random [seed] and
 * passes `seeded = false`. The seed is still stored in the save, so the game stays replayable.
 */
class GameConfig(
    /** Board mode id. */
    val modeId: Int,
    val game: Int = GameRules.GAME_2048,
    val modifiers: GameModifiers = GameModifiers.defaults(),
    /** RNG seed supplied by the platform. */
    val seed: Long,
    /** False for unseeded play (platform-chosen seed). Passed to [SeededRandom.configure]. */
    val seeded: Boolean = true,
    val spawnMode: Int = SeededRandom.MODE_RANDOM,
    /** [SeededRandom.RNG_STREAM], [SeededRandom.RNG_BOARD] or [SeededRandom.RNG_FRESH]. */
    val rngMode: Int = SeededRandom.RNG_STREAM,
    /** Value of the stored target; [GameController.CONTINUE_SENTINEL_TARGET] means continued. */
    val storedTargetTile: Int = GameController.DEFAULT_STORED_TARGET,
    /** High score loaded by the platform for this mode. */
    val storedHighScore: Long = 0L,
)

/** A tile placed by a spawn during a move. */
class SpawnedTile(val row: Int, val column: Int, val value: Int)

/** Outcome of [GameController.move]. */
class MoveResult(
    /** True when the board changed. Only then do spawns and undo records happen. */
    val moved: Boolean,
    /** Score change over the whole move, including spawn score and effects. */
    val scoreGained: Long,
    val spawnedTiles: List<SpawnedTile>,
    /** A win transition happened during this move. */
    val reachedTarget: Boolean,
    /** The game ended during this move. */
    val gameOver: Boolean,
    /** The high-score persistence hook ran. The platform should save the score. */
    val highScorePersistRequested: Boolean,
    /**
     * Tile motions of this move in loop order, for animation. Each entry is a slide from
     * [TileMotion.sourceCell] to [TileMotion.destinationCell]; [TileMotion.merged] marks a merge into
     * the destination (the slide, then the merge grow, see [BoardAnimator]). In the loop,
     * every visited tile has an entry: a tile that stays put has source equal to destination, and a
     * blocked move lists every tile that way. Empty only when the move was rejected (win prompt or
     * game over).
     */
    val motions: List<TileMotion> = emptyList(),
    /**
     * The motions came from `GameRules.animateResolvedMove` (Blackjack with merges), which clears the
     * animation records after the classic loop. A win keep-alive added inside the loop is then gone.
     */
    val motionsReplaced: Boolean = false,
)

/** Read-only view of a controller state. */
class GameSnapshot(
    val rows: Int,
    val columns: Int,
    val board: IntArray,
    val score: Long,
    val highScore: Long,
    val state: Int,
    val target: Int,
    val continuedPastWin: Boolean,
    val canUndo: Boolean,
    val canMove: Boolean,
    val isGameOver: Boolean,
    val isAwaitingWinChoice: Boolean,
) {
    fun tileAt(row: Int, column: Int): Int = board[row * columns + column]
}

/**
 * Run metadata stored next to the journal. Plain values only, so it can be serialized by any
 * platform. [placementCount] is the live SeededRandom placement count (the spawn ordinal) and
 * [modeState] the Threes/Blackjack card state. Together with [seed] they rebuild the RNG exactly.
 */
data class GameRunMetadata(
    val modeId: Int,
    val game: Int,
    val modifiersEncoded: String,
    val seed: Long,
    val seeded: Boolean,
    val spawnMode: Int,
    val storedTargetTile: Int,
    val target: Int,
    val score: Long,
    val highScore: Long,
    val state: Int,
    val continuedPastWin: Boolean,
    val placementCount: Int,
    val modeState: String?,
    /** [SeededRandom.RNG_STREAM] for saves made before the seed options existed. */
    val rngMode: Int = SeededRandom.RNG_STREAM,
)

/**
 * Complete save of a session: [metadata], the live [board] (row-major), and the raw uncompressed
 * [journalPayload] (empty when no move has been journaled yet). [journalPayload] is a ByteArray,
 * so compare its contents with `contentEquals` rather than `==`.
 */
data class GameSavePayload(
    val metadata: GameRunMetadata,
    val board: List<Int>,
    val journalPayload: ByteArray,
)
