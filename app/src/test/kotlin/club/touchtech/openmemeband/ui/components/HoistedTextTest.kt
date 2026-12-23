package club.touchtech.openmemeband.ui.components

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HoistedTextTest {
    @Test
    fun `an older keystroke coming back does not undo a newer one`() {
        val text = HoistedText("")
        assertTrue(text.typed("a"))
        assertTrue(text.typed("ab"))
        assertFalse(text.arrived("a"))
        assertFalse(text.arrived("ab"))
    }

    @Test
    fun `keystrokes skipped on the way back are forgotten`() {
        val text = HoistedText("")
        text.typed("a")
        text.typed("ab")
        text.typed("abc")
        assertFalse(text.arrived("abc"))
        // Someone else going back to "a" is a real change now.
        assertTrue(text.arrived("a"))
    }

    @Test
    fun `clearing from outside replaces what the field shows`() {
        val text = HoistedText("")
        text.typed("a")
        text.arrived("a")
        assertTrue(text.arrived(""))
        assertFalse(text.typed(""))
    }

    @Test
    fun `a value changed by the owner replaces what was typed`() {
        val text = HoistedText("")
        text.typed("A")
        assertTrue(text.arrived("a"))
        assertFalse(text.typed("a"))
    }

    @Test
    fun `typing a letter and deleting it settles on the shorter text`() {
        val text = HoistedText("")
        text.typed("a")
        text.typed("ab")
        text.typed("a")
        assertFalse(text.arrived("a"))
        assertFalse(text.arrived("ab"))
        assertFalse(text.arrived("a"))
    }
}
