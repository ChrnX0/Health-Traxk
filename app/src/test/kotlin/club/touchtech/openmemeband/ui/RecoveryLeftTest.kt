package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putHrv
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The band says how long the body still needs, and the hours run down by themselves. Every page tells the same ones. */
class RecoveryLeftTest : InTheMorning() {
    private val zone get() = ZoneId.systemDefault()
    private val offset get() = zone.rules.getOffset(Instant.now()).totalSeconds

    /** Nights enough for a score, and the band's [hours] as they came [minutes] ago. */
    private fun recovering(hours: Int, minutes: Int) {
        for (back in 0L..15L) {
            night(back, "23:00" to "06:30")
            store.putHrv(HealthStore.Hrv(at("23:00", back), at("06:30", back), offset, 48.0 + back % 5, 90, 90), "night${at("23:00", back)}")
        }
        store.putSummary(DailySummary(LocalDate.now().atStartOfDay(zone).toEpochSecond(), offset, recoveryHours = hours), Instant.now().epochSecond - minutes * 60L)
    }

    @Test
    fun `an hour already begun counts on Hoje as it does in the history`() {
        recovering(hours = 12, minutes = 40)
        open()
        tap("Recuperação")
        assertSees("Faltam 12 h de recuperação")
        go(Tab.TRENDS)
        assertSees("Tempo de recuperação")
        assertTrue("${texts()}", await { texts().zipWithNext().any { (label, value) -> label == "Tempo de recuperação" && value == "12 h" } })
    }

    @Test
    fun `once over there is nothing left to tell`() {
        recovering(hours = 1, minutes = 70)
        open()
        tap("Recuperação")
        assertSees("habitual em 30 dias")
        assertGone("de recuperação")
        go(Tab.TRENDS)
        assertSees("Recuperação")
        assertGone("Tempo de recuperação")
    }
}
