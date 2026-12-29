package club.touchtech.openmemeband.ui

import android.app.Notification
import android.app.NotificationManager
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HomeTestStore
import club.touchtech.openmemeband.protocol.activity.HeartRateRecovery
import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.MetricQuality.Grade
import club.touchtech.openmemeband.protocol.activity.Weighing
import club.touchtech.openmemeband.protocol.activity.Weights
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.protocol.hometest.WalkBody
import club.touchtech.openmemeband.protocol.hometest.WalkDone
import club.touchtech.openmemeband.protocol.hometest.WalkDone.Course
import club.touchtech.openmemeband.protocol.hometest.WalkRun.Stage
import club.touchtech.openmemeband.protocol.hometest.Walked
import club.touchtech.openmemeband.service.HomeWalkService
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.today.dayName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The page of the walk of six minutes: how far the last one went and how that is for somebody like the person, what the band told of it, and every walk there is. */
class WalkTestScreenTest : RealApp() {
    private val today = LocalDate.now()
    private val zone = ZoneId.systemDefault()
    private val now get() = System.currentTimeMillis() / 1000

    /** So many [minute]s after noon. */
    private fun at(daysAgo: Long, minute: Int = 0): Long = today.minusDays(daysAgo).atTime(12, minute).atZone(zone).toEpochSecond()

    private val nothing = WalkBody.Told(before = null, end = null, highest = null, drop = null, steps = null)

    private fun walked(
        at: Long, metres: Double, course: Course? = null, body: WalkBody.Told = nothing, effort: Int? = null, minutes: List<Double> = List(6) { metres / 6 },
        stops: Int? = null, stoppedS: Int? = null, hilly: Boolean? = null, grade: Grade = Grade.GOOD,
    ) = HomeTestStore.save(app, WalkDone(at, Walked(metres, minutes, stops, stoppedS, hilly, MetricQuality(grade, 300, 98)), body, course, effort))

    /** A man of 78 kg. No birthday is near. */
    private fun person(age: Long) = app.features.update { it.copy(profile = UserProfile(178, 78f, today.minusYears(age).minusDays(100), 1, 8_000, 400)) }

    private fun show() {
        open(height = 5000)
        go(Route.WalkTest)
    }

    private fun pages() = ViewModelProvider(activity)[Navigator::class.java].stack.toList()

    /** "ontem", "seg. 21 dez.", as inside a sentence, or as it [begins] a text. */
    private fun day(daysAgo: Long, begins: Boolean = false) =
        activity.resources.dayName(today.minusDays(daysAgo), !begins, today, Locale.forLanguageTag("pt-BR")).replace('\u00a0', ' ')

    /** The text that begins with [start], whole: what a row or a part of a card says. */
    private fun row(start: String): String {
        assertTrue("nothing begins with '$start': ${texts().distinct().take(80)}", await { texts().any { it.startsWith(start) } })
        return texts().first { it.startsWith(start) }
    }

    private val shade get() = shadowOf(app.getSystemService(NotificationManager::class.java))

    @Test
    fun `the last walk says how far it went, and how that is among people alike`() {
        person(age = 56)
        walked(at(1), 612.0)
        show()
        assertEquals("Ontem", under("Último teste"))
        assertEquals(
            "612 m 105% da média de pessoas saudáveis do seu sexo, idade, altura e peso 9 em cada 10 delas andam de 458 a 712 m",
            row("612 m"),
        )
        assertSees("Medido pelo GPS do celular")
        assertSees("Bem medido")
        assertFalse("there is nothing to hold it against", sees("teste anterior"))
        assertFalse("it is alone", sees("A mais longa"))
    }

    @Test
    fun `less than nine in ten people alike is told with what to do, and more with what doesn't count`() {
        person(age = 56)
        walked(at(1), 457.0)
        show()
        assertEquals(
            "457 m 78% da média de pessoas saudáveis do seu sexo, idade, altura e peso " +
                "9 em cada 10 delas andam de 458 a 712 m. Se você andou o mais rápido que conseguiu, vale contar a um médico.",
            row("457 m"),
        )
        walked(at(1), 713.0)
        assertEquals(
            "713 m 122% da média de pessoas saudáveis do seu sexo, idade, altura e peso " +
                "9 em cada 10 delas andam de 458 a 712 m. O teste só vale andando: se você correu em algum trecho, faça outro.",
            row("713 m"),
        )
    }

    @Test
    fun `it goes by the weight of that day`() {
        person(age = 56)
        app.features.update { it.copy(weights = Weights(typed = Weighing(78f, at(1)), measured = Weighing(90f, at(30)))) }
        walked(at(20), 612.0)
        show()
        assertSees("108% da média de pessoas saudáveis")
        assertSees("andam de 440 a 694 m")
        walked(at(0), 612.0)
        assertSees("105% da média de pessoas saudáveis")
    }

    @Test
    fun `without a profile there is the distance alone, and the way to the profile`() {
        walked(at(1), 612.0)
        show()
        app.features.update { it.copy(profile = null) }
        assertExactly("612 m")
        assertSees("Com o seu perfil, o app compara a sua distância com a de pessoas do seu sexo, idade, altura e peso.")
        assertFalse(sees("da média"))
        tap("Preencher o perfil")
        assertEquals(Route.SettingsSub(SettingsPage.PROFILE), pages().last())
    }

    @Test
    fun `whoever is unlike the people of the study is told so`() {
        person(age = 82)
        walked(at(1), 400.0)
        show()
        assertEquals("400 m Não há com quem comparar: o estudo mediu pessoas de 19 a 79 anos, com IMC de 18 a 40", row("400 m"))
        assertFalse("the profile is there", sees("Preencher o perfil"))
    }

    @Test
    fun `what changed since the last walk measured alike is told with its day, and that chance alone may have done it`() {
        walked(at(40), 590.6)
        walked(at(8), 480.0, course = Course(30.0, 16))
        walked(at(1), 612.4)
        show()
        assertSees("21 m a mais que no teste anterior (${day(40)})")
        assertSees("Uma diferença de até 97 m pode vir do acaso")
        walked(at(1), 570.0)
        assertSees("21 m a menos que no teste anterior (${day(40)})")
    }

    @Test
    fun `chance is not named where it cannot have done it, nor where nothing changed`() {
        walked(at(8), 500.0)
        walked(at(1), 598.0)
        show()
        assertSees("98 m a mais que no teste anterior (${day(8)})")
        assertFalse(sees("acaso"))
        walked(at(1), 500.0)
        assertSees("Igual ao teste anterior (${day(8)})")
        assertFalse(sees("acaso"))
    }

    @Test
    fun `of two walks the longer one counts, and both are there`() {
        person(age = 56)
        walked(at(1), 612.0)
        walked(at(1, 37), 598.0)
        show()
        assertTrue(row("612 m"), row("612 m").startsWith("612 m A mais longa de 2 caminhadas 105% da média"))
        assertExactly("Ontem, 12:37 598 m · 102% da média")
        assertExactly("Ontem, 12:00 612 m · 105% da média")
        tap("Ontem, 12:37")
        assertSees("598 m Neste teste vale outra caminhada, mais longa 102% da média")
    }

    @Test
    fun `the first walk of all asks for a second one, and says from when on`() {
        val begun = now - 8 * 60
        walked(begun, 612.0)
        show()
        val free = DateTimeFormatter.ofPattern("HH:mm").withZone(zone).format(Instant.ofEpochSecond((begun + 36 * 60 + 59) / 60 * 60))
        assertSees("É comum andar mais na segunda vez. Descanse e, a partir de $free, faça outra caminhada: vale a mais longa.")
        assertSees("Fazer o teste")
        HomeTestStore.deleteWalk(app, begun)
        walked(now - 50 * 60, 612.0)
        assertSees("É comum andar mais na segunda vez. Se puder, faça outra caminhada agora: vale a mais longa.")
        walked(now - 10 * 60, 620.0)
        assertGone("É comum andar mais na segunda vez")
    }

    @Test
    fun `before the first walk the page says what it takes`() {
        show()
        assertNull(emptyCard("Nenhum teste ainda"))
        assertFalse(sees("Todas as caminhadas"))
        assertFalse(sees("Último teste"))
        tap("Fazer o teste")
        assertEquals(Route.WalkRun, pages().last())
    }

    @Test
    fun `how hard it was is asked of the newest walk, and the answer can be changed or taken back`() {
        val begun = now - 600
        walked(begun, 612.0)
        show()
        assertSees("Quanto esta caminhada exigiu de você?")
        assertTrue("which one: ${texts()}", texts().any { it.endsWith("· 612 m") })
        tap("Dar uma nota")
        assertSees("Pense na caminhada inteira, não só no fim.")
        tap("7 Muito difícil")
        assertTrue(await { HomeTestStore.walks(app).single().effort == 7 })
        assertGone("Quanto esta caminhada exigiu de você?")
        assertExactly("Sua nota 7 de 10 Muito difícil")
        tap("Mudar a nota")
        tap("5 Difícil")
        assertExactly("Sua nota 5 de 10 Difícil")
        tap("Mudar a nota")
        tap("Excluir a nota")
        assertTrue(await { HomeTestStore.walks(app).single().effort == null })
        assertSees("Quanto esta caminhada exigiu de você?")
        assertGone("Sua nota")
    }

    @Test
    fun `nobody is asked about a walk of weeks ago`() {
        walked(at(16), 612.0)
        show()
        assertSees("612 m")
        assertFalse(sees("Quanto esta caminhada exigiu de você?"))
        tap(day(16, begins = true) + ", 12:00")
        assertSees("Excluir a caminhada")
        assertFalse(sees("Dar uma nota"))
    }

    @Test
    fun `the pulse is told before the walk, at its end and at its highest, and how far it fell`() {
        walked(at(1), 612.0, body = WalkBody.Told(before = 72, end = 112, highest = 116, drop = HeartRateRecovery.Drop(24, exact = true), steps = null))
        show()
        listOf("Antes 72 bpm", "No fim 112 bpm", "Maior 116 bpm", "Queda em 1 min 24 bpm").forEach(::assertExactly)
        assertSees("Subiu 40 bpm. Em metade das pessoas saudáveis de um estudo, a subida foi de 25 a 59 bpm.")
        walked(at(1), 612.0, body = WalkBody.Told(before = 72, end = 90, highest = 95, drop = HeartRateRecovery.Drop(9, exact = false), steps = null))
        assertExactly("Queda em 1 min cerca de 9 bpm")
        assertSees("A subida foi pequena: em 3 de cada 4 pessoas saudáveis de um estudo, foi de 25 bpm ou mais.")
    }

    @Test
    fun `steps, speed and rests stand together`() {
        walked(at(1), 612.0, body = nothing.copy(steps = 712), stops = 2, stoppedS = 95)
        show()
        listOf("Passos 712", "Cadência 119 passos/min", "Passada 0,86 m", "Velocidade média 6,1 km/h", "Paradas 2 1 min 35 s ao todo").forEach(::assertExactly)
        walked(at(1), 612.0, stops = 0, stoppedS = 0)
        assertExactly("Paradas Nenhuma")
        assertFalse("the band told of none", sees("Cadência"))
        walked(at(1), 612.0)
        assertGone("Paradas")
        assertExactly("Velocidade média 6,1 km/h")
    }

    @Test
    fun `without a pulse the page doesn't speak of one`() {
        walked(at(1), 612.0)
        show()
        assertSees("Velocidade média")
        assertFalse(sees("Frequência cardíaca"))
        assertFalse(sees("Subiu"))
    }

    @Test
    fun `each minute has its metres`() {
        walked(at(1), 612.0, minutes = listOf(108.2, 104.0, 101.4, 99.9, 98.1, 100.4))
        show()
        assertEquals(listOf(108, 104, 101, 100, 98, 100).mapIndexed { i, m -> "Minuto ${i + 1} · $m m" }, tips("Metros em cada minuto"))
    }

    @Test
    fun `what made the measure worse is told, and what makes the way another one`() {
        walked(at(1), 612.0, hilly = true, grade = Grade.WEAK)
        show()
        assertSees("Pouco medido")
        assertSees("O sinal estava fraco: tome a distância como aproximada")
        assertSees("O caminho subiu ou desceu mais de 20 m, e isso muda a distância. O teste pede chão plano.")
        walked(at(1), 612.0, hilly = false, grade = Grade.FAIR)
        assertSees("Medido em parte")
        assertFalse(sees("O sinal estava fraco"))
        assertFalse(sees("O caminho subiu"))
    }

    @Test
    fun `a walk on a measured course says how long that was, and how often it was walked`() {
        walked(at(8), 612.0)
        walked(at(1), 487.5, course = Course(30.0, 16))
        show()
        assertSees("Percurso de 30 m, andado 16 vezes")
        assertFalse("the phone's place had nothing to do with it", texts().any { it.startsWith("Medido pelo GPS") })
        assertFalse(sees("teste anterior"))
        walked(at(1), 487.5, course = Course(400.0, 1), grade = Grade.FAIR)
        assertSees("Percurso de 400 m, andado 1 vez")
        assertSees("Medido em parte")
    }

    @Test
    fun `from two tests on there is a chart with the longest walk of each`() {
        person(age = 56)
        walked(at(40), 560.0)
        walked(at(12), 598.0)
        walked(at(12, 40), 612.0)
        walked(at(1), 605.0)
        show()
        assertEquals(
            listOf("${day(40, begins = true)} · 560 m · 96% da média", "${day(12, begins = true)} · 612 m · 105% da média", "Ontem · 605 m · 103% da média"),
            tips("Distância em cada teste"),
        )
        assertSees("9 em cada 10 pessoas como você")
        assertFalse("none is left out", sees("Só os testes"))
    }

    @Test
    fun `the chart holds only walks measured alike against each other, and says so`() {
        walked(at(40), 560.0)
        walked(at(12), 612.0)
        walked(at(6), 480.0, course = Course(30.0, 16))
        walked(at(1), 605.0)
        show()
        app.features.update { it.copy(profile = null) }
        assertTrue(await { tips("Distância em cada teste") == listOf("${day(40, begins = true)} · 560 m", "${day(12, begins = true)} · 612 m", "Ontem · 605 m") })
        assertSees("Só os testes medidos pelo GPS do celular")
        assertFalse("nobody knows with whom to compare", sees("9 em cada 10"))
        walked(at(0), 470.0, course = Course(30.0, 15))
        assertSees("Só os testes no percurso de 30 m")
        HomeTestStore.deleteWalk(app, at(6))
        assertGone("Seus resultados")
    }

    @Test
    fun `each walk opens with all there is of it, and is deleted only after a question`() {
        person(age = 56)
        walked(at(9), 560.0, body = WalkBody.Told(before = 70, end = 101, highest = 104, drop = null, steps = 700), effort = 4)
        walked(at(1), 612.0)
        show()
        tap(day(9, begins = true) + ", 12:00")
        assertSees("560 m 96% da média")
        listOf("Antes 70 bpm", "Passos 700", "Sua nota 4 de 10 Um pouco difícil").forEach(::assertExactly)
        tap("Excluir a caminhada")
        assertSees("Excluir esta caminhada?")
        tap("Cancelar")
        assertEquals(2, HomeTestStore.walks(app).size)
        tap("Excluir a caminhada")
        tap("Excluir")
        assertTrue(await { HomeTestStore.walks(app).map { it.walked.metres } == listOf(612.0) })
        assertGone("Excluir a caminhada")
        assertGone("Antes 70 bpm")
    }

    @Test
    fun `a walk under way has its way back, and is over for good once its result was seen`() {
        val notice = Notification.Builder(app, "home_tests").setSmallIcon(android.R.drawable.ic_media_play).build()
        val walk = app.features.health.walk
        walk.look(30.0)
        walk.begin()
        show()
        app.getSystemService(NotificationManager::class.java).notify(HomeWalkService.ID, notice)
        assertSees("Voltar à caminhada")
        assertFalse("one at a time", sees("Fazer o teste"))
        assertNotNull(shade.getNotification(HomeWalkService.ID))
        pass(Duration.ofSeconds(35))
        assertTrue(await { walk.state.value?.stage == Stage.WALKING })
        assertTrue(walk.turn())
        assertSees("Voltar à caminhada")
        pass(Duration.ofMinutes(7))
        assertTrue(await { HomeTestStore.walks(app).size == 1 })
        assertSees("Percurso de 30 m, andado 1 vez")
        assertTrue(await { walk.state.value == null })
        assertTrue(await { shade.getNotification(HomeWalkService.ID) == null })
        assertSees("Fazer o teste")
        assertFalse(sees("Voltar à caminhada"))
    }

    @Test
    fun `whoever only looks for the signal has no walk under way`() {
        app.features.health.walk.look(30.0)
        show()
        assertSees("Fazer o teste")
        assertFalse(sees("Voltar à caminhada"))
    }
}
