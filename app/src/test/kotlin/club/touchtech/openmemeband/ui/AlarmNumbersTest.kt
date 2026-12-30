package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The number of an alarm is its place in the band's list, and one that is changed goes to the first free place. */
class AlarmNumbersTest : RealUse() {
    /** What the ribbon of Hoje offers to those who can't slide the alarm on it. */
    private fun move(how: String) {
        fun offered(n: SemanticsNode) = n.config.getOrNull(SemanticsActions.CustomActions).orEmpty().firstOrNull { it.label.replace('\u00a0', ' ') == how }
        offered(find("06:30") { offered(it) != null })!!.action()
        settle(300)
    }

    @Test
    fun `an alarm moved on Hoje goes back to its hour`() {
        atHour(20)
        use()
        assertTrue("no alarms were read", await { app.features.alarms.book.value != null })
        go(Tab.TODAY)
        tap(app.getString(R.string.line_open_day))
        move("15 minutos mais tarde")
        tap("Salvar na pulseira")
        assertSees("Despertador mudado na pulseira")
        assertEquals("moved, it has another number", 0, band.alarmAt(6, 45))
        tap("Desfazer")
        val back = await { band.alarmAt(6, 30) != null }
        assertTrue("still at 06:45: ${texts()}", back)
        assertEquals(null, band.alarmAt(6, 45))
        assertSees("Alarme salvo na pulseira")
    }
}
