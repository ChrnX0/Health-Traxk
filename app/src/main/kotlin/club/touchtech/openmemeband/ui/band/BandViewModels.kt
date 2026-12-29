package club.touchtech.openmemeband.ui.band

import club.touchtech.openmemeband.data.whyNotSent
import club.touchtech.openmemeband.features.TraxkBandApp
import club.touchtech.openmemeband.features.QrCodes
import club.touchtech.openmemeband.features.MapsNavigation
import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LastSeen
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.AlarmBook
import club.touchtech.openmemeband.features.BandListKeys
import club.touchtech.openmemeband.features.BandRefusal
import club.touchtech.openmemeband.features.BundledApp
import club.touchtech.openmemeband.features.BundledApps
import club.touchtech.openmemeband.features.City
import club.touchtech.openmemeband.features.FeatureState
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.features.ListEdit
import club.touchtech.openmemeband.features.PhoneSettings
import club.touchtech.openmemeband.features.Picture
import club.touchtech.openmemeband.features.SettingOutcome
import club.touchtech.openmemeband.features.StyleChoice
import club.touchtech.openmemeband.features.TaskBook
import club.touchtech.openmemeband.features.TaskDuplicates
import club.touchtech.openmemeband.features.WorldCities
import club.touchtech.openmemeband.features.WristTry
import club.touchtech.openmemeband.health.DaysOffStore
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.protocol.features.AlarmRepeat
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.BandTask
import club.touchtech.openmemeband.protocol.features.FaceStyle
import club.touchtech.openmemeband.protocol.features.FaceStyles
import club.touchtech.openmemeband.protocol.features.TaskDraft
import club.touchtech.openmemeband.protocol.features.WatchFace
import club.touchtech.openmemeband.protocol.features.WorldClocks
import club.touchtech.openmemeband.ui.control.changeTitle
import club.touchtech.openmemeband.ui.failed
import club.touchtech.openmemeband.ui.nav.Route
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A one-off message for the snackbar, with an optional action. With [quantity], [text] is a plurals
 * resource. [long] keeps it up longer, for an Undo. [about] names what it speaks of, for one that comes
 * after a wait and may be read on another page.
 */
class BandMessage(
    val text: Int,
    val args: List<Any> = emptyList(),
    @StringRes val action: Int? = null,
    val quantity: Int? = null,
    val long: Boolean = false,
    @StringRes val about: Int? = null,
    val onAction: (() -> Unit)? = null,
)

/** "Deleted" with an Undo that runs [undo]. */
internal fun undoable(@StringRes text: Int, args: List<Any> = emptyList(), undo: () -> Unit) =
    BandMessage(text, args, action = R.string.band_undo, long = true, onAction = undo)

/** Shared plumbing for the band screens: the hub, one-off messages, and "send, then wait for the band". */
abstract class BandScreenViewModel(application: Application) : AndroidViewModel(application) {
    protected val hub = application.features
    protected val manager = application.bandManager
    val link: StateFlow<LinkState> = manager.link

    private val _messages = Channel<BandMessage>(Channel.BUFFERED)
    val messages: Flow<BandMessage> = _messages.receiveAsFlow()

    /** The band turning down a change to the list this screen shows. */
    protected open val refusals: Flow<BandRefusal> = emptyFlow()

    /** That list's name in the history of changes; null keeps its changes out of it. */
    protected open val listKey: String? = null

    protected fun say(message: BandMessage) {
        _messages.trySend(message)
    }

    protected fun say(@StringRes text: Int) = say(BandMessage(text))

    /** Why what was just asked for didn't go out: the band is away, or the app is still reaching it. */
    fun sayAway() = say(link.value.whyNotSent)

    /** What came of a change to this screen's list, [retry] being a way to try again. */
    protected fun sayOfList(@StringRes text: Int, vararg args: Any, retry: (() -> Unit)? = null) =
        say(BandMessage(text, args.asList(), action = R.string.band_retry.takeIf { retry != null }, about = listKey?.let(::changeTitle), onAction = retry))

    /**
     * Runs [send]; if it went out, waits for [watch] to change (the band re-sends its list after
     * a change) and reports [ok], [failed] with a Retry when the band stays quiet, or that it said no.
     */
    protected fun <T : Any> sendAndConfirm(watch: StateFlow<T?>, @StringRes ok: Int, edit: ListEdit, send: () -> Boolean) =
        sendAndConfirm(watch, BandMessage(ok), edit, send)

    /** As above, reporting [ok] (which may carry an Undo) once the band has taken the change. */
    protected fun <T : Any> sendAndConfirm(watch: StateFlow<T?>, ok: BandMessage, edit: ListEdit, send: () -> Boolean) =
        sendAndConfirm(watch, watch.value, ok, edit, null, send)

    /** As above, but a list that changed is not enough: it has to be [Asked.held], or the message is [Asked.otherwise]. */
    protected fun <T : Any> sendAndConfirm(watch: StateFlow<T?>, ok: BandMessage, edit: ListEdit, asked: Asked<T>, send: () -> Boolean) =
        sendAndConfirm(watch, watch.value, ok, edit, asked, send)

    /** What a list must show for a change to be there as it was asked for, and what to say when it changed some other way. */
    protected class Asked<T>(@StringRes val otherwise: Int, val held: (T) -> Boolean)

    private fun <T : Any> sendAndConfirm(watch: StateFlow<T?>, before: T?, ok: BandMessage, edit: ListEdit, asked: Asked<T>?, send: () -> Boolean) {
        viewModelScope.launch {
            val sent = sendUntilChanged(watch, before, CONFIRM_MS, refusals, send)
            // The first list may have been asked for before the change went out.
            val other = sent == Sent.CHANGED && asked != null &&
                withTimeoutOrNull(SETTLE_MS) { watch.first { it != null && asked.held(it) } } == null
            remember(edit, sent, other)
            when {
                sent != Sent.CHANGED -> explain(sent, edit.unanswered) { sendAndConfirm(watch, before, ok, edit, asked, send) }
                other -> say(asked!!.otherwise)
                else -> say(ok)
            }
        }
    }

    /** For a switch, which already shows where it's going: speaks only when the band doesn't follow. [holds] is whether it did. */
    protected fun <T : Any> switchAndConfirm(watch: StateFlow<T?>, holds: () -> Boolean, send: () -> Boolean) {
        viewModelScope.launch {
            val sent = sendUntilChanged(watch, watch.value, CONFIRM_MS, refusals, send)
            // The first list may have been asked for before the switch went out.
            val other = sent == Sent.CHANGED && !holds() && withTimeoutOrNull(SETTLE_MS) { watch.first { holds() } } == null
            remember(ListEdit.SAVE, sent, other)
            when {
                sent != Sent.CHANGED -> explain(sent, R.string.band_save_no_answer) { switchAndConfirm(watch, holds, send) }
                other -> sayOfList(R.string.band_change_kept)
            }
        }
    }

    private fun remember(edit: ListEdit, sent: Sent, other: Boolean = false) {
        val key = listKey ?: return
        val outcome = when (sent) {
            Sent.CHANGED -> if (other) SettingOutcome.KEPT_OTHER else SettingOutcome.CONFIRMED
            Sent.REFUSED, Sent.FULL -> SettingOutcome.REFUSED
            Sent.NO_ANSWER -> SettingOutcome.NO_REPLY
            Sent.OFFLINE -> return
        }
        hub.settingMemory.noted(key, edit, outcome)
    }

    /** Says why a change isn't on the band, with a way to try again when that can help. */
    private fun explain(sent: Sent, @StringRes failed: Int, retry: () -> Unit) = when (sent) {
        Sent.CHANGED -> Unit
        Sent.OFFLINE -> sayAway()
        Sent.FULL -> sayOfList(R.string.band_change_full)
        Sent.REFUSED -> sayOfList(R.string.band_change_refused, retry = retry)
        Sent.NO_ANSWER -> sayOfList(failed, retry = retry)
    }

    protected companion object {
        const val CONFIRM_MS = 8_000L
        private const val SETTLE_MS = 3_000L
    }
}

internal enum class Sent { CHANGED, OFFLINE, NO_ANSWER, REFUSED, FULL }

/**
 * Sends a change and waits for [watch] to differ from [before]. On a retry the answer to the first try may have come late:
 * then the change is there already, and sending it again would make a second alarm or task.
 */
internal suspend fun <T : Any> sendUntilChanged(
    watch: StateFlow<T?>,
    before: T?,
    timeoutMs: Long,
    refusals: Flow<BandRefusal> = emptyFlow(),
    send: () -> Boolean,
): Sent = coroutineScope {
    if (watch.value.let { it != null && it != before }) return@coroutineScope Sent.CHANGED
    val answer = CompletableDeferred<Sent>()
    // Both listen before the change goes out: the answer can come while it is being sent.
    val listeners = listOf(
        launch(start = CoroutineStart.UNDISPATCHED) {
            watch.first { it != null && it != before }
            answer.complete(Sent.CHANGED)
        },
        launch(start = CoroutineStart.UNDISPATCHED) {
            refusals.firstOrNull()?.let { answer.complete(if (it == BandRefusal.FULL) Sent.FULL else Sent.REFUSED) }
        },
    )
    val sent = if (send()) withTimeoutOrNull(timeoutMs) { answer.await() } ?: Sent.NO_ANSWER else Sent.OFFLINE
    listeners.forEach { it.cancel() }
    sent
}

/** How the current run of connection attempts is going, for the errors sheet. */
data class Attempts(val lastTriedAt: Long? = null, val count: Int = 0)

/** The Band tab: device card, quick actions and the live subtitles of "On your band". */
class BandTabViewModel(application: Application) : BandScreenViewModel(application) {
    val settings = hub.state
    val findingBand = hub.find.findingBand
    val phoneRinging = hub.find.phoneRinging
    val misc = hub.misc.values
    val bandState = hub.bandState.state
    val weather = hub.weather.snapshots

    fun refreshBandState() = hub.bandState.refresh()

    fun readAgain() = hub.readAgain()

    /** The last model, firmware and battery seen, kept across restarts (app-wide store). */
    val lastSeen: StateFlow<LastSeen> = application.lastSeen.value

    private val _attempts = MutableStateFlow(Attempts())
    val attempts: StateFlow<Attempts> = _attempts.asStateFlow()

    /** The lists as last read on any connection, so the tiles keep their values while disconnected. */
    val alarms: StateFlow<AlarmBook?> = hub.alarms.last

    /** What the clock showed when [alarms] were last read. */
    fun alarmsReadAt() = hub.alarms.readAt

    /** The calendars of days off that the band's alarms go by. */
    val daysOff = hub.daysOff.held
    val daysOffState = hub.daysOff.state
    val tasks: StateFlow<TaskBook?> = hub.schedule.lastTasks
    val clocks: StateFlow<List<String>?> = hub.lastClocks
    val faces: StateFlow<List<WatchFace>?> = hub.lastFaces
    val apps: StateFlow<List<BandApp>?> = hub.lastApps
    val facePreviews: StateFlow<Map<String, Picture>> = hub.files.previews.asWorn(faces, viewModelScope)

    private val _cities = MutableStateFlow<Map<String, City>>(emptyMap())
    val cities: StateFlow<Map<String, City>> = _cities.asStateFlow()

    init {
        viewModelScope.launch {
            manager.link.collect { state ->
                when (state) {
                    LinkState.Connecting -> _attempts.value = Attempts(System.currentTimeMillis(), _attempts.value.count + 1)
                    is LinkState.Connected -> _attempts.value = Attempts()
                    else -> Unit
                }
            }
        }
        viewModelScope.launch {
            _cities.value = withContext(Dispatchers.IO) { runCatching { WorldCities.byCode(application) }.getOrDefault(emptyMap()) }
        }
    }

    fun findBand(start: Boolean) {
        if (!hub.find.findBand(start)) sayAway()
    }

    fun stopRinging() = hub.find.stopRinging(tellBand = true)

    /**
     * Erases the band and its pairing. The saved key stops working
     * once the band is erased, so the background connection is switched off and the key cleared.
     */
    fun eraseAndUnpair() {
        if (!hub.bandSettings.eraseAndUnpair()) return sayAway()
        viewModelScope.launch {
            // Leaving the screen must not stop this halfway: the band is being erased and its key is dead.
            withContext(NonCancellable) {
                // Give the command time to leave the phone before the link goes down.
                delay(ERASE_SETTLE_MS)
                manager.setKeepConnected(false)
                manager.settings.clearAuthKey()
                LogBook.i("Erase and unpair sent; background connection off, key cleared")
            }
            say(BandMessage(R.string.band_erase_done, long = true))
        }
    }

    private companion object {
        const val ERASE_SETTLE_MS = 2_000L
    }
}

class AlarmsViewModel(application: Application) : BandScreenViewModel(application) {
    val book = hub.alarms.book
    val readRefused = hub.alarms.answers.readRefused
    override val refusals = hub.alarms.answers.refusals
    override val listKey = BandListKeys.ALARMS

    fun refresh() = hub.alarms.refresh()

    fun readAgain() = hub.alarms.readAgain()

    /** The days off the band has said yes to: its alarms for working days and for days off go by them. */
    val daysOff = hub.daysOff.held

    fun save(alarm: BandAlarm) {
        // The band sends the same list back, which would look like no answer.
        if (book.value?.alarms?.contains(alarm) == true) return say(R.string.band_alarm_saved)
        write(alarm, BandMessage(R.string.band_alarm_saved), ListEdit.SAVE)
    }

    /** Saves [alarm] as the user made it in the editor. One that goes by the days off is of little use without them, so the band gets them too. */
    fun saveOwn(alarm: BandAlarm) {
        if (alarm.repeat == AlarmRepeat.WORKDAYS || alarm.repeat == AlarmRepeat.DAYS_OFF) DaysOffStore.wanted(getApplication())
        save(alarm)
    }

    /** Sends [alarm] and reports [ok] only if the band's list then has it with the same time and days: another repeat is an alarm that doesn't ring. */
    private fun write(alarm: BandAlarm, ok: BandMessage, edit: ListEdit) =
        sendAndConfirm(book, ok, edit, Asked(R.string.band_alarm_otherwise) { list -> list.alarms.any(alarm::sameAs) }) { hub.alarms.save(alarm) }

    /** Gives [alarm] another time; the snackbar's Undo gives it back the one it had. */
    fun move(alarm: BandAlarm, hour: Int, minute: Int) {
        val moved = alarm.copy(hour = hour, minute = minute)
        write(moved, undoable(R.string.day_alarm_moved) { save(alarm.copy(id = numberOf(moved))) }, ListEdit.SAVE)
    }

    /** The number that [alarm] has by now: the band gives another one to an alarm that is changed. */
    private fun numberOf(alarm: BandAlarm): Int? = (book.value?.alarms?.firstOrNull(alarm::sameAs) ?: alarm).id

    fun setEnabled(alarm: BandAlarm, enabled: Boolean) =
        switchAndConfirm(hub.alarms.told, holds = { book.value?.alarms?.firstOrNull { it.id == alarm.id }?.enabled != !enabled }) {
            hub.alarms.setEnabled(alarm, enabled)
        }

    /** Deletes [alarm]; the snackbar's Undo puts the same alarm back (under a new id). */
    fun delete(alarm: BandAlarm) =
        sendAndConfirm(book, undoable(R.string.band_alarm_deleted) { restore(alarm) }, ListEdit.DELETE) { hub.alarms.delete(alarm) }

    private fun restore(alarm: BandAlarm) = write(alarm.copy(id = null), BandMessage(R.string.band_alarm_restored), ListEdit.RESTORE)

    fun full(max: Int) = say(BandMessage(R.string.band_full, listOf(max)))
}

/** The holidays and days off, as far as the band goes: whether it has the list, and how the last try ended. */
class DaysOffViewModel(application: Application) : BandScreenViewModel(application) {
    val state = hub.daysOff.state

    /** Whether a band has ever taken such a list. */
    val proven: StateFlow<Boolean> = hub.settingMemory.records.map { BandListKeys.DAYS_OFF in it.proven }
        .stateIn(viewModelScope, SharingStarted.Eagerly, BandListKeys.DAYS_OFF in hub.settingMemory.records.value.proven)

    fun retry() = hub.daysOff.retry()
}

/** The phone's alarm on the wrist: the setting, and a ring asked for to see it work. */
class PhoneAlarmViewModel(application: Application) : BandScreenViewModel(application) {
    val settings: StateFlow<FeatureState> = hub.state
    val tried: StateFlow<WristTry?> = hub.alarmOnWrist.tried

    /** The phone's clock says itself when an alarm rings and obeys the app, which then needs no access to the notifications. */
    val clockSpeaks: Boolean = hub.phoneAlarm.speaks

    /** Whether an alarm of the phone's has ever rung there. */
    val proven: StateFlow<Boolean> = hub.settingMemory.records.map { PhoneSettings.PHONE_ALARM in it.proven }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun turn(on: Boolean) = hub.update { it.copy(phoneAlarm = on) }

    fun tryNow() = hub.alarmOnWrist.tryNow(System.currentTimeMillis() / 1_000)

    fun stopTrying() = hub.alarmOnWrist.stopTrying()

    fun forgetTry() = hub.alarmOnWrist.forgetTry()
}

/**
 * The Tasks screen: the band's own task list, read and changed directly (the band is the only
 * store). Every change goes out, then the band's list is read back to confirm it.
 */
class TasksViewModel(application: Application) : BandScreenViewModel(application) {
    val book: StateFlow<TaskBook?> = hub.schedule.shownTasks

    /** What the band itself said: only this confirms a change. */
    private val said = hub.schedule.tasks
    val readRefused = hub.schedule.taskAnswers.readRefused
    override val refusals = hub.schedule.taskAnswers.refusals
    override val listKey = BandListKeys.TASKS

    fun refresh() = hub.schedule.refresh()

    fun readAgain() = hub.schedule.readTasksAgain()

    /** A new task ([task] null) or an edit of [task] as the band sent it. */
    fun save(task: BandTask?, draft: TaskDraft) =
        sendAndConfirm(said, R.string.band_task_saved, ListEdit.SAVE) { hub.schedule.saveTask(task, draft) }

    /** Deletes [task]; the snackbar's Undo puts it back exactly as it was (under a new id). */
    fun delete(task: BandTask) =
        sendAndConfirm(said, undoable(R.string.band_task_deleted) { restore(task) }, ListEdit.DELETE) {
            hub.schedule.deleteTasks(listOf(task.id))
        }

    private fun restore(task: BandTask) =
        sendAndConfirm(said, R.string.band_task_restored, ListEdit.RESTORE) { hub.schedule.restoreTask(task) }

    fun setDone(task: BandTask, done: Boolean) =
        switchAndConfirm(said, holds = { said.value?.tasks?.firstOrNull { it.id == task.id }?.done != !done }) { hub.schedule.setDone(task, done) }

    fun full(max: Int) = say(BandMessage(R.string.band_full, listOf(max)))

    private val _cleaning = MutableStateFlow(false)

    /** True while duplicates are being removed. */
    val cleaning: StateFlow<Boolean> = _cleaning.asStateFlow()

    /**
     * Deletes every extra copy of a task (see [TaskDuplicates]) in one go, keeping one of each,
     * then checks the band's list to see which went. Anything left gets a Retry.
     */
    fun removeDuplicates() {
        if (_cleaning.value) return
        val before = said.value ?: return
        val ids = TaskDuplicates.extras(before.tasks, ZoneId.systemDefault()).map { it.id }.toSet()
        if (ids.isEmpty()) return
        _cleaning.value = true
        viewModelScope.launch {
            try {
                val changed = async(start = CoroutineStart.UNDISPATCHED) {
                    withTimeoutOrNull(CONFIRM_MS) { said.first { it != null && it != before } }
                }
                if (!hub.schedule.deleteTasks(ids.toList())) {
                    changed.cancel()
                    sayAway()
                    return@launch
                }
                if (changed.await() == null) {
                    // No new list yet: ask once more before deciding.
                    val again = async(start = CoroutineStart.UNDISPATCHED) {
                        withTimeoutOrNull(REREAD_MS) { said.first { it != null && it != before } }
                    }
                    hub.schedule.refresh()
                    again.await()
                }
                val after = said.value
                val left = after?.tasks?.count { it.id in ids } ?: ids.size
                val removed = ids.size - left
                if (removed > 0) hub.settingMemory.noted(listKey, ListEdit.DELETE, SettingOutcome.CONFIRMED)
                LogBook.i("Duplicate tasks: asked to delete ${ids.size}, $removed gone")
                when {
                    after == null -> sayOfList(R.string.band_dupes_failed, retry = ::removeDuplicates)
                    left == 0 -> say(BandMessage(R.plurals.band_dupes_removed, listOf(removed), quantity = removed))
                    removed > 0 -> sayOfList(R.string.band_dupes_partial, removed, ids.size, retry = ::removeDuplicates)
                    else -> sayOfList(R.string.band_dupes_failed, retry = ::removeDuplicates)
                }
            } finally {
                _cleaning.value = false
            }
        }
    }

    private companion object {
        const val REREAD_MS = 4_000L
    }
}

class WorldClocksViewModel(application: Application) : BandScreenViewModel(application) {
    val codes = hub.schedule.clocks
    val readRefused = hub.schedule.clockAnswers.readRefused
    override val refusals = hub.schedule.clockAnswers.refusals
    override val listKey = BandListKeys.CLOCKS
    val max = WorldClocks.MAX

    private val _cities = MutableStateFlow<List<City>>(emptyList())
    val cities: StateFlow<List<City>> = _cities.asStateFlow()

    init {
        viewModelScope.launch {
            _cities.value = withContext(Dispatchers.IO) { runCatching { WorldCities.all(application) }.getOrDefault(emptyList()) }
        }
    }

    fun refresh() = hub.schedule.refresh()

    fun readAgain() = hub.schedule.readClocksAgain()

    fun full() = say(BandMessage(R.string.band_full, listOf(max)))

    fun add(city: City) {
        if ((codes.value?.size ?: 0) >= max) return full()
        sendAndConfirm(codes, R.string.band_city_added, ListEdit.SAVE) { hub.schedule.addClock(city.code) }
    }

    /** Removes the clock for [code]; the snackbar's Undo adds the city back. */
    fun remove(code: String) {
        val name = _cities.value.firstOrNull { it.code == code }?.name ?: code
        sendAndConfirm(codes, undoable(R.string.band_city_removed, listOf(name)) { restore(code) }, ListEdit.DELETE) {
            hub.schedule.removeClock(code)
        }
    }

    private fun restore(code: String) {
        if ((codes.value?.size ?: 0) >= max) return full()
        sendAndConfirm(codes, R.string.band_city_restored, ListEdit.RESTORE) { hub.schedule.addClock(code) }
    }
}

class FacesAppsViewModel(application: Application) : BandScreenViewModel(application) {
    val faces = hub.files.faces
    val apps = hub.files.apps
    val job = hub.files.job
    val settings = hub.state

    /** Face ID → its picture as it is on the band now, and package → icon, from files that went through this app. */
    val facePreviews: StateFlow<Map<String, Picture>> = hub.files.previews.asWorn(faces, viewModelScope)
    val appIcons: StateFlow<Map<String, Picture>> = hub.files.previews.apps

    /** Face ID → the styles in its file. */
    val faceStyles: StateFlow<Map<String, List<StyleChoice>>> = hub.files.previews.styles

    /** The faces that came with the band and that it doesn't show, which it can be asked to show again. */
    val hiddenFaces: StateFlow<List<WatchFace>> = combine(faces, application.lastSeen.value) { shown, band -> FaceStyles.missing(shown.orEmpty(), band.firmware) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** What has been seen done on this band, as [BandListKeys]. */
    val proven: StateFlow<Set<String>> = hub.settingMemory.records.map { it.proven }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), hub.settingMemory.records.value.proven)

    /** Whether [face] could be asked back after it is deleted. */
    fun canComeBack(face: WatchFace): Boolean =
        FaceStyles.missing(faces.value.orEmpty() - face, getApplication<Application>().lastSeen.value.value.firmware).any { it.id == face.id }

    /** The name of the file being installed, for the progress card; kept only in memory. */
    private val _fileName = MutableStateFlow<String?>(null)
    val fileName: StateFlow<String?> = _fileName.asStateFlow()

    /** Both lists, or null until each has been read on this connection. */
    val loaded: StateFlow<Boolean> = combine(faces, apps) { f, a -> f != null && a != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val readRefused: StateFlow<Boolean> = combine(hub.files.faceAnswers.readRefused, hub.files.appAnswers.readRefused) { f, a -> f || a }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun refresh() = hub.files.refresh()

    fun readAgain() = hub.files.readAgain()

    private val _bundledNav = MutableStateFlow<BundledApp?>(null)
    private val _bundledQr = MutableStateFlow<BundledApp?>(null)
    private val _bundledTraxk = MutableStateFlow<BundledApp?>(null)

    /** The Navigate .rpk inside this APK; null until read, and in builds without it. */
    val bundledNav: StateFlow<BundledApp?> = _bundledNav.asStateFlow()

    /** The QR codes .rpk inside this APK; null until read, and in builds without it. */
    val bundledQr: StateFlow<BundledApp?> = _bundledQr.asStateFlow()

    /** The Traxk .rpk inside this APK; null until read, and in builds without it. */
    val bundledTraxk: StateFlow<BundledApp?> = _bundledTraxk.asStateFlow()

    init {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                _bundledNav.value = BundledApps.nav(application)?.also { keepIcon(it) }
                _bundledQr.value = BundledApps.qr(application)?.also { keepIcon(it) }
                _bundledTraxk.value = BundledApps.traxk(application)?.also { keepIcon(it) }
            }
        }
    }

    /** Our apps' icons are in the APK, so they can show even if the app went on the band some other way. */
    private fun keepIcon(app: BundledApp) {
        val previews = hub.files.previews
        if (!previews.hasAppIcon(app.manifest.packageName)) {
            runCatching { getApplication<Application>().assets.open(app.asset).use { it.readBytes() } }.getOrNull()
                ?.let { previews.saveAppIcon(app.manifest.packageName, it) }
        }
    }

    /** The screen that started the current or last job; only that screen shows its card. */
    private val _jobFrom = MutableStateFlow<Route?>(null)
    val jobFrom: StateFlow<Route?> = _jobFrom.asStateFlow()

    /** Notes who started a job and what file it's for, unless one is already running (that one keeps its card). */
    private fun start(from: Route, name: String?): Boolean {
        if (job.value is FileJob.Working) return false
        _jobFrom.value = from
        _fileName.value = name
        return true
    }

    /** Installs (or updates) one of the apps bundled in this APK, through the same path as a picked .rpk. */
    fun installBundled(app: BundledApp?, from: Route) {
        app ?: return
        if (job.value is FileJob.Working) return
        val context = getApplication<Application>()
        viewModelScope.launch {
            val file = withContext(Dispatchers.IO) { runCatching { BundledApps.toCacheFile(context, app) } }.getOrElse {
                LogBook.w("A band app of ours couldn't be copied", it)
                say(context.failed(it, R.string.band_install_failed, R.string.no_room_to_install))
                return@launch
            }
            if (start(from, ourName(app.manifest.packageName) ?: app.manifest.name)) hub.files.installApp(Uri.fromFile(file))
        }
    }

    /** What this app calls its own band apps on screen; their files carry an English name. */
    private fun ourName(packageName: String): String? = when (packageName) {
        MapsNavigation.NAV_APP -> R.string.band_nav_app_name
        QrCodes.APP -> R.string.qrc_title
        TraxkBandApp.APP -> R.string.traxk_band_title
        else -> null
    }?.let { getApplication<Application>().getString(it) }

    fun installFace(uri: Uri, from: Route) {
        if (start(from, displayName(uri))) hub.files.installFace(uri)
    }

    fun installApp(uri: Uri, from: Route) {
        if (start(from, displayName(uri))) hub.files.installApp(uri)
    }

    /** The face made of the person's photos. */
    fun installPhotoFace(from: Route) {
        if (start(from, getApplication<Application>().getString(R.string.photo_face_name))) hub.installPhotoFace()
    }

    /** One of [hiddenFaces]. */
    fun bringBack(face: WatchFace, from: Route) {
        val name = getApplication<Application>().resources.faceName(face)
        if (start(from, name)) hub.bringFaceBack(face, name)
    }

    fun setFace(face: WatchFace, from: Route) {
        if (start(from, null)) hub.files.setCurrentFace(face)
    }

    fun setStyle(face: WatchFace, style: FaceStyle, from: Route) {
        if (start(from, null)) hub.files.setStyle(face, style)
    }

    fun deleteFace(face: WatchFace, from: Route) {
        if (start(from, null)) hub.files.deleteFace(face)
    }

    fun uninstallApp(app: BandApp, from: Route) {
        if (start(from, null)) hub.files.uninstallApp(app)
    }

    fun clearResult() {
        hub.files.clearResult()
        _fileName.value = null
    }

    private fun displayName(uri: Uri): String? = runCatching {
        getApplication<Application>().contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()
}
