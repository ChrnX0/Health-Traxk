package club.touchtech.openmemeband.ui

import android.app.Notification
import android.os.Process
import android.service.notification.StatusBarNotification
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.BandMinute
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.data.SimulatedBand.Counters
import club.touchtech.openmemeband.data.SimulatedBand.Telling
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandNotificationListener
import club.touchtech.openmemeband.health.workoutsIn
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/**
 * Someone who does things in no order at all, while the link comes and goes. After each of them the screen, the notification, the
 * widget and the wrist have to agree. A failure tells everything that was done, in order; the same number does it all again.
 */
class RandomUseTest : RealUse() {
    private class Act(val name: String, val weight: Int, val can: () -> Boolean = { true }, val run: () -> Unit)

    private lateinit var random: Random
    private val done = mutableListOf<String>()
    private var day = LocalDate.now()
    private var stepsBefore: Int? = null

    /** The steps that came minute by minute since a midnight in here, after each walk: what the app has of them is as old as its last sync. */
    private val byMinute = mutableSetOf<String>()

    /** In reach, on the screen, and what is open on it. */
    private var near = true
    private var looking = true
    private var tab = "Hoje"
    private var page: Metric? = null

    /** What the app can know of the workout: a band out of reach tells nobody that it began, paused or went on. */
    private var knows = false
    private var knowsPause = false
    private var unsure = false
    private var finished = 0

    /** The only alarm that is on. It can be changed on the wrist, and the band tells nobody. */
    private var alarm = LocalTime.of(6, 30)

    /** How full the band was when the app had to ask for it last. It also asks now and then by itself, and until the next time the level only goes down. */
    private var told = 0

    /** The messages in the phone's shade, and by their number what the wrist has to show and what still waits for it. */
    private val inShade = linkedMapOf<Int, StatusBarNotification>()
    private val onWrist = linkedMapOf<Int, String>()
    private val waiting = linkedMapOf<Int, String>()
    private var messages = 0
    private var listener: BandNotificationListener? = null

    private val health get() = app.features.health
    private val linked get() = app.bandManager.link.value is LinkState.Connected
    private val charging get() = band.battery.charging == true
    private fun now() = Instant.now().epochSecond
    private fun grouped(n: Int) = String.format(Locale.forLanguageTag("pt-BR"), "%,d", n)

    private fun pulse(bpm: Int) {
        band.counters = band.counters.copy(heartRate = bpm)
        if (bpm > 0) band.memory.add(now(), BandMinute(heartRate = bpm))
    }

    private fun walk(steps: Int) {
        band.memory.add(now(), BandMinute(steps = steps, kcal = steps / 25, meters = steps * 7 / 10))
        band.counters = band.counters.copy(steps = band.counters.steps + steps, kcal = band.counters.kcal + steps / 25)
    }

    /** A new message, or with the number of one that is there, another line in that chat. */
    @Suppress("DEPRECATION") // the only public constructor
    private fun messageComes(id: Int = messages + 1) {
        messages++
        val text = "mensagem $messages"
        val n = Notification.Builder(app, "c").setContentTitle("Ana").setContentText(text).build()
        val sbn = StatusBarNotification(CHAT, CHAT, id, null, 1000, 0, 0, n, Process.myUserHandle(), System.currentTimeMillis())
        inShade[id] = sbn
        listener?.let {
            it.cancelNotification(sbn.key) // the older text gives way
            shadowOf(it).addActiveNotification(sbn)
            it.onNotificationPosted(sbn)
        }
        if (near && listener != null) {
            onWrist[id] = text
        } else {
            waiting -= id
            waiting[id] = text
            while (waiting.size > 5) waiting -= waiting.keys.first()
        }
    }

    private fun messageRead(id: Int) {
        val sbn = inShade.remove(id)
        onWrist -= id
        waiting -= id
        listener?.let {
            it.cancelNotification(sbn!!.key)
            it.onNotificationRemoved(sbn)
        }
    }

    private fun listen() {
        listener = Robolectric.setupService(BandNotificationListener::class.java).also { l ->
            inShade.values.forEach { shadowOf(l).addActiveNotification(it) }
            l.onListenerConnected()
        }
    }

    private fun arrives() {
        near = true
        onWrist += waiting
        waiting.clear()
        told = band.battery.levelPercent
        band.turnOn()
    }

    private val acts = listOf(
        Act("walks", 6, { !charging }) { walk(random.nextInt(10, 300)) },
        Act("other pulse", 6, { !charging }) { pulse(random.nextInt(50, 170)) },
        Act("off the wrist", 1, { band.counters.heartRate > 0 && band.exercise == null }) { pulse(0) },
        Act("walks away", 4, { near }) {
            near = false
            band.carryAway(noticedAfterMs = random.nextLong(100, 3_000))
        },
        Act("walks away as a message comes", 1, { near }) {
            near = false
            band.carryAway(noticedAfterMs = random.nextLong(100, 3_000))
            messageComes()
        },
        Act("comes near", 8, { !near }) { arrives() },
        Act("starts a workout", 3, { band.exercise == null && band.counters.heartRate > 0 }) {
            band.startWorkout(STRENGTH, if (random.nextInt(4) == 0) Telling.NO_PULSE else Telling.NUMBERS)
            knows = near && linked
            unsure = !knows
            knowsPause = false
        },
        Act("pauses", 3, { band.exercise?.paused == false }) {
            counted()
            band.pauseWorkout()
            if (near && linked) knowsPause = true else unsure = true
        },
        Act("goes on", 4, { band.exercise?.paused == true }) {
            band.resumeWorkout()
            if (near && linked) knowsPause = false else unsure = true
        },
        Act("finishes", 3, { band.exercise != null }) {
            counted()
            band.finishWorkout()
            finished++
            if (near && linked) knows = false else unsure = true
            knowsPause = false
        },
        Act("the battery goes down", 2) { band.battery = band.battery.copy(levelPercent = (band.battery.levelPercent - random.nextInt(1, 9)).coerceAtLeast(3)) },
        Act("on or off the charger", 1, { near && band.exercise == null }) {
            pulse(0)
            told = band.battery.levelPercent
            band.charge(!charging)
        },
        // With Controle open it takes up to a minute to show there: longer than a check waits.
        Act("changes the alarm on the wrist", 2, { !near || !looking || tab != "Controle" }) {
            alarm = LocalTime.of(random.nextInt(24), random.nextInt(60))
            band.alarms[0] = 1 to SimulatedBand.alarm(alarm.hour, alarm.minute, on = true)
        },
        Act("a message comes", 4) { messageComes() },
        Act("a chat goes on", 2, { inShade.isNotEmpty() }) { messageComes(inShade.keys.random(random)) },
        Act("a message is read", 4, { inShade.isNotEmpty() }) { messageRead(inShade.keys.random(random)) },
        Act("a message is cleared on the wrist", 2, { near && linked && onWrist.isNotEmpty() }) {
            val (id, text) = onWrist.entries.random(random)
            band.clear(band.notices.entries.single { it.value.body == text }.key)
            onWrist -= id
            inShade -= id
        },
        Act("puts the phone away", 2, { looking }) {
            looking = false
            leave()
        },
        Act("takes the phone", 6, { !looking }) {
            looking = true
            comeBack()
        },
        Act("opens a tab", 5, { looking && page == null }) {
            tab = listOf("Hoje", "Treinos", "Histórico", "Controle").random(random)
            // At the foot of the screen: on Hoje the day itself is called "Hoje" too, and opens the calendar.
            find(tab, ::inFront) { SemanticsProperties.Selected in it.config }.config[SemanticsActions.OnClick].action?.invoke()
            settle(600)
        },
        Act("opens a page", 3, { looking && page == null }) { page = listOf(Metric.HEART_RATE, Metric.STEPS).random(random).also { go(Route.MetricDetail(it)) } },
        Act("goes back", 5, { looking && page != null }) {
            page = null
            back()
        },
        Act("turns the phone", 1, { looking }) { rotate() },
        Act("syncs", 2, { near && linked }) { health.syncer.sync(background = false) },
        Act("time goes by", 3) { settle(random.nextLong(1_000, 12_000)) },
        Act("Android closes the app", 1) {
            listener?.onListenerDisconnected()
            listener = null
            closedByAndroid(away = random.nextLong(2, 60))
            if (!near) unsure = true
            if (random.nextBoolean()) messageComes()
            if (random.nextBoolean() && inShade.isNotEmpty()) messageRead(inShade.keys.random(random))
            if (near) {
                onWrist += waiting
                waiting.clear()
                told = band.battery.levelPercent
            }
            listen()
            open()
            looking = true
            tab = "Hoje"
            page = null
        },
    )

    /**
     * Two seconds of the workout are on the band. It names a workout's file by the second it began: two in the same second would share it.
     * Waited for, and not a condition: how much of it a slow computer has by then would draw other acts there.
     */
    private fun counted() = assertTrue("the band counts no workout", await { band.exercise!!.pulse.size > 1 })

    /** A new day, on the band's clock too. */
    private fun midnight() {
        val today = LocalDate.now()
        if (today != day) {
            day = today
            stepsBefore = band.counters.steps
            band.counters = Counters(heartRate = band.counters.heartRate)
            done += "  a new day"
        }
        if (stepsBefore != null) byMinute += grouped(band.memory.on(day).values.sumOf { it.steps })
    }

    /** What doesn't fit together right now. */
    private fun problems(): List<String> = buildList {
        midnight()
        runServices()
        if (linked != near) add("the link is ${app.bandManager.link.value}")
        if (!linked && near) return@buildList
        val shade = shade()
        val e = band.exercise
        // The text has the sport where the title has no room for it. It is only "Treino" when it began out of reach: the band doesn't say again which one it is.
        val workout = shade.filter { "Treino" in it }
        if (shade.size != 1) add("${shade.size} notifications")
        val bpm = band.counters.heartRate
        val steps = band.counters.steps
        if (e != null && knows && !unsure) {
            when {
                workout.size != 1 -> add("no notification of the workout")
                !near -> if ("Sem contato" !in workout[0]) add("the notification still has contact")
                knowsPause -> if ("Pausado" !in workout[0]) add("the notification isn't paused")
                "Pausado" in workout[0] || "Sem contato" in workout[0] -> add("the notification stands still")
                e.telling == Telling.NUMBERS && "$bpm bpm" !in workout[0] -> add("the notification hasn't $bpm bpm")
            }
        }
        if (e == null && near && workout.isNotEmpty()) add("the workout is over and still in the notification")
        if (near) {
            val wrist = band.notices.values.map { it.body }.sorted()
            if (wrist != onWrist.values.sorted()) add("the wrist shows $wrist, not ${onWrist.values}")
        }
        val there = listener?.activeNotifications.orEmpty().map { it.id }.toSet()
        if (there != inShade.keys) add("the phone shows messages $there, not ${inShade.keys}")
        val level = Regex("\\d+%")
        val inWidget = level.find(widget())?.value
        val batteries = listOf(inWidget) + (if (near) listOf(shade.firstNotNullOfOrNull { level.find(it)?.value }) else emptyList())
        if (batteries.any { it != inWidget } || inWidget?.dropLast(1)?.toInt() !in band.battery.levelPercent..told) add("the batteries are $batteries, not from ${band.battery.levelPercent}% to $told%")
        if (!looking) return@buildList
        val texts = texts()
        fun has(text: String) = texts.any { text in it }
        // A day that began in here is less than two minutes old. A count that the app didn't see start over may still be of the day before then:
        // it shows none, or what came minute by minute. Midnight falls inside a minute in here, and the steps of that one are still yesterday's.
        val young = stepsBefore != null
        when {
            page == Metric.HEART_RATE -> {
                if (near && bpm > 0 && !(has("ao vivo da pulseira") && has("$bpm"))) add("the heart page hasn't $bpm live")
                if ((!near || bpm == 0) && has("ao vivo da pulseira")) add("the heart page has a live pulse")
            }
            page == Metric.STEPS -> if (near && !has(grouped(steps)) && byMinute.none { it != "0" && it in texts } && !((young || steps == 0) && has("Sem registros neste dia"))) add("the steps page hasn't $steps steps")
            tab == "Hoje" -> {
                if (!has("$inWidget")) add("Hoje has no battery at $inWidget")
                val live = texts.firstOrNull { "Ao vivo" in it }?.let { Regex("Ao vivo (\\d+) bpm").find(it)?.groupValues?.get(1)?.toInt() }
                if (near && bpm > 0 && live != bpm) add("Hoje's live pulse is $live, not $bpm")
                if ((!near || bpm == 0) && live != null) add("Hoje has a live pulse of $live")
                if (near && !has(grouped(steps)) && !(young && (!has("Passos até agora") || byMinute.any { has("Passos até agora $it") }))) add("Hoje hasn't $steps steps")
                stepsBefore?.let { if (it != steps && it > 999 && has("Passos até agora ${grouped(it)}")) add("Hoje still has yesterday's $it steps") }
            }
            tab == "Controle" -> if (near && "$alarm" !in row("Alarmes")) add("Controle says ${row("Alarmes")}, not the alarm at $alarm")
            tab == "Histórico" -> if (near && steps > 0 && !has(grouped(steps)) && !young) add("Histórico hasn't $steps steps")
            tab == "Treinos" -> {
                val card = when {
                    "AO VIVO" in texts -> "live"
                    "SEM CONTATO" in texts -> "lost"
                    else -> null
                }
                val said = when {
                    workout.isEmpty() -> null
                    "Sem contato" in workout[0] -> "lost"
                    else -> "live"
                }
                if (card != said) add("the card is $card and the notification $said")
                val paused = workout.any { "Pausado" in it }
                if (card == "live" && ("Em pausa" in texts) != paused) add("the card and the notification don't agree on the pause")
            }
        }
    }

    private fun check() {
        val since = System.nanoTime()
        // The app's clock is far ahead by the time this gives up, and a workout out of reach is long forgotten then: the end alone tells the wrong story.
        val wrong = linkedMapOf<List<String>, List<String>>()
        val fine = await { problems().also { if (it.isNotEmpty()) wrong.getOrPut(it, ::shade) }.isEmpty() }
        val took = (System.nanoTime() - since) / 1_000_000_000.0
        done += "  %.1f s".format(took)
        val now = "screen ${texts()}\nshade ${shade()}\nwidget ${widget()}\nband ${band.counters} ${band.battery} ${band.exercise?.paused}"
        assertTrue("${problems()}\nafter\n${done.joinToString("\n")}\nbefore that ${wrong.entries.joinToString("\n") { "${it.key} with the shade ${it.value}" }}\n$now", fine)
    }

    /** Does as many [acts] as asked, the last [tomorrow] of them after midnight. The same [seed] does the same ones, on any computer. */
    private fun live(seed: Int, acts: Int, tomorrow: Int = 0) {
        random = Random(seed)
        if (tomorrow == 0) atHour(14) else atHour(23, 50)
        day = LocalDate.now()
        band.memory.add(now() - 1_800, BandMinute(steps = 3_900, kcal = 156, meters = 2_700, heartRate = 74))
        band.counters = Counters(3_900, 156, 74, 5)
        told = band.battery.levelPercent
        use()
        app.features.update { it.copy(notificationsOn = true, allowedApps = setOf(CHAT)) }
        assertTrue(await { app.features.state.value.notificationsOn })
        listen()
        check()
        for (left in acts downTo 1) {
            if (left == tomorrow) almostMidnight()
            val can = this.acts.filter { it.can() }
            var at = random.nextInt(can.sumOf { it.weight })
            val act = can.first { a -> (at < a.weight).also { at -= a.weight } }
            done += "${LocalTime.now().withNano(0)} ${act.name}, near $near, looking $looking at ${page ?: tab}, workout ${band.exercise?.paused}, ${band.counters}"
            runCatching(act.run).onFailure { throw AssertionError("${it.message}\nafter\n${done.joinToString("\n")}", it) }
            // Once in contact again with nothing going on, there is nothing left to be unsure of.
            if (near && band.exercise == null) {
                unsure = false
                knows = false
            }
            check()
        }
        println("seed $seed\n${done.joinToString("\n")}")
        if (!near) {
            arrives()
            check()
        }
        band.exercise?.let { e ->
            assertTrue(await { e.pulse.isNotEmpty() }) // a workout of no time at all has nothing to write down
            val last = band.finishWorkout()
            finished++
            // The band has its files some seconds after the end. Of a workout that began away from the phone the app isn't told that it ended, so the one pass below would come too early.
            assertTrue("the last workout has no file", await { listOf(true, false).flatMap(band.memory::listed).any { it.id.timestamp == last.start } })
        }
        val before = health.syncer.status.value.lastSyncMillis
        // Asked once: with a pass under way, as when the band has just come back, one more follows it. Asking until it says yes would ask for one more each time, without end.
        health.syncer.sync(background = false)
        assertTrue("no sync came", await { health.syncer.status.value.lastSyncMillis != before })
        assertTrue("$finished workouts, stored ${health.store.workoutsIn(0, Long.MAX_VALUE)}", await { health.store.workoutsIn(0, Long.MAX_VALUE).size == finished })
    }

    @Test
    fun `an afternoon of things in no order`() = live(seed = 8, acts = 25)

    @Test
    fun `a midnight of things in no order`() = live(seed = 5001, acts = 50, tomorrow = 25)

    @After
    fun stopListening() {
        listener?.onListenerDisconnected()
    }

    private companion object {
        const val STRENGTH = 308
        const val CHAT = "chat.app"
    }
}
