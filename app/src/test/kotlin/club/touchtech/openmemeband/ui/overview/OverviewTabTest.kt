package club.touchtech.openmemeband.ui.overview

import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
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
    fun `each subject leads to the page with all of it, and the rest stands under its state`() {
        life.whole()
        openTab()
        assertEquals(
            listOf("Também medido", "10 de 11 áreas com dados · 3 mudaram", "Dentro do recomendado", "Respiração", "Nada se destaca", "Condicionamento", "Estresse e recuperação", "Bem-estar", "Ainda são poucos dias", "Glicose e temperatura"),
            names("Também medido", until = "Sem dados nas últimas 4 semanas"),
        )
        fun row(of: String) = said().single { it.startsWith("$of, ") }
        assertEquals("Condicionamento, VO₂ máximo: bom para sua idade, 44 ml/kg/min", row("Condicionamento"))
        assertTrue(row("Água e alimentação"), Regex("Água e alimentação, Água · [^,]+, 700 ml").matches(row("Água e alimentação")))
        val drawn = mapOf(
            HealthArea.SLEEP to "Sono", HealthArea.HEART to "Coração", HealthArea.MOVEMENT to "Movimento", HealthArea.PRESSURE to "Pressão", HealthArea.BODY to "Peso",
        )
        for (area in HealthArea.entries - drawn.keys) assertOpens(Route.HealthArea(area), "$area") { tap(app.getString(area.title).let(::plain)) }
        for ((area, name) in drawn) {
            tap(name)
            assertOpens(Route.HealthArea(area), name) { tap("Ver tudo deste assunto") }
            // Back from there the same subject is still in sight.
            assertEquals(name, heading())
        }
    }

    @Test
    fun `the buttons go from day to day, and each day is read in words`() {
        life.whole()
        openTab()
        assertSees("Pressão arterial e movimento pedem atenção")
        tap("Ver um dia inteiro")
        fun read() = texts().filter { "Deitou " in it }
        val first = read()
        assertEquals(1, first.size)
        tap("Dia anterior")
        assertTrue("$first, still", await { read() != first })
        tap("Dia seguinte")
        assertTrue("never back to $first", await { read() == first })
        // From a line of the day to its subject, with that day being read there.
        tap("Sono")
        assertTrue("${texts()}", await { heading() == "Sono" && read().isNotEmpty() && pressable("Voltar às 4 semanas") })
        tap("Voltar às 4 semanas")
        assertTrue("${texts()}", await { read().isEmpty() })
    }

    /** The subject whose name leads the page. */
    private fun heading() = nodes().first { SemanticsProperties.Heading in it.config && it.config.getOrNull(SemanticsProperties.Role) == Role.Tab }.let(::words)

    @Test
    fun `a day is read by a tap and opened by the next, and a finger that stays goes along the days`() {
        life.whole()
        openTab()
        tap("Sono")
        val name = "Sono, 28 dias"
        val one = touched(name, 0.3f)
        assertTrue("$one", await { "Deitou " in chart(name).config.getOrNull(SemanticsProperties.StateDescription).orEmpty() })
        assertGone("Dia seguinte")
        touched(name, 0.3f)
        assertSees("Dia seguinte")
        tap("Fechar painel")
        assertGone("Dia seguinte")
        tap("Voltar às 4 semanas")
        val early = held(name, 0.1f)
        tap("Voltar às 4 semanas")
        val late = held(name, 0.7f)
        assertTrue("$early and $late", early != null && late != null && early != late)
        assertEquals("the page stays where it is under a finger that reads", "Sono", heading())
    }

    @Test
    fun `the day being read is still read once the phone was turned`() {
        life.whole()
        openTab()
        tap("Sono")
        val name = "Sono, 28 dias"
        fun read() = chart(name).config.getOrNull(SemanticsProperties.StateDescription).orEmpty()
        touched(name, 0.3f)
        assertTrue(await { "Deitou " in read() })
        val before = read()
        rotate()
        assertTrue("$before, now ${texts()}", await { heading() == "Sono" && read() == before })
        touched(name, 0.3f)
        assertSees("Dia seguinte")
    }

    @Test
    fun `a day without its measurement is no day of nothing, and one measurement alone is held against no limit`() {
        life.whole()
        openTab()
        for (name in listOf("Pressão", "Peso")) {
            tap(name)
            touched("$name, 28 dias", 0.5f)
            touched("$name, 28 dias", 0.9f)
            assertTrue("$name: ${texts()}", await { texts().any { "Um dia sozinho" in it } || texts().any { "muito alta" in it } })
            assertTrue("$name: ${texts()}", texts().none { "primeira pesagem, de" in it || "Abaixo de 130" in it })
        }
    }

    @Test
    fun `a finger from side to side goes to the next subject and no further than the last`() {
        life.whole()
        openTab()
        assertEquals("Mês", heading())
        for (next in listOf("Sono", "Coração", "Movimento", "Pressão", "Peso", "Peso")) {
            swipe(-240f)
            assertTrue("${heading()}, not $next", await { heading() == next })
        }
        swipe(240f)
        assertTrue(heading(), await { heading() == "Pressão" })
    }

    private fun swipe(dx: Float) {
        val on = nodes().first { SemanticsProperties.VerticalScrollAxisRange in it.config }
        val down = SystemClock.uptimeMillis()
        val from = on.boundsInRoot.center
        fun send(action: Int, x: Float) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, from.y, 0).let {
            (on.root as View).dispatchTouchEvent(it)
            it.recycle()
        }
        send(MotionEvent.ACTION_DOWN, from.x)
        for (i in 1..6) {
            settle(16)
            send(MotionEvent.ACTION_MOVE, from.x + dx * activity.resources.displayMetrics.density * i / 6)
        }
        send(MotionEvent.ACTION_UP, from.x + dx * activity.resources.displayMetrics.density)
        settle(900)
    }

    /** The days go by on their own, and the object that began it ends it too. */
    @Test
    fun `the drawing of a subject lets the days go by`() {
        life.whole()
        openTab()
        tap("Coração")
        assertFalse(pressable("Voltar às 4 semanas"))
        val play = nodes().last { words(it) == "Ver os dias passarem, um por um" && it.config.getOrNull(SemanticsActions.OnClick) != null }
        play.config[SemanticsActions.OnClick].action!!.invoke()
        val seen = mutableSetOf<String>()
        assertTrue("$seen", await {
            chart("Coração, 28 dias").config.getOrNull(SemanticsProperties.StateDescription)?.let(seen::add)
            seen.size > 3
        })
        assertTrue("it never ended", await { !pressable("Voltar às 4 semanas") })
    }

    @Test
    fun `another number opens what it is in its place`() {
        life.whole()
        openTab()
        tap("Sono")
        assertGone("a fase em que o corpo mais descansa")
        tap("Sono profundo")
        assertSees("a fase em que o corpo mais descansa")
        rotate()
        assertSees("a fase em que o corpo mais descansa")
        tap("Sono profundo")
        assertGone("a fase em que o corpo mais descansa")
    }

    /** With a screen reader one goes from title to title, and doesn't want to hear a hundred stops to get to what changed. */
    @Test
    fun `the titles lead through the page`() {
        life.whole()
        openTab()
        val names = listOf(
                "Mês", "Também medido", "Dentro do recomendado",
                "Nada se destaca", "Ainda são poucos dias", "Sem dados nas últimas 4 semanas", "Mais análises",
        )
        val titles = nodes().filter { SemanticsProperties.Heading in it.config }.map(::words)
        assertEquals(titles.toString(), names.size, titles.size)
        assertEquals(names, titles.zip(names) { said, name -> if (said.startsWith(name)) name else said })
    }

    @Test
    fun `what can't wait comes first, and its area's page says it again without leading anywhere`() {
        life.whole()
        life.others(listOf(life.other("body_temp", 0, 38.6, time = "13:20")))
        openTab()
        assertSees("Pressão arterial, movimento e temperatura corporal pedem atenção")
        assertEquals("Febre", said()[0].substringBefore(", "))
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
        tap("O que mudou")
        assertSees("28 números comparados · 20 sem diferença que dê para notar · 5 em que os dias variam demais para saber")
        assertEquals(listOf("O que mudou", "Frequência em repouso: 6 bpm a menos", "Passos: 2.200 a mais", "Peso: 2,3 kg a menos em 29 dias"), changed())
        for ((name, area) in listOf("Frequência em repouso: 6" to HealthArea.HEART, "Passos: 2" to HealthArea.MOVEMENT, "Peso: 2,3 kg a menos em 29 dias Passa" to HealthArea.BODY)) {
            assertOpens(Route.HealthArea(area), name) { tap(name) }
        }

        tap("Ver todos os números comparados")
        assertEquals(1 + 28, changed().size)
        assertEquals("only of what surely changed it says by how much", changed().take(1 + 3), changed().take(1) + changed().drop(1).filter { ": " in it })
        // All stand on one scale, and its two ends have their names under the last of them.
        val last = parts().last { words(it) == changed().last() }.boundsInRoot.bottom
        assertEquals(listOf("menos" to true, "mais" to true), parts().filter { words(it) in listOf("menos", "mais") }.map { words(it) to (it.boundsInRoot.top > last) })
        rotate()
        assertSees("Mostrar só o que mudou")
        assertEquals(1 + 28, changed().size)
        assertOpens(Route.HealthArea(HealthArea.SLEEP), "one that is alike") { tap("Sono REM") }
        tap("Mostrar só o que mudou")
        assertEquals(1 + 3, changed().size)
    }

    private fun changed() = said().let { all -> all.subList(all.indexOfFirst { it.startsWith("O que mudou, ") }, all.indexOfFirst { "números comparados" in it }) }.map { it.substringBefore(", ") }

    @Test
    fun `what is recommended opens the page of its area`() {
        life.whole()
        openTab()
        tap("O que se recomenda a todo adulto")
        assertSees("Abaixo do recomendado")
        assertEquals(
            listOf("Tempo de sono", "Pressão em casa", "Noites com 4 horas ou mais de CPAP", "Minutos ativos por semana"),
            said().let { all -> all.subList(all.indexOfFirst { it.startsWith("O que se recomenda a todo adulto, ") } + 1, all.indexOf("Mais análises")) }.map { it.substringBefore(", ") },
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
        assertTrue("$before", before.none { it.startsWith("Mês at") } && before.any { it.startsWith("Água e alimentação") })
        tap("Água e alimentação")
        assertEquals(Route.HealthArea(HealthArea.FOOD), top)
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
        assertUnder("Respiração", "Oxigênio no sangue: média de 4 noites")
        tap("O que mudou")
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
        assertEquals(listOf("Ainda são poucos dias", "Glicose e temperatura", "Água e alimentação"), names("Ainda são poucos dias", until = said().first { it.startsWith("O que mudou, ") }))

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
        tap("Peso")
        assertTrue("${said()}", await { said().any { "68,3 kg" in it } })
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
