package club.touchtech.openmemeband.protocol.airsense

import club.touchtech.openmemeband.protocol.wire.ProtoException
import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.WIRE_LENGTH
import club.touchtech.openmemeband.protocol.wire.wholeFields

/*
 * How the machine was set, and since when. It keeps every change; this app only reads them, and has nothing that could make one. Which
 * number is which comes from hms-cpapdash-parser and airbreak-plus (both MIT, see NOTICE).
 */

/** How an AirSense 11 treats. [place] is where its pressures are in a change, and [code] what the machine calls the mode there. */
public enum class TherapyMode(internal val place: Int, internal val code: Int) {
    /** It looks for the pressure by itself, between the least and the greatest. */
    AUTOSET(1, 2),

    /** The same, slower and gentler. */
    AUTOSET_FOR_HER(2, 12),

    /** One pressure, all night long. */
    CPAP(3, 1),
}

public enum class MaskKind(internal val code: Int) {
    PILLOWS(2),
    FULL_FACE(3),
    NASAL(4),
    PEDIATRIC(5),
}

/** The settings from [applied] on, Unix seconds by the machine's clock. What the machine didn't say, or this app doesn't know, is null. */
public data class AirSenseSettings(
    val applied: Long,
    /** Null too for the modes that other machines of ResMed have. Those have no pressures here. */
    val mode: TherapyMode?,
    /** The pressures between which it works, in cmH₂O; the same one twice when there is only one. */
    val least: Double?,
    val greatest: Double?,
    /** The pressure it begins with, before it climbs. */
    val first: Double?,
    /** By how many cmH₂O it eases the pressure while the air goes out, zero when it doesn't. */
    val relief: Double?,
    val reliefOnlyInRamp: Boolean?,
    /** Minutes to climb from [first], zero when it doesn't wait. Null when it climbs by itself, once it sees the person asleep. */
    val ramp: Int?,
    val rampByItself: Boolean?,
    val mask: MaskKind?,
    /** Whether the machine chooses the moisture and the warmth by itself. */
    val climateByItself: Boolean?,
    /** The moisture, from 1 to 8, zero when it is off. */
    val humidity: Int?,
    /** How warm the tube is kept, °C. Null when it isn't. */
    val tube: Double?,
) {
    public companion object {
        /** The log, by the machine's own name. */
        public const val LOG: String = "SettingProfilesCollection"

        private const val OFF = 1

        /** The third choice of what can be on, off, or left to the machine. */
        private const val BY_ITSELF = 3

        /** The changes of a page, in the order they came. One that can't be read, or doesn't say since when, is left out. */
        public fun changes(page: ByteArray): List<AirSenseSettings> = wholeFields(page)
            .filter { it.number == 3 && it.wire == WIRE_LENGTH }
            .mapNotNull { field ->
                try {
                    change(ProtoMessage.parse(field.value()))
                } catch (_: ProtoException) {
                    null
                }
            }

        /** What was set when a night ended at [end], Unix seconds: the last of the [changes] before it. Null when they don't go back so far. */
        public fun inForce(changes: List<AirSenseSettings>, end: Long): AirSenseSettings? =
            changes.filter { it.applied < end }.maxByOrNull { it.applied }

        private fun change(change: ProtoMessage): AirSenseSettings? {
            val applied = change.message(1)?.uint(1)?.takeIf { it > 0 } ?: return null
            val active = change.message(2)?.int(1)
            val mode = TherapyMode.entries.firstOrNull { it.place == active }
            val pressures = mode?.let { change.message(3)?.message(it.place) }?.takeIf { it.int(1) == mode.code }
            val others = change.message(4)
            val relief = others?.message(2)
            val ramp = others?.message(3)
            val climate = others?.message(6)
            return AirSenseSettings(
                applied = applied / 1000,
                mode = mode,
                least = pressures?.hundredths(if (mode == TherapyMode.CPAP) 2 else 3),
                greatest = pressures?.hundredths(if (mode == TherapyMode.CPAP) 2 else 4),
                first = pressures?.hundredths(if (mode == TherapyMode.CPAP) 3 else 2),
                relief = if (relief?.int(2) == OFF) 0.0 else relief?.hundredths(4),
                reliefOnlyInRamp = relief?.takeIf { it.int(2) != OFF }?.int(3)?.let { it == 2 },
                ramp = when (ramp?.int(1)) {
                    OFF -> 0
                    BY_ITSELF -> null
                    else -> ramp?.hundredths(2)?.toInt()
                },
                rampByItself = ramp?.int(1)?.let { it == BY_ITSELF },
                mask = others?.message(5)?.int(1)?.let { code -> MaskKind.entries.firstOrNull { it.code == code } },
                climateByItself = climate?.int(1)?.let { it == 1 },
                humidity = if (climate?.int(2) == OFF) 0 else climate?.int(3),
                tube = climate?.takeIf { it.int(4) != OFF }?.hundredths(5),
            )
        }

        private fun ProtoMessage.hundredths(field: Int): Double? = uint(field)?.let { it / 100.0 }
    }
}
