package club.touchtech.openmemeband.tv

import android.content.Context
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.features.BandAppLink
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.tv.TvFault
import club.touchtech.openmemeband.protocol.tv.TvState
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the band app says and hears, with the TV's side pretended ([PretendDoor]). JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class TvBandAppTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val band = FakeBandLink()
    private val store by lazy { TvStore(context) }
    private var proofs = 0

    @Before
    fun clean() {
        SoftwareKeyStore.install()
        File(context.filesDir, "tvs.json").delete()
    }

    private fun tv(id: String, name: String) = SavedTv(id, name, "192.168.0.2$id", mac = "AA:BB:CC:DD:EE:0$id", keys = listOf("0$id", "1$id"))

    /** The band app on the wrist, as the phone hears it: [ago] is how long a message was on its way. */
    private inner class Wrist(private val test: TestScope, tvs: List<SavedTv>, scope: CoroutineScope = test.backgroundScope) {
        val door = PretendDoor { test.currentTime }
        val link = BandAppLink(band, scope, MutableStateFlow(listOf(BandApp(TvBandApp.APP, "TV", 1, true, byteArrayOf(1, 2)))))
        val remote: TvRemote
        val app: TvBandApp
        private var n = 0

        init {
            tvs.forEach(store::keep)
            tvs.firstOrNull()?.let { store.choose(it.id) }
            remote = TvRemote({ store.read().current }, scope, door)
            app = TvBandApp(context, link, scope, remote, store, proved = { proofs++ }, clock = ::now)
        }

        fun says(json: String) = link.onBand(Incoming.AppMessage(TvBandApp.APP, json.toByteArray()))

        fun hello() = says("""{"t":"hello","v":1}""")

        /** A touch made [ago], by the phone's clock as the wrist counts it on. */
        fun key(k: String, ago: Long = 40, kind: String = "key", more: String = ""): Int {
            n++
            says("""{"t":"$kind","k":"$k","n":$n,"a":${now() - ago}$more}""")
            return n
        }

        fun now() = 5_000_000 + test.currentTime

        /** What the phone said since the last time this was asked, without the welcomes. */
        fun told(): List<JSONObject> = messages().also { band.sent.clear() }

        fun messages(): List<JSONObject> = band.sent.map { it.decodeToString() }
            .mapNotNull { text -> text.indexOf("{\"t\"").takeIf { it >= 0 }?.let { JSONObject(text.substring(it, text.lastIndexOf('}') + 1)) } }
            .filter { it.getString("t") != "welcome" }

        fun states() = told().filter { it.getString("t") == "tv" }.map { it.getString("s") }

        /** The same, each one once however many times in a row it was told. */
        fun turns() = states().fold(emptyList<String>()) { all, state -> if (all.lastOrNull() == state) all else all + state }

        fun answers() = told().filter { it.getString("t") == "did" }.map { it.getInt("n") to it.optString("e") }
    }

    /** Runs each thing the moment it can, in the middle of whatever made it possible: with several threads it may happen so. */
    @OptIn(InternalCoroutinesApi::class)
    private class AtOnce(time: CoroutineDispatcher) : CoroutineDispatcher(), Delay by (time as Delay) {
        override fun dispatch(context: CoroutineContext, block: Runnable) = block.run()
    }

    private fun wrist(tvs: List<SavedTv> = listOf(tv("1", "TV da sala")), body: suspend TestScope.(Wrist) -> Unit) = runTest { body(Wrist(this, tvs)) }

    // --- a touch ---

    @Test
    fun `a touch on the wrist reaches the TV and is answered`() = wrist { wrist ->
        wrist.hello()
        advanceTimeBy(1_000)
        wrist.told()
        val keys = listOf("up", "down", "left", "right", "ok", "back", "home", "vu", "vd", "mute", "play", "pow")
        val asked = keys.map { wrist.key(it) }
        runCurrent()
        assertEquals(
            listOf("UP", "DOWN", "LEFT", "RIGHT", "OK", "BACK", "HOME", "VOLUME_UP", "VOLUME_DOWN", "MUTE", "PLAY_PAUSE", "POWER"),
            wrist.door.keys,
        )
        assertEquals(asked.map { it to "" }, wrist.answers())
    }

    @Test
    fun `a touch that goes nowhere is answered with the reason`() = wrist { wrist ->
        wrist.door.fault = TvFault.AWAY
        val first = wrist.key("ok")
        advanceTimeBy(1_000)
        assertEquals(listOf(first to "away"), wrist.answers())
        wrist.door.fault = TvFault.UNKNOWN_PHONE
        val second = wrist.key("ok")
        advanceTimeBy(1_000)
        assertEquals(listOf(second to "pair"), wrist.answers())
        store.forget("1")
        val third = wrist.key("ok")
        runCurrent()
        assertEquals(listOf(third to "none"), wrist.answers())
        assertEquals(emptyList<String>(), wrist.door.keys)
    }

    @Test
    fun `a finger that stays repeats the arrow until it leaves`() = wrist { wrist ->
        wrist.hello()
        advanceTimeBy(1_000)
        repeat(3) {
            wrist.key("down", kind = "hold")
            advanceTimeBy(600)
        }
        wrist.says("""{"t":"free"}""")
        runCurrent()
        val times = wrist.door.keys.size
        assertTrue("$times", times in 11..13)
        advanceTimeBy(5_000)
        assertEquals(times, wrist.door.keys.size)
        assertEquals("each word of the finger is answered", 3, wrist.answers().size)
    }

    @Test
    fun `touches that reach the phone on real threads go in the order of the fingers`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            store.keep(tv("1", "TV da sala"))
            val door = PretendDoor()
            val link = BandAppLink(band, scope, MutableStateFlow(listOf(BandApp(TvBandApp.APP, "TV", 1, true, byteArrayOf(1, 2)))))
            TvBandApp(context, link, scope, TvRemote({ store.read().current }, scope, door), store, proved = {})
            val touched = List(600) { listOf("right" to "RIGHT", "ok" to "OK", "down" to "DOWN")[(it * 7 + it / 5) % 3] }
            touched.forEachIndexed { i, (k, _) -> link.onBand(Incoming.AppMessage(TvBandApp.APP, """{"t":"key","k":"$k","n":$i}""".toByteArray())) }
            runBlocking { withTimeout(20_000) { while (door.keys.size < touched.size) delay(5) } }
            assertEquals(touched.map { it.second }, door.keys)
        } finally {
            scope.cancel()
        }
    }

    // --- late ---

    @Test
    fun `touches held up on the way are thrown away, and those after it go on`() = wrist { wrist ->
        wrist.hello()
        advanceTimeBy(1_000)
        wrist.key("up")
        runCurrent()
        wrist.told()
        // The phone at the edge of reach: nothing gets through for a while, and then all of it at once.
        val old = listOf(wrist.key("pow", ago = 5_200), wrist.key("pow", ago = 4_300))
        val fresh = wrist.key("down", ago = 900)
        runCurrent()
        assertEquals(listOf("UP", "DOWN"), wrist.door.keys)
        assertEquals(old.map { it to "late" } + (fresh to ""), wrist.answers())
    }

    @Test
    fun `a touch may be old or the TV slow, but not both`() = wrist { wrist ->
        wrist.key("up")
        advanceTimeBy(1_000)
        wrist.remote.rest()
        wrist.told()
        wrist.door.opensIn = 2_500
        val n = wrist.key("pow", ago = 2_040)
        advanceTimeBy(10_000)
        assertEquals(listOf("UP"), wrist.door.keys)
        assertEquals(listOf(n to "late"), wrist.answers())
    }

    @Test
    fun `each word to the wrist brings the phone's clock, by which it tells when a touch was made`() = wrist { wrist ->
        wrist.hello()
        advanceTimeBy(1_000)
        assertEquals(listOf(5_000_000L, 5_000_300L), wrist.told().map { it.getLong("p") })
        advanceTimeBy(5_000)
        wrist.key("up")
        runCurrent()
        assertEquals(wrist.now(), wrist.told().single().getLong("p"))
    }

    @Test
    fun `a touch with no time, or with one still to come, was made now`() = wrist { wrist ->
        wrist.says("""{"t":"key","k":"up","n":1}""")
        wrist.key("down", ago = -900_000)
        advanceTimeBy(1_000)
        assertEquals(listOf("UP", "DOWN"), wrist.door.keys)
        wrist.remote.rest()
        wrist.told()
        wrist.door.opensIn = 5_000
        val n = wrist.key("pow", ago = -900_000)
        advanceTimeBy(10_000)
        assertEquals("and waits no longer than one made now", listOf(n to "late"), wrist.answers())
    }

    @Test
    fun `a finger that rested on a key long ago holds nothing`() = wrist { wrist ->
        wrist.hello()
        advanceTimeBy(1_000)
        wrist.told()
        val n = wrist.key("vu", ago = 4_100, kind = "hold")
        advanceTimeBy(3_000)
        assertEquals(listOf(n to "late"), wrist.answers())
        assertEquals(emptyList<String>(), wrist.door.keys)
    }

    // --- Power, which turns the TV on and off by turns ---

    @Test
    fun `Power is not sent to a TV that already is as the wearer wanted, and the wrist is told how it is`() = wrist { wrist ->
        wrist.hello()
        advanceTimeBy(1_000)
        wrist.told()
        // Somebody turned it on in the meantime, and the word of it got lost: the wrist still offers to turn it on.
        val n = wrist.key("pow", more = ""","was":0""")
        advanceTimeBy(1_000)
        assertEquals(emptyList<String>(), wrist.door.keys)
        val told = wrist.told()
        assertEquals(n to "", told.first { it.getString("t") == "did" }.let { it.getInt("n") to it.optString("e") })
        assertEquals("on", told.last { it.getString("t") == "tv" }.getString("s"))
        wrist.key("pow", more = ""","was":1""")
        wrist.key("pow")
        runCurrent()
        assertEquals(listOf("POWER", "POWER"), wrist.door.keys)
    }

    // --- what the wrist is told ---

    @Test
    fun `the wrist is told how the TV is when it looks, and each change after`() = wrist { wrist ->
        wrist.hello()
        advanceTimeBy(1_000)
        val told = wrist.told()
        assertEquals(listOf("conn", "on"), told.map { it.getString("s") })
        val on = told.last()
        assertEquals(listOf("[\"TV da sala\"]", 0, 18, 25, 0, "en"), listOf("a", "i", "v", "m", "q", "l").map { on.get(it).let { v -> if (it == "a") "$v" else v } })
        wrist.door.last.says(TvState(true, 18, 25, muted = true))
        runCurrent()
        assertEquals(1, wrist.told().last().getInt("q"))
        wrist.door.last.says(TvState(false, 18, 25))
        advanceTimeBy(300)
        assertEquals(listOf("off"), wrist.states())
    }

    @Test
    fun `each trouble has its word`() = wrist(emptyList()) { wrist ->
        wrist.hello()
        advanceTimeBy(1_000)
        assertEquals(listOf("none"), wrist.states())
        wrist.door.fault = TvFault.AWAY
        store.keep(tv("1", "TV da sala"))
        advanceTimeBy(1_000)
        assertEquals("a TV paired on the phone comes to the wrist by itself", listOf("conn", "away"), wrist.states())
        wrist.door.fault = TvFault.UNKNOWN_PHONE
        wrist.says("""{"t":"look"}""")
        advanceTimeBy(1_000)
        assertEquals(listOf("conn", "pair"), wrist.states())
    }

    @Test
    fun `what changes nothing on the wrist isn't said again`() = wrist { wrist ->
        wrist.hello()
        advanceTimeBy(1_000)
        wrist.told()
        store.learned("1", host = "192.168.0.99", keys = listOf("0a", "0b"))
        advanceTimeBy(1_000)
        assertEquals(emptyList<JSONObject>(), wrist.told())
    }

    @Test
    fun `a volume that runs is told now and then, and right in the end`() = wrist { wrist ->
        wrist.hello()
        advanceTimeBy(1_000)
        wrist.told()
        for (v in 1..25) {
            wrist.door.last.says(TvState(true, v, 25))
            advanceTimeBy(40)
        }
        advanceTimeBy(1_000)
        val told = wrist.told().map { it.getInt("v") }
        assertEquals(25, told.last())
        assertTrue("$told", told.size in 4..7)
        assertEquals(told.sorted(), told)
    }

    @Test
    fun `looking again tells it all again, changed or not`() = wrist { wrist ->
        wrist.hello()
        advanceTimeBy(1_000)
        wrist.told()
        wrist.says("""{"t":"look"}""")
        advanceTimeBy(1_000)
        assertEquals("the wrist may have lost what it knew", listOf("on"), wrist.states())
        advanceTimeBy(20_000)
        assertEquals(emptyList<String>(), wrist.states())
    }

    @Test
    fun `a wrist that comes back isn't told first how the TV was the last time`() = runTest {
        val wrist = Wrist(this, listOf(tv("1", "TV da sala")), CoroutineScope(backgroundScope.coroutineContext + AtOnce(StandardTestDispatcher(testScheduler))))
        wrist.door.fault = TvFault.AWAY
        wrist.hello()
        advanceTimeBy(1_000)
        assertEquals(listOf("conn", "away"), wrist.turns())
        wrist.says("""{"t":"bye"}""")
        wrist.door.fault = null
        wrist.hello()
        advanceTimeBy(1_000)
        assertEquals(listOf("conn", "on"), wrist.turns())
        wrist.says("""{"t":"bye"}""")
        advanceTimeBy(30_000)
        wrist.door.fault = TvFault.AWAY
        wrist.key("up")
        advanceTimeBy(1_000)
        assertEquals("nor when a touch is the first that is heard of it", listOf("conn", "away"), wrist.turns())
        wrist.says("""{"t":"bye"}""")
        advanceTimeBy(600_000)
        wrist.door.fault = null
        wrist.key("up")
        advanceTimeBy(1_000)
        assertEquals(listOf("conn", "on"), wrist.turns())
    }

    @Test
    fun `a wrist that left the remote is told nothing more`() = wrist { wrist ->
        wrist.hello()
        advanceTimeBy(1_000)
        wrist.says("""{"t":"bye"}""")
        runCurrent()
        wrist.told()
        wrist.door.last.says(TvState(true, 3, 25))
        advanceTimeBy(30_000)
        assertEquals(emptyList<String>(), wrist.states())
        assertTrue("and the TV is left alone", wrist.door.last.closed)
        // The page on the phone looks at the TV later.
        wrist.remote.use()
        advanceTimeBy(5_000)
        assertEquals(emptyList<String>(), wrist.states())
    }

    @Test
    fun `a wrist that fell silent without a word is told nothing after a while`() = wrist { wrist ->
        wrist.hello()
        advanceTimeBy(95_000)
        wrist.told()
        wrist.remote.use()
        advanceTimeBy(5_000)
        assertEquals(emptyList<String>(), wrist.states())
        wrist.key("up")
        advanceTimeBy(1_000)
        assertEquals("until it is touched", listOf("on"), wrist.states())
    }

    @Test
    fun `a rest that nobody asked for is not told`() = wrist { wrist ->
        wrist.hello()
        advanceTimeBy(1_000)
        wrist.told()
        advanceTimeBy(65_000)
        assertTrue(wrist.door.last.closed)
        assertEquals(emptyList<String>(), wrist.states())
    }

    // --- more than one TV ---

    private val three = listOf(tv("1", "TV da sala"), tv("2", "TV do quarto"), tv("3", "TV da cozinha"))

    private fun JSONObject.tvs() = getJSONArray("a").let { a -> List(a.length()) { a.getString(it) } }

    @Test
    fun `the wrist knows every TV, and chooses one by its place and its name`() = wrist(three) { wrist ->
        wrist.hello()
        advanceTimeBy(1_000)
        val told = wrist.told().last()
        assertEquals(listOf("TV da sala", "TV do quarto", "TV da cozinha") to 0, told.tvs() to told.getInt("i"))
        wrist.says("""{"t":"pick","i":2,"n":"TV da cozinha"}""")
        wrist.key("ok")
        advanceTimeBy(1_000)
        val after = wrist.told().last { it.getString("t") == "tv" }
        assertEquals(2 to "on", after.getInt("i") to after.getString("s"))
        assertEquals("a key goes to the TV whose name is on the wrist", "3" to listOf("OK"), wrist.door.last.tv.id to wrist.door.keys)
        assertEquals("only the last one is open", listOf("3"), wrist.door.visits.filterNot { it.closed }.map { it.tv.id })
    }

    @Test
    fun `a TV that isn't in that place any more is not taken for another`() = wrist(three) { wrist ->
        wrist.hello()
        advanceTimeBy(1_000)
        store.forget("2")
        advanceTimeBy(1_000)
        wrist.told()
        for (pick in listOf("""{"t":"pick","i":1,"n":"TV do quarto"}""", """{"t":"pick","i":9,"n":"TV da cozinha"}""", """{"t":"pick"}""")) {
            wrist.says(pick)
            advanceTimeBy(1_000)
            assertEquals("1", store.read().current?.id)
            val told = wrist.told().last()
            assertEquals("and the wrist hears which there are", listOf("TV da sala", "TV da cozinha") to 0, told.tvs() to told.getInt("i"))
        }
    }

    @Test
    fun `choosing the TV that already is in use is answered too`() = wrist(three) { wrist ->
        wrist.hello()
        advanceTimeBy(1_000)
        wrist.told()
        wrist.says("""{"t":"pick","i":0,"n":"TV da sala"}""")
        advanceTimeBy(1_000)
        assertEquals(listOf("on"), wrist.states())
        assertEquals("with the connection there was", 1, wrist.door.visits.size)
    }

    @Test
    fun `a name goes without what the wrist can't draw, and chooses its TV all the same`() = wrist(listOf(tv("1", "TV da sala"), tv("2", "\uD83D\uDCFA Quarto"))) { wrist ->
        wrist.hello()
        advanceTimeBy(1_000)
        assertEquals(listOf("TV da sala", "Quarto"), wrist.told().last().tvs())
        wrist.says("""{"t":"pick","i":1,"n":"Quarto"}""")
        runCurrent()
        assertEquals("2", store.read().current?.id)
    }

    @Test
    fun `with more TVs than a message holds, the one in use is still there and can be chosen`() = wrist(List(9) { tv("$it", "TV $it") }) { wrist ->
        store.choose("8")
        wrist.hello()
        advanceTimeBy(1_000)
        val told = wrist.told().last()
        assertEquals(listOf("TV 0", "TV 1", "TV 2", "TV 3", "TV 4", "TV 8") to 5, told.tvs() to told.getInt("i"))
        wrist.says("""{"t":"pick","i":5,"n":"TV 8"}""")
        advanceTimeBy(1_000)
        assertEquals("8", store.read().current?.id)
    }

    @Test
    fun `a TV forgotten on the phone leaves the wrist`() = wrist { wrist ->
        wrist.hello()
        advanceTimeBy(1_000)
        wrist.told()
        store.forget("1")
        advanceTimeBy(1_000)
        val told = wrist.told().last()
        assertEquals("without the name of a TV that isn't there", "none" to emptyList<String>(), told.getString("s") to told.tvs())
        assertTrue(wrist.door.last.closed)
    }

    // --- the rest ---

    @Test
    fun `a band out of reach leaves no key pressed`() = wrist { wrist ->
        wrist.hello()
        advanceTimeBy(1_000)
        wrist.key("vu", kind = "hold")
        advanceTimeBy(200)
        wrist.app.onDisconnected()
        val before = wrist.door.keys.size
        advanceTimeBy(5_000)
        assertEquals(before, wrist.door.keys.size)
        advanceTimeBy(16_000)
        assertTrue(wrist.door.last.closed)
    }

    @Test
    fun `the first key that reaches a TV proves that it works`() = wrist { wrist ->
        wrist.door.fault = TvFault.AWAY
        wrist.key("up")
        advanceTimeBy(1_000)
        assertEquals(0, proofs)
        wrist.door.fault = null
        wrist.key("up")
        advanceTimeBy(1_000)
        assertEquals(1, proofs)
    }

    @Test
    fun `what isn't understood is let be`() = wrist { wrist ->
        listOf("", "{", "[]", """{"t":"key"}""", """{"t":"key","k":"boom","n":4}""", """{"t":"hold","n":4}""", """{"t":"later"}""").forEach(wrist::says)
        advanceTimeBy(1_000)
        assertEquals(emptyList<String>(), wrist.door.keys)
        assertEquals(emptyList<Pair<Int, String>>(), wrist.answers())
    }
}
