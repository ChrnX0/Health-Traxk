package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32

/** A picture of the band's screen, as the band sent it. [name] is the band's own text: don't trust it as a path. */
public class BandScreenshot(public val name: String, public val png: ByteArray)

/**
 * Screenshots taken on the band. 2/108 asks for them; they arrive on the bulk channel, not as a
 * command answer. The layout comes from the official app and hasn't been confirmed on a Band 10;
 * see docs/protocol/spec-screenshots.md.
 */
public object Screenshots {
    /** The login capability bit that tells the band this phone takes screenshots. */
    public const val CAPABILITY: Long = 0x1000000

    /** 2/108, no body. */
    public fun request(): ByteArray = ProtoWriter().uint(1, Alerts.TYPE_SYSTEM).uint(2, SUB_REQUEST).toByteArray()

    /** 2/113: the answer to the band's 2/112, "this phone can save pictures". */
    public fun permissionGranted(): ByteArray {
        // In field 2, 0 means granted. It goes out even though it is zero.
        val media = ProtoWriter().uint(1, PERMISSION_MEDIA).uint(2, 0)
        return ProtoWriter()
            .uint(1, Alerts.TYPE_SYSTEM)
            .uint(2, SUB_PERMISSION_ANSWER)
            .message(Alerts.F_COMMAND_SYSTEM, ProtoWriter().message(F_PERMISSIONS, ProtoWriter().message(1, media)))
            .toByteArray()
    }

    /** Whether a 2/112 body asks about saving pictures; the other known code is Do Not Disturb. */
    internal fun asksToSave(system: ProtoMessage?): Boolean = system?.message(F_PERMISSION_QUERY)?.int(1) == PERMISSION_MEDIA

    internal const val SUB_PERMISSION_QUERY = 112
    private const val SUB_REQUEST = 108
    private const val SUB_PERMISSION_ANSWER = 113
    private const val F_PERMISSION_QUERY = 45
    private const val F_PERMISSIONS = 74
    private const val PERMISSION_MEDIA = 2
}

/**
 * Puts one screenshot together from its bulk segments: `00 85 | total u16 | number u16 | part`,
 * little-endian, numbered from 1 and in order. The whole is
 * `name length u8 | name | 5 unknown bytes | PNG | CRC-32`.
 */
public class ScreenshotAssembler {
    private val buffer = ByteArrayOutputStream()
    private var total = 0
    private var last = 0

    public sealed interface Result {
        /** Bulk data of another kind. */
        public data object NotScreenshot : Result
        public data class Progress(val number: Int, val total: Int) : Result
        public class Complete(public val screenshot: BandScreenshot) : Result
        public data class Error(val reason: String) : Result
    }

    public fun feed(segment: ByteArray): Result {
        if (segment.size < HEADER || segment[0].toInt() != 0 || segment[1] != KIND) return Result.NotScreenshot
        val of = u16(segment, 2)
        val number = u16(segment, 4)
        if (number == 1) {
            reset()
            total = of
        }
        if (of == 0 || of != total || number != last + 1) return drop("segment $number of $of after $last of $total")
        if (buffer.size() + segment.size - HEADER > MAX_BYTES) return drop("too large")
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
        val pngAt = 1 + nameLength + UNKNOWN
        val end = raw.size - CRC
        if (end < pngAt + PNG.size) return Result.Error("too short")
        val crc = CRC32().apply { update(raw, 0, end) }.value
        if (crc != (u16(raw, end).toLong() or (u16(raw, end + 2).toLong() shl 16))) return Result.Error("bad checksum")
        if (!raw.copyOfRange(pngAt, pngAt + PNG.size).contentEquals(PNG)) return Result.Error("not a PNG")
        return Result.Complete(BandScreenshot(String(raw, 1, nameLength, Charsets.UTF_8), raw.copyOfRange(pngAt, end)))
    }

    private fun u16(b: ByteArray, at: Int): Int = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

    private companion object {
        const val HEADER = 6
        const val KIND = 0x85.toByte()
        const val UNKNOWN = 5
        const val CRC = 4
        const val MAX_BYTES = 8 * 1024 * 1024
        val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    }
}
