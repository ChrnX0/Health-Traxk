package club.touchtech.openmemeband.features

import android.app.AlarmManager
import android.content.Context
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.BedtimeReminder
import club.touchtech.openmemeband.health.EveningsStore
import club.touchtech.openmemeband.protocol.activity.DayAhead
import club.touchtech.openmemeband.protocol.activity.Evenings
import club.touchtech.openmemeband.protocol.features.AlarmRepeat
import club.touchtech.openmemeband.protocol.features.Alarms
import club.touchtech.openmemeband.protocol.features.HolidayYear
import java.time.ZonedDateTime
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

/**
 * Looks at which alarm comes next, on the phone and on the band, and writes it down: the only way to tell later whether an alarm ended a night.
 * It looks when either changes and every hour while the app runs. It reads and writes nothing on the band.
 */
internal class EveningWatch(
    private val context: Context, private val scope: CoroutineScope, private val alarms: BandAlarms, private val holidays: StateFlow<List<HolidayYear>>,
) {
    fun start() {
        scope.launch(Dispatchers.IO) {
            val hourly = flow { while (true) { emit(Unit); delay(1.hours) } }
            // Where Android won't say when the alarm changes, the hourly look is what is left.
            val changes = context.nextPhoneAlarmChanges().catch { LogBook.w("Alarm changes aren't heard", it) }
            merge(changes, alarms.last.map {}, holidays.map {}, hourly).collect {
                runCatching { look(ZonedDateTime.now()) }.onFailure { LogBook.w("The evening's alarms weren't written down", it) }
            }
        }
    }

    private fun look(now: ZonedDateTime) {
        val at = now.toEpochSecond()
        EveningsStore.look(context, Evenings.Alarm(at, phone(), band(now)))
        EveningsStore.reminder(context, BedtimeReminder.enabled(context) && BedtimeReminder.notificationsAvailable(context), at)
    }

    private fun phone(): Long {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return Evenings.UNKNOWN
        // Android tells only the first time that was asked of it: behind another app's there may be an alarm.
        if (manager.nextAlarmClock == null) return Evenings.NONE
        return manager.nextPhoneAlarm()?.div(1000) ?: Evenings.UNKNOWN
    }

    private fun band(now: ZonedDateTime): Long {
        val book = alarms.last.value ?: return Evenings.UNKNOWN
        val held = Alarms.asOf(book.alarms, alarms.readAt, now.toLocalDateTime())
        // One that repeats in a way only the app that set it knows may ring on any day.
        if (held.any { it.enabled && it.repeat == AlarmRepeat.OTHER }) return Evenings.UNKNOWN
        return DayAhead.next(held, now, holidays.value)?.second ?: Evenings.NONE
    }
}
