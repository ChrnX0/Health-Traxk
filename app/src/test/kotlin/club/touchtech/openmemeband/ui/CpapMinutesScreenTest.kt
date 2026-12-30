package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.CpapRead
import club.touchtech.openmemeband.health.putCpap
import club.touchtech.openmemeband.health.putCpapRead
import club.touchtech.openmemeband.health.putCpapSettings
import club.touchtech.openmemeband.protocol.airsense.AirSenseSettings
import club.touchtech.openmemeband.protocol.airsense.MaskKind
import club.touchtech.openmemeband.protocol.airsense.TherapyMode
import club.touchtech.openmemeband.protocol.cpap.BreathingEvent
import club.touchtech.openmemeband.protocol.cpap.CpapDetail
import club.touchtech.openmemeband.protocol.cpap.CpapMinute
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.protocol.cpap.MachineEvent
import club.touchtech.openmemeband.protocol.cpap.Spread
import androidx.compose.ui.semantics.SemanticsProperties
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What only the CPAP itself tells of a night, on the page of that night: each minute, more numbers, and how it was set. */
class CpapMinutesScreenTest : RealCpap() {
    private fun time(clock: String) = at(clock, 1, "07:30")

    /** Twenty minutes of leak over the limit of a nasal mask around 02:10, and the pressure at its highest at 04:50. */
    private fun machine(mask: MaskKind = MaskKind.NASAL, mode: TherapyMode = TherapyMode.AUTOSET, leaking: Boolean = true) {
        val on = time("23:50")
        val off = time("07:20")
        val minutes = (0 until ((off - on) / 60).toInt()).map { i ->
            val at = on + i * 60
            val leak = if (leaking && at >= time("02:00") && at < time("02:20")) 30.0 else 4.0
            CpapMinute(at, if (at == time("04:50")) 12.4 else 9.0, 7.0, leak, 14.0, 6.5)
        }
        val night = CpapNight(
            evening(1), usageMinutes = 450, ahi = 0.5, leak = 26.0,
            machine = listOf(MachineEvent("maskOn", on), MachineEvent("maskOff", off)),
            breathing = listOf(BreathingEvent("hypopnea", time("00:35"), time("00:35") + 14, 14)),
        )
        val detail = CpapDetail(
            obstructive = 0.3, central = 0.2, cheyneStokes = 0.0, leak = Spread(4.0, 26.0, 40.0),
            inspiratory = Spread(9.0, 11.0, 12.4), expiratory = Spread(7.0, 9.0, 10.4), breaths = Spread(14.0, 18.0, 25.0), volume = Spread(0.46, 0.6, 0.9),
        )
        app.features.health.store.putCpapRead(listOf(CpapRead(night, detail, off, minutes, 0)))
        app.features.health.store.putCpapSettings(
            listOf(AirSenseSettings(time("12:00") - 86_400, mode, 6.0, 14.0, 4.0, 2.0, false, 20, false, mask, false, 4, 27.0)),
        )
    }

    private fun page() {
        open(height = 9_000)
        go(Route.CpapNight(evening(1)))
    }

    @Test
    fun `the minutes say when the leak was large and the pressure highest, and are in a chart and a table`() {
        sleptInStages(ago = 1)
        machine()
        page()
        assertSees("Minuto a minuto")
        assertSees("O vazamento chegou a 24,0 L/min ou mais por 20 min, a maior parte perto das 02:09.")
        assertSees("A pressão chegou ao ponto mais alto, 12,4 cmH₂O, às 04:50, no estágio REM.")
        val told = touched("Pressão, vazamento e respiração em cada minuto", 300 / 450f).orEmpty().replace("\uFEFF", "")
        assertTrue(told, told.startsWith("04:5") && told.endsWith("vazamento 4,0 L/min · 14 respirações · 6,5 L de ar"))
        tap("Ver em texto")
        assertSees("00:00 – 01:00")
    }

    @Test
    fun `the numbers and the settings are those of that night`() {
        machine()
        page()
        assertSees("Apneias obstrutivas por hora")
        assertSees("Vazamento em 95% da noite")
        assertSees("26,0 L/min")
        assertSees("Vazamento grande para uma máscara desse tipo.")
        assertFalse("myAir's row beside the machine's", texts().any { it.startsWith("Vazamento 26") })
        assertSees("Ajustes daquela noite")
        assertSees("AutoSet")
        assertSees("Pressão mínima")
        assertSees("Nasal")
        assertFalse("nothing grew and shrank", sees("Respiração que cresce"))
    }

    @Test
    fun `a full face mask has its own limit, and a fixed pressure has no highest moment`() {
        machine(mask = MaskKind.FULL_FACE, mode = TherapyMode.CPAP)
        page()
        assertSees("O vazamento ficou abaixo de 36,0 L/min a noite toda.")
        assertFalse(sees("ponto mais alto"))
        assertFalse(sees("Vazamento grande"))
    }

    @Test
    fun `a night that came from myAir has neither the minutes nor the settings`() {
        machine()
        app.features.health.store.putCpap(listOf(CpapNight(evening(2), usageMinutes = 400, ahi = 0.2)))
        open(height = 9_000)
        go(Route.CpapNight(evening(2)))
        assertSees("Tempo de uso 6h 40m")
        assertFalse(sees("Minuto a minuto") || sees("Ajustes daquela noite"))
    }

    /** A night whose mask went on twenty seconds into a minute, with the leak large in that minute alone, on a CPAP whose clock was [ahead] seconds fast. */
    private fun short(ahead: Int = 0, measured: Int = 450) {
        val on = time("23:50")
        val off = time("07:20")
        val minutes = (0 until measured).map { i -> CpapMinute(on + i * 60, 9.0, 7.0, if (i == 0) 30.0 else 4.0, 14.0, 6.5) }
        val night = CpapNight(evening(1), usageMinutes = 450, machine = listOf(MachineEvent("maskOn", on + 20), MachineEvent("maskOff", off)))
        app.features.health.store.putCpapRead(listOf(CpapRead(night, CpapDetail(), off, minutes, ahead)))
    }

    private fun set(applied: Long, mask: MaskKind) = AirSenseSettings(applied, TherapyMode.CPAP, 9.0, 9.0, 9.0, 0.0, false, 0, false, mask, false, 4, 27.0)

    @Test
    fun `the minute that the mask went on in is one of the night`() {
        short()
        app.features.health.store.putCpapSettings(listOf(set(time("12:00") - 86_400, MaskKind.NASAL)))
        page()
        assertSees("por 1 min")
    }

    @Test
    fun `the settings of a night are those of its end by the clock of the CPAP`() {
        short(ahead = 3_600)
        app.features.health.store.putCpapSettings(listOf(set(time("12:00") - 86_400, MaskKind.NASAL), set(time("07:00"), MaskKind.FULL_FACE)))
        page()
        assertSees("Máscara Facial")
    }

    @Test
    fun `a night measured only in part is not said to have leaked little all of it`() {
        short(measured = 200)
        app.features.health.store.putCpapSettings(listOf(set(time("12:00") - 86_400, MaskKind.FULL_FACE)))
        page()
        assertFalse("half of the night was never measured", sees("a noite toda"))
        assertSees("nos minutos medidos")
    }

    @Test
    fun `the chart of the minutes is one stop for a screen reader`() {
        machine()
        page()
        val lanes = parts().filter { words(it).startsWith("até ") }
        assertEquals(4, lanes.size)
        assertTrue("read out one by one", lanes.all { SemanticsProperties.HideFromAccessibility in it.config })
    }
}
