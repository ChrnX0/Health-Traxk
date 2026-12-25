package club.touchtech.openmemeband.protocol.features

/**
 * A face file, drawn the way the program of the band draws it (docs/protocol/spec-face-rpk-formats.md), so that a test can look at what a
 * file shows at a given moment. It knows pictures, numbers made of digit pictures and pictures chosen by a value.
 * [leftOut] has what a record asks for beyond that.
 */
internal class FaceScene(private val face: ByteArray) {
    class Record(val name: String, val kind: Int, val preview: Int, val tables: List<Pair<Int, Int>>)

    val records: List<Record> = buildList {
        val head = if (u32(0x10) == 0x800) 0x58 else 0x68
        val table = u8(0x1D).takeIf { it != 0 } ?: u8(0x18)
        var at = 0xA8 + 4 * table
        repeat(u8(0x1C)) {
            val tables = List(10) { u32(at + 8 + 8 * it) to u32(at + 12 + 8 * it) }
            val block = at + head
            val bits = u16(block + 0x44)
            val name = String(face, block, (0 until 0x40).first { it == 0x3F || face[block + it] == 0.toByte() }, Charsets.UTF_8)
            add(Record(name, bits and 3, u32(at + 4), tables))
            at = block + 0x48 + 4 * ((bits shr 2) and 0xFF)
        }
    }

    val leftOut = mutableListOf<String>()

    /** What [record] shows when each source of data has the [value] it's asked for, or null for one that the band doesn't know now. */
    fun draw(record: Record, value: (Int) -> Int?): FaceImage {
        val screen = IntArray(WIDTH * HEIGHT) { BLACK }
        val (count, at) = record.tables[0]
        repeat(count) { i ->
            val item = u32(at + 16 * i + 8)
            val uid = u32(item)
            val x = s16(item + 4)
            val y = s16(item + 6)
            when (uid ushr 24) {
                IMAGE -> paint(screen, picture(find(record, uid)), x, y)
                DATA -> data(record, screen, find(record, uid), x, y, value)
                else -> leftOut += "%08x".format(uid)
            }
        }
        return FaceImage(WIDTH, HEIGHT, screen)
    }

    private fun data(record: Record, screen: IntArray, at: Int, x: Int, y: Int, value: (Int) -> Int?) {
        val source = u16(at)
        val digit = source and 7
        val whole = value(source and 7.inv())
        val now = if (digit == 0) whole else whole?.let { v -> (1 until digit).fold(v) { n, _ -> n / 10 } % 10 }
        when (u8(at + 3) shr 4) {
            NUMBER -> number(record, screen, at, x, y, now)
            CHOICE -> choice(record, screen, at, x, y, now)
            else -> leftOut += "data kind ${u8(at + 3) shr 4}"
        }
    }

    private fun number(record: Record, screen: IntArray, at: Int, x: Int, y: Int, value: Int?) {
        val list = frames(find(record, u32(at + 8)))
        val most = u8(at + 2) and 0xF
        val text = when {
            value == null -> if (list.size < 11) "0" else if (most == 1) "-" else "--"
            u8(at + 3) and 4 != 0 -> value.toString().padStart(most, '0')
            else -> value.toString()
        }.let { if (it.length > most) "8".repeat(most) else it }
        val gap = face[at + 0x0D].toInt()
        val unit = u32(at + 0x10).takeIf { it != 0 }?.let { picture(find(record, it)) }
        val total = gap * (text.length - 1) + text.length * list[0].width + (unit?.let { gap + it.width } ?: 0)
        var left = x - when (u8(at + 3) and 3) {
            1 -> 0
            2 -> total / 2
            else -> total
        }
        for (c in text) {
            paint(screen, list[if (c == '-') 10 else c - '0'], left, y)
            left += list[0].width + gap
        }
        unit?.let { paint(screen, it, left, y) }
    }

    private fun choice(record: Record, screen: IntArray, at: Int, x: Int, y: Int, value: Int?) {
        val list = frames(find(record, u32(at + 8)))
        val bits = u8(at + 0x0D)
        val moved = bits and 1 != 0
        val limits = bits and 2 != 0
        val step = if (moved && limits) 8 else 4
        val entries = if (moved || limits) list.indices.map { at + 0x10 + step * it } else emptyList()
        val frame = when {
            value == null -> if (bits and 4 != 0) list.lastIndex else 0
            limits -> entries.indexOfLast { u32(it + step - 4) <= value }.coerceAtLeast(0)
            else -> value.coerceIn(list.indices)
        }
        val dx = if (moved) s16(entries[frame]) else 0
        val dy = if (moved) s16(entries[frame] + 2) else 0
        paint(screen, list[frame], x + dx, y + dy)
    }

    private fun find(record: Record, uid: Int): Int {
        val (count, at) = record.tables[uid ushr 24]
        val entry = (0 until count).map { at + 16 * it }.firstOrNull { u32(it) == uid } ?: error("no %08x in ${record.name}".format(uid))
        check(u32(entry + 8) + u32(entry + 12) <= face.size) { "%08x is past the end".format(uid) }
        return u32(entry + 8)
    }

    fun picture(at: Int): FaceImage = checkNotNull(FacePreview.decodeBlock(face, at)) { "no picture at $at" }

    /** The pictures of the list at [at]. Each has a palette of its own. */
    private fun frames(at: Int): List<FaceImage> {
        val sign = u8(at)
        val count = u8(at + 1)
        val packed = u16(at + 2) == 4
        val payload = at + 12
        var next = payload + if (packed) 4 * count else 0
        return List(count) { i ->
            val length = if (packed) u32(payload + 4 * i) and 0xFFFFFF else u32(at + 8) / count
            val block = ByteArray(12 + length)
            face.copyInto(block, 0, at, at + 8)
            block[0] = sign.toByte()
            block[1] = if (packed) 4 else 0
            for (b in 0 until 4) block[8 + b] = (length shr (8 * b)).toByte()
            face.copyInto(block, 12, next, next + length)
            next += length
            checkNotNull(FacePreview.decodeBlock(block, 0)) { "no picture $i in the list at $at" }
        }
    }

    private fun paint(screen: IntArray, picture: FaceImage, x: Int, y: Int) {
        for (row in 0 until picture.height) for (column in 0 until picture.width) {
            val px = x + column
            val py = y + row
            if (px !in 0 until WIDTH || py !in 0 until HEIGHT) continue
            val over = picture.argb[row * picture.width + column]
            val a = over ushr 24
            val under = screen[py * WIDTH + px]
            fun mix(shift: Int) = (((over shr shift) and 0xFF) * a + ((under shr shift) and 0xFF) * (255 - a) + 127) / 255
            screen[py * WIDTH + px] = BLACK or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
        }
    }

    private fun u8(at: Int) = face[at].toInt() and 0xFF
    private fun u16(at: Int) = u8(at) or (u8(at + 1) shl 8)
    private fun s16(at: Int) = u16(at).toShort().toInt()
    private fun u32(at: Int) = u16(at) or (u16(at + 2) shl 16)

    companion object {
        const val WIDTH = 212
        const val HEIGHT = 520
        private const val BLACK = 0xFF000000.toInt()
        private const val IMAGE = 2
        private const val DATA = 7
        private const val NUMBER = 1
        private const val CHOICE = 2
    }
}
