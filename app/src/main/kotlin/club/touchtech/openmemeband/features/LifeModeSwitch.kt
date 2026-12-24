package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features.SensorProfileSwitch.End
import club.touchtech.openmemeband.health.LifeModeStore
import club.touchtech.openmemeband.health.WellbeingStore
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.protocol.activity.LifeModes
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.protocol.features.SensorProfile
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Turns a [LifeMode] on and off. Goals and silence are the phone's and end on the last day by themselves. Alarms and
 * measuring are the band's: they change only on the user's tap, both ways, and what the band doesn't confirm is said.
 */
internal class LifeModeSwitch(private val context: Context, private val scope: CoroutineScope, private val alarms: BandAlarms, private val sensors: SensorProfileSwitch) {
    enum class Status { IDLE, WORKING, CONFIRMED, NOT_CONFIRMED }

    private val _status = MutableStateFlow(Status.IDLE)
    val status: StateFlow<Status> = _status.asStateFlow()
    private var job: Deferred<Status>? = null

    fun shown() {
        if (_status.value != Status.WORKING) _status.value = Status.IDLE
    }

    fun start(mode: LifeMode, to: LocalDate, silence: Boolean, alarmsOff: Boolean, measure: Boolean) = run {
        val today = LocalDate.now().toEpochDay()
        val held = if (alarmsOff) readAlarms() ?: alarms.book.value?.alarms else emptyList()
        val off = held.orEmpty().filter { it.enabled }.mapNotNull { it.id }
        // Saved before the first write, so a change cut halfway can still be put back.
        val period = LifeModes.Period(UUID.randomUUID().toString(), mode, today, to.toEpochDay(), silence, off, measure, since = LocalDateTime.now())
        LifeModeStore.save(context, period)
        WellbeingStore.save(context, Wellbeing.Pause(pauseId(period), period.from, period.to, context.getString(name(mode))))
        WristClock.schedule(context)
        // Null: the band left before it told which alarms there are to switch off.
        if (!period.owed) return@run if (held == null) false else null
        val on = set(off, enabled = false)
        val measured = if (measure) sensors.apply(profile(mode))?.await() ?: End.NOTHING else End.DONE
        // What the band has as before isn't owed. Without its answer it may have been changed, so it stays.
        owe(period, off - on.orEmpty().toSet(), sensors = measure && measured != End.NOTHING)
        held != null && on?.isEmpty() == true && measured == End.DONE
    }

    /** Ends [period] today on the phone; the band is put back in the same tap when it is in reach. */
    fun end(period: LifeModes.Period, putBack: Boolean) = run {
        val today = LocalDate.now().toEpochDay()
        val ended = LifeModes.end(period, today)
        LifeModeStore.save(context, ended)
        if (ended.to < ended.from) {
            WellbeingStore.deletePause(context, pauseId(period))
        } else {
            WellbeingStore.save(context, Wellbeing.Pause(pauseId(period), ended.from, ended.to, context.getString(name(period.mode))))
        }
        if (putBack && ended.owed) restore(ended) else null
    }

    fun putBack(period: LifeModes.Period) = run { restore(period) }

    /** The user has put things back by hand, or no longer wants them back. */
    fun forget(period: LifeModes.Period) = run {
        LifeModeStore.save(context, period.copy(alarms = emptyList(), sensors = false))
        null
    }

    private suspend fun restore(period: LifeModes.Period): Boolean {
        val held = if (period.alarms.isEmpty()) emptyList() else (readAlarms() ?: alarms.book.value?.alarms).orEmpty()
        val due = period.toSwitchOn(held, LocalDateTime.now())
        val off = set(due, enabled = true) ?: due
        val measured = !period.sensors || sensors.restore()?.await() == End.DONE
        // Only what the band confirmed stops being owed.
        owe(period, off, sensors = !measured)
        return off.isEmpty() && measured
    }

    /** Keeps what the band has to be put back from. The reminder can be given while the band is being asked, so the rest is as saved by now. */
    private fun owe(period: LifeModes.Period, alarms: List<Int>, sensors: Boolean) {
        val now = LifeModeStore.periods(context).firstOrNull { it.id == period.id } ?: period
        LifeModeStore.save(context, now.copy(alarms = alarms, sensors = sensors))
    }

    /** The alarms the band has now: it says nothing when one is changed on the wrist, or goes off after ringing once. Null without an answer. */
    private suspend fun readAlarms(): List<BandAlarm>? {
        val before = alarms.reads.value
        if (!alarms.refresh()) return null
        withTimeoutOrNull(READ_TIMEOUT_MS) { alarms.reads.first { it > before } } ?: return null
        return alarms.book.value?.alarms
    }

    /** Switches [ids] one at a time and reads the list back. Returns those that the band has the other way still, or null when it doesn't tell. */
    private suspend fun set(ids: List<Int>, enabled: Boolean): List<Int>? {
        if (ids.isEmpty()) return emptyList()
        ids.forEach { id ->
            val alarm = alarms.book.value?.alarms?.firstOrNull { it.id == id } ?: return@forEach
            if (alarm.enabled != enabled && alarms.setEnabled(alarm, enabled)) delay(WRITE_SPACING_MS)
        }
        val now = readAlarms() ?: return null
        return ids.filter { id -> now.any { it.id == id && it.enabled != enabled } }
    }

    /** [change] returns whether the band confirmed, or null when it wasn't asked for anything. The status it ended with comes back, or null while another change is on its way. */
    private fun run(change: suspend () -> Boolean?): Deferred<Status>? {
        if (job?.isActive == true) return null
        return scope.async(Dispatchers.IO) {
            _status.value = Status.WORKING
            val ok = runCatching { change() }.onFailure { LogBook.w("Life mode change failed", it) }.getOrDefault(false)
            val end = when (ok) {
                null -> Status.IDLE
                true -> Status.CONFIRMED
                false -> Status.NOT_CONFIRMED
            }
            end.also { _status.value = it }
        }.also { job = it }
    }

    private fun pauseId(period: LifeModes.Period) = "mode-${period.id}"

    companion object {
        private const val WRITE_SPACING_MS = 1_200L
        private const val READ_TIMEOUT_MS = 6_000L

        fun name(mode: LifeMode): Int = when (mode) {
            LifeMode.SICK -> R.string.mode_sick
            LifeMode.TRAVEL -> R.string.mode_travel
            LifeMode.SHIFT -> R.string.mode_shift
        }

        /** Sick: measure the most. Travelling: save the battery. On shifts: the most detail while asleep, at whatever hour. */
        fun profile(mode: LifeMode): SensorProfile = when (mode) {
            LifeMode.SICK -> SensorProfile.TRAINING
            LifeMode.TRAVEL -> SensorProfile.ENDURANCE
            LifeMode.SHIFT -> SensorProfile.SLEEP
        }
    }
}
