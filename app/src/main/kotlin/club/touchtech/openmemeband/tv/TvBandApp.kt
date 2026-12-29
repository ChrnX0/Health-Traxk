package club.touchtech.openmemeband.tv

import android.content.Context
import android.os.SystemClock
import club.touchtech.openmemeband.features.BandAppLink
import club.touchtech.openmemeband.features.bandAppLanguage
import club.touchtech.openmemeband.features.wristText
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.rules.Elapsed
import club.touchtech.openmemeband.protocol.tv.TvKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * The phone side of the TV band app (bandapp/tv). Each touch on the wrist goes on to the TV ([TvRemote]) and each is answered, so that the
 * wrist can tell one that went from one that didn't. While somebody looks at it there, it is told how the TV is.
 *
 * The names of the TVs are never logged.
 */
class TvBandApp internal constructor(
    private val context: Context,
    private val link: BandAppLink,
    private val scope: CoroutineScope,
    private val remote: TvRemote,
    private val tvs: TvStore,
    /** A key from the wrist reached a TV. */
    private val proved: () -> Unit,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) : BandAppLink.Handler {
    /** When the wrist was last heard with the remote on its screen. Null once it left. */
    @Volatile private var heard: Long? = null

    /** Goes up each time the wrist has to be told everything again. */
    private val looks = MutableStateFlow(0)
    private var touches = 0
    private var late = 0

    init {
        link.register(APP, this)
        scope.launch {
            var last: Pair<Int, String>? = null
            combine(remote.state, tvs.changes, looks) { state, _, look -> state to look }.conflate().collect { (state, look) ->
                if (!looking()) return@collect
                val how = describe(state) ?: return@collect
                val now = look to how.toString()
                if (now == last || !say(how)) return@collect
                last = now
                // A volume that runs says more than the wrist can show, and what counts is where it ends.
                delay(TELL_EVERY_MS)
            }
        }
        // A TV paired, chosen or forgotten on the phone while the remote is on the wrist's screen.
        scope.launch { tvs.changes.drop(1).collect { if (looking()) remote.use() } }
    }

    fun installed(): BandApp? = link.installed(APP)

    /** Opens the app on the band. False when it isn't there or the band isn't connected. */
    fun openOnBand(): Boolean = link.open(APP)

    override fun onConnected() = Unit

    override fun onMessage(payload: ByteArray) {
        val msg = runCatching { JSONObject(payload.decodeToString()) }.getOrNull() ?: return
        val kind = msg.optString("t")
        if (kind == "bye") return leave()
        val asks = kind in ASKS || !looking()
        heard = clock()
        when (kind) {
            "hello", "look" -> remote.use()
            "key" -> touch(msg) { key, ms -> remote.press(key, ms, wasOn(msg)) }
            "hold" -> touch(msg) { key, ms -> remote.hold(key, ms) }
            "free" -> remote.letGo()
            "pick" -> {
                // By its name too: the list may have changed since the wrist got it.
                val tv = shown(tvs.read()).getOrNull(msg.optInt("i", -1))
                if (tv != null && context.wristText.name(tv.name) == msg.optString("n")) tvs.choose(tv.id)
                remote.use()
            }
        }
        // Only now: before the TV is called, the wrist could hear first how it was the last time.
        if (asks) looks.update { it + 1 }
    }

    /** The band is out of reach. */
    fun onDisconnected() = leave()

    private fun leave() {
        heard = null
        remote.letGo()
        remote.putAway()
    }

    private fun touch(msg: JSONObject, go: suspend (TvKey, Long) -> TvTrouble?) {
        val key = KEYS[msg.optString("k")] ?: return
        val number = msg.optInt("n")
        // The wrist tells the moment of the touch by the clock of this phone, which it knows from the messages it gets (say).
        val made = msg.optLong("a", clock())
        val left = TvRemote.LATE_MS - (clock() - made).coerceAtLeast(0)
        touches++
        // Begun here and not on another thread, so that they get in line in the order they were made.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val why = go(key, left)
            if (why == null) proved()
            if (why == TvTrouble.LATE) late++
            say(JSONObject().put("t", "did").put("n", number).put("e", why?.let(::word)))
            // What the wrist shows isn't so any more.
            wasOn(msg)?.let { was -> if ((remote.state.value as? RemoteState.Ready)?.tv?.on == !was) looks.update { it + 1 } }
        }
    }

    /** Whether the TV was on for whoever pressed Power. Null for the other keys, and when the wrist didn't know. */
    private fun wasOn(msg: JSONObject): Boolean? = if (msg.has("was")) msg.optInt("was") == 1 else null

    /** Each word brings the time by this phone's clock: what the wrist answers with it tells how old a touch is, whatever its own clock says. */
    private fun say(msg: JSONObject): Boolean = link.send(APP, msg.put("p", clock()).toString())

    private fun looking(): Boolean = heard?.let { Elapsed.within(clock(), it, LOOKS_MS) } == true

    /** Null while nobody has the remote in hand: the first touch will do, and the wrist needn't know. */
    private fun describe(state: RemoteState): JSONObject? {
        val how = when (state) {
            RemoteState.Resting -> return null
            RemoteState.Connecting -> "conn"
            is RemoteState.Ready -> if (state.tv.on) "on" else "off"
            is RemoteState.Failed -> word(state.why)
        }
        val all = tvs.read()
        val names = shown(all)
        val tv = (state as? RemoteState.Ready)?.tv
        return JSONObject().put("t", "tv").put("l", bandAppLanguage(context)).put("s", how)
            .put("a", JSONArray(names.map { context.wristText.name(it.name) })).put("i", maxOf(0, names.indexOf(all.current)))
            .put("v", tv?.volume).put("m", tv?.volumeTop).put("q", tv?.let { if (it.muted) 1 else 0 })
    }

    /** The TVs the wrist can choose from: no more than a message holds, and always the one in use. */
    private fun shown(tvs: Tvs): List<SavedTv> {
        val first = tvs.list.take(MOST_TVS)
        return if (tvs.current == null || tvs.current in first) first else first.dropLast(1) + tvs.current
    }

    private fun word(why: TvTrouble): String = when (why) {
        TvTrouble.NO_TV -> "none"
        TvTrouble.PERMISSION -> "perm"
        TvTrouble.NO_NETWORK -> "wifi"
        TvTrouble.AWAY -> "away"
        TvTrouble.PAIR_AGAIN -> "pair"
        TvTrouble.LATE -> "late"
    }

    fun report(): List<String> = listOf(
        "TV: ${tvs.read().list.size} paired, band app ${if (installed() != null) "installed" else "not installed"}; $touches touches from the wrist, $late late",
    ) + remote.report()

    companion object {
        const val APP = "${BandAppLink.OUR_PREFIX}.tv"

        /** What has everything told again, changed or not. */
        private val ASKS = setOf("hello", "look", "pick")
        private const val TELL_EVERY_MS = 200L
        private const val MOST_TVS = 6

        /** Without a word for this long, the remote isn't on the wrist's screen any more. */
        private const val LOOKS_MS = 90_000L

        private val KEYS = mapOf(
            "up" to TvKey.UP, "down" to TvKey.DOWN, "left" to TvKey.LEFT, "right" to TvKey.RIGHT, "ok" to TvKey.OK,
            "back" to TvKey.BACK, "home" to TvKey.HOME, "vu" to TvKey.VOLUME_UP, "vd" to TvKey.VOLUME_DOWN,
            "mute" to TvKey.MUTE, "play" to TvKey.PLAY_PAUSE, "pow" to TvKey.POWER,
        )
    }
}
