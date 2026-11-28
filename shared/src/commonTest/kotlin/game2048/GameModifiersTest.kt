package game2048

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** GameModifiers checks that need no journal. */
class GameModifiersTest {

    @AfterTest
    fun resetRules() {
        GameRules.configure(GameRules.GAME_2048)
        GameRules.configureModifiers(null)
    }

    @Test
    fun specialOptionsSurviveSerialization() {
        val configured = GameModifiers.builder()
            .enableSpecial(GameModifiers.TILE_BOMB, true)
            .enableSpecial(GameModifiers.TILE_BLOCKER, true)
            .allowNonstandardResults(true).movableBlockers(true)
            .addAmount(7).multiplier(3).converter(5, 21).splitterParts(4)
            .enableSpawnModifier(GameModifiers.SPAWN_MULTIPLE, true)
            .enableSpawnModifier(GameModifiers.SPAWN_WEIGHTED, true)
            .spawnsPerMove(3).spawnValues(intArrayOf(1, 3, 9), intArrayOf(60, 30, 10))
            .build()
        val restored = GameModifiers.decode(configured.encode())
        assertEquals(configured.specialMask, restored.specialMask)
        assertTrue(restored.allowNonstandardResults && restored.movableBlockers)
        assertEquals(7, restored.addAmount)
        assertEquals(3, restored.multiplier)
        assertEquals(5, restored.converterFrom)
        assertEquals(21, restored.converterTo)
        assertEquals(4, restored.splitterParts)
        assertEquals(configured.spawnMask, restored.spawnMask)
        assertEquals(3, restored.spawnsPerMove)
        assertTrue(restored.spawnValues.contentEquals(intArrayOf(1, 3, 9)))
        assertTrue(restored.spawnWeights.contentEquals(intArrayOf(60, 30, 10)))
    }

    @Test
    fun defaultEncodingFieldOrder() {
        // Golden value: GM_DEFAULT_ENCODE
        assertEquals(
            "1|0|0|0|2|2|2|2|4|2|0|2|64|5|1|5|2|50|5|5|1|50|1,2,4|70,20,10",
            GameModifiers.defaults().encode(),
        )
    }

    @Test
    fun specialTileEncodingAndTypeLookup() {
        assertTrue(
            GameModifiers.isSpecialTile(GameModifiers.specialTile(GameModifiers.TILE_BOMB)) &&
                GameModifiers.specialType(GameModifiers.specialTile(GameModifiers.TILE_BOMB)) ==
                GameModifiers.TILE_BOMB &&
                !GameModifiers.isSpecialTile(0x40000020),
        )
        assertEquals(0x40000000 or 8, GameModifiers.specialTile(GameModifiers.TILE_BLOCKER))
        assertFailsWith<IllegalArgumentException> { GameModifiers.specialTile(12) }
        assertFailsWith<IllegalArgumentException> { GameModifiers.specialTileEffect(GameModifiers.TILE_BOMB, 0) }
        assertFailsWith<IllegalArgumentException> { GameModifiers.specialTileEffect(GameModifiers.TILE_BOMB, 0x01000000) }
        val effect = GameModifiers.specialTileEffect(GameModifiers.TILE_SPLITTER, 0x00ffffff)
        assertEquals(0x00ffffff, GameModifiers.specialPayload(effect))
        assertEquals(GameModifiers.TILE_SPLITTER, GameModifiers.specialType(effect))
    }

    @Test
    fun signedValueTileRoundTripAndRange() {
        val negativeTwo = GameModifiers.signedValueTile(-2)
        assertTrue(GameModifiers.isSignedValueTile(negativeTwo))
        assertEquals(-2, GameModifiers.signedValue(negativeTwo))
        assertEquals(7, GameModifiers.signedValue(GameModifiers.signedValueTile(7)))
        assertEquals(0, GameModifiers.signedValue(8))
        assertFailsWith<IllegalArgumentException> { GameModifiers.signedValueTile(0x08000000) }
        assertFailsWith<IllegalArgumentException> { GameModifiers.signedValueTile(-0x08000000) }
    }

    @Test
    fun incompatibleSpawnCombinationsAreExplained() {
        assertNotNull(
            GameModifiers.builder().enableSpawnModifier(GameModifiers.SPAWN_NONE, true)
                .enableSpawnModifier(GameModifiers.SPAWN_MULTIPLE, true).build()
                .incompatibility(GameModifiers.SPAWN_NONE),
        )
        assertNotNull(
            GameModifiers.builder().enableSpawnModifier(GameModifiers.SPAWN_FIXED, true)
                .enableSpawnModifier(GameModifiers.SPAWN_VALUE_LIST, true).build()
                .incompatibility(GameModifiers.SPAWN_VALUE_LIST),
        )
        assertNotNull(
            GameModifiers.builder().enableSpawnModifier(GameModifiers.SPAWN_WEIGHTED, true).build()
                .incompatibility(GameModifiers.SPAWN_WEIGHTED),
        )
        assertNotNull(GameModifiers.defaults().incompatibility(GameModifiers.SPAWN_SPECIAL))
        assertNull(GameModifiers.defaults().incompatibility(GameModifiers.SPAWN_MULTIPLE))
        assertEquals("Unknown spawn modifier", GameModifiers.defaults().incompatibility(99))
    }

    @Test
    fun malformedEncodingFallsBackToDefaults() {
        assertEquals(0, GameModifiers.decode("broken").specialMask)
        assertEquals(GameModifiers.defaults().encode(), GameModifiers.decode(null).encode())
        assertEquals(GameModifiers.defaults().encode(), GameModifiers.decode("").encode())
        assertEquals(GameModifiers.defaults().encode(), GameModifiers.decode("2|0|0").encode())
        val badNumber = GameModifiers.defaults().encode().replaceFirst("|0|0|0|2|", "|x|0|0|2|")
        assertEquals(GameModifiers.defaults().encode(), GameModifiers.decode(badNumber).encode())
    }

    @Test
    fun listParsingDropsTrailingEmptyFields() {
        val base = GameModifiers.defaults().encode()
        // Splitting drops trailing empty fields, so "1,3," parses as [1, 3].
        val trailingComma = base.replace("|1,2,4|70,20,10", "|1,3,|5,5")
        val parsed = GameModifiers.decode(trailingComma)
        assertTrue(parsed.spawnValues.contentEquals(intArrayOf(1, 3)))
        assertTrue(parsed.spawnWeights.contentEquals(intArrayOf(5, 5)))
    }

    @Test
    fun builderCleansRangesAndLists() {
        assertEquals(2, GameModifiers.builder().addAmount(0).build().addAmount)
        assertEquals(1_000_000, GameModifiers.builder().addAmount(2_000_000).build().addAmount)
        assertEquals(50, GameModifiers.builder().negativePercent(150).build().negativePercent)
        assertEquals(8, GameModifiers.builder().splitterParts(9).build().splitterParts)
        assertEquals(2, GameModifiers.builder().splitterParts(1).build().splitterParts)
        val dedup = GameModifiers.builder().spawnValues(intArrayOf(2, 2, 0, 4), null).build()
        assertTrue(dedup.spawnValues.contentEquals(intArrayOf(2, 4)))
        assertTrue(dedup.spawnWeights.contentEquals(intArrayOf(1, 1)))
        val empty = GameModifiers.builder().spawnValues(IntArray(0), IntArray(0)).build()
        assertTrue(empty.spawnValues.contentEquals(intArrayOf(1, 2, 4)))
        assertEquals("×2", GameModifiers.specialName(GameModifiers.TILE_DOUBLE))
        assertEquals("Unknown", GameModifiers.specialName(99))
    }

    @Test
    fun toBuilderKeepsEveryField() {
        val original = GameModifiers.builder().enableSpecial(GameModifiers.TILE_SPLITTER, true)
            .splitterParts(3).spawnValues(intArrayOf(5), intArrayOf(9)).build()
        val copy = original.toBuilder().build()
        assertEquals(original.encode(), copy.encode())
        assertFalse(copy.hasSpecial(GameModifiers.TILE_BOMB))
        assertTrue(copy.hasSpecial(GameModifiers.TILE_SPLITTER))
    }
}
