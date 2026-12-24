package club.touchtech.openmemeband.ui.control

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.PhoneSettings
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ControlCatalogTest {
    @Test
    fun `whatever the phone keeps has a name in the history`() =
        assertEquals(emptyList<String>(), PhoneSettings.all.map { it.key }.filter { changeTitle(it) == R.string.control_other })
}
