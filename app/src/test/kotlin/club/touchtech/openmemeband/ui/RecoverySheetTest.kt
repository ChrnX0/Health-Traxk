package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.GuidancePrefs
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putHrv
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.protocol.activity.ReadinessFeedback.LOOKS
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The recovery score opened up: each thing it is made of beside what is usual for it, and what lowered it most. */
class RecoverySheetTest : InTheMorning() {
    private val offset get() = ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds

    private fun day(back: Long, resting: Int? = null, load: Int? = null) {
        val day = LocalDate.now().minusDays(back).atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
        store.putSummary(DailySummary(day, offset, restingHr = resting, trainingLoadDay = load), day + 80_000)
    }

    /**
     * Six weeks of nights, each until 07:00, begun at [bed] so many days ago, with an HRV of 46 to 50 ms and a resting heart rate of 54 to 56.
     * Last night's are [hrv] and [resting].
     */
    private fun nights(hrv: Double = 48.0, resting: Int = 54, bed: (back: Long) -> String = { "23:00" }) {
        for (back in 0L..41L) {
            night(back, bed(back) to "07:00")
            store.putHrv(HealthStore.Hrv(at(bed(back), back), at("07:00", back), offset, if (back == 0L) hrv else 46.0 + back % 5, 90, 90), "night$back")
            day(back, resting = if (back == 0L) resting else 54 + (back % 3).toInt())
        }
    }

    @Test
    fun `every part says what was measured beside what is usual for it`() {
        daysOff()
        nights()
        open()
        tap("Recuperação")
        assertSees("Nada baixou muito a sua pontuação.")
        assertUnder("VFC da noite", "75 de 100 · 50% da pontuação")
        assertSees("48 ms · seu normal 44 a 52 ms")
        assertUnder("Horas de sono", "75 de 100 · 31% da pontuação")
        assertSees("8h 00m · seu normal 7h 43m a 8h 17m")
        assertUnder("Frequência em repouso", "100 de 100 · 19% da pontuação")
        assertSees("54 bpm · seu normal 53 a 57 bpm")
    }

    @Test
    fun `what lowered the score most is told, each thing in its own words`() {
        daysOff()
        nights(hrv = 44.0)
        open()
        tap("Recuperação")
        assertSees("A VFC noturna ficou mais baixa que na maioria das suas noites.")
        assertSees("44 ms · seu normal 44 a 52 ms")
        nights(resting = 58)
        store.notifyChanged()
        assertSees("A frequência em repouso ficou mais alta que na maioria dos seus dias.")
        assertSees("58 bpm · seu normal 53 a 57 bpm")
        nights()
        // The same training for weeks, and then a week of more than twice as much.
        for (back in 1L..56L) day(back, load = if (back <= 7) 110 else 50)
        store.notifyChanged()
        assertSees("A carga de treino recente aumentou.")
        assertUnder("Treino recente", "45 de 100 · 20% da pontuação")
        assertSees("Forma física na véspera: Carga muito elevada")
    }

    @Test
    fun `a short night is told of as what lowered the score`() {
        daysOff()
        nights { back -> if (back == 0L) "00:30" else "23:00" }
        open()
        tap("Recuperação")
        assertSees("Você dormiu menos que na maioria das suas noites.")
        assertSees("6h 30m · seu normal 7h 43m a 8h 17m")
        tap("Alça do painel")
        go(Tab.TRENDS)
        assertSees("Você dormiu menos que na maioria das suas noites.")
    }

    @Test
    fun `what the user leaves out is no part of the score, and is not what lowered it`() {
        daysOff()
        nights { back -> if (back == 0L) "00:30" else "23:00" }
        GuidancePrefs.changeLeftOut(app) { it + Readiness.Factor.SLEEP }
        open()
        tap("Recuperação")
        assertSees("Nada baixou muito a sua pontuação.")
        assertUnder("VFC da noite", "75 de 100 · 73% da pontuação")
        assertGone("6h 30m · seu normal")
    }

    /** Nine hours before a day off and seven before the others: eight are few for the one and many for the other. */
    @Test
    fun `on a day off it is one's other days off that a night is held against`() {
        daysOff(0, 1)
        nights { back -> if (back == 0L) "23:00" else if (back % 7 < 2) "22:00" else "00:00" }
        open()
        tap("Recuperação")
        assertSees("Você dormiu menos que na maioria das suas folgas.")
        assertSees("8h 00m · seu normal 8h 41m a 9h 19m nas folgas")
    }

    @Test
    fun `and on a working day one's other working days`() {
        daysOff(1, 2)
        nights { back -> if (back == 0L) "01:00" else if (back % 7 in 1L..2L) "22:00" else "00:00" }
        open()
        tap("Recuperação")
        assertSees("Você dormiu menos que na maioria dos seus dias de trabalho.")
        assertSees("6h 00m · seu normal 6h 43m a 7h 17m em dias de trabalho")
    }

    @Test
    fun `the page says what the score got right, what it doesn't follow, and at which answers the app looks`() {
        daysOff()
        nights()
        open()
        tap("Recuperação")
        tap("Sobre Recuperação")
        assertSees("em 7 de cada 10 comparações")
        assertSees("Ela não acompanhou tensão nem ansiedade.")
        assertSees("Com ${LOOKS.dropLast(1).joinToString()} e ${LOOKS.last()} respostas suas")
    }
}
