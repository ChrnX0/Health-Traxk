package club.touchtech.openmemeband.protocol.airsense

import club.touchtech.openmemeband.protocol.wire.ProtoException
import kotlin.math.pow

/*
 * How the machine packs a stretch of numbers. The first two are whole. Each of the others is told by how far it is from where a straight
 * line through the two before it would land, and that distance is written with fewer bits the shorter it is (a Rice code). It comes from
 * hms-cpapdash-parser and airbreak-plus (both MIT, see NOTICE).
 */

/** The numbers of a stretch, and what each step of them is worth in the machine's own unit. */
internal class Unpacked(val counts: ShortArray, val step: Double)

/** A stretch with a head, which says what a step is worth. */
internal object Rc03 {
    private const val NAME = "RC03"

    /** The [count] numbers in [packed]. Throws a [ProtoException] when it isn't exactly those that are there. */
    fun unpack(packed: ByteArray, count: Int): Unpacked {
        val body = packed.at(0) + 1
        if (packed.size < body) throw ProtoException("Cut header")
        if (body <= NAME.length || String(packed, 1, NAME.length, Charsets.US_ASCII) != NAME) throw ProtoException("Not RC03")
        // A step is the first times ten to the second. Then come the least and the most that it counts, the Rice number and the decimals.
        val head = numbers(packed, 1 + NAME.length, body)
        if (head.size != 6) throw ProtoException("Header of other lengths")
        val (coefficient, exponent) = head
        return Unpacked(RiceCodes.unpack(packed, body, head[4], count), coefficient * 10.0.pow(exponent))
    }

    /** Whole numbers of any length, from [from] up to [end]: seven bits in each byte, and the lowest bit of all is the sign. */
    private fun numbers(bytes: ByteArray, from: Int, end: Int): List<Int> {
        val out = ArrayList<Int>()
        var number = 0
        var shift = 0
        for (place in from until end) {
            if (shift > 28) throw ProtoException("Header of other lengths")
            number = number or (bytes.at(place) and 0x7F shl shift)
            shift += 7
            if (bytes.at(place) and 0x80 == 0) {
                out += number ushr 1 xor -(number and 1)
                number = 0
                shift = 0
            }
        }
        if (shift != 0) throw ProtoException("Header of other lengths")
        return out
    }
}

/** A stretch without a head: who reads it has to know [unpack]'s `rice` already. */
internal object RiceCodes {
    /**
     * The numbers in [bytes] from the byte [from] on: [count] of them, or as many as there are when nobody said how many. [rice] is how far a
     * number can be from the line before its code grows by a bit.
     */
    fun unpack(bytes: ByteArray, from: Int, rice: Int, count: Int? = null): ShortArray {
        if (rice < 1 || rice.countOneBits() != 1) throw ProtoException("Rice number $rice")
        val low = rice.countTrailingZeroBits()
        val there = bytes.size - from
        val whole = minOf(count ?: (there / 2), 2)
        if (whole == 0 || there < whole * 2 || count == null && there == 3) throw ProtoException("Cut before the first numbers")
        // Two places are kept for whole numbers, even for a stretch that has only one. None like that was seen yet.
        val bits = Bits(bytes, minOf(from + 4, bytes.size))
        // Every other number takes at least so many bits. Seen before any room is made for a count that can't be true.
        val most = 2L + bits.left / (low + 1)
        if (count != null && count > most) throw ProtoException("Too short for $count numbers")
        val numbers = ShortArray(count ?: most.toInt())
        for (n in 0 until whole) numbers[n] = bytes.short(from + 2 * n)
        var told = whole
        while (if (count == null) whole == 2 && !bits.filling else told < count) {
            var high = 0
            while (bits.next() == 1) high++
            var code = high.toLong()
            repeat(low) { code = code shl 1 or bits.next().toLong() }
            val off = if (code and 1 == 1L) -(code + 1 shr 1) else code shr 1
            val number = 2L * numbers[told - 1] - numbers[told - 2] + off
            if (number !in Short.MIN_VALUE..Short.MAX_VALUE) throw ProtoException("A number out of range")
            numbers[told++] = number.toShort()
        }
        if (bits.left > 0 && !bits.filling) throw ProtoException("Something after the last number")
        return if (told == numbers.size) numbers else numbers.copyOf(told)
    }

    /** The bits of [bytes] from the byte [from] on, the highest of each first. */
    private class Bits(private val bytes: ByteArray, from: Int) {
        private var place = from * 8L

        val left: Long get() = bytes.size * 8L - place

        /** Whether what is left is only what fills the last byte, all of it ones: no number is, as each has a zero in it. */
        val filling: Boolean get() = left < 8 && (place until bytes.size * 8L).all { bit(it) == 1 }

        fun next(): Int {
            if (left == 0L) throw ProtoException("Ran out of numbers")
            return bit(place++)
        }

        private fun bit(at: Long): Int = bytes[(at shr 3).toInt()].toInt() shr (7 - (at and 7).toInt()) and 1
    }
}

private fun ByteArray.at(index: Int): Int = if (index < size) this[index].toInt() and 0xFF else throw ProtoException("Cut header")

private fun ByteArray.short(index: Int): Short = (at(index) or (at(index + 1) shl 8)).toShort()
