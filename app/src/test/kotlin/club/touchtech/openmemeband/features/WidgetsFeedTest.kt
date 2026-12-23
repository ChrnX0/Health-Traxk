package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.protocol.features.BandWidget
import club.touchtech.openmemeband.protocol.features.Incoming
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Asking the band what it can show among its widgets. */
@OptIn(ExperimentalCoroutinesApi::class)
class WidgetsFeedTest {
    private val link = FakeBandLink()
    private val music = BandWidget(0x150001, "Música", "Música")
    private val sleep = BandWidget(0xc0001, "Sono", "Sono")

    @Test
    fun `it is asked once on each connection`() = runTest {
        val feed = WidgetsFeed(link, backgroundScope)
        assertNull(feed.offered.value)
        feed.read()
        feed.read()
        assertEquals(listOf("2/85"), link.commands)
        feed.onBand(Incoming.WidgetCatalogue(listOf(music)))
        assertEquals(listOf(music), feed.offered.value)
        advanceTimeBy(60_000)
        assertFalse(feed.noAnswer.value)
        feed.read()
        assertEquals(listOf("2/85"), link.commands)

        feed.onDisconnected()
        assertEquals(listOf(music), feed.offered.value, "a list being changed doesn't lose its names")
        feed.read()
        assertEquals(listOf("2/85", "2/85"), link.commands)
        feed.onBand(Incoming.WidgetCatalogue(listOf(sleep)))
        assertEquals(listOf(sleep), feed.offered.value)
    }

    @Test
    fun `silence is told after a while, and it can be asked again`() = runTest {
        val feed = WidgetsFeed(link, backgroundScope)
        feed.read()
        advanceTimeBy(4_900)
        assertFalse(feed.noAnswer.value)
        advanceTimeBy(200)
        assertTrue(feed.noAnswer.value)
        feed.read()
        assertFalse(feed.noAnswer.value)
        assertEquals(listOf("2/85", "2/85"), link.commands)
        feed.onBand(Incoming.WidgetCatalogue(listOf(music)))
        advanceTimeBy(60_000)
        assertFalse(feed.noAnswer.value)
    }

    @Test
    fun `an answer that comes late, or a new connection, ends the silence`() = runTest {
        val feed = WidgetsFeed(link, backgroundScope)
        feed.read()
        advanceTimeBy(6_000)
        assertTrue(feed.noAnswer.value)
        feed.onDisconnected()
        assertFalse(feed.noAnswer.value)
        feed.read()
        advanceTimeBy(6_000)
        assertTrue(feed.noAnswer.value)
        feed.onBand(Incoming.WidgetCatalogue(listOf(music)))
        assertFalse(feed.noAnswer.value)
        assertEquals(listOf(music), feed.offered.value)
    }

    @Test
    fun `a no is told at once`() = runTest {
        val feed = WidgetsFeed(link, backgroundScope)
        feed.read()
        feed.onBand(Incoming.Ack(2, 83, status = 1))
        feed.onBand(Incoming.Ack(8, 85, status = 1))
        assertFalse(feed.noAnswer.value, "about something else")
        feed.onBand(Incoming.Ack(2, 85, status = 1))
        assertTrue(feed.noAnswer.value)
        feed.read()
        assertEquals(listOf("2/85", "2/85"), link.commands)
    }

    @Test
    fun `with the band away nothing is asked, nor told as unanswered`() = runTest {
        val feed = WidgetsFeed(link, backgroundScope)
        link.isReady = false
        feed.read()
        advanceTimeBy(60_000)
        assertTrue(link.commands.isEmpty())
        assertFalse(feed.noAnswer.value)
        link.isReady = true
        feed.read()
        feed.onDisconnected()
        advanceTimeBy(60_000)
        assertFalse(feed.noAnswer.value, "it left before it could answer")
    }
}
