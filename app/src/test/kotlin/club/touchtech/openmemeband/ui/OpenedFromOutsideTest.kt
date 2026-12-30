package club.touchtech.openmemeband.ui

import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.hardware.biometrics.BiometricManager
import android.net.Uri
import android.view.View
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.data.SensitiveLock
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.AutomationNotifier
import club.touchtech.openmemeband.features.CodeImages
import club.touchtech.openmemeband.features.RestAlert
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.MorningNotification
import club.touchtech.openmemeband.health.PersonalAlertNotifier
import club.touchtech.openmemeband.health.SleepBriefing
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.health.putWorkout
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.PersonalAlerts
import club.touchtech.openmemeband.protocol.features.BandCodes
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.protocol.rules.Action
import club.touchtech.openmemeband.protocol.rules.AutomationRule
import club.touchtech.openmemeband.protocol.rules.Screen
import club.touchtech.openmemeband.protocol.rules.Trigger
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.widget.BatteryWidget
import club.touchtech.openmemeband.widget.HomeWidget
import club.touchtech.openmemeband.widget.HomeWidgets
import club.touchtech.openmemeband.widget.SleepWidget
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBiometricManager
import org.robolectric.shadows.ShadowSystemClock

private const val HEART = "Frequência cardíaca"
private const val FAST_HEART = 41350
private const val MORNING = 41081
private const val BRIEFING = 17
private const val ALERT = 41340
private const val RINGING = 20
private const val REST = 41410
private const val PATTERN = "Ver medições e referências"
private const val LOCKED = "Dados de saúde bloqueados"

/**
 * What is tapped outside the app opens what it tells of, however the app was left: with a panel or a question open, on another page, on
 * another day.
 */
class OpenedFromOutsideTest : InTheMorning() {
    private val notices get() = app.getSystemService(NotificationManager::class.java)
    private val navigator get() = ViewModelProvider(activity)[Navigator::class.java]

    /** What the front window says, one text for each thing in it. */
    private fun inSight(): List<String> = inFront().map(::words).filter { it.isNotEmpty() }.distinct()

    private fun assertInFront(what: String, text: String) {
        val there = await { inSight().any { text in it } }
        assertTrue("$what: '$text' is not in front, but ${inSight().take(60)}", there)
    }

    /** The day over Hoje, which opens the calendar. */
    private fun day() = inFront().firstOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.label == "Escolher um dia" }

    private fun tapOn(notice: Int): PendingIntent = shadowOf(notices).getNotification(notice).contentIntent

    private fun intentOf(notice: Int): Intent = shadowOf(tapOn(notice)).savedIntent

    /** The rule about a fast heart offers its page. */
    private fun fastHeart(): Intent {
        assertTrue(AutomationNotifier.offer(app, AutomationRule("r", Trigger.HeartHigh(120, 10), Action.Open(Screen.NOTICE)), Screen.NOTICE))
        return intentOf(FAST_HEART)
    }

    private fun put(widget: Class<out HomeWidget>): Int = shadowOf(AppWidgetManager.getInstance(app)).createWidget(widget, R.layout.home_widget)

    /** What a tap on the widget [id] starts, once it is drawn again. */
    private fun intentOf(widget: Class<out HomeWidget>, id: Int = put(widget)): Intent {
        HomeWidgets.draw(app, widget, intArrayOf(id))
        return intentOfWidget(id)
    }

    /** What a tap on the widget [id] starts, as it was last drawn. The app draws it again five seconds after something new came. */
    private fun intentOfWidget(id: Int): Intent {
        shadowOf(AppWidgetManager.getInstance(app)).getViewFor(id).findViewById<View>(R.id.widget_root).performClick()
        return Intent(shadowOf(app).nextStartedActivity)
    }

    /** As Android's share sheet hands something over to one of the apps in it. */
    private fun share(what: Intent) = what.setAction(Intent.ACTION_SEND).setComponent(ComponentName(app, "club.touchtech.openmemeband.AddQrCode"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)

    private fun shared(text: String) = share(Intent().setType("text/plain").putExtra(Intent.EXTRA_TEXT, text))

    /** A picture that has [text] as a code. */
    private fun ticket(text: String): Intent {
        val code = CodeImages.encode(text, "QR_CODE").getOrThrow()
        val bits = BandCodes.bits(code.width, code.height, code.hex)
        val image = Bitmap.createBitmap(code.width * 10, code.height * 10, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image).apply { drawColor(Color.WHITE) }
        val black = Paint().apply { color = Color.BLACK }
        for (y in 0 until code.height) for (x in 0 until code.width) if (bits[x, y]) canvas.drawRect(x * 10f, y * 10f, x * 10f + 10, y * 10f + 10, black)
        val file = File(app.cacheDir, "$text.png")
        file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return share(Intent().setType("image/png").putExtra(Intent.EXTRA_STREAM, Uri.fromFile(file)))
    }

    private fun list() = inFront().single { SemanticsProperties.VerticalScrollAxisRange in it.config && SemanticsActions.ScrollBy in it.config }

    /** How far down the page in front was moved: 0 at its top. */
    private fun moved(): Float = list().config[SemanticsProperties.VerticalScrollAxisRange].value()

    /** Moves it down as far as it goes. The window has to be a low one: on a tall one every card fits. */
    private fun down() {
        list().config[SemanticsActions.ScrollBy].action?.invoke(0f, 10_000f)
        settle(300)
        assertTrue("every card fits, which proves nothing", moved() > 0)
    }

    private fun assertAtTheTop(what: String) {
        val there = await { moved() == 0f }
        assertTrue("$what: ${moved()} from the top, ${inSight().take(20)}", there)
    }

    /** With the lock of the app on, as a phone that has a screen lock lets it be. */
    private fun locks(then: () -> Unit) {
        app.getSharedPreferences("sensitive_lock", Context.MODE_PRIVATE).edit().putBoolean("enabled", true).commit()
        Shadow.extract<ShadowBiometricManager>(app.getSystemService(BiometricManager::class.java)).setCanAuthenticate(true)
        try {
            then()
        } finally {
            unlock()
        }
    }

    private fun unlock() {
        SensitiveLock.setEnabled(activity, false)
        settle(600)
    }

    private fun nights() {
        for (back in 0L..20) night(back, "23:00" to if (back == 0L) "06:10" else "06:40")
    }

    @Test
    fun `the page a notice asks for is in front of what was left open on a tab`() {
        nights()
        val left = listOf(
            Tab.TODAY to listOf("Editar"), Tab.TODAY to listOf("Ver o dia por momentos", "Como ler a fita"), Tab.TODAY to listOf(PATTERN),
            Tab.TRENDS to listOf("Ver em texto"), Tab.WORKOUTS to listOf("Começar"), Tab.BAND to listOf("Você e suas metas", "Metas diárias"),
        )
        val wrong = left.mapNotNull { (tab, buttons) ->
            open()
            go(tab)
            buttons.forEach(::tap)
            assertInFront("$tab, $buttons", "Alça do painel")
            val before = inSight().take(4)
            openFrom(fastHeart())
            val seen = await { inSight().any { HEART in it } }
            val now = inSight().take(4)
            // Nor does it come back by itself once that page is left.
            back()
            val clear = await { inSight().none { "Alça do painel" in it } }
            dropScreen()
            if (seen && clear) null else "$tab, $buttons ($before): $now, then ${if (clear) "the tab" else "the panel again"}"
        }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
    }

    /** The panel was open when the app went to the background, and comes back with the card it belongs to, once that has read its data. */
    @Test
    fun `it is in front also when Android had closed the app meanwhile`() {
        nights()
        open()
        tap(PATTERN)
        assertInFront("Hoje", "Alça do painel")
        openAgainFrom(fastHeart())
        assertInFront("Hoje made again with its panel open", HEART)
        // The cards of Hoje, under that page, have read theirs by now.
        settle(3_000)
        assertInFront("a while later", HEART)
    }

    @Test
    fun `nor does the calendar of Hoje stay in front of it`() {
        open()
        day()!!.config[SemanticsActions.OnClick].action?.invoke()
        settle(600)
        assertInFront("Hoje", "Cancelar")
        openFrom(fastHeart())
        assertInFront("Hoje with its calendar open", HEART)
    }

    @Test
    fun `the workout under way is in front though Treinos was left with a panel open`() {
        open()
        go(Tab.WORKOUTS)
        tap("Começar")
        assertInFront("Treinos", "Alça do painel")
        openFrom(RouteRequest.intent(app, RouteRequest.LIVE_WORKOUT))
        assertGone("Alça do painel")
    }

    @Test
    fun `a code shared by another app is in front though Controle was left with a panel open`() {
        open()
        go(Tab.BAND)
        tap("Você e suas metas")
        tap("Metas diárias")
        assertInFront("Controle", "Alça do painel")
        openFrom(shared("https://example.com/ingresso"))
        assertInFront("Controle with a panel open", "example.com/ingresso")
        back()
        assertInFront("once the page of the codes is left", "Buscar qualquer ajuste")
        assertGone("Alça do painel")
    }

    @Test
    fun `what is shared takes the place of what was shared before`() {
        open()
        for ((share, text) in listOf(
            shared("https://example.com/ida") to "example.com/ida", shared("https://example.com/volta") to "example.com/volta",
            ticket("ingresso da ida") to "ingresso da ida", ticket("ingresso da volta") to "ingresso da volta",
            shared("https://example.com/fim") to "example.com/fim",
        )) {
            openFrom(share)
            assertInFront("shared", text)
            val alone = await { texts().count { it == "Alça do painel" } == 1 }
            assertTrue("another panel is open under the one with '$text'", alone)
        }
    }

    @Test
    fun `nothing comes in front of the lock`() {
        open()
        locks {
            openFrom(shared("https://example.com/ingresso"), away = Duration.ofMinutes(30))
            assertInFront("shared while locked", LOCKED)
            settle(3_000)
            assertInFront("shared while locked, a while later", LOCKED)
            unlock()
            assertInFront("unlocked", "example.com/ingresso")
        }
    }

    /** What was open is made again with the page, once the page has read its data: after the lock is up. */
    @Test
    fun `nor does a panel that was open when the phone is turned`() {
        nights()
        open()
        tap(PATTERN)
        assertInFront("Hoje", "Alça do painel")
        locks {
            leave()
            ShadowSystemClock.advanceBy(Duration.ofMinutes(30))
            comeBack()
            assertInFront("back after half an hour", LOCKED)
            rotate()
            settle(3_000)
            assertInFront("turned while locked", LOCKED)
            unlock()
            assertInFront("unlocked", "Alça do painel")
        }
    }

    @Test
    fun `a tab that is asked for opens at its top`() {
        lastDays()
        for (back in 0L..30) aWalk(at("08:00", back))
        val ways = mapOf(
            Tab.TODAY to intentOf(ALERT), Tab.WORKOUTS to RouteRequest.intent(app, RouteRequest.LIVE_WORKOUT), Tab.BAND to intentOf(BatteryWidget::class.java),
        )
        for ((tab, intent) in ways) {
            open(height = 640, width = 384)
            go(tab)
            down()
            openFrom(intent)
            assertAtTheTop("$tab, left at its end")
            down()
            go(Route.SettingsSub(SettingsPage.DATA_BACKUPS))
            openFrom(intent)
            val shown = await { navigator.top == null && navigator.tab == tab }
            assertTrue("$tab isn't in front, but ${navigator.top} on ${navigator.tab}", shown)
            assertAtTheTop("$tab, under another page")
            dropScreen()
        }
    }

    @Test
    fun `the widget of the battery opens Controle whole, not on what was searched there`() {
        open()
        go(Tab.BAND)
        type("Buscar qualquer ajuste", "vibração")
        assertGone("Últimas mudanças")
        openFrom(intentOf(BatteryWidget::class.java))
        assertInFront("Controle", "Últimas mudanças")
    }

    @Test
    fun `a panel left open on one tab isn't there when the person comes back to it from the one asked for`() {
        nights()
        open()
        tap(PATTERN)
        assertInFront("Hoje", "Alça do painel")
        openFrom(intentOf(BatteryWidget::class.java))
        assertInFront("the tab asked for", "Buscar qualquer ajuste")
        go(Tab.TODAY)
        // The card it belongs to has read its data by now.
        settle(3_000)
        assertGone("Alça do painel")
    }

    @Test
    fun `a page that is asked for while it is open begins again`() {
        beats()
        open(height = 640, width = 384)
        openFrom(fastHeart())
        assertInFront("the page of the heart", HEART)
        tap("Mês")
        down()
        openFrom(fastHeart())
        assertInFront("left on the month", "Hoje")
        assertAtTheTop("left on the month")
        back()
        assertTrue("there were two of them: ${inSight().take(20)}", await { day() != null })
    }

    /** What is asked for is already in front, with something of the person's in it. */
    @Test
    fun `an exercise not saved yet isn't begun again`() {
        open()
        openFrom(RouteRequest.intent(app, RouteRequest.BREATHING))
        // Its minutes go by at once here, as every frame of an animation does.
        tap("Começar")
        assertInFront("the exercise", "Não salvar")
        openFrom(RouteRequest.intent(app, RouteRequest.BREATHING))
        assertInFront("asked for again", "Não salvar")
    }

    @Test
    fun `the end of a rest opens its session, which keeps what was being written in it`() {
        val start = System.currentTimeMillis() / 1000 - 100
        app.putSession(start - 7 * 86_400, "Terra" to "5x100")
        app.putSession(start, "Supino reto" to "8x60")
        open()
        runBlocking { app.features.rests.ring(RestAlert.Rest(start, start, 0)) }
        val told = intentOf(REST)
        openFrom(told)
        assertInFront("the session", "1. 8 × 60 kg")
        type("Exercício", "Supino incl")
        openFrom(told)
        settle(600)
        assertEquals("what was being written", "Supino incl", typed("Exercício"))
        back()
        assertTrue("there were two of them: ${inSight().take(20)}", await { day() != null })
    }

    @Test
    fun `the notice of a fast heart opens on the day it tells of`() {
        open()
        repeat(3) { tap("Dia anterior") }
        val before = words(day()!!)
        openFrom(fastHeart())
        assertInFront("Hoje left on $before", HEART)
        assertInFront("Hoje left on $before", "Hoje")
        tap("Dia anterior")
        assertInFront("a day back", "Ontem")
        openFrom(fastHeart())
        assertInFront("its own page, left on yesterday", "Hoje")
    }

    @Test
    fun `the notices of the morning open the night they tell of`() {
        nights()
        MorningNotification.setEnabled(app, true)
        MorningNotification.maybeNotifyLatestNight(app, store)
        SleepBriefing.setEnabled(app, true)
        SleepBriefing.deliver(app)
        for (id in listOf(MORNING, BRIEFING)) {
            open()
            go(Route.SettingsSub(SettingsPage.DATA_BACKUPS))
            openFrom(intentOf(id))
            assertInFront("notice $id", "Sono")
            assertInFront("notice $id", "7h 10m")
            tap("Dia anterior")
            assertInFront("the night before", "7h 40m")
            openFrom(intentOf(id))
            assertInFront("notice $id, the page left on another night", "7h 10m")
            dropScreen()
        }
    }

    /** The band can bring a night hours after it ended, and the notice of the one before may still be there. */
    @Test
    fun `a notice of the morning left there keeps its night`() {
        for (back in 2L..20) night(back, "23:00" to "06:40")
        night(1, "01:20" to "10:30")
        MorningNotification.setEnabled(app, true)
        MorningNotification.maybeNotifyLatestNight(app, store)
        // As it is now: the app may still be at its first tasks in the background, and one that ends once the next night is here has it put that one in its place.
        val yesterdays = Intent(intentOf(MORNING))
        night(0, "23:00" to "06:10")
        SleepBriefing.setEnabled(app, true)
        SleepBriefing.deliver(app)
        // Android would take two with one number for the same, and the one made last would say for both which night to open.
        assertNotEquals(tapOn(MORNING), tapOn(BRIEFING))
        open()
        openFrom(yesterdays)
        assertInFront("yesterday's, with another night here by now", "9h 10m")
        openFrom(intentOf(BRIEFING))
        assertInFront("today's", "7h 10m")
        // Tomorrow another night will be the newest one.
        try {
            RouteRequest.take(intentOf(BRIEFING))
            assertEquals(Route.Sleep(LocalDate.now()), RouteRequest.pending.value)
        } finally {
            RouteRequest.consume()
        }
    }

    private fun drawing(): Set<Job> = HomeWidgets.scope.coroutineContext.job.children.toSet()

    /** A widget drawn when the night that ended yesterday was the last one, and since then another one has come. */
    private fun widgetOfYesterday(id: Int? = null): Int {
        for (back in 2L..20) night(back, "23:00" to "06:40")
        night(1, "22:00" to "07:10")
        val always = drawing()
        HomeWidgets.setShowsSleep(app, true)
        val widget = generateSequence { put(SleepWidget::class.java) }.first { id == null || it == id }
        // The app draws them in the background as well. Late, that would be with the night that comes next.
        runBlocking { (drawing() - always).joinAll() }
        HomeWidgets.draw(app, SleepWidget::class.java, intArrayOf(widget))
        night(0, "23:00" to "06:10")
        return widget
    }

    @Test
    fun `the widget of sleep opens the night it shows`() {
        val widget = widgetOfYesterday()
        val asDrawn = intentOfWidget(widget)
        open()
        go(Tab.BAND)
        openFrom(asDrawn)
        assertInFront("not drawn again since the last night came", "Sono")
        assertInFront("not drawn again since the last night came", "9h 10m")
        openFrom(intentOf(SleepWidget::class.java, widget))
        assertInFront("drawn again", "7h 10m")
    }

    /** To Android the two are one and the same when their numbers are, and the last one made says for both which night to open. */
    @Test
    fun `a widget with the number of a notice keeps its night`() {
        val widget = widgetOfYesterday(BRIEFING)
        SleepBriefing.setEnabled(app, true)
        SleepBriefing.deliver(app)
        val asDrawn = intentOfWidget(widget)
        open()
        openFrom(intentOf(BRIEFING))
        assertInFront("the notice", "7h 10m")
        openFrom(asDrawn)
        assertInFront("the widget", "9h 10m")
    }

    /** Two of them can come before the app is through with its first steps, which nothing asked for from outside interrupts. */
    @Test
    fun `the last thing asked for counts`() {
        val asked = { RouteRequest.tab.value to RouteRequest.pending.value }
        val none: Pair<Tab?, Route?> = null to null
        try {
            for ((action, wanted) in listOf<Pair<String?, Pair<Tab?, Route?>>>(
                null to none, RouteRequest.DISCOVERIES to (null to Route.Discoveries), RouteRequest.BAND to (Tab.BAND to null), null to (Tab.BAND to null),
                RouteRequest.SLEEP to (null to Route.Sleep()), RouteRequest.TODAY to (Tab.TODAY to null),
                RouteRequest.PRESSURE to (null to Route.OtherAppMetric("pressure")), RouteRequest.SCALE to (null to Route.Omron(OmronModel.SCALE)),
                RouteRequest.MONITOR to (null to Route.Omron(OmronModel.PRESSURE)),
            )) {
                RouteRequest.take(RouteRequest.intent(app, action))
                assertEquals("after $action", wanted, asked())
            }
        } finally {
            RouteRequest.consume()
        }
        assertEquals(none, asked())
    }

    /** Any app can ask for one of these pages, with any number for a day. */
    @Test
    fun `a day that can't be is left out`() {
        val today = LocalDate.now()
        val asked = RouteRequest.intent(app, RouteRequest.HEART, today)
        val day = asked.extras!!.keySet().single()
        try {
            for ((number, wanted) in listOf(
                today.toEpochDay() to today, 0L to LocalDate.EPOCH, today.toEpochDay() + 1 to null, Long.MAX_VALUE to null, -2L to null, Long.MIN_VALUE to null,
            )) {
                RouteRequest.take(Intent(asked).putExtra(day, number))
                assertEquals("day $number", Route.MetricDetail(Metric.HEART_RATE, wanted), RouteRequest.pending.value)
            }
        } finally {
            RouteRequest.consume()
        }
    }

    @Test
    fun `the widget of the battery opens the band's page`() {
        open()
        go(Route.SettingsSub(SettingsPage.DATA_BACKUPS))
        openFrom(intentOf(BatteryWidget::class.java))
        assertInFront("the widget of the battery", "Buscar qualquer ajuste")
    }

    private fun offset() = ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds

    /** Two days with the pulse at rest well over the usual one, and the alert that tells it. */
    private fun lastDays() {
        nights()
        for (back in 40L downTo 0) store.putSummary(DailySummary(at("00:00", back), offset(), restingHr = if (back < 2) 70 else 54 + (back % 3).toInt()), at("08:00", back))
        PersonalAlertNotifier.change(app) { PersonalAlertNotifier.Choices(PersonalAlerts.Kind.entries.toSet(), days = 2) }
        PersonalAlertNotifier.check(app, store)
    }

    /** A month of what the heart did. */
    private fun beats() {
        for (back in 30L downTo 0) store.putSummary(DailySummary(at("00:00", back), offset(), restingHr = 55, maxHr = 130, minHr = 50, avgHr = 72), at("08:00", back))
    }

    private fun aWalk(at: Long) = store.putWorkout(
        HealthStore.Workout(
            start = at, end = at + 1_800, tz = offset(), sport = 2, fileSubtype = 22, durationS = 1_800, distanceM = 2_000, kcal = 120, avgHr = 100,
            maxHr = 120, minHr = 80, steps = null, avgPaceS = null, avgCadence = null, ascentM = null, descentM = null, load = null, effect = null,
        ),
        null,
    )

    @Test
    fun `an alert about the last days opens Hoje on today`() {
        lastDays()
        open()
        repeat(3) { tap("Dia anterior") }
        go(Tab.BAND)
        openFrom(intentOf(ALERT))
        val there = await { day()?.let(::words) == "Hoje" }
        assertTrue("on ${day()?.let(::words)}: ${inSight().take(20)}", there)
    }

    @Test
    fun `there is one app, whatever opens it`() {
        nights()
        val icon = app.packageManager.getLaunchIntentForPackage(app.packageName)!!
        app.features.find.onBand(Incoming.FindPhone(start = true))
        val ringing = intentOf(RINGING)
        app.features.find.onBand(Incoming.FindPhone(start = false))
        MorningNotification.setEnabled(app, true)
        MorningNotification.maybeNotifyLatestNight(app, store)
        val ways = mapOf(
            "icon" to icon, "notice of the morning" to intentOf(MORNING), "fast heart" to fastHeart(), "the band looks for the phone" to ringing,
            "widget of sleep" to intentOf(SleepWidget::class.java), "widget of the battery" to intentOf(BatteryWidget::class.java),
            "shared text" to shared("https://example.com/ingresso"),
        )
        val wrong = mutableListOf<String>()
        for (first in listOf("icon", "notice of the morning")) {
            open(by = ways.getValue(first))
            for ((name, intent) in ways) runCatching { openFrom(intent) }.onFailure { e ->
                wrong += "opened by $first, then $name: ${e.message}"
                comeBack()
            }
            dropScreen()
        }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
    }

    /** Android puts each one in front of the whole app, whatever it belongs to. */
    @Test
    fun `every window of the app is one that gives way`() {
        val raw = Regex("""import androidx\.compose\.(ui\.window|material3)\.(\w*Dialog|\w*BottomSheet|\w*Popup|\w*Menu)\b""")
        val alone = File("src/main/kotlin").walk().filter { it.extension == "kt" }.filter { file -> file.readText().let { raw in it && "OwnWindow" !in it } }
        // The lock itself, and a menu that goes with the sheet it is in.
        assertEquals(setOf("SensitiveLockUi.kt", "QrAddSheet.kt"), alone.map { it.name }.toSet())
    }

    @Test
    fun `an old notice isn't opened again by going back to the app from Android's list of recent ones`() {
        open(by = fastHeart().addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY))
        val there = await { day() != null }
        assertTrue("${inSight().take(20)}", there)
    }
}
