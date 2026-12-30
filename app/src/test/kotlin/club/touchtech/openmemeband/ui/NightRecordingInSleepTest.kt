package club.touchtech.openmemeband.ui

import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** From a night on the sleep page to its recording and back. */
class NightRecordingInSleepTest : RealRecordings() {
    private val row = "Gravação da noite"
    private val toSleep = "Ver o sono desta noite"

    private fun sleep(ago: Long) = Route.Sleep(LocalDate.now().minusDays(ago))

    private fun pages(): List<Route> = ViewModelProvider(activity)[Navigator::class.java].stack.toList()

    /** The sleep page says all it has to say of a night. */
    private fun read() {
        assertSees("Perguntar sobre esta noite")
        waitForReaders()
    }

    @Test
    fun `a night leads to its recording, and one without it says nothing of it`() {
        slept(ago = 1)
        slept(ago = 2)
        val night = kept(ago = 2)
        open()
        go(sleep(ago = 1))
        read()
        assertFalse("the recording of another night", sees(row))
        back()
        go(sleep(ago = 2))
        assertSees(row)
        assertEquals("one alone needs no hours", listOf(row), texts().filter { it.startsWith(row) })
        tap(row)
        assertSees("Tempo gravado")
        assertEquals(Route.NightRecording(night.key), pages().last())
    }

    @Test
    fun `a recording with no pulse at all is not offered on its night`() {
        slept(ago = 1)
        kept(ago = 1, blocks = 0)
        open()
        go(sleep(ago = 1))
        read()
        assertFalse(sees(row))
    }

    @Test
    fun `a recording that comes while the night is open shows up, and one that is deleted goes`() {
        slept(ago = 1)
        open()
        go(sleep(ago = 1))
        read()
        assertFalse(sees(row))
        kept(ago = 1)
        tap(row)
        tap("Excluir esta gravação")
        tap("Excluir")
        assertSees("Perguntar sobre esta noite")
        assertGone(row)
        assertEquals(listOf<Route>(sleep(ago = 1)), pages())
    }

    @Test
    fun `a night and its recording lead to each other, and going back leaves both`() {
        slept(ago = 1)
        slept(ago = 2)
        kept(ago = 1)
        val night = kept(ago = 2)
        open()
        go(Route.Sleep())
        read()
        val last = nightNames().first()
        // The page goes from one night to another on its own, so its place in the pile doesn't say which one it shows.
        tap("Dia anterior")
        assertTrue(await { nightNames().first() != last })
        val name = nightNames().first()
        repeat(2) {
            tap(row)
            assertSees("Tempo gravado")
            assertEquals(Route.NightRecording(night.key), pages().last())
            tap(toSleep)
            assertGone("Tempo gravado")
            assertSees("Perguntar sobre esta noite")
            assertEquals(name, nightNames().first())
        }
        assertEquals(listOf<Route>(Route.Sleep()), pages())

        back()
        go(Route.NightRecording(night.key))
        repeat(2) {
            tap(toSleep)
            assertGone("Tempo gravado")
            tap(row)
            assertSees("Tempo gravado")
        }
        assertEquals(listOf<Route>(Route.NightRecording(night.key)), pages())
    }

    @Test
    fun `a nap recorded that day has a row of its own, and the hours say which is which`() {
        slept(ago = 1)
        slept(ago = 1, asleep = "14:00", awake = "15:10")
        kept(ago = 1)
        val nap = kept(ago = 1, asleep = "14:00", awake = "15:10", blocks = 2)
        open()
        go(sleep(ago = 1))
        assertSees("14:00 – 15:10")
        assertEquals(listOf("23:40 – 07:30 · 12 kB", "14:00 – 15:10 · 24 kB"), texts().filter { it.startsWith(row) }.map { it.removePrefix(row).trim() })
        tap("14:00 – 15:10")
        assertSees("Tempo gravado")
        assertEquals(Route.NightRecording(nap.key), pages().last())
    }
}
