package game2048

/**
 * Engine-neutral description of one tile motion, used for animation.
 *
 * A motion is a slide from [sourceCell] to [destinationCell] (row-major indices). When [merged] is true
 * the tile merges into the tile at [destinationCell]: the slide is followed by a merge grow there
 * ([BoardAnimator]). A motion with equal source and destination adds no slide record.
 *
 * A deletion (Negative Positive: equal opposites cancel) has [merged] false and a nonzero
 * [deletedValue]: the moving tile, [deletedValue], slides onto [deletedPartner] at [destinationCell]
 * and both vanish, leaving the cell empty. [BoardAnimator] draws them from these values, since the
 * board no longer holds either tile.
 *
 * An Elements conversion is a motion with equal source and destination and [merged] true at the
 * converted tile's cell, with [tileValue] its value before the conversion: it shows its old element
 * during the slide and pops into the new one with the merge grow.
 *
 * Classic moves produce these in move order ([MoveResult.motions]); Blackjack produces them through
 * `BlackjackRules.move`.
 */
data class TileMotion(
    val sourceCell: Int,
    val destinationCell: Int,
    val merged: Boolean,
    val deletedValue: Int = 0,
    val deletedPartner: Int = 0,
    /**
     * The value this tile had before the move, or 0 when unknown. Every mode sets it, so a sliding tile
     * is drawn with its own value and a merging pair never shows the result until the merge grow
     * ([BoardAnimator]). 0 (motions built without it) falls back to the cell's current value.
     */
    val tileValue: Int = 0,
) {
    val deleted: Boolean get() = deletedValue != 0

    init {
        require(sourceCell >= 0 && destinationCell >= 0) {
            "Tile motion cells must be nonnegative"
        }
    }
}
