package club.touchtech.openmemeband.ui

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsActions
import club.touchtech.openmemeband.data.Fields
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.WristClock
import club.touchtech.openmemeband.health.LifeModeStore
import club.touchtech.openmemeband.protocol.features.HeartRateSettings
import club.touchtech.openmemeband.protocol.features.SensorProfiles
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * What a mode changed on the band can be put back by hand before the mode is over, in the app or on the wrist. From then on the app has
 * nothing more to say of it, and nothing to put back.
 */
class ModePutBackByHandTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }
    private val yesterday get() = LocalDate.now().toEpochDay() - 1

    @Before
    fun letItNotify() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private fun begin(alarms: Boolean = false, measuring: Boolean = false, meanwhile: () -> Unit = {}) {
        open()
        band.connect()
        assertTrue("the band didn't tell it all", await { toldWhatItMeasures() && app.features.alarms.book.value != null })
        go(Route.LifeModes)
        tap("Viagem")
        assertSees("Mudar a medição")
        if (alarms) flip(1)
        if (measuring) flip(2)
        settle(300)
        tap("Ligar até")
        val done = await {
            meanwhile()
            band.alarmOn(1) != alarms && minutes() == (if (measuring) 30 else 10) && sees("A pulseira confirmou.")
        }
        assertTrue("${band.alarmOn(1)} ${minutes()} ${texts()}", done)
        if (alarms) assertSees(ALARM_OFF)
        if (measuring) assertSees(MEASURING_CHANGED)
    }

    private fun toldWhatItMeasures() = app.features.bandSettings.values.value.keys.containsAll(SensorProfiles.kinds)
    private fun minutes() = Message(band.heartRate.value).int(2)
    private fun mode() = LifeModeStore.periods(app).single()

    private fun onTheWrist(on: Boolean) {
        band.alarms[0] = 1 to SimulatedBand.alarm(6, 30, on)
    }

    /** With the switch of its page. */
    private fun inTheApp(on: Boolean) {
        go(Route.Alarms)
        flip(0)
        assertTrue("the band didn't take it", await { band.alarmOn(1) == on })
        go(Route.LifeModes)
        assertSees("Encerrar agora")
    }

    /** Its last day was yesterday. */
    private fun over() = LifeModeStore.update(app, mode().id) { it.copy(from = yesterday - 3, to = yesterday) }

    /** What the app tells when the alarm that it set for the last evening rings. */
    private fun evening(): List<String> {
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
        alarms.fireAlarm(alarms.scheduledAlarms.single { shadowOf(it.operation).savedIntent.component?.className == WristClock.Receiver::class.java.name })
        settle(3_000)
        return shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.map { "${it.extras.getCharSequence(Notification.EXTRA_TEXT)}" }
    }

    /** There is only the form for the next mode. */
    private fun assertNothingOwed() {
        go(Route.LifeModes)
        assertGone("continua mudada")
        assertSees("Neste período")
    }

    @Test
    fun `an alarm switched on again in the app isn't owed any more`() {
        begin(alarms = true)
        inTheApp(on = true)
        assertGone(ALARM_OFF)
        over()
        assertEquals(emptyList<String>(), evening())
        assertNothingOwed()
    }

    @Test
    fun `an alarm switched on again on the wrist isn't owed any more`() {
        begin(alarms = true)
        onTheWrist(on = true)
        assertGone(ALARM_OFF)
        over()
        assertNothingOwed()
    }

    @Test
    fun `an alarm on for one night and off again is on after the mode`() {
        begin(alarms = true)
        inTheApp(on = true)
        assertGone(ALARM_OFF)
        inTheApp(on = false)
        assertSees(ALARM_OFF)
        tap("Encerrar agora")
        val on = await { band.alarmOn(1) && sees("A pulseira confirmou.") }
        assertTrue("${texts()}", on)
    }

    /** What the app knew last may be a minute old. */
    @Test
    fun `the end of a mode goes by what the band has then`() {
        begin(alarms = true)
        onTheWrist(on = true)
        assertGone(ALARM_OFF)
        onTheWrist(on = false)
        tap("Encerrar agora")
        val on = await { band.alarmOn(1) && sees("A pulseira confirmou.") }
        assertTrue("${texts()}", on)
    }

    /** The app can be closed at any moment, and then only what is kept tells what to put back. */
    @Test
    fun `a mode that is only beginning keeps all that it is about to change`() {
        val kept = mutableListOf<Pair<Int, Boolean>>()
        begin(alarms = true, measuring = true) { LifeModeStore.periods(app).singleOrNull()?.let { kept += it.alarms.count { off -> !off.settled } to it.sensors } }
        assertEquals("$kept", setOf(1 to true), kept.toSet())
        assertTrue("seen only ${kept.size} times", kept.size > 5)
    }

    /** By then it is the person's own choice. */
    @Test
    fun `an alarm switched off by hand after the mode isn't owed`() {
        begin(alarms = true)
        onTheWrist(on = true)
        assertGone(ALARM_OFF)
        over()
        onTheWrist(on = false)
        assertTrue("the page never learns it", await { app.features.alarms.book.value!!.alarms.none { it.enabled } })
        settle(1_000)
        assertNothingOwed()
    }

    /** Switched on now, it would ring on a day that nobody asked for. */
    @Test
    fun `an alarm for once isn't owed any more when its time has gone by`() {
        val time = LocalTime.now().plusHours(3)
        band.alarms[0] = 1 to Fields().message(2, SimulatedBand.time(time.hour, time.minute)).int(3, 0).bool(5, true).int(7, 2).encode()
        begin(alarms = true)
        LifeModeStore.update(app, mode().id) { p ->
            p.copy(
                from = yesterday - 3, to = yesterday, since = p.since?.minusDays(4),
                alarms = p.alarms.map { off -> off.copy(was = off.was.map { it.copy(since = it.since.minusDays(4)) }) },
            )
        }
        assertEquals(emptyList<String>(), evening())
        assertNothingOwed()
    }

    /** The one on the desk has an alarm just like it, which is on, and hasn't told yet which band it is. */
    @Test
    fun `the alarms of another band say nothing of the one that the mode changed`() {
        begin(alarms = true)
        band.disconnect()
        val other = SimulatedBand(app, "AA:BB:CC:DD:EE:02", "")
        other.connect()
        assertTrue("the other band didn't tell its alarms", await { app.features.alarms.book.value?.alarms?.any { it.hour == 6 && it.enabled } == true })
        settle(2_000)
        over()
        assertSees("Viagem acabou: a pulseira continua mudada")
        other.disconnect()
        settle(500)
        band.connect()
        tap("Voltar a pulseira como estava")
        val back = await { band.alarmOn(1) && sees("A pulseira confirmou.") }
        assertTrue("${texts()}", back)
    }

    @Test
    fun `the measuring put back by hand isn't owed any more`() {
        begin(measuring = true)
        val before = SystemClock.elapsedRealtime()
        takeOffTheProfile()
        assertTrue("still owed", await { !mode().sensors })
        val took = SystemClock.elapsedRealtime() - before
        assertTrue("only after $took ms", took < 20_000)
        go(Route.LifeModes)
        assertSees("Encerrar agora")
        assertGone(MEASURING_CHANGED)
        over()
        assertEquals(emptyList<String>(), evening())
        assertNothingOwed()
    }

    @Test
    fun `a profile chosen after the measuring was put back stays when the mode ends`() {
        begin(measuring = true)
        takeOffTheProfile()
        val ready = await { profiles().size > 1 }
        assertTrue("${texts()}", ready)
        profiles()[1].config[SemanticsActions.OnClick].action?.invoke()
        settle(600)
        tap("Enviar à pulseira")
        assertTrue("${minutes()}", await { minutes() == 1 })
        assertSees("antes do perfil “Treino”")
        go(Route.LifeModes)
        tap("Encerrar agora")
        assertSees("Neste período")
        settle(3_000)
        assertEquals("the profile chosen by hand: ${texts()}", 1, minutes())
    }

    /** "Plantão" with its measuring, on the band as it is. */
    private fun shift() {
        open()
        band.connect()
        assertTrue("the band didn't tell what it measures", await { toldWhatItMeasures() })
        go(Route.LifeModes)
        tap("Plantão")
        assertSees("Mudar a medição")
        flip(2)
        settle(300)
        tap("Ligar até")
        assertSees("A pulseira confirmou.")
        assertSees("Encerrar agora")
    }

    /** As the band comes, it measures all that "Plantão" asks for. Then there is nothing to put back, by hand or at the end. */
    @Test
    fun `measuring that was already as the mode wants it isn't said to be changed`() {
        shift()
        assertFalse("owed until the app looks again, a minute later", mode().sensors)
        assertGone(MEASURING_CHANGED)
        go(Route.SettingsSub(SettingsPage.SENSOR_PROFILES))
        assertSees("Em uso")
        assertGone("Seus ajustes")
        over()
        assertEquals(emptyList<String>(), evening())
        assertNothingOwed()
    }

    /** Here "Plantão" has only the oxygen to change. How often the heart is measured was the person's own all along. */
    @Test
    fun `the end of a mode leaves alone what only the person has changed`() {
        fun oxygen() = Message(band.spo2.value).int(2)
        band.spo2.value = Fields().bool(1, true).int(2, 0).int(3, 0).message(4, Fields().bool(1, false).int(2, 90)).encode()
        shift()
        assertSees(MEASURING_CHANGED)
        assertEquals(2, oxygen())
        assertTrue(app.features.bandSettings.change(SettingKind.HEART_RATE) { HeartRateSettings.read(it).copy(intervalMinutes = 30).applyTo(it) })
        val known = await { minutes() == 30 && app.features.bandSettings.values.value[SettingKind.HEART_RATE]?.let { HeartRateSettings.read(it).intervalMinutes } == 30 }
        assertTrue("${minutes()}", known)
        tap("Encerrar agora")
        val back = await { oxygen() == 0 && sees("A pulseira confirmou.") }
        assertTrue("${oxygen()} ${texts()}", back)
        assertEquals("the person had chosen it", 30, minutes())
        assertNothingOwed()
    }

    private fun profiles() = nodes().filter { words(it) in listOf("Ver mudanças", "Em uso") }

    private fun takeOffTheProfile() {
        go(Route.SettingsSub(SettingsPage.SENSOR_PROFILES))
        tap("Voltar aos meus ajustes")
        tap("Enviar à pulseira")
        assertTrue("${minutes()}", await { minutes() == 10 })
        assertGone("Seus ajustes")
    }

    /** The band says nothing when an alarm is changed on it, and with the app closed its list is read only now and then. */
    @Test
    fun `the band is asked before anything is said of it on the last evening`() {
        begin(alarms = true)
        leave()
        onTheWrist(on = true)
        over()
        assertEquals(emptyList<String>(), evening())
    }

    @Test
    fun `what the mode changed is told on the last evening`() {
        begin(alarms = true, measuring = true)
        leave()
        over()
        assertEquals(listOf("Os despertadores da pulseira continuam desligados. Toque para ligar de novo."), evening())
    }

    /** Out of reach it can't be put back. While the app is reaching the band there is only to wait for it. */
    @Test
    fun `what is owed to a band that is away says so, and when the app is connecting`() {
        begin(measuring = true)
        over()
        assertSees("Viagem acabou: a pulseira continua mudada")
        band.disconnect()
        assertSees("Pulseira desconectada")
        band.disconnect(LinkState.Connecting)
        assertSees("Conectando…")
        assertGone("Pulseira desconectada")
    }

    @Test
    fun `only what is still changed is told on the last evening`() {
        begin(alarms = true, measuring = true)
        onTheWrist(on = true)
        assertGone(ALARM_OFF)
        assertSees(MEASURING_CHANGED)
        // Out of reach the band can't be asked again: what is known goes.
        band.disconnect()
        leave()
        over()
        assertEquals(listOf("A medição da pulseira continua mudada. Toque para voltar como estava."), evening())
    }

    private companion object {
        const val ALARM_OFF = "1 despertador da pulseira foi desligado."
        const val MEASURING_CHANGED = "A medição da pulseira foi mudada."
    }
}
