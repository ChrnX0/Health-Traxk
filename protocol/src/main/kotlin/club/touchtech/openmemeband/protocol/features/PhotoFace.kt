package club.touchtech.openmemeband.protocol.features

import kotlin.math.hypot
import kotlin.math.pow

/** How the hour of a [PhotoFace] looks: hours over minutes and tall, in one line, or in a small line that leaves room for the photo. */
public enum class FaceClock { BIG, LINE, SMALL }

public enum class FacePlace { TOP, MIDDLE, BOTTOM }

/** What a [PhotoFace] tells besides the hour. */
public enum class FaceExtra { DATE, BATTERY, STEPS, HEART_RATE }

/** What makes a [PhotoFace] of many photos go to the next. */
public enum class PhotoTurns {
    /** The person, on the band: each photo is a style. */
    BY_HAND,

    /** Every minute, which is nearly every time that somebody looks. */
    MINUTE,

    /** From six in the morning on, in the order of the photos. The last one stays for the night. */
    DAY,

    /** One a day. */
    DAILY,
}

/** The words of a face in the language of the person. */
public class FaceWords(
    /** Short, from Sunday on. */
    public val weekdays: List<String>,
    public val months: List<String>,
    public val steps: String,
    public val heartRate: String,
    /** The day comes after the month. */
    public val monthFirst: Boolean,
) {
    init {
        require(weekdays.size == 7 && months.size == 12) { "${weekdays.size} days and ${months.size} months" }
    }
}

/** Draws the words of a face. */
public interface FaceLetters {
    /** How many points wide [text] is when its capitals and digits are [size] points tall. */
    public fun width(text: String, size: Int): Int

    /** [text] in white, with nothing around it, in [width] by [height] points. It stands on a line [base] points under the top and leans on the side that [align] says. */
    public fun draw(text: String, size: Int, width: Int, height: Int, base: Int, align: FaceAlign): FaceImage
}

/** A watch face made of the person's own photos, with a clock in [colour] on them. */
public data class PhotoFace(
    val clock: FaceClock,
    val place: FacePlace,
    val colour: Int,
    val extras: Set<FaceExtra>,
    val turns: PhotoTurns,
    /** The hour stays, faint and on black, when the band sleeps. */
    val asleep: Boolean,
) {
    /** The styles of a [FaceDesign] with these [photos], each as big as the screen. [name] says what each style is called. */
    public fun styles(photos: List<FaceImage>, letters: FaceLetters, words: FaceWords, name: (Int) -> String): List<FaceLayout> {
        require(photos.size in 1..MOST) { "${photos.size} photos" }
        require(photos.all { it.width == FaceDesign.WIDTH && it.height == FaceDesign.HEIGHT }) { "A photo isn't as big as the screen" }
        val look = PhotoLook(this, letters, words)
        val backs = photos.map(look::behind)
        fun style(i: Int, back: FacePart) = FaceLayout(name(i), listOf(FaceItem(back, 0, 0)) + look.shown, if (asleep) look.asleep else emptyList())
        return if (photos.size == 1 || turns == PhotoTurns.BY_HAND) backs.mapIndexed { i, back -> style(i, FacePicture(back)) } else listOf(style(0, turns(backs)))
    }

    private fun turns(photos: List<FaceImage>): FaceChoice {
        /** One photo for each value from 0 on, over and over. */
        fun round(source: FaceSource, values: Int) = FaceChoice(source, List(values) { photos[it % photos.size] }, from = List(values) { it })
        return when (turns) {
            PhotoTurns.DAY -> FaceChoice(FaceSource.HOUR_OF_DAY, listOf(photos.last()) + photos, from = listOf(0) + photos.indices.map { MORNING + it * (24 - MORNING) / photos.size })
            PhotoTurns.DAILY -> if (photos.size <= 7) round(FaceSource.WEEKDAY, 7) else round(FaceSource.DAY_DIGIT, 10)
            else -> round(FaceSource.MINUTE_DIGIT, 10)
        }
    }

    public companion object {
        /** The most photos in one face. */
        public const val MOST: Int = 10

        private const val MORNING = 6
    }
}

/** Where the words of a [PhotoFace] go and how they look. */
private class PhotoLook(private val face: PhotoFace, private val letters: FaceLetters, private val words: FaceWords) {
    /** Words in a line, [size] points tall and [width] wide. [items] puts them where the left and the top of the line are. */
    private class Line(val size: Int, val width: Int, val clock: Boolean = false, val items: (left: Int, top: Int) -> List<FaceItem>)

    private val smallDigits = HashMap<Int, List<FaceImage>>()

    private fun digits(size: Int) = smallDigits.getOrPut(size) { pictures(FIGURES, size, FaceAlign.CENTRE) }

    private val lines: List<Line> = buildList {
        if (FaceExtra.DATE in face.extras) add(date())
        addAll(clock())
        if (FaceExtra.BATTERY in face.extras) add(number(FaceSource.BATTERY, 3, "%"))
        if (FaceExtra.STEPS in face.extras) add(number(FaceSource.STEPS, 5, " ${words.steps}"))
        if (FaceExtra.HEART_RATE in face.extras) add(number(FaceSource.HEART_RATE, 3, " ${words.heartRate}"))
    }

    /** The top of each line, from the top of the first. */
    private val tops: List<Int> = lines.zipWithNext().runningFold(0) { top, (above, below) ->
        top + above.size + if (above.clock && below.clock) BETWEEN_HOURS else if (above.clock || below.clock) AROUND_CLOCK else BETWEEN_LINES
    }

    private val top: Int = run {
        val last = FaceDesign.HEIGHT - tops.last() - lines.last().size
        val fits = (0..last).filter { start -> lines.indices.all { fits(lines[it], start + tops[it]) } }
        when (face.place) {
            FacePlace.TOP -> fits.first()
            FacePlace.MIDDLE -> last / 2
            FacePlace.BOTTOM -> fits.last()
        }
    }

    private fun fits(line: Line, top: Int): Boolean = listOf(top, top + line.size).all { y ->
        hypot(line.width / 2.0, y - y.toDouble().coerceIn(ROUND, FaceDesign.HEIGHT - ROUND)) <= ROUND - MARGIN
    }

    private fun left(line: Line) = (FaceDesign.WIDTH - line.width) / 2

    val shown: List<FaceItem> = lines.flatMapIndexed { i, line -> line.items(left(line), top + tops[i]) }

    /** The hour alone, as the edge of its digits, where it is when the band is awake. */
    val asleep: List<FaceItem> by lazy {
        val made = HashMap<List<FaceImage>, List<FaceImage>>()
        fun faint(image: FaceImage, size: Int) = image.edge(maxOf(2, size / 40)).dimmed()
        lines.withIndex().filter { it.value.clock }.flatMap { (i, line) ->
            line.items(left(line), top + tops[i]).map { item ->
                val part = when (val part = item.part) {
                    is FaceNumber -> FaceNumber(part.source, made.getOrPut(part.digits) { part.digits.map { faint(it, line.size) } }, part.places, part.align, part.zeros, part.gap)
                    is FacePicture -> FacePicture(faint(part.image, line.size))
                    is FaceChoice -> part
                }
                FaceItem(part, item.x, item.y)
            }
        }
    }

    /** [texts] in the colour of the face, each [size] tall and in a picture of the same size as the others, with room for accents and tails. */
    private fun pictures(texts: List<String>, size: Int, align: FaceAlign): List<FaceImage> {
        val width = texts.maxOf { letters.width(it, size) }
        val rgb = face.colour and 0xFFFFFF
        return texts.map { text ->
            val drawn = letters.draw(text, size, width, size + 2 * around(size), size + around(size), align)
            FaceImage(drawn.width, drawn.height, IntArray(drawn.argb.size) { (drawn.argb[it] and 0xFF000000.toInt()) or rgb })
        }
    }

    private fun around(size: Int) = if (size > SMALL) size / 20 + 1 else size * 2 / 5

    private fun widest(texts: List<String>, size: Int) = texts.maxOf { letters.width(it, size) }

    /** How tall a line of words is, when [width] says how wide it gets: smaller where the words of a language are long. */
    private fun size(width: (Int) -> Int): Int = (SMALL downTo 1).first { width(it) <= WIDE }

    private fun date(): Line {
        val size = size { widest(words.weekdays, it) + widest(words.months, it) + 2 * widest(FIGURES, it) + 2 * letters.width(" ", it) }
        val weekdays = pictures(words.weekdays, size, FaceAlign.RIGHT)
        val months = pictures(words.months, size, if (words.monthFirst) FaceAlign.CENTRE else FaceAlign.LEFT)
        val day = FaceNumber(FaceSource.DAY, digits(size), 2, if (words.monthFirst) FaceAlign.LEFT else FaceAlign.CENTRE)
        val gap = letters.width(" ", size)
        val days = 2 * digits(size)[0].width
        return Line(size, weekdays[0].width + months[0].width + days + 2 * gap) { left, top ->
            val y = top - around(size)
            val second = left + weekdays[0].width + gap
            val weekday = FaceItem(FaceChoice(FaceSource.WEEKDAY, weekdays, from = List(7) { it }), left, y)
            val month = FaceChoice(FaceSource.MONTH, months, from = List(12) { it + 1 })
            if (words.monthFirst) {
                listOf(weekday, FaceItem(month, second, y), FaceItem(day, second + months[0].width + gap, y))
            } else {
                listOf(weekday, FaceItem(day, second + days / 2, y), FaceItem(month, second + days + gap, y))
            }
        }
    }

    private fun number(source: FaceSource, places: Int, unit: String): Line {
        val size = size { places * widest(FIGURES, it) + letters.width(unit, it) }
        val after = pictures(listOf(unit), size, FaceAlign.LEFT).single()
        val number = FaceNumber(source, digits(size), places, FaceAlign.CENTRE, unit = after)
        return Line(size, places * digits(size)[0].width + after.width) { _, top -> listOf(FaceItem(number, FaceDesign.WIDTH / 2, top - around(size))) }
    }

    private fun clock(): List<Line> {
        fun hours(digits: List<FaceImage>) = FaceNumber(FaceSource.HOUR, digits, 2, FaceAlign.LEFT, zeros = true)
        fun minutes(digits: List<FaceImage>) = FaceNumber(FaceSource.MINUTE, digits, 2, FaceAlign.LEFT, zeros = true)
        if (face.clock == FaceClock.BIG) {
            val size = (TALLEST downTo 1).first { 2 * widest(DIGITS, it) <= WIDEST }
            val digits = pictures(DIGITS, size, FaceAlign.CENTRE)
            return listOf(hours(digits), minutes(digits)).map { number ->
                Line(size, 2 * digits[0].width, clock = true) { left, top -> listOf(FaceItem(number, left, top - around(size))) }
            }
        }
        val (tallest, room) = if (face.clock == FaceClock.LINE) 72 to 184 else 34 to 130
        val size = (tallest downTo 1).first { 4 * widest(DIGITS, it) + letters.width(":", it) <= room }
        val digits = pictures(DIGITS, size, FaceAlign.CENTRE)
        val colon = pictures(listOf(":"), size, FaceAlign.CENTRE).single()
        val two = 2 * digits[0].width
        return listOf(
            Line(size, 2 * two + colon.width, clock = true) { left, top ->
                val y = top - around(size)
                listOf(FaceItem(hours(digits), left, y), FaceItem(FacePicture(colon), left + two, y), FaceItem(minutes(digits), left + two + colon.width, y))
            },
        )
    }

    /** [photo], darker behind the words when they couldn't be read on it. */
    fun behind(photo: FaceImage): FaceImage {
        val dark = DoubleArray(photo.height) { 1.0 }
        lines.forEachIndexed { i, line ->
            val from = maxOf(0, top + tops[i] - NEAR)
            val to = minOf(photo.height, top + tops[i] + line.size + NEAR)
            val across = maxOf(0, left(line) - NEAR) until minOf(photo.width, left(line) + line.width + NEAR)
            val lights = (from until to).flatMap { y -> across.map { x -> light(photo.argb[y * photo.width + x]) } }.sorted()
            // Letters this tall are read with less contrast (WCAG 2.2, 1.4.3).
            val most = (light(face.colour) + 0.05) / (if (line.size > 40) 3.0 else 4.5) - 0.05
            val there = lights[lights.size * 97 / 100]
            if (there <= most) return@forEachIndexed
            val share = grey(most) / grey(there)
            for (y in dark.indices) {
                // It fades towards the middle of the screen, and goes on to the end that is near.
                val away = if (y < from) (if (from < ROUND) 0 else from - y) else if (y >= to) (if (to > photo.height - ROUND) 0 else y - to + 1) else 0
                val near = (1 - away / FADE).coerceAtLeast(0.0)
                dark[y] = minOf(dark[y], 1 - (1 - share) * near * near * (3 - 2 * near))
            }
        }
        if (dark.all { it == 1.0 }) return photo
        return FaceImage(photo.width, photo.height, IntArray(photo.argb.size) { photo.argb[it].darker(dark[it / photo.width]) })
    }

    /** How light a colour is, from 0 to 1, by the same recipe that says what can be read. */
    private fun light(colour: Int): Double = 0.2126 * LIGHT[(colour shr 16) and 0xFF] + 0.7152 * LIGHT[(colour shr 8) and 0xFF] + 0.0722 * LIGHT[colour and 0xFF]

    /** The grey, from 0 to 1, that is this [light]. */
    private fun grey(light: Double): Double = if (light <= 0.0031308) light * 12.92 else 1.055 * light.pow(1 / 2.4) - 0.055

    private fun Int.darker(share: Double): Int {
        fun part(shift: Int) = (((this shr shift) and 0xFF) * share + 0.5).toInt() shl shift
        return (this and 0xFF000000.toInt()) or part(16) or part(8) or part(0)
    }

    /** Only the [wide] points along the edge of what is drawn. */
    private fun FaceImage.edge(wide: Int): FaceImage {
        fun alpha(x: Int, y: Int) = if (x in 0 until width && y in 0 until height) argb[y * width + x] ushr 24 else 0
        val disc = (-wide..wide).flatMap { y -> (-wide..wide).map { x -> x to y } }.filter { (x, y) -> x * x + y * y <= wide * wide }
        return FaceImage(
            width,
            height,
            IntArray(argb.size) { i ->
                val inner = if (argb[i] ushr 24 == 0) 0 else disc.minOf { (dx, dy) -> alpha(i % width + dx, i / width + dy) }
                ((argb[i] ushr 24) * (255 - inner) / 255 shl 24) or (argb[i] and 0xFFFFFF)
            },
        )
    }

    private fun FaceImage.dimmed() = FaceImage(width, height, IntArray(argb.size) { argb[it].darker(0.7) })

    private companion object {
        val DIGITS = (0..9).map { "$it" }

        /** With what the band shows for a number that it doesn't know. */
        val FIGURES = DIGITS + "–"
        val LIGHT = DoubleArray(256) { (it / 255.0).let { part -> if (part <= 0.04045) part / 12.92 else ((part + 0.055) / 1.055).pow(2.4) } }

        /** The screen ends in half circles of this radius, and no word comes nearer to the edge than [MARGIN]. */
        const val ROUND = FaceDesign.WIDTH / 2.0
        const val MARGIN = 8

        /** The widest line that fits between the ends. */
        const val WIDE = FaceDesign.WIDTH - 2 * MARGIN

        const val SMALL = 18
        const val TALLEST = 120
        const val WIDEST = 180

        const val BETWEEN_HOURS = 10
        const val AROUND_CLOCK = 14
        const val BETWEEN_LINES = 12

        /** The photo gets darker this far around the words, and lighter again over [FADE] points. */
        const val NEAR = 6
        const val FADE = 70.0
    }
}
