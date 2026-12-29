package club.touchtech.openmemeband.ui

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.view.ViewConfiguration
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.time.LocalDate
import java.time.ZoneId

/** What someone was in the middle of is still there after the phone is turned. */
class TurnedPhoneTest : RealApp() {
    private fun aNight() {
        val zone = ZoneId.systemDefault()
        val start = LocalDate.now().minusDays(1).atTime(23, 40).atZone(zone).toEpochSecond()
        val end = start + 7 * 3600
        val offset = zone.rules.getOffset(java.time.Instant.ofEpochSecond(end)).totalSeconds
        app.features.health.store.putSleep(
            HealthStore.Sleep(start, end, offset, 60, 270, 90, 0, 80, 55, 96, nap = false),
            listOf(HealthStore.Stage(start, end, SleepStage.LIGHT)), "file",
        )
    }

    @Test
    fun `a symptom being written`() {
        open()
        go(Route.Symptoms)
        tap("Outro sintoma")
        type("O que você sentiu?", "tontura leve")
        rotate()
        assertSees("tontura leve")
    }

    @Test
    fun `a workout being planned, and the week's goals`() {
        open()
        go(Route.TrainingCalendar)
        tap("Planejar treino")
        type("Anotação", "tiros de 400")
        rotate()
        assertSees("tiros de 400")
    }

    @Test
    fun `a set being put right`() {
        val start = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
        app.putSession(start, "Supino" to "8x600")
        open()
        go(Route.StrengthSession(start))
        tap("1. 8 × 600 kg")
        tap("Aquecimento")
        tap("Mais, 8")
        type("Carga em kg", "60")
        rotate()
        tap("Salvar")
        assertSees("Aquecimento: 9 × 60 kg")
    }

    @Test
    fun `zones set by hand`() {
        open()
        go(Route.SportZones)
        tap("Todos os esportes")
        tap("À mão")
        // Only by hand does each zone have its own buttons.
        fun buttons() = texts().filter { it.startsWith("Mais") }
        assertTrue("${texts()}", await { buttons().size > 4 })
        val before = buttons()
        rotate()
        await { buttons() == before }
        assertEquals(before, buttons())
    }

    @Test
    fun `the morning diary`() {
        aNight()
        open()
        go(Route.Sleep())
        tap("Diário matinal")
        type("Nota curta", "acordei com barulho")
        rotate()
        assertSees("acordei com barulho")
    }

    @Test
    fun `corrected sleep times`() {
        aNight()
        open()
        go(Route.Sleep())
        tap("Ajustar horários")
        tap("+5 min")
        assertSees("23:45")
        rotate()
        assertSees("Ajustar horário do sono")
        assertSees("23:45")
    }

    @Test
    fun `a question about the night`() {
        aNight()
        open()
        go(Route.Sleep())
        tap("Perguntar sobre esta noite")
        type("Pergunta", "por que acordei tanto?")
        rotate()
        assertSees("por que acordei tanto?")
    }

    @Test
    fun `daily goals`() {
        open()
        tap("Editar")
        tap("Mais")
        assertSees("650")
        rotate()
        assertSees("650")
    }

    @Test
    fun `a breathing session under way`() {
        open()
        go(Route.Breathing)
        tap("Começar")
        rotate()
        await { sees("Parar") || sees("E quanta tensão") }
        // Running, or already asking how it went: this clock can jump to the end.
        assertFalse(sees("Começar"))
    }

    @Test
    fun `a finger that starts a scroll on the goal buttons changes nothing`() {
        open()
        tap("Editar")
        assertSees("600")
        touch("Mais", dy = -160f)
        assertSees("600")
        touch("Mais")
        assertSees("650")
    }

    /** Its neighbours are as tall as their texts, and each gives way by its own height. */
    @Test
    fun `a goal that is dragged takes the place of the next and stays under the finger`() {
        app.features.update { s -> s.copy(dailyGoals = listOf(GoalKind.CALORIES, GoalKind.STANDING, GoalKind.WORKOUT).map { DailyGoal(it, it.min) }) }
        open(fontScale = 2f, width = 384)
        tap("Editar")
        assertSees("Horas em que ficou em pé")
        fun goal(name: String) = nodes().first { words(it).startsWith(name) }
        fun top(name: String) = goal(name).boundsInRoot.top
        val before = top("Calorias")
        // What it is dragged by has no words: it is at the left edge, halfway down its row.
        val grip = Offset(36 * activity.resources.displayMetrics.density, (before + goal("Mais, Calorias").boundsInRoot.bottom) / 2)
        finger(goal("Calorias"), dy = 190f, on = grip) {
            assertTrue("Em pé has not given way", top("Em pé") < top("Calorias"))
            // Android takes the first steps of a finger to tell a drag from a tap.
            val moved = 190f * activity.resources.displayMetrics.density - ViewConfiguration.get(activity).scaledTouchSlop
            assertEquals("away from the finger", before + moved, top("Calorias"), 2f)
        }
        tap("Salvar metas")
        assertEquals(listOf(GoalKind.STANDING, GoalKind.CALORIES, GoalKind.WORKOUT), app.features.state.value.dailyGoals.map { it.kind })
    }

    @Test
    fun `a field shows only what will be kept`() {
        open()
        go(Route.Symptoms)
        tap("Outro sintoma")
        type("O que você sentiu?", "a".repeat(60))
        type("O que você sentiu?", "a".repeat(90))
        assertSees("a".repeat(60))
        assertFalse(sees("a".repeat(61)))
    }

    @Test
    fun `what is being set on the band`() {
        open()
        SimulatedBand(app).connect()
        settle(1500)
        go(Route.Alarms)
        tap("09:00 Todos os dias")
        tap("Seg. a sex.")
        rotate()
        assertSees("Editar alarme")
        assertTrue(nodes().single { words(it) == "Seg. a sex." }.config.getOrNull(SemanticsProperties.Selected) == true)
        tap("Cancelar")
        back()
        go(Route.Tasks)
        tap("Pagar a conta de luz")
        type("Pagar a conta de luz", "Pagar o aluguel")
        rotate()
        assertSees("Pagar o aluguel")
    }

    @Test
    fun `a body measure being typed`() {
        open()
        SimulatedBand(app).connect()
        settle(1500)
        go(Route.SettingsSub(SettingsPage.PROFILE))
        tap("Editar")
        type("178", "181")
        rotate()
        assertSees("181")
    }

    @Test
    fun `an access key and a Wi-Fi password survive turning, but are never written to disk`() {
        open()
        go(Route.SettingsSub(SettingsPage.SHARED_ACCESS))
        tap("Nova chave")
        type("Para qual app", "Planilha da casa")
        tap("Sono")
        assertTrue("typed text is in the saved state", "Planilha da casa" in savedState())
        tap("Criar a chave")
        val secret = Regex("[A-Za-z0-9_-]{24,}")
        assertTrue(texts().toString(), await { texts().any(secret::matches) })
        val key = texts().first(secret::matches)
        assertFalse(key in savedState())
        rotate()
        assertSees(key)
        tap("Pronto")

        go(Route.QrCodes)
        tap("Adicionar código")
        tap("Wi-Fi")
        type("Nome da rede", "Rede da casa")
        type("Senha", "segredo-do-wifi")
        assertTrue("Rede da casa" in savedState())
        assertFalse("segredo-do-wifi" in savedState())
        rotate()
        assertSees("Rede da casa")
        assertEquals("segredo-do-wifi", typed("Senha"))
    }

    /** Whoever has it can write to it, so it is a secret as a password is. */
    @Test
    fun `the address of a webhook survives turning, but is never written to disk`() {
        open()
        go(Route.SettingsSub(SettingsPage.SYNC_INTEGRATIONS))
        tap("Webhook HTTPS")
        type("Endereço HTTPS do webhook", "https://casa.example/segredo")
        assertFalse("segredo" in savedState())
        rotate()
        assertEquals("https://casa.example/segredo", typed("Endereço HTTPS do webhook"))
    }

    @Test
    fun `the password of a file of Mi Fitness survives turning, but is never written to disk`() {
        open()
        go(Route.SettingsSub(SettingsPage.IMPORT_MI_FITNESS))
        tap("Selecionar os arquivos")
        val asked = shadowOf(activity).nextStartedActivityForResult.intent
        shadowOf(activity).receiveResult(asked, Activity.RESULT_OK, Intent().setData(Uri.parse("content://files/export.zip")))
        type("Senha", "segredo-do-arquivo")
        assertFalse("segredo-do-arquivo" in savedState())
        rotate()
        assertEquals("segredo-do-arquivo", typed("Senha"))
    }

    /** Its question is a screen of its own, over that of the app: the answer comes to whatever screen is there by then. */
    @Test
    fun `what Android asked may be answered on the other side`() {
        open()
        go(Route.Alerts)
        tap("Calendário na pulseira")
        tap("Permitir")
        val asked = shadowOf(activity).lastRequestedPermission
        rotate()
        shadowOf(app).grantPermissions(*asked.requestedPermissions)
        activity.onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions, intArrayOf(PackageManager.PERMISSION_GRANTED))
        assertTrue("allowed, the calendar still doesn't go to the band", await { app.features.state.value.calendarOn })
    }

    /** Back in without a word, it would be shared with the rest. */
    @Test
    fun `a part taken out of the diagnostics stays out`() {
        open()
        go(Route.SettingsSub(SettingsPage.DIAGNOSTICS))
        fun state() = find("Avisos do sistema") { SemanticsProperties.ToggleableState in it.config }.config[SemanticsProperties.ToggleableState]
        val before = state()
        tap("Avisos do sistema")
        val chosen = state()
        assertNotEquals(before, chosen)
        rotate()
        assertEquals(chosen, state())
    }

    @Test
    fun `what two apps are being compared on`() {
        open()
        go(Route.SettingsSub(SettingsPage.COMPARE_SOURCES))
        tap("Sono")
        tap("Dia")
        val yesterday = LocalDate.now().minusDays(1)
        val other = if (yesterday.dayOfMonth > 1) yesterday.minusDays(1) else yesterday.plusDays(1)
        tap(", ${other.dayOfMonth} de ")
        tap("OK")
        fun chosen() = nodes().filter { it.config.getOrNull(SemanticsProperties.Selected) == true || "Dia" in words(it) }.map(::words)
        val before = chosen()
        assertTrue(before.toString(), "Sono" in before && before.any { Regex("Dia \\S+ ${other.dayOfMonth} .*").matches(it) })
        rotate()
        assertEquals(before, chosen())
    }

    /** It says how someone is. What was chosen for it is kept, and it can be written again. */
    @Test
    fun `a health report being read survives turning, but is never written to disk`() {
        open(height = 7000)
        tap("Todas")
        tap("Relatório de saúde em PDF")
        tap("Revisar relatório")
        val report = reviewedReport()
        assertFalse("Health-Traxk | Relatório de saúde" in savedState())
        rotate()
        assertEquals(report, reviewedReport())
    }

    @Test
    fun `the band's apps being put in order survive a dropped connection and turning`() {
        open()
        val band = SimulatedBand(app)
        band.connect()
        settle(1500)
        go(Route.BandLayout)
        assertSees("Treino")
        flip(0)
        assertSees(UNSAVED)
        band.disconnect()
        settle(600)
        band.connect()
        assertSees("Treino")
        assertSees(UNSAVED)
        rotate()
        assertSees(UNSAVED)
        tap("Salvar")
        assertGone(UNSAVED)
    }

    private companion object {
        const val UNSAVED = "As alterações só vão para a pulseira quando você salvar."
    }
}
