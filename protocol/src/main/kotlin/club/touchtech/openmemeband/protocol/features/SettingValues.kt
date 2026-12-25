package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoPatch
import club.touchtech.openmemeband.protocol.wire.WIRE_VARINT
import club.touchtech.openmemeband.protocol.wire.WireField
import club.touchtech.openmemeband.protocol.wire.wireFields

/**
 * What a setting's bytes mean, for telling whether the band kept what the phone sent. The band
 * may order or leave out fields its own way, so the bytes themselves are never compared.
 */
public object SettingValues {
    /** Every value the app knows how to read in [raw]. Throws when the bytes can't be read. */
    public fun read(kind: SettingKind, raw: ByteArray): List<Any?> = when (kind) {
        SettingKind.HEART_RATE -> listOf(
            HeartRateSettings.read(raw).inUse(),
            WorkoutHeartRateAlert.read(raw)?.let { if (it.enabled) it else it.copy(threshold = 0) },
            SleepTrackingSettings.read(raw),
            IrregularRhythmSettings.read(raw),
        )
        SettingKind.SPO2 -> listOf(
            SpO2Settings.read(raw).let { if (it.lowAlert) it else it.copy(lowThreshold = 0) },
            SpO2Frequency.read(raw),
        )
        SettingKind.STRESS -> listOf(StressSettings.read(raw))
        SettingKind.STANDING -> listOf(StandingSettings.read(raw), StandingPause.read(raw))
        SettingKind.RAISE_TO_WAKE -> listOf(RaiseToWakeSettings.read(raw))
        SettingKind.SLEEP_MODE -> listOf(SleepModeSettings.read(raw))
        SettingKind.GOAL_ALERT -> listOf(GoalAlertSettings.read(raw))
        // Being locked now is no part of what was chosen: it comes and goes with the wrist.
        SettingKind.OFF_WRIST_LOCK -> listOf(OffWristLock.read(raw).copy(locked = false))
        SettingKind.ALWAYS_ON_DISPLAY -> listOf(AodSettings.read(raw))
        SettingKind.APP_MENU -> BandMenu.read(raw).items
        SettingKind.WORKOUT_LIST -> WorkoutList.read(raw).items
        SettingKind.WIDGETS -> WidgetList.read(raw).widgets.map { it.id }
        SettingKind.NIGHT_MODE -> listOf(NightModeSettings.read(raw))
        SettingKind.VITALITY -> listOf(VitalitySettings.read(raw))
        SettingKind.GOALS_SHOWN -> listOf(GoalsShown.read(raw))
        SettingKind.SCREEN_ON_NOTIFICATIONS -> listOf(ScreenOnSettings.read(raw))
        SettingKind.NIGHT_RECORDING -> listOf(NightRecordingSettings.read(raw))
        SettingKind.LIGHT_AND_MOVEMENT -> listOf(LightMovementSettings.read(raw))
        SettingKind.SLEEP_DIARY_REMINDER -> listOf(SleepDiaryReminder.read(raw).let { if (it.enabled) it else it.copy(times = emptyList()) })
    }

    /**
     * Without what the band doesn't look at: how often while it isn't measuring, and the limit of an alert that is off. It keeps,
     * or tells, any number there.
     */
    private fun HeartRateSettings.inUse() = copy(
        intervalMinutes = if (enabled) intervalMinutes else 0,
        highThreshold = if (highAlert) highThreshold else 0,
        lowThreshold = if (lowAlert) lowThreshold else 0,
    )

    public fun readable(kind: SettingKind, raw: ByteArray): Boolean = runCatching { read(kind, raw) }.isSuccess

    /** Whether [a] and [b] say the same thing. Bytes that can't be read never match. */
    public fun same(kind: SettingKind, a: ByteArray, b: ByteArray): Boolean =
        runCatching { read(kind, a) == read(kind, b) }.getOrDefault(false)

    /** The fields in which [a] and [b] don't say the same. */
    public fun changed(a: ByteArray, b: ByteArray): Set<Int> {
        val old = wireFields(a).groupBy { it.number }
        val new = wireFields(b).groupBy { it.number }
        return (old.keys + new.keys).filterTo(mutableSetOf()) { said(old[it]) != said(new[it]) }
    }

    /**
     * [asked] is [shown] with a change in it: this is the same change made to [now], what the band has by then. Only the
     * [touched] fields go in, so that what was chosen on the wrist meanwhile stays. One that was touched and put back
     * is touched all the same.
     */
    public fun rebase(shown: ByteArray, asked: ByteArray, now: ByteArray, touched: Set<Int> = changed(shown, asked)): ByteArray {
        if (shown.contentEquals(now)) return asked
        val new = wireFields(asked).groupBy { it.number }
        return ProtoPatch(now).apply { touched.forEach { replace(it, new[it].orEmpty()) } }.toByteArray()
    }

    /** What the occurrences of a field say, however they are written. One that is left out says the same as a zero: null. */
    private fun said(all: List<WireField>?): Any? = all.orEmpty().map(::said).takeUnless { it.isEmpty() || it == listOf(0L) || it == listOf(emptyMap<Int, Any>()) }

    private fun said(field: WireField): Any {
        if (field.wire == WIRE_VARINT) return field.varint
        val inside = runCatching { wireFields(field.value()) }.getOrNull() ?: return field.value().toList()
        return inside.groupBy { it.number }.mapNotNull { (number, all) -> said(all)?.let { number to it } }.toMap()
    }
}
