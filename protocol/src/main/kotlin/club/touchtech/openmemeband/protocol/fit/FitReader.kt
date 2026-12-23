package club.touchtech.openmemeband.protocol.fit

/**
 * Reads the activities in a FIT file: the session totals and the record points. Only the fields the app
 * keeps are looked at; developer fields and other messages are stepped over.
 */
internal object FitReader {
    private class Definition(val global: Int, val bigEndian: Boolean, val fields: List<IntArray>, val extraBytes: Int)

    private const val ACTIVITY_FILE = 4L
    private const val TIMESTAMP = 253
    internal const val MAX_STRIDES = 125

    fun isFit(b: ByteArray): Boolean =
        b.size >= 14 && b[8] == '.'.code.toByte() && b[9] == 'F'.code.toByte() && b[10] == 'I'.code.toByte() && b[11] == 'T'.code.toByte()

    fun read(b: ByteArray): List<TrackActivity> = try {
        decode(b)
    } catch (e: IndexOutOfBoundsException) {
        throw TrackFileException(TrackFileException.Reason.DAMAGED)
    }

    private fun decode(b: ByteArray): List<TrackActivity> {
        val header = b[0].toInt() and 0xFF
        val size = number(b, 4, 4, false)
        val end = header + size
        if (header < 12 || end + 2 > b.size) throw TrackFileException(TrackFileException.Reason.DAMAGED)
        val stop = end.toInt()
        if (FitWriter.crc(b, 0, stop).toLong() != number(b, stop, 2, false)) throw TrackFileException(TrackFileException.Reason.DAMAGED)

        val definitions = arrayOfNulls<Definition>(16)
        val sessions = ArrayList<Map<Int, Long>>()
        val points = ArrayList<FitActivity.Point>()
        var offset: Int? = null
        var clock = 0L
        var at = header
        while (at < stop) {
            val head = b[at++].toInt() and 0xFF
            if (head and 0x80 == 0 && head and 0x40 != 0) {
                val big = b[at + 1].toInt() == 1
                val global = number(b, at + 2, 2, big).toInt()
                val count = b[at + 4].toInt() and 0xFF
                at += 5
                val fields = List(count) { i -> IntArray(3) { b[at + i * 3 + it].toInt() and 0xFF } }
                at += count * 3
                var extra = 0
                if (head and 0x20 != 0) {
                    val developer = b[at++].toInt() and 0xFF
                    repeat(developer) { extra += b[at + it * 3 + 1].toInt() and 0xFF }
                    at += developer * 3
                }
                definitions[head and 0x0F] = Definition(global, big, fields, extra)
                continue
            }
            val compressed = head and 0x80 != 0
            val definition = definitions[if (compressed) head shr 5 and 0x03 else head and 0x0F]
                ?: throw TrackFileException(TrackFileException.Reason.DAMAGED)
            val values = HashMap<Int, Long>()
            for ((number, width, type) in definition.fields) {
                value(b, at, width, type, definition.bigEndian)?.let { values[number] = it }
                at += width
            }
            at += definition.extraBytes
            if (at > stop) throw TrackFileException(TrackFileException.Reason.DAMAGED)
            if (compressed) {
                // Five bits of time, counted on from the last full timestamp.
                val low = (head and 0x1F).toLong()
                clock += (low - (clock and 0x1F)) and 0x1F
                values[TIMESTAMP] = clock
            } else {
                values[TIMESTAMP]?.let { clock = it }
            }
            when (definition.global) {
                0 -> if (values[0] != null && values[0] != ACTIVITY_FILE) return emptyList()
                18 -> sessions += values
                20 -> point(values)?.let { points += it }
                34 -> {
                    val utc = values[TIMESTAMP]
                    val local = values[5]
                    if (utc != null && local != null) offset = (local - utc).toInt().takeIf { it in -14 * 3600..14 * 3600 }
                }
            }
        }
        if (sessions.isEmpty()) {
            if (points.isEmpty()) return emptyList()
            return listOf(
                TrackFiles.finish(TrackActivity(TrackSport.OTHER, points.minOf { it.time }, points.maxOf { it.time }, offset, points = points.map(::undoubled))),
            )
        }
        return sessions.mapNotNull { activity(it, points, offset) }
    }

    private fun activity(s: Map<Int, Long>, all: List<FitActivity.Point>, offset: Int?): TrackActivity? {
        val start = s[2]?.plus(FitWriter.EPOCH_OFFSET) ?: return null
        val elapsed = s[7]?.div(1000)
        val end = elapsed?.takeIf { it > 0 }?.let { start + it } ?: s[TIMESTAMP]?.plus(FitWriter.EPOCH_OFFSET) ?: return null
        val points = all.filter { it.time in start..end }
        // Strides on foot, by the format; some apps write steps there all the same, which no stride rate reaches.
        val strides = s[5]?.toInt() in FitActivity.ON_FOOT && points.all { (it.cadence ?: 0) <= MAX_STRIDES * 2 }
        return TrackFiles.finish(
            TrackActivity(
                sport = sport(s[5], s[6]),
                start = start,
                end = end,
                zoneOffsetSeconds = offset,
                movingSeconds = s[8]?.div(1000)?.toInt(),
                distanceM = s[9]?.div(100)?.toInt(),
                kcal = s[11]?.toInt(),
                avgHr = s[16]?.toInt(),
                maxHr = s[17]?.toInt(),
                ascentM = s[22]?.toInt(),
                descentM = s[23]?.toInt(),
                points = if (strides) points else points.map(::undoubled),
            ),
        )
    }

    private fun undoubled(p: FitActivity.Point) = p.copy(cadence = p.cadence?.div(2))

    private fun point(v: Map<Int, Long>): FitActivity.Point? {
        val time = v[TIMESTAMP]?.plus(FitWriter.EPOCH_OFFSET) ?: return null
        fun degrees(n: Int) = v[n]?.let { it * (180.0 / 2_147_483_648.0) }
        return FitActivity.Point(
            time = time,
            lat = degrees(0),
            lon = degrees(1),
            altitudeM = (v[78] ?: v[2])?.let { it / 5.0 - 500 },
            heartRate = v[3]?.toInt(),
            distanceM = v[5]?.let { it / 100.0 },
            speedMs = (v[73] ?: v[6])?.let { it / 1000.0 },
            // Doubled, half strides included; [undoubled] where it isn't strides.
            cadence = v[4]?.let { (it * 2 + ((v[53] ?: 0) + 32) / 64).toInt() },
        )
    }

    private fun sport(sport: Long?, sub: Long?): TrackSport = when (sport?.toInt()) {
        1 -> when (sub?.toInt()) {
            1 -> TrackSport.TREADMILL
            3 -> TrackSport.TRAIL_RUN
            else -> TrackSport.RUN
        }
        2 -> if (sub?.toInt() in setOf(5, 6)) TrackSport.INDOOR_RIDE else TrackSport.RIDE
        5 -> if (sub?.toInt() == 18) TrackSport.OPEN_WATER_SWIM else TrackSport.POOL_SWIM
        11 -> TrackSport.WALK
        17 -> TrackSport.HIKE
        else -> when (sub?.toInt()) {
            14 -> TrackSport.INDOOR_ROW
            15 -> TrackSport.ELLIPTICAL
            20 -> TrackSport.STRENGTH
            43 -> TrackSport.YOGA
            70 -> TrackSport.HIIT
            else -> TrackSport.OTHER
        }
    }

    /** One integer field, or null for the type's "invalid" marker, text and fractions. An array gives its first item. */
    private fun value(b: ByteArray, at: Int, width: Int, type: Int, big: Boolean): Long? {
        val (size, signed, zeroInvalid) = when (type and 0x1F) {
            0, 2, 13 -> Triple(1, false, false)
            1 -> Triple(1, true, false)
            3 -> Triple(2, true, false)
            4 -> Triple(2, false, false)
            5 -> Triple(4, true, false)
            6 -> Triple(4, false, false)
            10 -> Triple(1, false, true)
            11 -> Triple(2, false, true)
            12 -> Triple(4, false, true)
            else -> return null
        }
        if (width < size) return null
        val raw = number(b, at, size, big)
        val top = 1L shl (size * 8 - 1)
        val invalid = when {
            zeroInvalid -> 0L
            signed -> top - 1
            else -> (top shl 1) - 1
        }
        if (raw == invalid) return null
        return if (signed && raw and top != 0L) raw - (top shl 1) else raw
    }

    private fun number(b: ByteArray, at: Int, size: Int, big: Boolean): Long {
        var v = 0L
        for (i in 0 until size) v = v shl 8 or (b[at + if (big) i else size - 1 - i].toLong() and 0xFF)
        return v
    }
}
