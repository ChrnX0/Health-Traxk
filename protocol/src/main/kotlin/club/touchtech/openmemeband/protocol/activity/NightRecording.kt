package club.touchtech.openmemeband.protocol.activity

/** Content the head takes: a byte that says nothing, finished (u8), asleep and awake (u32 LE). */
private const val HEAD = 10

/**
 * What a night recording says first. [finished]: the band won't add to it any more, though it may still have been cut short. [asleep] and
 * [awake]: when the person fell asleep and last woke, Unix seconds.
 */
public data class RecordingHead(val finished: Boolean, val asleep: Long?, val awake: Long?) {
    public companion object {
        /** How much of a file [of] needs. */
        public const val SIZE: Int = StudyFileId.SIZE + HEAD

        /** Reads the head from a file's first [SIZE] bytes or more. Null for the file of another study, or in a version we can't read. */
        public fun of(raw: ByteArray): RecordingHead? {
            if (raw.size < SIZE) return null
            if (!StudyFileId.parse(raw).isNightRecording) return null
            return RecordingHead(
                finished = raw[StudyFileId.SIZE + 1].toInt() == 1,
                asleep = Bytes.u32(raw, StudyFileId.SIZE + 2).takeIf { it > 0 },
                awake = Bytes.u32(raw, StudyFileId.SIZE + 6).takeIf { it > 0 },
            )
        }
    }
}

/**
 * One beat as one of the lights saw it. [reading] is the number of the reading its peak fell on, see [NightRecording]. [interval] is the
 * number of readings since the beat before in the same light. The measures are null when the light had lost the pulse for over 255
 * readings: of the beat that ends such a hole the band sends only the place.
 */
public data class RecordedBeat(
    val reading: Int,
    val interval: Int,
    /** Height of the peak once the band has filtered the wave, in tens of the sensor's units. */
    val height: Int?,
    /** Green only: readings from the valley before it up to the peak. */
    val rise: Int? = null,
    /** Red and infrared only: half the way from peak to valley in the wave as it came, in tens of the sensor's units. The part that pulses. */
    val swing: Int? = null,
    /** Red and infrared only: the middle of the wave as it came, above the sensor's zero, in 400s of its units. The part that doesn't. */
    val level: Int? = null,
)

/** The pulse at one beat: when, Unix ms, and at how many beats a minute. */
public data class PulsePoint(val atMs: Long, val bpm: Int)

/** One second of the wrist: the [angle] of the arm in degrees, 0 to 180, and how much it moved, from 0 to 255. */
public data class WristSecond(val reading: Int, val angle: Int, val movement: Int)

/** When the band changed its mind about the person being asleep, Unix ms. */
public data class RecordingMark(val atMs: Long, val kind: Kind) {
    /** [NOT_ASLEEP] ends a [MAYBE_ASLEEP] that came to nothing. The three lights are on from [ASLEEP] to [AWAKE]. */
    public enum class Kind { MAYBE_ASLEEP, NOT_ASLEEP, ASLEEP, AWAKE }
}

/**
 * A night as the band records it to look for apnea: the beats that a green, a red and an infrared light saw on the wrist, and how the arm
 * lay and moved. It sends no wave, only what it measured of each beat. See docs/protocol/spec-night-recording.md, §4.
 *
 * The lights and the wrist share one count of readings, [READINGS_A_SECOND], from 0 where the recording begins. What has the same number
 * happened at the same time, and [timeOf] says when that was.
 */
public class NightRecording private constructor(
    public val head: RecordingHead,
    /** The band's own heart rate, once a minute. */
    public val heartRate: SleepReadingSeries?,
    /** How long the band thinks the person slept. */
    public val secondsAsleep: Int?,
    public val marks: List<RecordingMark>,
    public val green: List<RecordedBeat>,
    public val red: List<RecordedBeat>,
    public val infrared: List<RecordedBeat>,
    /** Second by second, but for the ten minutes in which no light saw a beat: then the band sends nothing. */
    public val wrist: List<WristSecond>,
    /** How many readings the recording covers: whole blocks of ten minutes. */
    public val readings: Int,
    /** False when the file ends in the middle of something, or holds bytes that can't be read. */
    public val whole: Boolean,
    private val clock: RecordingClock,
) {
    /** How long the recording is. */
    public val minutes: Int get() = readings / READINGS_A_SECOND / 60

    /** For how much of the recording, in percent, the green, the red and the infrared light had the pulse. Null when none of them ever did. */
    public fun inSight(): List<Int>? = listOf(green, red, infrared).takeIf { lights -> lights.any { it.isNotEmpty() } }
        ?.map { beats -> (beats.filter { it.height != null }.sumOf { it.interval } * 100L / maxOf(readings, 1)).toInt().coerceAtMost(100) }

    /** When a reading was taken, Unix ms, right to a few seconds. Null when the file has no time to go by. */
    public fun timeOf(reading: Int): Long? = clock.timeOf(reading)

    /**
     * The green light's beats from [fromMs] to [toMs], Unix ms, each as beats a minute. Noise makes a beat seem far too early or late now and
     * then, so each is the middle one of itself and its two neighbours.
     */
    public fun pulse(fromMs: Long, toMs: Long): List<PulsePoint> {
        val beats = green.mapNotNull { beat ->
            val at = timeOf(beat.reading) ?: return@mapNotNull null
            val bpm = if (beat.height == null || beat.interval <= 0) 0 else 60 * READINGS_A_SECOND / beat.interval
            if (bpm in HEART) PulsePoint(at, bpm) else null
        }
        return beats.indices.filter { beats[it].atMs in fromMs..toMs }.map { i ->
            val three = listOf(beats[maxOf(i - 1, 0)].bpm, beats[i].bpm, beats[minOf(i + 1, beats.lastIndex)].bpm).sorted()
            PulsePoint(beats[i].atMs, three[1])
        }
    }

    /**
     * How many beats a minute the green light's beats make over what the band wrote down as its own heart rate, for each minute that has
     * both. The two come from different parts of the file, so a night of them close to 0 says that it is read right.
     */
    public fun againstHeartRate(): List<Double> {
        // A damaged file can say that there are 0 seconds between one and the next.
        val own = heartRate?.takeIf { it.intervalSeconds > 0 } ?: return emptyList()
        val minute = own.intervalSeconds
        val first = own.samples.first().time
        val beats = green.filter { it.height != null }.groupBy { beat -> timeOf(beat.reading)?.let { Math.floorDiv(it / 1000 - first, minute) } }
        return own.samples.mapNotNull { (time, rate) ->
            val seen = beats[(time - first) / minute].orEmpty()
            val readings = seen.sumOf { it.interval }
            // From less than half of it, a beat more or less would say too much.
            if (readings * 2 < minute * READINGS_A_SECOND) null else seen.size * 60.0 * READINGS_A_SECOND / readings - rate
        }
    }

    public companion object {
        public const val READINGS_A_SECOND: Int = 25

        /** What a heart can do, in beats a minute. */
        private val HEART = 25..230

        private const val BLOCK_SECONDS = 600
        private const val BLOCK_READINGS = BLOCK_SECONDS * READINGS_A_SECOND

        private const val BLOCK = 0x00
        private const val START = 0x65

        /** In a block, each row holds the nth beat of each light and the nth second of the wrist, which didn't happen together. */
        private const val ROW = 20
        private const val WRIST_COLUMN = 18

        /** Null for the file of another study, in a version we can't read, or without even a head. A file cut anywhere after it is read up to there. */
        public fun parse(file: StudyFile): NightRecording? {
            val content = file.content
            if (content.size < HEAD) return null
            val head = RecordingHead.of(file.raw) ?: return null
            val r = Reader(content, HEAD)
            val heartRate = heartRate(r)
            val slept = if (r.remaining >= 4) r.u32() else null
            val run = readPackets(content, if (slept == null) content.size else r.pos)

            val green = Light(column = 0, columns = 4) { rows, at, reading, interval ->
                RecordedBeat(reading, interval, rise = Bytes.u8(rows, at + 1), height = u16(rows, at + 2))
            }
            val red = Light(column = 4, columns = 7, ::deepBeat)
            val infrared = Light(column = 11, columns = 7, ::deepBeat)
            val lights = listOf(green, red, infrared)
            val wrist = ArrayList<WristSecond>()
            val marks = ArrayList<RecordingMark>()
            val clock = RecordingClock()
            var readings = 0
            for ((type, ts, data) in run.packets) {
                val ms = SleepParsers.epochMillis(ts)
                when (type) {
                    START -> {
                        lights.forEach { it.restart(readings) }
                        clock.restart(readings, ms)
                    }
                    BLOCK -> {
                        val before = green.beats.size
                        lights.forEach { it.read(data) }
                        // The band writes the block's time when its first group of green beats comes in, and it takes them eight at a time.
                        green.beats.getOrNull(minOf(before + 7, green.beats.lastIndex))?.let { clock.add(it.reading, ms) }
                        for (second in 0 until minOf(data.size / ROW, BLOCK_SECONDS)) {
                            val at = second * ROW + WRIST_COLUMN
                            wrist += WristSecond(readings + second * READINGS_A_SECOND, Bytes.u8(data, at), Bytes.u8(data, at + 1))
                        }
                        readings += BLOCK_READINGS
                    }
                    else -> MARKS[type]?.let { kind -> if (ms != null) marks += RecordingMark(ms, kind) }
                }
            }
            return NightRecording(
                head, heartRate, slept?.toInt()?.takeIf { it > 0 }, marks, green.beats, red.beats, infrared.beats, wrist, readings,
                whole = slept != null && run.whole, clock,
            )
        }

        private val MARKS = mapOf(
            1 to RecordingMark.Kind.ASLEEP,
            2 to RecordingMark.Kind.AWAKE,
            4 to RecordingMark.Kind.MAYBE_ASLEEP,
            5 to RecordingMark.Kind.NOT_ASLEEP,
        )

        /** Interval and count (u16 LE), start (u32 LE), a rate each. Leaves [r] at the end when the file stops before they do. */
        private fun heartRate(r: Reader): SleepReadingSeries? {
            if (r.remaining < 8) return null.also { r.skip(r.remaining) }
            val interval = r.u16()
            val count = r.u16()
            val first = r.u32()
            val rates = r.bytes(minOf(count, r.remaining))
            val samples = rates.indices.map { SleepReading(first + it * interval.toLong(), Bytes.u8(rates, it)) }.filter { it.value in 25..230 }
            return if (samples.isEmpty() || first == 0L) null else SleepReadingSeries(interval, samples)
        }

        /** The red and the infrared lights come with the same columns. */
        private fun deepBeat(rows: ByteArray, at: Int, reading: Int, interval: Int) =
            RecordedBeat(reading, interval, height = u16(rows, at + 1), swing = u16(rows, at + 3), level = u16(rows, at + 5))

        private fun u16(b: ByteArray, at: Int) = (Bytes.u8(b, at) shl 8) or Bytes.u8(b, at + 1)
    }

    /** One light's beats, as the blocks bring them. */
    private class Light(
        private val column: Int,
        private val columns: Int,
        private val beat: (rows: ByteArray, at: Int, reading: Int, interval: Int) -> RecordedBeat,
    ) {
        val beats = ArrayList<RecordedBeat>()
        private var reading = 0

        /** Readings without a beat, up to where the list has been read. */
        private var blank = 0

        fun restart(at: Int) {
            reading = at
            blank = 0
        }

        /** Reads the light's list from a block, up to its first interval of 0. */
        fun read(rows: ByteArray) {
            for (row in 0 until rows.size / ROW) {
                val at = row * ROW + column
                val interval = Bytes.u8(rows, at)
                if (interval == 0) return
                reading += interval
                val measured = (1 until columns).any { rows[at + it].toInt() != 0 }
                if (!measured && interval == FILLER) {
                    blank += interval
                    continue
                }
                if (measured) {
                    // Measures come only with a beat right after another, so the blank stretch ended in one that left no remainder to show.
                    if (blank > 0) beats += RecordedBeat(reading - interval, blank, height = null)
                    beats += beat(rows, at, reading, interval)
                } else {
                    beats += RecordedBeat(reading, blank + interval, height = null)
                }
                blank = 0
            }
        }

        private companion object {
            /** The most an interval can say. Without measures, it is 255 readings in which there was no beat. */
            const val FILLER = 255
        }
    }
}

/** Gives readings a time. The band's readings aren't quite 40 ms apart, so the times it wrote along the way are the pegs in between. */
internal class RecordingClock {
    private class Peg(val reading: Int, val ms: Long)

    /** The pegs since each time the count began, by the reading it began at. */
    private val stretches = ArrayList<Pair<Int, ArrayList<Peg>>>()

    fun restart(reading: Int, ms: Long?) {
        stretches += reading to ArrayList()
        add(reading, ms)
    }

    fun add(reading: Int, ms: Long?) {
        if (stretches.isEmpty()) stretches += 0 to ArrayList()
        val pegs = stretches.last().second
        val last = pegs.lastOrNull()
        if (ms != null && (last == null || (reading > last.reading && ms > last.ms))) pegs += Peg(reading, ms)
    }

    fun timeOf(reading: Int): Long? {
        val pegs = (stretches.lastOrNull { it.first <= reading } ?: return null).second
        val i = pegs.binarySearchBy(reading) { it.reading }.let { if (it >= 0) it else -it - 2 }
        val from = pegs.getOrNull(maxOf(i, 0)) ?: return null
        val to = if (i < 0) null else pegs.getOrNull(i + 1)
        val step = if (to == null) MS_A_READING else (to.ms - from.ms).toDouble() / (to.reading - from.reading)
        return from.ms + ((reading - from.reading) * step).toLong()
    }

    private companion object {
        const val MS_A_READING = 40.0
    }
}
