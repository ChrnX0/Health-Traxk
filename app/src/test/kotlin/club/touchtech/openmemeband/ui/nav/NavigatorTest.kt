package club.touchtech.openmemeband.ui.nav

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NavigatorTest {
    @Test
    fun `an unfinished setup shows again in a new process`() {
        Navigator().start(onSetup = true)

        // The system ended the process: the activity comes back with a new navigator.
        val restored = Navigator()
        restored.start(onSetup = true)

        assertTrue(restored.setupRoot)
    }

    @Test
    fun `rotation does not bring back a setup that was skipped`() {
        val navigator = Navigator()
        navigator.start(onSetup = true)
        navigator.finishSetup()

        navigator.start(onSetup = true)

        assertFalse(navigator.setupRoot)
    }
}
