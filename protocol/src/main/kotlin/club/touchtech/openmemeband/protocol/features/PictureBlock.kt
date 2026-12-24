package club.touchtech.openmemeband.protocol.features

import java.io.ByteArrayOutputStream
import java.util.IdentityHashMap

/**
 * Writes pictures the way the faces of the band hold them: up to 256 colours of their own, then one byte for each point
 * (docs/protocol/spec-face-rpk-formats.md §1.4). [FacePreview] reads them back.
 */
internal object PictureBlock {
    /** One picture. */
    fun one(image: FaceImage): ByteArray {
        val raw = Indexed.of(image).bytes()
        val packed = pack(raw)
        return if (worth(packed.size, raw.size)) header(0, PACKED, image, packed.size) + packed else header(0, 0, image, raw.size) + raw
    }

    /** Pictures of one size, one of which is shown at a time. */
    fun list(images: List<FaceImage>): ByteArray {
        require(images.size in 1..255) { "A list has 1 to 255 pictures" }
        val first = images[0]
        require(images.all { it.width == first.width && it.height == first.height }) { "The pictures of a list have one size" }
        // A photo that takes turns is in the list more than once, and finding its colours is the slow part.
        val made = IdentityHashMap<FaceImage, Pair<ByteArray, ByteArray>>()
        val both = images.map { image -> made.getOrPut(image) { Indexed.of(image).bytes().let { it to pack(it) } } }
        val raw = both.map { it.first }
        val packed = both.map { it.second }
        return if (worth(packed.sumOf { it.size + 4 }, raw.sumOf { it.size })) {
            val lengths = packed.flatMap { le32(it.size).asList() }.toByteArray()
            header(images.size, PACKED, first, lengths.size + packed.sumOf { it.size }) + lengths + packed.joined()
        } else {
            header(images.size, 0, first, raw.sumOf { it.size }) + raw.joined()
        }
    }

    /** The band has to unpack what is packed each time it draws it, so a few bytes less are no reason for it. */
    private fun worth(packed: Int, raw: Int): Boolean = packed < raw / 8 * 7

    private fun header(count: Int, packing: Int, size: FaceImage, length: Int): ByteArray {
        val kind = if (count == 0) byteArrayOf(PALETTE, packing.toByte(), 0, 0) else byteArrayOf(PALETTE, count.toByte(), packing.toByte(), 0)
        return kind + le16(size.width) + le16(size.height) + le32(length)
    }

    /** Runs of the same byte get short: a count and the byte. The others go as they are, up to 127 at a time. */
    private fun pack(raw: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(raw.size / 4)
        out.write(MAGIC)
        out.write(le32((raw.size shl 4) or 1))
        var at = 0
        while (at < raw.size) {
            val same = run(raw, at)
            if (same >= SHORTEST_RUN) {
                out.write(same)
                out.write(raw[at].toInt())
                at += same
            } else {
                val start = at
                while (at < raw.size && at - start < LONGEST && run(raw, at) < SHORTEST_RUN) at++
                out.write(0x80 or (at - start))
                out.write(raw, start, at - start)
            }
        }
        return out.toByteArray()
    }

    private fun run(raw: ByteArray, at: Int): Int {
        var end = at + 1
        while (end < raw.size && end - at < LONGEST && raw[end] == raw[at]) end++
        return end - at
    }

    private fun List<ByteArray>.joined(): ByteArray = ByteArrayOutputStream(sumOf { it.size }).also { out -> forEach(out::write) }.toByteArray()

    private const val PALETTE: Byte = 0x10
    private const val PACKED = 4
    private const val LONGEST = 127
    private const val SHORTEST_RUN = 3
    private val MAGIC = byteArrayOf(0xE0.toByte(), 0x21, 0xA5.toByte(), 0x5A)
}

internal fun le16(v: Int): ByteArray = byteArrayOf(v.toByte(), (v shr 8).toByte())

internal fun le32(v: Int): ByteArray = le16(v) + le16(v shr 16)

/** A picture as 256 colours and, for each point, the number of its colour. */
internal class Indexed private constructor(private val colours: IntArray, private val points: ByteArray) {
    fun bytes(): ByteArray {
        val out = ByteArray(4 * SIZE + points.size)
        for (i in colours.indices) le32(colours[i]).copyInto(out, 4 * i)
        points.copyInto(out, 4 * SIZE)
        return out
    }

    companion object {
        fun of(image: FaceImage): Indexed {
            val argb = IntArray(image.argb.size) { if (image.argb[it] ushr 24 == 0) 0 else image.argb[it] }
            return few(argb) ?: photo(argb, image.width)
        }

        /** The picture as it is, when it has no more colours than fit. */
        private fun few(argb: IntArray): Indexed? {
            val numbers = HashMap<Int, Int>()
            val points = ByteArray(argb.size) { i ->
                val n = numbers.getOrPut(argb[i]) { numbers.size }
                if (n == SIZE) return null
                n.toByte()
            }
            val colours = IntArray(SIZE)
            for ((colour, n) in numbers) colours[n] = colour
            return Indexed(colours, points)
        }

        /**
         * A photo in the 255 colours that serve it best, and nothing for the points that nobody sees. The screen of the band has 16 bits, so
         * the colours are of those that it can show. What a point lacks goes to its neighbours (Floyd and Steinberg),
         * so that from a small distance the eye sees the colour that was there.
         */
        private fun photo(argb: IntArray, width: Int): Indexed {
            require(argb.all { it == 0 || it ushr 24 == 0xFF }) { "A picture of more than $SIZE colours is solid or not there, point by point" }
            val best = ScreenColours.of(argb)
            val colours = IntArray(SIZE).also { best.copyInto(it, 1) }
            val nearest = ShortArray(1 shl 16) { -1 }
            val points = ByteArray(argb.size)
            // What the line below and the rest of this one still owe, in sixteenths, with a place to spare on each side.
            var here = IntArray(3 * (width + 2))
            var below = IntArray(3 * (width + 2))
            val want = IntArray(3)
            for (row in 0 until argb.size / width) {
                val forward = row % 2 == 0
                val step = if (forward) 1 else -1
                repeat(width) { n ->
                    val column = if (forward) n else width - 1 - n
                    val point = argb[row * width + column]
                    if (point == 0) return@repeat
                    for (c in 0..2) want[c] = (((point shr (16 - 8 * c)) and 0xFF) + here[3 * (column + 1) + c] / 16).coerceIn(0, 255)
                    val cell = ((want[0] shr 3) shl 11) or ((want[1] shr 2) shl 5) or (want[2] shr 3)
                    var number = nearest[cell].toInt()
                    if (number < 0) {
                        number = ScreenColours.nearest(best, want[0], want[1], want[2])
                        nearest[cell] = number.toShort()
                    }
                    points[row * width + column] = (number + 1).toByte()
                    for (c in 0..2) {
                        val owed = want[c] - ((best[number] shr (16 - 8 * c)) and 0xFF)
                        here[3 * (column + 1 + step) + c] += 7 * owed
                        below[3 * (column + 1 - step) + c] += 3 * owed
                        below[3 * (column + 1) + c] += 5 * owed
                        below[3 * (column + 1 + step) + c] += owed
                    }
                }
                here = below.also { below = here.apply { fill(0) } }
            }
            return Indexed(colours, points)
        }

        private const val SIZE = 256
    }
}

/** The colours of a 16-bit screen that a photo needs most: as many groups of like colours as fit, and the middle of each. */
private object ScreenColours {
    private const val MOST = 255
    private const val ROUNDS = 4

    /** At most [MOST] solid colours for the points of [argb] that are seen. */
    fun of(argb: IntArray): IntArray {
        // Points by the colour that the screen would show for them.
        val count = IntArray(1 shl 16)
        for (point in argb) if (point != 0) count[cell(point)]++
        val cells = count.indices.filter { count[it] > 0 }.toIntArray()
        if (cells.size <= MOST) return IntArray(cells.size) { solid(cells[it]) }
        val weight = IntArray(cells.size) { count[cells[it]] }
        val parts = Array(3) { c -> IntArray(cells.size) { (solid(cells[it]) shr (16 - 8 * c)) and 0xFF } }
        val group = split(weight, parts)
        var middles = middles(group, weight, parts)
        repeat(ROUNDS) {
            for (i in group.indices) group[i] = nearest(middles, parts[0][i], parts[1][i], parts[2][i])
            middles = middles(group, weight, parts)
        }
        return middles.distinct().toIntArray()
    }

    /** The number of the colour in [colours] that looks most like this one. */
    fun nearest(colours: IntArray, red: Int, green: Int, blue: Int): Int {
        var best = 0
        var least = Int.MAX_VALUE
        for (i in colours.indices) {
            val r = ((colours[i] shr 16) and 0xFF) - red
            val g = ((colours[i] shr 8) and 0xFF) - green
            val b = (colours[i] and 0xFF) - blue
            val far = RED * r * r + GREEN * g * g + BLUE * b * b
            if (far < least) {
                least = far
                best = i
            }
        }
        return best
    }

    /** Which of up to [MOST] groups each colour is in. The group that is most spread out is cut in two, at its middle, until there are enough. */
    private fun split(weight: IntArray, parts: Array<IntArray>): IntArray {
        val group = IntArray(weight.size)
        val spread = DoubleArray(MOST)
        val axis = IntArray(MOST)
        val middle = DoubleArray(MOST)

        fun measure(g: Int) {
            var all = 0L
            val sum = LongArray(3)
            val square = LongArray(3)
            for (i in group.indices) if (group[i] == g) {
                all += weight[i]
                for (c in 0..2) {
                    val v = parts[c][i].toLong()
                    sum[c] += v * weight[i]
                    square[c] += v * v * weight[i]
                }
            }
            val each = DoubleArray(3) { c -> EYE[c] * (square[c] - sum[c].toDouble() * sum[c] / all) }
            axis[g] = each.indices.maxBy { each[it] }
            spread[g] = each[axis[g]]
            middle[g] = sum[axis[g]].toDouble() / all
        }

        measure(0)
        for (next in 1 until MOST) {
            val widest = (0 until next).maxBy { spread[it] }
            if (spread[widest] <= 0.0) break
            val along = parts[axis[widest]]
            for (i in group.indices) if (group[i] == widest && along[i] > middle[widest]) group[i] = next
            measure(widest)
            measure(next)
        }
        return group
    }

    private fun middles(group: IntArray, weight: IntArray, parts: Array<IntArray>): IntArray {
        val sums = Array(3) { LongArray(MOST) }
        val all = LongArray(MOST)
        for (i in group.indices) {
            all[group[i]] += weight[i].toLong()
            for (c in 0..2) sums[c][group[i]] += parts[c][i].toLong() * weight[i]
        }
        return all.indices.filter { all[it] > 0 }.map { g ->
            fun mean(c: Int) = (sums[c][g].toDouble() / all[g]).let { if (c == 1) (it * 63 / 255 + 0.5).toInt() else (it * 31 / 255 + 0.5).toInt() }
            solid((mean(0) shl 11) or (mean(1) shl 5) or mean(2))
        }.toIntArray()
    }

    private fun cell(argb: Int) = ((argb shr 8) and 0xF800) or ((argb shr 5) and 0x7E0) or ((argb shr 3) and 0x1F)

    /** The colour of the 16-bit [cell] with 8 bits for each part. */
    private fun solid(cell: Int): Int {
        val r = cell shr 11
        val g = (cell shr 5) and 0x3F
        val b = cell and 0x1F
        return (0xFF shl 24) or (((r shl 3) or (r shr 2)) shl 16) or (((g shl 2) or (g shr 4)) shl 8) or ((b shl 3) or (b shr 2))
    }

    // How much the eye minds a difference in each.
    private const val RED = 2
    private const val GREEN = 4
    private const val BLUE = 3
    private val EYE = intArrayOf(RED, GREEN, BLUE)
}
