package club.touchtech.openmemeband.ui

import android.content.Context
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import club.touchtech.openmemeband.features.*
import club.touchtech.openmemeband.health.*
import club.touchtech.openmemeband.protocol.features.*
import club.touchtech.openmemeband.ui.nav.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.robolectric.shadows.ShadowChoreographer
import java.time.*

class CacaApp4Test : CacaAppBase() {
    @org.junit.After fun relogio() { ShadowChoreographer.setPaused(false) }
    private val today get() = LocalDate.now()
    private fun d(tag: String) = texts().forEach { println("DUMP $tag | ${it.take(200).replace("\n", " / ")}") }
    private fun nodes() = roots().flatMap { all(it.semanticsOwner.rootSemanticsNode) }
    private fun fields() = nodes().filter { it.config.getOrNull(SemanticsActions.SetText) != null }
    private fun typed() = nodes().mapNotNull { it.config.getOrNull(SemanticsProperties.EditableText)?.text }
    private fun type(text: String, field: Int = 0) { fields()[field].config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(text)); settle(500) }
    private fun has(s: String) = texts().any { s in it }
    private fun rotate() { controller.recreate(); activity = controller.get(); settle(2500) }

    @Test fun `titulo da semana em dia antigo`() {
        seed("/tmp/seed.db"); open(); go(Route.MetricDetail(Metric.STEPS, today.minusDays(21)), 6000); d("semana")
        assertFalse("dia de 21 dias atrás mostra 'Esta semana'", has("Esta semana"))
    }

    @Test fun `girar guarda o sintoma digitado`() {
        open(height = 891); go(Route.Symptoms); tap("Dor de cabeça"); settle(2500); println("OUT campos ${fields().size} ${typed()}")
        type("Dor no joelho", 0); println("OUT antes ${typed()}"); assertTrue("Dor no joelho" in typed())
        rotate(); println("OUT depois ${typed()} janelas ${windows().size}"); assertTrue("o digitado sumiu", "Dor no joelho" in typed())
    }

    @Test fun `girar guarda o codigo QR digitado`() {
        open(height = 891); go(Route.QrCodes); tap("Adicionar código"); settle(1200)
        type("exemplo.com/ingresso", 0); type("Ingresso", 1); println("OUT antes ${typed()}")
        rotate(); println("OUT depois ${typed()}"); assertTrue("o digitado sumiu", "Ingresso" in typed())
    }

    @org.junit.Ignore fun `girar guarda a sessao de forca`() {
        open(height = 891); go(Route.StrengthLog); tap("Nova sessão"); settle(1200); type("Supino", 0); println("OUT antes ${typed()}")
        rotate(); println("OUT depois ${typed()}"); assertTrue("o digitado sumiu", "Supino" in typed())
    }

    @Test fun `girar guarda as metas em edicao`() {
        open(height = 891); tap("Editar"); settle(1500); assertTrue("abriu", has("Salvar metas"))
        rotate(); println("OUT folha aberta depois: ${has("Salvar metas")}"); assertTrue(has("Salvar metas"))
    }

    @Test fun `girar mantem a respiracao em andamento`() {
        ShadowChoreographer.setPaused(true); ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        open(height = 891); go(Route.Breathing); tap("10 min"); settle(300); tap("Começar"); settle(1500); d("resp1")
        assertFalse("começou", has("Começar") || has("tensão sente depois"))
        ShadowChoreographer.setPaused(false); rotate(); d("resp2"); assertFalse("voltou ao início", has("Começar"))
    }

    @Test fun `interruptor do resumo com notificacao negada`() {
        app.getSharedPreferences("sleep_briefing", Context.MODE_PRIVATE).edit().putBoolean("enabled", true).commit()
        println("OUT permissao ${SleepBriefing.hasPermission(app)}"); assertFalse(SleepBriefing.hasPermission(app))
        go2(); nodes().filter { it.config.getOrNull(SemanticsProperties.ToggleableState) != null }.forEach { println("OUT t ${it.config[SemanticsProperties.ToggleableState]} | ${words(it)}") }; val k = nodes().first { it.config.getOrNull(SemanticsProperties.ToggleableState) != null && words(it).contains("esumo matinal") }
        println("OUT chave ${k.config[SemanticsProperties.ToggleableState]} | ${words(k)}"); d("resumo")
        assertEquals("ligada sem poder avisar", androidx.compose.ui.state.ToggleableState.Off, k.config[SemanticsProperties.ToggleableState])
    }
    private fun go2() { try { open() } catch (e: IllegalStateException) { println("OUT abrir: ${e.message?.take(80)}") }; go(Route.SettingsSub(SettingsPage.SLEEP_TRACKING)) }

    @Test fun `qualidade do ar em portugues`() {
        @Suppress("UNCHECKED_CAST")
        val s = WeatherFeed::class.java.getDeclaredField("_snapshot").apply { isAccessible = true }.get(app.features.weather) as MutableStateFlow<WeatherSnapshot?>
        runBlocking { app.features.update { it.copy(weatherOn = true, weatherPlace = WeatherPlace("Cidade", 0.0, 0.0)) } }
        open(); go(Route.WeatherMusic)
        s.value = WeatherSnapshot(WeatherPlace("Cidade", 0.0, 0.0), Instant.now(), CurrentWeather(1, 25, 60, 2, 90, 5, 57, "Moderate", 101_300f), emptyList(), emptyList(), ZoneOffset.ofHours(-3))
        settle(1500); d("clima"); assertFalse(texts().any { "moderate" in it.lowercase() })
    }
}
