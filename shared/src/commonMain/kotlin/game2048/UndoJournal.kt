package game2048

/**
 * The undo journal: every move of a run, for undo, redo and save files.
 *
 * Branch truncation on append, rewind depth
 * (-1 disabled, 0 unlimited, positive N = N moves), two in-memory LRU chunks of up to
 * [CHUNK_SIZE] packed states, sparse anchors every [CHUNK_SIZE] moves, and cache-miss replay of
 * at most 63 events from the nearest anchor.
 *
 * ## Compression and Base64 are NOT part of this class
 * commonMain has no compression library, so:
 *  - [toPayload] returns the RAW, uncompressed v8 payload.
 *  - [fromPayload] parses a RAW, uncompressed payload.
 * The platform applies zlib Deflate around these bytes, and Base64 if the stored form requires it.
 *
 * Format errors raise [UndoJournalIOException]. Anchors are a `LinkedHashMap` with explicit
 * ascending-key sorting, and the chunk cache is a hand-written LRU list.
 *
 * Depends on GameRules, GameModifiers, BlackjackRules (MoveResult, move, hasLegalMove, powerTile)
 * and SeededRandom.snapshotModeState.
 */
class UndoJournal private constructor(
    private val rows: Int,
    private val cols: Int,
    private var migrationTarget: Int,
) {
    companion object {
        private const val MAGIC = 0x554e444f // "UNDO"
        private const val VERSION = 8
        private const val MODIFIER_CONFIG_VERSION = 6
        private const val MULTI_SPAWN_VERSION = 7
        private const val MODE_STATE_VERSION = 5
        private const val RAW_EVENT_TILE_VERSION = 4
        private const val LEGACY_RAW_TILE_VERSION = 3
        private const val LEGACY_SNAPSHOT_FREE_VERSION = 2
        private const val LEGACY_CHECKPOINT_VERSION = 1
        private const val DEFAULT_TARGET = 2048

        const val CHUNK_SIZE = 64

        private var maxUndoDepth = 0

        /** Depth -1 disables undo, zero means unlimited, and positive values cap rewind depth. */
        fun setMaxUndoDepth(depth: Int) {
            if (depth < -1) throw IllegalArgumentException("Invalid undo depth")
            maxUndoDepth = depth
        }

        fun getMaxUndoDepth(): Int = maxUndoDepth

        /**
         * Reads a RAW (inflated) v1-v8 payload and migrates legacy formats.
         */
        fun fromPayload(data: ByteArray, expectedRows: Int, expectedCols: Int): UndoJournal =
            fromPayload(data, expectedRows, expectedCols, DEFAULT_TARGET)

        /** Reads a RAW (inflated) payload, migrating legacy formats with [target]. */
        fun fromPayload(data: ByteArray, expectedRows: Int, expectedCols: Int, target: Int): UndoJournal {
            if (data.isEmpty()) throw UndoJournalIOException("Empty undo journal")
            val journal = UndoJournal(expectedRows, expectedCols, target)
            val input = UndoJournalReader(data)
            try {
                if (input.readInt() != MAGIC) throw UndoJournalIOException("Undo journal magic mismatch")
                val version = input.readInt()
                if (version < LEGACY_CHECKPOINT_VERSION || version > VERSION
                    || input.readInt() != expectedRows || input.readInt() != expectedCols
                ) {
                    throw UndoJournalIOException("Undo journal header mismatch")
                }
                if (version >= RAW_EVENT_TILE_VERSION) {
                    val encodedGameType = input.readInt()
                    if (!GameRules.isValidGame(encodedGameType)) throw UndoJournalIOException("Invalid game rules")
                    journal.gameType = encodedGameType
                    journal.modifiers = if (version >= MODIFIER_CONFIG_VERSION) {
                        GameModifiers.decode(input.readUTF())
                    } else {
                        GameModifiers.defaults()
                    }
                    journal.migrationTarget = GameRules.targetTile(encodedGameType)
                } else {
                    journal.gameType = GameRules.GAME_2048
                    journal.modifiers = GameModifiers.defaults()
                }
                journal.initialState = input.readInt()
                journal.initialScore = input.readLong()
                if (journal.initialScore < 0) throw UndoJournalIOException("Invalid initial score")
                val seedBoard = if (version == LEGACY_CHECKPOINT_VERSION) {
                    journal.readLegacyBoard(input)
                } else {
                    journal.readSparseSeed(input)
                }
                val seedThreesState = if (version >= MODE_STATE_VERSION) input.readUTF() else null
                journal.seed = PackedState(
                    journal.pack(seedBoard), journal.initialState, journal.initialScore,
                    emptyToNull(seedThreesState),
                )
                journal.initialized = true

                val eventCount = input.readInt()
                if (eventCount < 0) throw UndoJournalIOException("Invalid event count")
                journal.cursorPos = if (version >= LEGACY_RAW_TILE_VERSION) input.readInt() else eventCount
                if (journal.cursorPos < 0 || journal.cursorPos > eventCount) {
                    throw UndoJournalIOException("Invalid undo cursor")
                }

                val parsed = ArrayList<Event>(eventCount)
                for (i in 0 until eventCount) {
                    parsed.add(journal.readEvent(input, version, expectedRows * expectedCols))
                }

                if (version == LEGACY_CHECKPOINT_VERSION) journal.readAndDiscardLegacyCheckpoints(input, eventCount)
                if (version >= LEGACY_RAW_TILE_VERSION) journal.readAnchors(input, eventCount, version)
                if (!input.isAtEnd()) throw UndoJournalIOException("Trailing undo journal data")

                journal.events.addAll(parsed)
                if (version < LEGACY_RAW_TILE_VERSION) {
                    journal.migrateLegacyEvents(parsed)
                } else {
                    if (version == RAW_EVENT_TILE_VERSION && journal.gameType == GameRules.GAME_THREES) {
                        journal.recomputeLegacyThreesScores()
                    }
                    journal.validateAnchors(eventCount)
                }
                journal.chunks.clear()
                return journal
            } catch (ex: RuntimeException) {
                throw UndoJournalIOException("Invalid undo journal", ex)
            }
        }

        private fun emptyToNull(value: String?): String? =
            if (value == null || value.isEmpty()) null else value

        private fun validTile(value: Int): Boolean = value >= 0

        private fun copyState(state: PackedState): PackedState =
            PackedState(state.board, state.state, state.score, state.threesState)

        /** Cell index for a given sweep direction, line and offset (`row * cols + col`). */
        private fun cellIndex(cols: Int, rows: Int, direction: Int, lineIndex: Int, offset: Int): Int = when (direction) {
            0 -> lineIndex * cols + offset
            1 -> (rows - 1 - offset) * cols + lineIndex
            2 -> lineIndex * cols + (cols - 1 - offset)
            else -> offset * cols + lineIndex
        }
    }

    /** Public result of a history lookup (board is copied on construction). */
    class RestoredState internal constructor(
        board: IntArray,
        val state: Int,
        val score: Long,
        val threesState: String?,
    ) {
        val board: IntArray = board.copyOf()
    }

    /** A packed board state: 4 bytes per cell, big-endian. */
    private class PackedState(
        board: ByteArray,
        val state: Int,
        val score: Long,
        val threesState: String?,
    ) {
        val board: ByteArray = board.copyOf()
    }

    /** One journal event. Spawn arrays are copied on construction. */
    private class Event(
        val direction: Int,
        spawnIndices: IntArray,
        spawnValues: IntArray,
        val stateBefore: Int,
        val scoreBefore: Long,
        val stateAfter: Int,
        val scoreAfter: Long,
        val threesStateAfter: String?,
    ) {
        val spawnIndices: IntArray
        val spawnValues: IntArray

        init {
            if (spawnIndices.size != spawnValues.size) {
                throw IllegalArgumentException("Spawn arrays must have matching lengths")
            }
            this.spawnIndices = spawnIndices.copyOf()
            this.spawnValues = spawnValues.copyOf()
        }
    }

    /** Result of [applyMove]. */
    class MoveOutcome(val scoreGained: Long, val highestMerge: Int)

    /**
     * Two-slot LRU of packed chunks. Element 0 is the eldest, the last element is most recent.
     * `get` refreshes recency, `put` of a new key evicts the eldest, and `put` of an existing key
     * replaces the value and refreshes recency without eviction.
     */
    private class ChunkLru {
        private val keys = ArrayList<Int>()
        private val values = ArrayList<Array<PackedState?>>()

        val size: Int get() = keys.size

        fun get(key: Int): Array<PackedState?>? {
            val index = keys.indexOf(key)
            if (index < 0) return null
            val value = values[index]
            keys.removeAt(index)
            values.removeAt(index)
            keys.add(key)
            values.add(value)
            return value
        }

        fun put(key: Int, value: Array<PackedState?>) {
            val index = keys.indexOf(key)
            if (index >= 0) {
                keys.removeAt(index)
                values.removeAt(index)
                keys.add(key)
                values.add(value)
                return
            }
            keys.add(key)
            values.add(value)
            if (keys.size > 2) {
                keys.removeAt(0)
                values.removeAt(0)
            }
        }

        fun clear() {
            keys.clear()
            values.clear()
        }
    }

    private val events = ArrayList<Event>()
    private val pendingSpawnIndices = ArrayList<Int>()
    private val pendingSpawnValues = ArrayList<Int>()

    /** Sparse anchors by move index. Access through [anchorKeysAscending] for ordering. */
    private val anchors = LinkedHashMap<Int, PackedState>()
    private val chunks = ChunkLru()

    private var gameType: Int = GameRules.activeGame()
    private var modifiers: GameModifiers = GameRules.activeModifiers()
    private var initialized = false
    private var initialState = 0
    private var initialScore = 0L
    private lateinit var seed: PackedState
    private var cursorPos = 0

    init {
        if (rows <= 0 || cols <= 0 || rows * cols > 255) {
            throw IllegalArgumentException("Unsupported board dimensions")
        }
    }

    constructor(rows: Int, cols: Int) : this(rows, cols, DEFAULT_TARGET)

    /** Rebase an older Threes save whose pre-v5 journal cannot contain the card stream. */
    fun resetToCurrentState(board: IntArray, state: Int, score: Long) {
        checkBoard(board)
        initialized = true
        initialState = state
        initialScore = score
        seed = PackedState(pack(board), state, score, SeededRandom.snapshotModeState())
        cursorPos = 0
        events.clear()
        anchors.clear()
        anchors[0] = seed
        chunks.clear()
    }

    /** Number of moves currently available to undo (the history cursor). */
    fun size(): Int = cursorPos

    fun cursor(): Int = cursorPos

    fun gameType(): Int = gameType

    fun minimumUndoIndex(): Int {
        if (maxUndoDepth < 0) return events.size
        return if (maxUndoDepth == 0) 0 else maxOf(0, events.size - maxUndoDepth)
    }

    fun availableUndoCount(): Int = maxOf(0, cursorPos - minimumUndoIndex())

    fun canUndo(): Boolean = initialized && availableUndoCount() > 0

    fun totalSize(): Int = events.size

    fun spawnCountAtCursor(): Int {
        var count = GameRules.openingTileCount(gameType, rows, cols)
        for (i in 0 until cursorPos) count += events[i].spawnIndices.size
        return count
    }

    fun anchorCount(): Int = anchors.size

    fun cachedChunkCount(): Int = chunks.size

    fun isInitialized(): Boolean = initialized

    /** Stores only occupied seed tiles; the game calls this immediately before its first move. */
    fun initializeIfNeeded(board: IntArray, state: Int, score: Long) {
        checkBoard(board)
        if (!initialized) {
            initialState = state
            initialScore = score
            seed = PackedState(pack(board), state, score, SeededRandom.snapshotModeState())
            anchors.clear()
            anchors[0] = seed
            initialized = true
        }
    }

    /** Compatibility overload used by old model tests and callers without post-move metadata. */
    fun append(direction: Int, spawnIndex: Int, spawnValue: Int, stateBefore: Int, scoreBefore: Long) {
        append(direction, spawnIndex, spawnValue, stateBefore, scoreBefore, stateBefore, scoreBefore)
    }

    /** Adds one successful move and its exact spawn and post-move metadata. */
    fun append(
        direction: Int, spawnIndex: Int, spawnValue: Int,
        stateBefore: Int, scoreBefore: Long, stateAfter: Int, scoreAfter: Long,
    ) {
        if (spawnValue == 0 && spawnIndex == rows * cols) {
            appendSpawns(direction, IntArray(0), IntArray(0), stateBefore, scoreBefore, stateAfter, scoreAfter)
        } else {
            appendSpawns(
                direction, intArrayOf(spawnIndex), intArrayOf(spawnValue),
                stateBefore, scoreBefore, stateAfter, scoreAfter,
            )
        }
    }

    fun clearPendingSpawns() {
        pendingSpawnIndices.clear()
        pendingSpawnValues.clear()
    }

    fun recordPendingSpawn(index: Int, value: Int) {
        if (index < 0 || index >= rows * cols || value <= 0) {
            throw IllegalArgumentException("Invalid pending spawn")
        }
        pendingSpawnIndices.add(index)
        pendingSpawnValues.add(value)
    }

    fun appendPendingSpawns(direction: Int, stateBefore: Int, scoreBefore: Long, stateAfter: Int, scoreAfter: Long) {
        val count = pendingSpawnIndices.size
        val indices = IntArray(count) { pendingSpawnIndices[it] }
        val values = IntArray(count) { pendingSpawnValues[it] }
        appendSpawns(direction, indices, values, stateBefore, scoreBefore, stateAfter, scoreAfter)
        clearPendingSpawns()
    }

    fun appendSpawns(
        direction: Int, spawnIndices: IntArray, spawnValues: IntArray,
        stateBefore: Int, scoreBefore: Long, stateAfter: Int, scoreAfter: Long,
    ) {
        if (!initialized) throw IllegalStateException("History has no starting state")
        if (direction < 0 || direction > 3 || spawnIndices.size != spawnValues.size
            || spawnIndices.size > rows * cols
        ) {
            throw IllegalArgumentException("Invalid move event")
        }
        val seen = BooleanArray(rows * cols)
        for (i in spawnIndices.indices) {
            val index = spawnIndices[i]
            if (index < 0 || index >= seen.size || seen[index] || spawnValues[i] <= 0) {
                throw IllegalArgumentException("Invalid move spawn")
            }
            seen[index] = true
        }
        if (scoreBefore < 0 || scoreAfter < 0) throw IllegalArgumentException("Invalid score")

        if (cursorPos < events.size) {
            events.subList(cursorPos, events.size).clear()
            for (key in anchorKeysAscending().filter { it > cursorPos }) anchors.remove(key)
            chunks.clear()
        }
        events.add(
            Event(
                direction, spawnIndices, spawnValues, stateBefore, scoreBefore,
                stateAfter, scoreAfter, SeededRandom.snapshotModeState(),
            ),
        )
        cursorPos++
        if (cursorPos % CHUNK_SIZE == 0) anchors[cursorPos] = replayFromAnchor(cursorPos)
        chunks.clear()
    }

    /** Moves the active cursor back one turn while retaining future events for browsing/redo. */
    fun undo(): RestoredState? {
        if (!canUndo()) return null
        cursorPos--
        return stateAt(cursorPos)
    }

    /** Selects a timeline position without discarding later events. */
    fun moveTo(moveIndex: Int): RestoredState {
        if (moveIndex < minimumUndoIndex() || moveIndex > events.size) {
            throw IndexOutOfBoundsException("moveIndex=$moveIndex")
        }
        cursorPos = moveIndex
        return stateAt(cursorPos)
    }

    /** Read-only state lookup; each cache miss replays at most 63 moves from a sparse anchor. */
    fun stateAt(moveIndex: Int): RestoredState {
        if (!initialized || moveIndex < 0 || moveIndex > events.size) {
            throw IndexOutOfBoundsException("moveIndex=$moveIndex")
        }
        val chunkStart = (moveIndex / CHUNK_SIZE) * CHUNK_SIZE
        val cached = chunks.get(chunkStart)
        if (cached != null) {
            val slot = moveIndex - chunkStart
            if (slot < cached.size) {
                val hit = cached[slot]
                if (hit != null) return unpack(hit)
            }
        }

        var state = replayFromAnchor(chunkStart)
        val count = minOf(CHUNK_SIZE, events.size - chunkStart + 1)
        val chunk = arrayOfNulls<PackedState>(maxOf(1, count))
        for (i in chunk.indices) {
            chunk[i] = copyState(state)
            if (i + 1 < chunk.size) state = replayOne(state, events[chunkStart + i])
        }
        chunks.put(chunkStart, chunk)
        return unpack(chunk[moveIndex - chunkStart]!!)
    }

    private fun anchorKeysAscending(): List<Int> = anchors.keys.sorted()

    private fun replayFromAnchor(targetIndex: Int): PackedState {
        val floorKey = anchorKeysAscending().lastOrNull { it <= targetIndex }
        if (floorKey == null || targetIndex - floorKey > CHUNK_SIZE) {
            throw IllegalStateException("Missing 64-move history anchor at $targetIndex")
        }
        var index = floorKey
        var state = copyState(anchors.getValue(floorKey))
        while (index < targetIndex) {
            state = replayOne(state, events[index])
            index++
        }
        return state
    }

    private fun replayOne(before: PackedState, event: Event): PackedState {
        val board = unpackBoard(before.board)
        applyMove(board, event.direction)
        applySpawns(board, event.spawnIndices, event.spawnValues, "Corrupt history: spawn cell is occupied")
        return PackedState(pack(board), event.stateAfter, event.scoreAfter, event.threesStateAfter)
    }

    private fun applySpawns(board: IntArray, indices: IntArray, values: IntArray, error: String) {
        if (indices.size != values.size) throw IllegalStateException(error)
        for (i in indices.indices) {
            val index = indices[i]
            if (index < 0 || index >= board.size || board[index] != 0 || values[i] <= 0) {
                throw IllegalStateException(error)
            }
            board[index] = values[i]
        }
    }

    /**
     * RAW v8 payload (before compression). Returns an empty array when
     * uninitialized. Compression and Base64 are the platform's job; see class KDoc.
     */
    fun toPayload(): ByteArray {
        if (!initialized) return ByteArray(0)
        val out = UndoJournalWriter()
        out.writeInt(MAGIC)
        out.writeInt(VERSION)
        out.writeInt(rows)
        out.writeInt(cols)
        out.writeInt(gameType)
        out.writeUTF(modifiers.encode())
        out.writeInt(initialState)
        out.writeLong(initialScore)
        writeSparseSeed(out)
        out.writeUTF(seed.threesState ?: "")
        out.writeInt(events.size)
        out.writeInt(cursorPos)
        for (event in events) writeEvent(out, event, true, rows * cols)
        out.writeInt(anchors.size)
        for (key in anchorKeysAscending()) {
            out.writeInt(key)
            writePackedState(out, anchors.getValue(key))
        }
        return out.toByteArray()
    }

    private fun writeSparseSeed(out: UndoJournalWriter) {
        val board = unpackBoard(seed.board)
        out.writeInt(board.count { it != 0 })
        for (i in board.indices) {
            if (board[i] != 0) {
                out.writeShort(i)
                out.writeInt(board[i])
            }
        }
    }

    private fun writeEvent(out: UndoJournalWriter, event: Event, extended: Boolean, cells: Int) {
        out.writeByte(event.direction)
        if (VERSION >= MULTI_SPAWN_VERSION) {
            out.writeByte(event.spawnIndices.size)
            for (i in event.spawnIndices.indices) {
                out.writeShort(event.spawnIndices[i])
                out.writeInt(event.spawnValues[i])
            }
        } else {
            out.writeShort(if (event.spawnIndices.isEmpty()) cells else event.spawnIndices[0])
            out.writeInt(if (event.spawnValues.isEmpty()) 0 else event.spawnValues[0])
        }
        out.writeInt(event.stateBefore)
        out.writeLong(event.scoreBefore)
        if (extended) {
            out.writeInt(event.stateAfter)
            out.writeLong(event.scoreAfter)
            out.writeUTF(event.threesStateAfter ?: "")
        }
    }

    private fun readEvent(input: UndoJournalReader, version: Int, cells: Int): Event {
        val direction = input.readUnsignedByte()
        val spawnIndices: IntArray
        val spawnValues: IntArray
        if (version >= MULTI_SPAWN_VERSION) {
            val count = input.readUnsignedByte()
            if (count > cells) throw UndoJournalIOException("Too many spawns in undo event")
            spawnIndices = IntArray(count)
            spawnValues = IntArray(count)
            for (i in 0 until count) {
                spawnIndices[i] = input.readUnsignedShort()
                spawnValues[i] = input.readInt()
            }
        } else {
            val spawnIndex = input.readUnsignedShort()
            val spawnValue = if (version >= RAW_EVENT_TILE_VERSION) {
                input.readInt()
            } else if (input.readUnsignedByte() == 1) {
                4
            } else {
                2
            }
            if (version >= MODIFIER_CONFIG_VERSION && spawnIndex == cells && spawnValue == 0) {
                spawnIndices = IntArray(0)
                spawnValues = IntArray(0)
            } else {
                spawnIndices = intArrayOf(spawnIndex)
                spawnValues = intArrayOf(spawnValue)
            }
        }
        val stateBefore = input.readInt()
        val scoreBefore = input.readLong()
        val extended = version >= LEGACY_RAW_TILE_VERSION
        val stateAfter = if (extended) input.readInt() else stateBefore
        val scoreAfter = if (extended) input.readLong() else scoreBefore
        val threesStateAfter = if (version >= MODE_STATE_VERSION) emptyToNull(input.readUTF()) else null
        if (direction > 3 || scoreBefore < 0 || scoreAfter < 0) {
            throw UndoJournalIOException("Invalid undo event")
        }
        val seen = BooleanArray(cells)
        for (i in spawnIndices.indices) {
            val index = spawnIndices[i]
            if (index < 0 || index >= cells || seen[index] || spawnValues[i] <= 0) {
                throw UndoJournalIOException("Invalid undo event spawn")
            }
            seen[index] = true
        }
        return Event(
            direction, spawnIndices, spawnValues, stateBefore, scoreBefore,
            stateAfter, scoreAfter, threesStateAfter,
        )
    }

    /** v7 Threes-style journals accumulated raw merge awards; this rebuilds official board scores. */
    private fun recomputeLegacyThreesScores() {
        val board = unpackBoard(seed.board)
        initialScore = boardScore(board)
        seed = PackedState(seed.board, initialState, initialScore, null)
        anchors.clear()
        anchors[0] = seed
        val corrected = ArrayList<Event>(events.size)
        var beforeState = initialState
        var beforeScore = initialScore
        for (i in 0 until events.size) {
            val event = events[i]
            applyMove(board, event.direction)
            try {
                applySpawns(board, event.spawnIndices, event.spawnValues, "Invalid legacy Threes spawn at $i")
            } catch (invalid: IllegalStateException) {
                throw UndoJournalIOException(invalid.message ?: "Invalid legacy Threes spawn", invalid)
            }
            val afterScore = boardScore(board)
            corrected.add(
                Event(
                    event.direction, event.spawnIndices, event.spawnValues,
                    beforeState, beforeScore, event.stateAfter, afterScore, null,
                ),
            )
            beforeState = event.stateAfter
            beforeScore = afterScore
            if ((i + 1) % CHUNK_SIZE == 0) {
                anchors[i + 1] = PackedState(pack(board), beforeState, beforeScore, null)
            }
        }
        events.clear()
        events.addAll(corrected)
    }

    private fun boardScore(board: IntArray): Long {
        var score = 0L
        for (value in board) score += GameRules.scoreValue(GameRules.GAME_THREES, value)
        return score
    }

    /** v1 and v2 journals: replays raw events into v8 tiles and anchors. */
    private fun migrateLegacyEvents(legacy: List<Event>) {
        events.clear()
        anchors.clear()
        anchors[0] = seed
        var state = copyState(seed)
        for (i in legacy.indices) {
            val raw = legacy[i]
            val board = unpackBoard(state.board)
            val outcome = applyMove(board, raw.direction)
            try {
                applySpawns(board, raw.spawnIndices, raw.spawnValues, "Legacy event spawn cell is occupied at $i")
            } catch (invalid: IllegalStateException) {
                throw UndoJournalIOException(invalid.message ?: "Legacy event spawn", invalid)
            }
            var afterState = raw.stateBefore
            if (raw.stateBefore == 0 && migrationTarget > 0 && outcome.highestMerge >= migrationTarget) {
                afterState = 1
            }
            if (afterState != 1 && !hasLegalMove(board)) afterState = -1
            val afterScore = raw.scoreBefore + outcome.scoreGained
            events.add(
                Event(
                    raw.direction, raw.spawnIndices, raw.spawnValues,
                    raw.stateBefore, raw.scoreBefore, afterState, afterScore, null,
                ),
            )
            state = PackedState(pack(board), afterState, afterScore, null)
            if ((i + 1) % CHUNK_SIZE == 0) anchors[i + 1] = state
        }
        cursorPos = events.size
        chunks.clear()
    }

    private fun readSparseSeed(input: UndoJournalReader): IntArray {
        val board = IntArray(rows * cols)
        val count = input.readInt()
        if (count < 0 || count > board.size) throw UndoJournalIOException("Invalid seed count")
        for (i in 0 until count) {
            val cell = input.readUnsignedShort()
            val value = input.readInt()
            if (cell >= board.size || board[cell] != 0 || !validTile(value)) {
                throw UndoJournalIOException("Invalid seed tile")
            }
            board[cell] = value
        }
        return board
    }

    private fun readAndDiscardLegacyCheckpoints(input: UndoJournalReader, eventCount: Int) {
        val checkpointCount = input.readInt()
        if (checkpointCount < 1 || checkpointCount > eventCount / CHUNK_SIZE + 1) {
            throw UndoJournalIOException("Invalid legacy checkpoint count")
        }
        var previous = -1
        for (i in 0 until checkpointCount) {
            val index = input.readInt()
            if (index < 0 || index > eventCount || index <= previous || (index != 0 && index % CHUNK_SIZE != 0)) {
                throw UndoJournalIOException("Invalid legacy checkpoint index")
            }
            readLegacyBoard(input)
            previous = index
        }
    }

    private fun readAnchors(input: UndoJournalReader, eventCount: Int, version: Int) {
        val count = input.readInt()
        val expected = eventCount / CHUNK_SIZE + 1
        if (count != expected) throw UndoJournalIOException("Invalid sparse anchor count")
        anchors.clear()
        for (i in 0 until count) {
            val index = input.readInt()
            if (index != i * CHUNK_SIZE || index > eventCount) {
                throw UndoJournalIOException("Invalid sparse anchor index")
            }
            anchors[index] = readPackedState(input, version)
        }
    }

    private fun validateAnchors(eventCount: Int) {
        if (anchors.size != eventCount / CHUNK_SIZE + 1 || !anchors.containsKey(0)) {
            throw UndoJournalIOException("Missing sparse history anchors")
        }
        for (i in 0..eventCount / CHUNK_SIZE) {
            if (!anchors.containsKey(i * CHUNK_SIZE)) throw UndoJournalIOException("Missing anchor ${i * CHUNK_SIZE}")
        }
    }

    private fun readLegacyBoard(input: UndoJournalReader): IntArray {
        val board = IntArray(rows * cols)
        for (i in board.indices) {
            val value = input.readInt()
            if (!validTile(value)) throw UndoJournalIOException("Invalid legacy board tile")
            board[i] = value
        }
        return board
    }

    private fun writePackedState(out: UndoJournalWriter, state: PackedState) {
        out.write(state.board)
        out.writeLong(state.score)
        out.writeInt(state.state)
        out.writeUTF(state.threesState ?: "")
    }

    private fun readPackedState(input: UndoJournalReader, version: Int): PackedState {
        val cells = rows * cols
        if (version >= RAW_EVENT_TILE_VERSION) {
            val packed = input.readFully(cells * 4)
            val score = input.readLong()
            val state = input.readInt()
            val threesState = if (version >= MODE_STATE_VERSION) emptyToNull(input.readUTF()) else null
            if (score < 0) throw UndoJournalIOException("Invalid anchor score")
            unpackBoard(packed)
            return PackedState(packed, state, score, threesState)
        }
        val legacy = input.readFully(cells)
        val values = IntArray(cells)
        for (i in 0 until cells) {
            val exponent = legacy[i].toInt() and 0xff
            if (exponent > 30) throw UndoJournalIOException("Invalid packed tile")
            values[i] = if (exponent == 0) 0 else 1 shl exponent
        }
        val score = input.readLong()
        val state = input.readInt()
        if (score < 0) throw UndoJournalIOException("Invalid anchor score")
        return PackedState(pack(values), state, score, null)
    }

    /** Replays one move on [board]; internal so tests can call it. */
    fun applyMove(board: IntArray, direction: Int): MoveOutcome {
        if (direction < 0 || direction > 3) throw IllegalStateException("Invalid direction")
        if (gameType == GameRules.GAME_BLACKJACK) {
            val result = BlackjackRules.move(board, rows, cols, direction)
            result.board.copyInto(board)
            return MoveOutcome(
                result.scoreGained,
                if (result.highestPowerRank == 0) 0 else BlackjackRules.powerTile(result.highestPowerRank),
            )
        }
        val beforeBoard = if (modifiers.hasSpecial(GameModifiers.TILE_BLOCKER) && !modifiers.movableBlockers) {
            board.copyOf()
        } else {
            null
        }
        var gain = 0L
        var highest = 0
        val vertical = direction == 1 || direction == 3
        val lineCount = if (vertical) cols else rows
        val lineLength = if (vertical) rows else cols
        val line = IntArray(lineLength)
        val compact = IntArray(lineLength)
        for (lineIndex in 0 until lineCount) {
            for (offset in 0 until lineLength) {
                line[offset] = board[cellIndex(cols, rows, direction, lineIndex, offset)]
            }
            if (gameType == GameRules.GAME_THREES) {
                val merged = BooleanArray(lineLength)
                for (i in 1 until lineLength) {
                    val value = line[i]
                    if (value == 0) continue
                    val destination = i - 1
                    if (line[destination] == 0) {
                        line[destination] = value
                        line[i] = 0
                    } else if (!merged[destination]
                        && GameRules.canMerge(gameType, modifiers, line[destination], value)
                    ) {
                        val result = try {
                            GameRules.mergeResult(gameType, modifiers, line[destination], value)
                        } catch (overflow: ArithmeticException) {
                            throw IllegalStateException("Tile overflow", overflow)
                        }
                        line[destination] = result
                        line[i] = 0
                        merged[destination] = true
                        gain += GameRules.mergeScoreGain(gameType, result)
                        highest = maxOf(
                            highest,
                            if (GameModifiers.isSpecialTile(result)) GameModifiers.specialPayload(result) else result,
                        )
                    }
                }
            } else if (GameRules.usesElementTiles(gameType)) {
                // highestMerge only matters for migrating legacy journals, which predate Elements.
                gain += GameRules.resolveElementsLine(line, 0, lineLength - 1, gameType, modifiers)
            } else if (gameType == GameRules.GAME_NEGATIVE_POSITIVE) {
                // Deletions free their cell (GameController.slideAndMerge): a stack of placed tiles.
                val merged = BooleanArray(lineLength)
                var top = 0
                for (value in line) {
                    if (value == 0) continue
                    if (top > 0 && !merged[top - 1] && GameRules.canMerge(gameType, modifiers, value, compact[top - 1])) {
                        val result = GameRules.mergeResult(gameType, modifiers, value, compact[top - 1])
                        if (result == GameRules.DELETED) {
                            gain += GameRules.deletionScoreGain(gameType, compact[top - 1])
                            top--
                        } else {
                            gain += GameRules.mergeScoreGain(gameType, result)
                            highest = maxOf(
                                highest,
                                if (GameModifiers.isSpecialTile(result)) GameModifiers.specialPayload(result) else result,
                            )
                            compact[top - 1] = result
                            merged[top - 1] = true
                        }
                    } else {
                        compact[top] = value
                        merged[top] = false
                        top++
                    }
                }
                for (offset in 0 until lineLength) line[offset] = if (offset < top) compact[offset] else 0
            } else {
                var count = 0
                for (value in line) if (value != 0) compact[count++] = value
                var out = 0
                var i = 0
                while (i < count) {
                    var value = compact[i]
                    if (i + 1 < count && GameRules.canMerge(gameType, modifiers, value, compact[i + 1])) {
                        value = try {
                            GameRules.mergeResult(gameType, modifiers, value, compact[i + 1])
                        } catch (overflow: ArithmeticException) {
                            throw IllegalStateException("Tile overflow", overflow)
                        }
                        gain += GameRules.mergeScoreGain(gameType, value)
                        highest = maxOf(
                            highest,
                            if (GameModifiers.isSpecialTile(value)) GameModifiers.specialPayload(value) else value,
                        )
                        i++
                    }
                    line[out++] = value
                    i++
                }
                while (out < lineLength) line[out++] = 0
            }
            for (offset in 0 until lineLength) {
                board[cellIndex(cols, rows, direction, lineIndex, offset)] = line[offset]
            }
        }
        if (beforeBoard != null) {
            val fixedBlockerMove = GameRules.moveWithFixedBlockers(
                beforeBoard, rows, cols, direction, gameType, modifiers,
            )
            fixedBlockerMove.copyInto(board)
        }
        GameRules.resolveBoardEffects(board, rows, cols, gameType, modifiers)
        return MoveOutcome(gain, highest)
    }

    /**
     * A merge either way (Clash merges only one way round), or in Elements a pair that a conversion
     * can still make mergeable.
     */
    private fun canInteract(a: Int, b: Int): Boolean =
        GameRules.canMerge(gameType, modifiers, a, b) || GameRules.canMerge(gameType, modifiers, b, a) ||
            (b != 0 && GameRules.elementsMergeReachable(gameType, a, b))

    fun hasLegalMove(board: IntArray): Boolean {
        if (gameType == GameRules.GAME_BLACKJACK) return BlackjackRules.hasLegalMove(board, rows, cols)
        if (GameRules.hasFixedBlockers(modifiers)) {
            return GameRules.hasLegalMoveWithFixedBlockers(board, rows, cols, gameType, modifiers)
        }
        for (row in 0 until rows) {
            for (col in 0 until cols) {
                val value = board[row * cols + col]
                if (value == 0) return true
                if (row + 1 < rows && canInteract(value, board[(row + 1) * cols + col])) return true
                if (col + 1 < cols && canInteract(value, board[row * cols + col + 1])) return true
            }
        }
        return false
    }

    private fun pack(board: IntArray): ByteArray {
        checkBoard(board)
        val packed = ByteArray(board.size * 4)
        for (i in board.indices) {
            val value = board[i]
            if (!validTile(value)) throw IllegalArgumentException("Tile must be nonnegative")
            val offset = i * 4
            packed[offset] = (value ushr 24).toByte()
            packed[offset + 1] = (value ushr 16).toByte()
            packed[offset + 2] = (value ushr 8).toByte()
            packed[offset + 3] = value.toByte()
        }
        return packed
    }

    private fun unpackBoard(packed: ByteArray): IntArray {
        if (packed.size != rows * cols * 4) throw IllegalArgumentException("Packed board length mismatch")
        val board = IntArray(rows * cols)
        for (i in board.indices) {
            val offset = i * 4
            board[i] = ((packed[offset].toInt() and 0xff) shl 24) or
                ((packed[offset + 1].toInt() and 0xff) shl 16) or
                ((packed[offset + 2].toInt() and 0xff) shl 8) or
                (packed[offset + 3].toInt() and 0xff)
            if (board[i] < 0) throw IllegalArgumentException("Invalid tile value")
        }
        return board
    }

    private fun unpack(state: PackedState): RestoredState =
        RestoredState(unpackBoard(state.board), state.state, state.score, state.threesState)

    private fun checkBoard(board: IntArray) {
        if (board.size != rows * cols) throw IllegalArgumentException("Board dimensions mismatch")
    }
}
