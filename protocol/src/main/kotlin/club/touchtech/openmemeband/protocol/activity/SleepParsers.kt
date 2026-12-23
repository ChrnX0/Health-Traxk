package club.touchtech.openmemeband.protocol.activity

/** Sleep stages as Health Connect knows them. */
public enum class SleepStage { AWAKE, LIGHT, DEEP, REM, SLEEPING, OUT_OF_BED }

public data class SleepSegment(val start: Long, val end: Long, val stage: SleepStage)

public data class SleepReading(val time: Long, val value: Int)
public data class SleepReadingSeries(val intervalSeconds: Int, val samples: List<SleepReading>)
public data class SleepReadings(val heartRate: SleepReadingSeries?, val oxygen: SleepReadingSeries?)

/**
 * One sleep, from a night-sleep, nap or all-day sleep file. [source] is the file subtype
 * (3 night, 2 nap, 8 all-day): a night file wins over an all-day file covering the same time.
 */
public data class SleepSession(
    val start: Long,
    val end: Long,
    val zoneOffsetSeconds: Int,
    val source: Int,
    val nap: Boolean,
    val segments: List<SleepSegment>,
    val score: Int? = null,
    val deepMin: Int? = null,
    val lightMin: Int? = null,
    val remMin: Int? = null,
    val awakeMin: Int? = null,
    val avgHr: Int? = null,
    val avgSpo2: Int? = null,
    /** When the band noticed the person lying down to sleep, at or before [start]; null when it didn't say. */
    val inBed: Long? = null,
) {
    /** Minutes in each stage, from the segments when the report didn't say. */
    public fun minutes(stage: SleepStage): Int = segments.filter { it.stage == stage }.sumOf { (it.end - it.start).toInt() } / 60
}

/**
 * Beat-to-beat (RR) intervals from the all-day sleep file's 0x01 packets, one entry per beat, oldest
 * first. Only beats that could be placed in time are included.
 */
public class RrIntervals(
    /** When each beat ended (its interval's end), Unix milliseconds. */
    public val timesMs: LongArray,
    /** Each beat's interval in milliseconds (the band sends 10 ms units). */
    public val intervalsMs: IntArray,
) {
    init {
        require(timesMs.size == intervalsMs.size)
    }

    public val size: Int get() = intervalsMs.size
}

private typealias Packet = Triple<Int, Long, ByteArray>

/** Sleep files: docs/protocol/spec-activity-sleep-workouts.md §2. */
public object SleepParsers {
    public const val SUB_NAP: Int = 2
    public const val SUB_NIGHT: Int = 3
    public const val SUB_ALL_DAY: Int = 8

    public fun parse(file: ActivityFile): Parsed<List<SleepSession>>? = when (file.id.subtype) {
        SUB_NIGHT -> night(file)
        SUB_NAP -> nap(file)
        SUB_ALL_DAY, 7 -> allDay(file)
        else -> null
    }?.let { parsed ->
        val sane = parsed.value.filter { it.end - it.start in 1..MAX_SLEEP_S && kotlin.math.abs(it.start - file.id.timestamp) <= NEAR_FILE_S }
        val dropped = parsed.value.size - sane.size
        if (dropped == 0) parsed else Parsed(sane, parsed.notes + "$dropped sleeps with impossible times left out", parsed.census)
    }

    private const val MAX_SLEEP_S = 86_400L

    /** A file is named after the time of what it holds; a sleep days away from that is a damaged file. */
    private const val NEAR_FILE_S = 3 * 86_400L

    /** Longer than this between lying down and falling asleep is not one attempt to sleep. */
    private const val MAX_LYING_AWAKE_S = 3 * 3600L

    /** Valid samples physically present in the Band file, within this session's time range. */
    public fun readings(file: ActivityFile, start: Long, end: Long): SleepReadings? =
        readingsForWindows(file, listOf(start to end)).single()

    /** Parses the file once for several independent sessions. */
    public fun readingsForWindows(file: ActivityFile, windows: List<Pair<Long, Long>>): List<SleepReadings?> {
        if (file.id.type != 0 || file.id.subtype !in setOf(7, SUB_ALL_DAY)) return List(windows.size) { null }
        val series = readAllDay(file)?.series ?: return List(windows.size) { null }
        val heart = series.firstOrNull { it.kind == 0 }
        val oxygen = series.firstOrNull { it.kind == 1 }
        return windows.map { (start, end) ->
            SleepReadings(heart?.readings(start, end, 25..230), oxygen?.readings(start, end, 50..100))
        }
    }

    // --- night sleep (subtype 3, v1 and v2) ---

    private val NIGHT_FIELDS = intArrayOf(1, 1, 1, 1, 1, 2, 4, 4, 1, 1, 1, 2, 2, 2, 2, 1)

    private fun night(file: ActivityFile): Parsed<List<SleepSession>>? {
        val v = file.id.version
        if (v !in 1..2) return null
        val p = file.payload
        val r = Reader(p)
        val validity = r.bytes(2)
        val count = if (v == 2) 16 else 15
        val values = LongArray(count)
        val valid = BooleanArray(count)
        for (i in 0 until count) {
            values[i] = when (NIGHT_FIELDS[i]) {
                1 -> r.u8().toLong()
                2 -> r.u16().toLong()
                else -> r.u32()
            }
            valid[i] = bit(validity, i)
        }
        val records = stateRecords(r)
        fun v(i: Int) = if (i < count && valid[i]) values[i] else null
        val bed = v(6)?.takeIf { it > 0 } ?: records.firstOrNull()?.first ?: return Parsed(emptyList(), listOf("night sleep without times"))
        val wake = v(7)?.takeIf { it > bed } ?: records.lastOrNull()?.first ?: return Parsed(emptyList(), listOf("night sleep without an end"))
        val segments = segments(records, bed, wake, ::nightStage)
        val session = SleepSession(
            start = bed,
            end = wake,
            zoneOffsetSeconds = file.id.zoneOffsetSeconds,
            source = SUB_NIGHT,
            nap = false,
            segments = segments,
            score = (v(15) ?: v(0))?.toInt()?.takeIf { it in 1..100 },
            deepMin = v(11)?.toInt(),
            lightMin = v(12)?.toInt(),
            remMin = v(13)?.toInt(),
            awakeMin = v(14)?.toInt(),
        )
        val notes = buildList {
            val asleep = v(5)?.toInt()
            val staged = session.minutes(SleepStage.DEEP) + session.minutes(SleepStage.LIGHT) + session.minutes(SleepStage.REM)
            if (asleep != null && segments.isNotEmpty() && kotlin.math.abs(asleep - staged) > 5) add("night sleep: report says $asleep min asleep, stages add up to $staged")
        }
        return Parsed(listOf(session), notes)
    }

    // --- nap (subtype 2, v2) ---

    private fun nap(file: ActivityFile): Parsed<List<SleepSession>>? {
        if (file.id.version != 2) return null
        val r = Reader(file.payload)
        r.skip(1)
        val minutes = r.u16()
        val records = stateRecords(r)
        if (records.size < 2) return Parsed(emptyList(), listOf("nap without stage records ($minutes min)"))
        val start = records.first().first
        val end = records.last().first
        return Parsed(
            listOf(SleepSession(start, end, file.id.zoneOffsetSeconds, SUB_NAP, nap = true, segments = segments(records, start, end, ::nightStage))),
        )
    }

    private fun stateRecords(r: Reader): List<Pair<Long, Int>> {
        val out = ArrayList<Pair<Long, Int>>()
        while (r.remaining >= 5) out += r.u32() to r.u8()
        return out.sortedBy { it.first }
    }

    internal fun nightStage(code: Int): SleepStage = when (code) {
        0 -> SleepStage.OUT_OF_BED
        2 -> SleepStage.DEEP
        3 -> SleepStage.LIGHT
        4 -> SleepStage.REM
        5 -> SleepStage.AWAKE
        else -> SleepStage.SLEEPING
    }

    /** Each record but the last starts a segment that runs to the next one; the last is only an end marker. */
    private fun segments(records: List<Pair<Long, Int>>, start: Long, end: Long, stage: (Int) -> SleepStage): List<SleepSegment> {
        val raw = records.zipWithNext { a, b -> SleepSegment(a.first.coerceIn(start, end), b.first.coerceIn(start, end), stage(a.second)) }
        return merge(raw)
    }

    private fun merge(raw: List<SleepSegment>): List<SleepSegment> {
        val out = ArrayList<SleepSegment>()
        for (s in raw) {
            if (s.end <= s.start) continue
            val last = out.lastOrNull()
            if (last != null && last.stage == s.stage && last.end == s.start) out[out.size - 1] = last.copy(end = s.end) else out += s
        }
        return out
    }

    // --- all-day sleep (subtype 8) ---

    private val MAGIC = byteArrayOf(0xFB.toByte(), 0xFA.toByte(), 0xFC.toByte(), 0xFF.toByte())

    /** The parts of an all-day sleep file the parsers use; [packets] are the sleep-algorithm packets (§2.5). */
    private class AllDay(
        /** The header's validity bits that are set: 0 bed, 1 wake, then what each version added. */
        val valid: List<Int>,
        val finished: Int,
        val bed: Long,
        val wake: Long,
        val inBed: Long?,
        val series: List<Series>?,
        val packets: List<Packet>,
        val notes: List<String>,
    )

    private fun readAllDay(file: ActivityFile): AllDay? {
        val v = file.id.version
        if (v !in 1..5) return null
        val p = file.payload
        val validitySize = if (v >= 5) 2 else 1
        val validity = p.copyOfRange(0, validitySize)
        val r = Reader(p, validitySize)
        val finished = r.u8()
        val bed = r.u32()
        val wake = r.u32()
        if (v >= 4) r.u8()
        val inBed = if (v >= 5) inBed(r, validity, bed, wake) else null
        val seriesStart = r.pos
        val notes = ArrayList<String>()

        // Which bit holds the "HR series present" flag isn't certain; take the reading that lines up.
        // The finished flag, bed, wake (+ quality from v4, + five v5 header fields) each take a bit first.
        val base = when { v >= 5 -> 8; v >= 4 -> 3; else -> 2 }
        val candidates = (listOf(base, base + 1) + (base + 2..base + 7)).distinct()
        var series: List<Series>? = null
        var packetsAt = -1
        for (k in candidates) {
            val attempt = readSeries(p, seriesStart, validity, k, v, bed) ?: continue
            series = attempt.first
            packetsAt = attempt.second
            if (k != base) notes += "all-day sleep v$v: series flags at bit $k"
            break
        }
        if (series == null) {
            notes += "all-day sleep v$v: series layout not recognised"
            packetsAt = indexOf(p, MAGIC, seriesStart)
        }
        val packets = if (packetsAt >= 0) packets(p, packetsAt) else emptyList()
        val valid = (0 until validitySize * 8).filter { bit(validity, it) }
        return AllDay(valid, finished, bed, wake, inBed, series, packets, notes)
    }

    /**
     * When the person lay down, from the five fields version 5 adds to the header: the band's sleep efficiency (u8, %),
     * the time to fall asleep (u32, seconds), the time in bed (u32, seconds), its start (u32) and the wake time again
     * (u32). Known from a Band 10's real nights, where the last three always agree; when they don't, the layout is
     * another and nothing is read into it. The first two repeat what the times say, so they are left alone.
     */
    private fun inBed(r: Reader, validity: ByteArray, bed: Long, wake: Long): Long? {
        r.skip(5)
        val duration = r.u32()
        val start = r.u32()
        val wakeAgain = r.u32()
        val said = bit(validity, 6) && start > 0
        return start.takeIf { said && wakeAgain == wake && duration == wake - start && bed - start in 0..MAX_LYING_AWAKE_S }
    }

    private fun allDay(file: ActivityFile): Parsed<List<SleepSession>>? {
        val v = file.id.version
        val d = readAllDay(file) ?: return null
        val series = d.series
        val notes = d.notes
        val finished = d.finished
        val bed = d.bed
        val wake = d.wake
        val hr = series?.firstOrNull { it.kind == 0 }
        val spo2 = series?.firstOrNull { it.kind == 1 }

        val sessions = ArrayList<SleepSession>()
        val all = d.packets
        if (all.isNotEmpty()) {
            all.forEach { (type, ts, payload) ->
                if (type != 0x11) return@forEach
                var t = ts
                val segs = ArrayList<SleepSegment>()
                var i = 0
                while (i + 1 < payload.size) {
                    val e = ((payload[i].toInt() and 0xFF) shl 8) or (payload[i + 1].toInt() and 0xFF)
                    val minutes = e and 0xFFF
                    val stage = when (e ushr 12) {
                        0 -> SleepStage.AWAKE
                        1 -> SleepStage.LIGHT
                        2 -> SleepStage.DEEP
                        3 -> SleepStage.REM
                        else -> SleepStage.OUT_OF_BED
                    }
                    segs += SleepSegment(t, t + minutes * 60L, stage)
                    t += minutes * 60L
                    i += 2
                }
                val merged = merge(segs).dropWhile { it.stage == SleepStage.OUT_OF_BED }.dropLastWhile { it.stage == SleepStage.OUT_OF_BED }
                if (merged.isEmpty()) return@forEach
                val start = merged.first().start
                val end = merged.last().end
                val nap = daytimeNap(start, end, file.id.zoneOffsetSeconds)
                sessions += SleepSession(
                    start, end, file.id.zoneOffsetSeconds, SUB_ALL_DAY, nap, merged,
                    deepMin = merged.minutesOf(SleepStage.DEEP), lightMin = merged.minutesOf(SleepStage.LIGHT),
                    remMin = merged.minutesOf(SleepStage.REM), awakeMin = merged.minutesOf(SleepStage.AWAKE),
                    avgHr = hr?.average(start, end, 25..230),
                    avgSpo2 = spo2?.average(start, end, 50..100),
                )
            }
        }
        if (sessions.isEmpty() && finished == 1 && bed > 0 && wake > bed && wake - bed < 20 * 3600) {
            sessions += SleepSession(
                bed, wake, file.id.zoneOffsetSeconds, SUB_ALL_DAY, daytimeNap(bed, wake, file.id.zoneOffsetSeconds), segments = emptyList(),
                avgHr = hr?.average(bed, wake, 25..230), avgSpo2 = spo2?.average(bed, wake, 50..100),
            )
        }
        // The header speaks of one sleep only, the one that starts at its own bed time.
        val withBed = sessions.map { if (it.start == bed) it.copy(inBed = d.inBed) else it }
        return Parsed(withBed, notes, census(v, d.valid, all))
    }

    /** The all-day file doesn't tell naps apart: a short sleep begun in the day is one. */
    private fun daytimeNap(start: Long, end: Long, zoneOffsetSeconds: Int) =
        end - start < 3 * 3600 && (start + zoneOffsetSeconds) % 86_400 / 3600 in 8..19

    /**
     * Which header fields the band filled in, packet counts per type and, for RR packets (0x01: one u8 per beat,
     * 10 ms units), the number of beats and their summed length in minutes. No intervals or other values
     * (spec-hrv-vo2-load.md §8.2).
     */
    private fun census(v: Int, header: List<Int>, packets: List<Packet>): String {
        val counts = packets.groupingBy { it.first }.eachCount().toSortedMap()
        val rr = packets.filter { it.first == 0x01 }.map { it.third }
        val beats = rr.sumOf { it.size }
        val minutes = rr.sumOf { b -> b.sumOf { it.toLong() and 0xFF } } * 10 / 60_000
        val types = if (counts.isEmpty()) "none" else counts.entries.joinToString(" ") { "0x%02x:%d".format(it.key, it.value) }
        return "all-day sleep v$v census: header ${header.ids()}; packets $types; rr ${if (rr.isEmpty()) "none" else "$beats beats, $minutes min"}"
    }

    /**
     * The RR intervals in an all-day sleep file (spec-hrv-vo2-load.md §2.1), or null for other files.
     * Each 0x01 packet holds one u8 per beat in 10 ms units; its header time (nanoseconds) marks about
     * where the group starts. Beat times come from a running clock that adds each interval, resynced
     * to the header when the two drift apart by more than [RR_RESYNC_MS], so short header jitter
     * doesn't break up a continuous run of beats. Beats before the first usable header time are dropped.
     */
    public fun rrIntervals(file: ActivityFile): RrIntervals? {
        if (file.id.subtype != SUB_ALL_DAY && file.id.subtype != 7) return null
        val packets = readAllDay(file)?.packets ?: return null
        val rr = packets.filter { it.first == 0x01 }
        val times = LongArray(rr.sumOf { it.third.size })
        val intervals = IntArray(times.size)
        var n = 0
        var clock: Long? = null
        for ((_, ts, payload) in rr) {
            val header = epochMillis(ts)
            if (header != null && (clock == null || kotlin.math.abs(header - clock) > RR_RESYNC_MS)) clock = header
            var t = clock ?: continue
            for (b in payload) {
                val ms = (b.toInt() and 0xFF) * 10
                t += ms
                times[n] = t
                intervals[n] = ms
                n++
            }
            clock = t
        }
        return RrIntervals(times.copyOf(n), intervals.copyOf(n))
    }

    /**
     * Breaths a minute through the night, oldest first, from an all-day sleep file's 0x0A packets; null for
     * other files, empty when the band sent none. A packet holds 4-byte records covering the 10 minutes that
     * end at its header time; the second byte is the rate. The last record is placed at the header time and
     * the ones before it evenly behind. Rates outside [BREATHING_RATES] are "no reading".
     */
    public fun breathing(file: ActivityFile): List<SleepReading>? {
        if (file.id.type != 0 || (file.id.subtype != SUB_ALL_DAY && file.id.subtype != 7)) return null
        val packets = readAllDay(file)?.packets ?: return null
        val out = sortedMapOf<Long, Int>()
        for ((type, ts, payload) in packets) {
            if (type != 0x0A) continue
            val end = (epochMillis(ts) ?: continue) / 1000
            val count = payload.size / 4
            for (i in 0 until count) {
                val rate = payload[i * 4 + 1].toInt() and 0xFF
                if (rate in BREATHING_RATES) out[end - BREATHING_WINDOW_S * (count - 1 - i) / count] = rate
            }
        }
        return out.map { (time, rate) -> SleepReading(time, rate) }
    }

    /** Breaths a minute a sleeping person can have; the band sends 0 when it couldn't tell. */
    private val BREATHING_RATES = 4..40

    /** What one 0x0A packet covers. */
    public const val BREATHING_WINDOW_S: Long = 600

    /** Header drift beyond which the running beat clock jumps to the packet time. */
    public const val RR_RESYNC_MS: Long = 30_000

    /**
     * A packet time as Unix ms. The spec says nanoseconds for RR packets; the unit is picked by size
     * (ns, µs, ms or s since 1970) so another firmware's choice still lands on the right day.
     */
    internal fun epochMillis(ts: Long): Long? = when {
        ts <= 0 -> null
        ts >= 100_000_000_000_000_000L -> ts / 1_000_000
        ts >= 100_000_000_000_000L -> ts / 1_000
        ts >= 100_000_000_000L -> ts
        ts >= 100_000_000L -> ts * 1000
        else -> null
    }

    private fun List<SleepSegment>.minutesOf(stage: SleepStage) = filter { it.stage == stage }.sumOf { (it.end - it.start).toInt() } / 60

    private class Series(val kind: Int, val firstSample: Long, val interval: Int, val values: List<Int>) {
        fun readings(start: Long, end: Long, valid: IntRange): SleepReadingSeries? {
            if (firstSample <= 0) return null
            val samples = values.mapIndexedNotNull { index, value ->
                val time = firstSample + index.toLong() * interval
                if (time in start until end && value in valid) SleepReading(time, value) else null
            }
            return samples.takeIf { it.isNotEmpty() }?.let { SleepReadingSeries(interval, it) }
        }

        fun average(start: Long, end: Long, valid: IntRange): Int? {
            if (firstSample <= 0) return null
            var total = 0
            var count = 0
            values.forEachIndexed { index, value ->
                val time = firstSample + index.toLong() * interval
                if (time >= start && time < end && value in valid) {
                    total += value
                    count++
                }
            }
            return if (count == 0) null else total / count
        }
    }

    /** Reads the HR, SpO2 and snore series for flags starting at [bit]; null if the bytes don't line up. */
    private fun readSeries(p: ByteArray, at: Int, validity: ByteArray, bit: Int, v: Int, bed: Long): Pair<List<Series>, Int>? {
        if (bit + 2 >= validity.size * 8) return null
        val kinds = listOf(0, 1) + if (v >= 3) listOf(2) else emptyList()
        val r = Reader(p, at)
        val out = ArrayList<Series>()
        try {
            for (k in kinds) {
                if (!bit(validity, bit + k)) continue
                val interval = r.u16()
                val count = r.u16()
                val firstSample = if (v >= 2) r.u32() else bed
                if (interval !in 1..3600 || count > 20_000) return null
                val size = if (k == 2) 4 else 1
                if (count * size > r.remaining) return null
                val values = if (size == 1) List(count) { r.u8() } else List(count) { r.skip(4); 0 }
                out += Series(k, firstSample, interval, values)
            }
        } catch (_: IndexOutOfBoundsException) {
            return null
        }
        val ok = r.remaining == 0 || (r.remaining >= 4 && (0 until 4).all { p[r.pos + it] == MAGIC[it] })
        return if (ok) out to r.pos else null
    }

    /** Packet types that carry no payload: their length field holds flags, not a byte count. */
    private val MARKERS = setOf(0x02, 0x03, 0x09, 0x0C, 0x0D, 0x0E, 0x0F, 0x12)

    /** Reads packets from [from], skipping to the next magic when the bytes in between don't line up. */
    private fun packets(p: ByteArray, from: Int): List<Packet> {
        val out = ArrayList<Packet>()
        var at = indexOf(p, MAGIC, from)
        while (at >= 0 && at + 17 <= p.size) {
            val headerLength = Bytes.u8(p, at + 4).coerceAtLeast(17)
            val ts = Bytes.u32(p, at + 5) or (Bytes.u32(p, at + 9) shl 32)
            val type = Bytes.u8(p, at + 14)
            val length = if (type in MARKERS) 0 else (Bytes.u8(p, at + 15) shl 8) or Bytes.u8(p, at + 16)
            val start = at + headerLength
            if (start + length > p.size) break
            out += Triple(type, ts, p.copyOfRange(start, start + length))
            val next = start + length
            at = if (next + 4 <= p.size && (0 until 4).all { p[next + it] == MAGIC[it] }) next else indexOf(p, MAGIC, next)
        }
        return out
    }

    private fun indexOf(p: ByteArray, needle: ByteArray, from: Int): Int {
        for (i in maxOf(from, 0)..p.size - needle.size) if (needle.indices.all { p[i + it] == needle[it] }) return i
        return -1
    }

    internal fun bit(bitmap: ByteArray, i: Int): Boolean = i / 8 < bitmap.size && (bitmap[i / 8].toInt() shr (7 - i % 8)) and 1 == 1
}
