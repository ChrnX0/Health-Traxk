package club.touchtech.openmemeband.protocol.wire

internal const val WIRE_VARINT = 0
internal const val WIRE_FIXED64 = 1
internal const val WIRE_LENGTH = 2
internal const val WIRE_FIXED32 = 5

/**
 * One field of an encoded message, still in the bytes it arrived in: the tag starts at [start], the
 * value (after the tag, and after the length of a length-delimited one) at [valueStart].
 */
internal class WireField(
    private val data: ByteArray,
    val number: Int,
    val wire: Int,
    /** The value of a varint field; 0 for the other wire types. */
    val varint: Long,
    private val start: Int,
    private val valueStart: Int,
    private val end: Int,
) {
    /** The value alone. A varint keeps the exact bytes it came in. */
    fun value(): ByteArray = data.copyOfRange(valueStart, end)

    /** The whole field, tag included. */
    fun encoded(): ByteArray = data.copyOfRange(start, end)
}

/**
 * Splits [data] into its top-level fields, in wire order. The only place that walks bytes from the
 * band, so a bounds check is written once. Throws [ProtoException] when they are not a well-formed
 * message; what field numbers to accept is up to the caller.
 */
internal fun wireFields(data: ByteArray): List<WireField> = split(data, mayBeCut = false)

/** The fields of a message that may have been cut on the way: those that came whole, up to the first that didn't. */
internal fun wholeFields(data: ByteArray): List<WireField> = split(data, mayBeCut = true)

private fun split(data: ByteArray, mayBeCut: Boolean): List<WireField> {
    val out = mutableListOf<WireField>()
    var pos = 0

    fun varint(): Long {
        var result = 0L
        var shift = 0
        while (true) {
            if (pos >= data.size) throw ProtoException("Truncated varint")
            val b = data[pos++].toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
            if (shift >= 64) throw ProtoException("Varint too long")
        }
    }

    fun skip(n: Long) {
        // Compared with what is left: adding a huge length to the position would overflow.
        if (n < 0 || n > data.size - pos) throw ProtoException("Field runs past the end")
        pos += n.toInt()
    }

    try {
        while (pos < data.size) {
            val start = pos
            val tag = varint()
            val wire = (tag and 7).toInt()
            var number = 0L
            var valueStart = pos
            when (wire) {
                WIRE_VARINT -> number = varint()
                WIRE_FIXED64 -> skip(8)
                WIRE_LENGTH -> {
                    val length = varint()
                    valueStart = pos
                    skip(length)
                }
                WIRE_FIXED32 -> skip(4)
                else -> throw ProtoException("Unsupported wire type $wire")
            }
            out += WireField(data, (tag ushr 3).toInt(), wire, number, start, valueStart, pos)
        }
    } catch (e: ProtoException) {
        if (!mayBeCut) throw e
    }
    return out
}
