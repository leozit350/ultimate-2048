package com.example.game2048.app.persistence

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Stored form of the undo journal, the `undo_log_v2` value.
 *
 * The journal is compressed with a default `Deflater`: the zlib format (RFC 1950, with a 2-byte
 * header and Adler-32 trailer), not raw DEFLATE. Reading uses the matching default `Inflater`.
 *
 * The string is `android.util.Base64.encodeToString(bytes, Base64.DEFAULT)`: standard alphabet,
 * 76-character lines, and a newline after every line, including the last. Decoding accepts any
 * MIME-style input.
 */
object JournalCodec {
    private const val LINE_LENGTH = 76

    fun deflate(raw: ByteArray): ByteArray {
        val deflater = Deflater() // default: zlib wrapper, same as DeflaterOutputStream's default
        return try {
            deflater.setInput(raw)
            deflater.finish()
            val out = ByteArrayOutputStream(raw.size / 2 + 64)
            val buffer = ByteArray(4096)
            while (!deflater.finished()) {
                val n = deflater.deflate(buffer)
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    fun inflate(compressed: ByteArray): ByteArray {
        val inflater = Inflater() // default: zlib wrapper, same as InflaterInputStream's default
        return try {
            inflater.setInput(compressed)
            val out = ByteArrayOutputStream(compressed.size * 3)
            val buffer = ByteArray(4096)
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                // An empty journal (a run saved before its first move) finishes on a zero-length read.
                if (n == 0 && !inflater.finished() && (inflater.needsInput() || inflater.needsDictionary())) {
                    throw IllegalArgumentException("Truncated or invalid compressed journal")
                }
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    /** Raw journal payload to the stored string (deflate, then Base64 with Android DEFAULT framing). */
    fun encode(rawPayload: ByteArray): String {
        val base64 = Base64.getEncoder().encodeToString(deflate(rawPayload))
        val out = StringBuilder(base64.length + base64.length / LINE_LENGTH + 1)
        var index = 0
        while (index < base64.length) {
            val end = minOf(index + LINE_LENGTH, base64.length)
            out.append(base64, index, end).append('\n')
            index = end
        }
        return out.toString()
    }

    /** Stored string back to the raw journal payload. Throws on malformed input. */
    fun decode(stored: String): ByteArray {
        require(stored.isNotBlank()) { "Empty stored journal" }
        val compressed = Base64.getMimeDecoder().decode(stored)
        return inflate(compressed)
    }
}
