package game2048

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Tests for [MoveResult.motions]. Expected motion lists are derived from the move rules, not from
 * engine output:
 *
 * - Direction indices: 0 = (row 0, col -1), 1 = (row +1), 2 = (col +1), 3 = (row -1).
 * - Traversal: rows ascending, reversed for direction 1; columns ascending, reversed for
 *   direction 2. Each tile is visited once, nearest the edge first.
 * - Slide: the tile goes to the last empty cell before the blocker. Record
 *   (dest, type 0, 100 ms, delay 0, src).
 * - Merge: the blocker must be a tile with the merge value and no earlier merge
 *   this move. The moving tile goes to the blocker's cell. Records: slide `(type 0, delay 0)` from the
 *   source, then merge grow `(type 1, delay 100 ms)` at the destination.
 * - A tile that does not move still gets a zero-length slide record (the record comes before the
 *   changed test), and so does every tile of a blocked move. The engine lists them too (source =
 *   destination): they keep a stationary merge partner visible.
 */
class MoveMotionTest {

    @AfterTest
    fun resetStatics() {
        GameRules.configure(GameRules.GAME_2048)
        GameRules.configureModifiers(null)
    }

    private val noSpawn: GameModifiers =
        GameModifiers.builder().enableSpawnModifier(GameModifiers.SPAWN_NONE, true).build()

    private fun scripted(game: Int, board: IntArray, modifiers: GameModifiers = noSpawn): GameController {
        val c = GameController()
        c.newGame(GameConfig(modeId = 4, game = game, modifiers = modifiers, seed = 7L))
        c.loadBoardForTest(board, 0L, GameController.STATE_PLAYING)
        return c
    }

    private fun row0(vararg v: Int): IntArray {
        val b = IntArray(16)
        for (i in v.indices) b[i] = v[i]
        return b
    }

    private fun motion(src: Int, dst: Int, merged: Boolean) = TileMotion(src, dst, merged)

    /**
     * Replays the motions on the pre-move occupancy, in order, then adds the spawns. Each tile appears
     * once: a source must be occupied and is emptied, a slide needs an empty destination, and a merge
     * needs an occupied destination (the blocker). The result must match the final board's occupancy.
     */
    private fun assertExplained(pre: IntArray, motions: List<TileMotion>, spawns: List<SpawnedTile>, post: IntArray, columns: Int) {
        val occupied = BooleanArray(pre.size) { pre[it] != 0 }
        for (m in motions) {
            assertTrue(occupied[m.sourceCell], "motion source ${m.sourceCell} is empty when it moves")
            occupied[m.sourceCell] = false
            if (m.merged) {
                assertTrue(occupied[m.destinationCell], "merge destination ${m.destinationCell} has no blocker")
            } else {
                assertFalse(occupied[m.destinationCell], "slide destination ${m.destinationCell} is occupied")
                occupied[m.destinationCell] = true
            }
        }
        for (s in spawns) {
            val cell = s.row * columns + s.column
            assertFalse(occupied[cell], "spawn cell $cell is occupied")
            occupied[cell] = true
        }
        for (i in post.indices) assertEquals(post[i] != 0, occupied[i], "occupancy of cell $i")
    }

    @Test
    fun classicSlidesInTraversalOrder() {
        // [0,2,0,4] left. y=1 (2) slides to y=0 (1 -> 0). y=3 (4) passes the empty y=2 and stops at y=1
        // (blocker 2 at y=0 is not a 4, so no merge): slide 3 -> 1. Final [2,4,0,0].
        val c = scripted(GameRules.GAME_2048, row0(0, 2, 0, 4))
        val r = c.move(0)
        assertTrue(r.moved)
        assertEquals(listOf(motion(1, 0, false), motion(3, 1, false)), r.motions.map { it.copy(tileValue = 0) })
        assertContentEquals(row0(2, 4, 0, 0), c.snapshot().board)
    }

    @Test
    fun classicMergeWithAnEarlierSlideIntoTheSameCell() {
        // [0,2,2,0] left. Loop order: y=1 (2) slides to y=0, record slide 1 -> 0 (type 0, delay 0).
        // y=2 (2) finds blocker 2 at y=0 with the same value: merge into y=0. Records: slide 2 -> 0
        // (type 0, delay 0, merged), then merge grow at y=0 (type 1, delay 100 ms). Final [4,0,0,0].
        val c = scripted(GameRules.GAME_2048, row0(0, 2, 2, 0))
        val r = c.move(0)
        assertEquals(listOf(motion(1, 0, false), motion(2, 0, true)), r.motions.map { it.copy(tileValue = 0) })
        assertContentEquals(row0(4, 0, 0, 0), c.snapshot().board)
    }

    @Test
    fun classicSingleMergeRecordsSlideIntoBlockerCell() {
        // [2,2,0,0] left: y=0 is at the edge and stays put: zero-length slide 0 -> 0. y=1 merges into
        // y=0: slide 1 -> 0, merged.
        val c = scripted(GameRules.GAME_2048, row0(2, 2, 0, 0))
        val r = c.move(0)
        assertEquals(listOf(motion(0, 0, false), motion(1, 0, true)), r.motions.map { it.copy(tileValue = 0) })
        assertContentEquals(row0(4, 0, 0, 0), c.snapshot().board)
    }

    @Test
    fun threesOneCellMoveSlidesOnlyOneCell() {
        // Threes (h.i single-cell branch): the 3 at y=2 steps to the empty y=1 and stops. One record: 2 -> 1.
        val c = scripted(GameRules.GAME_THREES, row0(0, 0, 3, 0))
        val r = c.move(0)
        assertEquals(listOf(motion(2, 1, false)), r.motions.map { it.copy(tileValue = 0) })
        assertContentEquals(row0(0, 3, 0, 0), c.snapshot().board)
    }

    @Test
    fun threesMergeIntoTheNextCell() {
        // [1,2,0,0] left: the 1 at y=0 stays put (zero-length slide). The 2 at y=1 has blocker 1 at y=0
        // (1+2 = 3 merges in Threes): merge into y=0.
        val c = scripted(GameRules.GAME_THREES, row0(1, 2, 0, 0))
        val r = c.move(0)
        assertEquals(listOf(motion(0, 0, false), motion(1, 0, true)), r.motions.map { it.copy(tileValue = 0) })
        assertContentEquals(row0(3, 0, 0, 0), c.snapshot().board)
    }

    @Test
    fun blockedMoveListsAZeroLengthSlidePerTile() {
        // [2,4,8,16] left: every tile is blocked and none merges. The loop still records a zero-length
        // slide for each tile, in traversal order, and nothing moves.
        val board = row0(2, 4, 8, 16)
        val c = scripted(GameRules.GAME_2048, board)
        val r = c.move(0)
        assertFalse(r.moved)
        assertEquals((0..3).map { motion(it, it, false) }, r.motions.map { it.copy(tileValue = 0) })
        assertTrue(r.spawnedTiles.isEmpty())
        assertContentEquals(board, c.snapshot().board)
    }

    /**
     * Random play in the four classic-rule modes. Blackjack is excluded: its motion descriptors
     * (BlackjackRules.move) record only the last card of a sum-21 run, so they do not explain every
     * tile.
     */
    @Test
    fun classicModesExplainTheirFinalBoard() {
        val games = listOf(
            GameRules.GAME_2048, GameRules.GAME_THREES, GameRules.GAME_FIBONACCI, GameRules.GAME_NEGATIVE,
        )
        for (game in games) {
            for (seed in 1L..6L) {
                val c = GameController()
                c.newGame(GameConfig(modeId = 4, game = game, seed = seed))
                var guard = 0
                while (guard++ < 300) {
                    val snap = c.snapshot()
                    if (snap.state != GameController.STATE_PLAYING) break
                    val pre = snap.board.copyOf()
                    val r = c.move((guard * 7 + seed.toInt()) % 4)
                    val post = c.snapshot().board
                    try {
                        assertExplained(pre, r.motions, r.spawnedTiles, post, snap.columns)
                    } catch (e: AssertionError) {
                        throw AssertionError("game=$game seed=$seed guard=$guard motions=${r.motions} pre=${pre.toList()} post=${post.toList()} spawns=${r.spawnedTiles.map { "${it.row},${it.column}=${it.value}" }}: ${e.message}", e)
                    }
                    if (!r.moved) continue
                }
            }
        }
    }
}
