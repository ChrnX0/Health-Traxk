package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putHrv
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The recovery score opened up: each thing it is made of beside what is usual for it, and what lowered it most. */
class RecoverySheetTest : InTheMorning() {
    /** Six weeks of nights, each until 07:00, begun at [bed] so many days ago, with an HRV of 46 to 50 ms and a resting heart rate of 54 to 56. */
    private fun nights(bed: (back: Long) -> String) {
        val offset = ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds
        for (back in 0L..41L) {
            night(back, bed(back) to "07:00")
            store.putHrv(HealthStore.Hrv(at(bed(back), back), at("07:00", back), offset, 46.0 + back % 5, 90, 90), "night$back")
            val day = LocalDate.now().minusDays(back).atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
            store.putSummary(DailySummary(day, offset, restingHr = 54 + (back % 3).toInt()), day + 80_000)
        }
    }

    @Test
    fun `every part says what was measured beside what is usual for it`() {
        daysOff()
        nights { "23:00" }
        open()
        tap("Recuperação")
        assertSees("Nada baixou muito a sua pontuação.")
        assertUnder("VFC da noite", "69 de 100 · 50% da pontuação")
        assertSees("46 ms · seu normal 45 a 51 ms")
        assertUnder("Horas de sono", "75 de 100 · 31% da pontuação")
        assertSees("8h 00m · seu normal 7h 40m a 8h 20m")
        assertUnder("Frequência em repouso", "88 de 100 · 19% da pontuação")
        assertSees("54 bpm · seu normal 53 a 57 bpm")
    }

    @Test
    fun `a short night is told of as what lowered the score`() {
        daysOff()
        nights { back -> if (back == 0L) "00:30" else "23:00" }
        open()
        tap("Recuperação")
        assertSees("Você dormiu menos que na maioria das suas noites.")
        assertSees("6h 30m · seu normal 7h 40m a 8h 20m")
        tap("Alça do painel")
        go(Tab.TRENDS)
        assertSees("Você dormiu menos que na maioria das suas noites.")
    }

    /** Nine hours before a day off and seven before the others: eight are few for the one and many for the other. */
    @Test
    fun `on a day off it is one's other days off that a night is held against`() {
        daysOff(0, 1)
        nights { back -> if (back == 0L) "23:00" else if (back % 7 < 2) "22:00" else "00:00" }
        open()
        tap("Recuperação")
        assertSees("Você dormiu menos que na maioria das suas folgas.")
        assertSees("8h 00m · seu normal 8h 40m a 9h 20m nas folgas")
    }

    @Test
    fun `and on a working day one's other working days`() {
        daysOff(1, 2)
        nights { back -> if (back == 0L) "01:00" else if (back % 7 in 1L..2L) "22:00" else "00:00" }
        open()
        tap("Recuperação")
        assertSees("Você dormiu menos que na maioria dos seus dias de trabalho.")
        assertSees("6h 00m · seu normal 6h 40m a 7h 20m em dias de trabalho")
    }
}
