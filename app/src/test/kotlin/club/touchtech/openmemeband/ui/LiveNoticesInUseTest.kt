package club.touchtech.openmemeband.ui

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.data.SimulatedBand.Telling
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.FeatureState
import club.touchtech.openmemeband.features.PhoneSettings
import club.touchtech.openmemeband.health.LifeModeStore
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.protocol.activity.LifeModes
import club.touchtech.openmemeband.protocol.rules.Action
import club.touchtech.openmemeband.protocol.rules.AppRule
import club.touchtech.openmemeband.protocol.rules.Audience
import club.touchtech.openmemeband.protocol.rules.AutomationLog.Event
import club.touchtech.openmemeband.protocol.rules.AutomationRule
import club.touchtech.openmemeband.protocol.rules.Trigger
import java.time.Duration
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.shadows.ShadowSystemClock

/** The phone's notices that change in place, as an order on its way, with the whole app in use and Android's part played as on a phone. */
class LiveNoticesInUseTest : ShadeInUse() {
    /** All that the wrist shows: a card of theirs as it is read there, and any other as "title: text". */
    private val wrist get() = band.notices.values.map { it.live?.toString() ?: "${it.title}: ${it.body}" }.sorted()

    private fun wristShows(vararg what: String) {
        val fine = await { wrist == what.toList() }
        assertTrue("the wrist has $wrist, was sent ${band.commands.takeLast(20)}", fine)
    }

    private fun buzzes() = band.popUps.toList()

    /** An app that keeps the order in the shade, renews it in silence and takes it back once it is there. */
    private fun order(percent: Int, text: String = "Chega em 12 min", news: Boolean = false, from: String = FOOD) = comes(
        Notification.Builder(app, "c").setContentTitle("Pedido a caminho").setContentText(text).setProgress(100, percent, false)
            .setOngoing(true).setOnlyAlertOnce(!news).build(),
        from, ORDER,
    )

    /** One that the phone never sounds for and that a finger can clear. */
    private fun download(percent: Int) = comes(
        Notification.Builder(app, "c").setContentTitle("Mapa do Brasil").setContentText("$percent de 100 MB").setProgress(100, percent, false).build(),
        FOOD, DOWNLOAD, NotificationManager.IMPORTANCE_LOW,
    )

    private fun start(on: Boolean = true, apps: Set<String> = setOf(FOOD)) {
        useAtRest() // after the login all cards are renewed
        app.features.update { it.copy(notificationsOn = true, liveNotices = on, allowedApps = apps) }
        assertTrue(await { app.features.state.value.run { notificationsOn && liveNotices == on } })
        listen()
        // What was in the shade before that comes quietly.
        assertTrue("the shade was never read", await { "the shade is read: true" in app.features.live.report().single() })
    }

    /** On the wrist right then, and not only when the card would have been renewed anyway: meanwhile the phone's clock stands still. */
    private fun atOnce(vararg what: String, change: (FeatureState) -> FeatureState) {
        app.features.update(change)
        until { wrist == what.toList() }
        assertEquals(what.toList(), wrist)
    }

    /** For another thread to be done, or to wait for a lock. False when that never came. */
    private fun until(done: () -> Boolean): Boolean {
        repeat(5_000) {
            if (done()) return true
            Thread.sleep(1)
        }
        return false
    }

    private fun outOfReach() {
        band.carryAway()
        assertTrue("the phone never noticed", await { app.bandManager.link.value !is LinkState.Connected })
    }

    private fun inReachAgain() {
        band.turnOn()
        connected()
    }

    @Test
    fun `an order on its way has one card, which is renewed without vibrating until the order is there`() {
        start()
        order(20)
        wristShows("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        order(45)
        wristShows("Pedido a caminho | Chega em 12 min | 45% | bar at 45 | quiet")
        assertEquals(listOf("Pedido a caminho"), buzzes())
        goes(ORDER)
        wristShows()
    }

    /** Only Android knows what the person allows each kind of notice of an app to do. */
    @Test
    fun `one that the phone shows in silence waits a while and goes in silence too`() {
        start()
        download(5)
        settle(1_500)
        wristShows()
        wristShows("Mapa do Brasil | 5 de 100 MB | 5% | bar at 5 | quiet")
        assertEquals(emptyList<String>(), buzzes())
    }

    @Test
    fun `dismissed on the wrist it stays away until the phone sounds for news`() {
        start()
        order(20)
        download(5)
        comes(Notification.Builder(app, "c").setContentTitle("Restaurante").setContentText("Bom apetite").build(), FOOD, MESSAGE)
        wristShows("Mapa do Brasil | 5 de 100 MB | 5% | bar at 5 | quiet", "Pedido a caminho | Chega em 12 min | 20% | bar at 20", "Restaurante: Bom apetite")
        assertTrue(PhoneSettings.LIVE_NOTICES !in app.features.settingMemory.records.value.proven)
        band.notices.keys.toList().forEach(band::clear)
        val left = await { clears(); inShade.values.map { it.id } == listOf(ORDER) }
        assertTrue("an app keeps its order there, and all else can be cleared: ${inShade.keys}", left)
        assertTrue("it was on the wrist, or nobody could have dismissed it", await { PhoneSettings.LIVE_NOTICES in app.features.settingMemory.records.value.proven })
        order(45)
        pass(Duration.ofSeconds(45))
        wristShows()
        order(60, "O entregador chegou", news = true)
        wristShows("Pedido a caminho | O entregador chegou | 60% | bar at 60")
        assertEquals(listOf("Pedido a caminho", "Restaurante", "Pedido a caminho"), buzzes())
    }

    @Test
    fun `it stays on the phone if the person wants that`() {
        start()
        app.features.update { it.copy(dismissOnPhone = false) }
        assertTrue(await { !app.features.state.value.dismissOnPhone })
        download(5)
        wristShows("Mapa do Brasil | 5 de 100 MB | 5% | bar at 5 | quiet")
        band.clear(band.notices.keys.single())
        assertTrue("the app never heard of it", await { PhoneSettings.LIVE_NOTICES in app.features.settingMemory.records.value.proven })
        settle(600)
        assertFalse("cleared on the phone", clears())
    }

    @Test
    fun `it goes on in the same card after Android closed the app`() {
        start()
        order(20)
        wristShows("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        val card = band.notices.keys.single()
        restart { order(45) }
        wristShows("Pedido a caminho | Chega em 12 min | 45% | bar at 45 | quiet")
        assertEquals(card, band.notices.keys.single())
        assertEquals("it left the wrist and came back", 0, band.commands.count { it == "7/1" })
        assertEquals(listOf("Pedido a caminho"), buzzes())
        restart { goes(ORDER) }
        wristShows()
    }

    /** Whether the band has such cards goes by what it answered before, which is read then too. */
    @Test
    fun `nothing leaves the wrist while the app that starts again doesn't know yet which band it is`() {
        start()
        order(20)
        wristShows("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        val card = band.notices.keys.single()
        val answers = app.getSharedPreferences("band_support", Context.MODE_PRIVATE)
        val lock = answers.javaClass.getDeclaredField("mLock").apply { isAccessible = true }.get(answers)!!
        val held = CountDownLatch(1)
        val done = CountDownLatch(1)
        val slow = Thread { synchronized(lock) { held.countDown(); done.await() } } // whoever reads them waits meanwhile
        letGo()
        closedByAndroid {
            slow.start()
            held.await()
        }
        try {
            listen()
            assertTrue("the settings were never read", until { app.features.state.value.liveNotices })
            settle(6_000)
        } finally {
            done.countDown()
        }
        open()
        connected()
        wristShows("Pedido a caminho | Chega em 12 min | 20% | bar at 20 | quiet")
        assertEquals(card, band.notices.keys.single())
        assertEquals("it left the wrist and came back", 0, band.commands.count { it == "7/1" })
    }

    /** Before the app has read the shade it doesn't know what is new there, and a download writes every second. */
    @Test
    fun `what has a card doesn't come as a message while the shade is being read`() {
        start()
        download(5)
        wristShows("Mapa do Brasil | 5 de 100 MB | 5% | bar at 5 | quiet")
        letGo()
        onABusyPhone {
            listen()
            download(6)
            download(7)
            settle(600)
            assertEquals(1, wrist.size)
        }
        wristShows("Mapa do Brasil | 7 de 100 MB | 7% | bar at 7 | quiet")
        letGo()
        closedByAndroid()
        onABusyPhone {
            listen()
            download(20)
            download(21)
        }
        open()
        connected()
        wristShows("Mapa do Brasil | 21 de 100 MB | 21% | bar at 21 | quiet")
        assertEquals(emptyList<String>(), buzzes())
    }

    @Test
    fun `one that comes while the shade is being read has one place on the wrist`() {
        start()
        letGo()
        onABusyPhone {
            listen()
            order(20)
            download(5)
        }
        wristShows("Mapa do Brasil | 5 de 100 MB | 5% | bar at 5 | quiet", "Pedido a caminho | Chega em 12 min | 20% | bar at 20 | quiet")
        settle(1_500)
        assertEquals(2, wrist.size)
        assertEquals("nobody knows since when they are there", emptyList<String>(), buzzes())
    }

    /** The shade is read on a thread of its own, and may be read between the two questions that each notice is put to: is it one of these, and if not, does it go as a message. */
    @Test
    fun `one that comes at the very moment has one place on the wrist too`() {
        start()
        val live = app.features.live
        live.onBlind()
        ShadowSystemClock.advanceBy(Duration.ofMinutes(3)) // so long after the shade was last read, none waits for a card
        val told = Thread.currentThread()
        val holds = CountDownLatch(1)
        var asMessage = false
        val reads = Thread {
            // As [FeatureHub.onShade] does it.
            fun reads() {
                live.onShade(inShade.values.toList())
                app.features.notifications.catchUp(System.currentTimeMillis()) { inShade.values.filter { it.key !in live.keys } }
            }
            val between = synchronized(app.features.notifications) {
                holds.countDown()
                asMessage = until { told.state == Thread.State.BLOCKED } // it is none of these, and waits to go as a message
                val asks = Thread { synchronized(live) { } }.apply { start() }
                until { !asks.isAlive || asks.state == Thread.State.BLOCKED }
                (!asks.isAlive).also { if (it) reads() } // nobody keeps the two questions together
            }
            if (!between) reads()
        }
        reads.start()
        holds.await()
        download(5)
        reads.join()
        assertTrue("it never went as a message", asMessage)
        wristShows("Mapa do Brasil | 5 de 100 MB | 5% | bar at 5 | quiet")
    }

    /** Each part of the app asks for the shade by itself, and what one of them holds may be a moment old. */
    @Test
    fun `one that comes as the shade is handed over stays on the wrist`() {
        start()
        for (round in 1..4) {
            var asked = 0
            val comesNow = Thread { order(20 + round) }
            app.features.onShade {
                val shade = inShade.values.toList()
                if (++asked == round) {
                    comesNow.start()
                    until { !comesNow.isAlive || comesNow.state == Thread.State.BLOCKED }
                }
                shade
            }
            assertTrue("it was asked for $asked times", await { asked >= 4 && !comesNow.isAlive })
            settle(1_500)
            assertEquals("asked for the ${round}th time", 1, wrist.size)
            goes(ORDER)
            wristShows()
        }
    }

    @Test
    fun `without the access to the phone's notices nothing of them stays on the wrist`() {
        start()
        order(20)
        wristShows("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        val first = listener!!
        listen()
        first.onListenerDisconnected()
        pass(Duration.ofSeconds(45))
        assertEquals("Android tells the app by the second one", 1, wrist.size)
        letGo()
        pass(Duration.ofSeconds(30))
        assertEquals("Android may let go for a moment", 1, wrist.size)
        wristShows()
    }

    @Test
    fun `what the person changes holds at once for what is on the wrist`() {
        start(on = false)
        download(5)
        order(20)
        wristShows("Mapa do Brasil: 5 de 100 MB")
        val both = arrayOf("Mapa do Brasil | 5 de 100 MB | 5% | bar at 5 | quiet", "Pedido a caminho | Chega em 12 min | 20% | bar at 20 | quiet")
        atOnce(*both) { it.copy(liveNotices = true) }
        atOnce("Mapa do Brasil |  | 5% | bar at 5 | quiet", "Pedido a caminho |  | 20% | bar at 20 | quiet") { it.copy(appRules = mapOf(FOOD to AppRule(titleOnly = true))) }
        atOnce { it.copy(allowedApps = emptySet()) }
        atOnce(*both) { it.copy(allowedApps = setOf(FOOD), appRules = emptyMap()) }
        atOnce { it.copy(notificationsOn = false) }
        atOnce(*both) { it.copy(notificationsOn = true) }
        goes(DOWNLOAD)
        order(20, "Chega de 🛵 em 12 min")
        wristShows("Pedido a caminho | Chega de [motoneta] em 12 min | 20% | bar at 20 | quiet")
        atOnce("Pedido a caminho | Chega de em 12 min | 20% | bar at 20 | quiet") { it.copy(emojiNames = false) }
        atOnce { it.copy(liveNotices = false) }
        assertEquals("only the message, before they were asked for", listOf("Mapa do Brasil"), buzzes())
    }

    @Test
    fun `a band that isn't known to have such cards gets the messages it always got`() {
        band.model = SimulatedBand.ANOTHER
        start()
        order(20)
        download(5)
        wristShows("Mapa do Brasil: 5 de 100 MB")
        pass(Duration.ofSeconds(15))
        wristShows("Mapa do Brasil: 5 de 100 MB")
    }

    /** Both are called the same, and only once it is connected the second one says that it is another model. */
    @Test
    fun `nor does another one get any that takes the place of the first`() {
        val another = SimulatedBand(app, "AA:BB:CC:DD:EE:02").apply { model = SimulatedBand.ANOTHER }
        start()
        order(20)
        download(5)
        wristShows("Mapa do Brasil | 5 de 100 MB | 5% | bar at 5 | quiet", "Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        outOfReach()
        another.turnOn()
        connected()
        assertTrue("never at rest: ${another.commands}", await { "8/0" in another.commands })
        settle(1_500)
        download(6)
        assertTrue("it has ${another.notices.values.map { it.title }}", await { another.notices.values.map { "${it.title}: ${it.body}" } == listOf("Mapa do Brasil: 6 de 100 MB") })
    }

    /** They have a switch of their own, and an app of their own on the wrist. */
    @Test
    fun `the directions of Google Maps are none of these`() {
        start(apps = setOf(MAPS, WAZE))
        app.features.update { it.copy(navOn = false) }
        assertTrue(await { !app.features.state.value.navOn })
        fun directions(road: String, from: String = MAPS) = comes(
            Notification.Builder(app, "c").setCategory(Notification.CATEGORY_NAVIGATION).setOngoing(true).setContentTitle("200 m").setContentText(road)
                .setSubText("13 min · 4,6 km · 11:55").setProgress(100, 20, false).build(),
            from,
        )
        directions("Rua das Flores")
        letGo()
        listen()
        directions("Rua do Sol")
        pass(Duration.ofSeconds(15))
        wristShows()
        app.features.update { it.copy(navOn = true) }
        directions("Rua da Lua")
        letGo()
        listen()
        pass(Duration.ofSeconds(15))
        wristShows()
        assertTrue("they were there for a moment: ${band.commands}", "7/0" !in band.commands)
        // Any other app has none of that.
        directions("Rua do Porto", from = WAZE)
        wristShows("200 m | Rua do Porto | 20% | bar at 20")
        letGo()
        listen()
        pass(Duration.ofSeconds(15))
        assertEquals(1, wrist.size)
    }

    @Test
    fun `a rule that begins takes it off the wrist, and as it ends it is there again`() {
        start()
        fun rules() = app.features.automations // of the app that runs: another one after the restart
        fun done() = rules().view.value?.log.orEmpty().map { it.event }
        assertTrue("the rules weren't read", await { rules().view.value != null })
        rules().edit { listOf(AutomationRule("workout", Trigger.WorkoutStarted, Action.LetThrough(Audience.CALLS))) }
        order(20)
        wristShows("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        band.startWorkout(STRENGTH, Telling.NUMBERS)
        assertTrue("the rule didn't begin: ${done()}", await { done() == listOf(Event.ACTED) })
        wristShows()
        order(45)
        pass(Duration.ofSeconds(45))
        wristShows()
        assertTrue("asked again each minute, it isn't one more that was held: ${rules().report()}", rules().report().any { "notifications 0" in it })
        restart()
        pass(Duration.ofSeconds(15))
        wristShows()
        band.finishWorkout()
        assertTrue("the rule goes on: ${done()}", await { done() == listOf(Event.ACTED, Event.ENDED) })
        wristShows("Pedido a caminho | Chega em 12 min | 45% | bar at 45 | quiet")
        assertEquals(listOf("Pedido a caminho"), buzzes())
    }

    @Test
    fun `days in which nothing of the apps reaches the wrist hold it too`() {
        start()
        order(20)
        wristShows("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        val today = LocalDate.now().toEpochDay()
        LifeModeStore.save(app, LifeModes.Period("sick", LifeMode.SICK, today, today + 1, silence = true))
        wristShows()
        LifeModeStore.delete(app, "sick")
        wristShows("Pedido a caminho | Chega em 12 min | 20% | bar at 20 | quiet")
    }

    @Test
    fun `out of reach nothing is lost, and the wrist learns how it stands once the band is back`() {
        start()
        order(20)
        wristShows("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        outOfReach()
        order(45)
        inReachAgain()
        wristShows("Pedido a caminho | Chega em 12 min | 45% | bar at 45 | quiet")
        outOfReach()
        order(60, "O entregador chegou", news = true)
        inReachAgain()
        wristShows("Pedido a caminho | O entregador chegou | 60% | bar at 60")
        outOfReach()
        goes(ORDER)
        inReachAgain()
        wristShows()
        assertEquals(listOf("Pedido a caminho", "Pedido a caminho"), buzzes())
    }

    /** The phone lies on a table with its screen off: nothing else tells the app that its owner may be back. */
    @Test
    fun `news has the phone look for a band that was away for long`() {
        start()
        order(20)
        wristShows("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        leaveBehind()
        ShadowSystemClock.advanceBy(Duration.ofMinutes(1))
        band.turnOn()
        connectedSoonAfter { order(60, "O entregador chegou", news = true) }
        wristShows("Pedido a caminho | O entregador chegou | 60% | bar at 60")
    }

    /** The diagnostic is made to be sent to somebody. */
    @Test
    fun `the diagnostic counts them and nothing of the app writes down what they say`() {
        start()
        order(20)
        wristShows("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        val report = runBlocking { app.bandManager.featureReport() }.joinToString("\n")
        assertTrue(report, "Live notifications: true, the band has them: true, the shade is read: true, on the phone: 1, on the band: 1, held back: 0;" in report)
        val written = LogBook.fileContents() + report
        for (word in listOf("Pedido", "Chega", "12 min")) assertTrue("'$word' is written down", word !in written)
    }

    private companion object {
        const val FOOD = "com.food"
        const val MAPS = "com.google.android.apps.maps"
        const val WAZE = "com.waze"
        const val ORDER = 1
        const val DOWNLOAD = 2
        const val MESSAGE = 3
        const val STRENGTH = 308
    }
}
