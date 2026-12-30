package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.putCpap
import club.touchtech.openmemeband.protocol.cpap.BreathingEvent
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.protocol.cpap.MachineEvent
import club.touchtech.openmemeband.ui.nav.Route
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** One night of the CPAP: what it counted, each thing it noted at its hour, and the stage of the band's sleep that it fell in. */
class CpapNightScreenTest : RealCpap() {
    private val chart = "Cada pausa e a máscara, hora a hora"
    private val byStage = "Em cada estágio do sono"
    private val kinds = "O que o CPAP anotou"
    private val numbers = "Os números do CPAP"
    private val score = "Nota do myAir"
    private val toSleep = "Ver o sono desta noite"

    private fun page(evening: LocalDate = evening(1), fontScale: Float = 1f) {
        open(height = 7_000, fontScale = fontScale)
        go(Route.CpapNight(evening))
    }

    /** Straight into the phone, for what the account of the tests never says. */
    private fun kept(night: CpapNight) = app.features.health.store.putCpap(listOf(night))

    private fun mask(vararg times: String) = times.mapIndexed { i, time -> MachineEvent(if (i % 2 == 0) "maskOn" else "maskOff", at(time, 1, "07:30")) }

    private fun event(name: String, time: String, seconds: Int) = at(time, 1, "07:30").let { BreathingEvent(name, it, it + seconds, seconds) }

    @Test
    fun `the night says how it went, and each event its hour, its length and its stage of sleep`() {
        used(ago = 1)
        sleptInStages(ago = 1)
        signedIn()
        page()
        assertEquals(listOf("Eventos por hora 0,5", "Tempo de uso 7h 20m", "Máscara 23:50 – 07:20"), from("Eventos por hora", 3))
        assertEquals(
            listOf(
                "Hipopneia · 00:35 · 14 s · Leve", "Apneia obstrutiva · 02:10 · 18 s · Profundo", "Apneia central · 04:05 · 11 s · Leve",
                "Apneia obstrutiva · 04:50 · 26 s · REM", "RERA · 06:30 · 12 s · Leve",
            ),
            tips(chart),
        )
        // The mask off from 3:10 to 3:20 is light sleep without it, and the effort of 6:30 isn't one that the CPAP counts.
        assertEquals(listOf("Profundo 1 evento em 1h 30m", "Leve 2 eventos em 5h 00m", "REM 1 evento em 50 min"), under(byStage, 3))
        assertFalse(sees("Fora do sono da pulseira"))
    }

    /** With large text the events go under the stage, and there they began at its patch of colour. */
    @Test
    fun `the events of a stage begin where its name does`() {
        used(ago = 1)
        sleptInStages(ago = 1)
        signedIn()
        page(fontScale = 2f)
        assertSees("1 evento em 1h 30m")
        val (name, events) = listOf("Profundo", "1 evento em 1h 30m").map { text -> parts().last { words(it) == text }.boundsInRoot }
        assertTrue("$events isn't under $name", events.top >= name.bottom - 1)
        assertEquals(name.left, events.left, 1f)
    }

    @Test
    fun `each kind of event says what it is and how many there were`() {
        used(ago = 1)
        signedIn()
        page()
        assertEquals(
            listOf(
                "Apneia obstrutiva A passagem do ar se fechou, ou quase 2 vezes",
                "Apneia central A passagem do ar ficou aberta, mas a respiração parou 1 vez",
                "Hipopneia A respiração enfraqueceu, sem parar 1 vez",
                "RERA Um esforço crescente para respirar, que termina em um breve despertar. Não entra nos eventos por hora. 1 vez",
            ),
            under(kinds, 4),
        )
    }

    @Test
    fun `the numbers are those of myAir, each with its unit, and its score says what it is made of`() {
        used(ago = 1)
        signedIn()
        page()
        assertEquals(
            listOf(
                "Apneias por hora 0,4", "Hipopneias por hora 0,1", "Tempo em apneia 1 min 21 s", "Vazamento da máscara 4,8 L/min",
                "Máscara colocada 2 vezes", "23:50 – 03:10 · 3h 20m", "03:20 – 07:20 · 4h 00m",
            ),
            under(numbers, 7),
        )
        assertEquals(
            listOf(
                "96 de 100", "Tempo de uso 70 de 70 pontos", "Vedação da máscara 16 de 20 pontos", "Eventos por hora 5 de 5 pontos",
                "Tirar e pôr a máscara 5 de 5 pontos", "A conta é da ResMed, não deste app.",
            ),
            under(score, 6),
        )
    }

    @Test
    fun `the list of events opens on request, in order`() {
        used(ago = 1)
        sleptInStages(ago = 1)
        signedIn()
        page()
        assertFalse("open before anybody asked", sees("02:10 · 18 s · Profundo"))
        tap("Cada evento")
        assertSees("02:10 · 18 s · Profundo")
        assertEquals(
            listOf(
                "Hipopneia 00:35 · 14 s · Leve", "Apneia obstrutiva 02:10 · 18 s · Profundo", "Apneia central 04:05 · 11 s · Leve",
                "Apneia obstrutiva 04:50 · 26 s · REM", "RERA 06:30 · 12 s · Leve",
            ),
            texts().filter { Regex(" \\d\\d:\\d\\d · \\d+ s").containsMatchIn(it) },
        )
    }

    @Test
    fun `each pause the band recorded shows the pulse around it, and says that it is no diagnosis`() {
        used(ago = 1)
        kept(ago = 1, blocks = 48)
        signedIn()
        page()
        assertSees("Cada evento")
        assertTrue("${texts()}", await { texts().any { "5 eventos · com o pulso" in it } })
        tap("Cada evento")
        assertSees("O app só mostra")
        // The four that the CPAP counts; the effort to breathe is no pause.
        assertTrue("${texts()}", await { texts().count { "Pulso de 60 a 60 bpm" in it } == 4 })
    }

    @Test
    fun `a recording that comes while the page is open shows its pulse`() {
        used(ago = 1)
        signedIn()
        page()
        tap("Cada evento")
        assertSees("RERA")
        kept(ago = 1, blocks = 48)
        assertSees("O app só mostra")
    }

    @Test
    fun `a minute in which the band saw no pulse says so`() {
        used(ago = 1)
        kept(ago = 1, blocks = 48, seen = listOf(0, 0, 0))
        signedIn()
        page()
        tap("Cada evento")
        assertSees("Sem pulso gravado neste minuto")
        assertFalse(sees("Pulso de"))
    }

    @Test
    fun `without a recording of the night the events say nothing of the pulse`() {
        used(ago = 1)
        signedIn()
        page()
        tap("Cada evento")
        assertSees("RERA")
        assertFalse(sees("com o pulso"))
        assertFalse(sees("O app só mostra"))
        assertFalse(sees("pulso gravado"))
    }

    @Test
    fun `without the band's sleep the events have their hour alone`() {
        used(ago = 1)
        signedIn()
        page()
        assertEquals(
            listOf("Hipopneia · 00:35 · 14 s", "Apneia obstrutiva · 02:10 · 18 s", "Apneia central · 04:05 · 11 s", "Apneia obstrutiva · 04:50 · 26 s", "RERA · 06:30 · 12 s"),
            tips(chart),
        )
        assertSees("A pulseira não registrou os estágios do sono nestas horas.")
        assertFalse(sees(byStage))
        assertFalse("there is no sleep to go to", sees(toSleep))
    }

    @Test
    fun `a sleep that the band recorded only in part leaves the rest outside`() {
        used(ago = 1)
        slept(ago = 1, asleep = "01:10", awake = "04:20")
        signedIn()
        page()
        // The two of 2:10 and 4:05 in that sleep, those of 0:35 and 4:50 outside it. The mask was on for all of it but ten minutes.
        assertEquals(listOf("Leve 2 eventos em 3h 00m", "Fora do sono da pulseira 2 eventos"), under(byStage, 2))
        assertTrue(tips(chart).let { "Hipopneia · 00:35 · 14 s" in it && "Apneia central · 04:05 · 11 s · Leve" in it })
        // What has no colour in the chart began where the colours do, to the left of the names over it.
        val (stage, outside) = listOf("Leve", "Fora do sono da pulseira").map { text -> parts().last { words(it) == text }.boundsInRoot.left }
        assertEquals(stage, outside, 1f)
    }

    @Test
    fun `a night without events says so, and shows when the mask was on`() {
        used(ago = 1, ahi = 0.0, events = emptyList())
        sleptInStages(ago = 1)
        signedIn()
        page()
        assertSees("O CPAP não anotou nenhum evento nesta noite.")
        assertEquals(listOf("Máscara · 23:50 – 03:10 · 3h 20m", "Máscara · 03:20 – 07:20 · 4h 00m"), tips(chart))
        assertEquals(listOf("Profundo nenhum em 1h 30m", "Leve nenhum em 5h 00m", "REM nenhum em 50 min"), under(byStage, 3))
        assertFalse(sees(kinds) || sees("Cada evento"))
    }

    /** Near the end of a long stretch, the middle of the short one after it is closer to the finger. */
    @Test
    fun `a touch tells of the stretch with the mask that is under it`() {
        sleptInStages(ago = 1)
        kept(CpapNight(evening(1), usageMinutes = 440, ahi = 0.0, breathing = emptyList(), machine = mask("23:50", "06:00", "06:10", "07:20")))
        page()
        // The chart goes from 23:40 to 7:30, 470 minutes: these are 5:20 and 6:50.
        assertEquals("Máscara · 23:50 – 06:00 · 6h 10m", touched(chart, 340 / 470f))
        assertEquals("Máscara · 06:10 – 07:20 · 1h 10m", touched(chart, 430 / 470f))
    }

    @Test
    fun `a night of which only the summary came doesn't pass for one without events`() {
        used(ago = 1)
        myAir.timelineFault = """{"data":null,"errors":[{"message":"x","errorType":"ValidationError"}]}"""
        signedIn()
        page()
        assertSees("Esta noite veio só com o resumo, sem a hora dos eventos.")
        assertEquals(listOf("Eventos por hora 0,5", "Tempo de uso 7h 20m"), from("Eventos por hora", 2))
        assertFalse(sees(chart) || sees(kinds) || sees("Cada evento") || sees("nenhum evento") || sees("Tempo em apneia"))
        assertSees("Máscara colocada 2 vezes")
    }

    @Test
    fun `an empty list doesn't contradict the events an hour`() {
        kept(CpapNight(evening(1), usageMinutes = 440, ahi = 2.5, breathing = emptyList(), machine = mask("23:50", "07:10")))
        page()
        assertSees("Esta noite veio só com o resumo, sem a hora dos eventos.")
        assertFalse(sees("nenhum evento"))
    }

    @Test
    fun `without the events an hour the time of use leads, and it is said`() {
        kept(CpapNight(evening(1), usageMinutes = 412))
        page()
        assertEquals(listOf("Tempo de uso 6h 52m", "Esta noite veio sem os eventos por hora."), from("Tempo de uso", 2))
        assertFalse("a number that nobody gave", sees("Eventos por hora") || sees(numbers) || sees(score) || sees("—"))
    }

    @Test
    fun `an event without an hour and one of an unknown name are shown as they came`() {
        val hourless = BreathingEvent("obstructiveApnea", null, null, 20)
        kept(CpapNight(evening(1), 300, 0.4, breathing = listOf(hourless, event("flowLimitation", "01:00", 90)), machine = mask("23:50", "05:00")))
        page()
        assertEquals(listOf("flowLimitation · 01:00 · 1 min 30 s"), tips(chart))
        assertEquals(
            listOf("Apneia obstrutiva A passagem do ar se fechou, ou quase 1 vez", "flowLimitation O app não conhece este nome, que veio assim da ResMed 1 vez"),
            under(kinds, 2),
        )
        tap("Cada evento")
        assertSees("Apneia obstrutiva sem hora · 20 s")
    }

    /** Nobody knows for how long the mask was on, nor which stage had the pause without an hour. */
    @Test
    fun `without the end of the mask the stages have their events alone`() {
        val hourless = BreathingEvent("centralApnea", null, null, null)
        sleptInStages(ago = 1)
        kept(CpapNight(evening(1), 300, 0.4, breathing = listOf(event("hypopnea", "00:35", 14), hourless, event("rera", "02:00", 0)), machine = mask("23:50")))
        page()
        assertEquals(listOf("Profundo nenhum", "Leve 1 evento", "REM nenhum", "Sem hora 1 evento"), under(byStage, 4))
        assertEquals(listOf("Hipopneia · 00:35 · 14 s · Leve", "RERA · 02:00 · Profundo"), tips(chart))
        assertEquals(listOf("Máscara colocada 1 vez", "A partir das 23:50"), under(numbers, 2))
        assertEquals("the hours of the mask beside the use", listOf("Eventos por hora 0,4", "Tempo de uso 5h 00m", "Hora a hora"), from("Eventos por hora", 3))
    }

    /** The band says that the person slept through, the CPAP that the mask was on for the first half alone. */
    @Test
    fun `a stage slept without the mask says so`() {
        sleptInStages(ago = 1)
        kept(CpapNight(evening(1), 190, 0.0, breathing = emptyList(), machine = mask("23:50", "03:00")))
        page()
        assertEquals(listOf("Profundo nenhum em 1h 30m", "Leve nenhum em 1h 40m", "REM sem a máscara"), under(byStage, 3))
    }

    /** Asleep in Lisbon with the phone, back home, on the time of São Paulo: 0:35 there was 21:35 here. */
    @Test
    fun `the hours are those of the place where the night was slept`() {
        val lisbon = ZoneId.of("Europe/Lisbon")
        slept(ago = 1, zone = lisbon)
        fun there(time: String) = at(time, 1, "07:30", lisbon)
        val pause = there("00:35").let { BreathingEvent("hypopnea", it, it + 14, 14) }
        kept(CpapNight(evening(1), 440, 0.1, breathing = listOf(pause), machine = listOf(MachineEvent("maskOn", there("23:50")), MachineEvent("maskOff", there("07:10")))))
        page()
        assertEquals(listOf("Hipopneia · 00:35 · 14 s · Leve"), tips(chart))
        assertSees("23:50 – 07:10")
    }

    @Test
    fun `a night that isn't on the phone says so, and shows up when it comes`() {
        page()
        assertSees("Esta noite do CPAP não está mais no celular.")
        used(ago = 1)
        signedIn()
        assertSees("7h 20m")
        assertGone("Esta noite do CPAP não está mais no celular.")
    }

    @Test
    fun `it is in testing until a night of the CPAP goes with one of the band`() {
        used(ago = 1)
        signedIn()
        page()
        assertSees("em teste")
        tap("Como funciona")
        assertSees("Nenhuma conta de verdade provou ainda")
        assertSees("são para o seu médico")
        sleptInStages(ago = 1)
        readAgain()
        assertGone("em teste")
        assertGone("Nenhuma conta de verdade provou ainda")
        assertSees("são para o seu médico")
    }

    /** The account can be read right and the machine not, or the other way round. */
    @Test
    fun `a night that the machine told waits for a proof of the machine's own`() {
        used(ago = 2)
        sleptInStages(ago = 2)
        signedIn()
        // Too short for an event, so nothing in it shows that the machine is read right.
        bed.slept(ago = 1, "23:00" to 30)
        paired()
        page()
        assertSees("Tempo de uso 30 min")
        assertSees("em teste")
        tap("Como funciona")
        assertSees("Nenhum aparelho de verdade provou ainda")
        assertFalse(sees("Nenhuma conta de verdade provou ainda"))
        go(Route.CpapNight(evening(2)))
        assertSees("Tempo de uso 7h 20m")
        assertGone("em teste")
        back()
        assertSees("em teste")
        bed.slept(ago = 1)
        readTheMachine()
        assertSees("Tempo de uso 7h 30m")
        assertGone("em teste")
        assertGone("Nenhum aparelho de verdade provou ainda")
    }
}
