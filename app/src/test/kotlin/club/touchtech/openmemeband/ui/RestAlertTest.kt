package club.touchtech.openmemeband.ui

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.RestAlert
import club.touchtech.openmemeband.health.RestTimesStore
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.health.TraxkNotes
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.ui.nav.Route
import java.time.Duration
import java.util.concurrent.ExecutorService
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers

/** Whoever rests with the phone on the floor and its screen off is told when the rest is over, on the phone and on the wrist, and what comes next. */
class RestAlertTest : RealUse() {
    private val start = System.currentTimeMillis() / 1000
    private val lastWeek = start - 7 * 86_400
    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java))

    private fun session(at: Long = start) {
        if (app.bandManager.link.value !is LinkState.Connected) use()
        go(Route.StrengthSession(at))
    }

    private fun set(exercise: String) {
        type("Exercício", exercise)
        tap("Adicionar série")
    }

    /** What wakes the phone up once the rest is over. */
    private fun alarm(): ShadowAlarmManager.ScheduledAlarm? =
        alarms.scheduledAlarms.singleOrNull { shadowOf(it.operation).savedIntent.component?.className == RestAlert.Receiver::class.java.name }

    /** The alarm comes [seconds] after the set, or a little less from now: to write it down and to look took a moment. It comes with the phone asleep too. */
    private fun assertRests(seconds: Int) {
        fun left() = alarm()?.let { (it.triggerAtMs - SystemClock.elapsedRealtime()) / 1000 }
        assertTrue("rests for ${left()} seconds and not $seconds", await { left()?.let { it in seconds - 20L..seconds } == true })
        assertTrue("waits for the phone to be picked up", alarm()!!.run { type == AlarmManager.ELAPSED_REALTIME_WAKEUP && isAllowWhileIdle })
    }

    private fun assertNoRest() = assertTrue("something would still wake the phone up", await { alarm() == null })

    /** The rest goes by with the phone asleep, and its alarm rings. */
    private fun over() = ring(::alarm)

    /** The miniapp sends a set as soon as it is noted, or once the phone is near again: one done at [at], in the workout that it began at [began]. */
    private fun setOnWrist(began: Long = start, at: Long = System.currentTimeMillis() / 1000) =
        TraxkNotes.take(app, JSONArray("""[{"i":"$at","k":"set","st":$began,"at":$at,"x":"Supino reto","r":8,"w":60}]"""))

    private fun onPhone() = shade().filter { it.startsWith(OVER) }

    private fun onWrist() = band.notices.values.filter { it.app == app.packageName }.map { "${it.title} | ${it.body}".replace('\u00a0', ' ') }

    private fun buzzes() = band.commands.count { it == "7/0" }

    /** The wrist is told after the phone. */
    private fun assertTold(next: String, phone: Boolean = true, wrist: Boolean = true) {
        val said = listOf("$OVER | $next")
        await { (if (wrist) onWrist() else onPhone()) == said }
        assertEquals("on the wrist", if (wrist) said else emptyList<String>(), onWrist())
        assertEquals("on the phone", if (phone) said else emptyList<String>(), onPhone())
    }

    private fun assertNothingTold() {
        settle(1_500)
        assertEquals(emptyList<String>(), onPhone() + onWrist())
        assertEquals("told and taken back", 0, buzzes())
    }

    private fun assertTakenBack() = assertTrue("still there: ${onPhone()}, ${onWrist()}", await { (onPhone() + onWrist()).isEmpty() })

    @Test
    fun `with the phone put away, both tell that the rest is over and what comes next`() {
        app.putSession(lastWeek, "Supino reto" to "w12x20 w8x40 8x60", "Barra fixa" to "8")
        session()
        set("Supino reto")
        val next = listOf("Supino reto, aquecimento: 8 × 40 kg", "Supino reto: 8 × 60 kg", "Barra fixa: 8 × peso do corpo")
        next.forEachIndexed { i, says ->
            if (i > 0) tap("Adicionar série")
            assertRests(90)
            leave()
            over()
            assertTold(says)
            assertEquals("buzzes on the wrist", i + 1, buzzes())
            comeBack()
        }
    }

    /** Who trains may be hearing music, and others are around. */
    @Test
    fun `the phone shakes without a sound, and says for how long the rest goes on`() {
        session()
        set("Supino reto")
        assertRests(90)
        leave()
        over()
        assertTold("Supino reto: 10 × peso do corpo")
        val notices = app.getSystemService(NotificationManager::class.java)
        val notice = shadowOf(notices).allNotifications.single { it.extras.getCharSequence(Notification.EXTRA_TITLE).toString() == OVER }
        val channel = notices.getNotificationChannel(notice.channelId)
        assertEquals(listOf(NotificationManager.IMPORTANCE_HIGH, null, true), listOf(channel.importance, channel.sound, channel.shouldVibrate()))
        val since = StrengthLogStore.sessions(app).single().end
        assertEquals("counts from the set", since * 1000, notice.`when`)
        assertTrue("doesn't count", notice.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        val left = (notice.timeoutAfter + System.currentTimeMillis()) / 1000 - since
        assertTrue("stays for $left seconds after the set", left in StrengthLog.MAX_REST_S - 2..StrengthLog.MAX_REST_S + 20)
    }

    @Test
    fun `whoever looks at the session needs no notice on the phone`() {
        session()
        set("Supino reto")
        assertRests(90)
        over()
        assertTold("Supino reto: 10 × peso do corpo", phone = false)
        go(Route.StrengthLog)
        assertEquals("told again", 1, buzzes())
        back()
        tap("Adicionar série")
        assertRests(90)
        go(Route.StrengthLog)
        over()
        assertTold("Supino reto: 10 × peso do corpo")
        assertEquals("two that say the same are two", 2, buzzes())
    }

    @Test
    fun `who comes back to the session finds it told no more`() {
        app.putSession(lastWeek, "Terra" to "5x100")
        session()
        set("Supino reto")
        assertRests(90)
        go(Route.StrengthLog)
        over()
        assertTold("Supino reto: 10 × peso do corpo")
        session(lastWeek)
        assertSees("1. 5 × 100 kg")
        settle(600)
        assertTold("Supino reto: 10 × peso do corpo")
        session()
        assertTakenBack()
    }

    @Test
    fun `a set noted on the wrist ends the rest, for the wrist counts the next one by itself`() {
        session()
        set("Supino reto")
        assertRests(90)
        setOnWrist()
        assertNoRest()
        assertNothingTold()
    }

    @Test
    fun `a set noted on the wrist takes away what was told`() {
        session()
        set("Supino reto")
        assertRests(90)
        leave()
        over()
        assertTold("Supino reto: 10 × peso do corpo")
        setOnWrist()
        assertTakenBack()
    }

    /** The session then began earlier than the phone knew, and what comes next is still the set after the one of the phone. */
    @Test
    fun `a set that the wrist noted before that of the phone, and that comes late, leaves the rest as it is`() {
        session()
        set("Barra fixa")
        assertRests(90)
        setOnWrist(began = start - 900, at = start - 600)
        assertSees("1. 8 × 60 kg")
        assertEquals("the session began on the wrist", start - 900, StrengthLogStore.sessions(app).single().start)
        assertRests(90)
        over()
        assertTold("Barra fixa: 10 × peso do corpo", phone = false)
    }

    @Test
    fun `the rest goes on in the session that its own was joined with`() {
        app.putSession(start - 3_600, "Terra" to "5x100")
        use()
        go(Route.StrengthLog)
        tap("Nova sessão")
        set("Supino reto")
        assertRests(90)
        tap("Juntar com a sessão")
        tap("Juntar")
        assertSees("1. 5 × 100 kg")
        assertRests(90)
        over()
        assertTold("Supino reto: 10 × peso do corpo", phone = false)
        tap("Adicionar série")
        assertRests(90)
        back()
        over()
        assertTold("Supino reto: 10 × peso do corpo")
        tap("Continuar")
        assertTakenBack()
    }

    @Test
    fun `there is no rest after a set that is taken out, nor in a session that is deleted`() {
        session()
        set("Supino reto")
        assertRests(90)
        tap("1. 10 × peso do corpo")
        tap("Remover série")
        assertNoRest()
        tap("Adicionar série")
        assertRests(90)
        StrengthLogStore.delete(app, start.toString())
        assertNoRest()
        assertNothingTold()
    }

    @Test
    fun `the time is chosen once for each exercise, and once more for its warm-ups`() {
        session()
        set("Supino reto")
        assertSees("O tempo escolhido vale para Supino reto.")
        assertRests(90)
        tap("3:00")
        assertRests(180)
        set("Barra fixa")
        assertRests(180)
        tap("1:00")
        assertRests(60)
        set("Supino reto")
        assertRests(180)
        tap("Aquecimento")
        tap("Adicionar série")
        assertSees("O tempo escolhido vale para o aquecimento de Supino reto.")
        assertRests(180)
        tap("1:00")
        assertRests(60)
        tap("Adicionar série")
        assertSees("O tempo escolhido vale para Supino reto.")
        assertRests(180)
    }

    @Test
    fun `a set put right as a warm-up rests as one`() {
        RestTimesStore.choose(app, "Supino reto", warmUp = true, seconds = 60)
        session()
        set("Supino reto")
        assertRests(90)
        tap("1. 10 × peso do corpo")
        tap("Aquecimento")
        tap("Salvar")
        assertRests(60)
    }

    @Test
    fun `switched off nobody is told, and switched on again the rest is still that of the same set`() {
        session()
        set("Supino reto")
        assertRests(90)
        tap("Avisar no fim do descanso")
        assertNoRest()
        tap("Adicionar série")
        settle(1_500)
        assertNoRest()
        tap("Avisar no fim do descanso")
        assertRests(90)
        leave()
        over()
        assertTold("Supino reto: 10 × peso do corpo")
    }

    @Test
    fun `once the workout is over there is no rest to tell of`() {
        band.counters = SimulatedBand.Counters(4_000, 210, 112, 5)
        session()
        band.startWorkout(308, SimulatedBand.Telling.NUMBERS)
        assertTrue("the workout never began", await { app.features.health.workout.value.running })
        set("Supino reto")
        assertRests(90)
        await { band.exercise!!.pulse.size > 2 }
        band.finishWorkout()
        assertNoRest()
        assertNothingTold()
    }

    /** Between the alarm that rings and the app that hears it something else may happen. */
    @Test
    fun `an alarm on its way says nothing once another time was chosen or the workout is over`() {
        fun onItsWay() = Intent(shadowOf(alarm()!!.operation).savedIntent)
        band.counters = SimulatedBand.Counters(4_000, 210, 112, 5)
        session()
        band.startWorkout(308, SimulatedBand.Telling.NUMBERS)
        assertTrue("the workout never began", await { app.features.health.workout.value.running })
        set("Supino reto")
        assertRests(90)
        val ofNinety = onItsWay()
        tap("3:00")
        assertRests(180)
        app.sendBroadcast(ofNinety)
        assertNothingTold()
        assertRests(180)
        val last = onItsWay()
        await { band.exercise!!.pulse.size > 2 }
        band.finishWorkout()
        assertNoRest()
        app.sendBroadcast(last)
        assertNothingTold()
    }

    @Test
    fun `whoever ends the session is told nothing of its rest, unless that was a mistake`() {
        session()
        set("Supino reto")
        assertRests(90)
        val ringing = Intent(shadowOf(alarm()!!.operation).savedIntent)
        tap("Encerrar")
        assertNoRest()
        app.sendBroadcast(ringing)
        assertNothingTold()
        tap("Desfazer")
        assertRests(90)
        leave()
        over()
        assertTold("Supino reto: 10 × peso do corpo")
    }

    @Test
    fun `what was told of a rest goes with the session`() {
        session()
        set("Supino reto")
        assertRests(90)
        go(Route.StrengthLog)
        over()
        assertTold("Supino reto: 10 × peso do corpo")
        tap("Encerrar")
        assertTakenBack()
    }

    @Test
    fun `the rest of the next session goes on, though the one before goes on after all`() {
        // Not of this very second: on a fast machine the next one would begin in it too, and be this same session.
        session(start - 60)
        set("Supino reto")
        assertRests(90)
        tap("Encerrar")
        assertNoRest()
        go(Route.StrengthSession(System.currentTimeMillis() / 1000))
        set("Barra fixa")
        assertRests(90)
        tap("Desfazer")
        assertTrue("it is still over", await { StrengthLogStore.sessions(app).none { it.ended } })
        settle(600)
        over()
        assertTold("Barra fixa: 10 × peso do corpo", phone = false)
    }

    /** Its end took the rest along. */
    @Test
    fun `whoever goes on after the workout has ended rests on`() {
        RestTimesStore.choose(app, "Supino reto", warmUp = false, seconds = 300)
        app.features.health.store.putStrength(start - 1_330, 1_200)
        app.putSession(start - 60, "Supino reto" to "8x60")
        session(start - 60)
        tap("Anotar mais séries")
        assertNoRest()
        tap("Ainda estou treinando")
        assertTrue("nobody would be told", await { alarm() != null })
        over()
        assertTold("Supino reto: 8 × 60 kg", phone = false)
    }

    @Test
    fun `where Android doesn't grant exact alarms it is told all the same`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        try {
            session()
            set("Supino reto")
            assertRests(90)
            assertFalse("an alarm that Android would refuse", alarm()!!.windowLengthMs == ShadowAlarmManager.WINDOW_EXACT)
        } finally {
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
        }
    }

    /** Android lets the phone go back to sleep as soon as the alarm's receiver is done. */
    @Test
    fun `the phone stays awake until the buzz is on its way`() {
        session()
        set("Supino reto")
        assertRests(90)
        leave()
        val alarm = alarm()!!
        ShadowSystemClock.simulateDeepSleep(Duration.ofMillis(alarm.triggerAtMs - SystemClock.elapsedRealtime()))
        ReflectionHelpers.getField<ExecutorService>(app.bandManager.connection, "writer").execute { Thread.sleep(300) } // still busy with something else
        assertEquals("buzzes on the wrist when the receiver was done", 1, buzzesOnceDone(shadowOf(alarm.operation).savedIntent))
    }

    @Test
    fun `it is told even if Android closed the app meanwhile`() {
        session()
        set("Supino reto")
        assertRests(90)
        closedByAndroid()
        connected()
        over()
        assertTold("Supino reto: 10 × peso do corpo")
    }

    /** Android leaves the app's notices there when it closes the app, and the band goes on showing its own. */
    @Test
    fun `what was told before Android closed the app leaves with the next set`() {
        session()
        set("Supino reto")
        assertRests(90)
        leave()
        over()
        assertTold("Supino reto: 10 × peso do corpo")
        closedByAndroid()
        connected()
        assertTold("Supino reto: 10 × peso do corpo")
        setOnWrist()
        assertTakenBack()
    }

    @Test
    fun `after Android closed the app the rest still goes by its set`() {
        RestTimesStore.choose(app, "Supino reto", warmUp = true, seconds = 180)
        session()
        set("Supino reto")
        assertRests(90)
        closedByAndroid()
        connected()
        val set = StrengthLogStore.sessions(app).single().exercises.single().sets.single()
        StrengthLogStore.change(app, start) { StrengthLog.replace(it, "Supino reto", set, set.copy(warmUp = true)) }
        assertRests(180)
        StrengthLogStore.change(app, start) { StrengthLog.remove(it, "Supino reto", set.copy(warmUp = true)) }
        assertNoRest()
    }

    /** A phone that was switched off has forgotten what was to wake it up. */
    @Test
    fun `after the phone restarted it still tells that the rest is over`() {
        session()
        set("Supino reto")
        assertRests(90)
        closedByAndroid { app.getSystemService(AlarmManager::class.java).cancel(alarm()!!.operation!!) }
        connected()
        assertRests(90)
    }

    @Test
    fun `a workout that ended while the app was closed takes its rest along`() {
        band.counters = SimulatedBand.Counters(4_000, 210, 112, 5)
        session()
        band.startWorkout(308, SimulatedBand.Telling.NUMBERS)
        assertTrue("the workout never began", await { app.features.health.workout.value.running })
        set("Supino reto")
        assertRests(90)
        await { band.exercise!!.pulse.size > 2 }
        closedByAndroid { band.finishWorkout() }
        connected()
        assertNoRest()
        assertNothingTold()
    }

    @Test
    fun `a wrist out of reach isn't told late`() {
        session()
        set("Supino reto")
        assertRests(90)
        leave()
        band.carryAway()
        assertTrue("the phone never noticed", await { app.bandManager.link.value !is LinkState.Connected })
        over()
        assertTold("Supino reto: 10 × peso do corpo", wrist = false)
        // What waits for the band comes in the order it was told: by the time this is there, the end of the rest would be too.
        app.features.notifications.tell(1, NotificationCompat.Builder(app, "c").setContentTitle("Outra").setContentText("Espera").build())
        band.turnOn()
        connected()
        assertTrue("nothing came", await { onWrist().isNotEmpty() })
        assertEquals(listOf("Outra | Espera"), onWrist())
    }

    @Test
    fun `a rest that was over long ago is told no more`() {
        val before = start - 1_000
        app.putSession(before, "Supino reto" to "8x60")
        use()
        app.features.rests.follow(before)
        settle(600)
        assertNoRest()
        runBlocking { app.features.rests.ring(RestAlert.Rest(before, before, SystemClock.elapsedRealtime())) }
        assertNothingTold()
    }

    @Test
    fun `where the phone shows no notices the wrist is told, and the page says so`() {
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        session()
        set("Supino reto")
        assertSees("O celular não mostra as notificações do app: só a pulseira avisa.")
        assertRests(90)
        leave()
        over()
        assertTold("Supino reto: 10 × peso do corpo", phone = false)
    }

    @Test
    fun `a quarter of an hour after the set it leaves the wrist by itself`() {
        session()
        set("Supino reto")
        assertRests(90)
        leave()
        over()
        assertTold("Supino reto: 10 × peso do corpo")
        ShadowSystemClock.simulateDeepSleep(Duration.ofSeconds(StrengthLog.MAX_REST_S))
        pass(Duration.ofSeconds(16))
        assertTrue("still on the wrist", await { onWrist().isEmpty() })
    }

    @Test
    fun `it does so also after Android closed the app`() {
        session()
        set("Supino reto")
        assertRests(90)
        leave()
        over()
        assertTold("Supino reto: 10 × peso do corpo")
        closedByAndroid()
        connected()
        ShadowSystemClock.simulateDeepSleep(Duration.ofSeconds(StrengthLog.MAX_REST_S))
        pass(Duration.ofSeconds(16))
        assertTrue("still on the wrist", await { onWrist().isEmpty() })
    }

    private companion object {
        const val OVER = "Fim do descanso"
    }
}
