@file:OptIn(kotlin.js.ExperimentalJsExport::class)

package game2048web

import game2048.BoardDimensions
import game2048.BoardGeometry
import game2048.GameConfig
import game2048.GameController
import game2048.GameModifiers
import game2048.GameRules
import game2048.GameRunMetadata
import game2048.GameSavePayload
import game2048.GameScreenSession
import game2048.GameSnapshot
import game2048.ScreenCanvas
import game2048.ScreenHost
import game2048.PlayScreen
import game2048.TextMeasurer
import game2048.SeededRandom
import game2048.UndoJournal

/*
 * Thin JS export layer over the shared GameController. The controller owns move, spawn, score,
 * win/loss state, undo and the journal. This file only converts arguments and results:
 *   - numbers and strings in, plain JS objects and typed arrays out;
 *   - Long values cross the boundary as decimal strings (seed) or Doubles (scores);
 *   - display-only engine reads (Threes preview) and tile colours.
 * It adds no game rules. The one derived number is the undo count shown on the button.
 */

private fun newObject(): dynamic = js("({})")

private fun newArray(): dynamic = js("([])")

private fun hex(argb: Int): String = "#" + (argb and 0xffffff).toString(16).padStart(6, '0')

private fun parseSeed(seedText: String): Long =
    seedText.trim().toLongOrNull() ?: throw IllegalArgumentException("Seed must be a 64-bit integer")

/** The spawn schedule applies to Classic 2048 only; other modes always use the random stream. */
private fun spawnModeFor(gameType: Int, spawnMode: Int): Int =
    if (gameType == GameRules.GAME_2048 && spawnMode == SeededRandom.MODE_FOUR_EVERY_FIFTH) {
        SeededRandom.MODE_FOUR_EVERY_FIFTH
    } else {
        SeededRandom.MODE_RANDOM
    }

/**
 * Number of moves the undo button can take back, from the journal's depth rule. The controller
 * does not expose the journal, so the floor is computed here: depth -1 allows none, 0 is
 * unlimited, and a positive depth keeps the last [depth] moves.
 */
private fun undoCountFor(cursor: Int, length: Int, depth: Int): Int {
    val floor = when {
        depth < 0 -> length
        depth == 0 -> 0
        else -> maxOf(0, length - depth)
    }
    return maxOf(0, cursor - floor)
}

private fun metadataToJs(m: GameRunMetadata): dynamic {
    val o = newObject()
    o.modeId = m.modeId
    o.game = m.game
    o.modifiersEncoded = m.modifiersEncoded
    o.seed = m.seed.toString()
    o.seeded = m.seeded
    o.spawnMode = m.spawnMode
    o.storedTargetTile = m.storedTargetTile
    o.target = m.target
    o.score = m.score.toDouble()
    o.highScore = m.highScore.toDouble()
    o.state = m.state
    o.continuedPastWin = m.continuedPastWin
    o.placementCount = m.placementCount
    o.modeState = m.modeState
    o.rngMode = m.rngMode
    return o
}

private fun metadataFromJs(m: dynamic): GameRunMetadata = GameRunMetadata(
    modeId = m.modeId as Int,
    game = m.game as Int,
    modifiersEncoded = m.modifiersEncoded as String,
    seed = parseSeed(m.seed as String),
    seeded = m.seeded as Boolean,
    spawnMode = m.spawnMode as Int,
    storedTargetTile = m.storedTargetTile as Int,
    target = m.target as Int,
    score = (m.score as Double).toLong(),
    highScore = (m.highScore as Double).toLong(),
    state = m.state as Int,
    continuedPastWin = m.continuedPastWin as Boolean,
    placementCount = m.placementCount as Int,
    modeState = m.modeState as String?,
    rngMode = (m.rngMode as Int?) ?: SeededRandom.RNG_STREAM,
)

/** Copies a JS byte array (Uint8Array or Int8Array) into a ByteArray. */
private fun bytesFromJs(src: dynamic): ByteArray {
    val n = src.length as Int
    return ByteArray(n) { (src[it] as Int).toByte() }
}

private fun intsFromJs(src: dynamic): IntArray {
    val n = src.length as Int
    return IntArray(n) { src[it] as Int }
}

/**
 * One run. Wraps a single [GameController]. The engine's journal depth is a process global, so it
 * is re-applied from this run's [undoDepth] before every call.
 */
@JsExport
class WebGame {
    internal val controller = GameController()
    private var gameType = GameRules.GAME_2048
    private var undoDepth = 0

    internal fun enter() {
        UndoJournal.setMaxUndoDepth(undoDepth)
    }

    /**
     * Starts a run. [modifiers] is the encoded GameModifiers string ("" for defaults).
     * The platform always supplies the seed, so the run is replayable.
     */
    fun newGame(
        gameType: Int,
        columns: Int,
        rows: Int,
        undoDepth: Int,
        seedText: String,
        spawnMode: Int,
        modifiers: String,
        storedTargetTile: Int,
        storedHighScore: Double,
        seeded: Boolean,
        rngMode: Int,
    ) {
        if (rngMode !in SeededRandom.RNG_STREAM..SeededRandom.RNG_FRESH) throw IllegalArgumentException("Unknown seed option")
        // Blackjack is not offered in the apps.
        if (!GameRules.isValidGame(gameType) || gameType == GameRules.GAME_BLACKJACK) {
            throw IllegalArgumentException("Unknown game mode")
        }
        if (undoDepth < -1) throw IllegalArgumentException("Invalid undo depth")
        this.gameType = gameType
        this.undoDepth = undoDepth
        enter()
        // The mode id is columns first (BoardDimensions.modeFor(columns, rows)). The engine reads
        // the first digit as its row count, which is the screen column, so the web passes columns first.
        controller.newGame(
            GameConfig(
                modeId = BoardDimensions.modeFor(columns, rows),
                game = gameType,
                modifiers = GameModifiers.decode(modifiers),
                seed = parseSeed(seedText),
                seeded = seeded,
                spawnMode = spawnModeFor(gameType, spawnMode),
                rngMode = rngMode,
                storedTargetTile = storedTargetTile,
                storedHighScore = storedHighScore.toLong(),
            ),
        )
    }

    /**
     * Applies one direction (0 up, 1 right, 2 down, 3 left) without animation: `{ moved, scoreGained,
     * spawned: [{ index, value }] }`. The game screen moves through [WebScreen]; this is for tools and
     * tests.
     */
    fun move(direction: Int): dynamic {
        enter()
        val result = controller.move(direction)
        val columns = controller.snapshot().columns
        val o = newObject()
        o.moved = result.moved
        o.scoreGained = result.scoreGained.toDouble()
        val spawned = newArray()
        for (t in result.spawnedTiles) {
            val cell = newObject()
            cell.index = t.row * columns + t.column
            cell.value = t.value
            spawned.push(cell)
        }
        o.spawned = spawned
        o.gameOver = result.gameOver
        o.reachedTarget = result.reachedTarget
        return o
    }

    fun undo(): Boolean {
        enter()
        return controller.undo()
    }

    /** Page shown again: restore the run from its own save. */
    fun restoreOnStart() {
        enter()
        controller.restoreOnStart()
    }

    /** Leaves the win prompt and keeps playing. Ignored unless the win prompt is showing. */
    fun keepGoing() {
        if (controller.snapshot().isAwaitingWinChoice) controller.continueAfterWin()
    }

    /** Current board and score state as a plain object. */
    fun snapshot(): dynamic {
        enter()
        val s: GameSnapshot = controller.snapshot()
        val h = history()
        val o = newObject()
        o.rows = s.rows
        o.columns = s.columns
        o.board = s.board
        o.score = s.score.toDouble()
        o.highScore = s.highScore.toDouble()
        o.state = s.state
        o.target = s.target
        o.continuedPastWin = s.continuedPastWin
        o.canUndo = s.canUndo
        o.canMove = s.canMove
        o.isGameOver = s.isGameOver
        o.isAwaitingWinChoice = s.isAwaitingWinChoice
        o.history = h
        return o
    }

    /** Journal position: cursor, length (including redo-able moves), and undo availability. */
    fun history(): dynamic {
        enter()
        val cursor = controller.cursor()
        val length = controller.historyLength()
        val o = newObject()
        o.cursor = cursor
        o.length = length
        o.canUndo = controller.canUndo()
        o.canRedo = controller.canRedo()
        o.undoCount = undoCountFor(cursor, length, undoDepth)
        return o
    }

    /**
     * Display-only engine read: the Threes upcoming card or bonus options, read after a controller
     * call, when the engine is in this run's state.
     */
    fun extras(): dynamic {
        enter()
        val o = newObject()
        o.previewValues = if (gameType == GameRules.GAME_THREES) SeededRandom.previewOptions() else IntArray(0)
        return o
    }

    /**
     * Full save: run metadata, the live board and the raw journal payload (uncompressed; the
     * platform applies DEFLATE and Base64). The journal is an Int8Array.
     */
    fun save(): dynamic {
        val s: GameSavePayload = controller.save()
        val o = newObject()
        o.metadata = metadataToJs(s.metadata)
        o.board = s.board.toIntArray()
        o.journal = s.journalPayload
        return o
    }

    /**
     * Restores a run from [save] (the object [save] returns, with the journal as any byte array,
     * and the board as an array or typed array). [undoDepth] is the run's own setting.
     */
    fun load(save: dynamic, undoDepth: Int) {
        if (undoDepth < -1) throw IllegalArgumentException("Invalid undo depth")
        val metadata = metadataFromJs(save.metadata)
        this.gameType = metadata.game
        this.undoDepth = undoDepth
        enter()
        controller.load(
            GameSavePayload(
                metadata = metadata,
                board = intsFromJs(save.board).toList(),
                journalPayload = bytesFromJs(save.journal),
            ),
        )
    }
}

/*
 * The game screen, from the shared GameScreenSession (the same code the Android app runs): layout,
 * drawing order, touch, buttons, restart prompt and animation. The page supplies the canvas calls,
 * text measurement and the clock (`performance.now()`, milliseconds).
 */

/** Tile corner radius in device pixels: min(4 dp * density, min(w, h) / 2). */
@JsExport
fun tileCornerRadius(density: Double, widthPx: Int, heightPx: Int): Double =
    BoardGeometry.tileCornerRadiusPx(density.toFloat(), widthPx, heightPx).toDouble()

/** The colour an RGB_565 bitmap shows for [argb] (the screen's background bitmap). */
@JsExport
fun rgb565(argb: Int): Int = PlayScreen.rgb565(argb)

private fun msToNs(ms: Double): Long = (ms * 1_000_000.0).toLong()

private class JsMeasurer(private val js: dynamic) : TextMeasurer {
    override fun measure(font: Int, size: Float, text: String): Float =
        (js.measure(font, size.toDouble(), text) as Double).toFloat()

    override fun inkTopBottom(font: Int, size: Float, text: String): IntArray {
        val r: dynamic = js.ink(font, size.toDouble(), text)
        return intArrayOf(r[0] as Int, r[1] as Int)
    }
}

private class JsCanvas(private val js: dynamic) : ScreenCanvas {
    override fun fill(argb: Int) { js.fill(argb) }
    override fun roundRect(left: Int, top: Int, right: Int, bottom: Int, radius: Float, argb: Int) {
        js.roundRect(left, top, right, bottom, radius.toDouble(), argb)
    }
    override fun oval(left: Int, top: Int, right: Int, bottom: Int, fill: Int, stroke: Int, strokeWidth: Float) {
        js.oval(left, top, right, bottom, fill, stroke, strokeWidth.toDouble())
    }
    override fun text(text: String, x: Float, y: Float, font: Int, size: Float, argb: Int, align: Int) {
        js.text(text, x.toDouble(), y.toDouble(), font, size.toDouble(), argb, align)
    }
    override fun tile(value: Int, left: Int, top: Int, right: Int, bottom: Int) { js.tile(value, left, top, right, bottom) }
    override fun beginLayer(alpha: Int, left: Int, top: Int, right: Int, bottom: Int) { js.beginLayer(alpha, left, top, right, bottom) }
    override fun endLayer() { js.endLayer() }
}

/**
 * The game screen of one run ([GameScreenSession]). [host] is `{ starred(): boolean, toggleStar(),
 * changed() }`. Coordinates are view pixels (device pixels inside the game view).
 */
@JsExport
class WebScreen(private val game: WebGame, host: dynamic) {
    private val session = GameScreenSession(game.controller, object : ScreenHost {
        override val starred: Boolean get() = host.starred() as Boolean
        override fun toggleStar() { host.toggleStar() }
        override fun onGameChanged() { host.changed() }
    })

    val columns: Int get() = session.columns
    val rows: Int get() = session.rows
    val restartPrompt: Boolean get() = session.restartPrompt

    /**
     * Lays the screen out for a view of [viewWidth] x [viewHeight] device pixels, the
     * layout scale from a display of [displayWidth] x [displayHeight]. [measurer] is
     * `{ measure(font, size, text): number, ink(font, size, text): [top, bottom] }`. Returns
     * `[contentTop, contentBottom]`, the rows the screen draws on.
     */
    fun layout(viewWidth: Int, viewHeight: Int, displayWidth: Int, displayHeight: Int, density: Double, measurer: dynamic): dynamic {
        game.enter()
        val s = session.layout(viewWidth, viewHeight, displayWidth, displayHeight, density.toFloat(), JsMeasurer(measurer))
        val out = newArray()
        out.push(s.contentTop())
        out.push(s.contentBottom())
        return out
    }

    /** Screen start: the run restored from its own save, records cleared. */
    fun onStart() {
        game.enter()
        session.onStart()
    }

    /** Arrow key: 0 up, 1 right, 2 down, 3 left. */
    fun key(direction: Int, nowMs: Double) {
        game.enter()
        session.key(direction, msToNs(nowMs))
    }

    fun pointerDown(x: Double, y: Double) {
        game.enter()
        session.pointerDown(x.toFloat(), y.toFloat())
    }

    fun pointerMove(x: Double, y: Double, nowMs: Double) {
        game.enter()
        session.pointerMove(x.toFloat(), y.toFloat(), msToNs(nowMs))
    }

    fun pointerUp(x: Double, y: Double, nowMs: Double) {
        game.enter()
        session.pointerUp(x.toFloat(), y.toFloat(), msToNs(nowMs))
    }

    /**
     * One frame through [canvas] (`fill`, `roundRect`, `oval`, `text`, `tile`,
     * `beginLayer`, `endLayer`). [now] returns `performance.now()` and is read after drawing. Returns
     * true while another frame is needed.
     */
    fun frame(canvas: dynamic, now: dynamic): Boolean {
        game.enter()
        return session.frame(JsCanvas(canvas)) { msToNs(now() as Double) }
    }
}

/** Display label for a tile value. */
@JsExport
fun tileLabel(gameType: Int, value: Int): String = GameRules.tileLabel(gameType, value)

@JsExport
fun tileColorHex(gameType: Int, value: Int): String = hex(GameRules.tileColor(gameType, value))

@JsExport
fun tileTextColorHex(gameType: Int, value: Int): String = hex(GameRules.tileTextColor(gameType, value))

/** Win target for a mode (2048, 12288 for Threes, 2584 for Fibonacci Add, none otherwise). */
@JsExport
fun targetFor(gameType: Int): Int = GameRules.targetTile(gameType)

/**
 * Encoded special-cell and spawn options for [WebGame.newGame]. [specialMask] uses the engine's
 * bit order (bit n = special type n).
 */
@JsExport
fun buildModifiers(
    specialMask: Int,
    movableBlockers: Boolean,
    allowNonstandard: Boolean,
    spawnSpecial: Boolean,
    spawnsMultiple: Boolean,
    spawnsPerMove: Int,
    spawnNone: Boolean,
): String =
    GameModifiers.builder()
        .specialMask(specialMask)
        .movableBlockers(movableBlockers)
        .allowNonstandardResults(allowNonstandard)
        .spawnsPerMove(spawnsPerMove)
        .enableSpawnModifier(GameModifiers.SPAWN_SPECIAL, spawnSpecial)
        .enableSpawnModifier(GameModifiers.SPAWN_MULTIPLE, spawnsMultiple)
        .enableSpawnModifier(GameModifiers.SPAWN_NONE, spawnNone)
        .build()
        .encode()
