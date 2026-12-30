package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.data.OpenMeteo
import club.touchtech.openmemeband.diagnostics.ConnectionHistoryStore
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.features.WeatherPlace
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.health.putManual
import club.touchtech.openmemeband.health.putRoute
import club.touchtech.openmemeband.health.putSamples
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.ManualSample
import club.touchtech.openmemeband.protocol.rules.Action
import club.touchtech.openmemeband.protocol.rules.Audience
import club.touchtech.openmemeband.protocol.rules.AutomationRule
import club.touchtech.openmemeband.protocol.rules.Trigger
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.shadows.ShadowChoreographer

/** What a screen reader says of a page, stop by stop: a whole thing at each of them, and none of it twice. */
class OneStopEachTest : WholeTexts() {
    private fun assertHeard(said: String) = assertTrue("'$said' is no stop of its own: ${heard()}", await { said in heard() })

    /** [part] is told at one stop, and at no other. */
    private fun assertOnce(part: String) {
        assertSees(part)
        assertEquals(part, 1, heard().count { part in it })
    }

    /** Five and a half kilometres, each a second under six minutes, with the heart at 140. */
    private fun aRun(at: Long, climbing: Double = 0.0) = app.features.health.store.let { store ->
        store.putDone(at, sport = 1, seconds = 2_000, metres = 5_560)
        store.putSamples(at, List(2_001) { HealthStore.Sample(at + it, 140, 2.78, 168) })
        store.putRoute(at, List(201) { HealthStore.Point(at + it * 10, -23.55 + it * 0.00025, -46.63, 760.0 + it * climbing, 5.0) }, source = 1)
    }

    /** What Android hands a screen reader about this part. */
    private fun SemanticsNode.info(): AccessibilityNodeInfo = (root as View).accessibilityNodeProvider.createAccessibilityNodeInfo(id)!!

    private fun assertField(name: String, typed: String) {
        type(name, typed)
        val field = find(name, ::inFront) { SemanticsActions.SetText in it.config }.info()
        assertEquals("what is typed in '$name'", typed, "${field.text}")
        assertEquals(name, "${field.hintText}".replace('\u00a0', ' '))
        assertNull("'$name' is said in the place of what is typed in it", field.contentDescription)
    }

    private fun assertOneStop(name: String) {
        assertSees(name)
        assertEquals("the stops of '$name' in ${heard()}", 1, heard().count { it.startsWith(name) })
    }

    /** The row called [name] is one stop, which says whether it is on, and a tap on it turns it. */
    private fun assertTurns(name: String) {
        assertOneStop(name)
        fun state() = "${find(name, ::inFront) { SemanticsProperties.ToggleableState in it.config }.info().stateDescription}"
        val was = state()
        assertTrue("'$name' is '$was'", was == "Ativado" || was == "Desativado")
        tap(name)
        assertTrue("'$name' is still '$was'", await { state() == if (was == "Ativado") "Desativado" else "Ativado" })
    }

    @Test
    fun `a row that turns something on and off is one switch`() {
        show()
        go(Tab.BAND)
        type("Buscar qualquer ajuste", "contraste")
        assertTurns("Alto contraste")
        go(Route.AppRules("com.example.chat"))
        assertTurns("Prioridade")
        go(Route.WeatherMusic)
        assertTurns("Música")
        go(Route.SettingsSub(SettingsPage.HEART_RATE))
        assertTurns("Medir durante o dia")
        go(Route.SettingsSub(SettingsPage.SLEEP_TRACKING))
        assertTurns("Celular na hora de dormir")
        go(Route.Alarms)
        tap("Novo alarme")
        tap("OK")
        assertTurns("Despertador inteligente")
    }

    @Test
    fun `a switch beside its name is said once`() {
        aDay()
        show()
        go(Route.Alerts)
        assertOneStop("Notificações na pulseira")
        go(Route.Sleep())
        tap("Adicionar detalhes")
        assertTurns("Marcar esta noite como atípica")
        tap("Perguntar sobre esta noite")
        assertTurns("Incluir datas e horários exatos")
    }

    @Test
    fun `a row that opens something says so, and its switch only turns it`() {
        show()
        go(Route.Alarms)
        assertSees("06:30")
        assertEquals(2, heard().count { it.startsWith("06:30") })
        assertEquals("Editar alarme", inFront().first { words(it).startsWith("06:30") }.config[SemanticsActions.OnClick].label)
        assertEquals(emptyList<String>(), scraps())
    }

    /** What a screen reader can do with the row called [name], from where it stops. */
    private fun actions(name: String): List<String> {
        val row = inFront().first { words(it).startsWith(name) && it.config.isMergingSemanticsOfDescendants }.info()
        assertTrue("nothing stops at '$name'", row.isScreenReaderFocusable)
        return row.actionList.mapNotNull { it.label?.toString() }
    }

    @Test
    fun `a row that is dragged can be moved from where a screen reader stops`() {
        app.features.qrCodes.add("Clube de compras", "7891234567895", "EAN_13")
        app.features.qrCodes.add("Passe de ônibus", "0042 1187", "QR_CODE")
        show()
        go(Route.BandWidgets)
        assertEquals(listOf("Mover Esta semana para cima", "Mover Esta semana para baixo"), actions("Esta semana"))
        assertTurns("Esta semana")
        go(Route.QrCodes)
        assertOneStop("Clube de compras")
        assertEquals(listOf("Mover Clube de compras para baixo"), actions("Clube de compras"))
        assertEquals(listOf("Mover Passe de ônibus para cima"), actions("Passe de ônibus"))
        app.features.update { it.copy(todayClassic = true) }
        go(Tab.TODAY)
        tap("Escolher cartões do resumo")
        assertEquals(listOf("Mover Minutos ativos para cima", "Mover Minutos ativos para baixo"), actions("Minutos ativos"))
        assertTurns("Luz recebida")
        find("Minutos ativos", ::inFront) { SemanticsActions.CustomActions in it.config }.config[SemanticsActions.CustomActions].first().action()
        tap("Salvar")
        val kept = app.features.state
        assertTrue("${kept.value.todayCardOrder}", await { kept.value.todayCardOrder.takeLast(3) == listOf("active", "activity", "light") })
        assertEquals(setOf("light"), kept.value.hiddenTodayCards)
    }

    /** Between its two buttons a number is of nothing, and there are up to three of them. */
    @Test
    fun `a goal says what it is of, its buttons too, and it can be moved from its name`() {
        app.features.update { it.copy(dailyGoals = listOf(DailyGoal(GoalKind.CALORIES, 600), DailyGoal(GoalKind.SLEEP, 8))) }
        open()
        tap("Editar")
        for (said in listOf("Calorias, kcal ativas", "Menos, Calorias", "Calorias, 600", "Mais, Calorias", "Sono, 8")) assertHeard(said)
        tap("Mais, Calorias")
        assertHeard("Calorias, 650")
        assertEquals(LiveRegionMode.Polite, parts().first { "650" in words(it) }.config.getOrNull(SemanticsProperties.LiveRegion))
        assertEquals(listOf("Mover Calorias para baixo"), actions("Calorias"))
        assertEquals(listOf("Mover Sono para cima"), actions("Sono"))
        inFront().first { words(it).startsWith("Sono") && it.config.isMergingSemanticsOfDescendants }.config[SemanticsActions.CustomActions].single().action()
        tap("Salvar metas")
        assertTrue("${app.features.state.value.dailyGoals}", await { app.features.state.value.dailyGoals.map { it.kind } == listOf(GoalKind.SLEEP, GoalKind.CALORIES) })
    }

    /** Its sentence is said once, where its words are, and again where it is asked whether to delete it: two rules may begin alike. */
    @Test
    fun `a rule is turned and deleted by when it acts`() {
        val rules = app.features.automations
        assertTrue(await { rules.view.value != null })
        rules.edit { listOf(AutomationRule("1", Trigger.WorkoutStarted, Action.LetThrough(Audience.CALLS))) }
        open()
        go(Route.Automations)
        assertHeard("Quando eu começar um treino, deixe passar só chamadas")
        assertHeard("Quando eu começar um treino")
        assertHeard("Excluir a regra: Quando eu começar um treino")
        tap("Quando eu começar um treino")
        assertTrue("still on", await { rules.view.value?.rules?.single()?.enabled == false })
        assertEquals(emptyList<String>(), scraps())
        tap("Excluir a regra: Quando eu começar um treino")
        assertSees("Excluir a regra “Quando eu começar um treino, deixe passar só chamadas”?")
        assertEquals(emptyList<String>(), scraps())
        tap("Excluir")
        assertTrue("still there", await { rules.view.value?.rules?.isEmpty() == true })
    }

    @Test
    fun `a field says what it is for and what was typed in it`() {
        show()
        go(Route.GoalPauses)
        assertField("Motivo (opcional)", "gripe")
        go(Route.AppRules("com.example.chat"))
        assertField("Enviar somente se contiver, Adicione palavras separadas por vírgula", "urgente")
        go(Route.QuickReplies)
        assertField("Resposta 2", "Estou dirigindo")
        go(Tab.BAND)
        assertField("Buscar qualquer ajuste", "meta")
        go(Route.WorldClocks)
        tap("Adicionar cidade")
        assertField("Buscar cidades", "toquio")
        assertHeard("Tóquio, UTC+9 · Asia/Tokyo")
    }

    @Test
    fun `the fields of a code say what they are for and what was typed in them`() {
        show()
        go(Route.QrCodes)
        tap("Adicionar código")
        assertField("Nome na pulseira", "Site")
        assertHeard("Protocolo https://")
    }

    @Test
    fun `the field of the key says what it is for and what was typed in it`() {
        open(setup = true)
        band.connect()
        assertField("Chave de autenticação", "00112233")
    }

    @Test
    fun `a value that goes up and down is said with its name, and on its own when it changes`() {
        show()
        go(Route.GoalPauses)
        assertHeard("Dias, 1")
        tap("Mais, 1")
        assertHeard("Dias, 2")
        assertEquals(LiveRegionMode.Polite, parts().first { words(it) == "2" }.config.getOrNull(SemanticsProperties.LiveRegion))
    }

    @Test
    fun `a kilometre of a run is one sentence, with its pace in words`() {
        aDay()
        aRun(at(7), climbing = 0.5)
        show()
        go(Route.Workout(at(7)))
        assertHeard("Quilômetro 1: 6 min por km, 140 bpm")
        assertHeard("Últimos 0,6 km: 5 min 58 s por km, 140 bpm")
        tap("Ver cadência e subida")
        assertHeard("Quilômetro 1: 6 min por km, 140 bpm, 168 passos por minuto, subida de 16 m")
        tap("Exportar e privacidade da rota")
        assertHeard("Compartilhar como GPX")
    }

    @Test
    fun `a figure is heard with its unit and a zone with its time`() {
        aDay()
        aRun(at(7))
        show()
        go(Route.Workout(at(7)))
        assertHeard("5,6, km")
        assertHeard("Duração, 33:20")
        assertEquals("${heard()}", 5, heard().count { Regex(".+, .+ bpm, \\d+:\\d\\d, \\d+%").matches(it) })
    }

    @Test
    fun `a workout with no distance says what its time is`() {
        aDay()
        app.features.health.store.putStrength(at(7), seconds = 2_000)
        show()
        go(Route.Workout(at(7)))
        assertHeard("Duração: 33:20")
    }

    @Test
    fun `what the colours of a ribbon mean is told once`() {
        aDay()
        aRun(at(7))
        show()
        go(Route.Workout(at(7)))
        assertOnce("a largura é o movimento")
        go(Route.Sleep())
        assertOnce("Quanto mais fundo o sono, mais baixa a fita")
    }

    @Test
    fun `a signal of the night is one stop, with its value and what is usual of it`() {
        aDay()
        show()
        go(Route.Discoveries)
        assertHeard("Sono: 6h 42m. No seu normal: 6h 24m a 7h 00m em dias de trabalho")
        assertEquals(emptyList<String>(), scraps())
    }

    @Test
    fun `a day of the older Hoje is heard whole, with the goals it met`() {
        aDay()
        app.features.update { it.copy(todayClassic = true) }
        show()
        assertHeard("${onStrip(today)}, 1 de 3 metas atingidas")
        assertHeard("Calorias: 252 de 600 kcal")
        assertHeard("Sono: 6h 42m de 8 h")
        assertEquals(emptyList<String>(), scraps())
    }

    /** The line of now opens nothing, so there is no button around it to join its hour to what it says. */
    @Test
    fun `the day as a list is heard line by line, that of now too`() {
        aDay()
        show()
        tap(app.getString(R.string.line_open_day))
        app.features.update { it.copy(todayList = true) }
        val said = await { heard().any(Regex("22:2\\d, Agora")::matches) }
        assertTrue("${heard()}", said)
        assertHeard("23:28, Hora de dormir")
    }

    @Test
    fun `each connection of the list is a stop of its own`() {
        show()
        // The row of the page tells the last three: of one minute, only their notes tell them apart.
        repeat(3) { ConnectionHistoryStore.record(app, connected = it % 2 == 0, note = "$it") }
        go(Route.SettingsSub(SettingsPage.CONNECTION))
        tap("Conexões recentes")
        assertSees("Apagar histórico")
        assertEquals("${heard()}", ConnectionHistoryStore.list(app).size, heard().count { Regex("(Hoje|Ontem), \\d\\d:\\d\\d.· (Conectado|Desconectado)( \\(\\d\\))?").matches(it) })
    }

    /** What a screen reader says by itself as something opens. Of a node that is covered Android isn't told. */
    private fun announced() = nodes().filter { SemanticsProperties.PaneTitle in it.config }.map { "${it.info().paneTitle}" }

    @Test
    fun `the name of a page is told as it opens`() {
        open()
        assertEquals("a tab has its name on its button", emptyList<String>(), announced())
        go(Route.Sleep())
        assertEquals(listOf("Sono"), announced())
        go(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
        assertEquals("that of the page under it is told no more", listOf("Conexão Saúde"), announced())
        back()
        assertEquals(listOf("Sono"), announced())
        go(Route.Setup)
        assertEquals(listOf("Escolha sua pulseira"), announced())
    }

    @Test
    fun `a sheet is told once by its title, and a calendar in the words of the app`() {
        withScreenReader()
        show()
        go(Route.Tasks)
        tap("Nova tarefa")
        assertEquals(listOf("Tarefas", "Nova tarefa"), spoken())
        tap("Início")
        assertHeard("Escolha a data")
        assertHeard("Digitar a data")
        tap("Digitar a data")
        assertHeard("Digite a data")
        assertHeard("Escolher no calendário")
    }

    @Test
    fun `a quick reply is heard with its number`() {
        show()
        go(Route.QuickReplies)
        assertHeard("Já te ligo Resposta 2")
        assertEquals(emptyList<String>(), scraps())
    }

    @Test
    fun `two measures side by side have one chart to hear`() {
        aDay()
        show()
        go(Route.Explorer)
        assertHeard("Passos em cima, Sono embaixo, dia a dia, Passos: Ainda sem dados, Sono: 6h 42m")
        assertEquals(emptyList<String>(), scraps())
    }

    /** The number is above its name, under it or beside it: heard alone, nobody knows what it is of. */
    @Test
    fun `the big number of a page is heard with what it is of`() {
        atHour(22, 20)
        put("summaries", "ts" to at(0), "steps" to 6_300, "avg_spo2" to 96, "vitality_total" to 70, "updated_at" to at(22))
        val store = app.features.health.store
        store.putManual(listOf(ManualSample(at(9), ManualKind.STRESS, 34), ManualSample(at(9), ManualKind.SPO2, 97)))
        store.putExternal(listOf(ExternalRow("w", "weight", at(7), at(7), tz = null, value = 81.0, app = "com.example")), 1)
        show()
        go(Route.MetricDetail(Metric.SPO2, today))
        assertHeard("Média de hoje, 96%")
        assertHeard("Medição de oxigênio na pulseira, Hoje, 09:00, 97%")
        go(Route.MetricDetail(Metric.STRESS, today))
        assertHeard("Medição de estresse na pulseira, Hoje, 09:00, 34")
        go(Route.OtherAppMetric("weight"))
        assertTrue("${heard()}", await { heard().any { it.startsWith("81,0 kg, com.example · ") } })
        go(Tab.TRENDS)
        assertHeard("Vitalidade · 7 dias, 70")
    }

    @Test
    fun `the weather is heard with its place, and so is that there is none yet`() {
        val sky = OpenMeteo().apply { answers(app.features.weather) }
        fun choose(place: WeatherPlace, degrees: Int) {
            sky[place] = degrees
            app.features.update { it.copy(weatherOn = true, weatherPlace = place) }
        }
        sky.down = true
        choose(WeatherPlace("Curitiba, PR, Brasil", -25.44, -49.28), 14)
        show()
        go(Route.WeatherMusic)
        assertTrue("${heard()}", await { "Curitiba, PR, Brasil, Buscando o clima…" in heard() })
        sky.down = false
        choose(WeatherPlace("Recife, PE, Brasil", -8.05, -34.9), 31)
        assertTrue("${heard()}", await { heard().any { it.startsWith("Recife, PE, Brasil · agora, 31°, ") } })
    }

    /** What to do is said when it changes. A number each second would talk over it. */
    @Test
    fun `while breathing only what to do is said, and the time left has its name`() {
        show()
        go(Route.Breathing)
        tap("10 min")
        // Otherwise each frame drawn moves the phone's clock by itself, and the session is over as soon as it begins.
        ShadowChoreographer.setPaused(true)
        tap("Começar")
        assertTrue("${heard()}", await { heard().any { Regex("Tempo restante: \\d:\\d\\d").matches(it) } })
        assertEquals(emptyList<String>(), scraps())
    }
}
