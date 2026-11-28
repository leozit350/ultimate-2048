package com.example.game2048.app.engine

import game2048.BoardDimensions
import game2048.GameRules
import game2048.SeededRandom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GameSetupTest {

    @Test
    fun width_maps_to_columns_and_height_to_rows() {
        val config = GameSetup.toConfig(SetupChoice(width = 5, height = 3), entropy = { 9L })
        assertEquals(5, config.columns)
        assertEquals(3, config.rows)
        assertEquals(BoardDimensions.modeFor(5, 3), config.boardMode)
    }

    @Test
    fun unseeded_game_takes_entropy_and_is_not_marked_seeded() {
        val config = GameSetup.toConfig(SetupChoice(seedOption = SeedOption.RANDOM_SEED), entropy = { 424242L })
        assertEquals(424242L, config.seed)
        assertFalse(config.seeded)
        assertEquals(SeededRandom.RNG_BOARD, config.rngMode)
    }

    @Test
    fun random_option_rolls_every_tile_fresh() {
        val config = GameSetup.toConfig(SetupChoice(seedOption = SeedOption.RANDOM, seedText = "5"), entropy = { 8L })
        assertEquals(8L, config.seed)
        assertFalse(config.seeded)
        assertEquals(SeededRandom.RNG_FRESH, config.rngMode)
    }

    @Test
    fun set_seed_needs_a_seed() {
        assertThrows(IllegalArgumentException::class.java) {
            GameSetup.toConfig(SetupChoice(seedOption = SeedOption.SET, seedText = "  "), entropy = { 1L })
        }
    }

    @Test
    fun typed_seed_is_used_verbatim_including_negative_values() {
        val config = GameSetup.toConfig(SetupChoice(seedOption = SeedOption.SET, seedText = " -77 "), entropy = { 1L })
        assertEquals(-77L, config.seed)
        assertTrue(config.seeded)
    }

    @Test
    fun invalid_seed_text_is_rejected() {
        assertThrows(IllegalArgumentException::class.java) {
            GameSetup.toConfig(SetupChoice(seedOption = SeedOption.SET, seedText = "abc"), entropy = { 1L })
        }
    }

    @Test
    fun out_of_range_size_is_rejected() {
        assertThrows(IllegalArgumentException::class.java) {
            GameSetup.toConfig(SetupChoice(width = 9, height = 4), entropy = { 1L })
        }
        assertThrows(IllegalArgumentException::class.java) {
            GameSetup.toConfig(SetupChoice(width = 4, height = 1), entropy = { 1L })
        }
    }

    @Test
    fun spawn_mode_only_applies_to_2048() {
        val threes = GameSetup.toConfig(
            SetupChoice(gameType = GameRules.GAME_THREES, spawnMode = SeededRandom.MODE_FOUR_EVERY_FIFTH),
            entropy = { 1L },
        )
        assertEquals(SeededRandom.MODE_RANDOM, threes.spawnMode)
        val classic = GameSetup.toConfig(
            SetupChoice(gameType = GameRules.GAME_2048, spawnMode = SeededRandom.MODE_FOUR_EVERY_FIFTH),
            entropy = { 1L },
        )
        assertEquals(SeededRandom.MODE_FOUR_EVERY_FIFTH, classic.spawnMode)
    }

    @Test
    fun undo_choices_use_engine_depth_encoding() {
        assertEquals(0, UndoDepth.UNLIMITED.engineValue)
        assertEquals(-1, UndoDepth.OFF.engineValue)
        assertEquals(1, UndoDepth.ONE.engineValue)
        assertEquals(5, UndoDepth.FIVE.engineValue)
    }
}
