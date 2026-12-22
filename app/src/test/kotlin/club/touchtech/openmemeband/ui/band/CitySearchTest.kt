package club.touchtech.openmemeband.ui.band

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CitySearchTest {
    @Test
    fun `a city is found with or without its accents`() {
        assertEquals(searchKey("são paulo"), searchKey("Sao Paulo"))
        assertEquals("brasilia", searchKey("Brasília"))
        assertEquals("", searchKey(""))
    }
}
