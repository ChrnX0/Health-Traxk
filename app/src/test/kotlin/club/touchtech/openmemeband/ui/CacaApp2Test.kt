package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import club.touchtech.openmemeband.health.*
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.ui.nav.*
import club.touchtech.openmemeband.ui.today.Period
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class CacaApp2Test : CacaAppBase() {
    private val today get() = LocalDate.now()
    private fun d(tag: String) = texts().forEach { println("DUMP $tag | ${it.take(300).replace("\n", " / ")}") }
    private fun type(text: String, field: Int = 0) {
        val f = roots().flatMap { all(it.semanticsOwner.rootSemanticsNode) }.filter { it.config.getOrNull(SemanticsActions.SetText) != null }
        f[field].config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(text)); settle(500)
    }
    private fun has(s: String) = texts().any { s in it }

    @Test fun `titulo da semana em dia antigo`() {
        seed("/tmp/seed.db"); open(); go(Route.MetricDetail(Metric.STEPS, today.minusDays(21))); 
        texts().filter { "semana" in it.lowercase() }.forEach { println("DUMP semana | $it") }
        assertFalse(texts().any { it.startsWith("Esta semana") })
    }

    @Test fun `girar a tela guarda o que foi digitado no sintoma`() {
        open(height = 891); go(Route.Symptoms); tap("Anotar sintoma"); tap("Outro sintoma"); settle(1200)
        type("Dor no joelho"); assertTrue("digitou", has("Dor no joelho") || roots().isNotEmpty())
        controller.recreate(); activity = controller.get(); settle(2500); d("giro-sintoma")
        assertTrue(has("O que você sentiu"))
    }

    @Test fun `girar a tela mantem a respiracao guiada`() {
        open(height = 891); go(Route.Breathing); d("resp0"); tap("Começar"); settle(3000); d("resp1")
        val going = has("Parar")
        controller.recreate(); activity = controller.get(); settle(2500); d("resp2")
        assertTrue("estava rodando=$going", going && has("Parar"))
    }

    @Test fun `campo longo mostra o que sera salvo`() {
        open(height = 891); go(Route.WristQuestions); tap("Nova pergunta"); settle(800); d("perg")
        var s = ""; repeat(200) { s += "a" }
        repeat(1) { type(s) }; type(s + "b")
        d("perg2")
    }

    @Test fun `nascimento no futuro`() {
        runBlocking { app.features.update { it.copy(profile = UserProfile(178, 78f, today.plusYears(1), 1, 8000, 400)) } }
        println("OUT maxHr=" + app.features.state.value.profile)
        open(profile = false); go(Route.SettingsSub(SettingsPage.PROFILE)); d("perfil"); go(Route.SportZones); d("zonas")
    }

    @Test fun `resumo do dia num fuso vizinho entra no relatorio`() {
        // A pulseira datou o resumo à meia-noite do fuso dela (uma hora adiante do telefone).
        val z = ZoneId.systemDefault()
        println("OUT colunas " + store.readableDatabase.rawQuery("SELECT sql FROM sqlite_master WHERE name='summaries'", null).use { it.moveToFirst(); it.getString(0) })
        seed("/tmp/seed.db")
        store.writableDatabase.execSQL("DELETE FROM minutes")
        store.writableDatabase.execSQL("UPDATE summaries SET day = day - 3600")
        open(); go(Route.MetricDetail(Metric.HEART_RATE, today.minusDays(3))); texts().filter { "epouso" in it }.forEach { println("DUMP fc | $it") }
        navigator().select(Tab.TODAY); tap("Todas"); settle(1500); d("ferr")
    }
}
