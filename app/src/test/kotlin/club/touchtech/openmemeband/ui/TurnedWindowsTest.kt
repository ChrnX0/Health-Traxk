package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import android.view.View
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.data.BandPreferences
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What was being read, chosen or asked is still open after the phone is turned, and closes when it is told to. */
class TurnedWindowsTest : WholeTexts() {
    /** On [page] each of [press], one after the other, leads to a window that says [says]. */
    private class Window(val page: Route, vararg val press: String, val says: String)

    private fun front(): List<SemanticsNode> = inFront().takeIf { (it.firstOrNull()?.root as? View)?.rootView !== activity.window.decorView }.orEmpty()

    private fun Window.isThere() = front().any { says in words(it) }

    /** Whether it is open again a moment later. Nobody would wait longer for it. */
    private fun Window.isBack(): Boolean {
        repeat(10) { if (isThere()) return true else settle(200) }
        return false
    }

    /** Closes what is open, also the sheet under a question. */
    private fun shut() {
        repeat(3) {
            val open = front().ifEmpty { return }
            val sheet = open.firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.Dismiss) }
            if (sheet != null) sheet.action?.invoke() else tap(open.map(::words).first { it in listOf("Cancelar", "Fechar", "Agora não") })
            settle(600)
        }
        assertEquals("it doesn't close", emptyList<String>(), front().map(::words))
    }

    private fun assertStay(vararg windows: Window) {
        aDay()
        show()
        val wrong = windows.mapNotNull { w ->
            go(w.page)
            w.press.forEach(::tap)
            val wrong = if (await { w.isThere() }) {
                rotate()
                "is gone once the phone is turned".takeUnless { w.isBack() }
            } else {
                "doesn't lead to '${w.says}': ${front().map(::words)}"
            }
            shut()
            back()
            wrong?.let { "${w.page}: '${w.press.last()}' $it" }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test
    fun `what is being read or chosen`() = assertStay(
        Window(Route.MetricDetail(Metric.HEART_RATE), "Ver em texto", says = "Fechar painel"),
        Window(Route.Explorer, "Comparar", says = "Escolha um número"),
        Window(Route.LifeModes, "Último dia", says = "Escolha a data"),
        Window(Route.SettingsSub(SettingsPage.COMPARE_SOURCES), "Dia", says = "Escolha a data"),
        Window(Route.SettingsSub(SettingsPage.CONNECTION), "Conexões recentes", says = "Conexões recentes"),
        Window(Route.SettingsSub(SettingsPage.CONNECTION), "Agenda uma sincronização extra", says = "Escolha um horário"),
        Window(Route.SettingsSub(SettingsPage.CONNECTION), "Dias para tentar sincronizar ao acordar", says = "Escolha os dias"),
        Window(Route.SettingsSub(SettingsPage.SLEEP_TRACKING), "Dias do resumo matinal", says = "Escolha os dias"),
        Window(Route.SettingsSub(SettingsPage.SENSOR_PROFILES), "Ver mudanças", says = "Isto muda na pulseira"),
        Window(Route.Tasks, "Pagar a conta de luz", "Início", says = "Escolha a data"),
    )

    @Test
    fun `what is being asked`() = assertStay(
        Window(Route.Alarms, "09:00 Todos os dias", "Excluir", says = "Excluir o alarme 09:00?"),
        Window(Route.Tasks, "Pagar a conta de luz", "Excluir", says = "Excluir “Pagar a conta de luz”?"),
        Window(Route.SettingsSub(SettingsPage.GUIDANCE), "Restaurar temas, frequência e tom", says = "Restaurar os temas"),
        Window(Route.SettingsSub(SettingsPage.RETENTION), "7 dias", says = "Apagar os itens mais antigos?"),
        Window(Route.PhoneAlarm, "Tocar também na pulseira", says = "Permitir acesso às notificações"),
        Window(Route.Alerts, "Mostrar chamadas recebidas", says = "Chamadas na pulseira"),
        Window(Route.Alerts, "Calendário na pulseira", says = "Permitir acesso ao calendário"),
        Window(Route.QuickReplies, "Permitir", says = "Responda pelo pulso"),
        Window(Route.SettingsSub(SettingsPage.CONNECTION), "Reconectar automaticamente", says = "Ativar o app perto da pulseira"),
        Window(Route.SettingsSub(SettingsPage.HEALTH_CONNECT), "Permitir o que falta", says = "Permitir Conexão Saúde"),
        Window(Route.Setup, "Conectar", says = "Permitir dispositivos próximos"),
    )

    @Test
    fun `the hour at which the band is to ask about the night`() {
        band.sleepQuestion.on = true
        band.sleepQuestion.times = listOf(7 to 30)
        val page = Route.SettingsSub(SettingsPage.DIARY_REMINDER)
        assertStay(Window(page, "Adicionar horário", says = "Escolha um horário"), Window(page, "07:30", says = "Escolha um horário"))
    }

    @Test
    fun `the PIN of the band, as it is typed and before it is taken away`() {
        band.lock.value = BandPreferences.withPin()
        assertStay(Window(Route.DisplayLock, "Trocar PIN", says = "Repita o PIN"), Window(Route.DisplayLock, "Remover PIN", says = "Remover o PIN?"))
    }

    /** Asked about the hour it has already, a yes would move nothing. */
    @Test
    fun `the hour that an alarm is moved to`() {
        aDay()
        show()
        assertTrue("no alarms were read", await { app.features.alarms.book.value != null })
        go(Tab.TODAY)
        tap(app.getString(R.string.line_open_day))
        fun later(n: SemanticsNode) = n.config.getOrNull(SemanticsActions.CustomActions).orEmpty().firstOrNull { it.label.replace('\u00a0', ' ') == "15 minutos mais tarde" }
        assertTrue(texts().toString(), await { nodes().any { later(it) != null } })
        later(nodes().first { later(it) != null })!!.action()
        assertSees("de 06:30 para 06:45?")
        rotate()
        assertSees("de 06:30 para 06:45?")
    }
}
