package club.touchtech.openmemeband.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.health.*
import club.touchtech.openmemeband.ui.lists.CycleViewModel
import club.touchtech.openmemeband.ui.nav.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class CacaApp3Test : CacaAppBase() {
    private val today get() = LocalDate.now()
    private fun d(tag: String) = texts().forEach { println("DUMP $tag | ${it.take(200).replace("\n", " / ")}") }
    private fun nodes() = roots().flatMap { all(it.semanticsOwner.rootSemanticsNode) }
    private fun fields() = nodes().filter { it.config.getOrNull(SemanticsActions.SetText) != null }
    private fun typed() = nodes().mapNotNull { it.config.getOrNull(SemanticsProperties.EditableText)?.text }
    private fun type(text: String, field: Int = 0) { fields()[field].config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(text)); settle(500) }
    private fun has(s: String) = texts().any { s in it }
    private fun rotate() { controller.recreate(); activity = controller.get(); settle(2500) }

    @Test fun `titulo da semana em dia antigo`() {
        seed("/tmp/seed.db"); open(); go(Route.MetricDetail(Metric.STEPS, today.minusDays(21)))
        texts().filter { "semana" in it.lowercase() || "dez" in it || "nov" in it }.take(15).forEach { println("DUMP semana | ${it.take(150)}") }
        assertFalse("dia de 21 dias atrás mostra 'Esta semana'", texts().any { it.startsWith("Esta semana") })
    }

    @Test fun `girar guarda o sintoma digitado`() {
        open(height = 891); go(Route.Symptoms); tap("Anotar sintoma"); settle(1200)
        type("Dor no joelho"); println("OUT antes ${typed()}"); assertTrue("Dor no joelho" in typed())
        rotate(); println("OUT depois ${typed()} janelas ${windows().size}")
        assertTrue("o digitado sumiu", "Dor no joelho" in typed())
    }

    @Test fun `girar guarda a pergunta digitada`() {
        open(height = 891); go(Route.WristQuestions)
        type("Tomou agua"); assertTrue("Tomou agua" in typed()); rotate(); println("OUT depois ${typed()}"); assertTrue("Tomou agua" in typed())
    }

    @Test fun `girar guarda o alarme em edicao`() {
        open(height = 891); go(Route.QrCodes); d("qr"); tap("Adicionar"); settle(1000); d("qr2"); println("OUT campos ${fields().size}")
    }

    @Test fun `girar mantem a respiracao em andamento`() {
        open(height = 891); go(Route.Breathing); tap("10 min"); settle(120); tap("Começar"); settle(180); d("resp1")
        val going = has("Parar") || has("Encerrar"); assertTrue("começou", going)
        rotate(); d("resp2"); assertFalse("voltou ao início", has("Começar"))
    }

    @Test fun `campo cortado mostra o que salva`() {
        open(height = 891); go(Route.WristQuestions); val s = "a".repeat(400)
        type(s); val one = typed().first().length; type(s + "bbb"); val two = typed().first().length
        println("OUT tamanho mostrado: $one depois $two"); assertEquals("mostra mais do que guarda", one, two)
    }

    @Test fun `ciclo passado esquecido pode ser registrado`() {
        open(); app.features.cycle.setEnabled(true); settle(500)
        val vm = ViewModelProvider(activity)[CycleViewModel::class.java]
        vm.started(today.minusDays(5)); settle(500); vm.ended(today.minusDays(1)); settle(500)
        vm.started(today.minusDays(33)); settle(800)
        println("OUT periodos ${vm.data.value.periods}"); assertEquals(2, vm.data.value.periods.size)
    }

    @Test fun `relatorio e tela usam o mesmo resumo do dia`() {
        seed("/tmp/seed.db")
        val f = Class.forName("club.touchtech.openmemeband.ui.today.HealthReportSheetKt").declaredMethods.first { it.name == "reportDays" }.apply { isAccessible = true }
        fun rest() = (f.invoke(null, store, 7) as List<*>).map { day -> day!!.javaClass.getDeclaredField("values").apply { isAccessible = true }.get(day).toString() }
        println("OUT antes ${rest()}")
        store.writableDatabase.execSQL("UPDATE summaries SET ts = ts - 3600, tz = tz")
        val after = rest(); println("OUT resumo 1 h antes ${after}")
        open(); go(Route.MetricDetail(Metric.HEART_RATE, today.minusDays(3))); texts().filter { "epouso" in it }.forEach { println("DUMP fc | ${it.take(200)}") }
        assertTrue("relatório perdeu o repouso", after.dropLast(1).all { "RESTING_HR" in it })
    }

    @Test fun `interruptor do resumo com notificacao negada`() {
        SleepBriefing.setEnabled(app, true); println("OUT permissao ${SleepBriefing.hasPermission(app)}")
        open(); go(Route.SettingsSub(SettingsPage.SLEEP_TRACKING))
        nodes().filter { it.config.getOrNull(SemanticsProperties.ToggleableState) != null }.forEach { println("OUT chave ${it.config[SemanticsProperties.ToggleableState]} | ${words(it)}") }
    }

    @Test fun `um formato de hora so`() {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "12")
        seed("/tmp/seed.db"); open()
        val h24 = Regex("\\b(1[3-9]|2[0-3]):\\d{2}\\b"); val h12 = Regex("\\d{1,2}:\\d{2}\\s?(AM|PM|a\\.?\\s?m\\.?|p\\.?\\s?m\\.?)", RegexOption.IGNORE_CASE)
        fun look(tag: String) { val t = texts(); println("OUT $tag 24h=${t.mapNotNull { h24.find(it)?.value }.take(5)} 12h=${t.mapNotNull { h12.find(it)?.value }.take(5)}") }
        look("hoje")
        listOf(Route.Sleep(), Route.Sleep(null, club.touchtech.openmemeband.ui.today.Period.WEEK), Route.MetricDetail(Metric.HEART_RATE), Route.TrainingCalendar, Route.Symptoms, Route.Automations, Route.Tasks, Route.Alarms, Route.DisplayLock, Route.Alerts, Route.LifeModes, Route.WristQuestions, Route.Discoveries, Route.SettingsSub(SettingsPage.SLEEP_TRACKING), Route.SettingsSub(SettingsPage.DATA_BACKUPS)).forEach { go(it, 1500); look(it.toString()) }
    }
}
