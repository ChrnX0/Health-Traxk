package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features.SensorProfileSwitch.End
import club.touchtech.openmemeband.health.LifeModeStore
import club.touchtech.openmemeband.health.SensorProfileStore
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
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Turns a [LifeMode] on and off. Goals and silence are the phone's and end on the last day by themselves. Alarms and
 * measuring are the band's: they change only on the user's tap, both ways, and what the band doesn't confirm is said.
 */
internal class LifeModeSwitch(
    private val context: Context,
    private val scope: CoroutineScope,
    private val alarms: BandAlarms,
    private val sensors: SensorProfileSwitch,
    /** The band that is connected now, once it has told its name. [band] is the last one that has. */
    private val here: () -> String? = { null },
    private val band: () -> String?,
) {
    enum class Status {
        IDLE,
        WORKING,
        CONFIRMED,

        /** All that could be put back was, and an alarm that the mode had switched off is no longer there as it was. */
        ALARMS_CHANGED,
        NOT_CONFIRMED,
        ;

        /** What the user has to know wherever they are, or null. */
        val problem: Int? get() = when (this) {
            NOT_CONFIRMED -> R.string.mode_not_confirmed
            ALARMS_CHANGED -> R.string.mode_alarms_changed
            IDLE, WORKING, CONFIRMED -> null
        }
    }

    private val _status = MutableStateFlow(Status.IDLE)
    val status: StateFlow<Status> = _status.asStateFlow()
    private var job: Deferred<Status>? = null

    init {
        // An alarm that the user changes while a mode has it off is still to be switched on again, with whatever number the band gives it.
        scope.launch(Dispatchers.IO) {
            alarms.edits.collect { edit -> runCatching { follow(edit) }.onFailure { LogBook.w("Changed alarm not noted in the life mode", it) } }
        }
        scope.launch(Dispatchers.IO) {
            merge(alarms.reads, SensorProfileStore.changes).collect {
                runCatching { settle() }.onFailure { LogBook.w("Not noted what was put back by hand in the life mode", it) }
            }
        }
    }

    /**
     * What is put back by hand, in the app or on the wrist, is no longer owed: the app has nothing to say of it, and the end of the mode
     * mustn't undo what the person chose after that.
     */
    private fun settle() {
        val here = here()
        val held = alarms.confirmed?.alarms
        val now = LocalDateTime.now()
        fun settled(p: LifeModes.Period): LifeModes.Period {
            val changed = p.band
            // A mode is kept before what it changes has changed. One from before its band was noted says nothing of whose alarms it means.
            if (_status.value == Status.WORKING || changed == null) return p
            val known = if (held != null && changed == here) p.told(held, now) else p
            return known.copy(sensors = p.sensors && SensorProfileStore.read(context, changed) != null)
        }
        // Written only if something changes: with the app open the list comes every minute.
        LifeModeStore.periods(context).filter { it.touched && settled(it) != it }.forEach { p -> LifeModeStore.update(context, p.id, ::settled) }
    }

    /** Asks the band for its alarms, before something is said of them: it doesn't tell when one is changed on the wrist. */
    suspend fun look() {
        readAlarms()
        settle()
    }

    private fun follow(edit: AlarmEdit) {
        val to = LifeModes.Was(edit.to.copy(id = null), LocalDateTime.now())
        LifeModeStore.periods(context).filter { it.alarms.isNotEmpty() && changedThisBand(it) }
            .forEach { p -> LifeModeStore.update(context, p.id) { it.changed(edit.held, edit.from, to) } }
    }

    private fun changedThisBand(period: LifeModes.Period) = period.band == null || period.band == band()

    fun shown() {
        if (_status.value != Status.WORKING) _status.value = Status.IDLE
    }

    /** The band changes now, whatever day life did: [from] can be some days ago. */
    fun start(mode: LifeMode, to: LocalDate, silence: Boolean, alarmsOff: Boolean, measure: Boolean, from: LocalDate = LocalDate.now()) = run {
        val now = LocalDateTime.now()
        val held = if (alarmsOff) readAlarms() ?: alarms.book.value?.alarms else emptyList()
        val off = held.orEmpty().filter { it.enabled }.mapNotNull { alarm -> alarm.id?.let { LifeModes.Off(it, listOf(LifeModes.Was(alarm.copy(id = null), now))) } }
        // Saved before the first write, so a change cut halfway can still be put back.
        val period = LifeModes.Period(newId(), mode, from.toEpochDay(), to.toEpochDay(), silence, off, measure, since = now, band = band())
        LifeModeStore.save(context, period)
        pauseGoals(period)
        WristClock.schedule(context)
        // Null: the band left before it told which alarms there are to switch off.
        if (!period.owed) return@run if (held == null) Status.NOT_CONFIRMED else Status.IDLE
        val on = set(off.map { it.id }, enabled = false)
        val measured = if (measure) sensors.apply(profile(mode))?.await() ?: End.NOTHING else End.ALREADY
        // What the band has as before isn't owed. Without its answer it may have been changed, so it stays.
        owe(period, off.map { it.id } - on.orEmpty().toSet(), sensors = measured == End.DONE || measured == End.PARTLY)
        val measures = measured == End.DONE || measured == End.ALREADY
        if (held != null && on?.isEmpty() == true && measures) Status.CONFIRMED else Status.NOT_CONFIRMED
    }

    /** Ends [period] today on the phone; the band is put back in the same tap when it is in reach. */
    fun end(period: LifeModes.Period, putBack: Boolean) = run {
        val today = LocalDate.now().toEpochDay()
        val ended = LifeModes.end(period, today)
        LifeModeStore.update(context, period.id) { LifeModes.end(it, today) }
        if (ended.to < ended.from) WellbeingStore.deletePause(context, pauseId(period)) else pauseGoals(ended)
        if (putBack && ended.touched) restore(ended) else Status.IDLE
    }

    /** Marks days that went by. It is all on the phone, so it's done once this returns. */
    fun mark(mode: LifeMode, from: LocalDate, to: LocalDate) {
        val period = LifeModes.Period(newId(), mode, from.toEpochDay(), to.toEpochDay())
        LifeModeStore.save(context, period)
        pauseGoals(period)
    }

    /** Gives [period] other days, and leaves alone what it changed on the band. */
    fun move(period: LifeModes.Period, from: LocalDate, to: LocalDate) {
        val moved = period.copy(from = from.toEpochDay(), to = to.toEpochDay())
        // The reminder is for the last day: one that comes later has its own.
        LifeModeStore.update(context, period.id) { it.copy(from = moved.from, to = moved.to, reminded = it.reminded && moved.to <= it.to) }
        pauseGoals(moved)
        WristClock.schedule(context)
    }

    /** Takes the mark of a [period] that is over off its days: they are ordinary ones again, and their goals count. */
    fun unmark(period: LifeModes.Period) {
        LifeModeStore.delete(context, period.id)
        WellbeingStore.deletePause(context, pauseId(period))
    }

    fun putBack(period: LifeModes.Period) = run { restore(period) }

    /** The user has put things back by hand, or no longer wants them back. */
    fun forget(period: LifeModes.Period) = run {
        LifeModeStore.update(context, period.id) { it.copy(alarms = emptyList(), sensors = false) }
        Status.IDLE
    }

    private suspend fun restore(period: LifeModes.Period): Status {
        // As kept by now: since the page was drawn an alarm may have been changed, or the measuring put back.
        fun kept() = LifeModeStore.periods(context).firstOrNull { it.id == period.id } ?: period
        // Before the band is checked: one that has just connected goes by the name of the one before until it tells its own.
        if (kept().sensors) sensors.awaitReadings()
        val held = if (period.alarms.isEmpty()) emptyList() else readAlarms() ?: alarms.book.value?.alarms
        // Another band has alarms and measuring of its own, which this mode never changed.
        if (!changedThisBand(period)) return Status.NOT_CONFIRMED
        val kept = kept()
        val back = held?.let { kept.back(it, LocalDateTime.now()) }
        val off = set(back?.on?.values.orEmpty().mapNotNull { it.id }, enabled = true)
        val owed = back?.on?.filterValues { off == null || it.id in off }?.keys ?: kept.alarms
        val measured = !kept.sensors || sensors.restore()?.await() == End.DONE
        // Only what the band confirmed stops being owed.
        owe(period, owed.map { it.id }, sensors = !measured)
        return when {
            owed.isNotEmpty() || !measured -> Status.NOT_CONFIRMED
            back != null && back.gone > 0 -> Status.ALARMS_CHANGED
            else -> Status.CONFIRMED
        }
    }

    /** Keeps what the band has to be put back from: of the alarms, those that had the number in [alarms] when the mode began. */
    private fun owe(period: LifeModes.Period, alarms: List<Int>, sensors: Boolean) =
        LifeModeStore.update(context, period.id) { now -> now.copy(alarms = now.alarms.filter { it.id in alarms }, sensors = sensors) }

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

    /** [change] returns how it ended: IDLE when the band wasn't asked for anything. That comes back, or null while another change is on its way. */
    private fun run(change: suspend () -> Status): Deferred<Status>? {
        if (job?.isActive == true) return null
        return scope.async(Dispatchers.IO) {
            _status.value = Status.WORKING
            runCatching { change() }.onFailure { LogBook.w("Life mode change failed", it) }.getOrDefault(Status.NOT_CONFIRMED).also { _status.value = it }
        }.also { job = it }
    }

    /** On the days of [period] the goals don't count. */
    private fun pauseGoals(period: LifeModes.Period) =
        WellbeingStore.save(context, Wellbeing.Pause(pauseId(period), period.from, period.to, context.getString(name(period.mode))))

    private fun pauseId(period: LifeModes.Period) = "mode-${period.id}"

    private fun newId() = UUID.randomUUID().toString()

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
