package club.touchtech.openmemeband.features

import android.content.Context
import android.text.format.DateFormat
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.ReadinessCalc
import club.touchtech.openmemeband.health.SleepReferences
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.health.TraxkNotes
import club.touchtech.openmemeband.health.stages
import club.touchtech.openmemeband.health.whole
import club.touchtech.openmemeband.protocol.activity.NightStrip
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.StrengthLog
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/**
 * The phone side of the Traxk band app (bandapp/traxk): last night for the band to keep, and the moods
 * and sets noted there. The band app only hears us while it's open, so everything goes out when it says
 * hello, and the night again when a sync brings new data while it's probably still open.
 *
 * Health values, moods and exercise names are never logged: logs say how many.
 */
class TraxkBandApp(
    private val context: Context,
    private val link: BandAppLink,
    private val scope: CoroutineScope,
    private val store: HealthStore,
    syncedData: Flow<Long>,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Asks the band for new files; it decides by itself when it's too soon. */
    private val sync: () -> Unit,
) : BandAppLink.Handler {
    /** One message at a time, so notes are filed in the order they were made. */
    private val lock = Mutex()

    @Volatile private var lastHello = 0L

    @Volatile private var lastSent = 0L
    private var nights = 0
    private var notes = 0

    init {
        link.register(APP, this)
        scope.launch(io) { syncedData.collect { if (Elapsed.within(clock(), lastHello, LIVE_MS)) sendNight() } }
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
                // The app repeats hello until it's welcomed; one answer is enough.
                if (Elapsed.within(lastHello, lastSent, HELLO_DEBOUNCE_MS)) return
                lastSent = lastHello
                scope.launch(io) {
                    link.send(APP, config().toString())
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
                        LogBook.i("Traxk: ${done.size} notes from the band")
                        link.send(APP, JSONObject().put("t", "ok").put("i", JSONArray(done)).toString())
                    }
                }
            }
        }
    }

    /** Language, clock and the exercises done last. */
    internal fun config(): JSONObject {
        // The name is what a set comes back with, so it goes whole; the band cuts it only on screen.
        val done = StrengthLog.recent(StrengthLogStore.sessions(context), Int.MAX_VALUE).filter { it.name.length <= TraxkNotes.MAX_NAME }
        val exercises = done.take(MAX_EXERCISES).map { e ->
            val last = e.sets.single()
            JSONObject().put("n", e.name).put("r", last.reps).putOpt("w", last.kg)
        }
        return JSONObject().put("t", "cfg")
            .put("l", bandAppLanguage(context))
            .put("o", TimeZone.getDefault().getOffset(clock()) / 60_000)
            .put("h24", DateFormat.is24HourFormat(context))
            .put("x", JSONArray(exercises))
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
        val body = ReadinessCalc.days(store, listOf(latest.date), zone, loads = emptyMap(), sleepScores = emptyMap()).single()
        message.put("d", latest.date.toString()).put("m", minutes)
            .putOpt("u", latest.usual?.typical?.value?.roundToInt())
            .put("a", clock(sleep.start)).put("b", clock(sleep.end))
            .put("s", NightStrip.of(sleep.start, sleep.end, stages.map { SleepSegment(it.start, it.end, it.stage) }))
            .putOpt("hr", body.restingHr).putOpt("hu", body.restingUsual?.typical?.value?.roundToInt())
            .putOpt("v", body.hrvMs?.roundToInt()).putOpt("vu", body.hrvUsual?.typical?.value?.roundToInt())
        return latest.date to message
    }

    fun report(): List<String> = listOf(
        "Traxk band app ${if (installed() != null) "installed" else "not installed"}; $nights nights sent, $notes notes received",
    )

    companion object {
        const val APP = "${BandAppLink.OUR_PREFIX}.traxk"
        private const val MAX_EXERCISES = 12
        private const val HELLO_DEBOUNCE_MS = 1_500L
        private const val LIVE_MS = 10 * 60_000L
    }
}
