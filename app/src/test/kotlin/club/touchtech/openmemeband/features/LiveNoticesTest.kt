package club.touchtech.openmemeband.features

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.plus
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

    /** The titles that the person's rules were asked about. */
    private val askedOf = mutableListOf<String>()
    private val asked get() = askedOf.size
    private var whenAsked: () -> Unit = {}
    private var proofs = 0
    private var searches = 0
    private var looks = 0
    private var life: Job? = null
    private lateinit var ordinary: NotificationForwarder
    private lateinit var live: LiveNotices

    /** What says nothing by itself: a download or a trip that goes on. */
    private val silent get() = ranking(NotificationManager.IMPORTANCE_LOW)

    @Before
    fun theScreenIsOff() = shadowOf(context.getSystemService(PowerManager::class.java)).turnScreenOn(false)

    /** The app starts, or starts again, and hasn't seen the phone's shade yet. */
    private fun TestScope.start() {
        life?.cancel()
        life = Job(backgroundScope.coroutineContext.job)
        val lets = { title: String ->
            askedOf += title
            whenAsked()
            ruleLets
        }
        ordinary = NotificationForwarder(context, link, { state }, lets, wakeAt = {}, registered = { true }) { testScheduler.currentTime }
        live = LiveNotices(
            context, backgroundScope + life!!, link, { state }, ordinary, lets,
            offered = { offered }, proved = { proofs++ }, seek = { searches++ }, clock = { testScheduler.currentTime },
            wait = {
                // Without a rest between two looks no time would go by here, and the test would never end.
                check(++looks < 2_000) { "it looks again and again" }
                delay(it)
            },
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
        text: String? = "Chega em 12 min", percent: Int = 20, id: Int = 1, title: String? = "Pedido a caminho", app: String = FOOD, at: Long = now,
        change: Notification.Builder.() -> Unit = {},
    ) = posted(notice(title, text) { setOngoing(true).setProgress(100, percent, false).change() }, app, id, at)

    /** One that the person may clear. Without a card it would be on the wrist as a notice like any other, which has to be from the last hour. */
    private fun download(percent: Int, id: Int = 1) =
        posted(notice("Mapa do Brasil", "Baixando") { setProgress(100, percent, false) }, id = id, at = System.currentTimeMillis())

    /** One that has no bar, only words. */
    private fun score(text: String, title: String = "Final", id: Int = 1) = posted(notice(title, text) { setOngoing(true) }, id = id)

    /** The few letters that Android 16 puts in the status bar. */
    private fun short(text: String) = Bundle().apply { putString("android.shortCriticalText", text) }

    /** What an app of the first sound only says of each one that it posts. */
    private val once: Notification.Builder.() -> Unit = { setOnlyAlertOnce(true) }

    private fun assertWrist(vararg cards: String) = assertEquals(cards.toList(), wrist.cards.values.toList())

    /** The orders that say "Pedido" and their number. */
    private fun assertOrders(vararg numbers: Int) = assertWrist(*numbers.map { "Pedido a caminho | Pedido $it | 20% | bar at 20" }.toTypedArray())

    @Test
    fun `one that the phone sounds for goes at once and vibrates`() = runTest {
        begin()
        post(order())
        assertWrist("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        assertEquals(1, wrist.buzzes)
        assertEquals("the band is there", 0, searches)
    }

    /** A weather app or a VPN has one there all day. */
    @Test
    fun `one that has only words and stays goes once the phone sounds for it`() = runTest {
        begin(score("Conectado"))
        post(score("Conectado há 5 min"), silent)
        after(600)
        assertEquals(emptyList<String>(), link.commands)
        post(score("1 a 0"))
        assertWrist("Final | 1 a 0")
        after(60)
        post(score("1 a 0, intervalo"), silent)
        assertWrist("Final | 1 a 0, intervalo")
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

    /** Two that change soon after each other, with [between] a moment later. Each is told half a minute after it was last. */
    private fun TestScope.twoThatChange(between: () -> Unit) {
        fun first(text: String) = "Pedido a caminho | $text | 20% | bar at 20"
        begin()
        post(order("Em preparo", id = 1))
        after(20)
        post(order("Na fila", id = 2))
        post(order("Saiu para entrega", id = 1), silent)
        post(order("Em preparo", id = 2), silent)
        after(5)
        between()
        after(5)
        assertEquals(listOf("Saiu para entrega", "Na fila").map(::first), wrist.cards.values.take(2))
        after(19)
        assertEquals(listOf("Saiu para entrega", "Na fila").map(::first), wrist.cards.values.take(2))
        after(1)
        assertEquals(listOf("Saiu para entrega", "Em preparo").map(::first), wrist.cards.values.take(2))
    }

    @Test
    fun `of two that change each has its turn in time`() = runTest { twoThatChange { } }

    @Test
    fun `of two that change each has its turn in time though another one comes between`() = runTest { twoThatChange { post(order("Outro", id = 3)) } }

    @Test
    fun `what the wrist says already is no news when the phone sounds for it`() = runTest {
        begin()
        post(order(), silent)
        after(20)
        post(order())
        assertEquals(0, wrist.buzzes)
        post(order("Chegou"))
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
    fun `an ordinary notice that was lost on the way and becomes a live one vibrates there`() = runTest {
        begin()
        state = state.copy(appRules = mapOf(FOOD to AppRule(cooldownSeconds = 600)))
        link.gone = true
        post(posted(notice("Pedido", "Confirmado")))
        post(order("Em preparo"), silent)
        link.lose()
        comesBack()
        assertWrist("Pedido a caminho | Em preparo | 20% | bar at 20")
        assertEquals("nor does the vibration that never was hold it for the pause of its app", 1, wrist.buzzes)
    }

    /** The band is away, a message comes, Android closes the app, and [sbn] is what the notice has become once the app is there again. */
    private fun TestScope.waitedMeanwhile(sbn: StatusBarNotification, vararg cards: String) {
        begin()
        link.isReady = false
        post(posted(notice("Pedido", "Confirmado")))
        start()
        reads(sbn)
        start()
        reads(sbn)
        comesBack()
        assertWrist(*cards)
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `an ordinary notice that waited for the band before a restart and becomes a live one vibrates there`() = runTest {
        waitedMeanwhile(order("Em preparo", at = System.currentTimeMillis()), "Pedido a caminho | Em preparo | 20% | bar at 20")
    }

    @Test
    fun `an ordinary notice that waited for the band before a restart and only stays now vibrates there`() = runTest {
        waitedMeanwhile(posted(notice("Pedido", "Em preparo") { setOngoing(true) }, at = System.currentTimeMillis()), "Pedido | Em preparo")
    }

    @Test
    fun `an ordinary notice that waited before a restart, got there since and becomes a live one comes quietly`() = runTest {
        begin()
        link.isReady = false
        post(posted(notice("Pedido", "Confirmado")))
        start()
        comesBack()
        post(posted(notice("Pedido", "Aceito")))
        assertWrist("Pedido: Aceito")
        reads(order("Em preparo", at = System.currentTimeMillis()))
        assertWrist("Pedido a caminho | Em preparo | 20% | bar at 20")
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `so does one that says again what is on the wrist, instead of what waited before a restart`() = runTest {
        begin()
        post(posted(notice("Pedido", "Confirmado")))
        link.isReady = false
        post(posted(notice("Pedido", "Aceito")))
        start()
        post(posted(notice("Pedido", "Confirmado")), silent)
        reads(order("Em preparo", at = System.currentTimeMillis()))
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

    /** By itself such a one says only that its app is at work, but the wrist would go on showing what this one said before. */
    @Test
    fun `an ordinary notice that only stays now says on the wrist what it says there`() = runTest {
        begin()
        post(posted(notice("Pedido", "Confirmado")))
        assertWrist("Pedido: Confirmado")
        post(score("Em preparo", "Pedido"), silent)
        assertWrist("Pedido | Em preparo")
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `an ordinary notice that only stays now and never got to the wrist vibrates there`() = runTest {
        begin()
        link.isReady = false
        post(posted(notice("Pedido", "Confirmado")))
        after(60)
        post(score("Em preparo", "Pedido"), silent)
        comesBack()
        assertWrist("Pedido | Em preparo")
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `an ordinary notice that only stays now and was swiped away before stays away`() = runTest {
        begin()
        post(posted(notice("Pedido", "Confirmado")))
        swipeAway()
        post(score("Em preparo", "Pedido"), silent)
        after(600)
        assertWrist()
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `an ordinary notice that only stays now and never got to the wrist, for a rule held it, stays off it`() = runTest {
        begin()
        ruleLets = false
        post(posted(notice("Pedido", "Confirmado")))
        ruleLets = true
        post(score("Em preparo", "Pedido"), silent)
        after(600)
        assertWrist()
        assertEquals(0, wrist.buzzes)
    }

    @Test
    fun `an ordinary notice that never got to the wrist and becomes a live one has its place before the silent ones`() = runTest {
        begin()
        (1..5).forEach { post(order("Pedido $it", id = it), silent) }
        after(20)
        link.isReady = false
        post(posted(notice("Pedido confirmado", "Restaurante da Ana"), id = 6))
        post(order("Pedido 6", id = 6), silent)
        comesBack()
        assertOrders(1, 2, 3, 4, 6)
        assertEquals(1, wrist.buzzes)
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
        after(30)
        post(order("Entregue", percent = 100), silent)
        assertWrist("Pedido a caminho | Entregue | 100% | bar at 100")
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

    /** Both waited for the band, so both are looked at in the same turn: the first one's vibration has to count for the second. */
    @Test
    fun `two that waited for the band vibrate once within the pause of their app`() = runTest {
        state = state.copy(appRules = mapOf(FOOD to AppRule(cooldownSeconds = 3_600)))
        begin()
        link.isReady = false
        post(order())
        post(order(title = "Outro pedido", id = 2))
        comesBack()
        runCurrent()
        assertEquals(2, wrist.cards.size)
        assertEquals(1, wrist.buzzes)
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
    fun `swiped away and with news that a rule held it comes back quietly when the rule ends`() = runTest {
        begin()
        post(order("Em preparo"))
        swipeAway()
        ruleLets = false
        after(60)
        post(order("Saiu para entrega"))
        assertWrist()
        ruleLets = true
        after(60)
        assertWrist("Pedido a caminho | Saiu para entrega | 20% | bar at 20")
        assertEquals(1, wrist.buzzes)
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
    fun `the rules see all that it says, and the person's know its title`() = runTest {
        state = state.copy(appRules = mapOf(FOOD to AppRule(neverIf = listOf("reembolso", "cupom"))))
        begin()
        post(order("Já está na conta", title = "Reembolso"))
        post(order(id = 2) { addExtras(short("Cupom")) })
        assertEquals(emptyList<String>(), link.commands)
        assertEquals("what the rule of the app holds back needs no other", emptyList<String>(), askedOf)
        post(order(id = 3) { addExtras(short("Porta 3")) })
        assertWrist("Pedido a caminho | Chega em 12 min | 20%\u00A0· Porta 3 | bar at 20")
        assertEquals(setOf("Pedido a caminho"), askedOf.toSet())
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
        assertOrders(1, 2, 3, 4, 5)
        post(order("Pedido 7", id = 7))
        assertOrders(1, 2, 3, 4, 7)
        assertEquals(1, wrist.buzzes)
        clear(order(id = 2))
        assertOrders(1, 3, 4, 7, 5)
        after(3_600)
        assertEquals("no more than what changed", 5, wrist.cards.size)
        assertEquals(7, wrist.messages)
    }

    /** Six orders at once are rare, but the one that says something now is the one to see. */
    @Test
    fun `the phone's last sounds have the places`() = runTest {
        begin()
        (1..6).forEach {
            after(1)
            post(order("Pedido $it", id = it))
        }
        assertOrders(2, 3, 4, 5, 6)
        after(1)
        post(order("Pedido 1", id = 1))
        assertOrders(2, 3, 4, 5, 6)
        after(60)
        assertOrders(3, 4, 5, 6, 1)
        assertEquals("the same words are no news", 6, wrist.buzzes)
    }

    @Test
    fun `one that becomes a notice like any other leaves its place to the next at once`() = runTest {
        begin()
        (1..6).forEach { post(order("Pedido $it", id = it), silent) }
        after(20)
        post(posted(notice("Pedido", "Entregue"), id = 2))
        assertWrist(*listOf(1, 3, 4, 5, 6).map { "Pedido a caminho | Pedido $it | 20% | bar at 20" }.toTypedArray(), "Pedido: Entregue")
    }

    @Test
    fun `one of an app that isn't picked any more leaves with the next that it says, and is forgotten`() = runTest {
        begin()
        post(download(20))
        assertWrist("Mapa do Brasil | Baixando | 20% | bar at 20")
        state = state.copy(allowedApps = setOf(OTHER))
        post(download(40), silent)
        assertWrist()
        begin()
        after(600)
        assertEquals("nothing else is taken off", listOf("7/0", "7/1"), link.commands)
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

    /** As a message first and as a card a moment later, a download that the phone shows in silence would make the wrist vibrate. */
    @Test
    fun `one that comes before the shade was read waits for its card`() = runTest {
        start()
        post(download(20))
        post(download(5, id = 2), silent)
        after(1)
        assertEquals(0, wrist.messages)
        reads(download(20), download(5, id = 2))
        assertWrist("Mapa do Brasil | Baixando | 20% | bar at 20", "Mapa do Brasil | Baixando | 5% | bar at 5")
        assertEquals("the phone sounded for one of them", 1, wrist.buzzes)
        after(600)
        assertEquals(2, wrist.messages)
    }

    /** The settings may still be read, and until then nobody knows what the person wants or which band this is. */
    @Test
    fun `one that has no card to wait for is a notice like any other before the shade was read`() = runTest {
        start()
        state = state.copy(liveNotices = false)
        assertFalse("nobody asked for them", live.onPosted(download(5), loud))
        state = state.copy(liveNotices = true, notificationsOn = false)
        assertFalse("the wrist gets no notices", live.onPosted(download(5), loud))
        state = state.copy(notificationsOn = true, allowedApps = setOf(OTHER))
        assertFalse("not of this app", live.onPosted(download(5), loud))
        state = state.copy(allowedApps = setOf(FOOD, OTHER))
        offered = false
        assertFalse("the band has no cards", live.onPosted(download(5), loud))
        offered = true
        assertFalse("a message", live.onPosted(posted(notice("Restaurante", "Bom apetite")), loud))
        assertTrue(live.onPosted(download(5), loud))
    }

    @Test
    fun `one that only stays has its card if the phone sounded for it just before the shade was read`() = runTest {
        start()
        post(score("1 a 0"))
        post(score("2 a 2", title = "Semifinal", id = 2), silent)
        reads(score("1 a 0"), score("2 a 2", title = "Semifinal", id = 2))
        assertWrist("Final | 1 a 0")
        assertEquals(1, wrist.buzzes)
        after(600)
        assertEquals(1, wrist.messages)
    }

    @Test
    fun `one that the phone sounds for just before the shade was read vibrates once it is`() = runTest {
        start()
        post(order("Em preparo"))
        post(order("Outro pedido", id = 2, change = once))
        after(1)
        assertWrist()
        reads(order("Em preparo"), order("Outro pedido", id = 2, change = once))
        assertWrist("Pedido a caminho | Em preparo | 20% | bar at 20", "Pedido a caminho | Outro pedido | 20% | bar at 20")
        assertEquals("the second one may have been there long before, and only its first sound is one", 1, wrist.buzzes)
        after(600)
        assertEquals(2, wrist.messages)
    }

    @Test
    fun `what sounded before the shade was read counts once, however often it is read`() = runTest {
        start()
        post(order("Em preparo"))
        live.onShade(null) // not yet
        after(5)
        reads(order("Em preparo"))
        assertEquals(1, wrist.buzzes)
        after(300)
        live.onBlind() // Android begins again
        post(order("Saiu para entrega"), silent)
        reads(order("Saiu para entrega"))
        assertWrist("Pedido a caminho | Saiu para entrega | 20% | bar at 20")
        assertEquals("that came quietly", 1, wrist.buzzes)
    }

    /** Whatever the person changes has the shade read again, and what has just come may be in it before the app is told of it. */
    @Test
    fun `one that is found in the shade before the app is told of it is a new one all the same`() = runTest {
        begin()
        reads(order(change = once), download(5, id = 2))
        assertWrist()
        post(order(change = once))
        assertWrist("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        assertEquals(1, wrist.buzzes)
        reads(order(change = once), download(5, id = 2), score("1 a 0", id = 3))
        post(score("1 a 0", id = 3))
        assertWrist("Pedido a caminho | Chega em 12 min | 20% | bar at 20", "Final | 1 a 0")
        assertEquals(2, wrist.buzzes)
    }

    @Test
    fun `one that is found in the shade and that nobody ever tells the app of goes when it is there for a while, and quietly`() = runTest {
        begin()
        reads(order())
        after(19)
        reads(order())
        assertWrist()
        after(1)
        assertWrist("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        assertEquals(0, wrist.buzzes)
    }

    @Test
    fun `what is in the shade comes in the order in which it was posted`() = runTest {
        begin(order("Segundo", id = 2, at = now + 2), order("Terceiro", id = 3, at = now + 3), order("Primeiro", id = 1, at = now + 1))
        assertWrist(*listOf("Primeiro", "Segundo", "Terceiro").map { "Pedido a caminho | $it | 20% | bar at 20" }.toTypedArray())
    }

    @Test
    fun `one that was told as any other just before the shade was read doesn't vibrate again`() = runTest {
        start()
        offered = false // the app hasn't read yet which band it has
        post(download(20))
        assertWrist("Mapa do Brasil: Baixando")
        offered = true
        reads(download(20))
        assertWrist("Mapa do Brasil | Baixando | 20% | bar at 20")
        assertEquals(1, wrist.buzzes)
    }

    /** As when a message that says that the order was taken turns into the order on its way. */
    @Test
    fun `what a notice like any other says as a live one while the shade is being read vibrates once it is`() = runTest {
        begin()
        val confirmed = posted(notice("Pedido", "Confirmado"), at = now - 60_000)
        post(confirmed)
        assertWrist("Pedido: Confirmado")
        live.onBlind()
        post(order("Em preparo"))
        reads(order("Em preparo"))
        assertWrist("Pedido a caminho | Em preparo | 20% | bar at 20")
        assertEquals(2, wrist.buzzes)
        clear(order())
        post(confirmed)
        start()
        post(order("Em preparo"))
        reads(order("Em preparo"))
        assertWrist("Pedido a caminho | Em preparo | 20% | bar at 20")
        assertEquals("and so it does after a restart", 4, wrist.buzzes)
    }

    /** The sound of long ago says nothing of what is there by then. */
    @Test
    fun `what the phone sounded for while it had no way to tell the app of the shade comes quietly`() = runTest {
        start()
        live.onShade(null)
        after(120)
        post(order("Em preparo"))
        after(10)
        reads(order("Em preparo"))
        assertWrist("Pedido a caminho | Em preparo | 20% | bar at 20")
        assertEquals(0, wrist.buzzes)
    }

    /** The access to the phone's notices was taken from the app, and "in 12 min" would stand there for days. */
    @Test
    fun `when nobody tells the app any more what is on the phone they leave the wrist`() = runTest {
        begin()
        post(order())
        live.onBlind()
        after(60)
        live.onBlind() // Android tried again, in vain
        after(59)
        assertWrist("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        after(60)
        assertWrist()
        assertEquals(emptySet<String>(), live.keys)
    }

    @Test
    fun `what was swiped away stays away though nobody told the app of the shade for long`() = runTest {
        begin()
        post(order("Em preparo"))
        swipeAway()
        post(order("Outro pedido", id = 2))
        live.onBlind()
        after(180)
        assertWrist()
        reads(order("Em preparo", percent = 60), order("Outro pedido", id = 2))
        after(600)
        assertWrist("Pedido a caminho | Outro pedido | 20% | bar at 20")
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

    /** How long it has been in the shade nobody knows then. */
    @Test
    fun `after a restart one that waited for its card has it at once`() = runTest {
        begin()
        post(order(), silent)
        after(1)
        begin(order())
        assertWrist("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        assertEquals("quietly", 0, wrist.buzzes)
    }

    /** In the shade nothing tells it from any other notice that stays: the app has to know that the phone sounded for it. */
    @Test
    fun `after a restart one that has only words goes all the same, also when it had no card`() = runTest {
        begin()
        ruleLets = false
        post(score("Fulano 1 a 0"))
        begin(score("Fulano 1 a 0"))
        ruleLets = true
        after(60)
        assertWrist("Final | Fulano 1 a 0")
    }

    @Test
    fun `after a restart one that lost its bar meanwhile goes all the same, also when it still waited for its card`() = runTest {
        begin()
        post(order(), silent)
        begin(score("Fulano 1 a 0"))
        assertWrist("Final | Fulano 1 a 0")
    }

    /** As one like any other does. */
    @Test
    fun `after a restart it still vibrates for what waited for the band`() = runTest {
        begin()
        link.isReady = false
        post(order())
        begin(order())
        comesBack()
        assertWrist("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        assertEquals(1, wrist.buzzes)
        begin(order())
        assertEquals("once is enough", 1, wrist.buzzes)
        link.isReady = false
        post(order("Chegou"))
        KeptLiveNotices.write(context, KeptLiveNotices.read(context).map { it.copy(sounded = it.sounded - 700) })
        begin(order("Chegou"))
        comesBack()
        assertWrist("Pedido a caminho | Chegou | 20% | bar at 20")
        assertEquals("that was long ago", 1, wrist.buzzes)
    }

    @Test
    fun `after a restart what waited for the band has its place before the silent ones`() = runTest {
        val shade = (1..6).map { order("Pedido $it", id = it) }.toTypedArray()
        begin()
        shade.take(5).forEach { post(it, silent) }
        after(20)
        link.isReady = false
        post(shade.last())
        begin(*shade)
        comesBack()
        assertOrders(1, 2, 3, 4, 6)
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `after a restart a clock that was set back meanwhile puts no sound off`() = runTest {
        begin()
        link.isReady = false
        post(order())
        KeptLiveNotices.write(context, KeptLiveNotices.read(context).map { it.copy(sounded = it.sounded + 3_600) })
        begin(order())
        comesBack()
        assertWrist("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `after a restart no rule judges it by words that nobody read yet`() = runTest {
        state = state.copy(appRules = mapOf(FOOD to AppRule(onlyIf = listOf("chega"))))
        begin()
        post(order())
        start()
        live.onReady() // the band was quicker than Android
        after(60)
        reads(order())
        assertWrist("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        assertEquals("it was never taken off", 0, link.count("7/1"))
    }

    @Test
    fun `after a restart a new one takes the place of no other`() = runTest {
        val ana = posted(notice("Ana", "Cheguei"), id = 5)
        begin()
        post(order())
        post(ana)
        start()
        reads(order(), ana)
        post(order("Outro pedido", id = 2))
        assertWrist("Pedido a caminho | Chega em 12 min | 20% | bar at 20", "Ana: Cheguei", "Pedido a caminho | Outro pedido | 20% | bar at 20")
    }

    @Test
    fun `after a restart with the band away it leaves the wrist when it is back`() = runTest {
        begin()
        post(order())
        link.isReady = false
        begin()
        start() // and once more, before the band is there
        live.onShade(emptyList())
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
    fun `a message that the wrist has stays quiet when it becomes a card after a look at the shade out of reach`() = runTest {
        begin()
        live.onBlind()
        ordinary.sawUntil()
        val message = posted(notice("Pedido", "Confirmado"), at = System.currentTimeMillis())
        post(message)
        assertWrist("Pedido: Confirmado")
        link.isReady = false
        reads(message)
        post(order("Em preparo", at = System.currentTimeMillis() + 5), silent)
        comesBack()
        assertWrist("Pedido a caminho | Em preparo | 20% | bar at 20")
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `what the phone sounds for again while the band is away unnoticed sounds on the wrist once it is noticed`() = runTest {
        begin()
        live.onBlind()
        val stays = posted(notice("Pedido", "Confirmado") { setOngoing(true) }, at = System.currentTimeMillis())
        post(stays, silent)
        link.isReady = false
        reads(stays)
        post(stays)
        link.lose()
        comesBack()
        assertWrist("Pedido | Confirmado")
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `what left the shade while it was being read takes its sound with it`() = runTest {
        start()
        post(order("Em preparo"))
        clear(order())
        post(order("Em preparo"), silent)
        reads(order("Em preparo"))
        assertWrist("Pedido a caminho | Em preparo | 20% | bar at 20")
        assertEquals(0, wrist.buzzes)
    }

    @Test
    fun `an app that sounds only the first time sounds again for a new one`() = runTest {
        begin()
        post(order(change = once))
        clear(order())
        post(order(change = once))
        assertEquals("after it was cleared", 2, wrist.buzzes)
        live.onBlind()
        after(10)
        reads()
        post(order(change = once))
        assertEquals("after it went while nobody told the app", 3, wrist.buzzes)
    }

    @Test
    fun `an app that sounds only the first time doesn't sound again after a restart`() = runTest {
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
        post(download(5, id = 2))
        assertWrist()
        after(1)
        post(download(60))
        assertWrist("Mapa do Brasil: Baixando")
        post(download(6, id = 2))
        assertWrist("Mapa do Brasil: Baixando", "Mapa do Brasil: Baixando")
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
    }

    @Test
    fun `the report tells how they stand`() = runTest {
        fun assertSays(what: String) = assertEquals("Live notifications: $what", live.report().single())
        start()
        assertSays("true, the band has them: true, the shade is read: false, on the phone: 0, on the band: 0, held back: 0; since start, cards: 0, renewed: 0, buzzed: 0, dismissed on the band: 0")
        live.onShade(emptyList())
        post(order(id = 1))
        post(order(id = 2))
        state = state.copy(appRules = mapOf(OTHER to AppRule(neverIf = listOf("chega"))))
        post(order(id = 3, app = OTHER))
        after(30)
        post(order("Chegou", id = 1))
        swipeAway(wrist.cards.keys.last())
        assertSays("true, the band has them: true, the shade is read: true, on the phone: 3, on the band: 1, held back: 1; since start, cards: 2, renewed: 1, buzzed: 3, dismissed on the band: 1")
        live.onBlind()
        state = state.copy(liveNotices = false)
        offered = false
        live.onShade(null)
        assertSays("false, the band has them: false, the shade is read: false, on the phone: 0, on the band: 0, held back: 0; since start, cards: 2, renewed: 1, buzzed: 3, dismissed on the band: 1")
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
    fun `lost on the way it counts from when the phone sounded`() = runTest {
        begin()
        link.gone = true
        post(order())
        after(90)
        link.lose()
        after(511)
        comesBack()
        assertWrist("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        assertEquals(0, wrist.buzzes)
    }

    @Test
    fun `lost on the way a later sound counts more`() = runTest {
        begin()
        link.gone = true
        post(order("Em preparo"))
        after(80)
        link.isReady = false
        post(order("Saiu para entrega"))
        after(10)
        link.lose() // what was lost is told a moment after the link went down
        after(511)
        comesBack()
        assertWrist("Pedido a caminho | Saiu para entrega | 20% | bar at 20")
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `lost on the way the same words are news when the phone sounds for them again`() = runTest {
        begin()
        link.gone = true
        post(order())
        after(90)
        link.lose()
        after(500)
        post(order())
        after(100)
        comesBack()
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `lost on the way it vibrates when the band is back, also if Android closes the app meanwhile`() = runTest {
        begin()
        link.gone = true
        post(order())
        link.lose()
        begin(order())
        comesBack()
        assertWrist("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        assertEquals(1, wrist.buzzes)
    }

    @Test
    fun `what was told quietly and lost on the way is news when the phone sounds for it`() = runTest {
        begin()
        post(order("Em preparo"))
        after(30)
        link.gone = true
        post(order("Saiu para entrega"), silent)
        after(1)
        link.lose()
        post(order("Saiu para entrega"))
        comesBack()
        assertWrist("Pedido a caminho | Saiu para entrega | 20% | bar at 20")
        assertEquals(2, wrist.buzzes)
    }

    @Test
    fun `so it is when the phone sounded for it before it noticed that the band was gone`() = runTest {
        begin()
        post(order("Em preparo"))
        after(30)
        link.gone = true
        post(order("Saiu para entrega"), silent)
        after(1)
        post(order("Saiu para entrega"))
        after(1)
        link.lose()
        comesBack()
        assertWrist("Pedido a caminho | Saiu para entrega | 20% | bar at 20")
        assertEquals(2, wrist.buzzes)
    }

    @Test
    fun `lost on the way and quietly, no sound comes back that had its turn`() = runTest {
        begin()
        post(order("Em preparo"))
        after(30)
        post(order("Em preparo"))
        after(1)
        link.gone = true
        post(order("Saiu para entrega"), silent)
        state = state.copy(quietHours = QuietHours(true, 0, 1440))
        after(1)
        post(order("Na sua porta"))
        after(1)
        link.lose()
        state = state.copy(quietHours = QuietHours())
        comesBack()
        assertWrist("Pedido a caminho | Na sua porta | 20% | bar at 20")
        assertEquals("the first sound was for what the wrist said, and quiet hours held the second", 1, wrist.buzzes)
    }

    @Test
    fun `a band that goes out of reach at that very moment was told nothing`() = runTest {
        begin()
        whenAsked = { link.isReady = false }
        post(order())
        whenAsked = { }
        after(60)
        comesBack()
        assertWrist("Pedido a caminho | Chega em 12 min | 20% | bar at 20")
        assertEquals(1, wrist.buzzes)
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
        fun ofAMotorbike(id: Int) = order("Chegou 🛵 na portaria 🎉", title = "🍔 Pedido", id = id) { addExtras(short("🛵 Ana")) }
        begin()
        post(ofAMotorbike(1))
        ordinary.onPosted(posted(notice("🍔 Pedido", "Chegou 🛵 na portaria 🎉"), id = 2))
        assertWrist("Pedido | Chegou [motoneta] na portaria $PARTY | 20%\u00A0· [motoneta] Ana | bar at 20", "Pedido: Chegou [motoneta] na portaria $PARTY")
        state = state.copy(emojiNames = false)
        post(ofAMotorbike(3))
        ordinary.onPosted(posted(notice("🍔 Pedido", "Chegou 🛵 na portaria 🎉"), id = 4))
        assertEquals(
            listOf("Pedido | Chegou na portaria $PARTY | 20%\u00A0· Ana | bar at 20", "Pedido: Chegou na portaria $PARTY"),
            wrist.cards.values.drop(2),
        )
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
        val before = asked
        after(3_600)
        assertEquals("with the band away", before, asked)
        comesBack()
        clear(order())
        val left = asked to looks
        after(3_600)
        assertEquals("and the phone sleeps on", left, asked to looks)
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

        /** The band's own picture of 🎉. */
        const val PARTY = "\uA045"
    }
}
