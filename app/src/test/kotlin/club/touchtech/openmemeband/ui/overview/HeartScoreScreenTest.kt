package club.touchtech.openmemeband.ui.overview

import club.touchtech.openmemeband.health.HeartAnswersStore
import club.touchtech.openmemeband.health.LabStore
import club.touchtech.openmemeband.protocol.labs.LabMarker
import club.touchtech.openmemeband.protocol.labs.LabResult
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** "Nota do coração": the eight parts, what each lacks, and the answers that only the person has. */
@RunWith(RobolectricTestRunner::class)
class HeartScoreScreenTest : RealOverview() {
    @Test
    fun `counts what the band and the blood tests tell, and says what is missing`() {
        for (back in 30L downTo 0) life.night(back, asleep = 450, resting = 55)
        store.notifyChanged()
        val day = java.time.LocalDate.now().toEpochDay() - 40
        LabStore.put(app, LabResult(0, day, LabMarker.CHOLESTEROL.key, "", 200.0, unit = "mg/dL"))
        LabStore.put(app, LabResult(0, day, LabMarker.HDL.key, "", 50.0, unit = "mg/dL"))
        openTab()
        tap("Nota do coração")
        assertSees("das 8 partes")
        assertSees("7h 30m por noite")
        assertSees("Não-HDL 150")
        assertSees("Responda as 16 perguntas")
    }

    @Test
    fun `keeps the answers as they are given`() {
        openTab()
        go(Route.HealthHeartAnswers)
        tap("Nunca fumei nem usei vape")
        tap("2 colheres de sopa de azeite")
        tap("Salvar a alimentação")
        assertSees("Salvo: 1 de 16.")
        val kept = HeartAnswersStore.read(app)
        assertEquals(setOf(0), kept.diet)
        assertEquals("NEVER", kept.nicotine?.name)
    }
}
