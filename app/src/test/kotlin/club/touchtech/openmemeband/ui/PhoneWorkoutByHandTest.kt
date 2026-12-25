package club.touchtech.openmemeband.ui

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.data.BandTraining
import club.touchtech.openmemeband.data.SimulatedBand.Counters
import club.touchtech.openmemeband.data.SimulatedBand.Telling
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.KeptRecord
import club.touchtech.openmemeband.health.PhoneWorkout
import club.touchtech.openmemeband.health.WorkoutGps
import club.touchtech.openmemeband.health.workoutsIn
import club.touchtech.openmemeband.service.WorkoutNotification
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** A workout begun, paused and ended by what the person touches: in Treinos, and on the notification. */
class PhoneWorkoutByHandTest : RealUse() {
    private val going get() = band.exercise?.takeIf { it.byPhone }

    /** Opens Treinos with a band whose wearer has a pulse of 112. */
    private fun treinos() {
        use()
        band.counters = Counters(4_000, 210, 112, 5)
        tap("Treinos")
    }

    private fun pick(name: String) {
        tap("Trocar de esporte")
        // Not the whole name, or the field itself would be called by it.
        type("Buscar esporte", name.lowercase().dropLast(1))
        tap(name)
    }

    private fun begin(name: String) {
        tap(BEGIN)
        pick(name)
        tap(GO)
        assertTrue("the band never began it", await { going != null })
        assertSees("AO VIVO")
    }

    private fun stored() = app.features.health.store.workoutsIn(0, Long.MAX_VALUE)

    private fun aMinuteLater() {
        val before = going!!.shown[BandTraining.SECONDS] ?: 0
        ShadowSystemClock.advanceBy(Duration.ofSeconds(61))
        assertTrue(await { (going!!.shown[BandTraining.SECONDS] ?: 0) > before + 60 })
    }

    private fun enabled(label: String) = SemanticsProperties.Disabled !in find(label) { it.config.getOrNull(SemanticsActions.OnClick) != null }.config

    /** Presses a button of the notification, which follows the screen a moment later. */
    private fun press(label: String) {
        val shade = shadowOf(app.getSystemService(NotificationManager::class.java))
        fun button() = shade.getNotification(WorkoutNotification.ID)?.actions?.find { it.title == label }
        assertTrue("the notification has no $label", await { button() != null })
        button()!!.actionIntent.send()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `chosen, begun, paused and ended in Treinos, and its page opens`() {
        treinos()
        begin("Treino de força")
        assertEquals(308, going!!.sport)
        assertGone(BEGIN)
        assertSees("112")

        tap("Pausar")
        assertSees("Em pausa")
        assertTrue("the band goes on", await { going!!.paused })
        tap("Retomar")
        assertGone("Em pausa")
        assertTrue("the band stands still", await { !going!!.paused })
        aMinuteLater()
        assertFalse("it takes a pause first, so that no touch by mistake ends it", sees("Encerrar"))
        tap("Pausar")
        tap("Encerrar")
        assertTrue("it goes on over there", await { band.exercise == null })
        assertSees("Começado pelo celular")
        back()
        assertSees(BEGIN)
        assertGone("AO VIVO")
        assertEquals(308, stored().single().sport)

        // The app knows a workout by the second it began in, and here the whole of that one can go by within a second on the wall.
        assertTrue(await { System.currentTimeMillis() / 1_000 > stored().single().start })
        tap(BEGIN)
        assertSees("Treino de força")
        tap(GO)
        assertTrue("the last sport is offered first", await { going?.sport == 308 })
        endedOnTheWrist(all = 2)
    }

    /** Ends the one going on by the band's button. The app has [all] of them then, and shows the page of none. */
    private fun endedOnTheWrist(all: Int) {
        assertSees("AO VIVO")
        aMinuteLater()
        band.finishWorkout()
        assertGone("AO VIVO")
        assertTrue("nobody heard of the end", await { stored().size == all && app.features.health.phone.state.value.told == null })
        settle(600)
        assertFalse(sees("Começado pelo celular"))
    }

    @Test
    fun `the notification's buttons do the same`() {
        treinos()
        begin("Ioga")
        press("Pausar")
        assertSees("Em pausa")
        assertTrue(await { going!!.paused })
        press("Retomar")
        assertGone("Em pausa")
        assertTrue(await { !going!!.paused })
        aMinuteLater()
        press("Pausar")
        assertSees("Em pausa")
        press("Encerrar")
        assertGone("AO VIVO")
        assertTrue(await { band.exercise == null && stored().size == 1 })
        assertGone("Começado pelo celular")
    }

    @Test
    fun `too short to keep, and it says so`() {
        treinos()
        begin("Ioga")
        tap("Pausar")
        tap("Encerrar")
        assertSees("menos de 1 minuto")
        assertSees(BEGIN)
        assertEquals(emptyList<Any>(), stored())
    }

    @Test
    fun `out of reach the card says that it goes on here, and its buttons still work`() {
        treinos()
        begin("Ioga")
        band.carryAway()
        assertSees("SEM CONTATO")
        assertSees("O treino segue no celular")
        tap("Pausar")
        assertSees("Retomar")
        assertSees("Encerrar")
    }

    @Test
    fun `one begun on the wrist has no buttons, and says where they are`() {
        treinos()
        band.startWorkout(308, Telling.NUMBERS)
        assertSees("AO VIVO")
        assertSees("Começou na pulseira")
        assertFalse(sees("Pausar"))
        assertGone(BEGIN)
        assertTrue("it counts nothing", await { app.features.health.gps.state.value.kcal != null })
        band.finishWorkout()
        assertSees(BEGIN)
    }

    @Test
    fun `without the band nothing begins, and it says why`() {
        treinos()
        tap(BEGIN)
        assertTrue(enabled(GO))
        band.carryAway()
        assertSees("Conecte a pulseira para começar")
        assertFalse(enabled(GO))
        band.turnOn()
        connected()
        assertGone("Conecte a pulseira para começar")
        assertTrue(await { enabled(GO) })
    }

    @Test
    fun `a band that doesn't answer is told of in the same place, and it can be tried again`() {
        treinos()
        band.deafTo += "8/26"
        tap(BEGIN)
        pick("Ioga")
        tap(GO)
        assertSees("Avisando a pulseira")
        ShadowSystemClock.advanceBy(Duration.ofSeconds(16))
        assertSees("A pulseira não respondeu")
        // No passing word: it stays in the sheet until something else is tried.
        settle(600)
        assertEquals(PhoneWorkout.News.NO_ANSWER, app.features.health.phone.state.value.told?.news)
        pick("Treino de força")
        assertGone("A pulseira não respondeu")
        band.deafTo -= "8/26"
        tap(GO)
        assertTrue(await { going?.sport == 308 })
        assertSees("AO VIVO")
    }

    @Test
    fun `while the band is asked, neither the sport nor the start can be touched`() {
        treinos()
        band.deafTo += "8/26"
        tap(BEGIN)
        pick("Ioga")
        assertTrue(enabled("Trocar de esporte"))
        tap(GO)
        assertSees("Avisando a pulseira")
        assertFalse(enabled("Trocar de esporte"))
        assertFalse(enabled("Avisando a pulseira"))
    }

    @Test
    fun `with the sheet closed, a start that came to nothing is told of all the same`() {
        treinos()
        band.deafTo += "8/26"
        tap(BEGIN)
        pick("Ioga")
        tap(GO)
        assertSees("Avisando a pulseira")
        tap("Fechar painel")
        assertGone("Avisando a pulseira")
        ShadowSystemClock.advanceBy(Duration.ofSeconds(16))
        assertSees("A pulseira não respondeu")
        assertSees(BEGIN)
    }

    @Test
    fun `ended on the wrist, it joins the list and no page opens`() {
        treinos()
        begin("Ioga")
        endedOnTheWrist(all = 1)
        assertSees("Ioga")
    }

    @Test
    fun `one that the band let go of without a word is told of until someone closes it`() {
        treinos()
        begin("Ioga")
        aMinuteLater()
        band.training.lost()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(61))
        assertSees("Treino encerrado sem aviso")
        assertGone("AO VIVO")
        tap(BEGIN)
        tap("Fechar painel")
        assertGone("Trocar de esporte")
        assertSees("Treino encerrado sem aviso")
        tap("Fechar")
        assertGone("Treino encerrado sem aviso")
        assertSees("Ioga")
    }

    @Test
    fun `one that ended while the app was closed is told of, with the way to it`() {
        treinos()
        assertTrue("no sync came", await { app.features.health.syncer.status.value.lastSyncMillis != null })
        begin("Ioga")
        aMinuteLater()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(31))
        // It is written down every half minute, as of the band's last count. After such a leap of the clock that can still be the first one.
        assertTrue("never written down", await { KeptRecord.read(app)?.record?.let { it.seen - it.startedAt >= 60_000 } == true })
        closedByAndroid(away = 15 * 60)
        open()
        tap("Treinos")
        assertSees("Treino encerrado sem aviso")
        assertSees(BEGIN)
        tap("Ver")
        assertSees("Começado pelo celular")
        back()
        assertGone("Treino encerrado sem aviso")
        assertEquals(1, stored().size)
    }

    private fun fix(metres: Int, accuracy: Float) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(1_100))
        val place = Location(LocationManager.GPS_PROVIDER).apply {
            latitude = -23.5 + metres / 111_195.0
            longitude = -46.6
            this.accuracy = accuracy
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        }
        shadowOf(app.getSystemService(LocationManager::class.java)).simulateLocation(place)
        settle(1)
    }

    @Test
    fun `outdoors the phone's place is looked for before the start`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        treinos()
        tap(BEGIN)
        pick("Corrida ao ar livre")
        assertSees("Procurando o sinal")
        fix(0, accuracy = 6f)
        assertSees("precisão de 6 m")
        ShadowSystemClock.advanceBy(Duration.ofSeconds(12))
        assertSees("Procurando o sinal")
        fix(10, accuracy = 6f)
        assertSees("precisão de 6 m")
        pick("Ioga")
        assertGone("precisão de 6 m")
        assertFalse("indoors there is no way to record", sees("Procurando o sinal"))
        assertTrue("nobody needs it now", await { WorkoutGps.users.value.isEmpty() })
        pick("Corrida ao ar livre")
        fix(0, accuracy = 6f)
        tap("Fechar painel")
        assertGone("Trocar de esporte")
        assertTrue("nor with the sheet closed", await { WorkoutGps.users.value.isEmpty() })
        tap(BEGIN)
        pick("Corrida ao ar livre")
        leave()
        assertTrue("nor with the app out of sight", await { WorkoutGps.users.value.isEmpty() })
        comeBack()
        assertTrue(await { WorkoutGps.users.value.isNotEmpty() })
        tap(GO)
        assertSees("AO VIVO")
        assertTrue("the run needs it", await { WorkoutGps.users.value.isNotEmpty() })
    }

    @Test
    fun `the phone's GPS can be allowed, or left out, right there`() {
        treinos()
        tap(BEGIN)
        pick("Corrida ao ar livre")
        assertSees("Falta permitir a localização")
        flip(0)
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            shadowOf(activity).lastRequestedPermission.requestedPermissions.toList(),
        )
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        leave()
        comeBack()
        assertSees("Procurando o sinal")
        flip(0)
        assertSees("o trajeto não é gravado")
        assertTrue(await { WorkoutGps.users.value.isEmpty() })
        tap(GO)
        assertSees("AO VIVO")
        settle(1_000)
        assertTrue("it was left out", WorkoutGps.users.value.isEmpty())
    }

    private fun turnGpsOn() = nodes().first { it.config.getOrNull(SemanticsProperties.ToggleableState) != null }.config[SemanticsActions.OnClick].action!!()

    /** Answers no to Android's question, [after] this many milliseconds. */
    private fun refuse(after: Long) {
        val asked = shadowOf(activity).lastRequestedPermission
        assertEquals("the question", "android.content.pm.action.REQUEST_PERMISSIONS", shadowOf(activity).nextStartedActivity.action)
        ShadowSystemClock.advanceBy(Duration.ofMillis(after))
        val no = Intent().putExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES", asked.requestedPermissions)
            .putExtra("android.content.pm.extra.REQUEST_PERMISSIONS_RESULTS", IntArray(asked.requestedPermissions.size) { PackageManager.PERMISSION_DENIED })
        ReflectionHelpers.callInstanceMethod<Unit>(
            Activity::class.java, activity, "dispatchRequestPermissionsResult",
            ClassParameter.from(Int::class.javaPrimitiveType!!, asked.requestCode), ClassParameter.from(Intent::class.java, no),
        )
        settle(600)
    }

    @Test
    fun `refused for good, the location is allowed in Android's settings`() {
        treinos()
        tap(BEGIN)
        pick("Corrida ao ar livre")
        assertSees("Falta permitir a localização")
        turnGpsOn()
        refuse(after = 2_000)
        assertNull("someone read the question and said no", shadowOf(activity).nextStartedActivity)
        turnGpsOn()
        refuse(after = 20)
        assertEquals("Android didn't even ask", Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(activity).nextStartedActivity.action)
    }

    @Test
    fun `touched twice, the switch asks once and opens nothing else`() {
        treinos()
        tap(BEGIN)
        pick("Corrida ao ar livre")
        assertSees("Falta permitir a localização")
        turnGpsOn()
        turnGpsOn()
        settle(600)
        refuse(after = 2_000)
        assertNull(shadowOf(activity).nextStartedActivity)
    }

    @Test
    fun `with the phone's own location off it says so, and leads to where it is turned on`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        treinos()
        val locations = app.getSystemService(LocationManager::class.java)
        shadowOf(locations).setLocationEnabled(false)
        tap(BEGIN)
        pick("Corrida ao ar livre")
        assertSees("A localização do celular está desligada")
        tap("A localização do celular está desligada")
        assertEquals(Settings.ACTION_LOCATION_SOURCE_SETTINGS, shadowOf(activity).nextStartedActivity.action)
        shadowOf(locations).setLocationEnabled(true)
        assertSees("Procurando o sinal")
    }

    @Test
    fun `a swim is left to the wrist`() {
        treinos()
        tap(BEGIN)
        tap("Trocar de esporte")
        assertSees("Natação e mergulho começam na pulseira")
        type("Buscar esporte", "natação")
        assertSees("Nenhum esporte com esse nome")
        assertSees("Natação e mergulho começam na pulseira")
        assertFalse(sees("Natação em piscina"))
    }

    @Test
    fun `turned on its side, the sheet keeps what was chosen`() {
        treinos()
        tap(BEGIN)
        pick("Ioga")
        rotate()
        assertSees("Ioga")
        tap(GO)
        assertTrue("${going?.sport}", await { going?.sport == 12 })
        assertSees("AO VIVO")
    }

    @Test
    fun `it stays being tested until a band has done it`() {
        treinos()
        assertSees("em teste")
        begin("Ioga")
        assertTrue("the band counts nothing", await { (app.features.health.phone.state.value.live?.kcal ?: 0) > 0 })
        aMinuteLater()
        tap("Pausar")
        tap("Encerrar")
        assertSees("Começado pelo celular")
        back()
        assertSees(BEGIN)
        assertGone("em teste")
    }

    /** Treinos on a phone as narrow as the S25+, for someone who needs large text. */
    private fun treinosInLargeText() {
        use()
        band.counters = Counters(4_000, 210, 112, 5)
        dropScreen()
        open(width = 384, fontScale = 1.5f)
        tap("Treinos")
        assertSees(BEGIN)
    }

    private fun whole(where: String) {
        assertEquals(where, emptyList<String>(), cutTexts())
        assertEquals(where, emptyList<String>(), brokenWords())
        assertEquals(where, emptyList<String>(), unnamed())
    }

    @Test
    fun `nor is the card of one begun on the wrist`() {
        treinosInLargeText()
        band.startWorkout(308, Telling.NUMBERS)
        assertSees("Treino de força na pulseira")
        whole("live")
        band.carryAway()
        assertSees("SEM CONTATO")
        whole("out of reach")
    }

    @Test
    fun `nothing is cut on a narrow phone with large text`() {
        treinosInLargeText()
        whole("the tab")
        tap(BEGIN)
        whole("the sheet")
        tap("Trocar de esporte")
        whole("the sports")
        type("Buscar esporte", "corrida ao")
        tap("Corrida ao ar livre")
        tap(GO)
        assertSees("AO VIVO")
        whole("the card")
        tap("Pausar")
        assertSees("Encerrar")
        whole("the card, paused")
    }

    private companion object {
        const val BEGIN = "Começar um treino"
        const val GO = "Começar"
    }
}
