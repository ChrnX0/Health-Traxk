package club.touchtech.openmemeband.protocol.labs

import kotlin.test.Test
import kotlin.test.assertEquals

class CacaLabsPlaceTest {
    @Test
    fun `resultado menor que em faixa que comeca em zero esta dentro da faixa`() {
        val value = Labs.number("0,3", comma = true)!!
        val low = Labs.number("0,0", comma = true)
        val high = Labs.number("5,0", comma = true)
        val crp = LabResult(
            id = 1,
            day = 20_000,
            marker = LabMarker.CRP.key,
            name = "",
            value = value,
            sign = LabSign.UNDER,
            unit = LabMarker.CRP.unit,
            low = low,
            high = high,
        )
        assertEquals(LabPlace.WITHIN, crp.place)
    }

    @Test
    fun `psa menor que limite de deteccao em faixa zero a quatro esta dentro da faixa`() {
        val value = Labs.number("0,03", comma = true)!!
        val low = Labs.number("0,00", comma = true)
        val high = Labs.number("4,00", comma = true)
        val psa = LabResult(
            id = 2,
            day = 20_000,
            marker = LabMarker.PSA.key,
            name = "",
            value = value,
            sign = LabSign.UNDER,
            unit = LabMarker.PSA.unit,
            low = low,
            high = high,
        )
        assertEquals(LabPlace.WITHIN, psa.place)
    }
}
