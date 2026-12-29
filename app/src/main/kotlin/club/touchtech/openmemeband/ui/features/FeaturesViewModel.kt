package club.touchtech.openmemeband.ui.features

import android.app.Application
import android.content.Intent
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.whyNotSent
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandPins
import club.touchtech.openmemeband.features.BandSettingsSync
import club.touchtech.openmemeband.features.BandSupport
import club.touchtech.openmemeband.features.FeatureHub
import club.touchtech.openmemeband.features.FeatureState
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.features.LifeModeSwitch
import club.touchtech.openmemeband.features.MiscSettingsFeed
import club.touchtech.openmemeband.features.PhoneSettings
import club.touchtech.openmemeband.features.SensorProfileSwitch
import club.touchtech.openmemeband.features.SettingAnswer
import club.touchtech.openmemeband.features.SettingChange
import club.touchtech.openmemeband.features.SettingOutcome
import club.touchtech.openmemeband.features.WeatherPlace
import club.touchtech.openmemeband.features.withDailyGoals
import club.touchtech.openmemeband.features.withProfile
import club.touchtech.openmemeband.features.withProfileGoals
import club.touchtech.openmemeband.health.TypedBodyStore
import club.touchtech.openmemeband.health.usualWakingUp
import club.touchtech.openmemeband.protocol.features.MiscSettings
import club.touchtech.openmemeband.protocol.features.SensorProfile
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.SleepDiaryReminder
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.ui.control.changeTitle
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AppEntry(val packageName: String, val label: String)

sealed interface PlaceSearch {
    data object Idle : PlaceSearch
    data object Searching : PlaceSearch
    data class Results(val places: List<WeatherPlace>) : PlaceSearch
    data object Error : PlaceSearch
}

class FeaturesViewModel(application: Application) : AndroidViewModel(application) {
    private val hub = application.features
    private val connection = application.bandManager.connection

    val settings: StateFlow<FeatureState> = hub.state
    val recentApps = hub.notifications.recentApps
    val misc = hub.misc.values
    val automations = hub.automations
    val profileOnItsWay = hub.sensorProfiles.writing
    val widgets = hub.widgets
    val cameraRemote = hub.camera
    val screenshots = hub.screenshots.status
    val capabilities = connection.capabilities
    val weather = hub.weather.snapshots
    val weatherFailedFor = hub.weather.failedFor
    val weatherMissing = hub.weather.missing
    val bandApps = hub.files.apps
    val navigation = hub.navigation.status
    val quickReplies = hub.calls.quickReplies
    val bandSettings = hub.bandSettings.values
    val unsupportedSettings = hub.bandSettings.unsupported
    val noAnswerSettings = hub.bandSettings.noAnswer
    val refusedSettings = hub.bandSettings.saidNo
    val unknownSettings = hub.bandSettings.unknown
    val repliesRefused = hub.calls.repliesRefused

    /** The last values read, how each change ended, and the changes themselves. */
    val settingRecords = hub.settingMemory.records

    /** The user has just seen what [key] stands for work: it is no longer "in testing". */
    fun proved(key: String) = hub.settingMemory.proved(key)

    /** What the saved band offers (true) and refuses (false), by feature. */
    val bandSupport = hub.support.known

    private val _apps = MutableStateFlow<List<AppEntry>?>(null)

    /** Launchable apps, loaded on first use of the picker. */
    val apps: StateFlow<List<AppEntry>?> = _apps.asStateFlow()

    private val _search = MutableStateFlow<PlaceSearch>(PlaceSearch.Idle)
    val search: StateFlow<PlaceSearch> = _search.asStateFlow()

    private val _toast = Channel<String>(Channel.BUFFERED)

    /** One-shot result messages, each delivered once and in order. */
    val toast: Flow<String> = _toast.receiveAsFlow()

    private fun say(@StringRes text: Int, vararg args: Any) {
        _toast.trySend(getApplication<Application>().getString(text, *args))
    }

    /** [text] with the name of what it is about before it: it can be read on any page. */
    private fun sayOf(@StringRes name: Int, @StringRes text: Int) = sayOf(name, getApplication<Application>().getString(text))

    private fun sayOf(@StringRes name: Int, text: String) =
        say(R.string.control_value, getApplication<Application>().getString(name), text.replaceFirstChar(Char::lowercase))

    /** What the user changed from here and the band hasn't settled. Changes made on their own (rules, sync) don't interrupt. */
    private val asked: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** How many lines on screen are telling how a change to each key ended. Only touched from the main thread. */
    private val inSight = mutableMapOf<String, Int>()

    /** A line that tells the end of a change to [key] came into sight, or left it. */
    fun answerInSight(key: String, on: Boolean) {
        inSight[key] = (inSight[key] ?: 0) + if (on) 1 else -1
    }

    private fun isInSight(key: String) = (inSight[key] ?: 0) > 0

    /** Sends a change to [key], and says how it ended once the band answers or gives up. */
    private fun ask(key: String, send: () -> Boolean) {
        asked += key
        if (send()) return
        asked -= key
        say(connection.state.value.whyNotSent)
    }

    private suspend fun answered(answer: SettingAnswer) {
        if (!asked.remove(answer.key)) return
        val name = getApplication<Application>().getString(hub.settingMemory.records.value.lastChange(answer.key)?.let(::changeTitle) ?: changeTitle(answer.key))
        if (answer.outcome != SettingOutcome.CONFIRMED) {
            // A line counts as in sight only once it is drawn, and the band can answer before that.
            delay(DRAWN_MS)
            // Already told beside what was tapped.
            if (isInSight(answer.key)) return
        }
        when (answer.outcome) {
            // The screen already shows the new value, and when the band confirmed it, except for these.
            SettingOutcome.CONFIRMED -> if (answer.key in TOLD_WHEN_DONE) say(R.string.setting_answer_done, name)
            SettingOutcome.REFUSED -> say(R.string.setting_answer_refused, name)
            SettingOutcome.KEPT_OTHER -> say(R.string.setting_answer_kept, name)
            SettingOutcome.NO_REPLY -> if (answer.key !in FeatureHub.UNCONFIRMED) say(R.string.setting_answer_silent, name)
            SettingOutcome.WAITING, SettingOutcome.ON_PHONE -> Unit
        }
    }

    /** Says how the work on a face or an app of the band ended, unless the card on the page that asked for it is there to tell. */
    private suspend fun filesEnded(end: FileJob.Finished) {
        delay(DRAWN_MS)
        if (isInSight(FILES_JOB)) return
        when (end) {
            is FileJob.Done -> _toast.trySend(end.message)
            is FileJob.Failed -> sayOf(if (end.install) R.string.band_install_failed else R.string.band_row_faces, end.message)
        }
        if (hub.files.job.value === end) hub.files.clearResult()
    }

    fun update(change: (FeatureState) -> FeatureState) = hub.update(change)

    fun fetchScreenshots() {
        viewModelScope.launch { hub.screenshots.request() }
    }

    /** Starred contacts with a number: what "favourite contacts" would send. */
    suspend fun starredCount(): Int = withContext(Dispatchers.IO) { hub.contacts.starredCount() }

    /** How many calendar events the band gets. */
    suspend fun calendarCount(): Int = withContext(Dispatchers.IO) { hub.calendar.count() }

    fun loadApps() {
        if (_apps.value != null) return
        viewModelScope.launch {
            _apps.value = withContext(Dispatchers.IO) {
                val pm = getApplication<Application>().packageManager
                val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                @Suppress("DEPRECATION") // the flags overload is API 33+
                pm.queryIntentActivities(launcher, 0)
                    .map { AppEntry(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
                    .filter { it.packageName != getApplication<Application>().packageName }
                    .distinctBy { it.packageName }
                    .sortedBy { it.label.lowercase() }
            }
        }
    }

    fun setAppAllowed(packageName: String, allowed: Boolean) =
        update { it.copy(allowedApps = if (allowed) it.allowedApps + packageName else it.allowedApps - packageName) }

    fun searchPlaces(query: String) {
        if (query.isBlank()) return
        searching?.cancel()
        _search.value = PlaceSearch.Searching
        searching = viewModelScope.launch {
            val found = runCatching { hub.weather.search(query) }
            // Replaced by a newer search, or closed: a late answer must not show.
            ensureActive()
            _search.value = found.fold({ PlaceSearch.Results(it) }, { LogBook.w("Place search failed", it); PlaceSearch.Error })
        }
    }

    private var searching: Job? = null

    fun clearSearch() {
        searching?.cancel()
        _search.value = PlaceSearch.Idle
    }

    fun sendWeatherNow() {
        viewModelScope.launch {
            hub.weather.pushFresh(force = true)
            val text = when {
                hub.weather.failedFor.value.isNotEmpty() -> R.string.weather_failed
                !connection.isReady -> R.string.weather_updated_offline
                else -> R.string.weather_sent
            }
            say(text)
        }
    }

    fun probeDisplay() = hub.probeDisplay()

    init {
        viewModelScope.launch {
            // Each on its own, so that one waiting for the screen doesn't hold the next.
            hub.settingMemory.answers.collect { launch { answered(it) } }
        }
        viewModelScope.launch { hub.files.job.collect { if (it is FileJob.Finished) filesEnded(it) } }
        viewModelScope.launch {
            hub.calls.saves.collect {
                val name = getApplication<Application>().getString(R.string.alerts_quick_replies)
                when (it) {
                    SettingOutcome.CONFIRMED -> say(R.string.traxk_quick_replies_saved)
                    SettingOutcome.REFUSED -> say(R.string.setting_answer_refused, name)
                    SettingOutcome.KEPT_OTHER -> say(R.string.setting_answer_kept, name)
                    else -> say(R.string.setting_answer_silent, name)
                }
            }
        }
    }

    /** The switch, and "Answer call" added to or removed from the band's quick replies to match. */
    fun setAnswerFromBand(on: Boolean) {
        update { it.copy(answerFromBand = on) }
        hub.calls.syncAnswerEntry(on, force = true)
    }

    fun setQuickReplies(replies: List<String>) {
        if (!hub.calls.setQuickReplies(replies)) say(connection.state.value.whyNotSent)
    }

    fun readQuickReplies() = hub.calls.readQuickReplies()

    /** Makes [change] to one of the band's settings, from its message as it is at this moment and not as the page drew it: see [BandSettingsSync.change]. */
    fun changeSetting(kind: SettingKind, change: (ByteArray) -> ByteArray) = ask(BandSupport.setting(kind)) { hub.bandSettings.change(kind, change) }

    /** Turns the irregular rhythm check on or off on a band that never says whether it is on. */
    fun writeRhythm(on: Boolean) = ask(BandSettingsSync.IRREGULAR_RHYTHM) { hub.bandSettings.writeRhythm(on) }

    /** Gives the band this PIN, in place of the one it may have. */
    fun setPin(pin: CharSequence) = changePin { it.set(pin) }

    fun removePin() = changePin { it.remove() }

    /** One at a time: a second tap before the page shows the first would find the band busy with it, and that isn't being away. */
    private fun changePin(change: (BandPins) -> Boolean) {
        if (settingRecords.value.lastChange(BandPins.KEY)?.outcome != SettingOutcome.WAITING) ask(BandPins.KEY) { change(hub.pins) }
    }

    /** Has the band ask whether to fill in the sleep diary, or stop asking. One that has no hour for it yet is given half an hour after the user mostly gets up. */
    fun askForDiary(on: Boolean) {
        val kind = SettingKind.SLEEP_DIARY_REMINDER
        viewModelScope.launch {
            val hasNone = hub.bandSettings.values.value[kind]?.let { SleepDiaryReminder.read(it).times.isEmpty() } == true
            val wakingUp = if (on && hasNone) withContext(Dispatchers.IO) { hub.health.store.usualWakingUp(getApplication()) } else null
            changeSetting(kind) { raw ->
                val now = SleepDiaryReminder.read(raw)
                now.copy(enabled = on, times = now.times.ifEmpty { listOf(SleepDiaryReminder.firstTime(wakingUp)) }).applyTo(raw)
            }
        }
    }

    /**
     * Writes whole messages, for a list put in order on the page and saved with a button; a switch or a choice goes by [changeSetting].
     * One at a time: the band drops the second of two requests sent together to the same service.
     */
    fun writeSettings(changes: List<Pair<SettingKind, ByteArray>>) {
        viewModelScope.launch {
            changes.forEachIndexed { i, (kind, raw) ->
                if (i > 0) delay(WRITE_SPACING_MS)
                ask(BandSupport.setting(kind)) { hub.bandSettings.write(kind, raw) }
            }
        }
    }

    /** Sends the options for alerts set in [change]; the band leaves the others alone. */
    fun writeScreenOptions(change: MiscSettings) {
        val key = when {
            change.wakeScreen != null -> MiscSettingsFeed.WAKE_SCREEN
            change.onlyWhenLocked != null -> MiscSettingsFeed.ONLY_LOCKED
            change.onlyWhenWorn != null -> MiscSettingsFeed.ONLY_WORN
            else -> MiscSettingsFeed.WRIST_DOWN
        }
        ask(key) { hub.misc.writeNotifications(change) }
    }

    fun writeWearingMode(mode: Int) = ask(MiscSettingsFeed.WEARING) { hub.misc.writeWearingMode(mode) }

    fun retrySetting(kind: SettingKind) = hub.bandSettings.retry(kind)

    /** Puts [profile] on the band, or with null what the band had before one. The page shows when it is there, so only the rest is told. */
    fun useSensorProfile(profile: SensorProfile?) {
        viewModelScope.launch {
            val end = (if (profile != null) hub.sensorProfiles.apply(profile) else hub.sensorProfiles.restore())?.await()
            when (end) {
                SensorProfileSwitch.End.PARTLY -> sayOf(R.string.traxk_sensor_title, R.string.traxk_sensor_failed)
                SensorProfileSwitch.End.NOTHING -> sayOf(R.string.traxk_sensor_title, R.string.traxk_sensor_refused)
                SensorProfileSwitch.End.DONE, SensorProfileSwitch.End.ALREADY, null -> Unit
            }
        }
    }

    /** Starts a life mode, ends it or puts the band back after it. The line on their page says how it went; without that in sight, a message says what the band didn't confirm. */
    internal fun changeMode(change: LifeModeSwitch.() -> Deferred<LifeModeSwitch.Status>?) {
        viewModelScope.launch {
            val end = hub.lifeModes.change()?.await() ?: return@launch
            delay(DRAWN_MS)
            if (isInSight(LIFE_MODE)) return@launch
            end.problem?.let { sayOf(R.string.mode_title, it) }
            hub.lifeModes.shown()
        }
    }

    /** Asks again for settings on the screen: the band doesn't tell when one is changed on the wrist. */
    fun readAgain(vararg kinds: SettingKind) = hub.bandSettings.readAgain(kinds.toList())

    fun matchPhoneLanguage() = ask(FeatureHub.LANGUAGE) { hub.sendLanguage() }

    fun canUndo(change: SettingChange): Boolean = hub.canUndo(change)

    fun undo(change: SettingChange) {
        // Only the band's settings need it: the phone's own always go back.
        ask(change.key) { hub.undo(change) }
        if (change.key in PhoneSettings.byKey) asked -= change.key
    }

    fun clearChanges() = hub.settingMemory.clearChanges()

    /** Goals the band also has follow the profile, and the other way round when [fromApp]. */
    fun settleGoals(fromApp: Boolean) = update { s -> if (fromApp) s.withDailyGoals(s.dailyGoals) else s.withProfileGoals() }

    fun saveProfile(profile: UserProfile) {
        val near = connection.isReady
        // One saved as it was doesn't go again.
        val goes = near && profile != settings.value.profile
        if (goes) asked += FeatureHub.PROFILE
        val before = settings.value
        val now = System.currentTimeMillis() / 1000
        // Only what is new: the same weight is still the one of its own day, or the scale's.
        TypedBodyStore.typed(
            getApplication(), before.weights.typing(profile.weightKg, now).typed?.takeIf { it != before.weights.typed }?.kg,
            profile.heightCm.takeIf { it != before.profile?.heightCm }, now,
        )
        update { it.withProfile(profile, now) }
        if (goes) say(R.string.traxk_profile_sent) else if (!near) say(R.string.traxk_profile_waiting)
    }

    companion object {
        /** In [answerInSight], the card of the work on a face or an app, and the line of the life modes. */
        const val FILES_JOB = "files_job"
        const val LIFE_MODE = "life_mode"

        private const val WRITE_SPACING_MS = 400L

        /** Long enough for a line to be drawn on a busy phone, and short enough not to be noticed. */
        private const val DRAWN_MS = 300L

        /** Settings whose screen doesn't show the band's confirmation. */
        private val TOLD_WHEN_DONE = setOf(
            FeatureHub.LANGUAGE, FeatureHub.PROFILE, MiscSettingsFeed.WEARING,
            BandSupport.setting(SettingKind.APP_MENU), BandSupport.setting(SettingKind.WORKOUT_LIST), BandSupport.setting(SettingKind.WIDGETS),
        )
    }
}
