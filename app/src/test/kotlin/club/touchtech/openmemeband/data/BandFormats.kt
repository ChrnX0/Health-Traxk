package club.touchtech.openmemeband.data

/**
 * Reads a message as a Band 10 with firmware 3.2.7 does, by the format of each kind of message (`band-formats-3.2.7.txt`). The band
 * decodes what the phone sends once, whole: if any part of it doesn't fit, all of it is dropped, and nothing says so
 * (docs/protocol/spec-message-formats.md).
 */
object BandFormats {
    class Reading {
        /** Why the band drops the whole message. Empty for one that it reads. */
        val wrong = mutableListOf<String>()

        /** What is lost of a message that it reads. */
        val skipped = mutableListOf<String>()
    }

    fun read(message: ByteArray): Reading = Reading().also { it.read(message, kinds.getValue(0), "") }

    /**
     * What a Band 10 could say at [path], 10 and 8 being how it measures the pulse: every number 1, every text empty, two of what comes any
     * number of times. With [all] that it has a place for, or only with what always comes.
     */
    fun sample(vararg path: Int, all: Boolean): ByteArray = sample(path.fold(0) { kind, field -> kinds.getValue(kind).getValue(field).size!! }, all).encode()

    /** The body of [service] with nothing but its [field], as [sample] has it. */
    fun chosen(service: Int, field: Int, all: Boolean): Fields = Fields().also { said ->
        put(said, kinds.getValue(kinds.getValue(0).getValue(service).size!!).getValue(field), all)
    }

    private fun sample(kind: Int, all: Boolean): Fields = Fields().also { said ->
        for (field in kinds.getValue(kind).values.filter { all || it.often == '!' }) repeat(if (field.often == '*') 2 else 1) { put(said, field, all) }
    }

    private fun put(said: Fields, field: Format, all: Boolean) {
        when (field.kind) {
            'm' -> said.message(field.number, sample(field.size!!, all))
            's' -> said.text(field.number, "")
            'x' -> said.bytes(field.number, ByteArray(field.size?.takeIf { field.exactly } ?: 0))
            else -> said.int(field.number, 1)
        }
    }

    /** [often]: `!` always, `?` sometimes, `*` any number, `|` one of all these. [size]: bytes of a number, or of the place of a text. */
    private class Format(val number: Int, val often: Char, val kind: Char, val size: Int?, val exactly: Boolean, val most: Int?) {
        val isNumber get() = kind in "buizf"
        val wire get() = when {
            kind in "buiz" -> VARINT
            kind != 'f' -> LENGTH
            size == 8 -> FIXED_64
            else -> FIXED_32
        }
    }

    private val kinds: Map<Int, Map<Int, Format>> by lazy {
        val field = Regex("""(\d+)([!?*|])([buizfsxm])(=?)(\d*)(?:\[(\d+)])?""")
        BandFormats::class.java.getResource("/band-formats-3.2.7.txt")!!.readText().lines().filter { it.isNotEmpty() && it[0] != '#' }.associate { line ->
            val words = line.split(' ')
            words[0].toInt() to words.drop(1).associate { word ->
                val (number, often, kind, exactly, size, most) = field.matchEntire(word)!!.destructured
                number.toInt() to Format(number.toInt(), often[0], kind[0], size.toIntOrNull(), exactly.isNotEmpty(), most.toIntOrNull())
            }
        }
    }

    private class CutShort : Exception()

    private class Bytes(val all: ByteArray, var at: Int = 0) {
        val left get() = at < all.size
        fun number(): ULong {
            var value = 0uL
            for (shift in 0..63 step 7) {
                val byte = all.getOrNull(at++)?.toInt() ?: throw CutShort()
                value = value or ((byte and 0x7F).toULong() shl shift)
                if (byte and 0x80 == 0) return value
            }
            throw CutShort()
        }

        fun take(size: Int): ByteArray = if (size < 0 || size > all.size - at) throw CutShort() else all.copyOfRange(at, at + size).also { at += size }
    }

    private fun Reading.read(message: ByteArray, fields: Map<Int, Format>, inside: String) {
        val bytes = Bytes(message)
        val times = mutableMapOf<Int, Int>()
        while (bytes.left) {
            var name = inside.trimEnd('.')
            try {
                val key = bytes.number().toInt()
                val number = key ushr 3
                val wire = key and 7
                name = "$inside$number"
                val value: Any = when (wire) {
                    VARINT -> bytes.number()
                    FIXED_64 -> bytes.take(8)
                    LENGTH -> bytes.take(bytes.number().toInt())
                    FIXED_32 -> bytes.take(4)
                    else -> throw CutShort()
                }
                val format = fields[number]
                if (format == null) {
                    skipped += "$name isn't known"
                    continue
                }
                times[number] = (times[number] ?: 0) + read(value, format, wire, name)
            } catch (_: CutShort) {
                wrong += "$name is cut short"
                return
            }
        }
        for (field in fields.values) {
            val came = times[field.number] ?: 0
            val name = "$inside${field.number}"
            if (field.often == '!' && came == 0) wrong += "$name is missing"
            if (field.most != null && came > field.most) wrong += "$name comes $came times, more than ${field.most}"
            if (field.often != '*' && came > 1) skipped += "$name comes $came times"
        }
        val either = times.keys.filter { fields.getValue(it).often == '|' }.sorted()
        if (either.size > 1) skipped += either.joinToString(" and ") { "$inside$it" } + " don't go together"
    }

    /** How many values came: any number of them can come packed in one. */
    private fun Reading.read(value: Any, format: Format, wire: Int, name: String): Int {
        if (format.often == '*' && format.isNumber && wire == LENGTH) {
            val packed = Bytes(value as ByteArray)
            var came = 0
            while (packed.left) {
                if (format.kind == 'f') packed.take(format.size!!) else fits(packed.number(), format, name)
                came++
            }
            return came
        }
        when {
            wire != format.wire -> wrong += "$name isn't of its kind"
            format.kind == 'm' -> read(value as ByteArray, kinds.getValue(format.size!!), "$name.")
            value is ULong -> fits(value, format, name)
            value is ByteArray && format.kind in "sx" && format.size != null -> when {
                !format.exactly -> if (value.size > format.size) wrong += "$name has ${value.size} bytes, more than ${format.size}"
                value.isNotEmpty() && value.size != format.size -> wrong += "$name has ${value.size} bytes, not ${format.size}"
            }
        }
        return 1
    }

    private fun Reading.fits(value: ULong, format: Format, name: String) {
        val bits = 8 * (format.size ?: return)
        if (bits == 64) return
        when (format.kind) {
            'u' -> if (value shr bits != 0uL) wrong += "$name is $value, more than ${(1uL shl bits) - 1uL}"
            // The band takes any number for one of four bytes, and keeps its lower half.
            'i', 'z' -> if (bits < 32) {
                val meant = if (format.kind == 'z') (value shr 1).toLong() xor -(value and 1uL).toLong() else value.toInt().toLong()
                if (meant !in -(1L shl bits - 1) until (1L shl bits - 1)) wrong += "$name is $meant, out of ${bits / 8} bytes"
            }
        }
    }

    private const val VARINT = 0
    private const val FIXED_64 = 1
    private const val LENGTH = 2
    private const val FIXED_32 = 5
}
