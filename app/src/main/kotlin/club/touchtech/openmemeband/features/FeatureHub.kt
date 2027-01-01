package club.touchtech.openmemeband.features

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.service.notification.StatusBarNotification
import androidx.core.content.ContextCompat
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.airsense.AirSenseReader
import club.touchtech.openmemeband.data.BandManager
import club.touchtech.openmemeband.data.KeptPreferences
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.Unsaved
import club.touchtech.openmemeband.data.delayWithSleep
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.BandStateLog
import club.touchtech.openmemeband.health.BandSyncPlan
import club.touchtech.openmemeband.health.DailySummary
import club.touchtech.openmemeband.health.DailyWork
import club.touchtech.openmemeband.health.FirmwareAnswersStore
import club.touchtech.openmemeband.health.HealthHub
import club.touchtech.openmemeband.health.LifeModeStore
import club.touchtech.openmemeband.health.LightCalc
import club.touchtech.openmemeband.health.MyAirSyncer
import club.touchtech.openmemeband.health.NoteNotice
import club.touchtech.openmemeband.health.PhoneDay
import club.touchtech.openmemeband.health.PhoneZone
import club.touchtech.openmemeband.health.RecordingSyncer
import club.touchtech.openmemeband.health.RecordsBandWriter
import club.touchtech.openmemeband.health.RecordsStore
import club.touchtech.openmemeband.health.SentinelMorning
import club.touchtech.openmemeband.health.SleepAdjustmentsStore
import club.touchtech.openmemeband.health.SleepBandWriter
import club.touchtech.openmemeband.health.SleepBriefing
import club.touchtech.openmemeband.health.SleepMarksStore
import club.touchtech.openmemeband.health.SleepSignalStore
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.health.TriggerTrialData
import club.touchtech.openmemeband.health.TypedBodyStore
import club.touchtech.openmemeband.health.WearLogStore
import club.touchtech.openmemeband.health.WristRingStore
import club.touchtech.openmemeband.health.bandKey
import club.touchtech.openmemeband.health.bandNumber
import club.touchtech.openmemeband.health.externalRead
import club.touchtech.openmemeband.health.noticed
import club.touchtech.openmemeband.health.omronSource
import club.touchtech.openmemeband.health.weighings
import club.touchtech.openmemeband.installed
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.protocol.activity.BandAlertKind
import club.touchtech.openmemeband.protocol.activity.WearLog
import club.touchtech.openmemeband.protocol.features.Alarms
import club.touchtech.openmemeband.protocol.features.DeviceSettings
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.NightRecordingSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.SettingValues
import club.touchtech.openmemeband.protocol.features.WatchFace
import club.touchtech.openmemeband.protocol.rules.AutomationEngine.Signal
import club.touchtech.openmemeband.service.WorkoutNotification
import club.touchtech.openmemeband.sounds.NightListening
import club.touchtech.openmemeband.tv.TvFeature
import java.io.File
import java.time.LocalDateTime
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Owns every band feature beyond the link itself, routes what the band sends to the right one,
 * and lets each push its state after login.
 */
class FeatureHub(private val context: Context, private val manager: BandManager) {
    internal val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> LogBook.w("Feature task failed", e) },
    )
    val store = FeatureSettings(context)
    val state: StateFlow<FeatureState> = store.state.stateIn(scope, SharingStarted.Eagerly, FeatureState())
    private val current: () -> FeatureState = { state.value }

    private val connection = manager.connection

    /** Answers that came before the band told its firmware; flushed once it has. */
    private val answers = mutableMapOf<String, Boolean>()

    /** What the band says and the end of its connection come on threads of their own, and are handled one at a time. */
    private val handling = Any()

    /** What the saved band has answered before, so features it doesn't offer stay hidden. */
    val support = BandSupport(
        context,
        scope,
        manager.settings.settings.map { it.band?.address },
        // Before the first connection only the name it was paired under says which band it is.
        combine(context.lastSeen.value, manager.settings.settings) { seen, saved -> seen.model ?: BandSupport.modelFromName(saved.band?.name, saved.band == null) },
        onAnswer = ::rememberAnswer,
    )
    val notifications = NotificationForwarder(
        context, connection, current, { title -> ruleLets(title) }, yes = { question, day -> WristClock.record(context, question, day, yes = true) }, seek = manager::lookSoon,
    )
    val calls = CallAlerts(context, connection, current, ::ruleLetsCall, seek = manager::lookNow)
    internal val rests = RestAlert(context, scope, notifications)
    val find = FindAndSilent(context, connection, scope, current)
    val settingMemory = SettingMemory(context, scope, manager.settings.settings.map { it.band?.address })
    internal val live = LiveNotices(
        context,
        scope,
        connection,
        current,
        notifications,
        lets = { title -> ruleLets(title, counts = false) },
        offered = { support.known.value[BandSupport.LIVE_NOTICES] == true },
        proved = { settingMemory.proved(PhoneSettings.LIVE_NOTICES) },
        seek = manager::lookSoon,
    )
    val weather = WeatherFeed(context, connection, scope, current, ::update, proved = { settingMemory.proved(BandListKeys.CITIES) })
    val moments = MomentNotes(context, scope, store::current)
    val music = MusicControl(context, connection, moments::onPlayer, current)
    val alarms = BandAlarms(connection, scope)
    val schedule = BandSchedule(connection, scope) { connection.capabilities.value?.tasks }
    val daysOff = DaysOffFeed(context, connection, scope, alarms.book, settingMemory)
    val phoneAlarm = PhoneAlarmClock(
        context,
        scope,
        ours = { find.phoneRinging.value },
        shade = ::shadeNow,
    )
    val alarmOnWrist = AlarmOnWrist(connection, scope, phoneAlarm.ringing, phoneAlarm::press, ::ownAlarmRings, ::alarmOver)
    val phoneUse = PhoneUseAnswers(context, connection, scope, proved = { settingMemory.proved(PhoneSettings.PHONE_USE) })
    val bandSettings = BandSettingsSync(connection, scope, support, settingMemory) { connection.capabilities.value }
    val pins = BandPins(connection, scope, bandSettings, settingMemory)
    val sensorProfiles = SensorProfileSwitch(context, scope, bandSettings, settingMemory) { context.lastSeen.value.value.bandKey }
    val icons = AppIcons(context, connection) { notifications.recentApps.value + state.value.allowedApps }
    val files = BandFiles(context, connection, scope, styleProved = { settingMemory.proved(BandListKeys.FACE_STYLE) }) { icons.busy }
    val bandApps = BandAppLink(connection, scope, files.apps)
    val photoFaces = PhotoFaces(context, scope)
    val navigation = MapsNavigation(context, bandApps, scope, current)
    val qrCodes = QrCodes(context, bandApps, scope)
    val tv = TvFeature(context, bandApps, scope, proved = { settingMemory.proved(TvFeature.PROOF) })

    /** Puts the face of the person's photos on the wrist. */
    fun installPhotoFace() = files.installMade(PhotoFaces.ID, former = photoFaces::tookThePlaceOf) { step ->
        if (BandListKeys.PHOTO_FACE !in settingMemory.records.value.proven) readingsFirst(step)
        step(R.string.photo_face_making)
        photoFaces.file() ?: throw BandFiles.Stop(context.getString(R.string.photo_face_no_photos))
    }

    /** Has the band show [face] again, which came with it and which it hides. It takes a face made here for that, although it should show nothing of it. */
    fun bringFaceBack(face: WatchFace, name: String) = files.bringBack(face, name, proved = { settingMemory.proved(BandListKeys.FACE_BACK) }) { step ->
        if (settingMemory.records.value.proven.none { it == BandListKeys.PHOTO_FACE || it == BandListKeys.FACE_BACK }) readingsFirst(step)
        step(R.string.photo_face_making)
        photoFaces.standIn(face)
    }

    /**
     * Nobody has seen a band with a face made by this app yet. One that brings the band down over and over ends in its emergency screen, where one of the
     * ways out erases what it keeps: so what it keeps comes over before the first one.
     */
    private suspend fun readingsFirst(step: (Int) -> Unit) {
        step(R.string.photo_face_readings)
        health.syncer.sync(background = false)
        health.syncer.awaitSync()
        val sync = health.syncer.status.value
        if (sync.interrupted || sync.deferredCount > 0) throw BandFiles.Stop(context.getString(R.string.photo_face_readings_missing))
    }

    /** The band's lists as it last sent them, kept while it is out of reach, whether a screen was open or not. Its alarms and tasks: [BandAlarms.last], [BandSchedule.lastTasks]. */
    val lastClocks = schedule.clocks.kept()
    val lastFaces = files.faces.kept()
    val lastApps = files.apps.kept()

    private fun <T : Any> StateFlow<T?>.kept(): StateFlow<T?> = filterNotNull().stateIn(scope, SharingStarted.Eagerly, null)

    val health = HealthHub(context, connection, scope)
    internal val pressureWeek = PressureReminder(context, scope, health, notifications)
    val traxk = TraxkBandApp(
        context, bandApps, scope, health.store, health.syncer.completedWithData,
        countsReps = state.map { it.countReps }.stateIn(scope, SharingStarted.Eagerly, FeatureState().countReps),
        proved = { settingMemory.proved(TraxkBandApp.COUNTED) },
    ) { health.syncer.sync(background = true, minGapMillis = TRAXK_SYNC_GAP_MS) }
    private val sleepToBand = SleepBandWriter(connection, health.store)
    internal val recordsToBand = RecordsBandWriter(context, connection, health.store)
    val calendar: CalendarFeed = CalendarFeed(context, connection, scope, current, ::calendarChanged)
    val automations: Automations = Automations(
        context,
        scope,
        trials = { context.lastSeen.value.value.bandKey?.let { TriggerTrialData.read(context, health.store, it) } },
        meetings = calendar::meetings,
        offer = { rule, screen -> AutomationNotifier.offer(context, rule, screen) },
    )
    val contacts = BandContacts(context, connection, scope, current) { !support.never(BandSupport.FAVOURITES) }
    val sos = EmergencyContacts(connection, scope, support)
    val cycle = CycleTracker(context, connection, scope) { cycleAllowed(state.value) }
    val camera = CameraRemoteSwitch(connection, scope, support)
    val bandState = BandStateFeed(
        connection,
        scope,
        onWorn = { worn ->
            note(WearLogStore, worn)
            if (worn != null) automations.on(Signal.Band(asleep = null, worn = worn))
        },
        onAsleep = { asleep, at ->
            note(SleepSignalStore, asleep, at)
            if (asleep != null) {
                automations.on(Signal.Band(asleep = asleep, worn = null))
                health.onAsleep(asleep)
            }
        },
    )

    /** What the phone's own microphone hears at night. It stops by itself in the morning, which the band helps to tell. */
    internal val nightSounds = NightListening(context, health.store, asleep = {
        bandState.look()
        bandState.state.value?.asleep
    })
    val misc = MiscSettingsFeed(connection, scope, settingMemory)
    val vibrations = VibrationPatterns(context, connection, scope) { edit, outcome -> settingMemory.noted(BandListKeys.VIBRATIONS, edit, outcome) }
    val widgets = WidgetsFeed(connection, scope)
    val screenshots = BandScreenshots(context, connection, scope, state, support)
    val usage = BandUsage(connection, health.store, scope, { connection.capabilities.value }, uploading = { files.busy || icons.busy }, proved = { settingMemory.proved(BandListKeys.USAGE) })

    internal val lifeModes = LifeModeSwitch(
        context,
        scope,
        alarms,
        sensorProfiles,
        here = { context.lastSeen.value.value.run { bandKey.takeIf { address != null && address == connection.readyAddress } } },
    ) { context.lastSeen.value.value.bandKey }

    /** The band doesn't tell when an alarm of its own rings, so this goes by the times it gave of them. */
    private fun ownAlarmRings(): Boolean = alarms.last.value?.let { Alarms.mayRingNear(it.alarms, alarms.readAt, LocalDateTime.now(), OWN_ALARM_S, daysOff.held.value) } == true

    private fun alarmOver(since: Long, end: WristRing) {
        LogBook.i("The phone's alarm on the wrist: ${end.name.lowercase()}")
        runCatching { WristRingStore.keep(context, since, end) }.onFailure { LogBook.w("Not kept how the alarm ended on the wrist", it) }
        if (end in SHOWED) settingMemory.proved(PhoneSettings.PHONE_ALARM)
    }

    /** An unreadable file must not keep notifications from the band. */
    private fun lifeModeSilences(): Boolean = runCatching { LifeModeStore.silences(context) }.getOrDefault(false)

    /**
     * Reads once more the lists and settings the band gives. All of them can be changed on the wrist, and it tells almost
     * nothing of that.
     */
    fun readAgain() {
        alarms.readAgain()
        schedule.readClocksAgain()
        schedule.readTasksAgain()
        files.readAgain()
        misc.readAgain()
        bandSettings.readAgain()
    }

    /** One at a time, in the order the band said it. */
    private val stateLogs = Dispatchers.IO.limitedParallelism(1)

    private fun note(log: BandStateLog, value: Boolean?, at: Long = System.currentTimeMillis() / 1000) {
        val band = context.lastSeen.value.value.bandKey ?: return
        val event = when (value) {
            true -> WearLog.Event.ON
            false -> WearLog.Event.OFF
            null -> WearLog.Event.UNKNOWN
        }
        scope.launch(stateLogs) { runCatching { log.record(context, band, event, at) } }
    }

    private fun ruleLets(title: String, counts: Boolean = true): Boolean = !lifeModeSilences() && rulesNow().lets(call = false, name = title, counts = counts)

    private fun ruleLetsCall(name: String?, nameKnown: Boolean): Boolean = rulesNow().lets(call = true, name = name, nameKnown = nameKnown)

    /** The rules, told first what changed for the wearer while the phone slept. */
    private fun rulesNow(): Automations = automations.also { bandState.look() }

    private fun calendarChanged() = automations.checkMeetings()

    private fun rememberAnswer(key: String, offered: Boolean) {
        synchronized(answers) { answers[key] = offered }
        saveAnswers()
    }

    /** Files the answers under this connection's firmware. A stored version could be from before an update. */
    private fun saveAnswers() {
        val info = (manager.link.value as? LinkState.Connected)?.info ?: return
        val model = info.model ?: return
        val firmware = info.firmware ?: return
        val batch = synchronized(answers) { answers.toMap().also { answers.clear() } }
        if (batch.isEmpty()) return
        scope.launch(Dispatchers.IO) { FirmwareAnswersStore.record(context, model, firmware, batch) }
    }

    private val ringerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (connection.isReady) find.sendSilentMode()
        }
    }

    /** When the phone's language changes, the band follows. */
    private val localeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (connection.isReady) syncLanguage()
        }
    }

    /** Until they are read, [state] tells what nobody chose: no app picked, no call to show. */
    private suspend fun settingsRead() {
        val saved = store.current()
        withTimeoutOrNull(SETTINGS_MS) { state.first { it == saved } }
    }

    /** Android lets the app see the phone's notifications, the ones in [shade]. */
    fun onShade(shade: () -> List<StatusBarNotification>?) {
        val since = notifications.sawUntil() // now: the next one may come before the settings do
        scope.launch {
            moments.look { shade()?.let { onShade(it) } }
            runCatching { phoneAlarm.onShade() }.onFailure { LogBook.w("The phone's alarm went unseen", it) }
            settingsRead()
            runCatching { shade()?.let(calls::onShade) }.onFailure { LogBook.w("The calls of other apps went unseen", it) }
            runCatching { shade()?.let(navigation::onShade) }.onFailure { LogBook.w("Navigation update failed", it) }
            lookAtLive(shade)
            notifications.catchUp(since) { shade()?.filterNot { it.key in live.keys } }
        }
    }

    /** What the phone's shade has now. Null when the app can't see it. */
    private fun shadeNow(): List<StatusBarNotification>? = BandNotificationListener.active?.let { runCatching { it.activeNotifications }.getOrNull()?.toList() }

    /** Tells [live] what is in the [shade], which it asks for itself: one that came after that, and before [live] is told, would seem to be gone. */
    private suspend fun lookAtLive(shade: () -> List<StatusBarNotification>?) {
        // Until it is read what the person chose, and which band it is, all cards would go, only to be put there again.
        settingsRead()
        support.bandRead()
        runCatching { synchronized(live) { live.onShade(shade()?.filterNot(navigation::isGuidance)) } }.onFailure { LogBook.w("Live notifications went unseen", it) }
    }

    /** The app was opened, the only moment a new permission is noticed. */
    fun onAppOpened() {
        // Room may have been made in the phone's settings a moment ago.
        scope.launch { Unsaved.tryAgain() }
        health.onAppOpened()
        calendar.onAppOpened()
        contacts.onAppOpened()
        moments.check()
    }

    /** The clock or the time zone changed: what waits for an hour of the day waits for that hour here. */
    fun onClockChanged() {
        // What a screen worked out from "today" and "at 23:44" was for the old zone.
        PhoneZone.follow()
        PhoneDay.follow()
        health.store.notifyChanged()
        runCatching {
            WristClock.check(context)
            SleepBriefing.schedule(context, DailyWork.Change.CLOCK)
            BandSyncPlan.schedule(context, DailyWork.Change.CLOCK)
            NoteNotice.schedule(context, DailyWork.Change.CLOCK)
            DailySummary.schedule(context, DailyWork.Change.CLOCK)
        }.onFailure { LogBook.w("Not rescheduled after a clock change", it) }
        pressureWeek.check()
        runCatching { calendar.onClockChanged() }.onFailure { LogBook.w("Calendar sync failed", it) }
    }

    /** Sends the phone's language if it differs from what we last sent, or if nothing says how that went. */
    private fun syncLanguage() {
        val code = bandSettings.phoneLanguage()
        val went = settingMemory.records.value.deliveries[LANGUAGE]?.outcome ?: SettingOutcome.NO_REPLY
        if (code == state.value.bandLanguage && went != SettingOutcome.NO_REPLY) return
        sendLanguage()
    }

    /** Sends the phone's language now; false when not connected. The band has no read for it. */
    fun sendLanguage(): Boolean {
        val code = bandSettings.matchPhoneLanguage() ?: return false
        settingMemory.delivered(LANGUAGE)
        update { it.copy(bandLanguage = code) }
        return true
    }

    /** Sends the saved profile and goals (never anything before the user has saved one). */
    fun sendProfile(): Boolean {
        val profile = state.value.profile ?: return false
        return connection.send(DeviceSettings.userInfo(profile), "profile and goals").also { if (it) settingMemory.delivered(PROFILE) }
    }

    /** Sends last night to the band, when the user wants it and this band has a use for it. */
    private suspend fun sendNight() {
        if (state.value.sendSleepToBand && !support.never(BandSupport.SLEEP_BACK)) sleepToBand.send()
    }

    /** Tells the band the records of the workouts, when the user wants it. */
    private suspend fun sendRecords() = withContext(Dispatchers.IO) {
        runCatching { if (state.value.sendRecordsToBand && recordsToBand.send()) settingMemory.delivered(PhoneSettings.SEND_RECORDS) }
            .onFailure { LogBook.w("Records not sent to the band", it) }
    }

    /** Whether [change] can be taken back: it replaced a known value, and nothing has changed it since. */
    fun canUndo(change: SettingChange): Boolean {
        val before = change.before ?: return false
        if (before == change.after || change.outcome == SettingOutcome.WAITING || change.outcome == SettingOutcome.REFUSED) return false
        PhoneSettings.byKey[change.key]?.let { return it.get(state.value) == change.after }
        if (change.key == BandSettingsSync.IRREGULAR_RHYTHM) {
            // The band doesn't tell it, so it is the last choice that counts. It goes out with the settings the band has now.
            return SettingKind.HEART_RATE in bandSettings.values.value && settingMemory.records.value.chosen(change.key) == change.after
        }
        SettingKind.entries.firstOrNull { BandSupport.setting(it) == change.key }?.let { kind ->
            if (!BandSupport.putsBack(change.key, support.known.value)) return false
            val now = bandSettings.values.value[kind] ?: return false
            return SettingValues.same(kind, now, change.after.hexToByteArray())
        }
        return misc.isNow(change.key, change.after)
    }

    /** Puts back what [change] replaced. False when it can't: see [canUndo]. */
    fun undo(change: SettingChange): Boolean {
        val before = change.before?.takeIf { canUndo(change) } ?: return false
        PhoneSettings.byKey[change.key]?.let { setting ->
            update { setting.set(it, before) }
            // The band's list of replies holds this one's entry.
            if (change.key == PhoneSettings.ANSWER) calls.syncAnswerEntry(before.toBoolean(), force = true)
            return true
        }
        if (change.key == BandSettingsSync.IRREGULAR_RHYTHM) return bandSettings.writeRhythm(before.toBoolean())
        SettingKind.entries.firstOrNull { BandSupport.setting(it) == change.key }?.let { return bandSettings.write(it, before.hexToByteArray()) }
        return misc.write(change.key, before)
    }

    /**
     * The band never says whether it checks for an irregular rhythm, and its yes to being asked is no proof. One that it noticed
     * afterwards is.
     */
    private fun proveRhythmCheck() {
        val key = BandSettingsSync.IRREGULAR_RHYTHM
        if (key in settingMemory.records.value.proven) return
        val (band, choice) = settingMemory.takenBy(key)?.takeIf { (_, choice) -> choice.what.toBoolean() } ?: return
        if (health.store.noticed(BandAlertKind.IRREGULAR_RHYTHM, health.store.bandNumber(band), choice.sentAt / 1000)) settingMemory.proved(key, band)
    }

    fun start() {
        Unsaved.start(scope)
        KeptPreferences.start(scope)
        calls.start()
        scope.launch {
            settingsRead()
            calls.askPhone()
        }
        scope.launch(Dispatchers.IO) {
            val s = store.current()
            // One without a moment of its own is counted from the day of the installation, which says nothing of when it was true.
            val weight = s.weights.typed?.takeIf { it.at != context.installed.firstInstallTime / 1000 }
            TypedBodyStore.begin(context, weight?.let { it.kg to it.at }, s.profile?.heightCm, System.currentTimeMillis() / 1000)
        }
        find.start()
        moments.start(store.state.map { it.moments })
        music.start()
        ContextCompat.registerReceiver(
            context,
            ringerReceiver,
            IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION),
            ContextCompat.RECEIVER_EXPORTED,
        )
        ContextCompat.registerReceiver(context, localeReceiver, IntentFilter(Intent.ACTION_LOCALE_CHANGED), ContextCompat.RECEIVER_EXPORTED)
        phoneAlarm.start(state.map { it.phoneAlarm })
        alarmOnWrist.start(state.map { it.phoneAlarm })
        phoneUse.start(state.map { it.phoneUseAtBedtime })
        EveningWatch(context, scope, alarms, daysOff.held).start()
        manager.addReporter(::report)
        // What was stored before bands were told apart came from the one that is paired now: it gets the first number.
        scope.launch(Dispatchers.IO) { manager.settings.settings.first().band?.let { health.store.bandNumber(it.address) } }
        health.rhythmOnWrist = { id, notice -> if (support.never(BandSupport.RHYTHM_NOTICE)) notifications.tell(id, notice) }
        health.start()
        scope.launch(Dispatchers.IO) { health.store.changes.collect { runCatching { proveRhythmCheck() }.onFailure { LogBook.w("Looking for a noticed rhythm failed", it) } } }
        screenshots.start()
        usage.start()
        calendar.start()
        contacts.start()
        automations.start()
        scope.launch(Dispatchers.IO) { runCatching { WristClock.check(context) }.onFailure { LogBook.w("Daily questions not scheduled", it) } }
        pressureWeek.start()
        scope.launch {
            connection.ready.collect {
                synchronized(handling) { automations.on(Signal.Linked) }
                automations.checkTrials()
            }
        }
        health.maxHeartRate = { state.value.profile?.maxHeartRate }
        WorkoutNotification(context, scope) { state.value.profile?.maxHeartRate }.start(health.workout, connection.state)
        scope.launch {
            var going = false
            // Out of reach nobody knows (null), and the rule goes on. Back in contact it has to be told again that the workout does.
            health.workout.map { if (it.lostAt != null) null else it.running }.distinctUntilChanged().collect { goes ->
                goes?.let { automations.on(Signal.Workout(it)) }
                if (going && goes == false) rests.stop()
                going = goes != false
            }
        }
        scope.launch { StrengthLogStore.changes.drop(1).collect { rests.check() } }
        scope.launch { health.liveUpdates.collect { live -> live.heartRate?.takeIf { it > 0 }?.let { automations.on(Signal.Heart(it, live.steps)) } } }
        scope.launch { state.map { it.navOn }.distinctUntilChanged().collect { on -> if (!on) navigation.stop() } }
        scope.launch {
            // What is changed holds at once for what is on the wrist already. So does another band, which may have no such cards.
            combine(state, support.known) { s, known -> listOf(s.liveNotices, s.notificationsOn, s.allowedApps, s.appRules, s.emojiNames, known[BandSupport.LIVE_NOTICES]) }
                .distinctUntilChanged().collect { lookAtLive(::shadeNow) }
        }
        scope.launch { health.syncer.completedWithData.collect { automations.checkTrials() } }
        health.recordings.onRead = { band -> settingMemory.proved(RecordingSyncer.PROOF, band) }
        // A file kept from another band may be read again meanwhile.
        health.syncer.onLight = { number -> connection.readyAddress?.takeIf { health.store.bandNumber(it) == number }?.let { settingMemory.proved(LightCalc.PROOF, it) } }
        health.cpap.onProof = { settingMemory.provedApart(MyAirSyncer.PROOF) }
        health.airSense.onProof = { settingMemory.provedApart(AirSenseReader.PROOF) }
        health.omron.values.forEach { it.onProof = settingMemory::provedApart }
        health.omronWatch.values.forEach { it.start() }
        scope.launch {
            // Null while out of reach: the band is heard again each time it comes back.
            bandSettings.values.map { all -> all[SettingKind.NIGHT_RECORDING]?.let { NightRecordingSettings.read(it).enabled } }
                .distinctUntilChanged().filterNotNull().collect(health.recordings::onSwitch)
        }
        scope.launch(Dispatchers.IO) {
            health.syncer.completedWithData.collect { runCatching { SentinelMorning.check(context, health.store) }.onFailure { LogBook.w("Morning check failed", it) } }
        }
        // 0.0.16 kept a phone copy of the band's to-dos; the band is the only store now. And a card that asked for a star counted days.
        scope.launch {
            listOf("todos.json", "todos.json.tmp").forEach { File(context.filesDir, it).delete() }
            context.deleteSharedPreferences("star_nudge")
        }

        scope.launch {
            connection.incoming.collect { event ->
                synchronized(handling) {
                    runCatching { dispatch(event) }.onFailure { LogBook.w("Handling ${event.javaClass.simpleName} failed", it) }
                    // It was still on its way as the connection ended. What it asked for is done; what it told of the band is over.
                    if (!connection.isReady) forget()
                }
            }
        }
        scope.launch {
            connection.ready.collect {
                // Give the band a moment after login; it sends its own burst of requests first.
                delay(POST_LOGIN_DELAY_MS)
                runCatching { calls.onReady() }.onFailure { LogBook.w("Calls went unseen", it) } // first: a phone rings for half a minute
                runCatching { weather.onReady() }.onFailure { LogBook.w("Weather setup failed", it) }
                runCatching { find.sendSilentMode() }
                runCatching { alarms.refresh() }
                runCatching { schedule.refresh() }
                runCatching { bandApps.onReady(); navigation.onBandInReach() }
                runCatching { files.refresh() }
                // The camera read goes after the settings, which are read one at a time: see there.
                runCatching {
                    bandSettings.refreshAll {
                        runCatching { camera.onReady() }
                        runCatching { bandState.onReady() }
                        runCatching { misc.onReady() }
                    }
                }
                runCatching { notifications.onReady() }
                runCatching { live.onReady() }.onFailure { LogBook.w("Live notifications not sent", it) }
                runCatching { sendProfile() }
                runCatching { syncLanguage() }
                runCatching { calendar.onReady() }.onFailure { LogBook.w("Calendar sync failed", it) }
                runCatching { contacts.onReady() }.onFailure { LogBook.w("Contacts sync failed", it) }
                runCatching { sos.onReady() }.onFailure { LogBook.w("SOS read failed", it) }
                runCatching { cycle.onReady() }.onFailure { LogBook.w("Cycle sync failed", it) }
                sendRecords()
            }
        }
        scope.launch { connection.ready.collect { launch { screenshots.onReady() } } }
        scope.launch {
            manager.link.collect {
                if (it is LinkState.Connected) saveAnswers() else synchronized(handling) { forget() }
            }
        }
        scope.launch {
            // Refresh while connected; the band also asks on its own (10/3).
            while (true) {
                delayWithSleep(WEATHER_CHECK_MS)
                if (connection.isReady) weather.keepFresh()
            }
        }
        scope.launch {
            // Weather cities or units changed (follow mode moves the main one too): redo the band setup right away.
            state.distinctUntilChangedBy { listOf(it.weatherOn, it.weatherPlace, it.weatherCities, it.fahrenheit) }.drop(1).collect {
                // onReady re-reads the band's list; its answer triggers one push (fetching the cities that are new).
                if (connection.isReady) weather.onReady()
            }
        }
    }

    init {
        scope.launch { calls.saves.collect { settingMemory.noted(BandListKeys.REPLIES, ListEdit.SAVE, it) } }
        scope.launch(stateLogs) {
            runCatching { context.lastSeen.value.value.bandKey?.let { bandState.resume(SleepSignalStore.list(context, it)) } }
            listOf(WearLogStore, SleepSignalStore).forEach { runCatching { it.closeOpen(context) } }
        }
        scope.launch {
            // Straight from the store: the shared state starts with defaults, which nobody chose.
            var last: FeatureState? = null
            store.state.collect { now ->
                last?.let { old ->
                    PhoneSettings.all.forEach { p ->
                        val before = p.get(old)
                        val after = p.get(now)
                        if (before != after) settingMemory.changedOnPhone(p.key, before, after)
                    }
                }
                last = now
            }
        }
        scope.launch {
            state.distinctUntilChangedBy { it.calendarOn to it.emojiNames }.drop(1).collect { calendar.refresh() }
        }
        scope.launch {
            state.distinctUntilChangedBy { it.favouritesOn }.drop(1).collect { contacts.refresh() }
        }
        scope.launch {
            state.distinctUntilChangedBy { it.musicOn }.drop(1).collect { music.onSwitched() }
        }
        scope.launch {
            health.syncer.completedWithData.collect { sendNight() }
        }
        scope.launch {
            // Last night may be the one the user just corrected.
            merge(SleepAdjustmentsStore.changes.drop(1), SleepMarksStore.changes.drop(1)).collect { sendNight() }
        }
        scope.launch { health.syncer.completedWithData.collect { screenshots.request() } }
        scope.launch { health.syncer.completedWithData.collect { usage.onSynced() } }
        scope.launch { health.syncer.completedWithData.collect { moments.onSynced() } }
        scope.launch {
            state.distinctUntilChangedBy { it.sendSleepToBand }.drop(1).collect { sendNight() }
        }
        scope.launch {
            // A sync brought a workout, one was left out or counts again, or the user has just asked for it.
            merge(health.syncer.completedWithData, RecordsStore.changes.drop(1), state.distinctUntilChangedBy { it.sendRecordsToBand }.drop(1)).collect { sendRecords() }
        }
        scope.launch(Dispatchers.IO) {
            // Someone stepped on a scale that this phone reads, or whose app writes to Health Connect: that is their weight now, in the profile and so on the band.
            combine(health.others.state.map { it.version }.distinctUntilChanged(), health.store.changes) { _, _ -> }.collect {
                val allowed = health.store.externalRead("weight") != null
                val last = health.store.weighings(limit = 20, others = allowed).firstOrNull()
                if (last != store.current().weights.measured) store.update {
                    val known = allowed || omronSource(it.weights.measured?.app) != null
                    (if (known) it else it.copy(weights = it.weights.own())).withMeasuredWeight(last)
                }
            }
        }
        scope.launch {
            // Profile edited in the app: send it right away.
            state.distinctUntilChangedBy { it.profile }.drop(1).collect { if (connection.isReady) sendProfile() }
        }
        scope.launch {
            // Profile no longer male: cycle tracking may send again (it stops by itself the other way).
            state.distinctUntilChangedBy { cycleAllowed(it) }.drop(1).collect { if (cycleAllowed(it) && connection.isReady) cycle.onReady() }
        }
    }

    /**
     * Developer probe for the display settings the Band 10 doesn't answer: logs the capability word
     * and reads always-on display, raise to wake and sleep mode again, one at a time. Codes only.
     */
    fun probeDisplay(): Boolean {
        if (!connection.isReady) return false
        val caps = connection.capabilities.value
        LogBook.i("Probe: capabilities ${caps ?: "none"}; always-on display bit ${caps?.alwaysOnDisplay ?: "unknown"}, tasks bit ${caps?.tasks ?: "unknown"}")
        bandSettings.probe(listOf(SettingKind.ALWAYS_ON_DISPLAY, SettingKind.RAISE_TO_WAKE, SettingKind.SLEEP_MODE))
        return true
    }

    /** The change is in line to be saved before this returns, so two asked one right after the other are saved in that order. */
    fun update(change: (FeatureState) -> FeatureState) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { store.update(change) }
    }

    /**
     * The band is out of reach, and nothing that it told holds any more. On a busy phone it can be back before this runs. Most begin with it only
     * [POST_LOGIN_DELAY_MS] after the login; [health] and the rules begin at once, and aren't ended by a loss from before.
     */
    internal fun forget() {
        synchronized(answers) { answers.clear() }
        weather.onDisconnected()
        alarms.onDisconnected()
        daysOff.onDisconnected()
        schedule.onDisconnected()
        files.onDisconnected()
        bandApps.onDisconnected()
        tv.wrist.onDisconnected()
        bandSettings.onDisconnected()
        pins.onDisconnected()
        icons.reset()
        health.onDisconnected()
        sleepToBand.onDisconnected()
        recordsToBand.onDisconnected()
        phoneUse.onDisconnected()
        calendar.onDisconnected()
        contacts.onDisconnected()
        sos.onDisconnected()
        cycle.onDisconnected()
        camera.onDisconnected()
        bandState.onDisconnected()
        if (!connection.isReady) automations.on(Signal.Unlinked)
        misc.onDisconnected()
        vibrations.onDisconnected()
        widgets.onDisconnected()
        screenshots.onDisconnected()
        usage.onDisconnected()
        settingMemory.onDisconnected()
    }

    private fun dispatch(event: Incoming) {
        when (event) {
            is Incoming.DismissedOnBand -> {
                live.onBand(event)
                notifications.onBand(event)
            }
            is Incoming.OpenOnPhone -> notifications.onBand(event)
            is Incoming.UploadAnswer -> if (files.awaitingUploadAnswer) files.onBand(event) else icons.onBand(event)
            is Incoming.IconRequest -> if (files.busy) LogBook.i("Skipped an icon request during a face/app upload") else icons.onBand(event)
            is Incoming.IconQuery -> icons.onBand(event)
            Incoming.UploadCancelled, is Incoming.FaceList, is Incoming.FaceAnswer, is Incoming.FacePrepared, is Incoming.FaceInstalled,
            is Incoming.AppList -> {
                files.onBand(event)
                bandApps.onBand(event)
                navigation.onBandInReach()
            }
            is Incoming.FaceEdited, is Incoming.AppPrepared, is Incoming.AppChanged -> files.onBand(event)
            is Incoming.AppStatusRequest, is Incoming.AppMessage -> bandApps.onBand(event)
            Incoming.RejectCall, Incoming.MuteCall, is Incoming.SmsReply, is Incoming.CannedReplies -> calls.onBand(event)
            Incoming.BandFound, is Incoming.FindPhone, Incoming.SilentModeQuery, is Incoming.SilentModeSet ->
                find.onBand(event)
            is Incoming.WeatherRequest, is Incoming.WeatherLocations -> weather.onBand(event)
            Incoming.MusicRequest, is Incoming.MediaButton -> music.onBand(event)
            is Incoming.AlarmList, is Incoming.AlarmsChanged -> alarms.onBand(event)
            is Incoming.WorldClockList, is Incoming.WorldClocksChanged, is Incoming.TaskList, is Incoming.TasksChanged, is Incoming.TaskMarked ->
                schedule.onBand(event)
            is Incoming.ListRefused -> {
                LogBook.w("Band refused to send its ${event.list.name.lowercase()} (status ${event.status})")
                alarms.onBand(event)
                schedule.onBand(event)
                files.onBand(event)
            }
            is Incoming.EmergencyInfo, is Incoming.EmergencyChanged, is Incoming.SosHelp, Incoming.SosHelpEnded -> sos.onBand(event)
            is Incoming.CycleRecords -> cycle.onBand(event)
            is Incoming.Ignored -> Unit // read and left unanswered on purpose, see the specs
            is Incoming.VibrationList, is Incoming.VibrationPlayed, is Incoming.VibrationChanged -> vibrations.onBand(event)
            is Incoming.WidgetCatalogue -> widgets.onBand(event)
            is Incoming.Setting -> {
                pins.onBand(event)
                bandSettings.onBand(event)
            }
            is Incoming.Ack -> {
                // First, for the next one asks the band what it has now.
                pins.onBand(event)
                bandSettings.onBand(event)
                camera.onBand(event)
                misc.onBand(event)
                calls.onBand(event)
                widgets.onBand(event)
                daysOff.onBand(event)
                health.onBand(event)
                alarmOnWrist.onBand(event)
                if (event.type == 8 && event.subtype == 0) settingMemory.acknowledged(PROFILE, event.status ?: 0)
                if (event.type == 8 && event.subtype == 52) settingMemory.acknowledged(PhoneSettings.SEND_RECORDS, event.status ?: 0)
                if (event.type == 2 && event.subtype == 6) settingMemory.acknowledged(LANGUAGE, event.status ?: 0)
                if (event.status != null && event.status != 0) LogBook.w("Band answered ${event.type}/${event.subtype} with status ${event.status}")
            }
            is Incoming.HolidayCalendarRequest -> daysOff.onBand(event)
            is Incoming.PhoneAlarmAnswer -> alarmOnWrist.onBand(event)
            is Incoming.PhoneUseAsked -> {
                phoneUse.onBand(event.ask)
                bandState.onBand(event.ask)
            }
            is Incoming.BandState -> bandState.onBand(event)
            is Incoming.Misc -> misc.onBand(event)
            Incoming.ScreenshotPermissionQuery -> screenshots.onPermissionQuery()
            is Incoming.ActivityFileIds, is Incoming.StudyFileIds, is Incoming.Realtime, is Incoming.Workout -> health.onBand(event)
            is Incoming.ContactLookup -> contacts.onBand(event)
            is Incoming.CameraRemoteState -> camera.onBand(event)
        }
    }

    private fun report(): List<String> =
        notifications.report() + live.report() + calls.report() + find.report() + weather.report() + music.report() + alarms.report() + daysOff.report() + phoneAlarm.report() + phoneUse.report() + schedule.report() + icons.report() + files.report() + bandApps.report() + navigation.report() + qrCodes.report() + traxk.report() + tv.report() + bandSettings.report() + pins.report() + health.report() +
            calendar.report() + contacts.report() + sos.report() + cycle.report() + camera.report() + bandState.report() + misc.report() + vibrations.report() + widgets.report() + screenshots.report() + usage.report() + support.report() + automations.report() + moments.report() +
            listOf("Profile saved: ${state.value.profile != null}; band language last sent: ${state.value.bandLanguage ?: "never"}")

    companion object {
        /** What the band has no read for, in [SettingRecords.deliveries]. */
        const val PROFILE = "profile"
        const val LANGUAGE = "language"

        /** A Band 10 takes these without a word (docs/protocol/spec-band-settings-extra.md §10 and §13), so its silence is no problem. */
        val UNCONFIRMED = setOf(PROFILE, LANGUAGE, PhoneSettings.SEND_RECORDS)

        /** Cycle tracking shows and sends unless the saved profile says male (1). */
        fun cycleAllowed(state: FeatureState): Boolean = state.profile?.sex != MALE

        private const val MALE = 1
        private const val TRAXK_SYNC_GAP_MS = 5 * 60_000L
        private const val POST_LOGIN_DELAY_MS = 1_500L

        /** How long [state] may take to follow the store, which is a moment. */
        private const val SETTINGS_MS = 1_000L
        private const val WEATHER_CHECK_MS = 5 * 60_000L

        /** An alarm of the band's own is on its screen for a minute, and the two clocks may differ by some seconds. */
        private const val OWN_ALARM_S = 90L

        /** What only comes of an alarm that the band did ring. */
        private val SHOWED = setOf(WristRing.UNTOUCHED, WristRing.OFF, WristRing.SNOOZED, WristRing.WENT_ON, WristRing.NO_SNOOZE)
    }
}
