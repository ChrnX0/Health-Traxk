package club.touchtech.openmemeband.ui.overview

import club.touchtech.openmemeband.health.HeartAnswers
import club.touchtech.openmemeband.health.HeartAnswersStore
import club.touchtech.openmemeband.health.LabStore
import club.touchtech.openmemeband.protocol.labs.LabMarker
import club.touchtech.openmemeband.protocol.labs.LabResult
import club.touchtech.openmemeband.protocol.labs.LabSign
import club.touchtech.openmemeband.ui.nav.Route
import java.time.LocalDate
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CacaLabsHeartScoreTest : RealOverview() {
    @Test
    fun `com diabetes, glicose mais nova nao pode apagar a HbA1c da nota do coracao`() {
        val today = LocalDate.now().toEpochDay()
        HeartAnswersStore.save(app, HeartAnswers(diabetes = true))
        LabStore.put(app, LabResult(0, today - 60, LabMarker.HBA1C.key, "", 6.8, unit = LabMarker.HBA1C.unit))
        LabStore.put(app, LabResult(0, today - 5, LabMarker.GLUCOSE.key, "", 115.0, unit = LabMarker.GLUCOSE.unit))
        openTab()
        go(Route.HealthHeart)
        assertSees("Açúcar no sangue")
        assertSees("6,8")
    }

    @Test
    fun `glicose menor que 126 nao pode disparar aviso de faixa de diabetes`() {
        val today = LocalDate.now().toEpochDay()
        LabStore.put(app, LabResult(0, today - 10, LabMarker.GLUCOSE.key, "", 126.0, sign = LabSign.UNDER, unit = LabMarker.GLUCOSE.unit))
        openTab()
        go(Route.HealthHeart)
        assertSees("das 8 partes")
        assertFalse("Glicose < 126 mg/dL foi tratada como >= 126 (faixa de diabetes): ${texts()}", sees("faixa de diabetes"))
    }

    @Test
    fun `nao-HDL menor que 130 nao pode receber 60 pontos como se fosse 130 exato`() {
        val today = LocalDate.now().toEpochDay()
        LabStore.put(app, LabResult(0, today - 10, LabMarker.NON_HDL.key, "", 130.0, sign = LabSign.UNDER, unit = LabMarker.NON_HDL.unit))
        openTab()
        go(Route.HealthHeart)
        assertSees("das 8 partes")
        assertFalse("Não-HDL < 130 mg/dL recebeu 60 pontos como se fosse 130 exato: ${texts()}", sees("60 de 100 pontos"))
    }
}
