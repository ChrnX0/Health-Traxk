package club.touchtech.openmemeband.protocol.omron

import java.math.BigInteger
import java.time.DateTimeException
import java.time.LocalDateTime
import kotlin.math.abs
import kotlin.math.sqrt

/** Something that an Omron device measured. [at] is by the device's own clock, which knows no time zone. */
public sealed interface OmronReading {
    public val at: LocalDateTime
}

/** A weighing, to the minute. What the scale didn't measure is null, as when nobody held its handle or it doesn't know who stood on it. */
public data class BodyReading(
    override val at: LocalDateTime,
    val kg: Double,
    /** Percent of the weight, as [muscle] is. */
    val fat: Double?,
    /** The muscles that move the bones, and no others. */
    val muscle: Double?,
    /** The scale's own level, from 1 to 30. */
    val visceral: Int?,
    /** What the body burns in a day at rest, in kcal. */
    val bmr: Int?,
    val bmi: Double?,
    /** Which one it was, by the scale's own count for this person. */
    val number: Int,
) : OmronReading {
    /** The height that the scale has for whoever it took this for, in metres. */
    public val height: Double? get() = bmi?.let { sqrt(kg / it) }
}

/** A measurement of the arteries at the wrist, with what the monitor noticed while it took it. */
public data class PressureReading(
    override val at: LocalDateTime,
    val systolic: Int,
    val diastolic: Int,
    val pulse: Int,
    /** The body moved. */
    val moved: Boolean,
    /** The heart didn't beat evenly. */
    val irregular: Boolean,
    /** The cuff was well around the wrist. */
    val cuffWell: Boolean,
    /** The wrist was at the height that the monitor asks for. */
    val wristWell: Boolean,
) : OmronReading {
    /** The numbers may be off for how it was taken. Beats out of rhythm say nothing against them. */
    public val badlyTaken: Boolean get() = moved || !cuffWell || !wristWell
}

/** What is inside a record, by the place of its first bit. The very first bit of all is the highest one of the first byte. */
private class Bits(private val record: ByteArray) {
    private val all = BigInteger(1, record)

    operator fun get(from: Int, size: Int): Int = all.shiftRight(record.size * 8 - from - size).toInt() and ((1 shl size) - 1)

    fun bit(from: Int): Boolean = get(from, 1) == 1
}

private fun date(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int = 0): LocalDateTime? = try {
    LocalDateTime.of(2000 + year, month, day, hour, minute, second)
} catch (_: DateTimeException) {
    null
}

/** Null when the record can't be a weighing. */
internal fun bodyReading(record: ByteArray): BodyReading? {
    if (record.size != 32) return null
    val bits = Bits(record)
    // The weight is there twice, in twentieths of a kilo. On a scale set to pounds the first one is in fifths of a pound.
    val first = bits[0, 12]
    val twentieths = bits[208, 12]
    val inPounds = record.at(23) == 1 && abs(first * KG_IN_FIFTH_OF_POUND - twentieths / 20.0) <= 0.1
    if (first != twentieths && !inPounds) return null
    val kg = (twentieths / 20.0).takeIf { it in 2.0..300.0 } ?: return null
    return BodyReading(
        at = date(bits[58, 6], bits[92, 4], bits[96, 5], bits[101, 5], bits[74, 6]) ?: return null,
        kg = kg,
        fat = bits[16, 10].tenths(),
        muscle = bits[48, 10].tenths(),
        visceral = bits[27, 5].takeIf { it > 0 },
        bmr = bits[32, 12].takeIf { it > 0 },
        bmi = bits[64, 10].tenths(),
        number = bits[192, 16],
    )
}

private const val KG_IN_FIFTH_OF_POUND = 0.45359237 / 5

private fun Int.tenths(): Double? = takeIf { it > 0 }?.let { it / 10.0 }

/** Null when the record can't be a measurement. */
internal fun pressureReading(record: ByteArray): PressureReading? {
    if (record.size != 14) return null
    val bits = Bits(record)
    val diastolic = bits[0, 8]
    val systolic = bits[8, 8] + 25
    val pulse = bits[24, 8]
    // Wider than the monitor's own limits, 60 to 260 over 40 to 215 and 40 to 180 beats: only what no body does is left out.
    if (systolic !in 40..280 || diastolic !in 20 until systolic || pulse !in 20..250) return null
    return PressureReading(
        at = date(bits[18, 6], bits[34, 4], bits[38, 5], bits[43, 5], bits[52, 6], bits[58, 6].coerceAtMost(59)) ?: return null,
        systolic = systolic,
        diastolic = diastolic,
        pulse = pulse,
        moved = bits.bit(32),
        irregular = bits.bit(33),
        cuffWell = bits.bit(51),
        wristWell = bits[48, 2] == 0,
    )
}

/** Bytes 8 to 13 of the monitor's clock: month, year, hour, day, second and minute. */
internal fun pressureClock(bytes: ByteArray): LocalDateTime? {
    if (bytes.size < 14) return null
    return date(year = bytes.at(9), month = bytes.at(8), day = bytes.at(11), hour = bytes.at(10), minute = bytes.at(13), second = bytes.at(12))
}
