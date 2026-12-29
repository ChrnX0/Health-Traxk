package club.touchtech.openmemeband.protocol.airsense

import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/** Pages written the way an AirSense 11 writes them, for what the real ones don't show. */
internal object PretendPages {
    /** A real page, of the bench AirSense 11 of HMS Homelab (MIT, see NOTICE). */
    fun real(name: String): ByteArray = checkNotNull(javaClass.getResourceAsStream("/airsense/$name.bin")) { "No page $name" }.readBytes()

    /**
     * [values] packed as the machine packs them, in steps of [coefficient] times ten to the [exponent]: a head of six numbers, and then the
     * same as [headless].
     */
    fun packed(values: List<Int>, rice: Int = 8, coefficient: Int = 2, exponent: Int = -1): ByteArray {
        val numbers = listOf(coefficient, exponent, 0, 250, rice, 1).flatMap { number ->
            val shown = number shl 1 xor (number shr 31)
            if (shown < 0x80) listOf(shown) else listOf(shown and 0x7F or 0x80, shown shr 7)
        }
        val head = "RC03".toByteArray() + numbers.map { it.toByte() }
        return byteArrayOf(head.size.toByte()) + head + headless(values, rice)
    }

    /** The first two of [values] whole, then how far each one is from where the two before it point to, in codes of [rice]. */
    fun headless(values: List<Int>, rice: Int): ByteArray {
        val low = Integer.numberOfTrailingZeros(rice)
        val bits = ArrayList<Int>()
        for (n in 2 until values.size) {
            val off = values[n] - (2 * values[n - 1] - values[n - 2])
            val code = if (off >= 0) 2 * off else -2 * off - 1
            repeat(code shr low) { bits += 1 }
            bits += 0
            for (bit in low - 1 downTo 0) bits += code shr bit and 1
        }
        while (bits.size % 8 != 0) bits += 1
        val first = values.take(2).flatMap { listOf(it.toByte(), (it shr 8).toByte()) }.toByteArray()
        return first + bits.chunked(8) { byte -> byte.fold(0) { all, bit -> all shl 1 or bit }.toByte() }.toByteArray()
    }

    /** One stretch of a signal, from [start] to [end], Unix milliseconds. */
    fun stretch(field: Int, interval: Int, start: Long, end: Long, packed: ByteArray): ByteArray = ProtoWriter()
        .message(field, ProtoWriter().uint(1, 1).message(2, ProtoWriter().uint(1, interval).uint(2, start).uint(3, end).bytes(4, packed)))
        .toByteArray()

    fun stretch(signal: AirSenseSignal, start: Long, values: List<Int>): ByteArray =
        stretch(signal.field, signal.interval, start, start + (values.size - 1L) * signal.interval, packed(values))

    /** Events as the machine keeps them: what it was, when it ended and for how long, both in milliseconds. */
    fun events(vararg events: Triple<Int, Long, Int>): ByteArray {
        val all = ProtoWriter()
        for ((type, end, millis) in events) all.message(1, ProtoWriter().uint(1, type).uint(2, end).uint(3, end).uint(4, millis))
        return ProtoWriter().message(4, ProtoWriter().message(1, all)).toByteArray()
    }

    private const val DAY = 86_400_000L

    /** What half of the time was at or below, 95 % of it, and the most there was. Hundredths, as the machine has them. */
    private fun spread(median: Int, most: Int, top: Int) = ProtoWriter().uint(2, median).uint(3, most).uint(4, top)

    /**
     * A day as the machine adds it up, from the noon [noon] on, Unix milliseconds, with the mask on in each of [sessions] (when, and for how
     * many minutes). None of the numbers is anybody's: they are those of the tests of hms-cpapdash-parser. [more] goes at the end of it.
     */
    fun day(
        noon: Long,
        sessions: List<Pair<Long, Int>>,
        minutes: Int = sessions.sumOf { it.second },
        offset: Int? = -180,
        ahi: Int = 90,
        more: ProtoWriter.() -> Unit = {},
    ): ByteArray {
        val times = ProtoWriter()
        for ((start, length) in sessions) times.message(1, ProtoWriter().uint(1, start).uint(2, length))
        val day = ProtoWriter().uint(1, 1).uint(2, noon).uint(3, noon + DAY)
        offset?.let { day.sint(4, it) }
        day.uint(5, minutes).message(6, times)
            .uint(7, ahi).uint(8, 70).uint(9, 10).uint(10, 30).uint(11, 30).uint(12, 0).uint(13, 20)
            .message(14, ProtoWriter().uint(2, 20).uint(3, 24).uint(4, 44).uint(5, 68))
            .message(15, spread(1020, 1140, 1260))
            .uint(16, 250)
            .message(20, spread(720, 852, 960))
            .message(21, spread(800, 912, 1008))
            .message(22, spread(48, 80, 112))
            .message(23, spread(725, 1113, 1450))
            .message(25, spread(1440, 1920, 2960))
            .uint(39, sessions.size)
            .uint(40, noon + 50_000_000)
        day.more()
        return ProtoWriter().message(2, day).toByteArray()
    }

    /**
     * One change of the settings, as the machine keeps it: when, the mode that it was in from then on, and what each mode ([profiles]) and
     * each of the other settings ([features]) were, by their numbers.
     */
    fun settings(applied: Long, active: Int, profiles: Map<Int, List<Pair<Int, Int>>>, features: Map<Int, List<Pair<Int, Int>>> = emptyMap()): ByteArray {
        fun numbers(of: List<Pair<Int, Int>>) = ProtoWriter().apply { for ((field, value) in of) uint(field, value) }
        fun all(of: Map<Int, List<Pair<Int, Int>>>) = ProtoWriter().apply { for ((field, set) in of) message(field, numbers(set)) }
        val change = ProtoWriter()
            .message(1, ProtoWriter().uint(1, applied).uint(4, 0))
            .message(2, ProtoWriter().uint(1, active).uint(2, 3).uint(2, 5))
            .message(3, all(profiles))
        if (features.isNotEmpty()) change.message(4, all(features))
        return ProtoWriter().message(3, change).toByteArray()
    }

    /** AutoSet between 7 and 15 cmH₂O, from 5 on, by the numbers of its fields. */
    val AUTOSET = 1 to listOf(1 to 2, 2 to 500, 3 to 700, 4 to 1500)

    /** What the machine wrote once a minute from [start] on, each signal by its number, with how far apart its codes grow and its counts. */
    fun minutes(start: Long, vararg signals: Triple<Int, Int, List<Int>>, every: Int? = 1): ByteArray {
        val block = ProtoWriter()
        for ((field, rice, counts) in signals) block.message(field, ProtoWriter().uint(1, 1).uint(2, start).bytes(3, headless(counts, rice)))
        every?.let { block.uint(15, it) }
        return ProtoWriter().message(5, block).toByteArray()
    }

    /** What happened to the machine itself: its code and when, with as many wrappers around each as [deep]. */
    fun status(vararg moments: Pair<Int, Long>, deep: Int = 2): ByteArray {
        var all = ProtoWriter()
        for ((code, at) in moments) all.message(1, ProtoWriter().uint(1, code).uint(2, at).uint(3, at))
        repeat(deep - 1) { all = ProtoWriter().message(1, all) }
        return ProtoWriter().message(6, all).toByteArray()
    }
}
