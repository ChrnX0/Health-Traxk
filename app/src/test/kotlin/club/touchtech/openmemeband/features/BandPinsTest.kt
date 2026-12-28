package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.data.BandPreferences
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.SettingKind
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The band's PIN, made, changed and taken away from the phone. The band says yes or no, and whether it has a PIN: never which. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class BandPinsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val link = FakeBandLink()

    @Before
    fun forget() {
        listOf("band_support", SettingMemory.PREFS).forEach { context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
    }

    /** What the app has that hears of the lock, and the band's side of it, one answer at a time. */
    private inner class Lock(val test: TestScope) {
        private val scope = test.backgroundScope
        val memory = SettingMemory(context, scope, flowOf(BAND))
        val settings = BandSettingsSync(link, scope, BandSupport(context, scope, flowOf(BAND), flowOf("M2459B1")), memory) { null }
        val pins = BandPins(link, scope, settings, memory)

        /** What was done last, and how it ended. */
        val last: Pair<PinEdit, SettingOutcome>? get() = memory.records.value.lastChange(BandPins.KEY)?.let { PinEdit.valueOf(it.after) to it.outcome }

        /** The changes that the app sent: the state, and the PIN. */
        val sent: List<Pair<Int?, String?>> get() = link.sent.filter { FakeBandLink.commandOf(it) == "2/21" }.map { command ->
            Message(command).message(4)!!.message(19)!!.let { it.int(1) to it.text(2) }
        }

        val proven: Boolean get() = BandPins.PROOF in memory.records.value.proven

        private fun hear(event: Incoming) {
            pins.onBand(event)
            settings.onBand(event)
        }

        fun yes() = hear(Incoming.Ack(2, 21, status = 0))
        fun no() = hear(Incoming.Ack(2, 21, status = 3))

        /** The band's word on its lock, as the app keeps it: the PIN isn't in it. */
        fun tells(pin: Boolean, locked: Boolean = false) =
            hear(Incoming.Setting(SettingKind.OFF_WRIST_LOCK, BandPreferences.lock.tell(Message(if (pin) BandPreferences.withPin(locked = locked) else BandPreferences.LOCK))))

        fun leaves() {
            link.lose()
            pins.onDisconnected()
            settings.onDisconnected()
            memory.onDisconnected()
        }

        fun comesBack() {
            link.isReady = true
        }

        fun pass(millis: Long) {
            test.advanceTimeBy(millis)
            test.runCurrent()
        }
    }

    private fun lock(body: Lock.() -> Unit) = runTest {
        val lock = Lock(this)
        runCurrent()
        lock.body()
    }

    @Test
    fun `a PIN made here is done once the band tells that it has one`() = lock {
        tells(pin = false)
        assertTrue(pins.set(PIN))
        assertEquals(listOf(2 to PIN), sent)
        assertEquals(PinEdit.CREATE to SettingOutcome.WAITING, last)
        yes()
        assertEquals("a yes alone", PinEdit.CREATE to SettingOutcome.WAITING, last)
        tells(pin = true)
        assertEquals(PinEdit.CREATE to SettingOutcome.CONFIRMED, last)
        val asked = link.count("2/9")
        pass(60_000)
        assertEquals("it is known, and nothing more is asked", asked, link.count("2/9"))
    }

    @Test
    fun `a PIN changed for another is done with the band's yes, for it never tells which it has`() = lock {
        tells(pin = true)
        assertTrue(pins.set(OTHER))
        assertEquals(listOf(2 to OTHER), sent)
        tells(pin = true)
        assertEquals("that it has one says nothing", PinEdit.CHANGE to SettingOutcome.WAITING, last)
        yes()
        assertEquals(PinEdit.CHANGE to SettingOutcome.CONFIRMED, last)
    }

    @Test
    fun `a PIN taken away is done once the band tells that it has none`() = lock {
        tells(pin = true, locked = true)
        assertTrue(pins.remove())
        assertEquals(listOf(1 to null), sent)
        yes()
        assertEquals("a yes alone", PinEdit.REMOVE to SettingOutcome.WAITING, last)
        tells(pin = false)
        assertEquals(PinEdit.REMOVE to SettingOutcome.CONFIRMED, last)
    }

    @Test
    fun `after a yes the band is asked what it has`() = lock {
        tells(pin = false)
        pins.set(PIN)
        assertEquals(0, link.count("2/9"))
        yes()
        assertEquals(1, link.count("2/9"))
        pass(4_900)
        assertEquals(1, link.count("2/9"))
        pass(200)
        assertEquals("once more, for want of an answer", 2, link.count("2/9"))
        assertEquals(PinEdit.CREATE to SettingOutcome.WAITING, last)
        pass(5_000)
        assertEquals(2, link.count("2/9"))
        assertEquals(PinEdit.CREATE to SettingOutcome.NO_REPLY, last)
    }

    @Test
    fun `the band's no ends it, and one can try again`() = lock {
        tells(pin = false)
        pins.set(PIN)
        no()
        assertEquals(PinEdit.CREATE to SettingOutcome.REFUSED, last)
        assertTrue(pins.set(PIN))
        yes()
        tells(pin = true)
        assertEquals(PinEdit.CREATE to SettingOutcome.CONFIRMED, last)
        pins.set(OTHER)
        no()
        assertEquals(PinEdit.CHANGE to SettingOutcome.REFUSED, last)
        pins.remove()
        no()
        assertEquals(PinEdit.REMOVE to SettingOutcome.REFUSED, last)
        tells(pin = true)
        assertEquals("a no stays a no", PinEdit.REMOVE to SettingOutcome.REFUSED, last)
    }

    @Test
    fun `what the band tells before its answer may be older than the change`() = lock {
        tells(pin = false)
        pins.set(PIN)
        tells(pin = false)
        assertEquals(PinEdit.CREATE to SettingOutcome.WAITING, last)
        yes()
        tells(pin = true)
        assertEquals(PinEdit.CREATE to SettingOutcome.CONFIRMED, last)
    }

    @Test
    fun `a yes that came to nothing is told`() = lock {
        tells(pin = false)
        pins.set(PIN)
        yes()
        tells(pin = false)
        assertEquals(PinEdit.CREATE to SettingOutcome.KEPT_OTHER, last)
        tells(pin = true)
        pins.remove()
        yes()
        tells(pin = true)
        assertEquals(PinEdit.REMOVE to SettingOutcome.KEPT_OTHER, last)
    }

    @Test
    fun `without an answer the band is asked what it has, and that can settle it`() = lock {
        tells(pin = false)
        pins.set(PIN)
        pass(7_900)
        assertEquals(0, link.count("2/9"))
        pass(200)
        assertEquals(1, link.count("2/9"))
        tells(pin = true)
        assertEquals(PinEdit.CREATE to SettingOutcome.CONFIRMED, last)
        pins.remove()
        pass(8_100)
        assertEquals(2, link.count("2/9"))
        tells(pin = false)
        assertEquals(PinEdit.REMOVE to SettingOutcome.CONFIRMED, last)
    }

    @Test
    fun `a band that stays silent leaves the change open`() = lock {
        tells(pin = false)
        pins.set(PIN)
        pass(12_900)
        assertEquals(PinEdit.CREATE to SettingOutcome.WAITING, last)
        pass(200)
        assertEquals(PinEdit.CREATE to SettingOutcome.NO_REPLY, last)
        tells(pin = false)
        assertEquals("asked before the change, for all one knows", PinEdit.CREATE to SettingOutcome.NO_REPLY, last)
    }

    @Test
    fun `whether there is a PIN doesn't tell which, so nobody asks after a change without an answer`() = lock {
        tells(pin = true)
        pins.set(OTHER)
        pass(7_900)
        assertEquals(PinEdit.CHANGE to SettingOutcome.WAITING, last)
        pass(200)
        assertEquals(PinEdit.CHANGE to SettingOutcome.NO_REPLY, last)
        assertEquals(0, link.count("2/9"))
        tells(pin = true)
        assertEquals(PinEdit.CHANGE to SettingOutcome.NO_REPLY, last)
    }

    @Test
    fun `an answer that comes late still counts`() = lock {
        tells(pin = true)
        pins.set(OTHER)
        pass(30_000)
        assertEquals(PinEdit.CHANGE to SettingOutcome.NO_REPLY, last)
        yes()
        assertEquals(PinEdit.CHANGE to SettingOutcome.CONFIRMED, last)
        pins.remove()
        pass(30_000)
        assertEquals(PinEdit.REMOVE to SettingOutcome.NO_REPLY, last)
        no()
        assertEquals(PinEdit.REMOVE to SettingOutcome.REFUSED, last)
        pins.remove()
        pass(30_000)
        yes()
        tells(pin = false)
        assertEquals(PinEdit.REMOVE to SettingOutcome.CONFIRMED, last)
    }

    @Test
    fun `a late answer isn't taken for that to the next change`() = lock {
        tells(pin = true)
        pins.set(OTHER)
        pass(30_000)
        pins.set(PIN)
        yes()
        assertEquals("that was for the first one", PinEdit.CHANGE to SettingOutcome.WAITING, last)
        no()
        assertEquals(PinEdit.CHANGE to SettingOutcome.REFUSED, last)
    }

    /** The band lost the first, and each one after it would have been waiting for an answer that was already there. */
    @Test
    fun `when no other answer comes, the one there is was to the last change`() = lock {
        tells(pin = true)
        for ((answer, outcome) in listOf(::yes to SettingOutcome.CONFIRMED, ::no to SettingOutcome.REFUSED)) {
            pins.set(OTHER)
            pass(30_000)
            pins.set(PIN)
            pass(1_000)
            answer()
            pass(2_900)
            assertEquals("another may still come", PinEdit.CHANGE to SettingOutcome.WAITING, last)
            pass(200)
            assertEquals(PinEdit.CHANGE to outcome, last)
        }
        pins.set(OTHER)
        yes()
        assertEquals("nothing else is owed any more", PinEdit.CHANGE to SettingOutcome.CONFIRMED, last)
    }

    @Test
    fun `an answer from before a change says nothing of it`() = lock {
        tells(pin = true)
        repeat(2) {
            pins.set(OTHER)
            pass(30_000)
        }
        yes()
        pins.set(PIN)
        pass(4_000)
        assertEquals(PinEdit.CHANGE to SettingOutcome.WAITING, last)
        no()
        pass(3_100)
        assertEquals(PinEdit.CHANGE to SettingOutcome.REFUSED, last)
    }

    @Test
    fun `the link lost while another answer may come leaves the change open`() = lock {
        tells(pin = true)
        pins.set(OTHER)
        pass(30_000)
        pins.set(PIN)
        yes()
        leaves()
        pass(30_000)
        assertEquals(PinEdit.CHANGE to SettingOutcome.NO_REPLY, last)
    }

    @Test
    fun `the link lost leaves the change open, and what the band has when it is back settles it`() = lock {
        for (done in listOf(true, false)) {
            tells(pin = false)
            pins.set(PIN)
            leaves()
            assertEquals(PinEdit.CREATE to SettingOutcome.NO_REPLY, last)
            comesBack()
            pass(60_000)
            tells(pin = done)
            assertEquals(PinEdit.CREATE to if (done) SettingOutcome.CONFIRMED else SettingOutcome.KEPT_OTHER, last)
        }
    }

    @Test
    fun `an answer owed when the link was lost never comes, and none is awaited`() = lock {
        tells(pin = true)
        pins.set(OTHER)
        leaves()
        comesBack()
        tells(pin = true)
        assertEquals("there is one, and nobody knows which", PinEdit.CHANGE to SettingOutcome.NO_REPLY, last)
        yes()
        pass(30_000)
        assertEquals("nobody asked for this one", PinEdit.CHANGE to SettingOutcome.NO_REPLY, last)
        pins.set(PIN)
        yes()
        assertEquals(PinEdit.CHANGE to SettingOutcome.CONFIRMED, last)
    }

    @Test
    fun `the end of the wait of a change that is over says nothing of the next one`() = lock {
        tells(pin = true)
        pins.set(OTHER)
        pass(6_000)
        yes()
        pins.set(PIN)
        pass(6_000)
        assertEquals(PinEdit.CHANGE to SettingOutcome.WAITING, last)
        leaves()
        comesBack()
        tells(pin = true)
        pins.remove()
        pass(6_000)
        assertEquals(PinEdit.REMOVE to SettingOutcome.WAITING, last)
        assertEquals(0, link.count("2/9") - 1)
    }

    @Test
    fun `nor does the end of the wait of one whose answer might be to another`() = lock {
        tells(pin = true)
        pins.set(OTHER)
        pass(30_000)
        pins.set(PIN)
        pass(1_000)
        yes()
        pass(3_100)
        assertEquals(PinEdit.CHANGE to SettingOutcome.CONFIRMED, last)
        pins.set(OTHER)
        pass(6_000)
        assertEquals(PinEdit.CHANGE to SettingOutcome.WAITING, last)
    }

    @Test
    fun `nothing goes out while one can't know what it would do`() = lock {
        assertFalse("nobody knows whether it has one", pins.set(PIN))
        assertFalse(pins.remove())
        tells(pin = true)
        assertTrue(pins.set(OTHER))
        assertFalse("one is on its way", pins.set(PIN))
        assertFalse(pins.remove())
        yes()
        link.isReady = false
        assertFalse("it is out of reach", pins.set(PIN))
        assertFalse(pins.remove())
        assertEquals(listOf(2 to OTHER), sent)
        assertEquals(PinEdit.CHANGE to SettingOutcome.CONFIRMED, last)
    }

    @Test
    fun `a PIN that the wrist can't type never goes out`() = lock {
        tells(pin = false)
        for (bad in listOf("", "1234", "12345", "1234567", "12345a", "12 456", "١٢٣٤٥٦")) assertThrows(IllegalArgumentException::class.java) { pins.set(bad) }
        assertEquals(emptyList<Pair<Int?, String?>>(), sent)
        assertNull(last)
    }

    @Test
    fun `the PIN is in nothing that is kept, logged or reported`() = lock {
        tells(pin = false)
        pins.set(PIN)
        yes()
        tells(pin = true)
        pins.set(OTHER)
        no()
        // The settings of the app go to the disk a moment later: this waits for it.
        context.getSharedPreferences(SettingMemory.PREFS, Context.MODE_PRIVATE).edit().commit()
        val kept = File(context.applicationInfo.dataDir).walk().filter { it.isFile }.map { it.readText(Charsets.ISO_8859_1) }.toList()
        val all = kept + memory.records.value.toString() + LogBook.tail.value.toString() + pins.report() + settings.report()
        assertTrue("the history was written", kept.any { BandPins.KEY in it })
        for (pin in listOf(PIN, OTHER)) for (form in listOf(pin, pin.encodeToByteArray().toHexString())) assertEquals(form, emptyList<String>(), all.filter { form in it })
    }

    /** Off the wrist it asks for the PIN, and somebody types it. */
    private fun Lock.locksAndOpens() {
        tells(pin = true, locked = true)
        tells(pin = true)
    }

    @Test
    fun `a PIN made here that opened the band on the wrist is proof`() = lock {
        tells(pin = false)
        pins.set(PIN)
        yes()
        tells(pin = true)
        tells(pin = true)
        assertFalse("it never locked", proven)
        repeat(2) { tells(pin = true, locked = true) }
        assertFalse("nobody has opened it", proven)
        tells(pin = true)
        assertTrue(proven)
    }

    @Test
    fun `a PIN changed while the band was locked is proof once it opens`() = lock {
        tells(pin = true, locked = true)
        pins.set(PIN)
        yes()
        tells(pin = true, locked = true)
        assertFalse(proven)
        tells(pin = true)
        assertTrue(proven)
    }

    @Test
    fun `it proves itself days later too`() = lock {
        tells(pin = false)
        pins.set(PIN)
        yes()
        tells(pin = true)
        leaves()
        comesBack()
        tells(pin = true)
        assertFalse("open all the time", proven)
        locksAndOpens()
        assertTrue(proven)
    }

    @Test
    fun `a band that opened for another reason proves nothing`() = lock {
        // Made on the wrist.
        tells(pin = true)
        locksAndOpens()
        assertFalse("nothing was done here", proven)
        // Turned down: it opened with the one it had.
        pins.set(PIN)
        no()
        locksAndOpens()
        assertFalse("turned down", proven)
        // Without an answer: it opened with that one or with this.
        pins.set(PIN)
        pass(30_000)
        locksAndOpens()
        assertFalse("one of two", proven)
        // Taken away, and with it went the lock.
        leaves()
        comesBack()
        tells(pin = true)
        pins.set(PIN)
        yes()
        tells(pin = true, locked = true)
        pins.remove()
        yes()
        tells(pin = false)
        assertFalse("taken away", proven)
        // Made anew on the wrist after that.
        locksAndOpens()
        assertFalse("made on the wrist", proven)
        // Out of reach for a while: a band that starts again may come up open.
        pins.set(PIN)
        yes()
        tells(pin = true, locked = true)
        leaves()
        comesBack()
        tells(pin = true)
        assertFalse("out of reach", proven)
    }

    @Test
    fun `the report says whether there is a PIN and how many changes went out`() = lock {
        assertEquals(listOf("Band PIN: not told; changes 0, refused 0, no answer yet 0"), pins.report())
        tells(pin = false)
        assertEquals(listOf("Band PIN: none; changes 0, refused 0, no answer yet 0"), pins.report())
        pins.set(PIN)
        no()
        tells(pin = true)
        pins.set(PIN)
        assertEquals(listOf("Band PIN: one; changes 2, refused 1, no answer yet 1"), pins.report())
    }

    private companion object {
        const val BAND = "AA:BB:CC:DD:EE:FF"
        const val PIN = BandPreferences.PIN
        const val OTHER = "095174"
    }
}
