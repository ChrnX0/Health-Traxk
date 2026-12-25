package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime

/** How an alarm repeats. [OTHER] is a mode we don't know, kept as [BandAlarm.rawRepeat] and sent back unchanged. */
public enum class AlarmRepeat(internal val wire: Int) {
    ONCE(0),
    DAILY(1),

    /** Monday to Friday except for the days off in [HolidayCalendar], and the weekends worked. Only for a band whose list says so. */
    WORKDAYS(2),

    /** The other days: the weekend and the days off in [HolidayCalendar]. */
    DAYS_OFF(3),

    /** Goes out as [CUSTOM] with its five days: a Band 10 keeps the value 4, its name in the protocol, as an alarm that rings once. */
    MON_TO_FRI(5),
    CUSTOM(5),
    OTHER(-1),
    ;

    internal companion object {
        private const val NAMED_MON_TO_FRI = 4

        fun of(wire: Int?, days: Int): AlarmRepeat = when (wire) {
            null, ONCE.wire -> ONCE
            DAILY.wire -> DAILY
            WORKDAYS.wire -> WORKDAYS
            DAYS_OFF.wire -> DAYS_OFF
            NAMED_MON_TO_FRI -> MON_TO_FRI
            CUSTOM.wire -> if (days == Alarms.WEEKDAYS) MON_TO_FRI else CUSTOM
            else -> OTHER
        }
    }
}

/**
 * An alarm on the band. [id] is assigned by the band (null before creation). [days] is a bitmask
 * for [AlarmRepeat.CUSTOM]: bit 0 Monday … bit 6 Sunday.
 */
public data class BandAlarm(
    val id: Int?,
    val hour: Int,
    val minute: Int,
    val repeat: AlarmRepeat,
    val days: Int,
    val enabled: Boolean,
    val smart: Boolean,
    /** The band's repeat value as read; what we send back for [AlarmRepeat.OTHER]. */
    val rawRepeat: Int = repeat.wire,
) : java.io.Serializable { // so an open editor outlives the phone being turned

    /**
     * The days it rings on in a week without days off, bit 0 Monday … bit 6 Sunday: none for one that rings once or
     * repeats in a way we don't know.
     */
    public val dayMask: Int
        get() = when (repeat) {
            AlarmRepeat.DAILY -> Alarms.EVERY_DAY
            AlarmRepeat.MON_TO_FRI, AlarmRepeat.WORKDAYS -> Alarms.WEEKDAYS
            AlarmRepeat.DAYS_OFF -> Alarms.EVERY_DAY xor Alarms.WEEKDAYS
            AlarmRepeat.CUSTOM -> days and Alarms.EVERY_DAY
            AlarmRepeat.ONCE, AlarmRepeat.OTHER -> 0
        }

    /**
     * Whether it rings on [date], for a band that holds [calendar]: any day for one that rings once, and null for one
     * that repeats in a way we don't know. Says nothing about [enabled].
     */
    public fun ringsOn(date: LocalDate, calendar: List<HolidayYear>): Boolean? = when (repeat) {
        AlarmRepeat.ONCE -> true
        AlarmRepeat.WORKDAYS -> HolidayCalendar.isWorkday(date, calendar)
        AlarmRepeat.DAYS_OFF -> !HolidayCalendar.isWorkday(date, calendar)
        AlarmRepeat.DAILY, AlarmRepeat.MON_TO_FRI, AlarmRepeat.CUSTOM -> dayMask and (1 shl (date.dayOfWeek.value - 1)) != 0
        AlarmRepeat.OTHER -> null
    }

    /**
     * Whether it is one that rings once and its time came after [since], and up to [now]. The band switches such an alarm
     * off once it has rung, and doesn't tell the phone. Says nothing about [enabled].
     */
    public fun rangSince(since: LocalDateTime, now: LocalDateTime): Boolean {
        if (repeat != AlarmRepeat.ONCE) return false
        val sameDay = since.toLocalDate().atTime(hour, minute)
        return (if (sameDay > since) sameDay else sameDay.plusDays(1)) <= now
    }

    /** Whether [other] rings when this one does. Its id may differ, and so may the way its days are told. */
    public fun sameAs(other: BandAlarm): Boolean = plain() == other.plain()

    private fun plain() = when (repeat) {
        AlarmRepeat.OTHER -> copy(id = null)
        AlarmRepeat.WORKDAYS, AlarmRepeat.DAYS_OFF -> BandAlarm(null, hour, minute, repeat, 0, enabled, smart)
        else -> BandAlarm(null, hour, minute, AlarmRepeat.CUSTOM, dayMask, enabled, smart)
    }
}

/** Schedule service alarms, type 17, Command field 19. See the spec §3.3. */
public object Alarms {
    public const val MONDAY: Int = 1
    public const val SATURDAY: Int = 1 shl 5
    public const val SUNDAY: Int = 1 shl 6

    /** The days of [AlarmRepeat.MON_TO_FRI]. */
    public const val WEEKDAYS: Int = 0b0011111
    public const val EVERY_DAY: Int = 0b1111111

    /** [alarms], as the band gave them at [readAt], the way it has them [now]: one for once that rang meanwhile is off. */
    public fun asOf(alarms: List<BandAlarm>, readAt: LocalDateTime?, now: LocalDateTime): List<BandAlarm> =
        if (readAt == null) alarms else alarms.map { if (it.enabled && it.rangSince(readAt, now)) it.copy(enabled = false) else it }

    /**
     * Whether one of [alarms], as the band gave them at [readAt], rings no more than [seconds] before or after [now]. One that
     * repeats in a way we don't know may, whatever the day.
     */
    public fun mayRingNear(alarms: List<BandAlarm>, readAt: LocalDateTime?, now: LocalDateTime, seconds: Long, calendar: List<HolidayYear>): Boolean =
        asOf(alarms, readAt, now.minusSeconds(seconds)).any { alarm ->
            alarm.enabled && (-1L..1L).any { days ->
                val date = now.toLocalDate().plusDays(days)
                Duration.between(now, date.atTime(alarm.hour, alarm.minute)).abs().seconds <= seconds && alarm.ringsOn(date, calendar) != false
            }
        }

    /** 17/0 */
    public fun listRequest(): ByteArray = command(SUB_LIST) {}

    /** 17/1: the band answers with the new id; re-read the list afterwards. */
    public fun create(alarm: BandAlarm): ByteArray = command(SUB_CREATE) { message(F_DETAILS, details(alarm)) }

    /** 17/2 */
    public fun edit(alarm: BandAlarm): ByteArray =
        command(SUB_EDIT) { message(F_INFO, info(requireNotNull(alarm.id) { "Editing needs the band's id" }, alarm)) }

    /** 17/5: switches an alarm on or off; carries the whole alarm. */
    public fun setEnabled(alarm: BandAlarm, enabled: Boolean): ByteArray =
        command(SUB_TOGGLE) { message(F_INFO, info(requireNotNull(alarm.id), alarm.copy(enabled = enabled))) }

    /** 17/4 */
    public fun delete(ids: List<Int>): ByteArray =
        command(SUB_DELETE) { message(F_DELETE, ProtoWriter().apply { ids.forEach { uint(1, it) } }) }

    internal fun parseList(schedule: ProtoMessage?): Incoming.AlarmList {
        val list = schedule?.message(F_LIST) ?: return Incoming.AlarmList(emptyList(), 0)
        val alarms = list.messages(1).mapNotNull { info ->
            val d = info.message(2) ?: return@mapNotNull null
            val time = d.message(2)
            val days = d.int(4) ?: 0
            val repeat = AlarmRepeat.of(d.int(3), days)
            BandAlarm(
                id = info.int(1),
                hour = (time?.int(1) ?: 0).coerceIn(0, 23),
                minute = (time?.int(2) ?: 0).coerceIn(0, 59),
                repeat = repeat,
                rawRepeat = if (repeat == AlarmRepeat.OTHER) d.int(3) ?: 0 else repeat.wire,
                days = if (repeat == AlarmRepeat.CUSTOM || repeat == AlarmRepeat.OTHER) days else 0,
                enabled = d.bool(5) ?: false,
                smart = d.int(7) == 1,
            )
        }
        return Incoming.AlarmList(alarms, list.int(2) ?: 0, calendar = list.bool(3) ?: false)
    }

    private fun info(id: Int, alarm: BandAlarm) = ProtoWriter().uint(1, id).message(2, details(alarm))

    private fun details(a: BandAlarm): ProtoWriter {
        val w = ProtoWriter()
            .message(2, ProtoWriter().uint(1, a.hour).uint(2, a.minute))
            .uint(3, if (a.repeat == AlarmRepeat.OTHER) a.rawRepeat else a.repeat.wire)
        when (a.repeat) {
            AlarmRepeat.ONCE, AlarmRepeat.DAILY, AlarmRepeat.WORKDAYS, AlarmRepeat.DAYS_OFF -> Unit
            AlarmRepeat.MON_TO_FRI -> w.uint(4, WEEKDAYS)
            AlarmRepeat.CUSTOM -> w.uint(4, a.days)
            AlarmRepeat.OTHER -> if (a.days != 0) w.uint(4, a.days)
        }
        return w.bool(5, a.enabled).uint(7, if (a.smart) 1 else 2)
    }

    private inline fun command(subtype: Int, body: ProtoWriter.() -> Unit): ByteArray =
        ProtoWriter().uint(1, TYPE).uint(2, subtype).message(F_COMMAND, ProtoWriter().apply(body)).toByteArray()

    internal const val TYPE = 17
    internal const val F_COMMAND = 19
    internal const val SUB_LIST = 0
    internal const val SUB_CREATE = 1
    internal const val SUB_EDIT = 2
    internal const val SUB_DELETE = 4
    public const val SUB_TOGGLE: Int = 5
    private const val F_LIST = 1
    private const val F_DETAILS = 2
    internal const val F_INFO: Int = 3
    private const val F_DELETE = 5
}
