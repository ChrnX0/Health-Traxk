package club.touchtech.openmemeband.features

import android.app.Notification
import android.content.Context
import android.os.Process
import android.service.notification.StatusBarNotification
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.Incoming
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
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

/**
 * Our apps on the band when it isn't at its best: away as the directions begin, silent when asked for its list of
 * apps, slow to open one. JUnit 4, for Robolectric.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class OurBandAppsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val band = FakeBandLink()
    private val apps = MutableStateFlow<List<BandApp>?>(null)
    private var settings = FeatureState()

    @Before
    fun clean() {
        File(context.filesDir, "qr_codes.json").delete()
        context.deleteDatabase("health.db")
    }

    private fun app(id: String) = BandApp(id, id, 1, true, byteArrayOf(1, 2))

    private fun TestScope.link() = BandAppLink(band, backgroundScope, apps)

    private fun TestScope.navigation(link: BandAppLink = link()) = MapsNavigation(context, link, backgroundScope) { settings }

    /** What Maps shows while directions run. */
    @Suppress("DEPRECATION") // the only public constructor
    private fun directions(distance: String, road: String): StatusBarNotification {
        val n = Notification.Builder(context, "nav").setCategory(Notification.CATEGORY_NAVIGATION).setOngoing(true)
            .setContentTitle(distance).setContentText(road).setSubText("13 min · 4,6 km · 11:55").build()
        return StatusBarNotification(MAPS, MAPS, 1, null, 1000, 0, 0, n, Process.myUserHandle(), 1_700_000_000_000)
    }

    /** Anything else that is in the shade. */
    @Suppress("DEPRECATION") // the only public constructor
    private fun notice(title: String?, text: String?, sub: String? = null, category: String? = null, from: String = MAPS): StatusBarNotification {
        val n = Notification.Builder(context, "c").setCategory(category).setContentTitle(title).setContentText(text).setSubText(sub).build()
        return StatusBarNotification(from, from, 1, null, 1000, 0, 0, n, Process.myUserHandle(), 1_700_000_000_000)
    }

    /** The messages of [kind] that reached an app on the band, oldest first. */
    private fun told(kind: String): List<String> = band.sent.map { it.decodeToString() }.filter { "\"t\":\"$kind\"" in it }

    private fun BandAppLink.starts(id: String) = onBand(Incoming.AppStatusRequest(id, byteArrayOf(1, 2)))

    private fun BandAppLink.says(id: String, json: String) = onBand(Incoming.AppMessage(id, json.toByteArray()))

    private fun away() {
        band.isReady = false
        apps.value = null
    }

    private fun MapsNavigation.back() {
        band.isReady = true
        apps.value = listOf(app(MapsNavigation.NAV_APP))
        onBandInReach()
    }

    // --- directions ---

    /** What is none is told as any other notice of an app: once, by whoever asks. */
    @Test
    fun `directions are told from all else that is in the shade`() = runTest {
        val navigation = navigation()
        val way = "13 min · 4,6 km · 11:55"
        val directions = listOf(
            directions("300 m", "Rua A"),
            notice("300 m", "Rua A", way), // Maps doesn't always say what kind it is
            notice("Vire à direita na Rua A", null, way, Notification.CATEGORY_NAVIGATION),
            notice(null, "Siga em frente", null, Notification.CATEGORY_NAVIGATION),
        )
        val others = listOf(
            notice("Como foi a visita?", "Avalie o lugar"),
            notice("Trânsito tranquilo", "Casa", "13 min · 4,6 km"),
            notice(" ", null, way, Notification.CATEGORY_NAVIGATION), // as Android shows it while Maps begins
            notice("300 m", "Rua A", way, Notification.CATEGORY_NAVIGATION, from = "com.waze"),
        )
        for ((all, expected) in listOf(directions to true, others to false)) all.forEachIndexed { i, sbn ->
            assertEquals("$expected $i", expected, navigation.isGuidance(sbn))
            assertEquals("$expected $i, posted", expected, navigation.onPosted(sbn))
        }
    }

    @Test
    fun `directions begun with the band away open on it when it is back`() = runTest {
        val navigation = navigation()
        away()
        navigation.onPosted(directions("300 m", "Rua A"))
        // The car hasn't moved yet, so Maps says nothing new.
        navigation.back()
        runCurrent()
        assertEquals("opened on the band", 1, band.count("20/4"))
    }

    @Test
    fun `directions are opened once in a trip`() = runTest {
        val navigation = navigation()
        navigation.back()
        navigation.onPosted(directions("300 m", "Rua A"))
        navigation.onPosted(directions("200 m", "Rua A"))
        // Closed on the wrist: another step, and even a lost connection, must not bring it back.
        away()
        navigation.back()
        navigation.onPosted(directions("100 m", "Rua A"))
        runCurrent()
        assertEquals("opened", 1, band.count("20/4"))
        navigation.onRemoved(directions("100 m", "Rua A"))
        navigation.onPosted(directions("5 km", "Rua B"))
        assertEquals("opened for the next trip", 2, band.count("20/4"))
    }

    @Test
    fun `directions turned off in the middle of a trip leave the band`() = runTest {
        val navigation = navigation()
        navigation.back()
        navigation.onPosted(directions("300 m", "Rua A"))
        runCurrent()
        assertEquals("the step on the band", 1, told("nav").size)
        settings = settings.copy(navOn = false)
        navigation.onPosted(directions("200 m", "Rua A"))
        runCurrent()
        assertEquals("the band is told it's over", 1, told("end").size)
        navigation.onPosted(directions("100 m", "Rua A"))
        assertEquals("told once", 1, told("end").size)
        // And on again before getting there.
        settings = settings.copy(navOn = true)
        navigation.onPosted(directions("90 m", "Rua A"))
        advanceTimeBy(2_000)
        assertTrue("the step now", "90 m" in told("nav").last())
        assertEquals("opened again", 2, band.count("20/4"))
    }

    @Test
    fun `directions that ended with the band away end on it when it is back`() = runTest {
        val link = link()
        val navigation = navigation(link)
        navigation.back()
        navigation.onPosted(directions("300 m", "Rua A"))
        runCurrent()
        away()
        navigation.onRemoved(directions("300 m", "Rua A"))
        navigation.back()
        // Still open on the band, it hears the link is back and says hello.
        link.says(MapsNavigation.NAV_APP, """{"t":"hello"}""")
        runCurrent()
        assertEquals("none running", 1, told("idle").size)
    }

    /** Navigate on the wrist, as bandapp/nav does: it hears the phone only once told that its phone side is there. */
    private inner class Wrist(private val scope: CoroutineScope, private val startMs: Long) {
        lateinit var link: BandAppLink
        lateinit var navigation: MapsNavigation
        var page: String? = null
        private var linked = false
        private var starting: Job? = null

        /** The band answers when asked for its list of apps. */
        var tells = true

        init {
            band.onSend = { bytes -> hears(FakeBandLink.commandOf(bytes), bytes.decodeToString()) }
        }

        fun open() {
            if (page != null || starting?.isActive == true) return
            starting = scope.launch {
                delay(startMs)
                page = "waiting"
                if (band.isReady) link.starts(MapsNavigation.NAV_APP)
            }
        }

        fun close() {
            starting?.cancel()
            page = null
            linked = false
        }

        fun lost() {
            linked = false
            if (page != null) page = "off"
            link.onDisconnected()
        }

        /** In contact again: the phone says it is there and asks for the apps. */
        fun back() {
            link.onReady()
            navigation.onBandInReach()
            // An app that has just started has only the list to go by.
            if (!tells && link.installed(MapsNavigation.NAV_APP) != null) return
            apps.value = listOf(app(MapsNavigation.NAV_APP))
            link.onBand(Incoming.AppList(apps.value!!))
            navigation.onBandInReach()
        }

        private fun hears(command: String, text: String) {
            when (command) {
                "20/4" -> open()
                "20/7" -> if (page != null) {
                    linked = true
                    scope.launch { link.says(MapsNavigation.NAV_APP, """{"t":"hello"}""") }
                }
                "20/8" -> if (page != null && linked) when {
                    "\"t\":\"nav\"" in text -> page = text.substringAfter("\"d\":\"").substringBefore('"')
                    "\"t\":\"end\"" in text -> close()
                    "\"t\":\"idle\"" in text -> if (page == "waiting") page = "idle" else if (page != "idle") close()
                }
            }
        }
    }

    /**
     * Trips drawn by lot: steps, a band that goes away and comes back with or without its list of apps, Navigate closed and opened
     * on the wrist, the switch, and an app that Android closes. In the end the wrist has the step of now or none at all.
     */
    @Test
    fun `whatever happens on the way the wrist never keeps an old turn`() {
        for (seed in 1..SEEDS) runTest {
            val chance = Random(seed)
            val story = mutableListOf<String>()
            settings = FeatureState()
            band.isReady = true
            band.sent.clear()
            val wrist = Wrist(backgroundScope, startMs = chance.nextLong(200, 4_000))
            var step: String? = null
            var meters = 5_000
            var closedInTrip = false
            fun app() {
                wrist.link = link()
                wrist.navigation = navigation(wrist.link)
            }
            fun maps() = step?.let { wrist.navigation.onPosted(directions(it, "Rua A")) }
            fun away() {
                if (!band.isReady) return
                this@OurBandAppsTest.away()
                wrist.lost()
            }
            fun back() {
                if (band.isReady) return
                band.isReady = true
                wrist.back()
            }
            app()
            wrist.back()
            repeat(chance.nextInt(4, 25)) {
                val act = chance.nextInt(12)
                when (act) {
                    0, 1, 2 -> { story += "step"; if (step == null) closedInTrip = false; meters -= 10; step = "$meters m"; maps() }
                    3 -> { story += "same"; maps() }
                    4 -> { story += "end"; step?.let { val was = directions(it, "Rua A"); step = null; wrist.navigation.onRemoved(was) } }
                    5 -> { story += "away"; away() }
                    6 -> { story += "back"; wrist.tells = true; back() }
                    7 -> { story += "back, silent"; wrist.tells = false; back() }
                    8 -> { story += "closed on the wrist"; wrist.close(); closedInTrip = step != null }
                    9 -> { story += "opened on the wrist"; wrist.open() }
                    10 -> { story += "switch"; settings = settings.copy(navOn = !settings.navOn); if (!settings.navOn) wrist.navigation.stop() }
                    11 -> {
                        story += "restarted"
                        away()
                        coroutineContext.cancelChildren()
                        app()
                        wrist.navigation.onShade(listOfNotNull(step?.let { directions(it, "Rua A") }))
                    }
                }
                advanceTimeBy(listOf(10L, 400L, 2_000L, 9_000L)[chance.nextInt(4)])
            }
            wrist.tells = true
            back()
            advanceTimeBy(10_000)
            maps() // it says something once a minute at least
            advanceTimeBy(10_000)
            val says = "seed $seed, starts in ms: $story\n the wrist shows ${wrist.page}, the phone ${step ?: "no directions"}${if (settings.navOn) "" else ", switched off"}"
            val now = step.takeIf { settings.navOn }
            when {
                now == null -> assertTrue(says, wrist.page in setOf(null, "idle", "waiting"))
                wrist.page == null -> assertTrue(says, closedInTrip)
                else -> assertEquals(says, now, wrist.page)
            }
        }
    }

    // --- what they say ---

    @Test
    fun `what an app says is heard in the order it was said`() = runBlocking {
        // With threads, as in the app: on a remote control, a right and an OK that change places open something else.
        val threads = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val link = BandAppLink(band, threads, apps)
        val heard = CopyOnWriteArrayList<Int>()
        link.register(MapsNavigation.NAV_APP, object : BandAppLink.Handler {
            override fun onConnected() = Unit
            override fun onMessage(payload: ByteArray) {
                heard += JSONObject(payload.decodeToString()).getInt("n")
            }
        })
        val said = (1..2_000).toList()
        said.forEach { link.says(MapsNavigation.NAV_APP, """{"t":"key","n":$it}""") }
        withTimeout(20_000) { while (heard.size < said.size) delay(5) }
        threads.cancel()
        assertEquals(said, heard)
    }

    // --- a band that never said which apps it has ---

    @Test
    fun `an app of ours is answered though the band never sent its list of apps`() = runTest {
        val store = HealthStore(context)
        val link = link()
        TraxkBandApp(context, link, backgroundScope, store, MutableSharedFlow(), MutableStateFlow(true), {}, StandardTestDispatcher(testScheduler)) {}
        link.starts(TraxkBandApp.APP)
        link.says(TraxkBandApp.APP, """{"t":"hello","v":1}""")
        runCurrent()
        assertEquals("welcomed", 1, told("welcome").size)
        assertEquals("settings", 1, told("cfg").size)
        assertEquals("night", 1, told("night").size)
        link.says(TraxkBandApp.APP, """{"t":"notes","e":[{"i":"1","k":"mood","m":"a","at":1700000000,"v":4}]}""")
        runCurrent()
        assertEquals("notes confirmed", 1, told("ok").size)
        store.close()
    }

    @Test
    fun `directions reach the band though it never sent its list of apps`() = runTest {
        val link = link()
        val navigation = navigation(link)
        navigation.onPosted(directions("300 m", "Rua A"))
        // Opened by hand on the band.
        link.starts(MapsNavigation.NAV_APP)
        link.says(MapsNavigation.NAV_APP, """{"t":"hello"}""")
        runCurrent()
        assertTrue("the step", told("nav").any { "300 m" in it })
    }

    @Test
    fun `an app that isn't on the band is not opened nor written to`() = runTest {
        val link = link()
        val navigation = navigation(link)
        apps.value = emptyList()
        navigation.onBandInReach()
        navigation.onPosted(directions("300 m", "Rua A"))
        advanceTimeBy(5_000)
        assertEquals(emptyList<String>(), band.commands)
    }

    // --- a slow band ---

    /** The QR codes app takes [startMs] to start and to hear the phone; nothing sent before that reaches it. */
    private fun TestScope.shown(startMs: Long): List<String> {
        apps.value = listOf(app(QrCodes.APP))
        val link = link()
        val codes = QrCodes(context, link, backgroundScope, StandardTestDispatcher(testScheduler)) { NOW + testScheduler.currentTime }
        runCurrent()
        codes.add("Academia", "A1", "QR_CODE")
        codes.add("Voo", "B2", "QR_CODE")
        runCurrent()
        assertTrue("asked", codes.showOnBand(codes.codes.value.last().id))
        advanceTimeBy(startMs)
        band.sent.clear()
        link.starts(QrCodes.APP)
        link.says(QrCodes.APP, """{"t":"hello","v":1}""")
        runCurrent()
        val list = told("list").size
        return listOf("$list list") + told("show").map { m -> codes.codes.value.first { it.id in m }.name }
    }

    @Test
    fun `the code asked for opens when the app starts at once`() = runTest { assertEquals(listOf("1 list", "Voo"), shown(1_000)) }

    @Test
    fun `the code asked for opens when the app takes three seconds to start`() = runTest { assertEquals(listOf("1 list", "Voo"), shown(3_000)) }

    @Test
    fun `the code asked for opens when the app takes five seconds to start`() = runTest { assertEquals(listOf("1 list", "Voo"), shown(5_000)) }

    /** Opened by hand half a minute later, it was opened for something else. */
    @Test
    fun `the code asked for long ago doesn't open`() = runTest { assertEquals(listOf("1 list"), shown(30_000)) }

    // --- what the band's letters can draw ---

    /** Each emoji that they lack shows as an empty rectangle. */
    @Test
    fun `a code named with an emoji goes with a letter that looks like it`() = runTest {
        apps.value = listOf(app(QrCodes.APP))
        val link = link()
        val codes = QrCodes(context, link, backgroundScope, StandardTestDispatcher(testScheduler))
        runCurrent()
        codes.add("Nosso show ❤️", "A1", "QR_CODE")
        link.starts(QrCodes.APP)
        link.says(QrCodes.APP, """{"t":"hello","v":1}""")
        runCurrent()
        assertTrue(told("list").single(), "\"Nosso show ♥\"" in told("list").single())
        assertEquals("on the phone", "Nosso show ❤️", codes.codes.value.single().name)
    }

    private companion object {
        const val MAPS = "com.google.android.apps.maps"
        const val NOW = 1_800_000_000_000L
        const val SEEDS = 200
    }
}
