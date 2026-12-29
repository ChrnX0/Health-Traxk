package club.touchtech.openmemeband.features

import android.content.Context
import android.text.format.DateFormat
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.ReadinessCalc
import club.touchtech.openmemeband.health.RestTimesStore
import club.touchtech.openmemeband.health.SleepReferences
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.health.TraxkNotes
import club.touchtech.openmemeband.health.stages
import club.touchtech.openmemeband.health.whole
import club.touchtech.openmemeband.protocol.activity.NightStrip
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.activity.StrengthPlan
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.rules.Elapsed
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.TimeZone
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/**
 * The phone side of the Traxk band app (bandapp/traxk): last night and the next strength sessions for the
 * band to keep, and the moods and sets noted there. The band app only hears us while it's open, so
 * everything goes out when it says hello, and the night again when a sync brings new data while it's
 * probably still open. Of the plan of the sessions it is told only the version, and asks for the pieces
 * when it hasn't that one.
 *
 * Health values, moods and exercise names are never logged: logs say how many.
 */
class TraxkBandApp(
    private val context: Context,
    private val link: BandAppLink,
    private val scope: CoroutineScope,
    private val store: HealthStore,
    syncedData: Flow<Long>,
    /** Whether the wrist counts the repetitions of a set. */
    private val countsReps: StateFlow<Boolean>,
    /** The wrist counted a set: a Band 10 can. */
    private val proved: () -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Asks the band for new files; it decides by itself when it's too soon. */
    private val sync: () -> Unit,
) : BandAppLink.Handler {
    /** One message at a time, so notes are filed in the order they were made and a plan has them all. */
    private val lock = Mutex()

    /** What the band app said it understands: from [PLANS] on it keeps a plan. */
    @Volatile private var speaks = 1

    /** The plan that the band was told of last. */
    @Volatile private var plan: TraxkPlan? = null

    @Volatile private var lastHello = 0L

    @Volatile private var lastSent = 0L
    private var nights = 0
    private var notes = 0
    private var pieces = 0

    /** Sets that came with the wrist's count, and how many of them were confirmed with that number. */
    private var counted = 0
    private var asCounted = 0

    init {
        link.register(APP, this)
        scope.launch(io) { syncedData.collect { if (Elapsed.within(clock(), lastHello, LIVE_MS)) sendNight() } }
        // A workout goes on for hours after its hello, and an app that isn't there any more hears nothing. Before any hello nobody
        // knows which kind of settings the one on the band understands.
        scope.launch(io) { countsReps.drop(1).collect { if (lastHello != 0L) lock.withLock { sendConfig() } } }
    }

    fun installed(): BandApp? = link.installed(APP)

    /** Opens the app on the band. False when it isn't there or the band isn't connected. */
    fun openOnBand(): Boolean = link.open(APP)

    override fun onConnected() = Unit

    override fun onMessage(payload: ByteArray) {
        val msg = runCatching { JSONObject(payload.decodeToString()) }.getOrNull() ?: return
        when (msg.optString("t")) {
            "hello" -> {
                lastHello = clock()
                speaks = msg.optInt("v", 1)
                // The app repeats hello until it's welcomed; one answer is enough.
                if (Elapsed.within(lastHello, lastSent, HELLO_DEBOUNCE_MS)) return
                lastSent = lastHello
                scope.launch(io) {
                    lock.withLock { sendConfig() }
                    sendNight()
                    // Also with a night of today: it may have been read while it was still being slept.
                    sync()
                }
            }
            "notes" -> msg.optJSONArray("e")?.let { list ->
                scope.launch(io) {
                    lock.withLock {
                        val done = runCatching { TraxkNotes.take(context, list) }
                            .onFailure { LogBook.w("Traxk: notes from the band not saved (${it.javaClass.simpleName})") }.getOrNull() ?: return@withLock
                        notes += done.size
                        heard(list)
                        LogBook.i("Traxk: ${done.size} notes from the band")
                        link.send(APP, JSONObject().put("t", "ok").put("i", JSONArray(done)).toString())
                        if (speaks >= PLANS && plan().version != plan?.version) sendConfig()
                    }
                }
            }
            "iron" -> scope.launch(io) { lock.withLock { sendPiece(msg.optString("v"), msg.optInt("k")) } }
        }
    }

    /** What the wrist counted by itself is in the note of a set, beside the number that was confirmed. */
    private fun heard(list: JSONArray) {
        val all = List(list.length(), list::optJSONObject).filterNotNull().filter { it.optString("k") == "set" }
        all.filter { it.has("hz") }.forEach(::tell)
        val sets = all.filter { it.optInt("c") > 0 }
        if (sets.isEmpty()) return
        counted += sets.size
        asCounted += sets.count { it.optInt("c") == it.optInt("r") }
        proved()
    }

    /** One line for each set that the wrist listened to, so that a failed count can be told from the log. */
    private fun tell(set: JSONObject) {
        val count = set.optInt("c")
        val difference = count - set.optInt("r")
        val outcome = when {
            count <= 0 -> "not counted"
            difference == 0 -> "counted as confirmed"
            else -> "counted ${kotlin.math.abs(difference)} ${if (difference > 0) "above" else "below"} what was confirmed"
        }
        val stopped = set.optString("no").takeIf { it.isNotEmpty() }?.let { ", stopped: ${if (it in STOPPED) it else "other"}" }.orEmpty()
        LogBook.i("Traxk: a set $outcome, ${set.optInt("hz")} readings a second$stopped")
    }

    private fun sendConfig() {
        plan = if (speaks >= PLANS) plan() else null
        link.send(APP, config(plan).toString())
    }

    /** Answers with the [piece] of the plan that the band asked for, or says which plan there is now when that one isn't it any more. */
    private fun sendPiece(version: String, piece: Int) {
        speaks = maxOf(speaks, PLANS)
        val asked = plan?.takeIf { it.version == version } ?: plan().takeIf { it.version == version } ?: return sendConfig()
        plan = asked
        val message = asked.message(piece) ?: return
        if (link.send(APP, message.toString())) pieces++
    }

    /** Without the names that wouldn't come back whole: a set comes back with the name of its exercise. */
    private fun plan(): TraxkPlan {
        val sessions = StrengthLogStore.sessions(context)
            .map { s -> s.copy(exercises = s.exercises.filter { it.name.length <= TraxkNotes.MAX_NAME }) }.filter { it.exercises.isNotEmpty() }
        return TraxkPlan.of(StrengthPlan.of(sessions, RestTimesStore.choices(context), clock() / 1000))
    }

    /** Language, clock, whether it counts, and which [plan] there is. A band app that can't keep one gets the exercises done last instead. */
    internal fun config(plan: TraxkPlan? = null): JSONObject {
        val message = JSONObject().put("t", "cfg")
            .put("l", bandAppLanguage(context))
            .put("o", TimeZone.getDefault().getOffset(clock()) / 60_000)
            .put("h24", DateFormat.is24HourFormat(context))
        if (!countsReps.value) message.put("c", false)
        return if (plan != null) message.put("iv", plan.version).put("in", plan.size) else message.put("x", JSONArray(lastDone()))
    }

    private fun lastDone(): List<JSONObject> {
        // The name is what a set comes back with, so it goes whole; the band cuts it only on screen.
        val done = StrengthLog.recent(StrengthLogStore.sessions(context), Int.MAX_VALUE).filter { it.name.length <= TraxkNotes.MAX_NAME }
        return done.take(MAX_EXERCISES).map { e ->
            val last = e.sets.single()
            JSONObject().put("n", e.name).put("r", last.reps).putOpt("w", last.kg)
        }
    }

    /** Sends the latest night, or that there's none. */
    private fun sendNight() {
        val (_, message) = runCatching { night(clock() / 1000) }
            .onFailure { LogBook.w("Traxk: couldn't read the night (${it.javaClass.simpleName})") }.getOrNull() ?: return
        if (link.send(APP, message.toString())) nights++
    }

    /** The night as the band keeps it. A value or a usual that isn't known is left out, never guessed. */
    internal fun night(now: Long, zone: ZoneId = ZoneId.systemDefault()): Pair<LocalDate?, JSONObject> {
        val message = JSONObject().put("t", "night")
        val latest = SleepReferences.latest(context, store, now) ?: return null to message
        val (sleep, stages) = latest.night.whole { store.stages(it) }
        val minutes = latest.sleptMinutes?.takeIf { it > 0 } ?: return null to message
        val time = DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm")
        fun clock(at: Long) = time.format(Instant.ofEpochSecond(at).atZone(zone))
        val body = ReadinessCalc.days(store, listOf(latest.date), zone, loads = emptyMap()).single()
        message.put("d", latest.date.toString()).put("m", minutes)
            .putOpt("u", latest.usual?.typical?.value?.roundToInt())
            .put("a", clock(sleep.start)).put("b", clock(sleep.end))
            .put("s", NightStrip.of(sleep.start, sleep.end, stages.map { SleepSegment(it.start, it.end, it.stage) }))
            .putOpt("hr", body.restingHr).putOpt("hu", body.restingUsual?.typical?.value?.roundToInt())
            .putOpt("v", body.hrvMs?.roundToInt()).putOpt("vu", body.hrvUsual?.typical?.value?.roundToInt())
        return latest.date to message
    }

    fun report(): List<String> = listOf(
        "Traxk band app ${if (installed() != null) "installed" else "not installed"}; $nights nights and $pieces pieces of the strength plan sent, $notes notes received; " +
            "$counted sets counted on the wrist, $asCounted of them as confirmed",
    )

    companion object {
        const val APP = "${BandAppLink.OUR_PREFIX}.traxk"

        /** Told from the wrist, a set was counted there: in the records of what this app has seen work. */
        const val COUNTED = "count_reps"

        /** The first one that counts, by its versionCode. */
        const val COUNTS_FROM = 5
        /** Why the band counted no further, as it says it. */
        private val STOPPED = setOf("gap", "slow", "mute", "alone")
        private const val MAX_EXERCISES = 12
        private const val PLANS = 2
        private const val HELLO_DEBOUNCE_MS = 1_500L
        private const val LIVE_MS = 10 * 60_000L
    }
}
