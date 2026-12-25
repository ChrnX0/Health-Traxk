package club.touchtech.openmemeband.protocol.activity

import java.nio.ByteBuffer
import kotlin.math.exp
import kotlin.math.ln1p

/**
 * The small network of [NightPauses]. It is made of weighted sums that move along the lines it is shown, layer upon layer, each seeing a longer
 * piece of the night: 18 layers and 44,450 weights, which this project trained on the nights of the PhysioNet/CinC Challenge 2018 (see NOTICE). The
 * weights are in pauses.bin: for each layer, its weights and then its shifts, both as a step (a float) and whole numbers of 16 bits to multiply by it.
 */
internal object PauseNetwork {
    /** [out] sums, each over [width] points of every one of the [lines] that come in, [spread] apart. The next sum of the same kind is [stride] points on. */
    private class Layer(val lines: Int, val out: Int, val width: Int, val stride: Int, val spread: Int, val weights: FloatArray, val shifts: FloatArray)

    /** Pairs of layers whose sums are added to what came in, by how far apart the points are that the first of the pair sees. */
    private val FIRST_BLOCKS = listOf(1, 4, 16)
    private val SECOND_BLOCKS = listOf(1, 2, 4, 8)

    private val layers: List<Layer> by lazy {
        val file = ByteBuffer.wrap(checkNotNull(PauseNetwork::class.java.getResourceAsStream("pauses.bin")) { "pauses.bin isn't in the app" }.use { it.readBytes() })
        fun numbers(count: Int): FloatArray {
            val step = file.float
            return FloatArray(count) { file.short * step }
        }
        fun layer(lines: Int, out: Int, width: Int, stride: Int = 1, spread: Int = 1) =
            Layer(lines, out, width, stride, spread, numbers(lines * out * width), numbers(out))
        buildList {
            add(layer(3, 16, 9, stride = 2))
            for (spread in FIRST_BLOCKS) { add(layer(16, 16, 7, spread = spread)); add(layer(16, 16, 1)) }
            add(layer(16, 32, 5, stride = 5))
            for (spread in SECOND_BLOCKS) { add(layer(32, 32, 7, spread = spread)); add(layer(32, 32, 1)) }
            add(layer(32, 32, 2, stride = 2))
            add(layer(32, 2, 1))
        }.also { check(!file.hasRemaining()) }
    }

    /** How many pauses are expected to end in each ten seconds, from the three [lines] of [NightPauses], with twenty points in each ten seconds. */
    fun ends(lines: Array<FloatArray>): FloatArray {
        val next = layers.iterator()
        fun blocks(x: Array<FloatArray>, count: Int) {
            repeat(count) {
                val wide = next.next()
                val more = sums(next.next(), positive(sums(wide, x, pad = 3 * wide.spread)))
                for (line in x.indices) for (point in x[line].indices) x[line][point] += more[line][point]
            }
        }
        var x = positive(sums(next.next(), lines, pad = 4))
        blocks(x, FIRST_BLOCKS.size)
        x = positive(sums(next.next(), x))
        blocks(x, SECOND_BLOCKS.size)
        x = positive(sums(next.next(), x))
        val told = sums(next.next(), x)[1]
        return FloatArray(told.size) { ln1p(exp(told[it])) }
    }

    /** The sums of [layer] over [x], with [pad] points of nothing before and after it. */
    private fun sums(layer: Layer, x: Array<FloatArray>, pad: Int = 0): Array<FloatArray> {
        val size = x[0].size
        val points = (size + 2 * pad - layer.spread * (layer.width - 1) - 1) / layer.stride + 1
        return Array(layer.out) { out ->
            val sum = FloatArray(points)
            sum.fill(layer.shifts[out])
            for (line in 0 until layer.lines) {
                for (place in 0 until layer.width) {
                    add(x[line], layer.weights[(out * layer.lines + line) * layer.width + place], place * layer.spread - pad, layer.stride, sum)
                }
            }
            sum
        }
    }

    /** Adds to each [sum] its one point of [line], which for the first of them is number [first], times [weight]. */
    private fun add(line: FloatArray, weight: Float, first: Int, stride: Int, sum: FloatArray) {
        val from = if (first >= 0) 0 else (stride - 1 - first) / stride
        val end = minOf(sum.size, (line.size - 1 - first).floorDiv(stride) + 1)
        if (stride == 1) {
            for (i in from until end) sum[i] += weight * line[i + first]
        } else {
            for (i in from until end) sum[i] += weight * line[i * stride + first]
        }
    }

    private fun positive(x: Array<FloatArray>): Array<FloatArray> {
        for (line in x) for (point in line.indices) if (line[point] < 0) line[point] = 0f
        return x
    }
}
