package club.touchtech.openmemeband.protocol.airsense

import club.touchtech.openmemeband.protocol.cpap.BreathingEvent
import club.touchtech.openmemeband.protocol.cpap.MachineEvent
import club.touchtech.openmemeband.protocol.wire.ProtoException
import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.WIRE_LENGTH
import club.touchtech.openmemeband.protocol.wire.WIRE_VARINT
import club.touchtech.openmemeband.protocol.wire.WireField
import club.touchtech.openmemeband.protocol.wire.wholeFields

/*
 * What an AirSense 11 keeps of a night in its own memory, and hands over by Bluetooth, page by page. How a page is written comes from
 * hms-cpapdash-parser, which matched it against the memory card of the same machine, and from airbreak-plus for the log of each minute and
 * that of the mask (both MIT, see NOTICE). ResMed publishes none of it.
 */

/** Something that the machine measures all night long. [log] is its own name for it, and [times] what its unit is multiplied by for ours. */
public enum class AirSenseSignal(public val log: String, internal val field: Int, internal val interval: Int, internal val times: Int) {
    /** The air that goes in, above zero, and out, below it. Litres a minute; the machine counts by the second. */
    FLOW("RespiratoryFlow6p25Hz", 18, 160, 60),

    /** The pressure at the mask, cmH₂O. */
    MASK_PRESSURE("MaskPressure6p25Hz", 19, 160, 1),

    /** The air lost around the mask, litres a minute; the machine counts by the second. */
    LEAK("Leak0p5Hz", 20, 2000, 60),

    /** The pressure that it gives while the air goes in, cmH₂O. */
    INSPIRATORY_PRESSURE("InspiratoryPressure0p5Hz", 21, 2000, 1),
}

/**
 * Something that the machine writes down once a minute, all in one log. Older machines keep that one and none of the signals above. No real
 * page of it was there to check against, so who uses it compares it with [AirSenseDay] first.
 */
public enum class MinuteSignal(internal val field: Int, internal val rice: Int, internal val step: Double) {
    /** The air lost around the mask, litres a minute. */
    LEAK(1, 4, 1.2),

    /** The pressure while the air goes in, cmH₂O. */
    INSPIRATORY_PRESSURE(2, 4, 0.2),

    /** The pressure while it goes out, cmH₂O. */
    EXPIRATORY_PRESSURE(3, 2, 0.2),

    /** Breaths a minute. */
    BREATHS(4, 4, 0.25),

    /** The air breathed in a minute, litres. */
    VENTILATION(6, 8, 0.4),
}

/**
 * A stretch of a [signal] with nothing missing: one number every [interval] milliseconds from [start] on, Unix milliseconds by the machine's
 * clock. Each of the [counts] is worth a [step].
 */
public class SignalRun<S>(
    public val signal: S,
    public val start: Long,
    public val interval: Long,
    public val counts: ShortArray,
    private val step: Double,
) {
    /** The moment of the last number. */
    public val end: Long get() = timeOf(counts.lastIndex)

    public fun timeOf(index: Int): Long = start + index * interval

    /** The number at [index] in the signal's own unit. */
    public fun value(index: Int): Double = counts[index] * step
}

/** The stretches of a page, in the order they came. [skipped] of them couldn't be read, the first one because of [reason]. */
public class SignalPage<S>(public val runs: List<SignalRun<S>>, public val skipped: Int, public val reason: String?)

/**
 * An event as the machine keeps it. It writes one down when it is over, so [end], Unix milliseconds by its clock, is when that was.
 * [millis] is how long it lasted, zero when it didn't say.
 */
public data class StoredEvent(val type: Int, val end: Long, val millis: Long) {
    /** The same event in the words that myAir has for it. A type nobody has seen yet keeps its number. */
    public fun breathing(): BreathingEvent {
        val seconds = (millis / 1000).toInt().takeIf { it > 0 }
        val over = end / 1000
        return BreathingEvent(WORDS[type] ?: "type$type", seconds?.let { over - it }, over, seconds)
    }

    private companion object {
        val WORDS = mapOf(2 to "hypopnea", 3 to "centralApnea", 4 to "obstructiveApnea", 5 to "apnea", 6 to "rera")
    }
}

/** Reads the pages. A page is written by a machine this app didn't make, so what it doesn't know is left out, never guessed. */
public object AirSensePages {
    /** The logs that aren't of a signal of their own, by the machine's own names. */
    public const val EVENTS: String = "TherapyEvents-RespiratoryEvents"
    public const val MINUTES: String = "TherapyOneMinutePeriodic"
    public const val MACHINE: String = "UsageEvents-TherapyStatusEvents"

    private const val MINUTE_MS = 60_000L

    /** What happened to the machine, by its codes, in the words that myAir has for it. The others are of no use here. */
    private val MOMENTS = mapOf(2 to "maskOff", 3 to "maskOn", 4 to "powerOff", 7 to "therapyStart", 8 to "therapyStop")

    /** The signals of a page of any of their logs. */
    public fun signals(page: ByteArray): SignalPage<AirSenseSignal> = read(wholeFields(page)) { field ->
        val signal = AirSenseSignal.entries.firstOrNull { it.field == field.number && field.wire == WIRE_LENGTH }
        listOfNotNull(signal?.let { run(it, field.value()) })
    }

    /** What the machine wrote once a minute. */
    public fun minutes(page: ByteArray): SignalPage<MinuteSignal> =
        read(wholeFields(page).filter { it.number == 5 && it.wire == WIRE_LENGTH }) { stretch(ProtoMessage.parse(it.value())) }

    private fun <S> read(fields: List<WireField>, one: (WireField) -> List<SignalRun<S>>): SignalPage<S> {
        val runs = ArrayList<SignalRun<S>>()
        var skipped = 0
        var reason: String? = null
        for (field in fields) {
            try {
                runs += one(field)
            } catch (e: ProtoException) {
                if (skipped++ == 0) reason = e.message
            }
        }
        return SignalPage(runs, skipped, reason)
    }

    /** All the signals of one stretch of minutes. How many minutes it has is told nowhere, so the signals have to agree on it. */
    private fun stretch(block: ProtoMessage): List<SignalRun<MinuteSignal>> {
        val every = block.uint(15) ?: 1
        if (every !in 1..60) throw ProtoException("A number each $every minutes")
        val runs = MinuteSignal.entries.mapNotNull { signal ->
            val inside = block.message(signal.field) ?: return@mapNotNull null
            val start = inside.uint(2)
            val packed = inside.bytes(3)
            if (start == null || packed == null) throw ProtoException("Something missing")
            SignalRun(signal, start, every * MINUTE_MS, RiceCodes.unpack(packed, 0, signal.rice), signal.step)
        }
        if (runs.distinctBy { it.start to it.counts.size }.size > 1) throw ProtoException("Signals of other lengths")
        return runs
    }

    private fun run(signal: AirSenseSignal, record: ByteArray): SignalRun<AirSenseSignal> {
        val inside = ProtoMessage.parse(record).message(2) ?: throw ProtoException("Nothing inside")
        val interval = inside.uint(1)
        val start = inside.uint(2)
        val end = inside.uint(3)
        val packed = inside.bytes(4)
        if (interval == null || start == null || end == null || packed == null) throw ProtoException("Something missing")
        if (interval <= 0 || end < start || (end - start) % interval != 0L) throw ProtoException("Not a whole number of steps")
        val count = (end - start) / interval + 1
        if (count > Int.MAX_VALUE) throw ProtoException("Too short for $count numbers")
        val unpacked = Rc03.unpack(packed, count.toInt())
        return SignalRun(signal, start, interval, unpacked.counts, unpacked.step * signal.times)
    }

    /** The events of a page, in the order they came. */
    public fun events(page: ByteArray): List<StoredEvent> = wholeFields(page)
        .filter { it.number == 4 && it.wire == WIRE_LENGTH }
        .flatMap { lists -> wholeFields(lists.value()).filter { it.number == 1 && it.wire == WIRE_LENGTH } }
        .flatMap { list -> wholeFields(list.value()).filter { it.number == 1 && it.wire == WIRE_LENGTH } }
        .mapNotNull { event ->
            val said = runCatching { ProtoMessage.parse(event.value()) }.getOrNull()
            val type = said?.int(1)
            val end = said?.uint(2)
            if (type == null || end == null) null else StoredEvent(type, end, said.uint(4) ?: 0)
        }

    /** What happened to the mask and to the machine itself, in the order it came. */
    public fun machine(page: ByteArray): List<MachineEvent> =
        wholeFields(page).filter { it.number == 6 && it.wire == WIRE_LENGTH }.flatMap { moments(it.value(), 2) }

    /** The moments in [message], each in as many as [deep] wrappers: how many there are isn't settled. */
    private fun moments(message: ByteArray, deep: Int): List<MachineEvent> {
        val fields = wholeFields(message)
        val numbers = fields.filter { it.wire == WIRE_VARINT }.associate { it.number to it.varint }
        val code = numbers[1]
        val at = numbers[2]
        if (code != null && at != null) return listOfNotNull(MOMENTS[code.toInt()]?.let { MachineEvent(it, at / 1000) })
        return if (deep == 0) emptyList() else fields.filter { it.wire == WIRE_LENGTH }.flatMap { moments(it.value(), deep - 1) }
    }
}
