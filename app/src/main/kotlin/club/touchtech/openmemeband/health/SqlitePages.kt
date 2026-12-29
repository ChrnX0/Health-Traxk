package club.touchtech.openmemeband.health

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.BitSet

/**
 * Reads the rows of a SQLite file page by page. SQLite goes down from a table's first page, and gives up on all that lies below a damaged one or
 * comes after it. Here such a page costs what is on it and nothing else. How the file is laid out: https://www.sqlite.org/fileformat2.html
 *
 * Which table a page belongs to is told twice in Android's files: a page names those below it, and maps along the file name the one above each.
 * Either is enough.
 */
internal class SqlitePages(file: File) : Closeable {
    private val source = RandomAccessFile(file, "r")
    private val size: Int
    private val count: Int

    /** What each page says that it is. Only one that holds rows, or leads to those that do, says anything of use. */
    private val kinds: ByteArray

    /** The first page of the table that each page belongs to. */
    private val roots: IntArray

    /** The pages with others below them. */
    private val above = BitSet()

    /** The end of the file is missing. */
    val cutShort: Boolean

    init {
        val head = ByteBuffer.wrap(ByteArray(HEADER).also { runCatching { source.readFully(it) } })
        val told = (head.getShort(16).toInt() and 0xFFFF).let { if (it == 1) 65_536 else it }
        val whole = String(head.array(), 0, MAGIC.length, Charsets.US_ASCII) == MAGIC && told in SIZES
        // Without its first page the file is known by the map that follows it, which begins with the first page of a table.
        size = if (whole) told else SIZES.firstOrNull(::mapAt) ?: throw IOException("Nothing tells where a page begins")
        count = (source.length() / size).toInt()
        cutShort = whole && head.getInt(28) > count
        kinds = ByteArray(count + 1)
        val mapped = !whole || head.getInt(52) != 0
        val up = IntArray(count + 1)
        val listed = IntArray(count + 1)
        val each = size / 5
        for (number in 1..count) {
            val page = page(number)
            if (mapped && number >= 2 && (number - 2) % (each + 1) == 0) {
                for (entry in 0 until minOf(each, count - number)) if (page.get(5 * entry).toInt() == BELOW) up[number + 1 + entry] = page.getInt(5 * entry + 1)
                continue
            }
            val at = if (number == 1) HEADER else 0
            kinds[number] = page.get(at)
            if (kinds[number] == LEADS || kinds[number] == KEYS_AND_LEADS) runCatching {
                // The last of them stands apart from the others.
                val below = List(page.short(at + 3)) { page.getInt(page.short(at + 12 + 2 * it)) } + page.getInt(at + 8)
                if (below.all { it in 1..count }) below.forEach { listed[it] = number }
            }
        }
        for (number in 1..count) {
            if (up[number] !in 1..count) up[number] = listed[number]
            if (up[number] != 0) above.set(up[number])
        }
        roots = IntArray(count + 1) { number ->
            var top = number
            repeat(DEEPEST) { if (up[top] != 0) top = up[top] }
            top
        }
    }

    private fun mapAt(size: Int): Boolean {
        if (source.length() < size + 5L) return false
        source.seek(size.toLong())
        return ByteArray(5).also(source::readFully).contentEquals(byteArrayOf(1, 0, 0, 0, 0))
    }

    /** One that the phone can't read at all is a damaged one too. */
    private fun page(number: Int): ByteBuffer {
        val bytes = ByteArray(size)
        try {
            source.seek((number - 1L) * size)
            source.readFully(bytes)
        } catch (_: IOException) {
            bytes.fill(0)
        }
        return ByteBuffer.wrap(bytes)
    }

    private fun ByteBuffer.short(at: Int) = getShort(at).toInt() and 0xFFFF

    /**
     * Hands over each row of the table whose first page is [root]: its number and its values, in the order of the columns. In one without row
     * numbers ([keyed]) the key's columns come first. Returns in how many places something couldn't be read, or wasn't taken.
     */
    fun rows(root: Int, keyed: Boolean = false, take: (Long, List<Any?>) -> Boolean): Int {
        var gone = 0
        for (number in 1..count) {
            if (roots[number] != root) continue
            val kind = kinds[number]
            if (kind == LEADS && !keyed) continue
            if (if (keyed) kind != KEYS && kind != KEYS_AND_LEADS else kind != ROWS) {
                // What lies below a page that only led to others was found without it.
                if (keyed || !above.get(number)) gone++
                continue
            }
            val page = page(number)
            val at = if (number == 1) HEADER else 0
            val cells = page.short(at + 3)
            // Only a table without rows has a page without any.
            if (cells == 0 && number != root) gone++
            val first = at + if (kind == KEYS_AND_LEADS) 12 else 8
            for (cell in 0 until cells) {
                val row = runCatching { row(page, page.short(first + 2 * cell), kind) }.getOrNull()
                if (row == null || !take(row.first, row.second)) gone++
            }
        }
        return gone
    }

    /** What doesn't add up isn't a row: it ends in an exception. */
    private fun row(page: ByteBuffer, start: Int, kind: Byte): Pair<Long, List<Any?>> {
        val from = Reader(page, if (kind == KEYS_AND_LEADS) start + 4 else start)
        val length = from.varint().also { require(it in 1..count.toLong() * size) }.toInt()
        val number = if (kind == ROWS) from.varint() else 0
        // A long row begins here and goes on in pages of its own, each of which names the next.
        val most = if (kind == ROWS) size - 35 else (size - 12) * 64 / 255 - 23
        val least = (size - 12) * 32 / 255 - 23
        val here = if (length <= most) length else (least + (length - least) % (size - 4)).takeIf { it <= most } ?: least
        // Grows as it is found: a damaged length may be that of the whole file.
        val record = ByteArrayOutputStream(here)
        record.write(page.array(), from.at, here)
        var next = if (here < length) page.getInt(from.at + here) else 0
        while (record.size() < length) {
            require(next in 2..count)
            val more = page(next)
            record.write(more.array(), 4, minOf(size - 4, length - record.size()))
            next = more.getInt(0)
        }
        require(next == 0)
        return number to values(record.toByteArray())
    }

    /** A row says first what each value is, and then has them one after the other. */
    private fun values(record: ByteArray): List<Any?> {
        val from = Reader(ByteBuffer.wrap(record), 0)
        val end = from.varint()
        val kinds = buildList { while (from.at < end) add(from.varint()) }
        require(from.at.toLong() == end)
        return kinds.map { kind ->
            when (kind) {
                0L -> null
                in 1L..4L -> from.whole(kind.toInt())
                5L -> from.whole(6)
                6L -> from.whole(8)
                7L -> Double.fromBits(from.whole(8))
                8L, 9L -> kind - 8
                else -> {
                    require(kind in 12L..Int.MAX_VALUE)
                    val bytes = from.bytes(((kind - 12) / 2).toInt())
                    if (kind % 2 == 0L) bytes else String(bytes, Charsets.UTF_8)
                }
            }
        }.also { require(from.at == record.size) }
    }

    private class Reader(private val of: ByteBuffer, var at: Int) {
        /** Seven bits a byte, as long as the highest says that there are more; the ninth has eight. */
        fun varint(): Long {
            var value = 0L
            repeat(8) {
                val next = of.get(at++).toLong()
                value = value shl 7 or (next and 0x7F)
                if (next >= 0) return value
            }
            return value shl 8 or (of.get(at++).toLong() and 0xFF)
        }

        fun whole(length: Int): Long {
            var value = of.get(at++).toLong()
            repeat(length - 1) { value = value shl 8 or (of.get(at++).toLong() and 0xFF) }
            return value
        }

        fun bytes(length: Int): ByteArray = of.array().copyOfRange(at, at + length).also { at += length; require(at <= of.limit()) }
    }

    override fun close() = source.close()

    private companion object {
        const val MAGIC = "SQLite format 3\u0000"
        const val HEADER = 100
        const val DEEPEST = 24

        /** In the maps: a page with another above it. */
        const val BELOW = 5

        const val ROWS: Byte = 13
        const val LEADS: Byte = 5
        const val KEYS: Byte = 10
        const val KEYS_AND_LEADS: Byte = 2
        val SIZES = listOf(4_096, 16_384, 512, 1_024, 2_048, 8_192, 32_768, 65_536)
    }
}
