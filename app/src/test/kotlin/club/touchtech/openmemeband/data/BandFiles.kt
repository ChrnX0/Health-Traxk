package club.touchtech.openmemeband.data

import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Random
import java.util.TreeMap
import java.util.zip.CRC32
import kotlin.math.PI
import kotlin.math.roundToLong
import kotlin.math.sin

/** One minute as the band writes it down. 0 means it has no reading, except for the [light] and the [movement] of a band that measures them. */
data class BandMinute(
    val steps: Int = 0,
    val kcal: Int = 0,
    val meters: Int = 0,
    val heartRate: Int = 0,
    val spo2: Int = 0,
    val stress: Int = 0,
    val energy: Int = 0,
    val light: Int = 0,
    val movement: Int = 0,
)

/** One stretch of sleep: when it began and its stages (0 awake, 1 light, 2 deep, 3 REM) with their minutes. */
data class BandSleep(val start: Long, val stages: List<Pair<Int, Int>>) {
    val end: Long get() = start + 60L * stages.sumOf { it.second }
}

/** Movement over a night: the seconds of each, in order. */
data class BandMotion(val moves: List<LongRange>)

/** A workout as the band keeps it: the pulse of each second that wasn't paused, and what it counted. */
data class BandWorkout(val sport: Int, val start: Long, val end: Long, val pulse: List<Int>, val kcal: Int)

/**
 * What the band wrote down by itself because the alert was on: 1 high pulse, 2 low pulse, 3 low oxygen, 4 high stress, 5 irregular
 * rhythm. Each has a reading a minute, except an irregular rhythm, which has none.
 */
data class BandOccurrence(val kind: Int, val start: Long, val end: Long, val limit: Int = 0, val readings: List<Int> = emptyList())

/**
 * The files a Band 10 with firmware 3.2.7 sends, byte for byte as docs/protocol/spec-activity-daily.md and
 * spec-activity-sleep-workouts.md describe them, so that the app's own parsers read them.
 */
object BandFiles {
    private class Body {
        val out = ByteArrayOutputStream()
        fun le(value: Long, bytes: Int) = apply { repeat(bytes) { out.write((value shr (8 * it)).toInt() and 0xFF) } }
        fun be(value: Long, bytes: Int) = apply { for (i in bytes - 1 downTo 0) out.write((value shr (8 * i)).toInt() and 0xFF) }
        fun float(value: Float) = le(value.toRawBits().toLong(), 4)
        fun all(bytes: ByteArray) = apply { out.write(bytes) }
    }

    private fun id(time: Long, version: Int, type: Int, subtype: Int, detail: Int): ActivityFileId {
        val offset = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochSecond(time)).totalSeconds
        return ActivityFileId(time, offset / 900, version, type, subtype, detail)
    }

    private fun file(id: ActivityFileId, body: Body): ActivityFile {
        val start = id.toBytes() + 0 + body.out.toByteArray()
        val crc = CRC32().apply { update(start) }.value
        return ActivityFile.parse(start + ByteArray(4) { (crc shr (8 * it)).toByte() })
    }

    private fun midnight(day: LocalDate) = day.atStartOfDay(ZoneId.systemDefault()).toEpochSecond()

    /**
     * Details v4, one record a minute from the first of [minutes] on. The header is the one of the example in the spec, §5.1, with the
     * light and the movement always valid, as firmware 3.2.7 has them: they are 0 while it doesn't measure them.
     */
    fun details(minutes: Map<Long, BandMinute>): ActivityFile {
        val first = minutes.keys.min()
        val body = Body().all(byteArrayOf(0xBE.toByte(), 0x0C, 0xCC.toByte(), 0xFC.toByte(), 0xCC.toByte(), 0xC0.toByte()))
        for (at in first..minutes.keys.max() step 60) {
            val m = minutes[at] ?: BandMinute()
            body.le(m.steps.toLong(), 2).le(m.kcal.toLong(), 1).le(m.meters.toLong(), 2).le(m.heartRate.toLong(), 1).le(m.energy.toLong(), 1)
                .le((m.kcal + 1L) shl 10, 2).le(m.spo2.toLong(), 1).le(m.stress.toLong(), 1)
                .le(m.light.toLong(), 2).le(m.movement.toLong(), 2)
        }
        return file(id(first, version = 4, type = 0, subtype = 0, detail = 0), body)
    }

    /** Summary v5: the day so far. [resting] and [standing] (one bit for each hour) are the band's own work. */
    fun summary(day: LocalDate, minutes: Map<Long, BandMinute>, resting: Int, standing: Int): ActivityFile {
        fun stats(of: (BandMinute) -> Int) = minutes.mapNotNull { (at, m) -> of(m).takeIf { it > 0 }?.let { at to it } }
        val pulse = stats { it.heartRate }
        val oxygen = stats { it.spo2 }
        val stress = stats { it.stress }
        val valid = BooleanArray(32)
        val body = Body()
        var slot = 0
        fun put(value: Number?, bytes: Int) {
            valid[slot++] = value != null
            body.le(value?.toLong() ?: 0, bytes)
        }
        fun List<Pair<Long, Int>>.average() = if (isEmpty()) null else sumOf { it.second } / size
        put(minutes.values.sumOf { it.steps }, 4)
        put(minutes.values.sumOf { it.kcal }, 2)
        put(pulse.maxByOrNull { it.first }?.second, 1)
        put(resting.takeIf { it > 0 }, 1)
        put(pulse.maxByOrNull { it.second }?.second, 1)
        put(pulse.maxByOrNull { it.second }?.first, 4)
        put(pulse.minByOrNull { it.second }?.second, 1)
        put(pulse.minByOrNull { it.second }?.first, 4)
        put(pulse.average(), 1)
        put(stress.average(), 1)
        put(stress.maxOfOrNull { it.second }, 1)
        put(stress.minOfOrNull { it.second }, 1)
        put(standing, 3)
        put(minutes.values.sumOf { it.kcal + 1 }, 2)
        put(null, 2)
        put(oxygen.maxByOrNull { it.first }?.second, 1)
        put(oxygen.maxByOrNull { it.second }?.second, 1)
        put(oxygen.maxByOrNull { it.second }?.first, 4)
        put(oxygen.minByOrNull { it.second }?.second, 1)
        put(oxygen.minByOrNull { it.second }?.first, 4)
        put(oxygen.average(), 1)
        for (bytes in listOf(2, 2, 1, 1, 1, 1, 2, 1, 1)) put(null, bytes)
        return file(id(midnight(day), version = 5, type = 0, subtype = 0, detail = 1), Body().all(bits(valid)).all(body.out.toByteArray()))
    }

    /** Occurrences v2, all of one kind: those of the [day] so far. The band dates the file at midnight plus the kind. */
    fun occurrences(day: LocalDate, kept: List<BandOccurrence>): ActivityFile {
        val body = Body()
        for (o in kept) {
            body.le(o.start, 4).le(o.end, 4).le(o.kind.toLong(), 1).le(o.limit.toLong(), 1).le(o.readings.size.toLong(), 2)
            o.readings.forEachIndexed { i, value -> body.le(o.start + i * 60L, 4).le(value.toLong(), 1) }
        }
        return file(id(midnight(day) + kept.map { it.kind }.distinct().single(), version = 2, type = 0, subtype = 9, detail = 0), body)
    }

    /** Bit 0 is the highest one of the first byte. */
    private fun bits(valid: BooleanArray) = ByteArray((valid.size + 7) / 8) { b -> (0..7).sumOf { if (valid.getOrElse(b * 8 + it) { false }) 0x80 shr it else 0 }.toByte() }

    /**
     * All-day sleep v5, one 0x10/0x11 pair for each of [sleeps]. The band still says "not finished" long after the person got up, so
     * this does too. [pulse] is one reading every [PULSE_EVERY_S] seconds from the first sleep on. Without a [motion] it is the file of a
     * band that keeps no record of movement, and without [breaths], how many a minute the person took at each second, of one that keeps no
     * beats: 0 is a night whose beats don't tell, and null a second at which the light found none. [pauses] says, for each second too, how
     * many seconds there were from one pause in the breathing to the next, or 0 for none. A [subtype] of 7 is another kind of it, which no Band 10
     * is known to send.
     */
    fun sleep(
        sleeps: List<BandSleep>,
        pulse: Int = 54,
        motion: BandMotion? = null,
        pauses: ((Long) -> Double)? = null,
        subtype: Int = 8,
        breaths: ((Long) -> Double?)? = null,
    ): ActivityFile {
        val first = sleeps.first()
        val last = sleeps.last()
        val readings = ((last.end - first.start) / PULSE_EVERY_S).toInt()
        val body = Body().all(byteArrayOf(0xFF.toByte(), 0x80.toByte()))
            .le(0, 1).le(first.start, 4).le(last.end, 4).le(0, 1)
            .float(0f).le(0, 1).le(last.end - first.start, 4).le(first.start, 4).le(last.end, 4)
            .le(PULSE_EVERY_S, 2).le(readings.toLong(), 2).le(first.start, 4).all(ByteArray(readings) { pulse.toByte() })
        motion?.let { motion(body, first.start, last.end, it) }
        if (pulse > 0 && (breaths != null || pauses != null)) beats(body, first.start, last.end, pulse, breaths ?: { 0.0 }, pauses)
        sleeps.forEachIndexed { i, s ->
            fun minutes(stage: Int) = s.stages.filter { it.first == stage }.sumOf { it.second }.toLong()
            packet(body, 0x10, s.start) {
                be((i + 1L) shl 4, 1).be(minutes(1) + minutes(2) + minutes(3), 2).be(minutes(0), 2).be(minutes(1), 2).be(minutes(3), 2).be(minutes(2), 2).be(0x16, 1).be(0, 1)
            }
            packet(body, 0x11, s.start) { s.stages.forEach { (stage, minutes) -> be(((stage shl 12) or minutes).toLong(), 2) } }
        }
        return file(id(first.start, version = 5, type = 0, subtype = subtype, detail = 1), body)
    }

    /**
     * The time between the beats (0x01), in tens of milliseconds: a packet for every ten minutes, with the time they begin, in milliseconds.
     * The heart quickens as the person breathes in and slows as they breathe out, and sways by itself too, unless the file tells of [pauses]:
     * then it slows down through each and hurries once the air is back. The light places each beat some 10 ms early or late, and is looked at
     * 25 times a second, so every interval is a multiple of 40 ms. Where it found no beat, nothing tells how long that was: the next one it
     * finds is written down right after the last one.
     */
    private fun beats(body: Body, from: Long, to: Long, pulse: Int, breaths: (Long) -> Double?, pauses: ((Long) -> Double)?) {
        val error = Random(from)
        val packets = TreeMap<Long, ArrayList<Long>>()
        var at = 0.0
        var air = 0.0
        var pause = 0.0
        var told = 0L
        while (from + at < to) {
            val found = breaths(from + at.toLong())
            val rate = found ?: 0.0
            val apart = pauses?.invoke(from + at.toLong())
            val packet = from + at.toLong() / MOTION_S * MOTION_S
            val sway = when {
                apart == null -> 0.02 * sin(2 * PI * at / 25)
                apart > 0 -> 0.08 * (if (pause < 0.6) pause / 0.6 else if (pause < 0.75) 1 - 2 * (pause - 0.6) / 0.15 else -1 + (pause - 0.75) / 0.25)
                else -> 0.0
            }
            val interval = 60.0 / pulse + (if (rate > 0) 0.025 * sin(2 * PI * air) else 0.0) + sway
            at += interval
            air += rate / 60 * interval
            pause = if (apart != null && apart > 0) (pause + interval / apart) % 1.0 else 0.0
            val next = ((at + 0.01 * error.nextGaussian()) * 25).roundToLong() * 4
            if (found != null) packets.getOrPut(packet) { ArrayList() } += next - told
            told = next
        }
        for ((begin, intervals) in packets) packet(body, 0x01, begin * 1000) { intervals.forEach { be(it, 1) } }
    }

    /**
     * Every ten minutes the band files which seconds had movement (0x00) and, for each stillness of 4 seconds or more that ended in them,
     * how unsteady the arm still was (0x0A), which says nothing of the breathing. Both carry the time those ten minutes end, in nanoseconds.
     */
    private fun motion(body: Body, from: Long, to: Long, motion: BandMotion) {
        val moves = motion.moves
        for (start in from until to step MOTION_S) {
            val time = (start + MOTION_S) * 1_000_000_000L
            packet(body, 0x00, time) {
                for (at in start until start + MOTION_S step 4) be((0..3L).fold(0L) { codes, i -> codes shl 2 or if (moves.any { at + i in it }) 1 else 2 }, 1)
            }
            val still = moves.indices.filter { moves[it].first in start until start + MOTION_S }
                .map { (if (it == 0) from else moves[it - 1].last + 1) until moves[it].first }.filter { it.last - it.first >= 3 }
            if (still.isNotEmpty()) packet(body, 0x0A, time) {
                for (stretch in still) {
                    // Written down a second after the movement began.
                    val second = minOf(stretch.last + 2 - start, MOTION_S - 1)
                    le(second and 0xFF, 1).le(27, 1).le(0x2C, 1).le((second shr 8 shl 4) or 1, 1)
                }
            }
        }
    }

    private fun packet(body: Body, type: Int, time: Long, payload: Body.() -> Unit) {
        val bytes = Body().apply(payload).out.toByteArray()
        body.all(byteArrayOf(0xFB.toByte(), 0xFA.toByte(), 0xFC.toByte(), 0xFF.toByte())).le(17, 1).le(time, 8).le(0, 1).le(type.toLong(), 1).be(bytes.size.toLong(), 2).all(bytes)
    }

    /** Free training: summary v10 and details v3, as a Band 10 files a strength workout. */
    fun workout(w: BandWorkout): List<ActivityFile> {
        val valid = ArrayList<Boolean>()
        val body = Body()
        fun put(value: Number?, bytes: Int) {
            valid += value != null
            if (value is Float) body.float(value) else body.le(value?.toLong() ?: 0, bytes)
        }
        fun none(vararg bytes: Int) = bytes.forEach { put(null, it) }
        put(w.start, 4); put(w.end, 4); put(w.pulse.size, 4); put(w.kcal, 2)
        put(w.pulse.average().toInt(), 1); put(w.pulse.max(), 1); put(w.pulse.min(), 1)
        none(1, 1, 1, 1, 1, 1) // 101 to 106
        put(2.1f, 4); none(1, 1); put(9, 2) // 25, 107, 28, 29
        put(0, 4); put(0, 4); put(w.pulse.size, 4); put(0, 4); put(0, 4) // 30 to 34, the zones
        put(w.kcal + w.pulse.size / 60, 2); none(4); put(0.4f, 4); none(1) // 7, 4, 26, 108
        put(w.sport, 2); none(1, 1, 4, 2) // 65, 90 to 93
        put(31, 2); none(1, 1, 2, 2, 2, 2, 4, 2, 1, 2, 2, 2, 1) // 110, 111, 117 to 124, 149 to 152
        val summary = Body().all(bits(valid.toBooleanArray())).all(body.out.toByteArray())
        // One segment; the band starts another after each pause, which changes nothing the app shows. It has its length only from version 4 on.
        val details = Body().all(byteArrayOf(0xC8.toByte(), 0x88.toByte())).le(w.pulse.size.toLong(), 4).le(w.start, 4).le(0, 1)
        w.pulse.forEach { details.le(it.toLong(), 1).le(0, 3) }
        return listOf(
            file(id(w.start, version = 10, type = 1, subtype = 8, detail = 1), summary),
            file(id(w.start, version = 3, type = 1, subtype = 8, detail = 0), details),
        )
    }

    private const val PULSE_EVERY_S = 60L

    /** What one packet of movement covers. */
    private const val MOTION_S = 600L
}
