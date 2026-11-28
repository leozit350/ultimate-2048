package com.example.game2048.app.persistence

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Random

class JournalCodecTest {

    @Test
    fun decodesZlibBase64FromADefaultDeflater() {
        // zlib.compress("undo journal test payload 2048") as a save stores it (Base64.DEFAULT
        // accepts plain or wrapped input). A default Deflater writes zlib, not raw.
        val stored = "eJwrzUvJV8jKLy3KS8xRKEktLlEoSKzMyU9MUTAyMLEAALHXCqo="
        val expected = "undo journal test payload 2048".toByteArray(Charsets.US_ASCII)
        assertArrayEquals(expected, JournalCodec.decode(stored))
    }

    @Test
    fun decodesTheEmptyJournalOfARunSavedBeforeItsFirstMove() {
        assertEquals(0, JournalCodec.decode("eJwDAAAAAAE=\n").size)
        assertEquals(0, JournalCodec.decode(JournalCodec.encode(ByteArray(0))).size)
    }

    @Test
    fun roundTripsRandomPayloads() {
        val random = Random(42)
        repeat(20) {
            val payload = ByteArray(random.nextInt(4000) + 1).also { random.nextBytes(it) }
            assertArrayEquals(payload, JournalCodec.decode(JournalCodec.encode(payload)))
        }
    }

    @Test
    fun encodesWithAndroidDefaultLineFraming() {
        val payload = ByteArray(600) { (it * 31).toByte() }
        val stored = JournalCodec.encode(payload)
        assertTrue("stored form ends with a newline like Base64.DEFAULT", stored.endsWith("\n"))
        val lines = stored.split("\n").dropLast(1)
        assertTrue(lines.size > 1)
        lines.forEach { assertTrue(it.length <= 76) }
        lines.dropLast(1).forEach { assertEquals(76, it.length) }
    }

    @Test
    fun deflateOutputIsZlibWrapped() {
        val compressed = JournalCodec.deflate("abc".toByteArray())
        // zlib header: CMF 0x78 and a valid FCHECK, as produced by the default Deflater.
        assertEquals(0x78, compressed[0].toInt() and 0xff)
        assertEquals(0, ((compressed[0].toInt() and 0xff) * 256 + (compressed[1].toInt() and 0xff)) % 31)
    }

    @Test
    fun rejectsEmptyAndCorruptInput() {
        try {
            JournalCodec.decode("")
            fail("empty input must be rejected")
        } catch (expected: IllegalArgumentException) {
        }
        try {
            JournalCodec.decode("bm90IHpsaWI=")
            fail("non-zlib data must be rejected")
        } catch (expected: Exception) {
        }
    }
}
