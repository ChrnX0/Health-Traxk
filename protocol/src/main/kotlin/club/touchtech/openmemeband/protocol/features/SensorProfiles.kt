package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoPatch

/**
 * Ready-made groups of sensor settings. A profile only touches the fields listed in [SensorField],
 * and only those the band sent: alerts, thresholds and fields we don't know stay as they are.
 */
public enum class SensorProfile(public val targets: Map<SensorField, Int>) {
    /** The most detail at night, an ordinary day. */
    SLEEP(
        mapOf(
            SensorField.HEART_RATE_INTERVAL to 10,
            SensorField.SLEEP_ADVANCED to 1,
            SensorField.SLEEP_BREATHING to 1,
            SensorField.SLEEP_RESPIRATORY to 1,
            SensorField.SPO2_MODE to 1,
        ),
    ),

    /** Heart rate every minute and everything measured all day. */
    TRAINING(
        mapOf(
            SensorField.HEART_RATE_INTERVAL to 1,
            SensorField.SLEEP_ADVANCED to 1,
            SensorField.SPO2_MODE to 2,
            SensorField.STRESS to 1,
        ),
    ),

    /** The fewest measurements that still keep a heart-rate history. */
    ENDURANCE(
        mapOf(
            SensorField.HEART_RATE_INTERVAL to 30,
            SensorField.SLEEP_ADVANCED to 0,
            SensorField.SLEEP_BREATHING to 0,
            SensorField.SLEEP_RESPIRATORY to 0,
            SensorField.SPO2_MODE to 0,
            SensorField.SPO2_FREQUENCY to 30,
            SensorField.STRESS to 0,
        ),
    ),
}

/**
 * One value a profile can change. Switches read as 0 or 1. [read] is null when the band didn't send
 * the field, which means it doesn't offer it. [HEART_RATE_INTERVAL] reads [OFF] when heart rate isn't measured
 * and 0 for the "smart" interval; [SPO2_MODE] is 0 off, 1 during sleep, 2 all day.
 */
public enum class SensorField(public val kind: SettingKind) {
    HEART_RATE_INTERVAL(SettingKind.HEART_RATE),
    SLEEP_ADVANCED(SettingKind.HEART_RATE),
    SLEEP_BREATHING(SettingKind.HEART_RATE),
    SLEEP_RESPIRATORY(SettingKind.HEART_RATE),
    SPO2_MODE(SettingKind.SPO2),
    SPO2_FREQUENCY(SettingKind.SPO2),
    STRESS(SettingKind.STRESS),
    ;

    public fun read(raw: ByteArray): Int? = when (this) {
        HEART_RATE_INTERVAL -> HeartRateSettings.read(raw).let { if (it.enabled) it.intervalMinutes else OFF }
        SLEEP_ADVANCED -> SleepTrackingSettings.read(raw).advanced?.toInt()
        SLEEP_BREATHING -> SleepTrackingSettings.read(raw).breathingQuality?.toInt()
        SLEEP_RESPIRATORY -> SleepTrackingSettings.read(raw).respiratoryRate?.toInt()
        SPO2_MODE -> ProtoMessage.parse(raw).int(2) ?: 0
        SPO2_FREQUENCY -> SpO2Frequency.read(raw)?.minutes
        STRESS -> StressSettings.read(raw).allDay.toInt()
    }

    internal fun write(raw: ByteArray, value: Int): ByteArray {
        val patch = ProtoPatch(raw)
        when (this) {
            HEART_RATE_INTERVAL -> if (value == OFF) patch.bool(1, true) else patch.bool(1, false).uint(2, value)
            SLEEP_ADVANCED -> patch.message(5) { bool(1, value == 1) }
            SLEEP_BREATHING -> patch.uint(9, if (value == 1) 1 else 2)
            SLEEP_RESPIRATORY -> patch.uint(11, if (value == 1) 1 else 2)
            SPO2_MODE -> patch.uint(2, value)
            SPO2_FREQUENCY -> patch.uint(3, value)
            STRESS -> patch.bool(1, value == 1)
        }
        return patch.toByteArray()
    }

    /** [value], or the closest to it that the band which sent [raw] has: blood oxygen can be missing "during sleep", or "all day". */
    internal fun closest(raw: ByteArray, value: Int): Int =
        if (this == SPO2_MODE) SpO2Settings.modes(raw).let { if (value in it) value else it.last() } else value

    private fun Boolean.toInt() = if (this) 1 else 0

    public companion object {
        public const val OFF: Int = -1
    }
}

public object SensorProfiles {
    public data class Change(val field: SensorField, val from: Int, val to: Int)

    /** The settings of the band that a profile changes. */
    public val kinds: Set<SettingKind> = SensorField.entries.map { it.kind }.toSet()

    /** Every profile field the band reports now, to save before a profile is applied. */
    public fun snapshot(current: Map<SettingKind, ByteArray>): Map<SensorField, Int> =
        SensorField.entries.mapNotNull { f -> current[f.kind]?.let(f::read)?.let { f to it } }.toMap()

    /**
     * What the band is to have with [profile] on. [before] is what it had before the profiles that changed it: what an earlier one
     * changed, and this one has no value for, goes back.
     */
    public fun wanted(profile: SensorProfile, before: Map<SensorField, Int>): Map<SensorField, Int> = before + profile.targets

    /** What setting [targets] would change. Fields the band doesn't report are left out. */
    public fun changes(targets: Map<SensorField, Int>, current: Map<SettingKind, ByteArray>): List<Change> {
        val now = snapshot(current)
        return SensorField.entries.mapNotNull { f ->
            val from = now[f] ?: return@mapNotNull null
            val to = f.closest(current.getValue(f.kind), targets[f] ?: return@mapNotNull null)
            if (from == to) null else Change(f, from, to)
        }
    }

    /**
     * Saved fields the band isn't reporting: not read yet after connecting, or the link dropped. Only
     * reported fields are ever saved, so with any of these left the saved values can't all be put back.
     */
    public fun unread(saved: Map<SensorField, Int>, current: Map<SettingKind, ByteArray>): Set<SensorField> =
        saved.keys - snapshot(current).keys

    /** The settings to write for [changes], each patched into the bytes the band sent. */
    public fun writes(changes: List<Change>, current: Map<SettingKind, ByteArray>): Map<SettingKind, ByteArray> =
        changes.groupBy { it.field.kind }.mapNotNull { (kind, list) ->
            val raw = current[kind] ?: return@mapNotNull null
            kind to list.fold(raw) { bytes, change -> change.field.write(bytes, change.to) }
        }.toMap()
}
