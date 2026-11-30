package game2048

import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Party: classic 2048 with weighted special tiles, crumbling walls, capped wildcards and tame bombs. */
class PartyTest {
    private val party = GameRules.GAME_PARTY
    private val wild = GameModifiers.specialTile(GameModifiers.TILE_WILDCARD)
    private val bomb = GameModifiers.specialTile(GameModifiers.TILE_BOMB)
    private val converter = GameModifiers.specialTile(GameModifiers.TILE_CONVERTER)
    private val splitter = GameModifiers.specialTile(GameModifiers.TILE_SPLITTER)
    private fun wall(life: Int) = GameModifiers.specialTileEffect(GameModifiers.TILE_BLOCKER, life)

    @AfterTest
    fun restore() {
        GameRules.configure(GameRules.GAME_2048)
        GameRules.configureModifiers(null)
        UndoJournal.setMaxUndoDepth(0)
    }

    private fun controller(seed: Long = 11): GameController {
        UndoJournal.setMaxUndoDepth(0)
        // The requested modifiers are ignored: Party always plays with its own.
        return GameController().apply {
            newGame(GameConfig(modeId = 0, game = party, seed = seed, modifiers = GameModifiers.defaults()))
        }
    }

    private fun movedBoard(g: GameController, start: IntArray, direction: Int): Pair<IntArray, MoveResult> {
        g.loadBoardForTest(start, 0L)
        val r = g.move(direction)
        val board = g.snapshot().board.copyOf()
        for (s in r.spawnedTiles) board[s.row * 4 + s.column] = 0
        return board to r
    }

    @Test
    fun partyForcesItsOwnSpecialTiles() {
        val m = GameRules.partyModifiers()
        val enabled = (0 until GameModifiers.SPECIAL_TILE_COUNT).filter { m.hasSpecial(it) }.toSet()
        assertEquals(
            setOf(GameModifiers.TILE_WILDCARD, GameModifiers.TILE_BOMB, GameModifiers.TILE_BLOCKER,
                GameModifiers.TILE_CONVERTER, GameModifiers.TILE_SPLITTER),
            enabled,
        )
        assertFalse(m.movableBlockers)
        val g = controller()
        assertEquals(m.encode(), GameModifiers.decode(g.save().metadata.modifiersEncoded).encode())
        assertEquals("Party", GameRules.gameName(party))
    }

    @Test
    fun spawnsAreWeightedSpecialsAndNeverInTheOpening() {
        val counts = IntArray(GameModifiers.SPECIAL_TILE_COUNT)
        var plain = 0
        for (seed in 1L..40L) {
            val g = controller(seed)
            assertTrue(g.snapshot().board.none { GameModifiers.isSpecialTile(it) }, "opening tiles are plain")
            var d = 0
            repeat(150) {
                val r = g.move(d++ % 4)
                for (t in r.spawnedTiles) {
                    if (GameModifiers.isSpecialTile(t.value)) counts[GameModifiers.specialType(t.value)]++
                    else { plain++; assertTrue(t.value == 2 || t.value == 4) }
                }
                if (r.gameOver) return@repeat
            }
        }
        val specials = counts.sum()
        val share = specials.toDouble() / (specials + plain)
        assertTrue(share in 0.04..0.10, "special share $share")
        for (type in counts.indices) {
            if (GameRules.partyWeight(type) == 0) assertEquals(0, counts[type], "type $type never spawns")
            else assertTrue(counts[type] > 0, "type $type spawned")
        }
        assertTrue(counts[GameModifiers.TILE_WILDCARD] > counts[GameModifiers.TILE_BOMB], "wildcards are the most common")
    }

    @Test
    fun spawnedWallsCarryTheirLifeAndCrumble() {
        // Weights 5 Wild, 2 Bomb, 2 Wall, 1 Converter, 1 Splitter: draws in [7/11, 9/11) are walls.
        assertEquals(wall(GameRules.PARTY_BLOCKER_LIFE), GameRules.partySpecialTile(0.75))
        assertEquals("Wall 10", GameRules.tileLabel(party, GameRules.partySpecialTile(0.75)))
        val g = controller()
        val start = IntArray(16)
        start[0] = wall(2); start[4] = 2; start[15] = 1024
        // Each real move ticks the wall down; at 0 it is gone.
        g.loadBoardForTest(start.copyOf(), 0L)
        assertEquals("Wall 2", GameRules.tileLabel(party, g.snapshot().board[0]))
        assertTrue(g.move(2).moved) // away from index 0 along rows: the 2 and 1024 move, the wall stays
        assertEquals(wall(1), g.snapshot().board[0])
        assertEquals("Wall 1", GameRules.tileLabel(party, wall(1)))
        val r = (0 until 4).map { g.move(it) }.first { it.moved }
        assertFalse(GameModifiers.isSpecialTile(g.snapshot().board[0]) && GameModifiers.specialType(g.snapshot().board[0]) == GameModifiers.TILE_BLOCKER,
            "the wall crumbled: ${g.snapshot().board.toList()} after ${r.motions}")
    }

    @Test
    fun wildcardsDoubleTilesUpTo256Only() {
        val opts = GameRules.partyModifiers()
        assertTrue(GameRules.canMerge(party, opts, wild, 256))
        assertEquals(512, GameRules.mergeResult(party, opts, 256, wild))
        assertFalse(GameRules.canMerge(party, opts, wild, 512))
        // Classic wildcards have no cap.
        val classic = GameModifiers.builder().enableSpecial(GameModifiers.TILE_WILDCARD, true).build()
        assertTrue(GameRules.canMerge(GameRules.GAME_2048, classic, wild, 512))
        assertEquals("Wild", GameRules.tileLabel(party, wild))
    }

    @Test
    fun bombsClearWallsAndSmallTilesBesideThemAndScoreNothing() {
        val g = controller()
        // Row 1 (cells 4..7): the bomb at 5 slides into the 8 at 4. Around cell 4: 0 above (2), 8 below (64),
        // 5 right (where the bomb was). Diagonal 1 and 9 survive; a 128 below at 8 would survive too.
        val start = IntArray(16)
        start[4] = 8; start[5] = bomb
        start[0] = 32; start[8] = wall(5); start[1] = 2; start[9] = 16; start[15] = 128
        val (board, r) = movedBoard(g, start.copyOf(), 0)
        assertEquals(8, board[4], "the tile the bomb hit stays")
        assertEquals(0, board[0], "orthogonal 32 cleared")
        assertEquals(0, board[8], "orthogonal wall cleared")
        assertEquals(2, board[1], "diagonals are safe")
        assertEquals(16, board[9], "diagonals are safe")
        assertEquals(0L, r.scoreGained)
        // A big neighbour survives.
        val big = IntArray(16)
        big[4] = 8; big[5] = bomb; big[0] = 128; big[15] = 2
        val (after, _) = movedBoard(g, big, 0)
        assertEquals(128, after[0])
    }

    @Test
    fun converterAndSplitter() {
        val opts = GameRules.partyModifiers()
        assertEquals(4, GameRules.mergeResult(party, opts, 2, converter))
        assertFalse(GameRules.canMerge(party, opts, converter, 4))
        assertEquals("2→4", GameRules.tileLabel(party, converter))
        assertEquals("Split", GameRules.tileLabel(party, splitter))
        val g = controller()
        val start = IntArray(16)
        start[0] = 64; start[1] = splitter; start[15] = 2
        val (board, r) = movedBoard(g, start, 0)
        assertEquals(2, board.count { it == 32 }, "64 split into two 32s: ${board.toList()}")
        assertEquals(0L, r.scoreGained)
    }

    @Test
    fun liveLoopResolverAndJournalAgree() {
        val random = Random(4242)
        val opts = GameRules.partyModifiers()
        val values = intArrayOf(0, 0, 0, 0, 2, 2, 4, 8, 16, 64, 128, 256, 512, wild, bomb, converter, splitter, wall(1), wall(4))
        var effects = 0
        repeat(600) {
            val start = IntArray(16) { values[random.nextInt(values.size)] }
            val direction = random.nextInt(4)
            val (live, result) = movedBoard(controller(), start.copyOf(), direction)
            val resolved = GameRules.moveWithFixedBlockers(start, 4, 4, direction, party, opts)
            assertEquals(!resolved.contentEquals(start), result.moved, "moved, start ${start.toList()} dir $direction")
            if (!result.moved) return@repeat
            GameRules.resolveBoardEffects(resolved, 4, 4, party, opts)
            assertEquals(resolved.toList(), live.toList(), "resolver, start ${start.toList()} dir $direction")
            GameRules.configure(party)
            GameRules.configureModifiers(opts)
            val replay = start.copyOf()
            val outcome = UndoJournal(4, 4).applyMove(replay, direction)
            assertEquals(live.toList(), replay.toList(), "journal, start ${start.toList()} dir $direction")
            assertEquals(result.scoreGained, outcome.scoreGained, "journal score, start ${start.toList()}")
            if (start.any { it == bomb || it == splitter } && result.motions.any { it.merged }) effects++
        }
        assertTrue(effects > 30, "bombs and splitters exercised: $effects")
    }

    @Test
    fun undoReplayAndSaveLoadGiveTheSameGame() {
        val g = controller(99)
        val route = List(120) { (it * 7 + it / 5) % 4 }
        val first = route.map { g.move(it) }.filter { it.moved }.map { r -> r.spawnedTiles.map { Triple(it.row, it.column, it.value) } }
        assertTrue(first.flatten().any { GameModifiers.isSpecialTile(it.third) }, "the route saw a special")
        val end = g.snapshot().board.copyOf()
        repeat(first.size) { assertTrue(g.undo()) }
        val again = route.map { g.move(it) }.filter { it.moved }.map { r -> r.spawnedTiles.map { Triple(it.row, it.column, it.value) } }
        assertEquals(first, again)
        assertTrue(end.contentEquals(g.snapshot().board))
        // A save written without modifiers (as the Android store does) still loads as Party.
        val save = g.save()
        val stripped = save.copy(metadata = save.metadata.copy(modifiersEncoded = GameModifiers.defaults().encode()))
        val resumed = GameController().also { it.load(stripped) }
        assertTrue(end.contentEquals(resumed.snapshot().board))
        fun spawns(r: MoveResult) = r.spawnedTiles.map { Triple(it.row, it.column, it.value) }
        for (d in listOf(0, 1, 2, 3, 0, 1)) assertEquals(spawns(g.move(d)), spawns(resumed.move(d)))
        assertTrue(g.snapshot().board.contentEquals(resumed.snapshot().board))
    }
}
