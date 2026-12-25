package club.touchtech.openmemeband.protocol.features

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32

/** A file the band sent by itself. [name] is the band's own text: don't trust it as a path. */
public class BulkFile(public val name: String, public val content: ByteArray)

/**
 * Puts together a file of one [kind] from its bulk segments: `00 kind | total u16 | number u16 | part`,
 * little-endian, numbered from 1 and in order. The whole is
 * `name length u8 | name | 5 unknown bytes | content | CRC-32`, the checksum being of everything before it.
 */
public class BulkFileAssembler(private val kind: Byte, private val maxBytes: Int) {
    private val buffer = ByteArrayOutputStream()
    private var total = 0
    private var last = 0

    public sealed interface Result {
        /** Bulk data of another kind. */
        public data object NotThisKind : Result
        public data class Progress(val number: Int, val total: Int) : Result
        public class Complete(public val file: BulkFile) : Result
        public data class Error(val reason: String) : Result
    }

    public fun feed(segment: ByteArray): Result {
        if (segment.size < HEADER || segment[0].toInt() != 0 || segment[1] != kind) return Result.NotThisKind
        val of = u16(segment, 2)
        val number = u16(segment, 4)
        if (number == 1) {
            reset()
            total = of
        }
        if (of == 0 || of != total || number != last + 1) return drop("segment $number of $of after $last of $total")
        if (buffer.size() + segment.size - HEADER > maxBytes) return drop("too large")
        buffer.write(segment, HEADER, segment.size - HEADER)
        last = number
        if (number < total) return Result.Progress(number, total)
        val whole = buffer.toByteArray()
        reset()
        return parse(whole)
    }

    public fun reset() {
        buffer.reset()
        total = 0
        last = 0
    }

    private fun drop(reason: String): Result {
        reset()
        return Result.Error(reason)
    }

    private fun parse(raw: ByteArray): Result {
        val nameLength = raw.firstOrNull()?.toInt()?.and(0xFF) ?: return Result.Error("empty")
        val contentAt = 1 + nameLength + UNKNOWN
        val end = raw.size - CRC
        if (end < contentAt) return Result.Error("too short")
        val crc = CRC32().apply { update(raw, 0, end) }.value
        if (crc != (u16(raw, end).toLong() or (u16(raw, end + 2).toLong() shl 16))) return Result.Error("bad checksum")
        return Result.Complete(BulkFile(String(raw, 1, nameLength, Charsets.UTF_8), raw.copyOfRange(contentAt, end)))
    }

    private fun u16(b: ByteArray, at: Int): Int = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

    private companion object {
        const val HEADER = 6
        const val UNKNOWN = 5
        const val CRC = 4
    }
}
