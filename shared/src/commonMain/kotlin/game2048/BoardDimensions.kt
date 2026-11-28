package game2048

/** Encodes independent horizontal columns and vertical rows as a mode id. */
object BoardDimensions {
    /** Square boards keep their single-digit mode ids. */
    fun modeFor(columns: Int, rows: Int): Int {
        checkDimension(columns)
        checkDimension(rows)
        if (columns == rows && isLegacySquareSize(columns)) return columns
        return columns * 10 + rows
    }

    fun isLegacySquareMode(mode: Int): Boolean = isLegacySquareSize(mode)

    /** Non-classic dimensions use a two-digit mode: tens=columns, ones=rows. */
    fun isCustomMode(mode: Int): Boolean =
        mode / 10 >= 2 && mode / 10 <= 8 && mode % 10 >= 2 && mode % 10 <= 8

    /** First grid index is horizontal (columns). */
    fun columnsForMode(mode: Int): Int {
        if (isLegacySquareMode(mode)) return mode
        return if (isCustomMode(mode)) mode / 10 else 4
    }

    /** Second grid index is vertical (rows). */
    fun rowsForMode(mode: Int): Int {
        if (isLegacySquareMode(mode)) return mode
        return if (isCustomMode(mode)) mode % 10 else 4
    }

    /** The visual scale of the smallest square that fits both dimensions. */
    fun visualMode(mode: Int): Int {
        val largest = maxOf(columnsForMode(mode), rowsForMode(mode))
        if (largest <= 3) return 3
        if (largest <= 4) return 4
        if (largest <= 5) return 5
        if (largest <= 6) return 6
        return 8
    }

    fun preferencesName(mode: Int): String {
        if (isCustomMode(mode)) {
            return "TileMode_" + columnsForMode(mode) + "x" + rowsForMode(mode)
        }
        return "TileMode_" + columnsForMode(mode)
    }

    private fun isLegacySquareSize(size: Int): Boolean =
        size == 3 || size == 4 || size == 5 || size == 6 || size == 8

    private fun checkDimension(value: Int) {
        if (value < 2 || value > 8) throw IllegalArgumentException("Board dimensions must be 2–8")
    }
}
