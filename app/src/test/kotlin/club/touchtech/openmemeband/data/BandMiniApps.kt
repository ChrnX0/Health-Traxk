package club.touchtech.openmemeband.data

import club.touchtech.openmemeband.protocol.features.BandFilesFormat
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Our apps running on the [SimulatedBand], as bandapp/shared/link.js and their pages do. One that starts asks the phone whether
 * its phone side is there, has no link until told yes, and says hello up to six times until it is welcomed.
 */
class BandMiniApps(private val band: SimulatedBand) {
    private val running = ConcurrentHashMap<String, MiniApp>()

    /** From the phone's "open" until the app hears anything. Nobody has timed a real one. */
    @Volatile var startMs = 300L

    fun running(id: String): MiniApp? = running[id]

    /** Opened by the phone, or by hand on the wrist. One already open comes to the front as it is. */
    fun open(id: String) {
        if (band.apps.none { it.id == id }) return
        clock.launch {
            delay(startMs)
            running.computeIfAbsent(id) { MiniApp(band, id) { running -= id }.also(MiniApp::start) }
        }
    }

    fun close(id: String) = running.remove(id)?.stop()

    internal fun phoneIs(id: String?, there: Boolean) = running[id]?.linkIs(there)

    internal fun hears(id: String?, text: String) = running[id]?.hears(JSONObject(text))

    /** The app that the phone wants to send, as it described it. */
    @Volatile private var coming: Message? = null

    /** What it answers to that: with 0 the file may come. What the other numbers mean isn't known. */
    @Volatile var against = 0

    /** From the last piece of a file until the app is in its list. Nobody has timed a real one. */
    @Volatile var installMs = 1_000L

    /** Whether it keeps an app that arrived whole. */
    @Volatile var keeps = true

    /** Takes a 20/1 and gives the number of its answer. */
    internal fun prepare(app: Message?): Int = against.also { coming = app }

    /** The file of an app, which has to be the one that the phone spoke of. Nothing says that the app is in: only the list tells. */
    internal fun install(data: ByteArray) {
        val app = checkNotNull(BandFilesFormat.app(data)) { "what arrived is no app" }
        check(coming?.text(1) == app.packageName && coming?.int(2) == app.versionCode && coming?.int(3) == data.size) { "${app.packageName} arrived, and the phone had spoken of something else" }
        if (!keeps) return
        clock.launch {
            delay(installMs)
            close(app.packageName)
            band.apps.removeAll { it.id == app.packageName }
            band.apps += SimulatedBand.QuickApp(app.packageName, app.name, version = app.versionCode)
        }
    }

    /** From the phone's word that an app has to go until it is gone from the list. Nobody has timed a real one. */
    @Volatile var goneMs = 0L

    internal fun remove(id: String?) {
        clock.launch {
            delay(goneMs)
            band.apps.removeAll { it.id == id }
        }
    }

    /** The phone is out of reach, or back but hasn't said yet that it is there. */
    internal fun phoneGone() = running.values.forEach { it.linkIs(false) }

    companion object {
        internal val clock = CoroutineScope(SupervisorJob() + Executors.newSingleThreadExecutor { Thread(it, "mini apps").apply { isDaemon = true } }.asCoroutineDispatcher())
    }
}

/** One of them. What it shows is worked out as its page does. */
class MiniApp internal constructor(private val band: SimulatedBand, private val id: String, private val exit: () -> Unit) {
    /** What the phone said to it, oldest first, without the welcomes. */
    val heard = CopyOnWriteArrayList<JSONObject>()

    /** Navigate's page: the turn it shows, or which of its other screens. */
    @Volatile var page = "waiting"
        private set
    private var linked = false
    private var welcomed = false
    private var again: Job? = null

    @Synchronized
    internal fun start() = band.sendApp(6, Fields().message(5, me()))

    @Synchronized
    internal fun stop() {
        linked = false
        again?.cancel()
    }

    @Synchronized
    internal fun linkIs(there: Boolean) {
        if (there == linked) return
        linked = there
        welcomed = false
        again?.cancel()
        if (there) {
            if (page == "off") page = lastTurn ?: "waiting"
            again = BandMiniApps.clock.launch {
                repeat(6) {
                    hello()
                    delay(1_500)
                }
            }
        } else if (lastTurn != null) {
            page = "off"
        }
    }

    @Synchronized
    private fun hello() {
        if (linked && !welcomed) says("""{"t":"hello","v":1}""")
    }

    /** What its page has it send to the phone. */
    fun says(text: String) = band.sendApp(9, Fields().message(9, Fields().message(1, me()).bytes(2, text.toByteArray())))

    private var lastTurn: String? = null

    @Synchronized
    internal fun hears(said: JSONObject) {
        if (!linked) return
        if (said.getString("t") == "welcome") {
            welcomed = true
            return
        }
        heard += said
        when (said.getString("t")) {
            "nav" -> page = "${said.getString("d")} ${said.getString("i")}".also { lastTurn = it }
            "end" -> ended()
            "idle" -> if (lastTurn != null) ended() else page = "idle"
        }
    }

    private fun ended() {
        page = "ended"
        lastTurn = null
        exit() // eight seconds later on a real one
    }

    private fun me() = Fields().text(1, id).bytes(2, byteArrayOf(1, 2))
}
