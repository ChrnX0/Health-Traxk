package club.touchtech.openmemeband.protocol.sound

import java.nio.ByteBuffer
import kotlin.math.exp

/**
 * The part of the network that looks at a sound: EfficientAT's mn04_as (Schmid, Koutini and Widmer, see NOTICE), which learnt from the two million clips
 * of AudioSet to tell 527 sounds apart. Fifteen blocks look at the [SoundPicture], each at a wider stretch of it than the one before, and tell [LINES]
 * things about every 0.32 s.
 *
 * Its numbers are in sounds.bin, made by tools/sounds: for each layer its weights and then its shifts, both as a step and whole numbers to multiply it by.
 */
internal object SoundNetwork {
    /** The network looks at this many columns of the picture at a time, 10.24 s, and tells what it saw around each of [CELLS] moments, 0.32 s apart. */
    const val COLUMNS: Int = 1024
    const val CELLS: Int = COLUMNS / 32

    /** What it tells of each moment, once for each of [HEIGHT] groups of bands, from the low to the high. */
    const val LINES: Int = 384
    const val HEIGHT: Int = SoundPicture.BANDS / 32

    /** [lines] pictures of the same sound, [high] rows of [wide] points each, one after the other in [points]. */
    private class Seen(val lines: Int, val high: Int, val wide: Int, val points: FloatArray = FloatArray(lines * high * wide)) {
        val size = high * wide
    }

    /** Tells [out] new lines, each a sum over all [lines] at the same point. */
    private class Mix(val lines: Int, val out: Int, val weights: FloatArray, val shifts: FloatArray)

    /** Looks around each point, [width] rows by [width] columns, at every line by itself, and goes [stride] points on. */
    private class Look(val lines: Int, val width: Int, val stride: Int, val weights: FloatArray, val shifts: FloatArray)

    private class Block(val wider: Mix?, val look: Look, val few: Mix?, val all: Mix?, val narrower: Mix, val smooth: Boolean)

    /** How a block is made: how far it looks, how many lines it looks at and gives on, how many tell which line counts (or none), and its bend. */
    private class Plan(val width: Int, val wide: Int, val out: Int, val few: Int, val smooth: Boolean, val stride: Int)

    private val PLANS = listOf(
        Plan(3, 8, 8, 0, false, 1), Plan(3, 24, 16, 0, false, 2), Plan(3, 32, 16, 0, false, 1), Plan(5, 32, 16, 8, false, 2),
        Plan(5, 48, 16, 16, false, 1), Plan(5, 48, 16, 16, false, 1), Plan(3, 96, 32, 0, true, 2), Plan(3, 80, 32, 0, true, 1),
        Plan(3, 72, 32, 0, true, 1), Plan(3, 72, 32, 0, true, 1), Plan(3, 192, 48, 48, true, 1), Plan(3, 272, 48, 72, true, 1),
        Plan(5, 272, 64, 72, true, 2), Plan(5, 384, 64, 96, true, 1), Plan(5, 384, 64, 96, true, 1),
    )
    private const val FIRST_LINES = 8

    /** What [kinds] tells, by its place. */
    const val SNORE: Int = 0
    const val BREATH: Int = 1
    const val COUGH: Int = 2
    const val VOICE: Int = 3
    const val NOISE: Int = 4
    const val KINDS: Int = 5

    /** The lines of the app's own layers, and how many moments they look at together. */
    private const val FEW = 64
    private const val NEAR = 9
    private const val MORE = 512

    /** The labels of all [NoiseSource]s, after them the ones for speech, and at last the one for a snore. */
    private val NAMES = NoiseSource.entries.sumOf { it.labels } + NoiseSource.SPEECH + 1

    /** The app's own layers after the ones of EfficientAT: [few], [near] and [kinds] tell a moment, [more] and [names] what a noise comes from. */
    private class Numbers(val first: Look, val blocks: List<Block>, val last: Mix, val few: Mix, val near: Mix, val kinds: Mix, val more: Mix, val names: Mix)

    private val numbers: Numbers by lazy {
        val file = ByteBuffer.wrap(checkNotNull(SoundNetwork::class.java.getResourceAsStream("sounds.bin")).use { it.readBytes() })
        fun read(count: Int): FloatArray {
            val step = file.float
            return FloatArray(count) { file.short * step }
        }
        fun mix(lines: Int, out: Int) = Mix(lines, out, read(lines * out), read(out))
        fun look(lines: Int, width: Int, stride: Int) = Look(lines, width, stride, read(lines * width * width), read(lines))
        val first = look(FIRST_LINES, 3, 2)
        var lines = FIRST_LINES
        val blocks = PLANS.map { plan ->
            Block(
                wider = if (plan.wide != lines) mix(lines, plan.wide) else null, look = look(plan.wide, plan.width, plan.stride),
                few = if (plan.few > 0) mix(plan.wide, plan.few) else null, all = if (plan.few > 0) mix(plan.few, plan.wide) else null,
                narrower = mix(plan.wide, plan.out), smooth = plan.smooth,
            ).also { lines = plan.out }
        }
        val last = mix(lines, LINES)
        val few = mix(LINES * HEIGHT, FEW)
        val near = mix(FEW * NEAR, FEW)
        val kinds = mix(FEW, KINDS)
        Numbers(first, blocks, last, few, near, kinds, more = mix(LINES, MORE), names = mix(MORE, NAMES)).also { check(!file.hasRemaining()) }
    }

    /** What the network tells of a [picture] of [COLUMNS] columns: for each of its [LINES], [HEIGHT] rows of [CELLS] moments. */
    fun of(picture: FloatArray): FloatArray {
        require(picture.size == SoundPicture.BANDS * COLUMNS)
        var seen = smooth(look(Seen(1, SoundPicture.BANDS, COLUMNS, picture), numbers.first))
        for (block in numbers.blocks) {
            val wider = block.wider?.let { bend(mix(seen, it), block.smooth) } ?: seen
            val looked = bend(look(wider, block.look), block.smooth)
            if (block.few != null && block.all != null) weigh(looked, block.few, block.all)
            val next = mix(looked, block.narrower)
            // Where the size stays the same, a block only adds to what was known.
            if (block.look.stride == 1 && next.lines == seen.lines) for (i in next.points.indices) next.points[i] += seen.points[i]
            seen = next
        }
        return smooth(mix(seen, numbers.last)).points
    }

    /**
     * How sure the app is, from 0 to 1, that each of [cells] moments has a snore in it, a breath, a cough, a voice and a noise: all moments of the
     * first, then those of the next. [maps] is what [of] told of them, one moment after the other in each row. A moment is told by itself and the four
     * on each side of it.
     */
    fun kinds(maps: FloatArray, cells: Int): FloatArray {
        val few = smooth(mix(Seen(LINES * HEIGHT, 1, cells, maps), numbers.few))
        val near = Seen(FEW * NEAR, 1, cells)
        for (line in 0 until FEW) for (step in 0 until NEAR) for (cell in 0 until cells) {
            val from = cell + step - NEAR / 2
            if (from in 0 until cells) near.points[(line * NEAR + step) * cells + cell] = few.points[line * cells + from]
        }
        return mix(smooth(mix(near, numbers.near)), numbers.kinds).points.also { for (i in it.indices) it[i] = share(it[i]) }
    }

    /**
     * How sure the network is, from 0 to 1, of each of the names that [NoiseSource] goes by, of those of speech and at last of a snore, from the [means] of
     * its [LINES] over ten seconds: that is what it learnt to name sounds from.
     */
    fun names(means: FloatArray): FloatArray {
        val more = smooth(mix(Seen(LINES, 1, 1, means), numbers.more))
        return mix(more, numbers.names).points.also { for (i in it.indices) it[i] = share(it[i]) }
    }

    private fun mix(seen: Seen, mix: Mix): Seen {
        val out = Seen(mix.out, seen.high, seen.wide)
        // Row by row, so that what is read again and again stays near.
        for (row in 0 until seen.high) for (line in 0 until mix.out) {
            val to = line * out.size + row * seen.wide
            out.points.fill(mix.shifts[line], to, to + seen.wide)
            var from = 0
            while (from + 4 <= mix.lines) {
                val w = line * mix.lines + from
                add(
                    seen.points, from * seen.size + row * seen.wide, seen.size,
                    mix.weights[w], mix.weights[w + 1], mix.weights[w + 2], mix.weights[w + 3], out.points, to, seen.wide,
                )
                from += 4
            }
            while (from < mix.lines) {
                add(seen.points, from * seen.size + row * seen.wide, mix.weights[line * mix.lines + from], out.points, to, seen.wide)
                from++
            }
        }
        return out
    }

    /** Adds four rows of [from], each [apart] from the one before and as strong as its weight, to the row of [to] at [at]. */
    private fun add(from: FloatArray, start: Int, apart: Int, a: Float, b: Float, c: Float, d: Float, to: FloatArray, at: Int, count: Int) {
        val second = start + apart
        val third = second + apart
        val fourth = third + apart
        for (i in 0 until count) to[at + i] += from[start + i] * a + from[second + i] * b + from[third + i] * c + from[fourth + i] * d
    }

    private fun add(from: FloatArray, start: Int, weight: Float, to: FloatArray, at: Int, count: Int) {
        for (i in 0 until count) to[at + i] += from[start + i] * weight
    }

    /** Beyond the edges of the picture there is nothing to see. */
    private fun look(seen: Seen, look: Look): Seen {
        val stride = look.stride
        val out = Seen(look.lines, (seen.high + stride - 1) / stride, (seen.wide + stride - 1) / stride)
        val edge = look.width / 2
        for (line in 0 until look.lines) {
            // The first layer sees one picture, which each of its lines looks at in its own way.
            val picture = if (seen.lines == 1) 0 else line * seen.size
            out.points.fill(look.shifts[line], line * out.size, (line + 1) * out.size)
            for (row in 0 until out.high) for (down in 0 until look.width) {
                val source = row * stride + down - edge
                if (source !in 0 until seen.high) continue
                for (across in 0 until look.width) {
                    val weight = look.weights[(line * look.width + down) * look.width + across]
                    val move = across - edge
                    val first = if (move < 0) (stride - 1 - move) / stride else 0
                    val last = minOf(out.wide - 1, (seen.wide - 1 - move) / stride)
                    val from = picture + source * seen.wide + move + first * stride
                    val to = line * out.size + row * out.wide + first
                    if (stride == 1) {
                        add(seen.points, from, weight, out.points, to, last - first + 1)
                    } else {
                        for (i in 0..last - first) out.points[to + i] += seen.points[from + i * stride] * weight
                    }
                }
            }
        }
        return out
    }

    /** Makes each line of [seen] count as much as the means of all of them tell. */
    private fun weigh(seen: Seen, few: Mix, all: Mix) {
        val means = FloatArray(seen.lines) { line ->
            var sum = 0.0
            for (i in line * seen.size until (line + 1) * seen.size) sum += seen.points[i]
            (sum / seen.size).toFloat()
        }
        val told = mix(rough(mix(Seen(seen.lines, 1, 1, means), few)), all).points
        for (line in 0 until seen.lines) {
            val share = share(told[line])
            for (i in line * seen.size until (line + 1) * seen.size) seen.points[i] *= share
        }
    }

    /** From 0 to 1, a half at nought. */
    fun share(told: Float): Float = 1 / (1 + exp(-told))

    private fun bend(seen: Seen, smooth: Boolean): Seen = if (smooth) smooth(seen) else rough(seen)

    private fun rough(seen: Seen): Seen {
        val points = seen.points
        for (i in points.indices) points[i] = maxOf(points[i], 0f)
        return seen
    }

    private fun smooth(seen: Seen): Seen {
        smooth(seen.points)
        return seen
    }

    fun smooth(points: FloatArray) {
        for (i in points.indices) points[i] = points[i] * minOf(maxOf(points[i] + 3, 0f), 6f) / 6
    }
}
