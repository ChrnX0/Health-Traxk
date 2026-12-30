package club.touchtech.openmemeband.data

import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import club.touchtech.openmemeband.protocol.activity.ActivitySync
import club.touchtech.openmemeband.protocol.activity.LiveWorkout
import club.touchtech.openmemeband.protocol.activity.PhoneFix
import club.touchtech.openmemeband.protocol.activity.PhoneNumbers
import club.touchtech.openmemeband.protocol.activity.StudyFileId
import club.touchtech.openmemeband.protocol.activity.StudySync
import club.touchtech.openmemeband.protocol.activity.WorkoutOrder
import club.touchtech.openmemeband.protocol.cycle.CycleSettings
import club.touchtech.openmemeband.protocol.cycle.Period
import club.touchtech.openmemeband.protocol.features.AlarmRepeat
import club.touchtech.openmemeband.protocol.features.Alarms
import club.touchtech.openmemeband.protocol.features.Alerts
import club.touchtech.openmemeband.protocol.features.AodSettings
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.BandContact
import club.touchtech.openmemeband.protocol.features.BandMenu
import club.touchtech.openmemeband.protocol.features.BandNotification
import club.touchtech.openmemeband.protocol.features.BandPin
import club.touchtech.openmemeband.protocol.features.CalendarEntry
import club.touchtech.openmemeband.protocol.features.CalendarSync
import club.touchtech.openmemeband.protocol.features.CameraRemote
import club.touchtech.openmemeband.protocol.features.CurrentWeather
import club.touchtech.openmemeband.protocol.features.CycleReminders
import club.touchtech.openmemeband.protocol.features.CycleSync
import club.touchtech.openmemeband.protocol.features.DailyWeather
import club.touchtech.openmemeband.protocol.features.DataUpload
import club.touchtech.openmemeband.protocol.features.DayTime
import club.touchtech.openmemeband.protocol.features.DeviceSettings
import club.touchtech.openmemeband.protocol.features.DeviceState
import club.touchtech.openmemeband.protocol.features.EmergencySos
import club.touchtech.openmemeband.protocol.features.FaceLook
import club.touchtech.openmemeband.protocol.features.FaceSlot
import club.touchtech.openmemeband.protocol.features.FaceStyle
import club.touchtech.openmemeband.protocol.features.GoalAlertSettings
import club.touchtech.openmemeband.protocol.features.GoalsShown
import club.touchtech.openmemeband.protocol.features.HeartRateSettings
import club.touchtech.openmemeband.protocol.features.HolidayCalendar
import club.touchtech.openmemeband.protocol.features.HolidayYear
import club.touchtech.openmemeband.protocol.features.HourlyWeather
import club.touchtech.openmemeband.protocol.features.Icons
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.IrregularRhythmSettings
import club.touchtech.openmemeband.protocol.features.LightMovementSettings
import club.touchtech.openmemeband.protocol.features.LiveNotice
import club.touchtech.openmemeband.protocol.features.LiveWords
import club.touchtech.openmemeband.protocol.features.MiscSettings
import club.touchtech.openmemeband.protocol.features.Music
import club.touchtech.openmemeband.protocol.features.NightModeSettings
import club.touchtech.openmemeband.protocol.features.NightRecordingSettings
import club.touchtech.openmemeband.protocol.features.NotificationRef
import club.touchtech.openmemeband.protocol.features.NowPlaying
import club.touchtech.openmemeband.protocol.features.OffWristLock
import club.touchtech.openmemeband.protocol.features.PhoneAlarm
import club.touchtech.openmemeband.protocol.features.PhoneUse
import club.touchtech.openmemeband.protocol.features.Phonebook
import club.touchtech.openmemeband.protocol.features.PlayState
import club.touchtech.openmemeband.protocol.features.QuickApps
import club.touchtech.openmemeband.protocol.features.RaiseToWakeSettings
import club.touchtech.openmemeband.protocol.features.ScreenOnSettings
import club.touchtech.openmemeband.protocol.features.Screenshots
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.SleepDiaryReminder
import club.touchtech.openmemeband.protocol.features.SleepModeSettings
import club.touchtech.openmemeband.protocol.features.SleepToBand
import club.touchtech.openmemeband.protocol.features.SleepTrackingSettings
import club.touchtech.openmemeband.protocol.features.SpO2Frequency
import club.touchtech.openmemeband.protocol.features.SpO2Settings
import club.touchtech.openmemeband.protocol.features.SportBests
import club.touchtech.openmemeband.protocol.features.StandingPause
import club.touchtech.openmemeband.protocol.features.StandingSettings
import club.touchtech.openmemeband.protocol.features.StressSettings
import club.touchtech.openmemeband.protocol.features.TaskDraft
import club.touchtech.openmemeband.protocol.features.TaskRepeat
import club.touchtech.openmemeband.protocol.features.Tasks
import club.touchtech.openmemeband.protocol.features.UsageRecord
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.protocol.features.Vibration
import club.touchtech.openmemeband.protocol.features.VibrationSegment
import club.touchtech.openmemeband.protocol.features.VibrationStrength
import club.touchtech.openmemeband.protocol.features.VitalitySettings
import club.touchtech.openmemeband.protocol.features.WatchFace
import club.touchtech.openmemeband.protocol.features.Watchfaces
import club.touchtech.openmemeband.protocol.features.Weather
import club.touchtech.openmemeband.protocol.features.WeatherLocation
import club.touchtech.openmemeband.protocol.features.WeatherMeta
import club.touchtech.openmemeband.protocol.features.WidgetList
import club.touchtech.openmemeband.protocol.features.WorkoutHeartRateAlert
import club.touchtech.openmemeband.protocol.features.WorkoutList
import club.touchtech.openmemeband.protocol.features.WorldClocks
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.lang.reflect.Modifier
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.jar.JarFile

/**
 * Every message the app knows how to make, with the least and the most that it lets through, read as a Band 10 reads it. The band drops a
 * whole message, and says nothing, for one number too large or one missing field: docs/protocol/spec-message-formats.md.
 */
class EverythingTheAppSaysTest {
    private val long = "Reunião com a equipe 🏃‍♀️ às 15h, na sala do fundo. ".repeat(40)
    private val texts = listOf("", "Corrida", long)

    /** The band's own numbers for its things, which the app says back as they came. */
    private val ids = listOf(0, 1, Int.MAX_VALUE, Int.MIN_VALUE, -1)
    private val yesNo = listOf(true, false)
    private val rome = ZoneId.of("Europe/Rome")
    private val now = LocalDateTime.of(2026, 12, 25, 7, 30)
    private val today: LocalDate = now.toLocalDate()
    private val seconds = listOf(0L, 1_797_000_000L, 0xFFFF_FFFFL)
    private val offsets = listOf(ZoneOffset.ofHours(-12), ZoneOffset.UTC, ZoneOffset.ofHoursMinutes(5, 45), ZoneOffset.ofHours(14))
    private val morning = DayTime(0, 0)
    private val night = DayTime(23, 59)
    private val contacts = texts.map { BandContact(it, "+55 11 99999-0000") } + List(20) { BandContact("Ana", "") }

    private val alarms = AlarmRepeat.entries.flatMap { repeat ->
        ids.map { BandAlarm(it, 23, 59, repeat, days = 0x7F, enabled = true, smart = true, rawRepeat = 255) } + BandAlarm(1, 0, 0, repeat, days = 0, enabled = false, smart = false, rawRepeat = 0)
    }
    private val drafts = TaskRepeat.entries.flatMap { repeat -> texts.flatMap { title -> listOf(null, Instant.EPOCH, now.toInstant(ZoneOffset.UTC)).map { TaskDraft(title, it, repeat, days = 0x7F) } } }
    private val tasks = yesNo.flatMap { all -> (told(17, 14, 19, 10, all = all) as Incoming.TaskList).tasks }
    private val setups = yesNo.map { all -> (told(21, 0, 23, 1, all = all) as Incoming.EmergencyInfo).setup!! }
    private val rhythms = listOf(
        listOf(VibrationSegment(1)),
        List(Vibration.MAX_SEGMENTS) { VibrationSegment(200, VibrationStrength.entries.getOrNull(it % 4)) },
        listOf(VibrationSegment(Vibration.MAX_SEGMENT_MS), VibrationSegment(Vibration.MAX_SEGMENT_MS)),
    )
    private val faces = listOf(FaceLook(), FaceLook(true, "Style 1", listOf(FaceSlot("a", "steps", 255), FaceSlot(long, long, null)), colour = 1)).map { WatchFace("123456789012", long, current = true, canRemove = true, look = it) }
    private val apps = listOf(null, ByteArray(0), ByteArray(20) { it.toByte() }).map { BandApp("com.example.app", long, versionCode = -1, canRemove = true, fingerprint = it) }
    private val places = texts.map { WeatherLocation("-23.5,-46.6", it) }
    private val metas = offsets.flatMap { offset -> places.map { WeatherMeta(OffsetDateTime.of(now, offset), it, isCurrentLocation = true) } }
    private val periods = listOf(emptyList(), listOf(Period(today, null)), List(12) { today.minusDays(28L * it) }.map { Period(it, it.plusDays(4), updated = 0xFFFF_FFFFL) })
    private val cycles = yesNo.map { CycleSettings(periodDays = 15, cycleDays = 60, predictions = it) }
    private val reminders = listOf(null, CycleReminders(), CycleReminders(0, 0, 0), CycleReminders(14, 14, 14))
    private val files = listOf(-48, 0, 56).map { ActivityFileId(0xFFFF_FFFFL, it, version = 255, type = 1, subtype = 31, detailType = 3) }
    private val levels = listOf(LiveWorkout.ACCURACY_LOW, LiveWorkout.ACCURACY_MEDIUM, LiveWorkout.ACCURACY_HIGH, LiveWorkout.ACCURACY_UNKNOWN)
    private val study = StudyFileId(0xFFFF_FFFFL, 56, version = 255, type = 63, part = 3, study = 0xFFFF_FFFFL)

    /** What the app says to other models, and why a Band 10 with firmware 3.2.7 skips it. */
    private val forOtherModels = mapOf(
        // It has no choice of showing what an alert says while the wrist is down.
        "MiscSettings.writeNotifications" to setOf("4.35.1.4 isn't known"),
        // It sends no picture of its screen.
        "Screenshots.permissionGranted" to setOf("4.74 isn't known"),
    )

    private val said: Map<String, List<ByteArray>> = mapOf(
        "ActivitySync.ack" to files.map(ActivitySync::ack),
        "ActivitySync.pastIds" to listOf(ActivitySync.pastIds()),
        "ActivitySync.realtime" to yesNo.map(ActivitySync::realtime),
        "ActivitySync.request" to listOf(emptyList(), files, List(500) { files[0] }).map(ActivitySync::request),
        "ActivitySync.todayIds" to yesNo.map(ActivitySync::todayIds),
        "Alarms.create" to alarms.map(Alarms::create),
        "Alarms.delete" to listOf(emptyList(), ids, List(500) { it }).map(Alarms::delete),
        "Alarms.edit" to alarms.map(Alarms::edit),
        "Alarms.listRequest" to listOf(Alarms.listRequest()),
        "Alarms.setEnabled" to alarms.flatMap { alarm -> yesNo.map { Alarms.setEnabled(alarm, it) } },
        "Alerts.callEnded" to listOf(Alerts.callEnded()),
        "Alerts.cannedRepliesRequest" to listOf(Alerts.cannedRepliesRequest()),
        "Alerts.dismiss" to listOf(emptyList(), ids.flatMap { id -> texts.map { NotificationRef(id, it, it) } + NotificationRef(id, "phone") }).map(Alerts::dismiss),
        "Alerts.findBand" to yesNo.map(Alerts::findBand),
        "Alerts.findPhoneStopped" to listOf(Alerts.findPhoneStopped()),
        "Alerts.iconAvailable" to texts.map(Alerts::iconAvailable),
        "Alerts.incomingCall" to (texts + null).flatMap { text -> yesNo.map { Alerts.incomingCall(text, text, now, repliesAllowed = it) } },
        "Alerts.live" to ids.flatMap { id ->
            texts.flatMap { text ->
                listOf(null, Int.MIN_VALUE, 0, 45, 100, Int.MAX_VALUE).flatMap { percent ->
                    yesNo.map { Alerts.live(LiveNotice(id, text, text, LiveWords(text, text, listOf(text, long), percent), now, quiet = it)) }
                }
            }
        },
        "Alerts.notify" to ids.flatMap { id -> (texts + null).flatMap { text -> yesNo.map { Alerts.notify(BandNotification(id, text.orEmpty(), text.orEmpty(), text.orEmpty(), text.orEmpty(), now, text, openOnPhone = it)) } } },
        "Alerts.phoneSilentMode" to yesNo.map(Alerts::phoneSilentMode),
        "Alerts.setCannedReplies" to listOf(emptyList(), texts, List(100) { long }).map { Alerts.setCannedReplies(it, 0, 255) },
        "Alerts.smsReplyResult" to yesNo.map(Alerts::smsReplyResult),
        "CalendarSync.disable" to listOf(CalendarSync.disable()),
        "CalendarSync.set" to listOf(0, 1, 500).map { many -> CalendarSync.set(List(many) { CalendarEntry(texts[it % 3], seconds[it % 3], seconds[it % 3], it % 2 == 0, listOf(-1, 0, 40_320)[it % 3], long, long) }) },
        "CameraRemote.request" to listOf(CameraRemote.request()),
        "CameraRemote.set" to yesNo.map(CameraRemote::set),
        "CycleSync.configWithHistory" to periods.flatMap { all -> cycles.flatMap { own -> reminders.map { CycleSync.configWithHistory(all, own, it, today) } } },
        "CycleSync.configWithTable" to periods.flatMap { all -> cycles.flatMap { own -> reminders.map { CycleSync.configWithTable(all, own, it, today, rome) } } },
        "CycleSync.recordsRequest" to listOf(CycleSync.recordsRequest()),
        "CycleSync.setPredictions" to yesNo.map(CycleSync::setPredictions),
        "CycleSync.setReminders" to reminders.map(CycleSync::setReminders),
        "DataUpload.request" to listOf(DataUpload.TYPE_ICON, DataUpload.TYPE_WATCHFACE, DataUpload.TYPE_APP).map { DataUpload.request(it, ByteArray(100_000)) },
        "DeviceSettings.eraseAndUnpair" to listOf(DeviceSettings.eraseAndUnpair()),
        "DeviceSettings.language" to listOf("pt_br", "en_us", "").map(DeviceSettings::language),
        "DeviceSettings.request" to SettingKind.entries.map(DeviceSettings::request),
        "DeviceSettings.userInfo" to listOf(0, 1, 1_000_000).flatMap { n -> listOf(LocalDate.of(1900, 1, 1), today).map { DeviceSettings.userInfo(UserProfile(n, n.toFloat(), it, 2, n, n, n, n, n)) } },
        "DeviceSettings.write" to SettingKind.entries.flatMap { kind -> changes(kind).map { DeviceSettings.write(kind, it) } },
        "DeviceState.request" to listOf(DeviceState.request()),
        "EmergencySos.request" to listOf(EmergencySos.request()),
        "EmergencySos.write" to setups.flatMap { setup -> yesNo.flatMap { on -> listOf(emptyList(), contacts).map { EmergencySos.write(setup, on, it) } } },
        "HolidayCalendar.answer" to listOf(true, false, null).map { works -> HolidayCalendar.answer(HolidayYear.of(2028) { works ?: (it.dayOfMonth % 2 == 0) }) },
        "Icons.available" to texts.map(Icons::available),
        "LiveWorkout.ask" to listOf(LiveWorkout.ask()),
        "LiveWorkout.location" to listOf(PhoneFix(0xFFFF_FFFFL, -90.0, 180.0), PhoneFix(0, 0.0, 0.0, 8_848.0, 999f, 360f, 9_999f, 9_999f)).flatMap { fix -> levels.map { LiveWorkout.location(fix, it) } },
        "LiveWorkout.numbers" to listOf(PhoneNumbers(0)).plus(listOf(0, 100_000_000, -1).map { PhoneNumbers(maxOf(it, 0), it, it, it, it, it, it, it, it, maxOf(it, 0)) }).map(LiveWorkout::numbers),
        "LiveWorkout.openReply" to listOf(0, 1, 3, 5).flatMap { code -> levels.map { LiveWorkout.openReply(code, LiveWorkout.pickVersion(listOf(255)), it) } },
        "LiveWorkout.order" to WorkoutOrder.entries.flatMap { order -> offsets.flatMap { zone -> LiveWorkout.SPORTS.map { LiveWorkout.order(order, it, ZonedDateTime.of(now, zone)) } } },
        "MiscSettings.request" to listOf(MiscSettings.NOTIFICATIONS, MiscSettings.DND_SYNC, MiscSettings.WEARING_MODE).map(MiscSettings::request),
        "MiscSettings.writeNotifications" to (yesNo + null).map { MiscSettings.writeNotifications(MiscSettings(it, it, it, it, 2, whenWristDown = it)) },
        "MiscSettings.writeWearingMode" to MiscSettings.WEARING_MODES.map(MiscSettings::writeWearingMode),
        "Music.nowPlaying" to PlayState.entries.flatMap { state -> texts.flatMap { text -> listOf(0, 200, 65_536, Int.MAX_VALUE, -1).map { Music.nowPlaying(NowPlaying(state, it, text, text, it, it)) } } },
        "PhoneAlarm.over" to seconds.map(PhoneAlarm::over),
        "PhoneAlarm.ring" to seconds.map { PhoneAlarm.ring(it, it) },
        "PhoneUse.state" to PhoneUse.Screen.entries.map(PhoneUse::state),
        "PhoneUse.trace" to listOf(-1, 0, 1, Int.MAX_VALUE).map(PhoneUse::trace),
        "Phonebook.lookupReply" to contacts.map(Phonebook::lookupReply),
        "Phonebook.setFavourites" to listOf(emptyList(), contacts).map(Phonebook::setFavourites),
        "QuickApps.launch" to apps.map(QuickApps::launch),
        "QuickApps.listRequest" to listOf(QuickApps.listRequest()),
        "QuickApps.message" to apps.flatMap { app -> texts.map { QuickApps.message(app, it.encodeToByteArray()) } },
        "QuickApps.phoneAppStatus" to apps.map { QuickApps.phoneAppStatus(it.packageName, it.fingerprint, QuickApps.STATUS_CONNECTED) },
        "QuickApps.prepare" to ids.map { QuickApps.prepare("com.example.app", versionCode = it, size = 40_000_000) },
        "QuickApps.uninstall" to apps.map(QuickApps::uninstall),
        "Screenshots.permissionGranted" to listOf(Screenshots.permissionGranted()),
        "Screenshots.request" to listOf(Screenshots.request()),
        "SleepToBand.encode" to offsets.flatMap { zone -> listOf(null, 0, 255).map { SleepToBand(1_797_000_000, 1_797_050_000, zone.totalSeconds, 500, it, it, it).encode() } },
        "SportBests.encode" to listOf(0, Int.MAX_VALUE).map { n -> SportBests(SportBests.SPORTS.map { SportBests.Best(it, n, n) }).encode() },
        "StudySync.ack" to listOf(StudySync.ack(study)),
        "StudySync.pastIds" to listOf(StudySync.pastIds()),
        "StudySync.request" to listOf(StudySync.request(study)),
        "StudySync.todayIds" to listOf(StudySync.todayIds()),
        "Tasks.create" to drafts.flatMap { draft -> yesNo.map { Tasks.create(draft, rome, asTask = it, stamp = 0xFFFF_FFFFL) } },
        "Tasks.delete" to listOf(emptyList(), ids, List(500) { it }).map(Tasks::delete),
        "Tasks.edit" to tasks.flatMap { task -> drafts.flatMap { draft -> yesNo.map { Tasks.edit(task, draft, rome, stamp = 0xFFFF_FFFFL, stampIt = it) } } },
        "Tasks.editDone" to tasks.flatMap { task -> yesNo.map { Tasks.editDone(task, it, stamp = 0xFFFF_FFFFL) } },
        "Tasks.listRequest" to listOf(Tasks.listRequest()),
        "Tasks.mark" to tasks.flatMap { task -> yesNo.map { Tasks.mark(task, it, stamp = 0xFFFF_FFFFL) } },
        "Tasks.restore" to tasks.map(Tasks::restore),
        "UsageRecord.request" to listOf(UsageRecord.request()),
        "Vibration.assign" to listOf(0, 1, 255).flatMap { event -> listOf(0, 1, 255).map { Vibration.assign(event, it) } },
        "Vibration.create" to rhythms.flatMap { rhythm -> listOf("Curta", long).map { Vibration.create(1, it, rhythm, eventType = 255) } },
        "Vibration.delete" to listOf(Vibration.delete(1)),
        "Vibration.play" to rhythms.map(Vibration::play),
        "Vibration.playStored" to listOf(1, 255).map { Vibration.playStored(eventType = 255, patternId = it) },
        "Vibration.rename" to listOf("Curta", long).map { Vibration.rename(1, it) },
        "Vibration.request" to listOf(Vibration.request()),
        "Vibration.stop" to listOf(Vibration.stop()),
        "Watchfaces.delete" to listOf(Watchfaces.delete("123456789012")),
        "Watchfaces.listRequest" to listOf(Watchfaces.listRequest()),
        "Watchfaces.prepare" to ids.map { Watchfaces.prepare("123456789012", size = 40_000_000, version = it) },
        "Watchfaces.setCurrent" to listOf(Watchfaces.setCurrent("123456789012")),
        "Watchfaces.setStyle" to faces.map { Watchfaces.setStyle(it, FaceStyle(long, colours = listOf(0, 1))) },
        "Weather.addLocation" to places.map(Weather::addLocation),
        "Weather.current" to metas.flatMap { meta -> listOf(-1, 0, 1, 500).map { Weather.current(meta, CurrentWeather(it, it, it, it, it, it, it, long, it.toFloat())) } + Weather.current(meta, CurrentWeather(0, 0, null, 0, 0, 0, null, "", null)) },
        "Weather.daily" to metas.flatMap { meta -> listOf(0, 1, 100).map { many -> Weather.daily(meta, List(many) { DailyWeather(99, -1, 60, -90, meta.publishedAt.takeIf { many > 1 }, null, 500, long) }) } },
        "Weather.hourly" to metas.flatMap { meta -> listOf(0, 1, 100).map { many -> Weather.hourly(meta, List(many) { HourlyWeather(99, -90) }) } },
        "Weather.locationsRequest" to listOf(Weather.locationsRequest()),
        "Weather.removeLocations" to listOf(emptyList(), places).map(Weather::removeLocations),
        "Weather.setLocations" to listOf(emptyList(), places).map(Weather::setLocations),
        "Weather.setPrefs" to yesNo.map(Weather::setPrefs),
        "WidgetList.requestCatalogue" to listOf(WidgetList.requestCatalogue()),
        "WorldClocks.add" to listOf(emptyList(), listOf("C173"), List(200) { "C173" }).map(WorldClocks::add),
        "WorldClocks.listRequest" to listOf(WorldClocks.listRequest()),
        "WorldClocks.remove" to listOf(emptyList(), listOf("C173")).map(WorldClocks::remove),
    )

    @Test
    fun `a Band 10 can read all of it`() {
        val faults = said.mapValues { (_, messages) -> messages.flatMap { BandFormats.read(it).run { wrong + skipped } }.toSet() }.filterValues { it.isNotEmpty() }
        assertEquals(forOtherModels, faults)
    }

    /** What makes the change to a setting, and nothing by itself: [changes] says them all. */
    private val changesOf = setOf(
        "AodSettings.applyTo", "BandMenu.applyTo", "BandPin.remove", "BandPin.set", "GoalAlertSettings.applyTo", "GoalsShown.choose", "HeartRateSettings.applyTo",
        "IrregularRhythmSettings.applyTo", "LightMovementSettings.applyTo", "NightModeSettings.applyTo", "NightRecordingSettings.applyTo", "OffWristLock.withEnabled",
        "RaiseToWakeSettings.applyTo", "ScreenOnSettings.applyTo", "SleepDiaryReminder.applyTo", "SleepModeSettings.applyTo", "SleepTrackingSettings.applyTo",
        "SpO2Frequency.applyTo", "SpO2Settings.applyTo", "StandingPause.applyTo", "StandingSettings.applyTo", "StressSettings.applyTo", "VitalitySettings.applyTo",
        "WidgetList.applyTo", "WorkoutHeartRateAlert.applyTo", "WorkoutList.applyTo",
    )

    /** What gives bytes and is no message: a part of one, or of a file. */
    private val noMessages = setOf(
        "ActivityFileId.toBytes", "BandFilesFormat.appIcon", "BandFilesFormat.withId", "BandFilesFormat.withVersion", "DataUpload.md5", "FaceDesign.file", "FaceWriter.write",
        "Icons.encode", "Indexed.bytes", "PictureBlock.list", "PictureBlock.one", "PictureBlockKt.le16", "PictureBlockKt.le32", "RawFields.replaceRepeated",
        "Reader.bytes", "SettingValues.rebase", "StudyFileId.toBytes",
    )

    /** A new way of saying something needs its line in [said], with the least and the most that it lets through. */
    @Test
    fun `nothing it knows how to say is left out`() {
        val known = said.keys + changesOf + noMessages
        assertEquals("not here yet", emptySet<String>(), builders() - known)
        assertEquals("no longer in the app", emptySet<String>(), known - builders())
    }

    /** The functions of the protocol module that give bytes, each as `Object.function`. */
    private fun builders(): Set<String> {
        val home = File(Alarms::class.java.protectionDomain!!.codeSource.location.toURI())
        val files = if (home.isDirectory) home.walk().filter { it.isFile }.map { it.relativeTo(home).invariantSeparatorsPath }.toList() else JarFile(home).use { jar -> jar.entries().asSequence().map { it.name }.toList() }
        return files.filter { it.endsWith(".class") && ("/protocol/features/" in it || "/protocol/activity/" in it) }.flatMap { file ->
            val owner = Class.forName(file.removeSuffix(".class").replace('/', '.'))
            owner.declaredMethods.filter { Modifier.isPublic(it.modifiers) && it.returnType == ByteArray::class.java && !Regex("get[A-Z].*|component\\d+|.*\\$.*").matches(it.name) }
                .map { "${owner.simpleName.takeIf { name -> name != "Companion" } ?: owner.enclosingClass!!.simpleName}.${it.name}" }
        }.toSet()
    }

    /** What the app makes of an answer [type]/[subtype] with what a Band 10 could say at [service] and [field]. */
    private fun told(type: Int, subtype: Int, service: Int, field: Int, all: Boolean): Incoming? =
        Incoming.parse(type, subtype, Fields().int(1, type).int(2, subtype).message(service, Fields().bytes(field, BandFormats.sample(service, field, all = all))).encode())

    /** The settings go back as the band told them, with one thing changed. */
    private fun changes(kind: SettingKind): List<ByteArray> = when (kind) {
        SettingKind.HEART_RATE -> from(10, 8) { raw ->
            yesNo.flatMap { on ->
                listOf(
                    HeartRateSettings(on, 30, on, 150, on, 50).applyTo(raw),
                    WorkoutHeartRateAlert(on, 200).applyTo(raw),
                    SleepTrackingSettings(on, on, on).applyTo(raw),
                    IrregularRhythmSettings(on).applyTo(raw),
                )
            }
        }
        SettingKind.SPO2 -> from(10, 7) { raw -> yesNo.map { SpO2Settings(2, it, 90).applyTo(raw) } + SpO2Frequency(30).applyTo(raw) }
        SettingKind.STRESS -> from(10, 10) { raw -> yesNo.map { StressSettings(it, it).applyTo(raw) } }
        SettingKind.STANDING -> from(10, 9) { raw -> yesNo.flatMap { listOf(StandingSettings(it, morning, night).applyTo(raw), StandingPause(it, morning, night).applyTo(raw)) } }
        SettingKind.RAISE_TO_WAKE -> from(4, 7) { raw -> (0..2).map { RaiseToWakeSettings(it, morning, night).applyTo(raw) } }
        SettingKind.SLEEP_MODE -> from(19, 9) { raw -> yesNo.map { SleepModeSettings(it, morning, night).applyTo(raw) } }
        SettingKind.GOAL_ALERT -> from(10, 13) { raw -> yesNo.map { GoalAlertSettings(it).applyTo(raw) } }
        SettingKind.OFF_WRIST_LOCK -> (1..3).flatMap { state -> yesNo.map { OffWristLock(state).withEnabled(it) } } + listOf(BandPin.set("000000"), BandPin.set("999999"), BandPin.remove())
        SettingKind.ALWAYS_ON_DISPLAY -> from(4, 11) { raw -> (1..3).map { AodSettings(it, morning, night).applyTo(raw) } }
        SettingKind.APP_MENU -> from(4, 10) { raw ->
            val menu = BandMenu.read(raw)
            BandMenu.Place.entries.map { place -> menu.applyTo(raw, menu.items.reversed().map { it.index to if (menu.allows(it, place)) place else menu.placeOf(it) }) }
        }
        SettingKind.WORKOUT_LIST -> from(4, 14) { raw ->
            val list = WorkoutList.read(raw)
            val order = list.items.map { it.index }.reversed()
            if (order.isEmpty()) emptyList() else listOf(order, order.take(1)).map { list.applyTo(raw, it) }
        }
        SettingKind.WIDGETS -> from(4, 53) { raw -> WidgetList.read(raw).let { list -> listOf(list.applyTo(raw, list.widgets.take(1))) } }
        SettingKind.NIGHT_MODE -> from(4, 23) { raw -> (1..3).map { NightModeSettings(it, morning, night).applyTo(raw) } }
        SettingKind.VITALITY -> from(10, 14) { raw -> yesNo.map { VitalitySettings(it, it).applyTo(raw) } }
        SettingKind.GOALS_SHOWN -> {
            fun goal(id: Int) = Fields().int(1, id)
            val raw = Fields().message(1, goal(1)).message(1, goal(GoalsShown.MOVING)).message(2, goal(GoalsShown.MOVING)).message(2, goal(GoalsShown.STANDING)).encode()
            listOf(GoalsShown.read(raw).choose(GoalsShown.STANDING, raw))
        }
        SettingKind.SCREEN_ON_NOTIFICATIONS -> yesNo.map { ScreenOnSettings(it).applyTo(ByteArray(0)) }
        SettingKind.NIGHT_RECORDING -> yesNo.map { NightRecordingSettings(it).applyTo(ByteArray(0)) }
        SettingKind.LIGHT_AND_MOVEMENT -> from(10, 58) { raw -> yesNo.map { LightMovementSettings(it).applyTo(raw) } }
        SettingKind.SLEEP_DIARY_REMINDER -> from(10, 59) { raw -> yesNo.flatMap { on -> listOf(0, 1, 500).map { many -> SleepDiaryReminder(on, List(many) { DayTime(it % 24, it / 24) }).applyTo(raw) } } }
    }

    /** [change] of what a Band 10 could tell at [path], with all that it has a place for and with only what always comes. */
    private fun from(vararg path: Int, change: (ByteArray) -> List<ByteArray>) = yesNo.flatMap { all -> change(BandFormats.sample(*path, all = all)) }
}
