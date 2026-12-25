package club.touchtech.openmemeband.protocol.rules

import club.touchtech.openmemeband.protocol.rules.RingingCalls.Companion.HOLD_MS
import club.touchtech.openmemeband.protocol.rules.RingingCalls.Companion.LONGEST_MS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RingingCallsTest {
    private val calls = RingingCalls<String>()
    private var now = 10_000L

    /** Who the user's rules were asked about. */
    private val asked = mutableListOf<String?>()
    private var held = emptySet<String?>()
    private var withApps = true

    private fun front() = calls.front(now, withApps) { asked += it.name; it.name !in held }

    /** What the wrist shows by now: the number of a call of the phone's own, or the app and who calls. */
    private val shown get() = front()?.let { if (it.app == null) it.number ?: "?" else "${it.app} ${it.name}" }

    private fun phone(number: String? = null, name: String? = null) = calls.phoneRings(number, name, now)

    private fun app(app: String, name: String? = "Ana", since: Long = now) = calls.appRings(app.lowercase(), app, name, since)

    // --- the phone's own ---

    @Test
    fun `it is there from the first moment with a number`() {
        phone("111", "Ana")
        assertEquals("111", shown)
        assertNull(calls.changesAt(now))
        calls.phoneStops(now)
        assertNull(shown)
    }

    @Test
    fun `the number that comes a moment later is what is shown, once`() {
        phone()
        assertNull(shown)
        now += 100
        phone("111", "Ana")
        assertEquals("111", shown)
        assertEquals("Ana", front()?.name)
        assertEquals(listOf<String?>("Ana"), asked, "the rules are asked once, by the name")
    }

    @Test
    fun `without a number it is shown when the moment is over`() {
        phone()
        assertEquals(now + HOLD_MS, calls.changesAt(now))
        now += HOLD_MS - 1
        assertNull(shown)
        now += 1
        assertEquals("?", shown)
        assertNull(calls.changesAt(now))
    }

    @Test
    fun `a number that comes late is still the same call's`() {
        phone()
        now += HOLD_MS
        val unknown = front()
        phone("111", "Ana")
        assertSame(unknown, front())
        assertEquals("111", shown)
        // Told again without it, as each time the phone says that it rings.
        phone()
        assertEquals("111", shown)
    }

    /** An app that starts as the phone rings hears of it twice: it asks, and it is told. */
    @Test
    fun `told again with its number, it is the same call`() {
        phone("111", "Ana")
        val call = front()
        phone("111", "Ana")
        assertSame(call, front())
        assertEquals(listOf<String?>("Ana"), asked)
    }

    @Test
    fun `another number is another call`() {
        phone("111")
        val first = front()
        phone("222")
        assertNotSame(first, front())
        assertEquals("222", shown)
    }

    @Test
    fun `held back without its name, it is asked about again with it`() {
        held = setOf(null, "Bia")
        phone()
        now += HOLD_MS
        assertNull(shown)
        phone("111", "Ana")
        assertEquals("111", shown)
        calls.phoneStops(now)
        phone("222", "Bia")
        assertNull(shown)
        assertNull(shown)
        assertEquals(listOf(null, "Ana", "Bia"), asked)
    }

    // --- an app's ---

    @Test
    fun `an app's is there while its notice says that it rings`() {
        app("Zap")
        assertEquals("Zap Ana", shown)
        val call = front()
        app("Zap") // posted again, as many apps do each second
        assertSame(call, front())
        assertEquals(listOf<String?>("Ana"), asked)
        calls.appStops("zap")
        assertNull(shown)
        app("Zap")
        assertNotSame(call, front(), "the next call comes under the same key")
    }

    @Test
    fun `who calls may be told later`() {
        held = setOf(null)
        app("Zap", name = null)
        assertNull(shown)
        app("Zap", name = "Ana")
        assertEquals("Zap Ana", shown)
    }

    @Test
    fun `the one that began last is in front, and the other is there again after it`() {
        app("Zap")
        now += 5_000
        app("Tele", name = "Bia")
        now += 1_000
        app("Zap") // only posted again
        assertEquals("Tele Bia", shown)
        calls.appStops("tele")
        assertEquals("Zap Ana", shown)
    }

    @Test
    fun `one behind another isn't asked about until its turn`() {
        app("Zap")
        now += 5_000
        app("Tele", name = "Bia")
        front()
        assertEquals(listOf<String?>("Bia"), asked)
    }

    @Test
    fun `one that the rules hold back leaves room for the other`() {
        held = setOf("Bia")
        app("Zap")
        now += 5_000
        app("Tele", name = "Bia")
        assertEquals("Zap Ana", shown)
    }

    @Test
    fun `a notice left behind doesn't ring for ever`() {
        app("Zap")
        assertEquals(now + LONGEST_MS, calls.changesAt(now))
        now += LONGEST_MS - 1
        assertEquals("Zap Ana", shown)
        now += 1
        assertNull(shown)
        assertNull(calls.changesAt(now))
        // Seen again when the app starts, with the hour of when it was posted.
        app("Zap", since = now - LONGEST_MS)
        assertNull(shown)
        app("Zap")
        assertEquals("Zap Ana", shown, "a call of now, under the same key")
    }

    @Test
    fun `found in the shade long after it was posted, it isn't ringing`() {
        app("Zap", since = now - LONGEST_MS)
        assertNull(shown)
        phone()
        now += HOLD_MS
        assertEquals("?", shown, "the phone rings for somebody else")
    }

    @Test
    fun `with the calls of apps switched off none is shown`() {
        withApps = false
        app("Zap")
        assertNull(shown)
        assertEquals(emptyList(), asked)
        withApps = true
        assertEquals("Zap Ana", shown)
    }

    // --- an app that has Android ring too ---

    @Test
    fun `the phone that rings along with an app says nothing new`() {
        phone()
        now += 200
        app("Zap")
        assertEquals("Zap Ana", shown)
        now += HOLD_MS
        assertEquals("Zap Ana", shown)
        // Its notice goes a moment before the phone says that it stopped.
        calls.appStops("zap")
        assertNull(shown)
        now += HOLD_MS
        assertNull(shown)
        calls.phoneStops(now)
        assertNull(shown)
        phone()
        now += HOLD_MS
        assertEquals("?", shown, "the next one is another call")
    }

    @Test
    fun `nor when the app is the first to tell`() {
        app("Zap")
        now += 200
        phone()
        calls.appStops("zap")
        now += HOLD_MS
        assertNull(shown)
    }

    @Test
    fun `nor with the calls of apps switched off`() {
        withApps = false
        phone()
        app("Zap")
        now += HOLD_MS
        assertNull(shown)
    }

    @Test
    fun `an app that is late takes the place of the question mark`() {
        phone()
        now += HOLD_MS
        val unknown = front()!!
        assertFalse(unknown.ofAnApp)
        app("Zap")
        assertEquals("Zap Ana", shown)
        assertTrue(unknown.ofAnApp, "it is the same call")
    }

    // --- the phone's and an app's ---

    @Test
    fun `the phone's own comes first, and the app's is there again a moment after it`() {
        app("Zap")
        now += 3_000
        phone("111")
        assertEquals("111", shown)
        now += 3_000
        calls.phoneStops(now)
        assertNull(shown)
        assertEquals(now + HOLD_MS, calls.changesAt(now))
        now += HOLD_MS
        assertEquals("Zap Ana", shown)
    }

    @Test
    fun `an app that only tells who is calling never comes to the front`() {
        phone("111")
        now += 200
        app("Quem")
        assertEquals("111", shown)
        now += 3_000
        calls.phoneStops(now)
        assertNull(shown)
        now += 300
        calls.appStops("quem")
        now += HOLD_MS
        assertNull(shown)
    }

    @Test
    fun `of the phone's own that the rules hold back, an app's takes the place`() {
        held = setOf("Bia")
        phone("111", "Bia")
        app("Zap")
        assertEquals("Zap Ana", shown)
    }

    @Test
    fun `the keys are those of the notices that ring`() {
        app("Zap")
        app("Tele")
        phone("111")
        assertEquals(setOf("zap", "tele"), calls.keys)
        calls.appStops("zap")
        assertEquals(setOf("tele"), calls.keys)
    }
}
