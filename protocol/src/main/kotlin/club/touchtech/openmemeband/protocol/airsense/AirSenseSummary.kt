package club.touchtech.openmemeband.protocol.airsense

import club.touchtech.openmemeband.protocol.wire.ProtoException
import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.WIRE_LENGTH
import club.touchtech.openmemeband.protocol.wire.wholeFields
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/*
 * What the machine adds up of each day by itself, and keeps for a year. Which number is which comes from hms-cpapdash-parser and
 * airbreak-plus (both MIT, see NOTICE).
 */

/** How a measure went: half of the time it was at [median] or below, 95 % of the time at [most] or below, and it never passed [top]. */
public data class Spread(val median: Double?, val most: Double?, val top: Double?)

/** A time with the mask on: from [start], Unix milliseconds by the machine's clock, for so many whole [minutes]. */
public data class MaskSession(val start: Long, val minutes: Int)

/**
 * A day of the machine, which goes from noon to noon. [start] is that noon, Unix milliseconds by its clock, and [offset] how many minutes
 * ahead of UTC it says it is. What it didn't say is null, and so is everything it measures on a day without the mask: it writes zeros
 * there, which would read as a perfect night.
 */
public data class AirSenseDay(
    val start: Long,
    val offset: Int?,
    /** How long the mask was on, in all. */
    val minutes: Int,
    val sessions: List<MaskSession>,
    /** Pauses and shallow breaths an hour. The others an hour are what it is made of, to the tenth and never rounded up. */
    val ahi: Double?,
    val apneas: Double?,
    val hypopneas: Double?,
    val obstructive: Double?,
    val central: Double?,
    /** The pauses whose kind it couldn't tell. */
    val unclassified: Double?,
    /** The efforts to breathe that ended in a short awakening. They aren't in [ahi]. */
    val arousals: Double?,
    /** Minutes in which the breathing grew and shrank over and over. */
    val cheyneStokes: Double?,
    /** Litres a minute. */
    val leak: Spread?,
    /** The three pressures, in cmH₂O. */
    val mask: Spread?,
    val inspiratory: Spread?,
    val expiratory: Spread?,
    /** Breaths a minute. */
    val breaths: Spread?,
    /** Litres in one breath. */
    val volume: Spread?,
    /** Litres a minute. */
    val ventilation: Spread?,
    /** When the machine wrote this down. A day can still grow until its last noon. */
    val updated: Long?,
) {
    /**
     * The day it began on, where the machine is. Without [offset] it is the day of the same moment in UTC: noon is on it anywhere from twelve
     * hours behind to twelve ahead.
     */
    val evening: LocalDate get() = Instant.ofEpochMilli(start).atOffset(ZoneOffset.UTC).plusMinutes((offset ?: 0).toLong()).toLocalDate()
}

public object AirSenseSummary {
    /** The log, by the machine's own name. */
    public const val LOG: String = "Summary"

    /** The days of a page, the oldest first, as they are kept. One that can't be read is left out. */
    public fun days(page: ByteArray): List<AirSenseDay> = wholeFields(page)
        .filter { it.number == 2 && it.wire == WIRE_LENGTH }
        .mapNotNull { field ->
            try {
                day(ProtoMessage.parse(field.value()))
            } catch (_: ProtoException) {
                null
            }
        }

    private fun day(day: ProtoMessage): AirSenseDay? {
        val start = day.uint(2)?.takeIf { it > 0 } ?: return null
        val minutes = day.int(5) ?: 0
        fun number(field: Int): Double? = if (minutes > 0) day.uint(field)?.let { it / 100.0 } else null
        fun spread(field: Int, most: Int = 3, times: Int = 1): Spread? {
            val set = day.message(field)?.takeIf { minutes > 0 } ?: return null
            fun part(number: Int): Double? = set.uint(number)?.let { it * times / 100.0 }
            return Spread(part(2), part(most), part(most + 1))
        }
        return AirSenseDay(
            start = start,
            offset = day.sint(4),
            minutes = minutes,
            sessions = day.message(6)?.messages(1).orEmpty().mapNotNull { session ->
                val from = session.uint(1)
                val length = session.int(2)
                if (from == null || length == null) null else MaskSession(from, length)
            },
            ahi = number(7),
            apneas = number(8),
            hypopneas = number(9),
            obstructive = number(10),
            central = number(11),
            unclassified = number(12),
            arousals = number(13),
            cheyneStokes = number(16),
            // The leak has one number more than the others, 70 % of the time, and is counted by the second.
            leak = spread(14, most = 4, times = 60),
            mask = spread(21),
            inspiratory = spread(15),
            expiratory = spread(20),
            breaths = spread(25),
            volume = spread(22),
            ventilation = spread(23),
            updated = day.uint(40),
        )
    }
}
