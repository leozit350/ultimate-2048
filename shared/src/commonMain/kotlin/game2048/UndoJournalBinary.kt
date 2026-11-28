package game2048

/**
 * Thrown for a malformed journal: truncated data, bad magic,
 * header mismatch, invalid modified-UTF-8 and every "Invalid ..." format check.
 */
class UndoJournalIOException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Big-endian writer with DataOutputStream semantics, used by UndoJournal.
 * Output is the raw (uncompressed) payload. Compression is the platform's job (see UndoJournal KDoc).
 */
internal class UndoJournalWriter(initialCapacity: Int = 256) {
    private var buffer = ByteArray(maxOf(16, initialCapacity))
    private var size = 0

    private fun ensure(extra: Int) {
        if (size + extra > buffer.size) {
            buffer = buffer.copyOf(maxOf(buffer.size * 2, size + extra))
        }
    }

    fun writeByte(value: Int) {
        ensure(1)
        buffer[size++] = value.toByte()
    }

    /** Writes the low 16 bits, like DataOutputStream.writeShort. */
    fun writeShort(value: Int) {
        writeByte(value ushr 8)
        writeByte(value)
    }

    fun writeInt(value: Int) {
        writeByte(value ushr 24)
        writeByte(value ushr 16)
        writeByte(value ushr 8)
        writeByte(value)
    }

    fun writeLong(value: Long) {
        writeInt((value ushr 32).toInt())
        writeInt(value.toInt())
    }

    fun write(bytes: ByteArray) {
        ensure(bytes.size)
        bytes.copyInto(buffer, size)
        size += bytes.size
    }

    /** Modified UTF-8 with a two-byte length prefix, identical to DataOutputStream.writeUTF. */
    fun writeUTF(value: String) {
        var utfLength = 0
        for (c in value) {
            val code = c.code
            utfLength += if (code in 1..0x7F) 1 else if (code <= 0x7FF) 2 else 3
        }
        if (utfLength > 65535) throw UndoJournalIOException("encoded string too long")
        writeShort(utfLength)
        for (c in value) {
            val code = c.code
            when {
                code in 1..0x7F -> writeByte(code)
                code <= 0x7FF -> {
                    writeByte(0xC0 or (code shr 6))
                    writeByte(0x80 or (code and 0x3F))
                }
                else -> {
                    writeByte(0xE0 or (code shr 12))
                    writeByte(0x80 or ((code shr 6) and 0x3F))
                    writeByte(0x80 or (code and 0x3F))
                }
            }
        }
    }

    fun toByteArray(): ByteArray = buffer.copyOf(size)
}

/**
 * Big-endian reader with DataInputStream semantics, used by UndoJournal.
 * Input must already be inflated. Truncation raises [UndoJournalIOException].
 */
internal class UndoJournalReader(private val data: ByteArray) {
    private var position = 0

    private fun need(count: Int) {
        if (count < 0 || count > data.size - position) {
            throw UndoJournalIOException("Unexpected end of undo journal")
        }
    }

    fun readUnsignedByte(): Int {
        need(1)
        return data[position++].toInt() and 0xff
    }

    fun readUnsignedShort(): Int {
        need(2)
        val high = data[position++].toInt() and 0xff
        val low = data[position++].toInt() and 0xff
        return (high shl 8) or low
    }

    fun readInt(): Int {
        need(4)
        var value = 0
        repeat(4) { value = (value shl 8) or (data[position++].toInt() and 0xff) }
        return value
    }

    fun readLong(): Long {
        val high = readInt().toLong()
        val low = readInt().toLong() and 0xffffffffL
        return (high shl 32) or low
    }

    fun readFully(count: Int): ByteArray {
        need(count)
        val bytes = data.copyOfRange(position, position + count)
        position += count
        return bytes
    }

    /** Modified UTF-8 with a two-byte length prefix, identical to DataInputStream.readUTF. */
    fun readUTF(): String {
        val length = readUnsignedShort()
        val bytes = readFully(length)
        val text = StringBuilder()
        var i = 0
        while (i < length) {
            val b = bytes[i].toInt() and 0xff
            when (b shr 4) {
                in 0..7 -> {
                    text.append(b.toChar())
                    i += 1
                }
                12, 13 -> {
                    if (i + 1 >= length) throw UndoJournalIOException("Malformed UTF data")
                    val b2 = bytes[i + 1].toInt() and 0xff
                    if ((b2 and 0xC0) != 0x80) throw UndoJournalIOException("Malformed UTF data")
                    text.append((((b and 0x1F) shl 6) or (b2 and 0x3F)).toChar())
                    i += 2
                }
                14 -> {
                    if (i + 2 >= length) throw UndoJournalIOException("Malformed UTF data")
                    val b2 = bytes[i + 1].toInt() and 0xff
                    val b3 = bytes[i + 2].toInt() and 0xff
                    if ((b2 and 0xC0) != 0x80 || (b3 and 0xC0) != 0x80) {
                        throw UndoJournalIOException("Malformed UTF data")
                    }
                    text.append((((b and 0x0F) shl 12) or ((b2 and 0x3F) shl 6) or (b3 and 0x3F)).toChar())
                    i += 3
                }
                else -> throw UndoJournalIOException("Malformed UTF data")
            }
        }
        return text.toString()
    }

    /** True when every byte has been consumed. */
    fun isAtEnd(): Boolean = position == data.size
}
