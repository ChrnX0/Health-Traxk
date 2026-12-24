package club.touchtech.openmemeband.protocol.features

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * The part of a photo that fills the screen of the band: as much as fits, [zoom] times closer, with the point at [x] and [y] of the photo,
 * from 0 to 1, in the middle. Near its edge the photo stays where it still covers the whole screen.
 */
public data class PhotoCrop(val x: Double = 0.5, val y: Double = 0.5, val zoom: Double = 1.0) {
    /** A part of a photo, in its points. */
    public class Area internal constructor(public val left: Double, public val top: Double, public val width: Double, public val height: Double)

    /** What is seen of a photo of [width] by [height] points. */
    public fun area(width: Int, height: Int): Area {
        val each = whole(width, height) / zoom
        val across = FaceDesign.WIDTH * each
        val down = FaceDesign.HEIGHT * each
        fun start(middle: Double, length: Double, all: Int) = (middle * all - length / 2).coerceIn(0.0, maxOf(0.0, all - length))
        return Area(start(x, across, width), start(y, down, height), across, down)
    }

    /** After a finger took the photo [right] and [down], in widths and heights of the screen. */
    public fun dragged(right: Double, down: Double, width: Int, height: Int): PhotoCrop {
        val area = area(width, height)
        return at(area.left - right * area.width, area.top - down * area.height, zoom, width, height)
    }

    /** [times] as close, with what is at [atX] and [atY] of the screen, from 0 to 1, still there. */
    public fun closer(times: Double, atX: Double, atY: Double, width: Int, height: Int): PhotoCrop {
        val area = area(width, height)
        val next = (zoom * times).coerceIn(1.0, closest(width, height))
        val share = zoom / next
        return at(area.left + atX * area.width * (1 - share), area.top + atY * area.height * (1 - share), next, width, height)
    }

    /** The photo as big as the screen. [points] gives the colours of a part of the photo, row by row. */
    public fun cut(width: Int, height: Int, points: (x: Int, y: Int, width: Int, height: Int) -> IntArray): FaceImage {
        val area = area(width, height)
        val columns = Shares(area.left, area.width, FaceDesign.WIDTH, width)
        val rows = Shares(area.top, area.height, FaceDesign.HEIGHT, height)
        val part = points(columns.first, rows.first, columns.count, rows.count)
        // Each line as wide as the screen first, and then the lines together.
        val lines = Array(3) { FloatArray(rows.count * FaceDesign.WIDTH) }
        for (row in 0 until rows.count) for (to in 0 until FaceDesign.WIDTH) {
            var red = 0f
            var green = 0f
            var blue = 0f
            for (from in columns.starts[to] until columns.starts[to] + columns.shares[to].size) {
                val colour = part[row * columns.count + from]
                val share = columns.shares[to][from - columns.starts[to]]
                red += share * ((colour shr 16) and 0xFF)
                green += share * ((colour shr 8) and 0xFF)
                blue += share * (colour and 0xFF)
            }
            val at = row * FaceDesign.WIDTH + to
            lines[0][at] = red
            lines[1][at] = green
            lines[2][at] = blue
        }
        val argb = IntArray(FaceDesign.WIDTH * FaceDesign.HEIGHT)
        for (to in 0 until FaceDesign.HEIGHT) for (column in 0 until FaceDesign.WIDTH) {
            var colour = 0xFF
            for (line in lines) {
                var sum = 0.5f
                rows.shares[to].forEachIndexed { i, share -> sum += share * line[(rows.starts[to] + i) * FaceDesign.WIDTH + column] }
                colour = (colour shl 8) or sum.toInt().coerceIn(0, 255)
            }
            argb[to * FaceDesign.WIDTH + column] = colour
        }
        return FaceImage(FaceDesign.WIDTH, FaceDesign.HEIGHT, argb)
    }

    private fun at(left: Double, top: Double, zoom: Double, width: Int, height: Int): PhotoCrop {
        val each = whole(width, height) / zoom
        val put = PhotoCrop((left + FaceDesign.WIDTH * each / 2) / width, (top + FaceDesign.HEIGHT * each / 2) / height, zoom).area(width, height)
        return PhotoCrop((put.left + put.width / 2) / width, (put.top + put.height / 2) / height, zoom)
    }

    public companion object {
        /** A point of the photo gets no bigger than this on the screen. */
        private const val BIGGEST_POINT = 3

        /** The most zoom that still has something to show of a photo of [width] by [height] points. */
        public fun closest(width: Int, height: Int): Double = maxOf(1.0, BIGGEST_POINT * whole(width, height))

        /** How many points of the photo go in one of the screen when as much of it as fits is seen. */
        private fun whole(width: Int, height: Int): Double = minOf(width.toDouble() / FaceDesign.WIDTH, height.toDouble() / FaceDesign.HEIGHT)
    }
}

/** For each of [to] points in a row, how much of it comes from each of the [all] points of a photo, of which it shows [length] from [start] on. */
private class Shares(start: Double, length: Double, to: Int, all: Int) {
    /** The points of the photo that count, from [first] on. */
    val first: Int
    val count: Int

    /** For each point of the row, its first one from [first] on, and the share of that one and of the next ones. */
    val starts = IntArray(to)
    val shares: Array<FloatArray>

    init {
        val each = length / to
        val reach = maxOf(1.0, each)
        shares = Array(to) { i ->
            val middle = start + (i + 0.5) * each
            val from = ceil(middle - reach - 0.5).toInt().coerceIn(0, all - 1)
            val until = floor(middle + reach - 0.5).toInt().coerceIn(from, all - 1)
            starts[i] = from
            val weights = DoubleArray(until - from + 1) { weight(abs(from + it + 0.5 - middle) / reach, small = each > 1) }
            val sum = weights.sum()
            FloatArray(weights.size) { if (sum > 0) (weights[it] / sum).toFloat() else 1f / weights.size }
        }
        first = starts.min()
        count = starts.indices.maxOf { starts[it] + shares[it].size } - first
        for (i in starts.indices) starts[i] -= first
    }

    /** How much a point counts at this distance, from 0 to 1. What gets [small] keeps its edges sharp, and what gets bigger goes evenly from point to point. */
    private fun weight(away: Double, small: Boolean): Double = when {
        away >= 1 -> 0.0
        !small -> 1 - away
        away == 0.0 -> 1.0
        else -> sin(PI * away) / (PI * away) * (0.54 + 0.46 * cos(PI * away))
    }
}
