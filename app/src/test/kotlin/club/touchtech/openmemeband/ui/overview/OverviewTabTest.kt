package club.touchtech.openmemeband.ui.overview

import android.content.Intent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Volume
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.data.DelayClock
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.FakeHealthConnect
import club.touchtech.openmemeband.health.HealthConnectAccess
import club.touchtech.openmemeband.health.TypedBodyStore
import club.touchtech.openmemeband.health.WellbeingStore
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.protocol.activity.Weighing
import club.touchtech.openmemeband.protocol.activity.Weights
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.protocol.overview.HealthNumbers
import club.touchtech.openmemeband.protocol.overview.Overview
import club.touchtech.openmemeband.ui.TourHealthConnect
import club.touchtech.openmemeband.ui.components.ScreenClock
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

/** The tab of the health as a whole: what stands where, what each thing opens, and what it says while there is little or nothing to say. */
class OverviewTabTest : RealOverview() {
    @Test
    fun `each area stands under its state and opens its page`() {
        life.whole()
        openTab()
        assertEquals(
            listOf(
                "Pede atenção", "Pressão arterial", "Movimento", "Mudou em 4 semanas", "Coração", "Peso e corpo", "Dentro do recomendado", "Sono", "Respiração",
                "Nada se destaca", "Condicionamento", "Estresse e recuperação", "Bem-estar", "Ainda são poucos dias", "Glicose e temperatura",
            ),
            names("Pede atenção", until = "O que mudou"),
        )
        assertEquals(listOf("Sem dados nas últimas 4 semanas", "Água e alimentação"), names("Sem dados nas últimas 4 semanas", until = "Mais análises"))
        fun row(of: String) = said().single { it.startsWith("$of, ") }
        assertEquals("Condicionamento, VO₂ máximo: bom para sua idade, 44 ml/kg/min", row("Condicionamento"))
        assertTrue(row("Água e alimentação"), Regex("Água e alimentação, Água · [^,]+, 700 ml").matches(row("Água e alimentação")))
        for (area in HealthArea.entries) assertOpens(Route.HealthArea(area), "$area") { tap(app.getString(area.title).let(::plain)) }
    }

    @Test
    fun `the first card says what needs attention, and a finger on each of its discs opens that page`() {
        life.whole()
        openTab()
        assertTrue("${said()}", "Pressão arterial e movimento pedem atenção, 10 de 11 áreas com dados · 3 mudaram" in said())
        fun strip() = nodes().single { words(it).startsWith("Pede atenção: ") }
        assertEquals(
            "Pede atenção: pressão arterial e movimento. Mudou em 4 semanas: coração, peso e corpo. Dentro do recomendado: sono e respiração. Nada se destaca: condicionamento, " +
                "estresse e recuperação e bem-estar. Ainda são poucos dias: glicose e temperatura. Sem dados nas últimas 4 semanas: água e alimentação",
            words(strip()),
        )
        HealthArea.entries.forEachIndexed { i, area ->
            val at = strip().boundsInRoot
            val disc = Offset(at.left + px(24) + (at.width - px(48)) * (i % 6) / 5, at.top + px(24 + 52 * (i / 6)))
            assertOpens(Route.HealthArea(area), "$area") { finger(strip(), dy = 0f, on = disc) }
        }
    }

    /** With a screen reader one goes from title to title, and doesn't want to hear a hundred stops to get to what changed. */
    @Test
    fun `the titles lead through the page`() {
        life.whole()
        openTab()
        assertEquals(
            listOf(
                "Saúde geral", "Pede atenção", "Mudou em 4 semanas", "Dentro do recomendado", "Nada se destaca", "Ainda são poucos dias", "O que mudou", "O que se recomenda a todo adulto",
                "Sem dados nas últimas 4 semanas", "Mais análises",
            ),
            nodes().filter { SemanticsProperties.Heading in it.config }.map(::words),
        )
    }

    @Test
    fun `what can't wait comes first, and its area's page says it again without leading anywhere`() {
        life.whole()
        life.others(listOf(life.other("body_temp", 0, 38.6, time = "13:20")))
        openTab()
        assertSees("Pressão arterial, movimento e temperatura corporal pedem atenção")
        assertEquals("Relatório", said()[1])
        assertEquals("Febre", said()[3].substringBefore(", "))
        tap("Febre")
        assertEquals(Route.HealthArea(HealthArea.METABOLISM), top)
        assertSees("38,6 °C")
        assertSees("Febre")
        assertFalse(pressable("Febre"))
    }

    @Test
    fun `what changed comes first, and all that was compared on demand`() {
        life.whole()
        openTab()
        assertSees("28 números comparados · 20 sem diferença que dê para notar · 5 em que os dias variam demais para saber")
        assertEquals(listOf("O que mudou", "Últimas 4 semanas contra as 4 anteriores", "Frequência em repouso: 6 bpm a menos", "Passos: 2.200 a mais", "Peso: 2,3 kg a menos em 29 dias"), changed())
        for ((name, area) in listOf("Frequência em repouso: 6" to HealthArea.HEART, "Passos: 2" to HealthArea.MOVEMENT, "Peso: 2,3 kg a menos em 29 dias Passa" to HealthArea.BODY)) {
            assertOpens(Route.HealthArea(area), name) { tap(name) }
        }

        tap("Ver todos os números comparados")
        assertEquals(2 + 28, changed().size)
        assertEquals("only of what surely changed it says by how much", changed().take(2 + 3), changed().take(2) + changed().drop(2).filter { ": " in it })
        // All stand on one scale, and its two ends have their names under the last of them.
        val last = parts().last { words(it) == changed().last() }.boundsInRoot.bottom
        assertEquals(listOf("menos" to true, "mais" to true), parts().filter { words(it) in listOf("menos", "mais") }.map { words(it) to (it.boundsInRoot.top > last) })
        rotate()
        assertSees("Mostrar só o que mudou")
        assertEquals(2 + 28, changed().size)
        assertOpens(Route.HealthArea(HealthArea.SLEEP), "one that is alike") { tap("Sono REM") }
        tap("Mostrar só o que mudou")
        assertEquals(2 + 3, changed().size)
    }

    private fun changed() = names("O que mudou", until = said().first { "números comparados" in it })

    @Test
    fun `what is recommended opens the page of its area`() {
        life.whole()
        openTab()
        assertEquals(
            listOf("Tempo de sono", "Pressão em casa", "Noites com 4 horas ou mais de CPAP", "Minutos ativos por semana"),
            names("O que se recomenda a todo adulto", until = "Sem dados nas últimas 4 semanas").drop(1),
        )
        assertTrue("${said()}", "Minutos ativos por semana, 150 minutos ou mais, 25 min, Abaixo do recomendado" in said())
        assertTrue("${said()}", "Tempo de sono, 7 horas ou mais, 7h 39m, Dentro do recomendado" in said())
        for ((name, area) in listOf("Tempo de sono" to HealthArea.SLEEP, "Pressão em casa" to HealthArea.PRESSURE, "Noites com 4 horas" to HealthArea.BREATHING, "Minutos ativos por semana" to HealthArea.MOVEMENT)) {
            assertOpens(Route.HealthArea(area), name) { tap(name) }
        }
    }

    /** What it shows is read in one go, and until then it has its title and nothing under it. */
    @Test
    fun `it is where it was, after one of its parts and once Android had ended the app`() {
        life.whole()
        open(height = 640, width = 384)
        go(Tab.HEALTH)
        assertSees("pedem atenção")
        finger(nodes().single { SemanticsProperties.VerticalScrollAxisRange in it.config && it.boundsInWindow.width > 0 }, dy = -400f)
        settle(600)
        fun shown() = nodes().filter { words(it).isNotBlank() && it.layoutInfo.isPlaced && it.boundsInWindow.height > 0 }.map { "${words(it)} at ${it.boundsInWindow}" }
        val before = shown()
        assertTrue("$before", before.none { it.startsWith("Saúde geral at") } && before.any { it.startsWith("Tempo de sono") })
        tap("Tempo de sono")
        assertEquals(Route.HealthArea(HealthArea.SLEEP), top)
        back()
        assertTrue("after its part: ${shown()}, not $before", await { shown() == before })
        openAgainFrom(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(app.packageName))
        assertTrue("opened again: ${shown()}, not $before", await { shown() == before })
    }

    @Test
    fun `it leads to the other analyses of the app`() {
        life.whole()
        openTab()
        assertOpens(Route.Discoveries, "discoveries") { tap("Descobertas") }
        assertOpens(Route.Explorer, "explorer") { tap("Explorador") }
        assertOpens(Route.Ask, "ask") { tap("Perguntar") }
        assertOpens(Route.HeartMovers, "movers") { tap("O que mexe com o seu coração") }
        assertOpens(Route.RibbonField, "days side by side") { tap("Dias lado a lado") }
        assertOpens(Route.HomeTests, "home tests") { tap("Testes em casa") }
    }

    /** Somebody who has just begun: a figure for each thing measured, and no word on how it is. */
    @Test
    fun `in the first days it shows what there is and concludes nothing`() {
        for (back in 0L..3) {
            life.night(back)
            if (back > 0) life.worn(back)
        }
        store.notifyChanged()
        openTab()
        assertSees("Ainda são poucos dias para concluir")
        assertGone("Nada pede atenção")
        assertGone("Nada se destaca")
        assertUnder("Coração", "Frequência em repouso: média de 4 noites")
        assertSees("Para comparar, cada período precisa de pelo menos 10 dias.")
        assertGone("Ver todos os números comparados")
    }

    @Test
    fun `with nothing measured each area says what brings its data`() {
        openTab()
        // Whoever skips the first questions tells no weight.
        runBlocking { app.features.update { it.copy(profile = null, weights = Weights()) } }
        assertSees("Nada medido ainda")
        assertEquals(Overview.Headline.NOTHING, overview!!.headline)
        // The card at the top has said it for all.
        assertGone("Sem dados nas últimas 4 semanas")
        assertUnder("Pressão arterial", "Meça em casa com um medidor")
        assertUnder("Bem-estar", "Responda ao diário matinal do app")
        assertEquals(HealthArea.entries.map { plain(app.getString(it.title)) }, names("Sono, Durma com a pulseira", until = "Mais análises"))
        assertOpens(Route.HealthArea(HealthArea.PRESSURE), "a page with nothing") { tap("Pressão arterial") }
    }

    /** The first minutes: the weight that the first questions ask for, and nothing measured yet. */
    @Test
    fun `with only what the profile has there is no title with nothing under it, and nothing typed is said to be lacking`() {
        openTab()
        runBlocking { app.features.update { it.copy(weights = Weights(typed = Weighing(78f, System.currentTimeMillis() / 1_000))) } }
        assertSees("1 de 11 áreas com dados")
        assertGone("O que se recomenda a todo adulto")
        openArea(HealthArea.BODY)
        TypedBodyStore.typed(app, null, 178, System.currentTimeMillis() / 1_000)
        assertTrue("${said()}", await { said().containsAll(listOf("Peso, 78,0 kg, Do seu perfil · hoje", "Altura, 178 cm, Do seu perfil · hoje")) })
        assertSees("Gordura corporal, massa magra, água corporal, massa óssea e metabolismo basal. O que for registrado entra aqui sozinho.")
    }

    /** Whoever comes back after months: nothing of now, and the way to what there was. */
    @Test
    fun `with nothing of these weeks it says where the days before them are`() {
        life.others(listOf(life.other("water", 75, 700.0)))
        openTab()
        runBlocking { app.features.update { it.copy(profile = null, weights = Weights()) } }
        assertSees("O que foi medido antes está na página de cada parte abaixo.")
        assertEquals(Overview.Headline.NOTHING, overview!!.headline)
        assertGone("Nada medido ainda")
        assertEquals("said once, over all of them", 1, said().count { "Sem dados nas últimas 4 semanas" in it })
        assertUnder("Água e alimentação", "Água · ")
        assertUnder("Pressão arterial", "Meça em casa com um medidor")
    }

    /** That there is nothing is a word on somebody's health like any other: it is only said once it is known. */
    @Test
    fun `until the data are read nothing is said of them`() {
        life.whole()
        for (page in listOf(Route.HealthArea(HealthArea.HEART), null)) {
            open(height = 9_000, width = 384)
            // An answer that was kept would be there at once.
            store.notifyChanged()
            busyDatabase()
            if (page != null) go(page) else go(Tab.HEALTH)
            assertEquals("Lendo seus dados…", said().let { it[it.indexOf("Últimas 4 semanas") + 1] })
            assertEquals("${said()}", emptyList<String>(), said().filter { "Sem dados" in it || "Nada" in it || it == "Como é calculado" })
            freeDatabase()
            assertSees(if (page != null) "Mudou em 4 semanas" else "Pressão arterial e movimento pedem atenção")
            assertGone("Lendo seus dados…")
            dropScreen()
        }
    }

    @Test
    fun `what comes in while it is open is there without leaving the tab`() {
        life.whole()
        openTab()
        assertSees("Sem dados nas últimas 4 semanas")
        life.others((1L..2).map { life.other("water", it, 1_500.0) })
        store.notifyCopied()
        assertGone("Sem dados nas últimas 4 semanas")
        assertEquals(listOf("Ainda são poucos dias", "Glicose e temperatura", "Água e alimentação"), names("Ainda são poucos dias", until = "O que mudou"))

        life.kept(life.weighed(0, 71.3).copy(number = 2_000))
        store.notifyChanged()
        assertSees("11 de 11 áreas com dados")

        // What the user says of themselves is in none of the tables.
        openArea(HealthArea.MIND)
        assertFalse("${said()}", said().any { it.startsWith("Humor") })
        // With what came before all worked out, only the mood itself can ask for a new answer.
        pass(Duration.ofSeconds(5))
        WellbeingStore.save(app, Wellbeing.Mood("a", life.at(0, "09:00"), 4))
        assertTrue("${said()}", await { "Humor, 4,0 de 5, Pulseira · hoje" in said() })
    }

    /** The clock goes on and nothing is measured. What looks at it every ten minutes begins anew with the tab, once that has been out of sight for a while. */
    @Test
    fun `a fever is no news a day later`() {
        life.whole()
        life.others(listOf(life.other("body_temp", 0, 38.6, time = "13:20")))
        openTab()
        assertSees("Pressão arterial, movimento e temperatura corporal pedem atenção")
        ScreenClock.millis = { System.currentTimeMillis() + 24 * 3_600_000 }
        leave()
        pass(Duration.ofSeconds(8))
        comeBack()
        assertSees("Pressão arterial e movimento pedem atenção")
        assertGone("Febre")
        // It is still among what was measured in these weeks.
        assertUnder("Glicose e temperatura", "Glicose no sangue: média de 3 dias")
    }

    @After
    fun theRealClock() {
        ScreenClock.millis = System::currentTimeMillis
    }

    /** As while the band sends its files one by one. */
    @Test
    fun `many changes one after another are worked out a few at a time, and the last one is not left out`() {
        life.whole()
        openTab()
        fun weight() = overview!!.areas.first { it.area == HealthArea.BODY }.numbers.first { it.kind == HealthNumbers.WEIGHT }.value
        /** When the [nth] weighing that comes in now has been worked out, by the clock that the app waits by. */
        fun weighed(nth: Int): Long {
            val kg = 75.0 - nth
            life.kept(life.weighed(0, kg).copy(number = 2_000 + nth))
            store.notifyChanged()
            assertTrue("never worked out again", await { abs(weight()!! - kg) < 0.01 })
            return DelayClock.now()
        }
        val answers = (1..4).map(::weighed)
        val seconds = Duration.ofNanos(answers.last() - answers.first()).toMillis() / 1_000.0
        assertTrue("worked out three times more in $seconds s, with two seconds to wait each time", seconds > 5)

        repeat(20) {
            store.notifyChanged()
            settle(60)
        }
        life.kept(life.weighed(0, 68.3).copy(number = 3_000))
        store.notifyChanged()
        assertTrue("${said()}", await { said().any { it.startsWith("Peso e corpo, ") && "68,3" in it } })
    }

    @Test
    fun `past midnight the four weeks go on with the date`() {
        atHour(23, 50)
        life.whole()
        openTab()
        val before = LocalDate.now().toEpochDay()
        assertEquals(before, overview!!.today)
        later(20)
        assertTrue("still ${overview!!.today}", await { overview!!.today == before + 1 })
        assertSees("Pressão arterial e movimento pedem atenção")
    }

    @Test
    fun `it says the same in English`() {
        life.whole()
        openTab("en-rUS")
        assertSees("Blood pressure and movement need attention")
        assertEquals(emptyList<String>(), said().filter { Regex("[ãõçáéíóú]").containsMatchIn(it) })
    }
}

/** What other apps have written since is asked for when a page of it comes to the front, and not again right away. */
class OverviewOthersTest : RealOverview() {
    private fun drank(back: Long, ml: Double) {
        val at = life.time(back, "09:00").atZone(ZoneId.systemDefault())
        val glass = HydrationRecord(at.toInstant(), at.offset, at.plusMinutes(1).toInstant(), at.offset, Volume.milliliters(ml), Metadata.manualEntry("w$back", 1))
        runBlocking { connect!!.from("com.water") { insertRecords(listOf(glass)) } }
    }

    /** As if so many minutes had gone by since Health Connect was read. */
    private fun ago(minutes: Int) = store.writableDatabase.execSQL("UPDATE external_reads SET read_at = read_at - ${minutes * 60}")

    @Test
    fun `it asks Health Connect when it comes to the front, and again only after five minutes`() {
        TourHealthConnect.turnOn(app)
        openTab()
        assertUnder("Água e alimentação", "Traga de outro app pela Conexão Saúde")

        ago(minutes = 6)
        drank(back = 2, ml = 1_800.0)
        openArea(HealthArea.FOOD)
        assertSees("Água 1.800 ml")

        drank(back = 1, ml = 2_200.0)
        back()
        openArea(HealthArea.FOOD)
        settle(1_500)
        assertSees("Água 1.800 ml")

        ago(minutes = 6)
        leave()
        comeBack()
        assertSees("Água 2.000 ml")
    }

    companion object {
        /** One for each test, however many times its app is closed and opened. */
        private var connect: FakeHealthConnect? = null

        @BeforeClass
        @JvmStatic
        fun ownHealthConnect() {
            HealthConnectAccess.replacement = { connect ?: FakeHealthConnect().also { connect = it } }
        }
    }
}
