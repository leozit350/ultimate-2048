package game2048

import kotlin.math.abs

/** What a finished touch asks for (the `ACTION_UP` branch). */
enum class TouchAction {
    NONE,

    /** New-game button: a new game when the game is over, else the restart prompt. */
    REFRESH,

    /** Undo button. */
    UNDO,

    /** Tap on the board while the win prompt says "Tap to Continue". */
    CONTINUE,

    /** Star button: toggles the saved run's star. */
    STAR,
}

/** The game predicates the touch listener reads. */
interface TouchGame {
    /** Moves are accepted. */
    val inputOpen: Boolean

    /** The win prompt is up. */
    val awaitingWinChoice: Boolean

    /** The win target is still active (state is not 2 or 3). */
    val targetActive: Boolean
}

/**
 * The game screen's touch handling: swipe recognition, the button hit tests and the pressed flags
 * the screen draws.
 *
 * Coordinates are view pixels. Thresholds are raw pixels, not scaled by density.
 *
 * Swipe recognition, per `ACTION_MOVE` while input is open and the touch did not start on a button:
 * - `dx`, `dy` against the previous point. A reversal on an axis (`|e + dx| < |e| + |dx|`) by more than
 *   10 px, away from the anchor on that axis, moves the anchor to the current point, sets the run value
 *   to `dx` (or `dy`) and resets the direction memory `k` to the last fired direction `l`.
 * - A run value of 0 takes the current delta. Run values are never accumulated.
 * - Once the point has left the anchor and nothing fired yet in this touch: Down, then Up, then Right,
 *   then Left are tested. Down/Up need `dy >= 25` (or `<= -25`) with `|dy| >= |dx|`, or 250 px from
 *   the anchor; Right/Left the same on x. A direction fires only if its prime (2, 3, 5, 7) does not
 *   divide `k`; firing multiplies it in. One vertical and one horizontal direction can both fire in the
 *   same event. After a fire the anchor moves to the current point and the touch fires no more.
 * - With input closed, or on a touch that started on a button, a move only updates the previous point.
 */
class PlayTouch {
    /** False while the restart prompt is up. Every event is then ignored. */
    var listening: Boolean = true

    // Pressed flags. Every button starts drawn pressed until the first touch ends.
    /** New-game button pressed. */
    var refreshPressed: Boolean = true
        private set

    /** Undo button pressed. */
    var undoPressed: Boolean = true
        private set

    /** The unused area below the board at the new-game button's x. */
    var lowerPressed: Boolean = true
        private set

    /** Star button pressed. */
    var starPressed: Boolean = true
        private set

    /** Share button pressed (that button is not drawn). */
    var sharePressed: Boolean = true
        private set

    private var c = 0f // current x
    private var d = 0f // current y
    private var e = 0f // x run value
    private var f = 0f // y run value
    private var g = 0f // previous x
    private var h = 0f // previous y
    private var i = 0f // anchor x
    private var j = 0f // anchor y
    private var k = 1 // product of the primes of the directions fired since the anchor
    private var l = 1 // prime of the last direction fired
    private var m = false // a direction fired in this touch
    private var n = false // the touch started on a button

    /** `ACTION_DOWN`. */
    fun down(x: Float, y: Float, screen: PlayScreen) {
        if (!listening) return
        c = x
        d = y
        i = c
        j = d
        g = c
        h = d
        e = 0f
        f = 0f
        m = false
        n = onSquare(screen.newGameLeft, screen.buttonTop, screen) || onSquare(screen.undoLeft, screen.buttonTop, screen) ||
            onStar(screen)
        when {
            onSquare(screen.newGameLeft, screen.buttonTop, screen) -> refreshPressed = true
            onSquare(screen.undoLeft, screen.buttonTop, screen) -> undoPressed = true
            onSquare(screen.newGameLeft, screen.lowerTop, screen) -> lowerPressed = true
            onStar(screen) -> starPressed = true
        }
    }

    /**
     * `ACTION_MOVE`. Returns the directions fired by this event, in firing order (0 up, 1 right,
     * 2 down, 3 left). The platform makes one move per direction, in order.
     */
    fun move(x: Float, y: Float, game: TouchGame): List<Int> {
        if (!listening) return emptyList()
        c = x
        d = y
        if (!game.inputOpen || n) {
            g = c
            h = d
            return emptyList()
        }
        val dx = c - g
        if (abs(e + dx) < abs(e) + abs(dx) && abs(dx) > 10f && abs(c - i) > 0f) {
            i = c
            j = d
            e = dx
            k = l
        }
        if (e == 0f) e = dx
        val dy = d - h
        if (abs(f + dy) < abs(f) + abs(dy) && abs(dy) > 10f && abs(d - j) > 0f) {
            i = c
            j = d
            f = dy
            k = l
        }
        if (f == 0f) f = dy

        var fired: MutableList<Int>? = null
        if (distanceSquared() > 0f && !m) {
            // A matching direction already in k falls through to the opposite test (`:cond_9`, `:cond_f`).
            if (((dy >= 25f && abs(dy) >= abs(dx)) || d - j >= 250f) && k % 2 != 0) {
                k *= 2
                l = 2
                fired = mutableListOf(2)
            } else if (((dy <= -25f && abs(dy) >= abs(dx)) || d - j <= -250f) && k % 3 != 0) {
                k *= 3
                l = 3
                fired = mutableListOf(0)
            }
            if (((dx >= 25f && abs(dx) >= abs(dy)) || c - i >= 250f) && k % 5 != 0) {
                k *= 5
                l = 5
                (fired ?: mutableListOf<Int>().also { fired = it }).add(1)
            } else if (((dx <= -25f && abs(dx) >= abs(dy)) || c - i <= -250f) && k % 7 != 0) {
                k *= 7
                l = 7
                (fired ?: mutableListOf<Int>().also { fired = it }).add(3)
            }
            if (fired != null) {
                m = true
                i = c
                j = d
            }
        }
        g = c
        h = d
        return fired ?: emptyList()
    }

    /** `ACTION_UP`. Returns the button action of this touch. Every pressed flag is cleared after it. */
    fun up(x: Float, y: Float, screen: PlayScreen, game: TouchGame): TouchAction {
        if (!listening) return TouchAction.NONE
        c = x
        d = y
        k = 1
        l = 1
        var action = TouchAction.NONE
        if (!m) {
            action = when {
                onSquare(screen.newGameLeft, screen.buttonTop, screen) -> TouchAction.REFRESH
                onSquare(screen.undoLeft, screen.buttonTop, screen) -> TouchAction.UNDO
                // The area under the board has no action.
                onSquare(screen.newGameLeft, screen.lowerTop, screen) -> TouchAction.NONE
                game.awaitingWinChoice && game.targetActive && withinMoves(3, screen) &&
                    within(screen.layout.frameLeft.toFloat(), c, screen.layout.frameRight.toFloat()) &&
                    within(screen.layout.frameTop.toFloat(), d, screen.layout.frameBottom.toFloat()) -> TouchAction.CONTINUE
                onStar(screen) -> TouchAction.STAR
                else -> TouchAction.NONE
            }
        }
        refreshPressed = false
        undoPressed = false
        lowerPressed = false
        starPressed = false
        sharePressed = false
        return action
    }

    /** Squared distance of the current point from the anchor. */
    private fun distanceSquared(): Float = (c - i) * (c - i) + (d - j) * (d - j)

    /** The point stayed within `sqrt(times) * M` of the anchor. */
    private fun withinMoves(times: Int, screen: PlayScreen): Boolean =
        distanceSquared() <= (screen.buttonSize * screen.buttonSize * times).toFloat()

    /** A square button of side `M` at ([left], [top]). */
    private fun onSquare(left: Int, top: Int, screen: PlayScreen): Boolean =
        withinMoves(1, screen) &&
            within(left.toFloat(), c, (left + screen.buttonSize).toFloat()) &&
            within(top.toFloat(), d, (top + screen.buttonSize).toFloat())

    /** The star button; both the anchor and the current point must be on it. */
    private fun onStar(screen: PlayScreen): Boolean {
        val r = screen.starRect
        return distanceSquared() <= screen.starWidth.toFloat() &&
            within(r.left.toFloat(), c, r.right.toFloat()) && within(r.top.toFloat(), d, r.bottom.toFloat()) &&
            within(r.left.toFloat(), i, r.right.toFloat()) && within(r.top.toFloat(), j, r.bottom.toFloat())
    }

    /** `a <= b <= c`. */
    private fun within(a: Float, b: Float, c: Float): Boolean = a <= b && b <= c
}
