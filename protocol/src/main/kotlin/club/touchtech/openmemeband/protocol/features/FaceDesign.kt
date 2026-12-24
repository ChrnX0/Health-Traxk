package club.touchtech.openmemeband.protocol.features

import java.io.ByteArrayOutputStream
import java.util.IdentityHashMap
import kotlin.math.ceil
import kotlin.math.hypot

/** What the band can tell a face (docs/protocol/spec-face-rpk-formats.md §1.3). */
public enum class FaceSource(internal val code: Int) {
    /** The hour as the band shows hours: 0 to 23, or 1 to 12. */
    HOUR(0x1108),

    /** 0 to 23, however the band shows hours. */
    HOUR_OF_DAY(0x1130),
    MINUTE(0x1110),

    /** The last digit of [MINUTE]. The band works it out by itself. */
    MINUTE_DIGIT(0x1111),

    /** 1 to 12. */
    MONTH(0x1210),
    DAY(0x1218),

    /** The last digit of [DAY]. */
    DAY_DIGIT(0x1219),

    /** 0 is Sunday. */
    WEEKDAY(0x1220),

    /** Per cent. */
    BATTERY(0x4108),

    /** Today's. */
    STEPS(0x2108),
    HEART_RATE(0x2208),
    ;

    /** What this is now, when [now] knows the whole numbers. */
    internal fun value(now: (FaceSource) -> Int?): Int? = if (code and 7 == 0) now(this) else now(entries.first { it.code == code and 7.inv() })?.rem(10)
}

/** Which side of a number stays where it is when the number gets longer. */
public enum class FaceAlign { RIGHT, LEFT, CENTRE }

/** Something that a face shows. */
public sealed interface FacePart

public class FacePicture(public val image: FaceImage) : FacePart

/**
 * What the band knows of [source], in up to [places] digits with [gap] points between them. [digits] are the pictures of 0 to 9 and,
 * as the eleventh, of the dash that stands for what the band doesn't know. [unit] comes right after the number.
 */
public class FaceNumber(
    public val source: FaceSource,
    public val digits: List<FaceImage>,
    public val places: Int,
    public val align: FaceAlign,
    /** Fills the places that are left with zeros. */
    public val zeros: Boolean = false,
    public val gap: Int = 0,
    public val unit: FaceImage? = null,
) : FacePart {
    init {
        require(digits.size == 10 || digits.size == 11) { "10 digits and maybe a dash, not ${digits.size}" }
        require(places in 1..9) { "$places places" }
        require(gap in Byte.MIN_VALUE..Byte.MAX_VALUE) { "$gap points between digits" }
    }

    /** The pictures of [digits] that the band puts side by side for [value]. */
    internal fun frames(value: Int?): List<Int> = when {
        value == null -> if (digits.size < 11) listOf(0) else List(minOf(places, 2)) { DASH }
        else -> value.toString().let { if (zeros) it.padStart(places, '0') else it }.let { text -> if (text.length > places) List(places) { 8 } else text.map { it - '0' } }
    }

    private companion object {
        const val DASH = 10
    }
}

/** One of [pictures]: each is shown from its value of [source] in [from] until that of the next. */
public class FaceChoice(public val source: FaceSource, public val pictures: List<FaceImage>, public val from: List<Int>) : FacePart {
    init {
        require(pictures.size > 1) { "There is nothing to choose" }
        require(from.size == pictures.size && from.zipWithNext().all { (a, b) -> a < b }) { "Each picture starts after the one before" }
    }

    /** Each value has its own picture, from 0 on. */
    internal val byNumber: Boolean = from == from.indices.toList()

    internal fun frame(value: Int?): Int = if (value == null) 0 else from.indexOfLast { it <= value }.coerceAtLeast(0)
}

/** [part] with its corner at [x] and [y] of the screen, which has [FaceDesign.WIDTH] by [FaceDesign.HEIGHT] points. A number stands on [x] by its [FaceNumber.align]. */
public class FaceItem(public val part: FacePart, public val x: Int, public val y: Int)

/** A style: what it shows, from back to front, and what stays when the band is [asleep], if anything. */
public class FaceLayout(public val name: String, public val shown: List<FaceItem>, public val asleep: List<FaceItem> = emptyList()) {
    init {
        require(name.isNotBlank() && name.toByteArray().size < FaceDesign.STYLE_NAME) { "The name of a style has 1 to ${FaceDesign.STYLE_NAME - 1} bytes" }
        require(shown.isNotEmpty()) { "A style shows something" }
    }
}

/**
 * A watch face of our own making. [file] is what goes to the band, laid out like the faces that come with it, and [draw] is what the band
 * makes of it. The band knows it by [id], and takes one that it has already only when [version] is higher.
 */
public class FaceDesign(public val id: String, public val name: String, public val version: Int, public val styles: List<FaceLayout>) {
    init {
        require(id.length in 1..24 && id.all { it in '0'..'9' }) { "The id has 1 to 24 digits" }
        require(name.isNotBlank() && name.toByteArray().size < NAME) { "The name has 1 to ${NAME - 1} bytes" }
        require(styles.size in 1..MOST_STYLES) { "${styles.size} styles" }
        require(styles.distinctBy { it.name }.size == styles.size) { "The band finds a style by its name" }
    }

    /** The face file. The pictures that stand for the face and for each style show the moment [now]. */
    public fun file(now: (FaceSource) -> Int?): ByteArray = FaceWriter(this).write { cut(small(draw(it.shown, now))) }

    public companion object {
        public const val WIDTH: Int = 212
        public const val HEIGHT: Int = 520

        /** The size of the pictures in the list of faces. */
        public const val SMALL_WIDTH: Int = 134
        public const val SMALL_HEIGHT: Int = 328

        internal const val NAME = 0x3C
        internal const val STYLE_NAME = 0x40
        private const val MOST_STYLES = 20
        private const val BLACK = 0xFF000000.toInt()

        /** What the band shows of [items] when it knows [now]. */
        public fun draw(items: List<FaceItem>, now: (FaceSource) -> Int?): FaceImage {
            val screen = FaceImage(WIDTH, HEIGHT, IntArray(WIDTH * HEIGHT) { BLACK })
            for (item in items) when (val part = item.part) {
                is FacePicture -> screen.paint(part.image, item.x, item.y)
                is FaceChoice -> screen.paint(part.pictures[part.frame(part.source.value(now))], item.x, item.y)
                is FaceNumber -> {
                    val frames = part.frames(part.source.value(now))
                    val step = part.digits[0].width + part.gap
                    val length = frames.size * step - part.gap + (part.unit?.let { part.gap + it.width } ?: 0)
                    val left = item.x - when (part.align) {
                        FaceAlign.LEFT -> 0
                        FaceAlign.CENTRE -> length / 2
                        FaceAlign.RIGHT -> length
                    }
                    frames.forEachIndexed { i, digit -> screen.paint(part.digits[digit], left + i * step, item.y) }
                    part.unit?.let { screen.paint(it, left + frames.size * step, item.y) }
                }
            }
            return screen
        }

        private fun FaceImage.paint(over: FaceImage, x: Int, y: Int) {
            for (row in maxOf(0, -y) until minOf(over.height, height - y)) for (column in maxOf(0, -x) until minOf(over.width, width - x)) {
                val colour = over.argb[row * over.width + column]
                val at = (y + row) * width + x + column
                val alpha = colour ushr 24
                if (alpha == 255) {
                    argb[at] = colour
                } else if (alpha > 0) {
                    val under = argb[at]
                    fun mix(shift: Int) = ((((colour shr shift) and 0xFF) * alpha + ((under shr shift) and 0xFF) * (255 - alpha) + 127) / 255) shl shift
                    argb[at] = BLACK or mix(16) or mix(8) or mix(0)
                }
            }
        }
    }
}

/**
 * A picture in the shape of the screen, which is round at both ends: nothing outside, and an edge that fades to black.
 * The band shows a face by its corners too when it's one of a row.
 */
internal fun cut(image: FaceImage): FaceImage {
    val radius = image.width / 2.0
    return FaceImage(
        image.width,
        image.height,
        IntArray(image.argb.size) { i ->
            val x = i % image.width + 0.5
            val y = i / image.width + 0.5
            val inside = (radius - hypot(x - radius, y - y.coerceIn(radius, image.height - radius)) + 0.5).coerceIn(0.0, 1.0)
            val colour = image.argb[i]
            fun part(shift: Int) = (((colour shr shift) and 0xFF) * inside + 0.5).toInt() shl shift
            if (inside == 0.0) 0 else (0xFF shl 24) or part(16) or part(8) or part(0)
        },
    )
}

/** A solid picture of the whole screen in the size of the list of faces. Each point is the average of those that it stands for. */
internal fun small(image: FaceImage): FaceImage {
    val width = FaceDesign.SMALL_WIDTH
    val height = FaceDesign.SMALL_HEIGHT
    val columns = shares(image.width, width)
    val rows = shares(image.height, height)
    return FaceImage(
        width,
        height,
        IntArray(width * height) { i ->
            val sum = DoubleArray(3)
            for ((y, tall) in rows[i / width]) for ((x, wide) in columns[i % width]) {
                val colour = image.argb[y * image.width + x]
                for (c in 0..2) sum[c] += ((colour shr (16 - 8 * c)) and 0xFF) * tall * wide
            }
            sum.fold(0xFF) { all, part -> (all shl 8) or (part + 0.5).toInt().coerceAtMost(255) }
        },
    )
}

/** For each of [to] points in a row, which of the [from] points it stands for, and how much of it each one is. */
private fun shares(from: Int, to: Int): List<List<Pair<Int, Double>>> = List(to) { i ->
    val start = i * from.toDouble() / to
    val end = (i + 1) * from.toDouble() / to
    (start.toInt() until minOf(from, ceil(end).toInt())).map { it to (minOf(end, it + 1.0) - maxOf(start, it.toDouble())) / (end - start) }
}

/** Lays a [FaceDesign] out as a file, in the order of the faces that come with the band (docs/protocol/spec-face-rpk-formats.md §1.2 to §1.6). */
private class FaceWriter(private val design: FaceDesign) {
    /** Something that is in the file once, wherever it's used. The band knows it by [uid], its kind and its number among those of that kind. */
    private class Resource(val uid: Int, val bytes: ByteArray)

    private val resources = ArrayList<Resource>()
    private val made = IdentityHashMap<Any, Resource>()

    private fun resource(kind: Int, key: Any, bytes: () -> ByteArray): Resource = made.getOrPut(key) {
        val content = bytes()
        Resource((kind shl 24) or resources.count { it.uid ushr 24 == kind }, content).also(resources::add)
    }

    private fun picture(image: FaceImage) = resource(PICTURE, image) { PictureBlock.one(image) }

    private fun list(images: List<FaceImage>) = resource(LIST, images) { PictureBlock.list(images) }

    /** What [part] is made of. The first is the part itself. */
    private fun resources(part: FacePart): List<Resource> = when (part) {
        is FacePicture -> listOf(picture(part.image))
        is FaceNumber -> {
            val digits = list(part.digits)
            val unit = part.unit?.let(::picture)
            val number = resource(DATA, part) {
                val how = part.align.ordinal or (if (part.zeros) 4 else 0) or (1 shl 4)
                le16(part.source.code) + byteArrayOf(part.places.toByte(), how.toByte()) + le16(0) + le16(NUMBER_STEP) + le32(digits.uid) +
                    byteArrayOf(0, part.gap.toByte(), 0, 0) + le32(unit?.uid ?: 0)
            }
            listOfNotNull(number, digits, unit)
        }
        is FaceChoice -> {
            val pictures = list(part.pictures)
            val choice = resource(DATA, part) {
                val values = if (part.byNumber) ByteArray(0) else part.from.flatMap { le32(it).asList() }.toByteArray()
                le16(part.source.code) + byteArrayOf(0, 0x20) + le32(0) + le32(pictures.uid) + byteArrayOf(0, (if (part.byNumber) 0 else 2).toByte(), 0, 0) + values
            }
            listOf(choice, pictures)
        }
    }

    private class Record(val name: String, val asleep: Boolean, val items: List<Pair<Resource, FaceItem>>, val used: List<Resource>)

    private fun record(name: String, asleep: Boolean, items: List<FaceItem>): Record {
        val parts = items.map { resources(it.part) }
        return Record(name, asleep, items.mapIndexed { i, item -> parts[i][0] to item }, parts.flatten().distinct().sortedBy { it.uid })
    }

    fun write(preview: (FaceLayout) -> FaceImage): ByteArray {
        val previews = design.styles.map { PictureBlock.one(preview(it)) }
        val records = design.styles.flatMap { style ->
            listOfNotNull(record(style.name, false, style.shown), style.asleep.ifEmpty { null }?.let { record(style.name, true, it) })
        }
        // Where everything goes: the records, their tables, their layouts, and then what the tables point at.
        var at = HEADER + RECORD * records.size
        val tables = records.map { r -> at.also { at += ENTRY * (r.items.size + r.used.size) } }
        val layouts = records.map { r -> at.also { at += ENTRY * r.items.size } }
        val places = IdentityHashMap<Resource, Int>()
        val ordered = resources.filter { it.uid ushr 24 == DATA } + resources.filter { it.uid ushr 24 != DATA }
        for (r in ordered) places[r] = at.also { at += r.bytes.size }
        val pictures = previews.map { p -> at.also { at += p.size } }

        val out = ByteArrayOutputStream(at)
        out.write(header(records, pictures[0]))
        var style = -1
        records.forEachIndexed { i, r ->
            if (!r.asleep) style++
            out.write(le32(NAMED) + le32(if (r.asleep) 0 else pictures[style]))
            var table = tables[i]
            repeat(KINDS) { kind ->
                val count = if (kind == LAYOUT) r.items.size else r.used.count { it.uid ushr 24 == kind }
                out.write(le32(count) + le32(table))
                table += ENTRY * count
            }
            out.write(r.name.toByteArray().copyOf(FaceDesign.STYLE_NAME) + le32(0) + le16(if (r.asleep) 1 else 0) + le16(0))
        }
        records.forEachIndexed { i, r ->
            r.items.indices.forEach { out.write(entry(it, layouts[i] + ENTRY * it, ENTRY)) }
            r.used.forEach { out.write(entry(it.uid, places.getValue(it), it.bytes.size)) }
        }
        for (r in records) for ((part, item) in r.items) out.write(le32(part.uid) + le16(item.x) + le16(item.y) + le32(0) + le32(0))
        ordered.forEach { out.write(it.bytes) }
        previews.forEach(out::write)
        return out.toByteArray().also { check(it.size == at) { "${it.size} bytes instead of $at" } }
    }

    private fun entry(uid: Int, at: Int, size: Int) = le32(uid) + le32(0) + le32(at) + le32(size)

    private fun header(records: List<Record>, preview: Int): ByteArray {
        val flags = (if (design.styles.size > 1) EDITABLE else 0) or (if (records.any { it.asleep }) HAS_ASLEEP else 0)
        val fields = le32(MAGIC) + le32(design.version) + le32(0) + le32(0) + le32(FORMAT) + le16(0) + le16(1) +
            byteArrayOf(0, 0, 0, 0, records.size.toByte(), 0) + le16(flags) + le32(preview) + le32(0) + design.id.toByteArray()
        return fields.copyOf(NAME_AT) + design.name.toByteArray().copyOf(HEADER - NAME_AT)
    }

    private companion object {
        const val MAGIC = 0x1234A55A
        const val FORMAT = 0x800
        const val HEADER = 0xA8
        const val NAME_AT = 0x68

        /** A record of 0x58 bytes and the name of its style in 0x48. */
        const val RECORD = 0xA0
        const val NAMED = 0x80000000.toInt()
        const val ENTRY = 16
        const val EDITABLE = 2
        const val HAS_ASLEEP = 4

        const val KINDS = 10
        const val LAYOUT = 0
        const val PICTURE = 2
        const val LIST = 3
        const val DATA = 7

        /** In every number of the faces that come with the band. */
        const val NUMBER_STEP = 1000
    }
}
