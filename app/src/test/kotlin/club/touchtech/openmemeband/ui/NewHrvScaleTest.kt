package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.HealthIngest
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.hrv
import club.touchtech.openmemeband.health.nightFile
import club.touchtech.openmemeband.health.putRaw
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** From one day to the next an updated app tells smaller numbers of the nights of before, which has nothing to do with the heart. JUnit 4, for Robolectric. */
class NewHrvScaleTest : RealUse() {
    private val store get() = app.features.health.store
    private val title = "Sua VFC noturna mudou de escala"

    private fun nights(): List<HealthStore.Hrv> = store.hrv(0, Long.MAX_VALUE)

    private fun night(back: Long) {
        val bed = LocalDate.now().minusDays(back + 1).atTime(23, 0).atZone(ZoneId.systemDefault()).toEpochSecond()
        val file = nightFile(bed, minutes = 420) { 14.0 }
        store.putRaw(file)
        HealthIngest(store).ingest(file)
    }

    private fun change(sql: String) = store.writableDatabase.execSQL(sql)

    private fun openAgain(meanwhile: () -> Unit = {}) {
        closedByAndroid(meanwhile = meanwhile)
        open()
        connected()
    }

    @Test
    fun `whoever knew the numbers of before is told so until it is closed, and can read how they are worked out`() {
        for (back in 1L..3) night(back)
        val right = nights()
        assertEquals(3, right.size)
        use()
        assertGone(title)

        // As the version before left them.
        openAgain { change("UPDATE hrv SET account = NULL, rmssd = rmssd + 10") }
        assertTrue("$right ${nights()}", await { nights() == right })
        assertSees(title)
        assertSees("Os números ficaram menores, mas nada mudou em você.")
        tap("Como é calculado")
        assertSees("A pulseira guarda os batimentos em passos de 40 ms")
        tap("OK")
        openAgain()
        assertSees(title)

        tap("Fechar o aviso sobre a VFC noturna")
        assertGone(title)
        openAgain()
        settle(2_000)
        assertGone(title)
    }

    @Test
    fun `whoever never had a number is told nothing`() {
        night(1)
        val right = nights()
        use()
        // What an update finds of the nights of an app that knew nothing of HRV.
        openAgain { change("UPDATE hrv SET start = -1, end_ts = -1, tz = NULL, rmssd = NULL, windows = NULL, used = NULL, account = NULL") }
        assertTrue("$right ${nights()}", await { nights() == right })
        settle(2_000)
        assertGone(title)
    }
}
