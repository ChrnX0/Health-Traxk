package club.touchtech.openmemeband.data

import club.touchtech.openmemeband.OpenMemeBandApp
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.auth.AuthKey
import club.touchtech.openmemeband.protocol.auth.SessionKeys
import club.touchtech.openmemeband.protocol.features.BandCapabilities
import club.touchtech.openmemeband.protocol.messages.BatteryStatus
import club.touchtech.openmemeband.protocol.messages.DeviceInfo
import club.touchtech.openmemeband.protocol.messages.PhoneInfo
import club.touchtech.openmemeband.protocol.session.BandEvent
import club.touchtech.openmemeband.protocol.session.BandSession
import club.touchtech.openmemeband.protocol.session.Stage
import club.touchtech.openmemeband.protocol.transport.DataPayload
import club.touchtech.openmemeband.protocol.transport.FrameType
import club.touchtech.openmemeband.protocol.transport.SppV2Frame
import club.touchtech.openmemeband.protocol.transport.SppV2Reader
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** What the simulated band does with a request. */
enum class Answers {
    YES,

    /** Answers with an error code. */
    NO,
    SILENCE,

    /** Says yes and keeps its old value (writes only). */
    YES_BUT_KEEPS,

    /** Does it, and its answer never arrives (writes only). */
    YES_UNHEARD,
}

/** Writes protobuf fields; the protocol module's own writer is internal to it. */
class Fields {
    private val out = ByteArrayOutputStream()

    private fun varint(value: Long) {
        var v = value
        while (v and 0x7FL.inv() != 0L) {
            out.write(((v and 0x7F) or 0x80).toInt())
            v = v ushr 7
        }
        out.write(v.toInt())
    }

    fun int(field: Int, value: Int) = apply {
        varint((field shl 3).toLong())
        varint(value.toLong() and 0xFFFFFFFFL)
    }

    fun bool(field: Int, value: Boolean) = int(field, if (value) 1 else 0)

    fun bytes(field: Int, value: ByteArray) = apply {
        varint(((field shl 3) or 2).toLong())
        varint(value.size.toLong())
        out.write(value)
    }

    fun text(field: Int, value: String) = bytes(field, value.toByteArray())
    fun message(field: Int, value: Fields) = bytes(field, value.encode())
    fun encode(): ByteArray = out.toByteArray()
}

/** Reads what [Fields] writes. */
class Message(data: ByteArray) {
    val fields = mutableListOf<Pair<Int, Any>>()

    init {
        var at = 0
        fun varint(): Long {
            var value = 0L
            var shift = 0
            while (true) {
                val b = data[at++].toInt() and 0xFF
                value = value or ((b and 0x7F).toLong() shl shift)
                shift += 7
                if (b and 0x80 == 0) return value
            }
        }

        fun take(n: Int) = data.copyOfRange(at, at + n).also { at += n }
        while (at < data.size) {
            val tag = varint().toInt()
            fields += (tag ushr 3) to when (tag and 7) {
                0 -> varint()
                1 -> take(8)
                2 -> take(varint().toInt())
                5 -> take(4)
                else -> error("wire type ${tag and 7}")
            }
        }
    }

    fun int(field: Int) = (fields.lastOrNull { it.first == field }?.second as? Long)?.toInt()
    fun bytes(field: Int) = fields.lastOrNull { it.first == field }?.second as? ByteArray
    fun message(field: Int) = bytes(field)?.let(::Message)
    fun all(field: Int) = fields.filter { it.first == field }.mapNotNull { it.second as? ByteArray }
    fun text(field: Int) = bytes(field)?.let { String(it) }
    fun float(field: Int) = bytes(field)?.let { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).getFloat() }
}

/**
 * A made-up Band 10 at the other end of the app's real session. It keeps what the app writes, sends
 * what the app reads, and can say no, stay silent or keep its own value. [commands] has everything it was sent.
 *
 * As a [BAND_10] it takes, ignores and refuses the commands that firmware 3.2.7 does ([BandCommands]). [ANOTHER] takes them all.
 *
 * [connect] puts it straight into a logged-in session. [turnOn] only puts it in reach: the app's own service then has to find
 * it and log in, as on a phone.
 */
class SimulatedBand(private val app: OpenMemeBandApp, private val address: String = ADDRESS, private val serial: String = "SIMULATED/0001") {
    @Volatile var writes = Answers.YES

    @Volatile var reads = Answers.YES

    /**
     * How soon after a write another one to the same service is lost without a word. A Band 10 was never seen doing it:
     * the two requests that seemed lost this way are ones it doesn't answer at all. 0 takes everything.
     */
    @Volatile var busyMs = 0L

    /** How long the band takes to answer. */
    @Volatile var answerMs = 40L
    private val lastWrite = mutableMapOf<Int, Long>()

    /** "type/subtype", oldest first. */
    val commands = CopyOnWriteArrayList<String>()

    /** How many times each of [commands] came with nothing else in between, at the most. Where app and band answer each other for ever it has no end. */
    fun mostInARow(): Map<String, Int> = buildMap {
        var last = ""
        var times = 0
        commands.forEach { command ->
            times = if (command == last) times + 1 else 1
            last = command
            put(command, maxOf(times, this[command] ?: 0))
        }
    }

    /** Requests, as in [commands], that get lost on the way: the band does nothing and says nothing. */
    val deafTo = CopyOnWriteArraySet<String>()

    /** Writes, as in [commands], that it says no to, whatever it says to the others. */
    val refuses = CopyOnWriteArraySet<String>()

    /** What the app sent, as in [commands], though this band has nothing for it: it ignored that, or said that it doesn't know it. */
    val inVain = CopyOnWriteArraySet<String>()

    /** What the app sent that a Band 10 can't read ([BandFormats]). It drops the whole message, or only what it doesn't know, and says nothing of it. */
    val unreadable = CopyOnWriteArraySet<String>()

    /** What this band said that no Band 10 says, or not in that way ([BandSays]). The app would be tested with an answer that it never gets. */
    val impossible = CopyOnWriteArraySet<String>()

    /** A setting that is one message: read with [get], written with [set], inside field [outer] then [inner]. */
    class Setting(
        val type: Int,
        val get: Int,
        val set: Int,
        val outer: Int,
        val inner: Int,
        value: ByteArray,
        /** What a Band 10 does with this one, where its program was read. Any other band has what it was sent, and tells it back. */
        private val ways: BandMonitors.Ways? = null,
    ) {
        /** What the band has. Set by a test, it is what someone left on the wrist. */
        @Volatile
        var value = value
            set(new) {
                field = new
                inUse = new
            }

        /** What its sensors go by: a write turned down halfway changes only [value]. */
        @Volatile
        var inUse = value
            private set

        /** True when it says yes. */
        internal fun take(asked: ByteArray, band10: Boolean): Boolean {
            val kept = ways?.takeIf { band10 }?.take(Message(value), Message(asked)) ?: BandMonitors.Kept(true, asked)
            val used = if (kept.ok) kept.value else inUse
            value = kept.value
            inUse = used
            return kept.ok
        }

        internal fun tell(band10: Boolean) = ways?.takeIf { band10 }?.tell(Message(value)) ?: value
    }

    val nightMode = Setting(2, 10, 11, 4, 23, Fields().int(1, 2).message(2, time(22, 0)).message(3, time(7, 0)).encode())
    val stress = Setting(8, 14, 15, 10, 10, Fields().bool(1, true).message(2, Fields().bool(1, false).int(2, 80)).encode())
    val appMenu = Setting(2, 29, 30, 4, 10, BandPreferences.APPS, BandPreferences.apps)
    val workoutList = Setting(2, 39, 40, 4, 14, BandPreferences.WORKOUTS)
    val alwaysOn = Setting(2, 65, 66, 4, 11, Fields().int(1, 1).message(2, time(8, 0)).message(3, time(20, 0)).encode())
    val raiseToWake = Setting(2, 24, 25, 4, 7, Fields().int(1, 0).message(2, time(7, 0)).message(3, time(23, 0)).encode())
    val heartRate = Setting(
        8, 10, 11, 10, 8, Fields().bool(1, false).int(2, 10).bool(3, false).int(4, 120).message(8, Fields().bool(1, false).int(2, 40)).encode(),
        BandMonitors.heart,
    )

    /** Every 30 minutes, for a band that has a choice of how often: a Band 10 hasn't. */
    val spo2 = Setting(8, 8, 9, 10, 7, Fields().bool(1, true).int(2, 2).int(3, 30).message(4, Fields().bool(1, true).int(2, 90)).encode(), BandMonitors.oxygen)
    val standing = Setting(
        8, 12, 13, 10, 9,
        Fields().bool(1, true).message(2, time(8, 0)).message(3, time(22, 0)).bool(4, true).message(6, time(12, 0)).message(7, time(14, 0)).encode(),
    )
    val goalAlert = Setting(8, 21, 22, 10, 13, Fields().bool(1, false).bool(2, false).encode())
    val vitality = Setting(8, 35, 36, 10, 14, Fields().bool(1, false).bool(2, false).encode())
    val goalsShown = Setting(8, 42, 43, 10, 38, BandPreferences.GOALS, BandPreferences.goalsShown)
    val lock = Setting(2, 9, 21, 4, 19, BandPreferences.LOCK, BandPreferences.lock)

    /** Whether its Camera is a remote for the phone's. A Band 10 has no such setting: there it always is. */
    val cameraRemote = Setting(2, 7, 8, 4, 15, Fields().bool(1, false).encode())
    private val settings =
        listOf(nightMode, stress, appMenu, workoutList, alwaysOn, raiseToWake, heartRate, spo2, standing, goalAlert, vitality, goalsShown, lock, cameraRemote)

    /** Whether a notification lights its screen up. */
    @Volatile
    var lightsUp = true

    /** The model it says it is. What a Band 10 does with its settings is known from its program ([BandMonitors]); [ANOTHER] just has what it was sent. */
    @Volatile
    var model = BAND_10

    /** False for a band that keeps an alarm's time and loses its days. */
    @Volatile
    var keepsDays = true

    /** Whether its alarms can go by [daysOff]. The program of firmware 3.2.7 says yes. */
    @Volatile
    var alarmsByDaysOff = true
    val daysOff = BandDaysOff()

    /** It wants the days off of this year and of the next, as it does when a day has gone by since it was last told. */
    fun askForDaysOff() = LocalDate.now().year.let { year -> listOf(year, year + 1) }.forEach { year -> send(17, 7) { it.message(19, Fields().message(7, Fields().int(1, year))) } }

    /** Id and the alarm's own message. The id is its place in the band's list, 0 to 9: see [place]. A test may look at it while the app changes it. */
    val alarms = CopyOnWriteArrayList(listOf(1 to alarm(6, 30, on = true), 2 to alarm(9, 0, on = false)))

    /** The alarm that rings on it now. */
    val alarmPage = BandAlarmPage(this)
    val tasks = CopyOnWriteArrayList(listOf(1 to task("Pagar a conta de luz")))
    val clocks = CopyOnWriteArrayList(listOf("C173"))

    /** The look of an [editable] one can be chosen among its [styles]. One that is [builtIn] came with the band, which also says that it can be removed. */
    class Face(
        val id: String,
        val name: String,
        @Volatile var current: Boolean,
        val removable: Boolean,
        val styles: List<String> = emptyList(),
        val version: Int = 1,
        val builtIn: Boolean = false,
        /** Place → what is in it. */
        val slots: MutableMap<String, String> = mutableMapOf(),
        val positions: Int = 1,
        val editable: Boolean = styles.isNotEmpty(),
    ) {
        /** Which of [styles] is in use. */
        @Volatile var style = 0
        @Volatile var position = 0
        @Volatile var colour = 0

        /** Deleted, as far as the phone hears. */
        @Volatile var hidden = false
    }

    @Volatile var firmware = "3.2.7"

    val faces = CopyOnWriteArrayList(listOf(Face("101", "Clássico", current = true, removable = false), Face("903", "Montanha azul", current = false, removable = true)))

    /** Says in its list which version of each face it has. */
    @Volatile var tellsVersions = true
    val looks = BandFaces(this)

    class QuickApp(val id: String, val name: String, val removable: Boolean = true, val version: Int = 1)

    val apps: MutableList<QuickApp> = CopyOnWriteArrayList()

    /** What only the phone knows. */
    val fromPhone = BandFromPhone()
    val weather = BandWeather { code, name -> send(10, 3) { it.message(12, Fields().message(5, Fields().text(1, code).text(2, name))) } }

    val music = BandMusic { subtype, body -> send(18, subtype, body = body) }

    /** Those of [apps] that are ours, once opened. */
    val miniApps = BandMiniApps(this)

    /** 20/6 and 20/9: what an app on the band asks or says. */
    internal fun sendApp(subtype: Int, body: Fields) = send(20, subtype) { it.message(22, body) }

    var replies = listOf("Não posso falar agora", "Já te ligo")
    val vibrations = BandVibrations()
    val widgets = BandWidgets()

    /** What it does when something arrives, each 1 for yes and 2 for no: lights up, only with the phone locked, only on the wrist. */
    var wakes = 1
    var onlyLocked = 2
    var onlyWorn = 1

    /** 1 shows alerts with the wrist down, 2 doesn't, and a band without the option says 0. */
    var wristDown = 1
    var wornAs = 0
    var sos: ByteArray? = Fields().bool(1, false).int(5, 0).bool(6, false).int(7, 0).encode()
    private var nextId = 10

    /** What the band has counted today, as its own face shows it. */
    data class Counters(val steps: Int = 0, val kcal: Int = 0, val heartRate: Int = 0, val standingHours: Int = 0)

    @Volatile var counters = Counters()

    /** Whether the app asked for [counters] on this connection. A new connection has to ask again. */
    @Volatile private var counting = false

    /** Stops saying [counters] without having been asked to. Nobody has checked whether a real one ever does. */
    fun hush() {
        counting = false
    }

    /** What the band's own face shows. The app hears of a change only when it asks. */
    @Volatile var battery = BatteryStatus(72, false)

    /** How many milliseconds before [connect] it told its [battery]. */
    @Volatile var batteryAge = 0L

    @Volatile var worn = true
        private set

    /** It takes its wearer for asleep. */
    val asleep: Boolean get() = bedtime.asleep

    /** Put on the wrist or taken off it. A Band 10 that has a PIN locks as it leaves, and going back doesn't open it. It tells the phone nothing of all this. */
    fun wear(on: Boolean) {
        worn = on
        if (!on && model == BAND_10) pin?.let { lock.value = BandPreferences.withPin(it, locked = true) }
    }

    /** The PIN that a Band 10 has now. */
    val pin: String? get() = Message(lock.value).text(2)

    /** Someone types [pin] on the band while it is locked. True when that opens it. */
    fun type(pin: String): Boolean {
        check(Message(lock.value).int(3) == 1) { "it isn't locked, and asks for nothing" }
        if (pin != this.pin) return false
        lock.value = BandPreferences.withPin(pin)
        return true
    }

    /** Put on the charger or taken off it. The band says so by itself, but not how full it is. */
    fun charge(on: Boolean) {
        battery = battery.copy(charging = on)
        wear(!on)
        send(2, 79) { it.message(4, Fields().message(49, Fields().int(1, yesNo(on)).int(2, yesNo(worn)))) }
    }

    /** Falls asleep or wakes up, as the band sees it. A real one gives no word on that: all it does is ask about the phone. */
    fun sleep(on: Boolean) = if (on) bedtime.sleep() else bedtime.getUp()

    private fun yesNo(on: Boolean) = if (on) 1 else 2

    val memory = BandMemory()

    /** What stands beside the switch of light and movement. The program of firmware 3.2.7 only keeps it. */
    @Volatile
    var lightNumber = 3
    val sleepQuestion = BandSleepQuestion()
    val recordings = BandRecordings()
    val diary = BandDiary()

    /** Nobody has timed how often a real one says [counters]: every second, or only when one of them changes and whenever it is asked. */
    @Volatile var tellsOnlyChanges = false
    private var told: Counters? = null

    /** Something on its screen: a message, or with [call] the screen of a call that rings. With [opens] it has the button "Open on phone". */
    class Notice(
        val title: String,
        val body: String,
        val call: Boolean,
        val app: String,
        val appName: String,
        val key: String?,
        val replies: Boolean,
        val opens: Boolean,
        val live: LiveCard? = null,
    )

    /** What was sent to the wrist and is still there, by its id. The band keeps it until it is told that it was read. */
    val notices = ConcurrentHashMap<Int, Notice>()

    /** The title of each one that lit the screen and made it vibrate, the oldest first. A live one that is only renewed does neither. */
    val popUps = CopyOnWriteArrayList<String>()

    /** Who is calling, as its call screen says. */
    val caller: String? get() = notices.values.firstOrNull { it.call }?.body

    /** The call screen has a way to the quick replies: only where the phone says so. */
    val offersReplies: Boolean get() = notices.values.any { it.call && it.replies }

    /** What the phone said of the last quick reply: that it went, or that it didn't. */
    @Volatile var replyWent: Boolean? = null

    /** Asks the phone whose [number] it is. What it is told goes to [namedAs]. */
    fun asksWhose(number: String) = send(21, 2) { it.message(23, Fields().text(2, number)) }

    /** The name and the number of the last answer to [asksWhose]. */
    @Volatile var namedAs: Pair<String, String>? = null
        private set

    /** Vibrating so that it is found. */
    @Volatile var sought = false
        private set

    /** Someone found it, and stopped it there. */
    fun found() {
        sought = false
        send(2, 18) { it.message(4, Fields().int(5, 1)) }
    }

    /** "Find phone", which makes the phone ring. */
    fun findPhone() = send(2, 17) { it.message(4, Fields().int(5, 0)) }

    /** "Reject" on the call screen. It names no call. */
    fun turnDownCall() = send(7, 2) { it.message(9, Fields().message(2, Fields().int(1, 0))) }

    /** "Ignore" on the call screen, which leaves the call ringing. */
    fun muteCall() = send(7, 5) { it.message(9, Fields().message(2, Fields().int(1, 0))) }

    /** One of the quick replies picked on the call screen. A Band 10 then turns the call down by itself, about 60 ms later. */
    fun replyToCall(text: String) {
        check(offersReplies) { "nothing to pick on the call screen" }
        val number = caller.orEmpty()
        send(7, 13) { it.message(9, Fields().message(12, Fields().int(1, 1).text(2, text).int(3, 1).text(4, number))) }
        after(60) { turnDownCall() }
    }

    private fun named(id: Int, notice: Notice) = Fields().int(1, id).text(2, notice.app).also { fields -> notice.key?.let { fields.text(4, it) } }

    /** A message swiped away on the wrist. */
    fun clear(id: Int) = notices.remove(id)?.let { gone -> send(7, 1) { it.message(9, Fields().message(4, Fields().message(1, named(id, gone)))) } }

    /** "Open on phone", the one button that a message can have. */
    fun openOnPhone(id: Int) {
        val notice = notices.getValue(id)
        check(notice.opens) { "\"${notice.title}\" has no such button on the wrist" }
        send(7, 8) { it.message(9, Fields().message(2, named(id, notice))) }
    }

    /** Says [counters] about once a second for as long as it was asked to. */
    private fun count() {
        if (!counting) return
        val now = counters
        if (!tellsOnlyChanges || now != told) {
            told = now
            send(8, 47) { it.message(10, Fields().message(39, Fields().int(1, now.steps).int(2, now.kcal).int(4, now.heartRate).int(6, now.standingHours))) }
        }
        after(1_000, ::count)
    }

    /**
     * What a workout begun on the wrist says of itself each second. By the program of firmware 3.2.7 that is nothing, and a real one
     * said nothing either (2026-12-23). The other two are there in case one does.
     */
    enum class Telling { NUMBERS, NO_PULSE, NOTHING }

    val training = BandTraining(this)

    /** What it wants to know of the phone while its wearer may be falling asleep. */
    val bedtime = BandBedtime(this)

    /** The workout going on, which the band counts whether the phone listens or not. */
    val exercise: BandTraining.Exercise? get() = training.exercise

    /** Someone starts a workout on the wrist. It begins once the screen has counted 3, 2, 1. */
    fun startWorkout(sport: Int, telling: Telling = Telling.NOTHING) = training.start(sport, telling)

    /** Someone only looks at the page a workout begins from. */
    fun openWorkoutPage(sport: Int) = training.open(sport)

    fun leaveWorkoutPage() = training.leave()

    fun pauseWorkout() = training.pause()

    fun resumeWorkout() = training.resume()

    /** Someone ends it on the wrist. With one [tooShort] the band asks whether to end it all the same, and then keeps nothing of it. */
    fun finishWorkout(tooShort: Boolean = false): BandWorkout = training.finish(tooShort)

    fun alarmOn(id: Int): Boolean = Message(alarms.first { it.first == id }.second).int(5) == 1

    /** The id that the alarm at [hour]:[minute] has by now. */
    fun alarmAt(hour: Int, minute: Int): Int? = alarms.firstOrNull { (_, own) -> Message(own).message(2)!!.let { it.int(1) == hour && it.int(2) == minute } }?.first

    /** How alarm [id] repeats, and its days when it has days of its own. */
    fun alarmRepeat(id: Int): Pair<Int?, Int?> = Message(alarms.first { it.first == id }.second).let { it.int(3) to it.int(4) }

    /** Not asked for by a band [outside]: there the app is on another machine. */
    private val connection by lazy { app.bandManager.connection }
    private val key = (AuthKey.parse("00112233445566778899aabbccddeeff") as AuthKey.ParseResult.Valid).key
    private val keys = SessionKeys.derive(key, ByteArray(16) { it.toByte() }, ByteArray(16) { (it + 1).toByte() })

    /** All that it does by itself, on one thread. It waits with delay(), as the app does: by two clocks an answer in time could come too late. */
    private val radio = CoroutineScope(Executors.newSingleThreadExecutor { Thread(it, "simulated band").apply { isDaemon = true } }.asCoroutineDispatcher())

    private fun field(owner: Any, name: String) = owner.javaClass.getDeclaredField(name).apply { isAccessible = true }

    /** What the app needs to know before it can connect: which band, and its key. */
    private fun pair(name: String) {
        SoftwareKeyStore.install()
        runBlocking {
            app.bandManager.settings.saveBand(SavedBand(address, name))
            app.bandManager.settings.saveAuthKey(key)
        }
    }

    /** Connects as if the band had just logged in. [capabilities] are the bits of a Band 10. */
    @Suppress("UNCHECKED_CAST")
    fun connect(capabilities: Long = CAPABILITIES, model: String = BAND_10, name: String = "Xiaomi Smart Band 10") {
        pair(name)
        this.model = model
        counting = false
        val reader = SppV2Reader()
        lateinit var session: BandSession
        session = BandSession(
            key, PhoneInfo(35, "Phone", "PT"),
            send = { bytes ->
                reader.feed(bytes).filter { it.type == FrameType.DATA }.forEach { frame ->
                    session.onBytes(SppV2Frame.ack(frame.sequence).encode())
                    val data = DataPayload.decode(frame.payload)
                    if (data.channel == DataPayload.CHANNEL_DATA) receivePart(data.body)
                    if (data.channel == DataPayload.CHANNEL_COMMAND) receive(if (data.encrypted) keys.encryptStream(data.body) else data.body)
                }
            },
            onEvent = {},
        )
        field(session, "keys").set(session, keys)
        field(session, "stage").set(session, Stage.READY)
        field(connection, "session").set(connection, session)
        field(connection, "addressInUse").set(connection, address)
        state().value = LinkState.Connected(DeviceInfo(model, firmware, serial), battery, logins.incrementAndGet())
        (field(connection, "_batteryReadAt").get(connection) as MutableStateFlow<Long?>).value = System.currentTimeMillis() - batteryAge
        (field(connection, "_capabilities").get(connection) as MutableStateFlow<BandCapabilities?>).value = BandCapabilities(capabilities)
        (field(connection, "_ready").get(connection) as MutableSharedFlow<Unit>).tryEmit(Unit)
        training.found()
    }

    @Suppress("UNCHECKED_CAST")
    private fun state() = field(connection, "_state").get(connection) as MutableStateFlow<LinkState>

    fun disconnect(state: LinkState = LinkState.Waiting(LinkError.DISCONNECTED, System.currentTimeMillis() + 60_000)) {
        counting = false
        training.lost()
        field(connection, "session").set(connection, null)
        this.state().value = state
    }

    /** The connection that the phone's own Bluetooth opened; null while out of reach, and after [connect]. */
    @Volatile private var line: BandLine? = null

    /** Reached over the phone's Bluetooth: what it says while there is no [line] is lost. */
    @Volatile private var onAir = false

    /** Logged in over the phone's Bluetooth. */
    internal val onLine: Boolean get() = line?.ready == true

    /** Whether the app hears it at all. */
    internal val linked: Boolean get() = onLine || !onAir && connection.isReady

    internal fun after(ms: Long, work: () -> Unit) {
        radio.launch {
            delay(ms)
            runCatching(work).onFailure { failure = failure ?: it }
        }
    }

    /** Pairs it with the phone and puts it in reach. The app finds it once its service looks for it. */
    fun turnOn() {
        pair("Xiaomi Smart Band 10")
        onAir = true
        ShadowBandSocket.inReach = this
    }

    /** In reach of whoever finds it, with no app in this process ([BandOutside]). */
    internal fun outside() = apply { onAir = true }

    /** Called by the phone's socket, which has just found the band. */
    internal fun pickUp(): BandLine = BandLine(this, key, CAPABILITIES).also {
        counting = false
        miniApps.phoneGone()
        line = it
    }

    /**
     * What a Band 10 says by itself as soon as a phone has logged in (seen on one, docs/protocol/transport.md §5): where it is
     * worn, what is playing?, the holidays of this year and the next?, and the weather of the places another app left on it?
     */
    internal fun greet() {
        send(2, 42) { it.message(4, Fields().message(35, Fields().message(3, Fields().int(1, wornAs)))) }
        send(18, 0)
        val year = LocalDate.now().year
        for (asked in listOf(year, year + 1)) send(17, 7) { it.message(19, Fields().message(7, Fields().int(1, asked))) }
        weather.askForWeather()
        training.found()
        bedtime.phoneBack()
    }

    /** Takes it too far away: both sides go silent, and the phone notices [noticedAfterMs] later. */
    fun carryAway(noticedAfterMs: Long = 300) {
        ShadowBandSocket.inReach = null
        val lost = line ?: return
        gone()
        lost.silent = true
        after(noticedAfterMs, lost::hangUp)
    }

    private fun gone() {
        line = null
        miniApps.phoneGone()
        bedtime.phoneGone()
        counting = false
        training.lost()
    }

    /** The phone closed the connection. */
    internal fun hungUp(by: BandLine) = onItsThread { if (line === by) gone() }

    internal fun onItsThread(work: () -> Unit) = after(0, work)

    /** What went wrong inside the simulated band itself, which its own thread would otherwise swallow. */
    @Volatile var failure: Throwable? = null

    /** [no] is for a refusal that the test asked for, whether a Band 10 says one or not. */
    fun send(type: Int, subtype: Int, no: Boolean = false, body: (Fields) -> Unit = {}) {
        val command = says(Fields().int(1, type).int(2, subtype).also(body).encode(), no)
        val open = line
        if (open != null) {
            after(answerMs) { open.say(command) }
            return
        }
        if (onAir) return
        val deliver = connection.javaClass.getDeclaredMethod("onEvent", BandEvent::class.java).apply { isAccessible = true }
        after(answerMs) { deliver.invoke(connection, BandEvent.Unhandled(type, subtype, command)) }
    }

    private fun sendFile(file: ActivityFile) = sendFile(file.raw, DataPayload.CHANNEL_ACTIVITY)

    /** Sends the night that nobody asked for. */
    internal fun handOverNight() {
        memory.night()?.let(::sendFile)
    }

    /** Sends a file in pieces, as the band does on a channel of their own. */
    private fun sendFile(raw: ByteArray, channel: Int) {
        val open = line ?: return
        val pieces = raw.toList().chunked(PIECE)
        pieces.forEachIndexed { i, piece ->
            open.say(byteArrayOf(pieces.size.toByte(), (pieces.size shr 8).toByte(), (i + 1).toByte(), ((i + 1) shr 8).toByte()) + piece, channel)
        }
    }

    /** Sends a file on the channel of bulk data, its [pieces] numbered already. False when nobody is there to take it. */
    private fun sendBulk(pieces: List<ByteArray>): Boolean {
        val open = line
        if (open != null) {
            if (!open.silent) pieces.forEach { open.say(it, DataPayload.CHANNEL_DATA) }
            return !open.silent
        }
        if (onAir) return false
        val deliver = connection.javaClass.getDeclaredMethod("onEvent", BandEvent::class.java).apply { isAccessible = true }
        pieces.forEach { deliver.invoke(connection, BandEvent.Bulk(it)) }
        return true
    }

    /** One part of a file that the app sends. */
    internal fun receivePart(bytes: ByteArray) = looks.part(bytes)

    internal fun receive(command: ByteArray) {
        val request = Message(command)
        val type = request.int(1) ?: 0
        val subtype = request.int(2) ?: 0
        commands += "$type/$subtype"
        if (reads(command) && "$type/$subtype" !in deafTo) answer(type, subtype, request)
    }

    /** Whether it can read [command] at all. */
    internal fun reads(command: ByteArray): Boolean {
        if (model != BAND_10) return true
        val read = BandFormats.read(command)
        unreadable += Message(command).let { "${it.int(1)}/${it.int(2)}" }.let { name -> (read.wrong + read.skipped).map { "$name: $it" } }
        return read.wrong.isEmpty()
    }

    /** [command], on its way to the phone. */
    internal fun says(command: ByteArray, no: Boolean = false): ByteArray {
        if (model == BAND_10) impossible += BandSays.strange(command, no)
        return command
    }

    private fun read(type: Int, subtype: Int, body: (Fields) -> Unit) = when (reads) {
        Answers.NO -> send(type, subtype, no = true) { it.int(STATUS, 1) }
        Answers.SILENCE -> Unit
        else -> send(type, subtype, body = body)
    }

    /** The status of a no. A Band 10 says 3 to what it knows and won't do, and 1 only to what it doesn't know. */
    private val turnsDown get() = if (model == BAND_10) 3 else 1

    /** The answers to a write about health: its field, empty for a yes, and without a [STATUS]. */
    private val healthYes: (Fields) -> Unit = { it.message(HEALTH, Fields()) }
    private val healthNo: (Fields) -> Unit = { it.message(HEALTH, Fields().text(3, "")) }

    private fun write(type: Int, subtype: Int, ok: (Fields) -> Unit = { it.int(STATUS, 0) }, no: (Fields) -> Unit = { it.int(STATUS, turnsDown) }, change: () -> Unit) {
        when (if ("$type/$subtype" in refuses) Answers.NO else writes) {
            Answers.NO -> return send(type, subtype, no = true, body = no)
            Answers.SILENCE -> return
            Answers.YES_UNHEARD -> return change()
            Answers.YES -> change()
            Answers.YES_BUT_KEEPS -> Unit
        }
        send(type, subtype, body = ok)
    }

    private fun answer(type: Int, subtype: Int, r: Message) {
        if (model == BAND_10) {
            val fate = BandCommands.fate(type, subtype)
            if (fate != Fate.TAKEN) inVain += "$type/$subtype"
            when (fate) {
                Fate.TAKEN -> Unit
                Fate.IGNORED -> return
                Fate.REFUSED -> return send(type, subtype) { it.int(STATUS, 1) }
            }
        }
        settings.firstOrNull { it.type == type && it.get == subtype }?.let { s ->
            return read(type, subtype) { it.message(s.outer, Fields().bytes(s.inner, s.tell(model == BAND_10))) }
        }
        settings.firstOrNull { it.type == type && it.set == subtype }?.let { s ->
            val now = DelayClock.now() / 1_000_000
            if (now - (lastWrite.put(type, now) ?: -busyMs) < busyMs) return
            val asked = r.message(s.outer)?.bytes(s.inner)
            var taken = true
            val change = { asked?.let { taken = s.take(it, model == BAND_10) } ?: Unit }
            // Taken without a word.
            if (model == BAND_10 && s === goalsShown) return change()
            // A yes to a new order of the apps is an empty list of them, and a no has something else in its place.
            val apps = model == BAND_10 && s === appMenu
            val yes: (Fields) -> Unit = {
                when {
                    s.outer == HEALTH -> healthYes(it)
                    apps -> it.message(s.outer, Fields().message(s.inner, Fields()))
                    else -> it.int(STATUS, 0)
                }
            }
            val no: (Fields) -> Unit = {
                when {
                    s.outer == HEALTH -> healthNo(it)
                    apps -> it.message(s.outer, Fields().message(3, Fields().text(1, "").text(2, "")))
                    else -> it.int(STATUS, turnsDown)
                }
            }
            return write(type, subtype, ok = { if (taken) yes(it) else no(it) }, no = no, change = change)
        }
        if (weather.hears("$type/$subtype", r)) return
        // The profile with its goals, the language, the calendar and the records: a Band 10 takes them without a word.
        if (model == BAND_10 && "$type/$subtype" in setOf("8/0", "2/6", "12/1", "8/52")) return fromPhone.take("$type/$subtype", r)!!.invoke()
        (fromPhone.take("$type/$subtype", r) ?: weather.take("$type/$subtype", r))?.let { return write(type, subtype, change = it) }
        when ("$type/$subtype") {
            "18/1" -> music.take(r)
            "2/1" -> send(type, subtype) { it.message(4, Fields().message(2, Fields().message(1, Fields().int(1, battery.levelPercent).int(2, if (battery.charging == true) 1 else 2)))) }
            "2/2" -> send(type, subtype) { it.message(4, Fields().message(3, Fields().text(1, serial).text(2, firmware).text(3, "").text(4, model))) }
            // A Band 10 never answers this one.
            "2/78" -> read(type, subtype) { it.message(4, Fields().message(48, Fields().bool(1, battery.charging == true).int(2, battery.levelPercent).bool(3, worn).bool(4, asleep))) }
            // The answer is the files themselves.
            "2/80" -> diary.asked(r.message(4)?.message(50), ::sendBulk)
            "8/1", "8/2" -> {
                // Someone who asks for the day's files is up: the night it is recording ends there (docs/protocol/spec-activity-sync.md §4.1).
                if (subtype == 1 && asleep && r.message(10)?.message(5)?.int(1) == 0) sleep(false)
                send(type, subtype) { out -> out.message(10, Fields().bytes(2, memory.listed(subtype == 1).fold(ByteArray(0)) { all, file -> all + file.id.toBytes() })) }
            }
            // The answer is the file itself. The band says nothing about one it no longer has.
            "8/3" -> r.message(10)?.bytes(2)?.let(memory::asked)?.let(::sendFile)
            "8/5" -> r.message(10)?.bytes(3)?.let { id ->
                memory.acknowledged(id)
                memory.unasked(id)?.let(::sendFile)
            }
            "8/61" -> read(type, subtype) { it.message(10, Fields().message(58, Fields().bool(1, memory.lightAndMovement).int(2, lightNumber))) }
            // It takes this one only whole, and says nothing to half of it.
            "8/62" -> r.message(10)?.message(58)?.let { asked ->
                val on = asked.int(1) ?: return
                val number = asked.int(2) ?: return
                write(type, subtype, ok = healthYes, no = healthNo) {
                    memory.lightAndMovement = on == 1
                    lightNumber = number
                }
            }
            "8/63" -> read(type, subtype) { it.message(10, Fields().message(59, sleepQuestion.told())) }
            "8/69" -> r.message(10)?.message(59)?.let { asked -> write(type, subtype, ok = healthYes, no = healthNo) { sleepQuestion.take(asked) } }
            "8/71", "8/72" -> recordings.listed(subtype == 71).forEach { ids -> send(type, subtype) { it.message(10, Fields().bytes(2, ids)) } }
            // As with 8/3, the answer is the file.
            "8/73" -> r.message(10)?.bytes(2)?.let(recordings::file)?.let { sendFile(it.raw, DataPayload.CHANNEL_STUDY) }
            "8/75" -> r.message(10)?.bytes(3)?.let(recordings::stored)
            "8/76" -> recordings.takes(r.message(10)?.message(60))?.let { asked -> write(type, subtype, ok = healthYes, no = healthNo) { recordings.study = asked } }
            "8/78" -> read(type, subtype) { it.message(10, Fields().message(62, recordings.told())) }
            "10/5" -> read(type, subtype) { it.message(12, weather.listPlaces()) }
            "21/3" -> r.message(23)?.message(3)?.let { namedAs = it.text(1).orEmpty() to it.text(2).orEmpty() }
            "8/26" -> {
                var code = 0
                write(type, subtype, ok = { it.message(10, training.answer(code)) }) { code = training.obey(r.message(10)?.message(20)) }
            }
            "8/29" -> read(type, subtype) { it.message(10, Fields().message(24, training.status())) }
            // The answer about the phone's position changes only what its page shows: it asks on.
            "8/30" -> training.answered(r.message(10)?.message(26))
            "8/48" -> training.place(r.message(10)?.message(40))
            "8/49" -> training.show(r.message(10)?.message(41))
            // Neither gets an answer: the counters themselves are the answer to the first.
            "8/45" -> {
                told = null
                if (!counting) {
                    counting = true
                    count()
                }
            }
            "8/46" -> counting = false
            // The periods that it keeps. With none, whether the list comes empty or doesn't come wasn't read.
            "8/20" -> read(type, subtype) { it.message(10, Fields().message(12, Fields())) }
            // Whichever of the three groups is asked for, a Band 10 tells them all, and it has nothing about a wrist that is down.
            "2/14" -> read(type, subtype) { out ->
                val asked = if (model == BAND_10) null else r.message(4)?.message(34)?.int(1)
                val told = Fields()
                if (asked == null || asked == 1) {
                    told.message(1, Fields().int(1, wakes).int(2, onlyLocked).int(3, onlyWorn).apply { if (model != BAND_10) int(4, wristDown) })
                }
                if (asked == null || asked == 2) told.message(2, Fields().bool(1, false))
                if (asked == null || asked == 4) told.message(3, Fields().int(1, wornAs))
                out.message(4, Fields().message(35, told))
            }
            "2/15" -> write(type, subtype, ok = { if (model == BAND_10) it.message(4, Fields()) else it.int(STATUS, 0) }) {
                val group = r.message(4)?.message(35)
                // 0 leaves it as it is.
                group?.message(1)?.let { asked ->
                    asked.int(1)?.takeIf { it != 0 }?.let { wakes = it }
                    asked.int(2)?.takeIf { it != 0 }?.let { onlyLocked = it }
                    asked.int(3)?.let { onlyWorn = it }
                    asked.int(4)?.let { wristDown = it }
                }
                group?.message(3)?.let { wornAs = it.int(1) ?: 0 }
            }
            // 0 starts it and 1 stops it. Seen on a real one: the answer is a status and nothing else.
            "2/18" -> write(type, subtype) { sought = r.message(4)?.int(5) == 0 }
            "2/46" -> read(type, subtype) { it.message(4, vibrations.list()) }
            "2/47", "2/58", "2/60", "2/61" -> {
                fun told(code: Int): (Fields) -> Unit = { it.message(4, Fields().message(43, Fields().int(1, code))) }
                var code = 0
                write(type, subtype, ok = { told(code)(it) }, no = told(BandVibrations.FAILED)) { code = vibrations.change(subtype, r.message(4)!!) }
            }
            "2/59", "2/103" -> vibrations.play(r.message(4))
            "2/83" -> read(type, subtype) { it.message(4, Fields().message(53, widgets.list())) }
            "2/84" -> write(type, subtype) { widgets.take(r.message(4)) }
            "2/85" -> read(type, subtype) { it.message(4, Fields().message(54, widgets.all())) }
            "4/0" -> read(type, subtype) { it.message(6, looks.list()) }
            "4/1", "4/2" -> write(type, subtype, ok = { it.message(6, Fields().bool(4, true)) }, no = { it.message(6, Fields().bool(4, false)) }) {
                r.message(6)?.text(2).let { looks.soon { if (subtype == 1) looks.wear(it) else looks.delete(it) } }
            }
            "4/4" -> send(type, subtype) { it.message(6, Fields().int(5, looks.prepare(r.message(6)?.message(6)))) }
            "4/11" -> {
                val asked = r.message(6)?.message(12)
                fun answer(code: Int): (Fields) -> Unit = { it.message(6, Fields().message(13, Fields().text(1, asked?.text(1).orEmpty()).int(2, code))) }
                var code = BandFaces.DONE
                write(type, subtype, ok = { answer(code)(it) }, no = answer(BandFaces.REFUSED)) { code = looks.edit(asked) }
            }
            "22/0" -> send(type, subtype) { it.message(24, looks.announced(r.message(24)?.message(1))) }
            // Erase everything and unpair: a real band answers by going away.
            "2/0" -> Unit
            "20/0" -> read(type, subtype) { out ->
                val list = Fields().apply { apps.forEach { message(1, Fields().text(1, it.id).bytes(2, byteArrayOf(1, 2)).int(3, it.version).bool(4, it.removable).text(5, it.name)) } }
                out.message(22, Fields().message(1, list))
            }
            "20/1" -> send(type, subtype) { it.message(22, Fields().message(3, Fields().int(1, miniApps.prepare(r.message(22)?.message(2))))) }
            // Whether it went is only seen in the list.
            "20/3" -> if (writes == Answers.YES && "20/3" !in refuses) miniApps.remove(r.message(22)?.message(5)?.text(1))
            "20/4" -> r.message(22)?.message(6)?.message(1)?.text(1)?.let(miniApps::open)
            "20/7" -> r.message(22)?.message(8)?.let { miniApps.phoneIs(it.message(1)?.text(1), there = it.int(2) == 1) }
            "20/8" -> r.message(22)?.message(9)?.let { miniApps.hears(it.message(1)?.text(1), it.bytes(2)!!.decodeToString()) }
            "7/0" -> r.message(9)?.message(3)?.message(1)?.let {
                val id = it.int(7) ?: 0
                val live = it.message(14)?.let(LiveCard::read)
                check(live == null || model == BAND_10) { "nobody knows what $model does with a live notice" }
                check(live != null || notices[id]?.live == null) { "nobody knows what the band does with a message for the card of a live notice" }
                notices[id] = Notice(it.text(3).orEmpty(), it.text(5).orEmpty(), call = it.int(8) == 1, app = it.text(1).orEmpty(), appName = it.text(2).orEmpty(), key = it.text(12), replies = it.int(11) == 1, opens = it.text(12) != null && it.int(13) == 1, live = live)
                if (live?.quiet != true) popUps += it.text(3).orEmpty()
            }
            "7/1" -> r.message(9)?.message(4)?.all(1)?.forEach { notices.remove(Message(it).int(1) ?: 0) }
            "7/6" -> read(type, subtype) { it.message(9, Fields().bool(7, lightsUp)) }
            // It has no way of saying no to this one.
            "7/7" -> write(type, subtype, ok = { it.message(9, Fields()) }) { lightsUp = r.message(9)?.int(7) == 1 }
            "7/9" -> read(type, subtype) { out -> out.message(9, Fields().message(9, Fields().int(1, 1).apply { replies.forEach { text(2, it) } }.int(3, 5))) }
            // 1 is for some of them that didn't fit, and 2 for none taken.
            "7/12" -> write(type, subtype, ok = { it.message(9, Fields().int(11, 0)) }, no = { it.message(9, Fields().int(11, 2)) }) {
                replies = r.message(9)!!.message(9)!!.all(2).map { String(it) }
            }
            "7/14" -> replyWent = r.message(9)?.int(13) == 0
            "17/0" -> read(type, subtype) { out ->
                out.message(19, Fields().message(1, listing(alarms.sortedBy { it.first }, ALARMS).bool(3, alarmsByDaysOff).bool(4, true)))
            }
            "17/6" -> {
                var status = 0
                write(type, subtype, ok = { it.int(STATUS, status) }) { status = daysOff.take(r.message(19)) }
            }
            "17/1" -> place(subtype, r.message(19)!!.message(2)!!)
            "17/2" -> r.message(19)!!.message(3)!!.let { place(subtype, it.message(2)!!, out = it.int(1)) }
            "17/5" -> {
                val info = r.message(19)!!.message(3)!!
                val at = alarms.indexOfFirst { it.first == info.int(1) }
                if (at < 0) return send(type, subtype, no = true, body = noAlarm)
                write(type, subtype, ok = { it.message(19, Fields()) }, no = noAlarm) { alarms[at] = alarms[at].first to kept(info.message(2)!!) }
            }
            "17/4" -> {
                val asked = r.message(19)!!.message(5)!!
                val all = ids(asked).all { id -> alarms.any { it.first == id } }
                write(type, subtype, ok = { if (all) it.message(19, Fields()) else noAlarm(it) }, no = noAlarm) { remove(alarms, asked) }
            }
            // Nothing comes back until the alarm ends there.
            "17/16" -> alarmPage.take(r.message(19)?.message(16))
            "17/10" -> read(type, subtype) { out -> out.message(19, Fields().message(11, Fields().apply { clocks.forEach { text(1, it) } })) }
            "17/11" -> {
                var status = 0
                write(type, subtype, ok = { it.message(19, Fields().int(13, status)) }) { status = add(r.message(19)!!.message(11)!!.all(1).map { String(it) }) }
            }
            "17/13" -> write(type, subtype, ok = { it.message(19, Fields().int(13, 0)) }) { clocks -= r.message(19)!!.message(11)!!.all(1).map { String(it) }.toSet() }
            "17/14" -> read(type, subtype) { out -> out.message(19, Fields().message(10, listing(tasks, 50))) }
            "17/15" -> write(type, subtype, ok = { it.message(19, Fields().int(4, nextId - 1)) }) { tasks += nextId++ to r.message(19)!!.bytes(14)!! }
            "17/17" -> {
                val task = r.message(19)!!.message(15)!!
                val no: (Fields) -> Unit = { it.message(19, Fields().int(8, 1)) }
                val has = tasks.any { it.first == task.int(1) }
                write(type, subtype, ok = { if (has) it.message(19, Fields().int(4, task.int(1)!!)) else no(it) }, no = no) { replace(tasks, task) }
            }
            // 3 is for one that it didn't have.
            "17/18" -> {
                val asked = r.message(19)!!.message(17)!!
                val all = ids(asked).all { id -> tasks.any { it.first == id } }
                write(type, subtype, ok = { it.message(19, Fields().int(8, if (all) 0 else 3)) }, no = { it.message(19, Fields().int(8, 3)) }) { remove(tasks, asked) }
            }
            // A task ticked or unticked on the phone. It says nothing back.
            "17/20" -> if (writes == Answers.YES) r.message(19)!!.message(18)!!.let { tick(it.int(1), it.int(3)) }
            "21/0" -> read(type, subtype) { out -> sos?.let { out.message(23, Fields().bytes(1, it)) } ?: out.int(STATUS, 1) }
            "21/1" -> write(type, subtype) { sos = r.message(23)!!.bytes(1)!! }
            // Neither gets an answer.
            "23/19" -> bedtime.screenIs(r.message(25)?.message(16))
            "23/22" -> bedtime.moved(r.message(25)?.message(17))
        }
    }

    private fun listing(items: List<Pair<Int, ByteArray>>, max: Int) = Fields().apply { items.forEach { (id, own) -> message(1, Fields().int(1, id).bytes(2, own)) } }.int(2, max)

    /**
     * Firmware 3.2.7 puts an alarm in the first free place of its list, also one that it takes [out] to change. That place is its id, which
     * the answer tells (docs/protocol/spec-weather-music-schedule.md §3.3). With no place left, or asked to change one that it doesn't
     * have, it says 3 where the new id goes, as if that were it.
     */
    private fun place(subtype: Int, asked: Message, out: Int? = null) {
        fun told(id: Int): (Fields) -> Unit = { it.message(19, Fields().int(4, id)) }
        val free = (0 until ALARMS).firstOrNull { place -> place == out || alarms.none { it.first == place } }
        if (free == null || out != null && alarms.none { it.first == out }) return send(17, subtype, body = told(3))
        write(17, subtype, ok = told(free), no = told(3)) {
            // Whoever looks meanwhile finds one of the two.
            val old = alarms.filter { it.first == out }
            alarms += free to kept(asked)
            alarms.removeAll(old)
        }
    }

    /** [asked] as firmware 3.2.7 keeps an alarm: by its days, and any repeat it has no days for, 4 included, as one that rings once. */
    private fun kept(asked: Message): ByteArray {
        val days = asked.int(4) ?: 0
        val (repeat, own) = when (asked.int(3)) {
            1 -> 1 to 0
            2 -> 2 to 0
            3 -> 3 to 0
            5 -> when {
                !keepsDays || days == 0 -> 0 to 0
                days == 0x7F -> 1 to 0
                else -> 5 to days
            }
            else -> 0 to 0
        }
        return Fields().bytes(2, asked.bytes(2)!!).int(3, repeat).apply { if (own != 0) int(4, own) }.int(5, asked.int(5) ?: 0).int(7, asked.int(7) ?: 0).encode()
    }

    /**
     * Cities for its world clock, and the status it answers: 2 for a full list, which it looks at once for all that come together, and 1
     * when it knows none of them. One that it has already, and one that it doesn't know, it leaves out without a word.
     */
    private fun add(cities: List<String>): Int {
        val known = cities.filter { model != BAND_10 || CITY.matches(it) }
        return when {
            clocks.size >= CITIES -> 2
            known.isEmpty() -> 1
            else -> 0.also { clocks += known.distinct() - clocks.toSet() }
        }
    }

    private fun tick(id: Int?, status: Int?) {
        val at = tasks.indexOfFirst { it.first == id }
        if (at < 0 || status == null) return
        val rest = Fields().apply { Message(tasks[at].second).fields.filter { it.first != 8 }.forEach { (field, value) -> if (value is Long) int(field, value.toInt()) else bytes(field, value as ByteArray) } }
        tasks[at] = tasks[at].first to rest.int(8, status).encode()
    }

    private fun replace(items: MutableList<Pair<Int, ByteArray>>, new: Message) {
        val at = items.indexOfFirst { it.first == new.int(1) }
        if (at >= 0) items[at] = items[at].first to new.bytes(2)!!
    }

    private fun ids(which: Message) = which.fields.map { (it.second as Long).toInt() }

    private fun remove(items: MutableList<Pair<Int, ByteArray>>, which: Message) = ids(which).let { ids -> items.removeAll { it.first in ids } }

    /** How it says that it doesn't have an alarm: as one with nothing in it, and with no error. */
    private val noAlarm: (Fields) -> Unit = {
        it.message(19, Fields().message(3, Fields().int(1, 0).message(2, Fields().message(2, time(0, 0)).int(3, 0).bool(5, false))))
    }

    init {
        made += this
    }

    companion object {
        /** Those of the running test. As it ends, each is asked whether it broke and what it was sent [inVain]. */
        internal val made = CopyOnWriteArrayList<SimulatedBand>()

        /** Of all bands, for the app may go from one to another. Far from the numbers that the app gives to its own logins. */
        private val logins = AtomicInteger(1_000_000)

        /** What the app may send a Band 10 [inVain]. */
        val ASKED_ANYWAY = setOf(
            // The night mode. Another model has it, and a no at each connection is how the app learns that this one hasn't.
            "2/10",
            // Whether it is worn, asleep or charging. It tells a change by itself, and the app stops asking after three times.
            "2/78",
        )
        const val STATUS = 100

        /** How many alarms it has room for. */
        private const val ALARMS = 10
        private const val CITIES = 20
        private val CITY = Regex("C\\d+")

        /** The field with everything about health. The band answers a write to it with this field, empty for a yes, and without a [STATUS]. */
        private const val HEALTH = 10
        const val BAND_10 = "M2459B1"

        /** No model that there is. */
        const val ANOTHER = "M0000B1"
        const val ADDRESS = "AA:BB:CC:DD:EE:FF"
        const val CAPABILITIES = 0xF7EEFF3FL

        /** Bytes of a file in one frame. What a Band 10 picks isn't known; it only has to fit a frame. */
        private const val PIECE = 4_000

        fun time(hour: Int, minute: Int) = Fields().int(1, hour).int(2, minute)

        fun alarm(hour: Int, minute: Int, on: Boolean) = Fields().message(2, time(hour, minute)).int(3, 1).bool(5, on).int(7, 2).encode()

        /** On 28 December of [year], at 15:00. With [days] of the week, bit 0 for Monday, it comes back on each of them from then on. */
        fun task(text: String, year: Int = 2030, days: Int = 0) = Fields().message(1, Fields().int(1, year).int(2, 12).int(3, 28)).message(2, time(15, 0))
            .int(3, if (days == 0) 0 else 5).int(4, days.coerceAtLeast(1)).text(5, text).int(7, 2).int(8, 1).encode()
    }
}
