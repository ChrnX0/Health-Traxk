package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import club.touchtech.openmemeband.protocol.activity.ActivitySync
import club.touchtech.openmemeband.protocol.activity.LiveWorkout
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.activity.StudyFileId
import club.touchtech.openmemeband.protocol.activity.StudySync
import club.touchtech.openmemeband.protocol.activity.WorkoutMessage
import club.touchtech.openmemeband.protocol.wire.ProtoDump
import club.touchtech.openmemeband.protocol.wire.ProtoMessage

/** Lists the band keeps and sends whole. */
public enum class BandList { ALARMS, CLOCKS, TASKS, FACES, APPS }

/**
 * Things the band sends on its own (or in answer to a feature request), decoded from the
 * command the session couldn't handle itself. Anything not listed stays raw for the inspector.
 */
public sealed interface Incoming {
    // Notifications and calls
    public data class DismissedOnBand(val refs: List<NotificationRef>) : Incoming
    public data class OpenOnPhone(val ref: NotificationRef) : Incoming
    public data object RejectCall : Incoming
    public data object MuteCall : Incoming

    /**
     * 7/13: a quick reply chosen on the band, for a call or (being tested) a notification.
     * [values] and [texts] are every number and every text field of the reply, by field number,
     * to find which notification it answers; [shape] is the reply with text replaced by its
     * length, safe to log. Nothing else of it may be logged: it holds the reply and numbers.
     */
    public class SmsReply(
        public val number: String?,
        public val message: String?,
        public val values: Map<Int, Long> = emptyMap(),
        public val texts: Map<Int, String> = emptyMap(),
        public val shape: String = "",
    ) : Incoming {
        override fun toString(): String = "SmsReply(fields ${(values.keys + texts.keys).sorted()})"
    }
    public data class IconQuery(val packageName: String) : Incoming
    public data class IconRequest(val ok: Boolean, val pixelFormat: Int, val size: Int) : Incoming
    public data class CannedReplies(val replies: List<String>, val min: Int, val max: Int) : Incoming

    /** The current value of a band setting, as raw bytes to read with the setting's typed view. */
    public class Setting(public val kind: SettingKind, public val raw: ByteArray) : Incoming {
        override fun toString(): String = "Setting($kind, ${raw.size} bytes)"
        override fun equals(other: Any?): Boolean = other is Setting && other.kind == kind && other.raw.contentEquals(raw)
        override fun hashCode(): Int = kind.hashCode() * 31 + raw.contentHashCode()
    }

    /** 22/0: the band accepted (errno 0) or refused an upload we announced. */
    public data class UploadAnswer(val ack: UploadAck) : Incoming

    /** 22/1 with control 3: the band cancelled the upload in progress. */
    public data object UploadCancelled : Incoming

    // Watch faces and quick apps

    /** Reply to 4/0. */
    public data class FaceList(val faces: List<WatchFace>) : Incoming

    /** Reply to 4/1 (set current) or 4/2 (delete). */
    public data class FaceAnswer(val subtype: Int, val ok: Boolean) : Incoming

    /** Reply to 4/4. [status] 0 means go ahead; [canReplace] means the band could replace the current face. */
    public data class FacePrepared(val status: Int, val canReplace: Boolean) : Incoming

    /** 4/5 after a face upload: [code] 2 or 3 means installed. */
    public data class FaceInstalled(val id: String, val code: Int) : Incoming

    /** Reply to 4/11. [code] 0 means taken, but the band says so even when it didn't know the style: only a new list tells. */
    public data class FaceEdited(val id: String, val code: Int) : Incoming

    /** Reply to 20/0. */
    public data class AppList(val apps: List<BandApp>) : Incoming

    /** Reply to 20/1. 0 means go ahead. */
    public data class AppPrepared(val status: Int) : Incoming

    /** 20/2 after an app upload, or a 20/3 answer to an uninstall. */
    public data class AppChanged(val subtype: Int) : Incoming

    /** 20/6: a band app started and asks whether its phone side is there. Answer with 20/7. */
    public class AppStatusRequest(public val packageName: String, public val fingerprint: ByteArray?) : Incoming {
        override fun toString(): String = "AppStatusRequest($packageName)"
        override fun equals(other: Any?): Boolean =
            other is AppStatusRequest && other.packageName == packageName && other.fingerprint.contentEquals(fingerprint)
        override fun hashCode(): Int = packageName.hashCode()
    }

    /** 20/9: a band app sent us [payload] through `system.interconnect`. */
    public class AppMessage(public val packageName: String, public val payload: ByteArray) : Incoming {
        // Length only: the payload can be anything the app shows, including private text.
        override fun toString(): String = "AppMessage($packageName, ${payload.size} bytes)"
        override fun equals(other: Any?): Boolean = other is AppMessage && other.packageName == packageName && other.payload.contentEquals(payload)
        override fun hashCode(): Int = packageName.hashCode() * 31 + payload.contentHashCode()
    }

    // Find
    public data class FindPhone(val start: Boolean) : Incoming
    public data object BandFound : Incoming

    // Phone silent mode
    public data object SilentModeQuery : Incoming
    public data class SilentModeSet(val silent: Boolean) : Incoming

    // Weather and music

    /** The band wants weather for this location (10/3). */
    public data class WeatherRequest(val location: WeatherLocation) : Incoming

    /** Reply to 10/5. [status] 1 means the firmware keeps a single location. */
    public data class WeatherLocations(val locations: List<WeatherLocation>, val status: Int?) : Incoming
    public data object MusicRequest : Incoming
    public data class MediaButton(val key: Int, val volume: Int?) : Incoming

    // Schedule and misc

    /** 17/7: the band asks for the days off of [year], see [HolidayCalendar.yearAsked]. */
    public data class HolidayCalendarRequest(val year: Int) : Incoming

    /** Reply to 17/0. [calendar] is whether the band takes the repeats that follow a [HolidayCalendar]. */
    public data class AlarmList(val alarms: List<BandAlarm>, val max: Int, val calendar: Boolean = false) : Incoming

    /** The band answered an alarm change (or reported one); re-read the list. */
    public data class AlarmsChanged(val subtype: Int, val status: Int?) : Incoming

    /**
     * The band has stopped ringing the phone's alarm [id], see [PhoneAlarm]. [off]: someone pressed its off button. Otherwise it
     * was the snooze button, the screen turned off, or a minute with no touch.
     */
    public data class PhoneAlarmAnswer(val id: Long, val off: Boolean) : Incoming

    /** Reply to 17/10: the band's world clocks as Xiaomi city codes, in its order. */
    public data class WorldClockList(val codes: List<String>) : Incoming

    /** Reply to 17/11 (add) or 17/13 (remove). [status] 0 OK, 1 failed, 2 full; null when missing. */
    public data class WorldClocksChanged(val subtype: Int, val status: Int?) : Incoming

    /** Reply to 17/14: every entry of the band's task list (reminders and tasks share it). */
    public data class TaskList(val tasks: List<BandTask>, val max: Int) : Incoming

    /** 17/20 from the band: a task was ticked or unticked there. */
    public data class TaskMarked(val mark: Tasks.Mark) : Incoming

    /** Reply to a task create (17/15: [newId] or [error]), edit (17/17) or delete (17/18). */
    public data class TasksChanged(val subtype: Int, val newId: Int?, val error: Int?) : Incoming

    /**
     * Band messages we read and deliberately leave unanswered: 17/21 (send your MIUI to-dos), a 17/20
     * we couldn't read, and 21/8 (sync MIUI's SOS contacts). See spec-worldclock-reminders.md §4.
     */
    public data class Ignored(val type: Int, val subtype: Int) : Incoming

    /**
     * The band acknowledging something we sent (only type, subtype and a status). [status] 0 is OK, 1 is something the
     * band doesn't have and [NOT_TAKEN] a value it can't use.
     * Seen for weather setup (10/6, 10/7, 10/8, 10/10) and as an echo of find band (2/18 with 0).
     */
    public data class Ack(val type: Int, val subtype: Int, val status: Int?) : Incoming

    // Activity sync

    /** Reply to 8/1 ([today]) or 8/2. [ids] is null when the list was malformed. */
    public data class ActivityFileIds(val today: Boolean, val ids: List<ActivityFileId>?) : Incoming

    /** Reply to 8/71 ([today]) or 8/72, or one of a few when there are over 10. [ids] is null when the list was malformed. */
    public data class StudyFileIds(val today: Boolean, val ids: List<StudyFileId>?) : Incoming
    public data class Realtime(val stats: RealtimeStats) : Incoming

    /** A workout running on the band: GPS request, status or live stats. */
    public data class Workout(val message: WorkoutMessage) : Incoming

    /** 21/2: the band asks for the contact name behind a phone number. */
    public data class ContactLookup(val number: String) : Incoming

    /** Reply to 21/0. [setup] is null when the band sent no emergency setup. */
    public data class EmergencyInfo(val setup: EmergencySetup?) : Incoming

    /** Reply to 21/1. */
    public data class EmergencyChanged(val status: Int?) : Incoming

    /**
     * 21/10: SOS was set off on the band ([sosButton]) or by a fall, and the band asks the phone to text
     * [contacts] numbers its location. Counts only: the numbers are private and we don't text them.
     */
    public data class SosHelp(val contacts: Int, val sosButton: Boolean) : Incoming

    /** 21/11: the band ended a fall-detection alert. */
    public data object SosHelpEnded : Incoming

    /** Reply to 8/20: the band's period history, or null when the reply had none (with [status] if it sent one). */
    public data class CycleRecords(val periods: List<BandPeriod>?, val status: Int?) : Incoming

    /** 2/14 reply, or a change made on the band (2/42). */
    public data class Misc(val settings: MiscSettings) : Incoming

    /** 2/112: the band asks whether the phone can save its screenshots. */
    public data object ScreenshotPermissionQuery : Incoming

    /** 2/78 reply or 2/79 change: charging, worn, asleep. */
    public data class BandState(val state: DeviceState) : Incoming

    /** Reply to 2/7: whether the band's camera app works as a Bluetooth (HID) shutter for the phone. */
    public data class CameraRemoteState(val enabled: Boolean) : Incoming

    /** Reply to 2/46. [settings] is null when it carried no System.38 (e.g. a status-only refusal, then [status] says why). */
    public data class VibrationList(val settings: VibrationSettings?, val status: Int?) : Incoming

    /** Reply to 2/59 (play now): the command [status] and the System.43 [ack], whichever the band sent. */
    public data class VibrationPlayed(val status: Int?, val ack: Int?) : Incoming

    /** Reply to 2/47 (assign), 2/58 (create), 2/60 (rename) or 2/61 (delete). [ack] 1 means the band is full, 2 that the id doesn't exist. */
    public data class VibrationChanged(val subtype: Int, val status: Int?, val ack: Int?) : Incoming

    /** Reply to 2/85: every widget the band can show, by app. */
    public data class WidgetCatalogue(val widgets: List<BandWidget>) : Incoming

    /** 23/17, 23/18, 23/20 and 23/21: while its wearer may be falling asleep, the band asks about the phone, see [PhoneUse]. */
    public data class PhoneUseAsked(val ask: PhoneUse.Ask) : Incoming

    /** The band answered a request for [list] with an error and no list: what it holds is unknown, not empty. */
    public data class ListRefused(val list: BandList, val status: Int) : Incoming

    public companion object {
        /** The band knows the setting, but not this value for it. Some answers carry this number, others say it in their own way. */
        public const val NOT_TAKEN: Int = 3

        /** Returns null for commands no feature handles yet, or ones that don't carry what we expect. */
        public fun parse(type: Int, subtype: Int, command: ByteArray): Incoming? = runCatching {
            val cmd = ProtoMessage.parse(command)
            refusedList(type, subtype, cmd) ?: specific(type, subtype, cmd) ?: ack(type, subtype, cmd)
        }.getOrNull()

        private fun refusedList(type: Int, subtype: Int, cmd: ProtoMessage): Incoming? {
            val status = cmd.int(STATUS)?.takeIf { it != 0 } ?: return null
            if (cmd.fieldNumbers.any { it != 1 && it != 2 && it != STATUS }) return null
            val list = when (type to subtype) {
                TYPE_SCHEDULE to Alarms.SUB_LIST -> BandList.ALARMS
                TYPE_SCHEDULE to WorldClocks.SUB_LIST -> BandList.CLOCKS
                TYPE_SCHEDULE to Tasks.SUB_LIST -> BandList.TASKS
                Watchfaces.TYPE to Watchfaces.SUB_LIST -> BandList.FACES
                QuickApps.TYPE to QuickApps.SUB_LIST -> BandList.APPS
                else -> return null
            }
            return ListRefused(list, status)
        }

        private fun ack(type: Int, subtype: Int, cmd: ProtoMessage): Incoming? {
            val fields = cmd.fieldNumbers
            if (fields - setOf(1, 2, STATUS) == emptySet<Int>() && cmd.has(STATUS)) return Ack(type, subtype, cmd.int(STATUS))
            // Setting writes and the quick-reply write are answered with an (often empty) echo of the body.
            SettingKind.forSet(type, subtype)?.let { return Ack(type, subtype, cmd.int(STATUS) ?: if (it.notTaken(cmd)) NOT_TAKEN else 0) }
            if (type == Alerts.TYPE_NOTIFICATION && subtype == Alerts.SUB_CANNED_SET) return Ack(type, subtype, cmd.int(STATUS) ?: if (repliesNotTaken(cmd)) NOT_TAKEN else 0)
            // Camera remote and general settings writes: answered with a status, maybe with an echo of the body.
            if (type == Alerts.TYPE_SYSTEM && (subtype == CameraRemote.SUB_SET || subtype == MiscSettings.SUB_SET)) return Ack(type, subtype, cmd.int(STATUS) ?: 0)
            // Find band: the band echoes our start (SYS_FIND_DEVICE = 0) straight back.
            if (type == Alerts.TYPE_SYSTEM && subtype == Alerts.SYS_FIND_BAND &&
                cmd.message(Alerts.F_COMMAND_SYSTEM)?.int(Alerts.SYS_FIND_DEVICE) == 0
            ) {
                return Ack(type, subtype, 0)
            }
            return null
        }

        /**
         * A Band 10 (firmware 3.2.7) can say no without a status, with a field 3 in place of the setting: `10 { 3: "" }`, where a yes
         * to a health setting is an empty `10`. By its program, for a value it can't use or when it can't store the setting.
         */
        private fun SettingKind.notTaken(cmd: ProtoMessage): Boolean = cmd.message(commandField)?.has(3) == true

        /** Of the quick replies it says it with a code of its own: 0 for a yes, 1 when one of them didn't fit and the others are there. */
        private fun repliesNotTaken(cmd: ProtoMessage): Boolean = cmd.message(Alerts.F_COMMAND_NOTIFICATION)?.int(Alerts.F_CANNED_RESULT) == 2

        private fun specific(type: Int, subtype: Int, cmd: ProtoMessage): Incoming? = run {
            SettingKind.forGet(type, subtype)?.let { kind ->
                return@run DeviceSettings.parse(kind, cmd)?.let { Setting(kind, it) }
            }
            if (type == ActivitySync.TYPE) {
                when (subtype) {
                    ActivitySync.SUB_TODAY, ActivitySync.SUB_PAST ->
                        return@run ActivityFileIds(subtype == ActivitySync.SUB_TODAY, ActivitySync.parseIds(cmd))
                    StudySync.SUB_TODAY, StudySync.SUB_PAST -> return@run StudyFileIds(subtype == StudySync.SUB_TODAY, StudySync.parseIds(cmd))
                    ActivitySync.SUB_REALTIME -> return@run ActivitySync.parseRealtime(cmd)?.let(::Realtime)
                    LiveWorkout.SUB_OPEN, LiveWorkout.SUB_STATUS, LiveWorkout.SUB_ASK, LiveWorkout.SUB_STATS ->
                        return@run LiveWorkout.parse(subtype, cmd)?.let(::Workout)
                    CycleSync.SUB_RECORDS -> return@run CycleRecords(CycleSync.parseRecords(cmd.message(ActivitySync.F_HEALTH)), cmd.int(STATUS))
                    SleepToBand.SUB_WRITE, SportBests.SUB_WRITE -> return@run Ack(type, subtype, cmd.int(STATUS) ?: 0)
                    CycleSync.SUB_CONFIG, CycleSync.SUB_PREDICT, CycleSync.SUB_REMINDERS -> return@run Ack(type, subtype, cmd.int(STATUS) ?: 0)
                }
            }
            if (type == Alerts.TYPE_SYSTEM) {
                when (subtype) {
                    Vibration.SUB_LIST -> return@run VibrationList(Vibration.parse(cmd.message(Alerts.F_COMMAND_SYSTEM)), cmd.int(STATUS))
                    WidgetList.SUB_CATALOGUE -> return@run WidgetCatalogue(WidgetList.parseCatalogue(cmd.message(Alerts.F_COMMAND_SYSTEM)))
                    Vibration.SUB_ASSIGN, Vibration.SUB_CREATE, Vibration.SUB_RENAME, Vibration.SUB_DELETE ->
                        return@run VibrationChanged(subtype, cmd.int(STATUS), Vibration.ack(cmd.message(Alerts.F_COMMAND_SYSTEM)))
                    Vibration.SUB_PLAY -> return@run VibrationPlayed(cmd.int(STATUS), Vibration.ack(cmd.message(Alerts.F_COMMAND_SYSTEM)))
                }
            }
            when (type) {
                Alerts.TYPE_NOTIFICATION -> notification(subtype, cmd.message(Alerts.F_COMMAND_NOTIFICATION))
                Alerts.TYPE_SYSTEM -> system(subtype, cmd.message(Alerts.F_COMMAND_SYSTEM))
                Weather.TYPE -> weather(subtype, cmd.message(Weather.F_COMMAND), cmd.int(STATUS))
                Music.TYPE -> music(subtype, cmd.message(Music.F_COMMAND))
                Phonebook.TYPE -> phonebook(subtype, cmd.message(Phonebook.F_COMMAND), cmd.int(STATUS))
                DataUpload.TYPE -> when (subtype) {
                    DataUpload.SUB_UPLOAD -> DataUpload.parseAck(cmd)?.let(::UploadAnswer)
                    DataUpload.SUB_CONTROL ->
                        UploadCancelled.takeIf { cmd.message(DataUpload.F_COMMAND)?.message(3)?.int(1) == DataUpload.CONTROL_BAND_CANCELLED }
                    else -> null
                }
                Watchfaces.TYPE -> cmd.message(Watchfaces.F_COMMAND).let { f ->
                    when (subtype) {
                        Watchfaces.SUB_LIST -> FaceList(Watchfaces.parseList(f))
                        Watchfaces.SUB_SET, Watchfaces.SUB_DELETE -> FaceAnswer(subtype, f?.bool(Watchfaces.F_OK) ?: false)
                        Watchfaces.SUB_PREPARE -> {
                            val reply = f?.message(Watchfaces.F_PREPARE_REPLY)
                            FacePrepared(
                                status = f?.int(Watchfaces.F_STATUS) ?: reply?.int(2) ?: cmd.int(STATUS) ?: -1,
                                canReplace = reply?.bool(5) ?: false,
                            )
                        }
                        Watchfaces.SUB_RESULT -> f?.message(Watchfaces.F_RESULT)?.let { FaceInstalled(it.string(1).orEmpty(), it.int(2) ?: -1) }
                        Watchfaces.SUB_EDIT -> f?.message(Watchfaces.F_EDIT_REPLY)?.let { FaceEdited(it.string(1).orEmpty(), it.int(2) ?: -1) }
                        else -> null
                    }
                }
                QuickApps.TYPE -> cmd.message(QuickApps.F_COMMAND).let { r ->
                    when (subtype) {
                        QuickApps.SUB_LIST -> AppList(QuickApps.parseList(r))
                        QuickApps.SUB_PREPARE -> AppPrepared(r?.message(3)?.int(1) ?: cmd.int(STATUS) ?: -1)
                        QuickApps.SUB_INSTALLED, QuickApps.SUB_UNINSTALL -> AppChanged(subtype)
                        QuickApps.SUB_STATUS_REQUEST -> r?.message(5)?.let { ref -> ref.string(1)?.let { AppStatusRequest(it, ref.bytes(2)) } }
                        QuickApps.SUB_UNKNOWN_10 -> Ignored(type, subtype)
                        QuickApps.SUB_MESSAGE_FROM_BAND -> r?.message(9)?.let { m ->
                            m.message(1)?.string(1)?.let { AppMessage(it, m.bytes(2) ?: ByteArray(0)) }
                        }
                        else -> null
                    }
                }
                PhoneUse.TYPE -> PhoneUse.Ask.entries.firstOrNull { it.subtype == subtype }?.let(::PhoneUseAsked)
                TYPE_SCHEDULE -> when (subtype) {
                    HolidayCalendar.SUB_ASK -> cmd.message(F_SCHEDULE)?.message(HolidayCalendar.F_CALENDAR)?.int(1)?.let(::HolidayCalendarRequest)
                    HolidayCalendar.SUB_ANSWER -> Ack(type, subtype, cmd.int(STATUS) ?: 0)
                    Alarms.SUB_LIST -> Alarms.parseList(cmd.message(F_SCHEDULE))
                    // It has no status for an alarm that it doesn't know: it sends back one of zeros (spec-message-formats.md §3).
                    Alarms.SUB_TOGGLE ->
                        AlarmsChanged(subtype, cmd.int(STATUS) ?: NOT_TAKEN.takeIf { cmd.message(F_SCHEDULE)?.has(Alarms.F_INFO) == true })
                    in ALARM_CHANGES -> AlarmsChanged(subtype, cmd.int(STATUS))
                    PhoneAlarm.SUB -> PhoneAlarm.parse(cmd.message(F_SCHEDULE))
                    WorldClocks.SUB_LIST -> WorldClockList(WorldClocks.parseList(cmd.message(F_SCHEDULE)))
                    WorldClocks.SUB_ADD, WorldClocks.SUB_REMOVE ->
                        WorldClocksChanged(subtype, cmd.message(F_SCHEDULE)?.int(WorldClocks.F_STATUS) ?: cmd.int(STATUS))
                    Tasks.SUB_LIST -> Tasks.parseList(cmd.message(F_SCHEDULE), java.time.ZoneId.systemDefault())
                        .let { (list, max) -> TaskList(list, max) }
                    Tasks.SUB_CREATE, Tasks.SUB_EDIT, Tasks.SUB_DELETE -> cmd.message(F_SCHEDULE).let {
                        TasksChanged(subtype, it?.int(Tasks.F_ACK_ID), it?.int(Tasks.F_ERROR) ?: cmd.int(STATUS))
                    }
                    Tasks.SUB_MARK -> Tasks.parseMark(cmd.message(F_SCHEDULE))?.let(::TaskMarked) ?: Ignored(type, subtype)
                    SUB_TODO_REQUEST -> Ignored(type, subtype)
                    else -> null
                }
                else -> null
            }
        }

        private fun notification(subtype: Int, n: ProtoMessage?): Incoming? = when (subtype) {
            Alerts.SUB_CALL_REJECT -> RejectCall
            Alerts.SUB_CALL_MUTE -> MuteCall
            Alerts.SUB_DISMISS -> n?.message(Alerts.F_DISMISS)?.messages(1)?.map(::ref)?.let(::DismissedOnBand)
            Alerts.SUB_OPEN_ON_PHONE -> n?.message(Alerts.F_OPEN_ON_PHONE)?.let { OpenOnPhone(ref(it)) }
            Alerts.SUB_SMS_REPLY -> smsReply(n)
            Alerts.SUB_ICON_QUERY -> n?.message(Alerts.F_ICON_QUERY)?.string(1)?.let(::IconQuery)
            Alerts.SUB_ICON -> n?.message(Alerts.F_ICON_REQUEST)?.let {
                IconRequest(ok = (it.int(1) ?: 0) == 0, pixelFormat = it.int(2) ?: -1, size = it.int(3) ?: 0)
            }
            Alerts.SUB_CANNED_GET -> n?.message(Alerts.F_CANNED)?.let {
                CannedReplies(replies = it.strings(2), min = it.int(1) ?: 0, max = it.int(3) ?: 0)
            }
            else -> null
        }

        private fun smsReply(n: ProtoMessage?): SmsReply {
            val bytes = n?.bytes(Alerts.F_SMS_REPLY) ?: return SmsReply(null, null, shape = "no reply field; notification fields ${n?.fieldNumbers?.sorted()}")
            val r = ProtoMessage.parse(bytes)
            val values = r.fieldNumbers.mapNotNull { f -> r.uint(f)?.let { f to it } }.toMap()
            val texts = r.fieldNumbers.filter { it !in values }.mapNotNull { f -> r.string(f)?.let { f to it } }.toMap()
            val others = (n.fieldNumbers - Alerts.F_SMS_REPLY).sorted()
            val shape = ProtoDump.describe(bytes, redact = true).replace('\n', ' ') + if (others.isEmpty()) "" else "; also notification fields $others"
            return SmsReply(number = r.string(4), message = r.string(2), values = values, texts = texts, shape = shape)
        }

        private fun phonebook(subtype: Int, p: ProtoMessage?, status: Int?): Incoming? = when (subtype) {
            Phonebook.SUB_LOOKUP -> p?.string(Phonebook.F_NUMBER)?.let(::ContactLookup)
            EmergencySos.SUB_GET -> EmergencyInfo(EmergencySos.parse(p))
            EmergencySos.SUB_SET -> EmergencyChanged(status)
            EmergencySos.SUB_HELP -> p?.message(EmergencySos.F_HELP)?.let { SosHelp(it.strings(1).size, it.int(2) == 1) }
            EmergencySos.SUB_HELP_ENDED -> SosHelpEnded
            // "Sync the phone's MIUI SOS contacts": MIUI only.
            EmergencySos.SUB_MIUI_SOS -> Ignored(Phonebook.TYPE, subtype)
            else -> null
        }

        private fun system(subtype: Int, s: ProtoMessage?): Incoming? = when (subtype) {
            Alerts.SYS_FIND_PHONE -> s?.int(Alerts.SYS_FIND_DEVICE)?.let { FindPhone(start = it == 0) }
            // The band's own 2/18 means the user tapped "found it"; a 0 would just echo our start.
            Alerts.SYS_FIND_BAND -> BandFound.takeIf { s != null && s.int(Alerts.SYS_FIND_DEVICE) != 0 }
            Alerts.SYS_SILENT_QUERY -> SilentModeQuery
            Alerts.SYS_SILENT_FROM_BAND ->
                // proto2 may leave out a false bool, so a present mode without the field means "not silent".
                s?.message(Alerts.SYS_SILENT_SET)?.message(1)?.let { SilentModeSet(it.bool(1) ?: false) }
            MiscSettings.SUB_GET, MiscSettings.SUB_FROM_BAND -> MiscSettings.parse(s)?.let(::Misc)
            CameraRemote.SUB_GET -> CameraRemote.enabled(s)?.let(::CameraRemoteState)
            Screenshots.SUB_PERMISSION_QUERY -> ScreenshotPermissionQuery.takeIf { Screenshots.asksToSave(s) }
            DeviceState.SUB_GET, DeviceState.SUB_CHANGED -> DeviceState.parse(subtype, s)?.let(::BandState)
            else -> null
        }

        private fun weather(subtype: Int, w: ProtoMessage?, status: Int?): Incoming? = when (subtype) {
            Weather.SUB_REQUEST -> w?.message(Weather.F_LOCATION)?.let { WeatherRequest(location(it)) }
            Weather.SUB_GET_LOCATIONS ->
                WeatherLocations(w?.message(Weather.F_LOCATIONS)?.messages(1)?.map(::location).orEmpty(), status)
            else -> null
        }

        private fun music(subtype: Int, m: ProtoMessage?): Incoming? = when (subtype) {
            Music.SUB_REQUEST -> MusicRequest
            Music.SUB_KEY -> m?.message(2)?.let { MediaButton(key = it.int(1) ?: -1, volume = it.int(2)) }
            else -> null
        }

        private fun location(m: ProtoMessage) = WeatherLocation(code = m.string(1).orEmpty(), name = m.string(2).orEmpty())

        private const val STATUS = 100
        private const val TYPE_SCHEDULE = 17
        private val ALARM_CHANGES = setOf(Alarms.SUB_CREATE, Alarms.SUB_EDIT, 3, Alarms.SUB_DELETE, Alarms.SUB_TOGGLE)
        private const val SUB_TODO_REQUEST = 21
        private const val F_SCHEDULE = 19

        private fun ref(m: ProtoMessage) =
            NotificationRef(id = m.int(1) ?: -1, packageName = m.string(2).orEmpty(), key = m.string(4)?.takeIf { it.isNotEmpty() })
    }
}
