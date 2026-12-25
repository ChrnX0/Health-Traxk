package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoPatch
import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/**
 * Band settings that are read with one subtype and written with another. The app keeps the raw
 * bytes the band sent and changes only the fields the user touched, so settings we don't model
 * survive. See docs/protocol/spec-weather-music-schedule.md §3.4 and §4.2.
 */
public enum class SettingKind(
    internal val type: Int,
    internal val getSubtype: Int,
    internal val setSubtype: Int,
    internal val commandField: Int,
    internal val bodyField: Int,
) {
    HEART_RATE(8, 10, 11, 10, 8),
    SPO2(8, 8, 9, 10, 7),
    STRESS(8, 14, 15, 10, 10),
    STANDING(8, 12, 13, 10, 9),
    RAISE_TO_WAKE(2, 24, 25, 4, 7),
    SLEEP_MODE(17, 8, 9, 19, 9),
    GOAL_ALERT(8, 21, 22, 10, 13),
    OFF_WRIST_LOCK(2, 9, 21, 4, 19),

    // Display and layout: docs/protocol/spec-display-layout.md.
    ALWAYS_ON_DISPLAY(2, 65, 66, 4, 11),
    APP_MENU(2, 29, 30, 4, 10),
    WORKOUT_LIST(2, 39, 40, 4, 14),

    // The screens beside the watch face: docs/protocol/spec-widgets.md.
    WIDGETS(2, 83, 84, 4, 53),

    // Night mode (screen dimming): docs/protocol/spec-band-settings-extra.md §2.
    NIGHT_MODE(2, 10, 11, 4, 23),

    // Vitality score alerts and the goals on the band's screen: docs/protocol/spec-band-settings-extra.md §6 and §7.
    VITALITY(8, 35, 36, 10, 14),
    GOALS_SHOWN(8, 42, 43, 10, 38),

    // A bare bool in the notification service, not a message: see [DeviceSettings.request] and [DeviceSettings.write].
    SCREEN_ON_NOTIFICATIONS(7, 6, 7, 9, 7),

    // One of the band's studies, told and written in messages that don't match: docs/protocol/spec-night-recording.md §3.
    NIGHT_RECORDING(8, 78, 76, 10, 62),

    // The light and the movement of each minute, which the band leaves out of its minute files: docs/protocol/spec-light-movement.md.
    LIGHT_AND_MOVEMENT(8, 61, 62, 10, 58),

    // The question that the band asks by itself about the sleep diary: docs/protocol/spec-band-settings-extra.md §12.
    SLEEP_DIARY_REMINDER(8, 63, 69, 10, 59),
    ;

    public companion object {
        /** The setting a read reply (or its "unsupported" answer) belongs to. */
        public fun forGet(type: Int, subtype: Int): SettingKind? = entries.firstOrNull { it.type == type && it.getSubtype == subtype }

        /** The setting a write acknowledgement belongs to. */
        public fun forSet(type: Int, subtype: Int): SettingKind? = entries.firstOrNull { it.type == type && it.setSubtype == subtype }
    }
}

public object DeviceSettings {
    /** Asks the band for the current value; it answers with the same type/subtype. */
    public fun request(kind: SettingKind): ByteArray {
        val command = ProtoWriter().uint(1, kind.type).uint(2, kind.getSubtype)
        // 7/6 is asked with an empty Notification (spec-notifications-calls-find.md §1.8).
        if (kind == SettingKind.SCREEN_ON_NOTIFICATIONS) command.message(kind.commandField, ProtoWriter())
        return command.toByteArray()
    }

    /** Writes the whole setting back (as read, with the user's changes patched in). */
    public fun write(kind: SettingKind, raw: ByteArray): ByteArray = ProtoWriter()
        .uint(1, kind.type)
        .uint(2, kind.setSubtype)
        .message(
            kind.commandField,
            when (kind) {
                SettingKind.SCREEN_ON_NOTIFICATIONS -> ProtoWriter().bool(kind.bodyField, ScreenOnSettings.read(raw).enabled)
                SettingKind.WIDGETS -> ProtoWriter().message(kind.bodyField, WidgetList.numbers(raw))
                SettingKind.NIGHT_RECORDING -> NightRecordingSettings.read(raw).toBand(System.currentTimeMillis() / 1000)
                else -> ProtoWriter().bytes(kind.bodyField, raw)
            },
        )
        .toByteArray()

    /** 2/6: the band's display language, as a lowercase locale such as `en_us`. */
    public fun language(code: String): ByteArray = ProtoWriter()
        .uint(1, 2)
        .uint(2, 6)
        .message(4, ProtoWriter().message(20, ProtoWriter().string(1, code)))
        .toByteArray()

    /**
     * 8/0: the user's profile and goals (Health.1 UserInfo). Write-only; the band has no read for it. It drops the whole profile
     * when a number doesn't fit in its field, so one too large goes as the largest that fits.
     */
    public fun userInfo(profile: UserProfile): ByteArray {
        val info = ProtoWriter()
            .uint(1, profile.heightCm.coerceIn(0, U16))
            .float(2, profile.weightKg)
            .uint(3, profile.birthday.year * 10_000 + profile.birthday.monthValue * 100 + profile.birthday.dayOfMonth)
            .uint(4, profile.sex.coerceIn(0, U8))
            .uint(5, profile.maxHeartRate.coerceIn(0, U16))
            .uint(6, profile.goalCalories.coerceIn(0, U16))
            .uint(7, profile.goalSteps.coerceIn(0, U16))
            .uint(9, profile.goalStandingHours.coerceIn(0, U8))
            .uint(11, profile.goalMovingMinutes.coerceIn(0, U16))
        return ProtoWriter().uint(1, 8).uint(2, 0).message(10, ProtoWriter().message(1, info)).toByteArray()
    }

    /**
     * 2/0 with System.1 = 1: erase and unpair a connected band. The band erases everything,
     * including its pairing.
     * See docs/protocol/spec-band-settings-extra.md §4.
     */
    public fun eraseAndUnpair(): ByteArray = ProtoWriter()
        .uint(1, 2)
        .uint(2, 0)
        .message(4, ProtoWriter().uint(1, RESET_ERASE_ALL))
        .toByteArray()

    private const val RESET_ERASE_ALL = 1
    private const val U8 = 0xFF
    private const val U16 = 0xFFFF

    internal fun parse(kind: SettingKind, cmd: ProtoMessage): ByteArray? {
        val group = cmd.message(kind.commandField) ?: return null
        // The value is a bare bool; keep it as a small message like the others. A false may be left out.
        if (kind == SettingKind.SCREEN_ON_NOTIFICATIONS) return ScreenOnSettings(group.bool(kind.bodyField) ?: false).applyTo(ByteArray(0))
        val body = group.bytes(kind.bodyField) ?: return null
        if (kind == SettingKind.NIGHT_RECORDING) return NightRecordingSettings.fromBand(ProtoMessage.parse(body)).applyTo(ByteArray(0))
        // The lock reply can carry the PIN (field 2). It is dropped here, so that it never reaches memory dumps or logs.
        if (kind == SettingKind.OFF_WRIST_LOCK) {
            val lock = ProtoMessage.parse(body)
            return ProtoWriter().uint(1, lock.int(1) ?: 0).apply { if (lock.bool(3) == true) bool(3, true) }.toByteArray()
        }
        return body
    }
}

/**
 * Profile and goals sent with 8/0. [sex] 1 male, 2 female. [maxHeartRate] defaults to 220 − age.
 */
public data class UserProfile(
    val heightCm: Int,
    val weightKg: Float,
    val birthday: java.time.LocalDate,
    val sex: Int,
    val goalSteps: Int = 8_000,
    val goalCalories: Int = 350,
    val goalStandingHours: Int = 12,
    val goalMovingMinutes: Int = 30,
    val maxHeartRateOverride: Int? = null,
) {
    val maxHeartRate: Int
        get() = maxHeartRateOverride ?: (220 - java.time.Period.between(birthday, java.time.LocalDate.now()).years).coerceIn(100, 220)
}

/** Health.13: vibrate when a daily goal is reached. */
public data class GoalAlertSettings(val enabled: Boolean) {
    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw).bool(1, enabled).toByteArray()

    public companion object {
        public fun read(raw: ByteArray): GoalAlertSettings = GoalAlertSettings(ProtoMessage.parse(raw).bool(1) ?: false)
    }
}

/** Notification.7: turn the band's screen on when a notification arrives. The raw bytes are our own `{1: on}`, not the band's. */
public data class ScreenOnSettings(val enabled: Boolean) {
    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw).bool(1, enabled).toByteArray()

    public companion object {
        public fun read(raw: ByteArray): ScreenOnSettings = ScreenOnSettings(ProtoMessage.parse(raw).bool(1) ?: false)
    }
}

/**
 * Whether the band records the night for the study of apnea. The raw bytes are our own `{1: on}`, not the band's.
 * See docs/protocol/spec-night-recording.md §3.
 */
public data class NightRecordingSettings(val enabled: Boolean) {
    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw).bool(1, enabled).toByteArray()

    /** 8/76 takes a study only whole: its number, which is ours to choose, its type, on or off, and [now], Unix seconds. */
    internal fun toBand(now: Long): ProtoWriter = ProtoWriter()
        .message(F_SET, ProtoWriter().uint(1, STUDY).uint(2, TYPE_APNEA).bool(3, enabled).uint(4, now))

    public companion object {
        private const val F_SET = 60
        private const val STUDY = 1

        /** The band knows the study by this number in its settings, and by another in the names of the files. */
        private const val TYPE_APNEA = 8

        public fun read(raw: ByteArray): NightRecordingSettings = NightRecordingSettings(ProtoMessage.parse(raw).bool(1) ?: false)

        /** What 8/78 says of the band's studies: `{1: type, 2: on}` each. */
        internal fun fromBand(studies: ProtoMessage) =
            NightRecordingSettings(studies.messages(1).any { it.int(1) == TYPE_APNEA && it.bool(2) == true })
    }
}

/**
 * Health.58: whether the band writes the light and the movement of each minute in its minute files. Off, it writes 0 for both.
 * See docs/protocol/spec-light-movement.md.
 */
public data class LightMovementSettings(val enabled: Boolean) {
    /** The band takes the message only with both fields. What the number in the second is for isn't known: it goes back as it came. */
    public fun applyTo(raw: ByteArray): ByteArray =
        ProtoPatch(raw).bool(1, enabled).uint(2, ProtoMessage.parse(raw).int(2) ?: 0).toByteArray()

    public companion object {
        public fun read(raw: ByteArray): LightMovementSettings = LightMovementSettings(ProtoMessage.parse(raw).bool(1) ?: false)
    }
}

/**
 * Health.59: the question whether to fill in the sleep diary, which the band asks by itself every day at each of the [times].
 * Off, it keeps the ones it had and goes on telling them. See docs/protocol/spec-band-settings-extra.md §12.
 */
public data class SleepDiaryReminder(val enabled: Boolean, val times: List<DayTime>) {
    /**
     * The band takes new times only together with an "on", so an "off" sends back the ones in [raw]. An "on" without any would leave it
     * asking at the old ones, and one with more than [MOST] would have it count times it has no room for: neither ever goes out.
     */
    public fun applyTo(raw: ByteArray): ByteArray {
        val sent = times.inOrder().take(MOST)
        val on = enabled && sent.isNotEmpty()
        val patch = ProtoPatch(raw).bool(F_ON, on)
        if (on) {
            patch.remove(F_TIME)
            sent.forEach { patch.add(F_TIME, ProtoWriter().uint(1, it.hour).uint(2, it.minute).toByteArray()) }
        }
        return patch.toByteArray()
    }

    /**
     * With [into] in the place of [out], or added when there is no [out], or with [out] taken away when there is no [into]. The last one
     * stays, for it's the switch that stops the question, and so does a list that has no room for one more.
     */
    public fun replacing(out: DayTime?, into: DayTime?): SleepDiaryReminder {
        val left = (times.filterNot { it == out } + listOfNotNull(into)).inOrder()
        return if (left.isEmpty() || left.size > maxOf(times.size, MOST)) this else copy(times = left)
    }

    public companion object {
        /** As many times as the band has room for. */
        public const val MOST: Int = 12
        private const val F_ON = 1
        private const val F_TIME = 2
        private const val AFTER_WAKING_UP = 30
        private const val DAY = 24 * 60

        /**
         * The time to begin with: half an hour after the user mostly gets up, at the minute [wakingUp] of the day, by when they are up and
         * still remember the night. On the nearest five minutes, and at eight when that isn't known.
         */
        public fun firstTime(wakingUp: Int?): DayTime {
            if (wakingUp == null) return DayTime(8, 0)
            val minute = (wakingUp + AFTER_WAKING_UP + 2) / 5 * 5 % DAY
            return DayTime(minute / 60, minute % 60)
        }

        /** The times come in the order of the day, whatever the band's. */
        public fun read(raw: ByteArray): SleepDiaryReminder {
            val m = ProtoMessage.parse(raw)
            return SleepDiaryReminder(m.bool(F_ON) ?: false, m.messages(F_TIME).map { DayTime.of(it, DayTime(0, 0)) }.inOrder())
        }

        private fun List<DayTime>.inOrder() = distinct().sortedWith(compareBy({ it.hour }, { it.minute }))
    }
}

/**
 * Health.14: vitality score alerts. [sevenDay] when the 7-day score reaches a milestone,
 * [daily] when the day's points reach their maximum.
 */
public data class VitalitySettings(val sevenDay: Boolean, val daily: Boolean) {
    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw).bool(1, sevenDay).bool(2, daily).toByteArray()

    public companion object {
        public fun read(raw: ByteArray): VitalitySettings {
            val m = ProtoMessage.parse(raw)
            return VitalitySettings(sevenDay = m.bool(1) ?: false, daily = m.bool(2) ?: false)
        }
    }
}

/**
 * Health.38: the goals on the band's activity screen. [current] and [supported] are goal ids.
 * Only one place is known to be a choice: [MOVING] or [STANDING]. The other goals, their order and
 * the supported list are written back as the band sent them.
 */
public data class GoalsShown(val current: List<Int>, val supported: List<Int>) {
    /** The goal in the place the user can choose, or null when the band shows neither (or both). */
    val chosen: Int? get() = current.filter { it in CHOICES }.singleOrNull()

    /** Whether the band offers the choice at all. */
    val canChoose: Boolean get() = chosen != null && supported.containsAll(CHOICES)

    /** [raw] with the chosen place set to [goal]; unchanged when there is nothing to choose. */
    public fun choose(goal: Int, raw: ByteArray): ByteArray {
        if (!canChoose || goal !in CHOICES) return raw
        val goals = RawFields.repeated(raw, F_CURRENT).map { bytes ->
            if (ProtoMessage.parse(bytes).int(1) == chosen) ProtoPatch(bytes).uint(1, goal).toByteArray() else bytes
        }
        return RawFields.replaceRepeated(raw, F_CURRENT, goals)
    }

    public companion object {
        public const val MOVING: Int = 3
        public const val STANDING: Int = 4
        private val CHOICES = listOf(MOVING, STANDING)
        private const val F_CURRENT = 1

        public fun read(raw: ByteArray): GoalsShown {
            val m = ProtoMessage.parse(raw)
            return GoalsShown(current = m.messages(F_CURRENT).mapNotNull { it.int(1) }, supported = m.messages(2).mapNotNull { it.int(1) })
        }
    }
}

/**
 * System.19: the band asks for its PIN once it has left the wrist. [state] 1 off, 2 on, 3 on and required (for payments). [locked]: it is asking
 * for the PIN now.
 *
 * On a Band 10 this isn't a switch: it is on exactly while there is a PIN, so there the phone writes with [BandPin].
 */
public data class OffWristLock(val state: Int, val locked: Boolean = false) {
    val enabled: Boolean get() = state >= ON
    val required: Boolean get() = state == REQUIRED

    /**
     * A fresh message with only the state (never echo a PIN back), for the other models. A Band 10 deletes the PIN when told that it is off, and
     * turns down the rest for want of a PIN.
     */
    public fun withEnabled(on: Boolean): ByteArray =
        ProtoWriter().uint(1, if (!on) OFF else if (required) REQUIRED else ON).toByteArray()

    public companion object {
        internal const val OFF = 1
        internal const val ON = 2
        private const val REQUIRED = 3

        public fun read(raw: ByteArray): OffWristLock {
            val m = ProtoMessage.parse(raw)
            return OffWristLock(m.int(1) ?: OFF, locked = m.bool(3) ?: false)
        }
    }
}

/** Hour and minute of a daily schedule. */
public data class DayTime(val hour: Int, val minute: Int) {
    override fun toString(): String = "%02d:%02d".format(hour, minute)

    internal companion object {
        fun of(m: ProtoMessage?, default: DayTime): DayTime =
            if (m == null) default else DayTime((m.int(1) ?: 0).coerceIn(0, 23), (m.int(2) ?: 0).coerceIn(0, 59))
    }
}

private fun ProtoPatch.time(field: Int, t: DayTime) = message(field) { uint(1, t.hour).uint(2, t.minute) }

/** Health.8. [intervalMinutes] 0 is "smart". */
public data class HeartRateSettings(
    val enabled: Boolean,
    val intervalMinutes: Int,
    val highAlert: Boolean,
    val highThreshold: Int,
    val lowAlert: Boolean,
    val lowThreshold: Int,
) {
    /**
     * The high or the low alert is on and can't ring. They need the heart measured at least every [ALERTS_EVERY] minutes: so says a
     * Band 10's program (firmware 3.2.7), and Mi Fitness hides them otherwise.
     */
    public val alertsStopped: Boolean get() = (highAlert || lowAlert) && (!enabled || intervalMinutes > ALERTS_EVERY)

    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw)
        .bool(1, !enabled)
        .uint(2, intervalMinutes)
        .bool(3, highAlert)
        .uint(4, highThreshold)
        .message(8) { bool(1, lowAlert).uint(2, lowThreshold) }
        .toByteArray()

    public companion object {
        public val INTERVALS: List<Int> = listOf(0, 1, 10, 30)

        /** The most minutes between two measurements that the high and low alerts can do with. */
        public const val ALERTS_EVERY: Int = 10

        /**
         * Steps of 10 only. A Band 10 (firmware 3.2.7) doesn't take 105, 115, 125, 135 or 145 and keeps its old limit;
         * Mi Fitness offers these same six.
         */
        public val HIGH_THRESHOLDS: List<Int> = (100..150 step 10).toList()
        public val LOW_THRESHOLDS: List<Int> = listOf(40, 45, 50)

        public fun read(raw: ByteArray): HeartRateSettings {
            val m = ProtoMessage.parse(raw)
            val low = m.message(8)
            return HeartRateSettings(
                enabled = m.bool(1) != true,
                intervalMinutes = m.int(2) ?: 0,
                highAlert = m.bool(3) ?: false,
                highThreshold = m.int(4) ?: 120,
                lowAlert = low?.bool(1) ?: false,
                lowThreshold = low?.int(2) ?: 40,
            )
        }
    }
}

/**
 * The workout high-heart-rate alert, Health.8 field 6 {1 on, 2 bpm}. It's separate from the
 * resting alert (fields 3 and 4). A band that has it always sends field 6; [read] returns null
 * when it's missing, and the switch is hidden then (spec-band-settings-extra.md §1).
 */
public data class WorkoutHeartRateAlert(val enabled: Boolean, val threshold: Int) {
    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw).message(FIELD) { bool(1, enabled).uint(2, threshold) }.toByteArray()

    public companion object {
        private const val FIELD = 6

        /** 160 to 200 bpm. */
        public val THRESHOLDS: List<Int> = (160..200 step 5).toList()

        public fun read(raw: ByteArray): WorkoutHeartRateAlert? {
            val m = ProtoMessage.parse(raw).message(FIELD) ?: return null
            return WorkoutHeartRateAlert(enabled = m.bool(1) ?: false, threshold = m.int(2)?.takeIf { it > 0 } ?: THRESHOLDS.first())
        }
    }
}

/**
 * Sleep tracking, which lives inside the heart-rate settings (Health.8): 5 {1 advanced sleep
 * monitoring}, 9 sleep breathing quality and 11 sleep respiratory rate (0 = not offered, 1 on,
 * 2 off). A null value means this band doesn't offer that switch; [applyTo] leaves it alone.
 */
public data class SleepTrackingSettings(val advanced: Boolean?, val breathingQuality: Boolean?, val respiratoryRate: Boolean?) {
    val anyOffered: Boolean get() = advanced != null || breathingQuality != null || respiratoryRate != null

    public fun applyTo(raw: ByteArray): ByteArray {
        val patch = ProtoPatch(raw)
        advanced?.let { on -> patch.message(5) { bool(1, on) } }
        breathingQuality?.let { patch.uint(9, if (it) 1 else 2) }
        respiratoryRate?.let { patch.uint(11, if (it) 1 else 2) }
        return patch.toByteArray()
    }

    public companion object {
        public fun read(raw: ByteArray): SleepTrackingSettings {
            val m = ProtoMessage.parse(raw)
            fun triState(field: Int) = when (m.int(field) ?: 0) {
                0 -> null
                1 -> true
                else -> false
            }
            return SleepTrackingSettings(
                advanced = m.message(5)?.let { it.bool(1) ?: false },
                breathingQuality = triState(9),
                respiratoryRate = triState(11),
            )
        }
    }
}

/**
 * The irregular-rhythm check, Health.8 field 10 (0 = not offered, 1 on, 2 off). [read] returns
 * null when the band doesn't offer it, and the switch is hidden then.
 */
public data class IrregularRhythmSettings(val enabled: Boolean) {
    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw).uint(FIELD, if (enabled) 1 else 2).toByteArray()

    public companion object {
        private const val FIELD = 10

        public fun read(raw: ByteArray): IrregularRhythmSettings? = when (ProtoMessage.parse(raw).int(FIELD) ?: 0) {
            0 -> null
            1 -> IrregularRhythmSettings(true)
            else -> IrregularRhythmSettings(false)
        }
    }
}

/**
 * How often blood oxygen is measured, Health.7 field 3, in minutes (the unit is deduced).
 * [read] returns null when the field is missing or 0: the band has no such choice.
 */
public data class SpO2Frequency(val minutes: Int) {
    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw).uint(FIELD, minutes).toByteArray()

    public companion object {
        private const val FIELD = 3
        public val OPTIONS: List<Int> = listOf(10, 30)

        public fun read(raw: ByteArray): SpO2Frequency? =
            ProtoMessage.parse(raw).int(FIELD)?.takeIf { it > 0 }?.let(::SpO2Frequency)
    }
}

/** Health.7. [mode] 0 off, 1 during sleep, 2 all day. */
public data class SpO2Settings(val mode: Int, val lowAlert: Boolean, val lowThreshold: Int) {
    /** With the alert off the limit stays as the band has it: a Band 10 says 0 then, and another number would count as a change to the alert. */
    public fun applyTo(raw: ByteArray): ByteArray {
        val limit = if (lowAlert) lowThreshold else ProtoMessage.parse(raw).message(4)?.int(2) ?: 0
        return ProtoPatch(raw)
            .uint(2, mode)
            .message(4) { bool(1, lowAlert).uint(2, limit) }
            .toByteArray()
    }

    public companion object {
        public val LOW_THRESHOLDS: List<Int> = listOf(80, 85, 90)

        /**
         * The modes that the band which sent [raw] has. Without a choice of frequency (field 3) it is all day or never: a Band 10
         * keeps "during sleep" as off. With one, field 1 says whether it can be all day (spec-band-settings-extra.md §9).
         */
        public fun modes(raw: ByteArray): List<Int> = when {
            SpO2Frequency.read(raw) == null -> listOf(0, 2)
            ProtoMessage.parse(raw).bool(1) == false -> listOf(0, 1)
            else -> listOf(0, 1, 2)
        }

        /** Whether [raw] turns the low alert on without saying at what limit. */
        public fun alertWithoutLimit(raw: ByteArray): Boolean =
            ProtoMessage.parse(raw).message(4)?.let { it.bool(1) == true && (it.int(2) ?: 0) == 0 } == true

        public fun read(raw: ByteArray): SpO2Settings {
            val m = ProtoMessage.parse(raw)
            val low = m.message(4)
            return SpO2Settings(mode = m.int(2) ?: 0, lowAlert = low?.bool(1) ?: false, lowThreshold = low?.int(2)?.takeIf { it > 0 } ?: 90)
        }
    }
}

/** Health.10. */
public data class StressSettings(val allDay: Boolean, val relaxReminder: Boolean) {
    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw)
        .bool(1, allDay)
        .message(2) { bool(1, relaxReminder).uintIfNone(2, REMINDS_FROM) }
        .toByteArray()

    public companion object {
        public fun read(raw: ByteArray): StressSettings {
            val m = ProtoMessage.parse(raw)
            return StressSettings(allDay = m.bool(1) ?: false, relaxReminder = m.message(2)?.bool(1) ?: false)
        }

        /** The stress from which a Band 10 reminds to relax. It tells it, and has no use for another. */
        private const val REMINDS_FROM = 80
    }
}

/**
 * The daily pause in the stand-up reminders (lunch, say), Health.9 fields 4 on, 6 start, 7 end.
 * [read] returns null unless the band sent both times: it has no pause then. The pause ends the
 * same day and lasts at least an hour; [withStart] and [withEnd] move the other end to keep that.
 */
public data class StandingPause(val enabled: Boolean, val start: DayTime, val end: DayTime) {
    public fun withStart(t: DayTime): StandingPause {
        val from = t.minutes().coerceAtMost(LAST_MINUTE - MIN_LENGTH)
        return copy(start = dayTime(from), end = dayTime(end.minutes().coerceAtLeast(from + MIN_LENGTH)))
    }

    public fun withEnd(t: DayTime): StandingPause {
        val until = t.minutes().coerceAtLeast(MIN_LENGTH)
        return copy(start = dayTime(start.minutes().coerceAtMost(until - MIN_LENGTH)), end = dayTime(until))
    }

    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw).bool(4, enabled).time(6, start).time(7, end).toByteArray()

    public companion object {
        private const val MIN_LENGTH = 60
        private const val LAST_MINUTE = 23 * 60 + 59

        private fun DayTime.minutes() = hour * 60 + minute
        private fun dayTime(minutes: Int) = DayTime(minutes / 60, minutes % 60)

        public fun read(raw: ByteArray): StandingPause? {
            val m = ProtoMessage.parse(raw)
            val start = m.message(6) ?: return null
            val end = m.message(7) ?: return null
            return StandingPause(m.bool(4) ?: false, DayTime.of(start, DayTime(12, 0)), DayTime.of(end, DayTime(14, 0)))
        }
    }
}

/** Health.9: "time to stand up" reminders between [start] and [end]. */
public data class StandingSettings(val enabled: Boolean, val start: DayTime, val end: DayTime) {
    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw).bool(1, enabled).time(2, start).time(3, end).toByteArray()

    public companion object {
        public fun read(raw: ByteArray): StandingSettings {
            val m = ProtoMessage.parse(raw)
            return StandingSettings(
                enabled = m.bool(1) ?: false,
                start = DayTime.of(m.message(2), DayTime(8, 0)),
                end = DayTime.of(m.message(3), DayTime(22, 0)),
            )
        }
    }
}

/** System.7. [mode] 0 all day, 1 scheduled, 2 off. */
public data class RaiseToWakeSettings(val mode: Int, val start: DayTime, val end: DayTime) {
    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw).uint(1, mode).time(2, start).time(3, end).toByteArray()

    public companion object {
        public fun read(raw: ByteArray): RaiseToWakeSettings {
            val m = ProtoMessage.parse(raw)
            return RaiseToWakeSettings(
                mode = m.int(1) ?: 0,
                start = DayTime.of(m.message(2), DayTime(7, 0)),
                end = DayTime.of(m.message(3), DayTime(23, 0)),
            )
        }
    }
}

/**
 * System.23: night mode, which dims the screen. [mode] 1 off, 2 from sunset to sunrise, 3 on a
 * schedule between [start] and [end]. Read with 2/10, written with 2/11.
 */
public data class NightModeSettings(val mode: Int, val start: DayTime, val end: DayTime) {
    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw).uint(1, mode).time(2, start).time(3, end).toByteArray()

    public companion object {
        public const val OFF: Int = 1
        public const val SUNSET: Int = 2
        public const val SCHEDULED: Int = 3

        public fun read(raw: ByteArray): NightModeSettings {
            val m = ProtoMessage.parse(raw)
            val mode = m.int(1) ?: OFF
            // Defaults when the band sends no times: 19:30–06:30 for sunset, 22:00–07:00 otherwise.
            val sunset = mode == SUNSET
            return NightModeSettings(
                mode = mode,
                start = DayTime.of(m.message(2), if (sunset) DayTime(19, 30) else DayTime(22, 0)),
                end = DayTime.of(m.message(3), if (sunset) DayTime(6, 30) else DayTime(7, 0)),
            )
        }
    }
}

/** Schedule.9: the band goes quiet (no raise to wake, no buzz) between [start] and [end]. */
public data class SleepModeSettings(val enabled: Boolean, val start: DayTime, val end: DayTime) {
    public fun applyTo(raw: ByteArray): ByteArray = ProtoPatch(raw)
        .bool(1, enabled)
        .message(2) {
            time(1, start)
            time(2, end)
            uintIfNone(3, 0)
        }
        .toByteArray()

    public companion object {
        public fun read(raw: ByteArray): SleepModeSettings {
            val m = ProtoMessage.parse(raw)
            val schedule = m.message(2)
            return SleepModeSettings(
                enabled = m.bool(1) ?: false,
                start = DayTime.of(schedule?.message(1), DayTime(23, 0)),
                end = DayTime.of(schedule?.message(2), DayTime(7, 0)),
            )
        }
    }
}
