package club.touchtech.openmemeband.features

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.StatusBarNotification
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.LiveCard
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.data.ranking
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.NotificationRef
import club.touchtech.openmemeband.protocol.rules.AppRule
import club.touchtech.openmemeband.protocol.rules.QuietHours
import java.util.TreeMap
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** When a live notice of the phone goes to the wrist, when it is renewed and vibrates, and how it leaves. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "pt-rBR")
class LiveNoticesTest : PhoneNotices() {
    /** What a Band 10 has on its list, by id, and how often it vibrated for it. Each message that brings a text counts, a quiet one too. */
    private class Wrist {
        val cards = TreeMap<Int, String>()
        var buzzes = 0
        var messages = 0

        fun hears(bytes: ByteArray) {
            val said = Message(bytes).message(9)!!
            said.message(4)?.all(1)?.forEach { cards.remove(Message(it).int(1)) }
            val notice = said.message(3)?.message(1) ?: return
            val live = notice.message(14)?.let(LiveCard::read)
            cards[notice.int(7)!!] = live?.toString()?.removeSuffix(" | quiet") ?: "${notice.text(3)}: ${notice.text(5)}"
            messages++
            if (live?.quiet != true) buzzes++
        }
    }

    private val wrist = Wrist()
    private val link = FakeBandLink().apply { onSend = wrist::hears }
    private var state = FeatureState(notificationsOn = true, allowedApps = setOf(FOOD, OTHER), liveNotices = true)
    private var offered = true
    private var ruleLets = true
    private var asked = 0
    private var proofs = 0
    private var searches = 0
    private lateinit var ordinary: NotificationForwarder
    private lateinit var live: LiveNotices

    /** What says nothing by itself: a download or a trip that goes on. */
    private val silent get() = ranking(NotificationManager.IMPORTANCE_LOW)

    @Before
    fun theScreenIsOff() = shadowOf(context.getSystemService(PowerManager::class.java)).turnScreenOn(false)

    /** The app starts, or starts again, and hasn't seen the phone's shade yet. */
    private fun TestScope.start() {
        val lets = { _: String -> ruleLets.also { asked++ } }
        ordinary = NotificationForwarder(context, link, { state }, lets, wakeAt = {}, registered = { true }) { testScheduler.currentTime }
        live = LiveNotices(
            context, backgroundScope, link, { state }, ordinary, lets,
            offered = { offered }, proved = { proofs++ }, seek = { searches++ }, clock = { testScheduler.currentTime }, wait = { delay(it) },
        )
    }

    /** It starts with these in the shade. */
    private fun TestScope.begin(vararg shade: StatusBarNotification) {
        start()
        live.onShade(shade.toList())
    }

    /** The app sees the shade again, with these in it, which all came after it stopped seeing it. */
    private fun reads(vararg shade: StatusBarNotification) {
        live.onShade(shade.toList())
        ordinary.catchUp(since = 0) { shade.filter { it.key !in live.keys } }
    }

    /** As the app's own listener hands it on. */
    private fun post(sbn: StatusBarNotification, ranking: Ranking = loud) {
        if (!live.onPosted(sbn, ranking)) ordinary.onPosted(sbn)
    }

    private fun clear(sbn: StatusBarNotification) {
        live.onRemoved(sbn)
        ordinary.onRemoved(sbn)
    }

    private fun swipeAway(id: Int = wrist.cards.keys.single()) {
        wrist.cards -= id
        Incoming.DismissedOnBand(listOf(NotificationRef(id, FOOD))).let { live.onBand(it); ordinary.onBand(it) }
    }

    private fun comesBack() {
        link.isReady = true
        ordinary.onReady()
        live.onReady()
    }

    private fun TestScope.after(seconds: Int) {
        advanceTimeBy(seconds * 1_000L)
        runCurrent()
    }

    /** An order with its bar, which stays in the shade until it arrives. */
    private fun order(
        text: String? = "Chega em 12 min", percent: Int = 20, id: Int = 1, title: String? = "Pedido a caminho", app: String = FOOD, change: Notification.Builder.() -> Unit = {},
    ) = posted(notice(title, text) { setOngoing(true).setProgress(100, percent, false).change() }, app, id)

    /** One that the person may clear, so that without a card it would be on the wrist as a notice like any other. */
    private fun download(percent: Int) = posted(notice("Mapa do Brasil", "Baixando") { setProgress(100, percent, false) })

    /** One that has no bar, only words. */
    private fun score(text: String, title: String = "Final") = posted(notice(title, text) { setOngoing(true) })

    private fun assertWrist(vararg cards: String) = assertEquals(cards.toList(), wrist.cards.values.toList())

    @Test
    fun `one that the phone sounds for goes at once and vibrates`() = runTest {
        begin()
        post(order())
        assertWrist("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `one without a sound goes when it is there for a while, and quietly`() = runTest {
        begin()
        post(order(), silent)
        after(19)
        assertWrist()
        after(1)
        assertWrist("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        assertEquals(0, wrist.buzzes)
    }

    @Test
    fun `a download that is over in no time never goes`() = runTest {
        begin()
        for (percent in 0..100 step 10) {
            post(order("Baixando", percent), silent)
            after(1)
        }
        clear(order())
        after(3_600)
        assertEquals("nor its end", emptyList<String>(), link.commands)
    }

    @Test
    fun `what counts each second is told once a minute, with the newest number`() = runTest {
        begin()
        post(order("Faltam 200 s"))
        for (left in 199 downTo 1) {
            after(1)
            post(order("Faltam $left s"), silent)
        }
        assertEquals("the first one and three more", 4, wrist.messages)
        assertWrist("Pedido a caminho | Faltam 21 s | 20% | bar at 20")
        after(60)
        assertWrist("Pedido a caminho | Faltam 1 s | 20% | bar at 20")
        after(3_600)
        assertEquals("and nothing while it stands still", 5, wrist.messages)
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `a bar that hardly moves is worth no message`() = runTest {
        begin()
        post(order(percent = 20))
        for (percent in 21..24) post(order(percent = percent), silent)
        after(600)
        assertEquals(1, wrist.messages)
        post(order(percent = 25), silent)
        assertWrist("Pedido a caminho | Chega em 12 min | 25% | bar at 25")
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `other words wait for half a minute`() = runTest {
        begin()
        post(order("Em preparo"))
        after(10)
        post(order("Saiu para entrega"), silent)
        after(19)
        assertWrist("Pedido a caminho | Em preparo | 20% | bar at 20")
        after(1)
        assertWrist("Pedido a caminho | Saiu para entrega | 20% | bar at 20")
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `news that the phone sounds for goes at once and vibrates`() = runTest {
        begin()
        post(order("Em preparo"))
        after(3)
        post(order("Saiu para entrega"))
        assertWrist("Pedido a caminho | Saiu para entrega | 20% | bar at 20")
        assertEquals(2, wrist.buzzes)
        after(3)
        post(order("Saiu para entrega", percent = 60))
        assertEquals("the same words again", 2, wrist.buzzes)
        assertEquals(2, wrist.messages)
    }

    /** An app that sounds for each number would make the wrist vibrate all day, and a goal is only another number. */
    @Test
    fun `another number that the phone sounds for vibrates when it was still for a while`() = runTest {
        begin()
        post(score("1 a 0"))
        after(100)
        post(score("2 a 0"))
        assertWrist("Final | 2 a 0")
        assertEquals("soon after the first", 1, wrist.buzzes)
        after(80)
        post(score("2 a 1"))
        assertWrist("Final | 2 a 1")
        assertEquals(2, wrist.buzzes)
    }

    @Test
    fun `an app that sounds for each number neither fills the air nor asks the rules each second`() = runTest {
        begin()
        for (left in 600 downTo 1) {
            post(order("Faltam $left s"))
            after(1)
        }
        assertEquals("one at the start and one each three minutes", 4, wrist.buzzes)
        assertTrue("${wrist.messages} messages in ten minutes", wrist.messages <= 14)
        assertTrue("asked $asked times", asked <= 14)
    }

    @Test
    fun `on a way the next turn comes in five seconds`() = runTest {
        fun turn(text: String) = posted(notice(text, "Rua das Flores") { setOngoing(true).setCategory(Notification.CATEGORY_NAVIGATION) })
        begin()
        post(turn("Vire à direita em 200 m"))
        after(2)
        post(turn("Vire à esquerda em 300 m"), silent)
        after(2)
        assertWrist("Vire à direita em 200 m | Rua das Flores")
        after(1)
        assertWrist("Vire à esquerda em 300 m | Rua das Flores")
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `its last word goes as any other`() = runTest {
        begin()
        post(order("Baixando", percent = 90))
        after(5)
        post(posted(notice("Mapa do Brasil", "Download concluído")))
        assertWrist("Mapa do Brasil: Download concluído")
        assertEquals(2, wrist.buzzes)
        after(600)
        assertWrist("Mapa do Brasil: Download concluído")
    }

    @Test
    fun `an ordinary notice that becomes a live one gives its place at once`() = runTest {
        begin()
        post(posted(notice("Pedido confirmado", "Restaurante da Ana")))
        assertWrist("Pedido confirmado: Restaurante da Ana")
        after(5)
        post(order("Em preparo"), silent)
        assertWrist("Pedido a caminho | Em preparo | 20% | bar at 20")
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `an ordinary notice that never got to the wrist and becomes a live one vibrates there`() = runTest {
        begin()
        link.isReady = false
        post(posted(notice("Pedido confirmado", "Restaurante da Ana")))
        after(60)
        post(order("Em preparo"), silent)
        after(60)
        comesBack()
        assertWrist("Pedido a caminho | Em preparo | 20% | bar at 20")
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `an ordinary notice that waited for long and becomes a live one comes quietly`() = runTest {
        begin()
        link.isReady = false
        post(posted(notice("Pedido confirmado", "Restaurante da Ana")))
        after(595)
        post(order("Em preparo"), silent)
        after(6)
        comesBack()
        assertWrist("Pedido a caminho | Em preparo | 20% | bar at 20")
        assertEquals(0, wrist.buzzes)
    }

    @Test
    fun `cleared on the phone it leaves the wrist`() = runTest {
        begin()
        post(order())
        clear(order())
        assertWrist()
        post(order(), silent)
        after(20)
        assertWrist("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        assertEquals("and comes as a new one", 1, wrist.buzzes)
    }

    @Test
    fun `cleared on the phone with the band away it leaves the wrist when it is back`() = runTest {
        begin()
        post(order())
        link.isReady = false
        clear(order())
        comesBack()
        assertWrist()
        after(600)
        assertWrist()
    }

    @Test
    fun `swiped away on the wrist it stays away until the phone sounds for news`() = runTest {
        begin()
        post(order("Em preparo"))
        val first = wrist.cards.keys.single()
        swipeAway()
        post(order("Em preparo", percent = 60), silent)
        after(600)
        post(order("Saiu para entrega", percent = 70), silent)
        after(600)
        assertWrist()
        assertEquals("seen on the wrist", 1, proofs)
        post(order("Chegou", percent = 90))
        assertWrist("Pedido a caminho | Chegou | 90% | bar at 90")
        assertEquals(2, wrist.buzzes)
        assertNotEquals("what is still on its way for the old card is not for this one", first, wrist.cards.keys.single())
    }

    /** The band puts a card again that is renewed at the moment when it is swiped away, and nobody could take it off. */
    @Test
    fun `a card that was renewed while it was swiped away leaves too`() = runTest {
        begin()
        post(order())
        val card = wrist.cards.entries.single().toPair()
        swipeAway()
        assertEquals(listOf("7/0", "7/1"), link.commands)
        wrist.cards += card
        wrist.hears(link.sent.last())
        assertWrist()
    }

    @Test
    fun `a swipe on another notice is none of its business`() = runTest {
        begin()
        post(order())
        val card = wrist.cards.keys.single()
        live.onBand(Incoming.DismissedOnBand(listOf(NotificationRef(card + 1, FOOD))))
        assertEquals(0, proofs)
        assertEquals(1, link.sent.size)
        post(order("Chegou"))
        assertEquals("the same card", card, wrist.cards.keys.single())
    }

    @Test
    fun `quiet hours, do not disturb, a lit screen and a pause hold only the vibration`() = runTest {
        val phone = context.getSystemService(NotificationManager::class.java)
        shadowOf(phone).setNotificationPolicyAccessGranted(true)
        phone.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        shadowOf(context.getSystemService(PowerManager::class.java)).turnScreenOn(true)
        val free = state
        val always = QuietHours(enabled = true, startMinute = 0, endMinute = 1_440)
        val ways = mapOf(
            "quiet hours" to free.copy(quietHours = always), "do not disturb" to free.copy(followPhoneDnd = true), "a lit screen" to free.copy(skipWhenScreenOn = true),
            "none" to free, "an app that is let through" to free.copy(quietHours = always, followPhoneDnd = true, skipWhenScreenOn = true, appRules = mapOf(FOOD to AppRule(priority = true))),
        )
        begin()
        val vibrated = ways.filterValues { way ->
            state = way
            val before = wrist.buzzes
            post(order())
            assertWrist("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
            clear(order())
            wrist.buzzes > before
        }
        assertEquals(setOf("none", "an app that is let through"), vibrated.keys)
        state = free.copy(appRules = mapOf(FOOD to AppRule(cooldownSeconds = 3_600)))
        val before = wrist.buzzes
        post(order())
        assertEquals("just after another one of this app", before, wrist.buzzes)
        post(order("Chegou"))
        assertWrist("Pedido a caminho | Chegou | 20% | bar at 20")
        assertEquals(before, wrist.buzzes)
    }

    @Test
    fun `one that vibrates counts for the pause of its app`() = runTest {
        state = state.copy(appRules = mapOf(FOOD to AppRule(cooldownSeconds = 3_600)))
        begin()
        post(order())
        assertEquals(1, wrist.buzzes)
        post(posted(notice("Promoção", "Só hoje"), id = 2))
        assertWrist("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
    }

    /** Of a number that sounds each second the rules would be asked each second, and a message would go each time. */
    @Test
    fun `quiet hours hold an app that sounds for each number as little as the others`() = runTest {
        state = state.copy(quietHours = QuietHours(enabled = true, startMinute = 0, endMinute = 1_440))
        begin()
        for (left in 180 downTo 1) {
            post(order("Faltam $left s"))
            after(1)
        }
        assertEquals(0, wrist.buzzes)
        assertTrue("${wrist.messages} messages in three minutes", wrist.messages <= 5)
    }

    @Test
    fun `a rule that begins takes it off within a minute, and gives it back quietly when it ends`() = runTest {
        begin()
        post(order("Em preparo"))
        val first = wrist.cards.keys.single()
        after(30)
        ruleLets = false
        after(60)
        assertWrist()
        post(order("Saiu para entrega", percent = 60), silent)
        after(600)
        assertWrist()
        assertTrue("asked $asked times in twelve minutes", asked <= 13)
        ruleLets = true
        after(60)
        assertWrist("Pedido a caminho | Saiu para entrega | 60% | bar at 60")
        assertEquals(1, wrist.buzzes)
        assertNotEquals(first, wrist.cards.keys.single())
    }

    @Test
    fun `while a rule holds it the phone's sounds are lost, and don't ask the rule each second`() = runTest {
        ruleLets = false
        begin()
        for (left in 180 downTo 1) {
            post(order("Faltam $left s"))
            after(1)
        }
        assertEquals(emptyList<String>(), link.commands)
        assertTrue("asked $asked times in three minutes", asked <= 5)
        ruleLets = true
        after(60)
        assertWrist("Pedido a caminho | Faltam 1 s | 20% | bar at 20")
        assertEquals(0, wrist.buzzes)
    }

    @Test
    fun `the words that a rule of the app holds back never go`() = runTest {
        state = state.copy(appRules = mapOf(FOOD to AppRule(neverIf = listOf("cancelado"))))
        begin()
        post(order("Pedido cancelado"))
        after(600)
        assertEquals(emptyList<String>(), link.commands)
        post(order("Em preparo"))
        assertWrist("Pedido a caminho | Em preparo | 20% | bar at 20")
        after(30)
        post(order("Pedido cancelado"), silent)
        after(1)
        assertWrist()
    }

    @Test
    fun `of an app that shows only titles the words never go`() = runTest {
        state = state.copy(appRules = mapOf(FOOD to AppRule(titleOnly = true)))
        begin()
        post(order("Em preparo"))
        assertWrist("Pedido a caminho |  | 20% | bar at 20")
        after(60)
        post(order("Saiu para entrega"), silent)
        after(600)
        assertEquals("nothing on the wrist changed", 1, wrist.messages)
        post(order("Chegou"))
        assertEquals("the phone sounds for news all the same", 2, wrist.buzzes)
        post(order("Chegou", title = null, id = 2))
        assertWrist("Pedido a caminho |  | 20% | bar at 20", "Comida |  | 20% | bar at 20")
    }

    @Test
    fun `an app that begins to show only titles takes its words off the wrist`() = runTest {
        begin()
        post(order("Em preparo"))
        after(5)
        state = state.copy(appRules = mapOf(FOOD to AppRule(titleOnly = true)))
        live.onShade(listOf(order("Em preparo")))
        assertWrist("Pedido a caminho |  | 20% | bar at 20")
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `there are at most five, the ones that sounded before the others`() = runTest {
        begin()
        (1..6).forEach { post(order("Pedido $it", id = it), silent) }
        after(20)
        assertWrist(*(1..5).map { "Pedido a caminho | Pedido $it | 20% | bar at 20" }.toTypedArray())
        post(order("Pedido 7", id = 7))
        assertWrist(*listOf(1, 2, 3, 4, 7).map { "Pedido a caminho | Pedido $it | 20% | bar at 20" }.toTypedArray())
        assertEquals(1, wrist.buzzes)
        clear(order(id = 2))
        assertWrist(*listOf(1, 3, 4, 7, 5).map { "Pedido a caminho | Pedido $it | 20% | bar at 20" }.toTypedArray())
        after(3_600)
        assertEquals("no more than what changed", 5, wrist.cards.size)
        assertEquals(7, wrist.messages)
    }

    @Test
    fun `without the option, of an app not picked and on another band it is a notice like any other`() = runTest {
        val on = state
        fun download(app: String = FOOD) = posted(notice("Mapa do Brasil", "Baixando") { setProgress(100, 20, false) }, app)
        begin()
        state = on.copy(liveNotices = false)
        post(download())
        assertWrist("Mapa do Brasil: Baixando")
        clear(download())
        offered = false
        state = on
        post(download())
        assertWrist("Mapa do Brasil: Baixando")
        clear(download())
        offered = true
        state = on.copy(allowedApps = setOf(OTHER))
        post(download())
        state = on.copy(notificationsOn = false)
        post(download(OTHER))
        after(600)
        assertWrist()
        assertEquals(emptySet<String>(), live.keys)
    }

    @Test
    fun `switched off, all of them leave the wrist, and switched on they come back quietly`() = runTest {
        begin()
        post(order("Em preparo"))
        post(order("Baixando", id = 2), silent)
        after(20)
        assertEquals(2, wrist.cards.size)
        assertEquals("nobody else may show them", setOf(order().key, order(id = 2).key), live.keys)
        state = state.copy(liveNotices = false)
        live.onShade(listOf(order("Em preparo"), order("Baixando", id = 2)))
        assertWrist()
        assertEquals(emptySet<String>(), live.keys)
        state = state.copy(liveNotices = true)
        live.onShade(listOf(order("Saiu para entrega"), order("Baixando", id = 2)))
        assertWrist("Pedido a caminho | Saiu para entrega | 20% | bar at 20", "Pedido a caminho | Baixando | 20% | bar at 20")
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `switched off without a look at the shade they leave all the same`() = runTest {
        begin()
        post(order())
        state = state.copy(liveNotices = false)
        live.onShade(null)
        assertWrist()
    }

    /** Until then nobody knows what the person wants: the settings are still being read. */
    @Test
    fun `before the shade was read it is a notice like any other`() = runTest {
        start()
        assertFalse(live.onPosted(order(), loud))
        after(600)
        assertEquals(emptyList<String>(), link.commands)
        live.onShade(listOf(order()))
        assertWrist("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        assertEquals("nobody knows any more whether it sounded", 0, wrist.buzzes)
    }

    /** The access to the phone's notices was taken from the app, and "in 12 min" would stand there for days. */
    @Test
    fun `when nobody tells the app any more what is on the phone they leave the wrist`() = runTest {
        begin()
        post(order())
        live.onBlind()
        after(119)
        assertWrist("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        after(60)
        assertWrist()
        assertEquals(emptySet<String>(), live.keys)
    }

    @Test
    fun `when Android only stopped telling it for a moment nothing changes`() = runTest {
        begin()
        post(order())
        live.onBlind()
        after(90)
        live.onShade(listOf(order()))
        after(600)
        assertWrist("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        assertEquals("nothing changed", 1, wrist.messages)
    }

    @Test
    fun `after a restart that doesn't see the phone's notices any more they leave too`() = runTest {
        begin()
        post(order())
        start()
        live.onShade(null)
        after(30)
        assertWrist("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        after(150)
        assertWrist()
    }

    @Test
    fun `an app that sounds only the first time doesn't sound for what was there`() = runTest {
        val once: Notification.Builder.() -> Unit = { setOnlyAlertOnce(true) }
        begin(order("Em preparo", change = once))
        post(order("Saiu para entrega", change = once))
        after(30)
        assertWrist("Pedido a caminho | Saiu para entrega | 20% | bar at 20")
        assertEquals(0, wrist.buzzes)
    }

    @Test
    fun `after a restart it is renewed in its place, or leaves`() = runTest {
        begin()
        post(order("Em preparo"))
        post(order("Pedido 2", id = 2))
        val (first, second) = wrist.cards.keys.toList()
        begin(order("Saiu para entrega"))
        assertWrist("Pedido a caminho | Saiu para entrega | 20% | bar at 20")
        assertEquals(first, wrist.cards.keys.single())
        assertEquals(2, wrist.buzzes)
        post(order("Pedido 3", id = 3))
        assertNotEquals("an id that was taken", second, wrist.cards.keys.last())
        assertNotEquals(first, wrist.cards.keys.last())
    }

    @Test
    fun `after a restart with the band away it leaves the wrist when it is back`() = runTest {
        begin()
        post(order())
        link.isReady = false
        begin()
        comesBack()
        assertWrist()
    }

    @Test
    fun `what was swiped away stays away after a restart`() = runTest {
        begin()
        post(order("Em preparo"))
        swipeAway()
        begin(order("Saiu para entrega"))
        after(600)
        assertWrist()
        post(order("Chegou"))
        assertWrist("Pedido a caminho | Chegou | 20% | bar at 20")
    }

    /** An app that posts each second would make the wrist vibrate at each start of this one. */
    @Test
    fun `one that has a card isn't told as any other while the shade is being read`() = runTest {
        begin()
        post(download(20))
        assertWrist("Mapa do Brasil | Baixando | 20% | bar at 20")
        start()
        post(download(40), silent)
        assertEquals("nobody knows yet what the person wants", 1, wrist.messages)
        reads(download(40))
        assertWrist("Mapa do Brasil | Baixando | 40% | bar at 40")
        live.onBlind()
        post(download(60), silent)
        reads(download(60))
        after(60)
        assertWrist("Mapa do Brasil | Baixando | 60% | bar at 60")
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `what the phone sounds for while the shade is being read vibrates once it is`() = runTest {
        begin()
        post(order("Em preparo"))
        start()
        after(1)
        post(order("Saiu para entrega"))
        assertEquals(1, wrist.messages)
        reads(order("Saiu para entrega"))
        assertWrist("Pedido a caminho | Saiu para entrega | 20% | bar at 20")
        assertEquals(2, wrist.buzzes)
        after(10)
        live.onBlind()
        post(order("Saiu para entrega", percent = 60))
        reads(order("Saiu para entrega", percent = 60))
        after(600)
        assertEquals("the same words again", 2, wrist.buzzes)
    }

    @Test
    fun `an app that sounds only the first time doesn't sound again after a restart`() = runTest {
        val once: Notification.Builder.() -> Unit = { setOnlyAlertOnce(true) }
        begin()
        post(order("Em preparo", change = once))
        start()
        post(order("Saiu para entrega", change = once))
        reads(order("Saiu para entrega", change = once))
        assertWrist("Pedido a caminho | Saiu para entrega | 20% | bar at 20")
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `one that ends while the shade is being read goes as any other`() = runTest {
        begin()
        post(download(90))
        start()
        val done = posted(notice("Mapa do Brasil", "Download concluído"), at = System.currentTimeMillis())
        post(done)
        assertWrist("Mapa do Brasil | Baixando | 90% | bar at 90")
        reads(done)
        assertWrist("Mapa do Brasil: Download concluído")
        assertEquals(2, wrist.buzzes)
    }

    @Test
    fun `swiped away it isn't told as any other either while the shade is being read`() = runTest {
        begin()
        post(download(20))
        swipeAway()
        start()
        post(download(40), silent)
        reads(download(40))
        after(600)
        assertWrist()
        assertEquals(1, wrist.buzzes)
        start()
        post(posted(notice("Mapa do Brasil", "Sem espaço no celular") { setProgress(100, 40, false) }))
        reads(posted(notice("Mapa do Brasil", "Sem espaço no celular") { setProgress(100, 40, false) }))
        assertWrist("Mapa do Brasil | Sem espaço no celular | 40% | bar at 40")
        assertEquals("news that the phone sounded for", 2, wrist.buzzes)
    }

    /** Nothing says that it ever will be. */
    @Test
    fun `a shade that can't be read keeps nothing from the wrist for long`() = runTest {
        begin()
        post(download(20))
        swipeAway()
        start()
        live.onShade(null)
        after(119)
        post(download(40))
        assertWrist()
        after(1)
        post(download(60))
        assertWrist("Mapa do Brasil: Baixando")
    }

    @Test
    fun `nothing of what it says is written down or told in the log`() = runTest {
        begin()
        post(order("Restaurante da Ana", title = "Pedido secreto"))
        after(60)
        post(order("Rua das Flores", title = "Pedido secreto"), silent)
        swipeAway()
        // What is written goes to the disk a little later.
        for (name in listOf("band_live_notices", "band_notifications")) context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().commit()
        val files = context.filesDir.parentFile!!.walk().filter { it.isFile }.map { it.readText() }.toList()
        val told = (files + link.labels + LogBook.tail.value + live.report()).joinToString("\n")
        assertEquals(emptyList<String>(), listOf("secreto", "Ana", "Flores").filter { it in told })
        assertTrue("which one it is has to be", files.any { order().key in it })
        assertTrue("the report tells how many", live.report().single().contains("1"))
    }

    @Test
    fun `with the band away the phone looks for it, and what is new vibrates when it is back`() = runTest {
        begin()
        link.isReady = false
        post(order("Em preparo"))
        assertEquals(1, searches)
        after(300)
        post(order("Saiu para entrega"), silent)
        assertEquals("for a sound only", 1, searches)
        after(299)
        comesBack()
        assertWrist("Pedido a caminho | Saiu para entrega | 20% | bar at 20")
        assertEquals(1, wrist.buzzes)
        assertEquals(1, wrist.messages)
    }

    @Test
    fun `what sounded long ago comes quietly`() = runTest {
        begin()
        link.isReady = false
        post(order())
        after(601)
        comesBack()
        assertWrist("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        assertEquals(0, wrist.buzzes)
    }

    @Test
    fun `what the phone sounds for again while the band is away is new again`() = runTest {
        begin()
        link.isReady = false
        post(order())
        after(500)
        post(order())
        after(300)
        comesBack()
        assertWrist("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `the band comes back with what it had renewed`() = runTest {
        begin()
        post(order("Em preparo"))
        after(1)
        link.isReady = false
        wrist.cards.clear()
        after(1)
        comesBack()
        assertWrist("Pedido a caminho | Em preparo | 20% | bar at 20")
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `lost on the way it vibrates when the band is back`() = runTest {
        state = state.copy(appRules = mapOf(FOOD to AppRule(cooldownSeconds = 3_600)))
        begin()
        link.gone = true
        post(order("Em preparo"))
        after(20)
        post(order("Saiu para entrega"), silent)
        after(20)
        link.lose()
        assertWrist()
        comesBack()
        assertWrist("Pedido a caminho | Saiu para entrega | 20% | bar at 20")
        assertEquals("a vibration that nobody felt doesn't count for the pause of the app", 1, wrist.buzzes)
    }

    @Test
    fun `lost on the way and cleared since it is gone`() = runTest {
        begin()
        link.gone = true
        post(order())
        clear(order())
        link.lose()
        comesBack()
        after(600)
        assertWrist()
    }

    @Test
    fun `emojis go as in the other notices`() = runTest {
        begin()
        post(order("Chegou 🛵 na portaria 🎉", title = "🍔 Pedido"))
        val card = wrist.cards.values.single()
        ordinary.onPosted(posted(notice("🍔 Pedido", "Chegou 🛵 na portaria 🎉"), id = 2))
        val (title, text) = wrist.cards.values.last().split(": ")
        assertEquals("$title | $text | 20% | bar at 20", card)
        assertFalse("the band draws no such letter", "🛵" in card)
    }

    @Test
    fun `it says of which app it is, and when it was posted`() = runTest {
        begin()
        post(order())
        val notice = Message(link.sent.single()).message(9)!!.message(3)!!.message(1)!!
        assertEquals(listOf(FOOD, "Comida", "20261216T100000"), listOf(1, 2, 6).map { notice.text(it) })
    }

    @Test
    fun `nothing is asked any more when none is left`() = runTest {
        begin()
        post(order())
        after(120)
        assertTrue("asked $asked times", asked in 2..4)
        link.isReady = false
        live.onDisconnected()
        val before = asked
        after(3_600)
        assertEquals("with the band away", before, asked)
        comesBack()
        clear(order())
        val left = asked
        after(3_600)
        assertEquals(left, asked)
    }

    @Test
    fun `it has no button to open its page on the phone, for which the card has no room`() = runTest {
        val page = PendingIntent.getActivity(context, 0, Intent(Intent.ACTION_VIEW).setPackage(FOOD), PendingIntent.FLAG_IMMUTABLE)
        begin()
        post(order { setContentIntent(page) })
        val notice = Message(link.sent.single()).message(9)!!.message(3)!!.message(1)!!
        assertEquals(listOf(null, null), listOf(notice.text(12), notice.int(13)))
    }

    private companion object {
        const val OTHER = "com.other"
    }
}
