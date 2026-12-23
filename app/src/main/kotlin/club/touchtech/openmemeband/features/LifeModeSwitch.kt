package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.diagnostics.LogBook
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Turns a [LifeMode] on and off. Goals and silence are the phone's and end on the last day by themselves. Alarms and
 * measuring are the band's: they change only on the user's tap, both ways, and what the band doesn't confirm is said.
 */
internal class LifeModeSwitch(private val context: Context, private val scope: CoroutineScope, private val alarms: BandAlarms, private val sensors: SensorProfileSwitch) {
    enum class Status { IDLE, WORKING, CONFIRMED, NOT_CONFIRMED }

    private val _status = MutableStateFlow(Status.IDLE)
    val status: StateFlow<Status> = _status.asStateFlow()
    private var job: Job? = null

    fun shown() {
        if (_status.value != Status.WORKING) _status.value = Status.IDLE
    }

    fun start(mode: LifeMode, to: LocalDate, silence: Boolean, alarmsOff: Boolean, measure: Boolean) = run {
        val today = LocalDate.now().toEpochDay()
        val off = if (alarmsOff) (readAlarms() ?: alarms.book.value?.alarms).orEmpty().filter { it.enabled }.mapNotNull { it.id } else emptyList()
        // Saved before the first write, so a change cut halfway can still be put back.
        val period = LifeModes.Period(UUID.randomUUID().toString(), mode, today, to.toEpochDay(), silence, off, measure, since = LocalDateTime.now())
        LifeModeStore.save(context, period)
        WellbeingStore.save(context, Wellbeing.Pause(pauseId(period), period.from, period.to, context.getString(name(mode))))
        WristClock.schedule(context)
        if (!period.owed) return@run null
        val alarmsDone = set(off, enabled = false).size == off.size
        val measured = !measure || measuring { sensors.apply(profile(mode)) }
        alarmsDone && measured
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
        val on = set(due, enabled = true)
        val measured = !period.sensors || measuring { sensors.restore() }
        // Only what the band confirmed stops being owed.
        LifeModeStore.save(context, period.copy(alarms = due - on, sensors = period.sensors && !measured))
        return on.size == due.size && measured
    }

    /** The alarms the band has now: it says nothing when one is changed on the wrist, or goes off after ringing once. Null without an answer. */
    private suspend fun readAlarms(): List<BandAlarm>? {
        val before = alarms.reads.value
        if (!alarms.refresh()) return null
        withTimeoutOrNull(READ_TIMEOUT_MS) { alarms.reads.first { it > before } } ?: return null
        return alarms.book.value?.alarms
    }

    /** Switches [ids] one at a time and reads the list back. Returns those that are as asked, or no longer on the band. */
    private suspend fun set(ids: List<Int>, enabled: Boolean): Set<Int> {
        if (ids.isEmpty()) return emptySet()
        ids.forEach { id ->
            val alarm = alarms.book.value?.alarms?.firstOrNull { it.id == id } ?: return@forEach
            if (alarm.enabled != enabled && alarms.setEnabled(alarm, enabled)) delay(WRITE_SPACING_MS)
        }
        val now = readAlarms() ?: return emptySet()
        return ids.filter { id -> now.firstOrNull { it.id == id }.let { it == null || it.enabled == enabled } }.toSet()
    }

    private suspend fun measuring(change: () -> Unit): Boolean {
        change()
        // The switch says "writing" a moment after it is asked.
        withTimeoutOrNull(1_000) { sensors.status.first { it == SensorProfileSwitch.Status.WRITING } }
        val end = withTimeoutOrNull(SENSORS_TIMEOUT_MS) { sensors.status.first { it != SensorProfileSwitch.Status.WRITING } }
        return end == SensorProfileSwitch.Status.IDLE
    }

    /** [change] returns whether the band confirmed, or null when it wasn't asked for anything. */
    private fun run(change: suspend () -> Boolean?) {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            _status.value = Status.WORKING
            val ok = runCatching { change() }.onFailure { LogBook.w("Life mode change failed", it) }.getOrDefault(false)
            _status.value = when (ok) {
                null -> Status.IDLE
                true -> Status.CONFIRMED
                false -> Status.NOT_CONFIRMED
            }
        }
    }

    private fun pauseId(period: LifeModes.Period) = "mode-${period.id}"

    companion object {
        private const val WRITE_SPACING_MS = 1_200L
        private const val READ_TIMEOUT_MS = 6_000L
        private const val SENSORS_TIMEOUT_MS = 20_000L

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
