package game2048

/** Platform side of the game screen: persistence and the saved-games star. */
interface ScreenHost {
    /** The active run is starred. */
    val starred: Boolean

    /** The star button. The platform refuses it for a lost run. */
    fun toggleStar()

    /** The run changed and must be written when the screen pauses. */
    fun onGameChanged()
}

/**
 * The game screen's behaviour, shared by Android and the web: the board view, its touch handling
 * and the restart prompt. The platform
 * forwards input with view coordinates and a monotonic clock in nanoseconds, draws frames with
 * [frame] while it returns true, and requests one after every input event.
 */
class GameScreenSession(val controller: GameController, private val host: ScreenHost) {
    private val snapshot0 = controller.snapshot()

    /** Screen columns and rows (the engine's rows are the screen's columns). */
    val columns: Int = snapshot0.rows
    val rows: Int = snapshot0.columns

    val animator: BoardAnimator = BoardAnimator(columns, rows)
    val touch: PlayTouch = PlayTouch()

    /** The restart prompt is up. */
    var restartPrompt: Boolean = false
        private set

    var screen: PlayScreen? = null
        private set

    private var pressedOnPrompt = 0 // 1 Yes, 2 No

    /**
     * One more frame is drawn once the game has ended and nothing animates. Set when the view
     * is created, by a restart and by continuing after a win.
     */
    private var redrawWhenEnded = true

    /** Lays the screen out for a new view size. */
    fun layout(viewWidth: Int, viewHeight: Int, displayWidth: Int, displayHeight: Int, density: Float, measurer: TextMeasurer): PlayScreen {
        val s = PlayScreen(viewWidth, viewHeight, displayWidth, displayHeight, density, columns, rows, measurer)
        screen = s
        return s
    }

    private val game = object : TouchGame {
        override val inputOpen: Boolean get() = controller.snapshot().canMove
        override val awaitingWinChoice: Boolean get() = controller.snapshot().isAwaitingWinChoice
        override val targetActive: Boolean get() = controller.snapshot().state.let { it != 2 && it != 3 }
    }

    /** Screen start: records cleared, the run restored from its own save. */
    fun onStart() {
        controller.restoreOnStart()
        animator.clear()
    }

    /** One fired direction (swipe or D-pad). Moves are taken even under the restart prompt. */
    fun move(direction: Int, nowNs: Long) {
        val gate = controller.snapshot().canMove
        val result = controller.move(direction)
        animator.onSwipe(result, gate, nowNs)
        if (result.moved) host.onGameChanged()
    }

    /** The arrow keys move directly, with no gate of their own. */
    fun key(direction: Int, nowNs: Long) = move(direction, nowNs)

    fun pointerDown(x: Float, y: Float) {
        val s = screen ?: return
        if (restartPrompt) {
            pressedOnPrompt = promptHit(s, x, y)
            return
        }
        touch.down(x, y, s)
    }

    fun pointerMove(x: Float, y: Float, nowNs: Long) {
        if (screen == null || restartPrompt) return
        for (direction in touch.move(x, y, game)) move(direction, nowNs)
    }

    fun pointerUp(x: Float, y: Float, nowNs: Long) {
        val s = screen ?: return
        if (restartPrompt) {
            // The prompt's TextViews are clickable: a press and release on the same one.
            val hit = promptHit(s, x, y)
            if (hit != 0 && hit == pressedOnPrompt) {
                restartPrompt = false
                touch.listening = true
                if (hit == 1) restart(nowNs)
            }
            pressedOnPrompt = 0
            return
        }
        when (touch.up(x, y, s, game)) {
            TouchAction.REFRESH -> {
                if (controller.snapshot().isGameOver) {
                    restart(nowNs)
                } else {
                    // The prompt shows and the view stops listening.
                    restartPrompt = true
                    touch.listening = false
                }
            }
            TouchAction.UNDO -> undo()
            TouchAction.CONTINUE -> {
                controller.continueAfterWin()
                redrawWhenEnded = true
                host.onGameChanged()
            }
            TouchAction.STAR -> host.toggleStar()
            TouchAction.NONE -> Unit
        }
    }

    /** The undo button, which also drops the running animation. */
    fun undo() {
        if (controller.undo()) {
            animator.clear()
            host.onGameChanged()
        }
    }

    /** New game on the running game. */
    private fun restart(nowNs: Long) {
        val tiles = controller.restart()
        animator.onRestart(tiles, nowNs)
        redrawWhenEnded = true
        host.onGameChanged()
    }

    private fun promptHit(s: PlayScreen, x: Float, y: Float): Int {
        fun inside(r: PixelRect) = x >= r.left && x < r.right && y >= r.top && y < r.bottom
        return when {
            inside(s.promptYesRect()) -> 1
            inside(s.promptNoRect()) -> 2
            else -> 0
        }
    }

    /** The state [PlayScreen.draw] shows. */
    fun state(): ScreenState {
        val snap = controller.snapshot()
        return ScreenState(
            board = snap.board,
            score = snap.score,
            highScore = snap.highScore,
            undoCount = controller.availableUndoCount(),
            starred = host.starred,
            inputOpen = snap.canMove,
            awaitingWinChoice = snap.isAwaitingWinChoice,
            gameOver = snap.isGameOver,
            targetActive = snap.state != 2 && snap.state != 3,
            restartPrompt = restartPrompt,
        )
    }

    /**
     * One frame: the panels, tiles and overlay, then the clock advance. [nowNs] is read after the
     * canvas calls. Returns true while another frame is needed.
     */
    fun frame(canvas: ScreenCanvas, nowNs: () -> Long): Boolean {
        val s = screen ?: return false
        val state = state()
        val flag = animator.beginFrame(state.inputOpen)
        s.draw(canvas, state, touch, animator, flag)
        // Another frame while records animate; once more after the game has ended.
        if (animator.endFrame(nowNs())) return true
        if (!controller.snapshot().canMove && redrawWhenEnded) {
            redrawWhenEnded = false
            return true
        }
        return false
    }
}
