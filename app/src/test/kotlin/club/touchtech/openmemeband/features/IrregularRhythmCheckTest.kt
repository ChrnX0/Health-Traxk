package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.protocol.features.DeviceSettings
import club.touchtech.openmemeband.protocol.features.HeartRateSettings
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.IrregularRhythmSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import java.time.Duration
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/**
 * The check for an irregular heart rhythm of a Band 10: the band takes it with its other heart rate settings, and never tells
 * whether it is on. JUnit 4, for Robolectric.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class IrregularRhythmCheckTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val link = FakeBandLink()
    private val key = BandSettingsSync.IRREGULAR_RHYTHM
    private lateinit var memory: SettingMemory

    /** The heart rate settings as this band tells them: not a word about the check. */
    private val told = HeartRateSettings(enabled = true, intervalMinutes = 10, highAlert = false, highThreshold = 120, lowAlert = false, lowThreshold = 40).applyTo(ByteArray(0))
    private val alerting = HeartRateSettings.read(told).copy(highAlert = true).applyTo(told)

    private fun ByteArray.check(on: Boolean) = IrregularRhythmSettings(on).applyTo(this)

    private fun TestScope.sync(): BandSettingsSync {
        memory = SettingMemory(context, backgroundScope, flowOf("AA:BB"))
        val support = BandSupport(context, backgroundScope, flowOf("AA:BB"), flowOf("M2459B1"))
        return BandSettingsSync(link, backgroundScope, support, memory) { null }.also { runCurrent() }
    }

    private fun BandSettingsSync.tells(raw: ByteArray) = onBand(Incoming.Setting(SettingKind.HEART_RATE, raw))
    private fun BandSettingsSync.answers(status: Int) = onBand(Incoming.Ack(8, 11, status))
    private fun BandSettingsSync.shown() = values.value[SettingKind.HEART_RATE]
    private fun BandSettingsSync.outOfReach() {
        onDisconnected()
        memory.onDisconnected()
    }

    private fun wrote(raw: ByteArray) = assertArrayEquals(DeviceSettings.write(SettingKind.HEART_RATE, raw), link.sent.last { FakeBandLink.commandOf(it) == "8/11" })
    private val chosen get() = memory.records.value.chosen(key)
    private val outcome get() = memory.records.value.deliveries[key]?.outcome

    @Test
    fun `a Band 10 is known to take it, though it never says so`() = runTest {
        fun known(model: String?) = BandSupport(context, backgroundScope, flowOf("AA:BB"), flowOf(model)).also { runCurrent() }.known.value[key]
        assertEquals(true, known("M2459B1"))
        assertNull(known("M9999"))
        assertNull(known(null))
    }

    @Test
    fun `it goes out with the heart settings as the band has them`() = runTest {
        val settings = sync()
        settings.tells(told)
        assertTrue(settings.writeRhythm(true))
        assertEquals(listOf("8/11"), link.commands)
        wrote(told.check(true))
        assertArrayEquals("shown as the band tells it", told, settings.shown())
        assertEquals(SettingOutcome.WAITING, outcome)

        settings.answers(0)
        settings.tells(told)
        assertEquals("true", chosen)
        assertEquals(SettingOutcome.CONFIRMED, outcome)
        assertEquals("nothing else was changed", listOf(key), memory.records.value.changes.map { it.key })
        advanceTimeBy(20_000)
        assertEquals(SettingOutcome.CONFIRMED, outcome)
    }

    @Test
    fun `once chosen it goes with every other change of the heart settings`() = runTest {
        val settings = sync()
        val heart = BandSupport.setting(SettingKind.HEART_RATE)
        settings.tells(told)
        settings.write(SettingKind.HEART_RATE, alerting)
        wrote(alerting) // nobody has asked for the check yet
        settings.answers(0)
        settings.tells(alerting)

        settings.writeRhythm(false)
        settings.answers(0)
        settings.tells(alerting)
        settings.write(SettingKind.HEART_RATE, told)
        wrote(told.check(false))
        assertArrayEquals(told, settings.shown())
        assertEquals(told.toHexString(), memory.records.value.lastChange(heart)?.after)
        settings.answers(0)
        settings.tells(told)
        assertEquals("what it doesn't tell is no difference", SettingOutcome.CONFIRMED, memory.records.value.lastChange(heart)?.outcome)
        assertEquals(SettingOutcome.CONFIRMED, outcome)
    }

    @Test
    fun `it goes with no other setting`() = runTest {
        val settings = sync()
        settings.tells(told)
        settings.writeRhythm(true)
        settings.answers(0)
        val oxygen = "08021000".hexToByteArray()
        settings.write(SettingKind.SPO2, oxygen)
        assertArrayEquals(DeviceSettings.write(SettingKind.SPO2, oxygen), link.sent.last())
    }

    @Test
    fun `a reading without it is no other value, even before the answer`() = runTest {
        val settings = sync()
        settings.tells(told)
        settings.writeRhythm(true)
        settings.answers(0)
        settings.write(SettingKind.HEART_RATE, alerting)
        settings.tells(alerting)
        assertEquals(SettingOutcome.CONFIRMED, memory.records.value.lastChange(BandSupport.setting(SettingKind.HEART_RATE))?.outcome)
    }

    @Test
    fun `it goes on top of what was changed on the wrist`() = runTest {
        val settings = sync()
        settings.tells(told)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
        assertTrue(settings.writeRhythm(true))
        assertEquals("first what the band has now", listOf("8/10"), link.commands)
        assertEquals("true", chosen)

        settings.tells(alerting)
        assertEquals(listOf("8/10", "8/11"), link.commands)
        wrote(alerting.check(true))
        assertArrayEquals(alerting, settings.shown())
        settings.answers(0)
        assertEquals(SettingOutcome.CONFIRMED, outcome)
        assertEquals(listOf(key), memory.records.value.changes.map { it.key })
    }

    @Test
    fun `with another change still waiting for the band, both go out as one`() = runTest {
        val settings = sync()
        settings.tells(told)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
        settings.write(SettingKind.HEART_RATE, alerting)
        settings.writeRhythm(true)
        advanceTimeBy(1_001)
        assertEquals(listOf("8/10", "8/11"), link.commands)
        wrote(alerting.check(true))
        settings.answers(0)
        settings.tells(alerting)
        assertEquals(listOf(SettingOutcome.CONFIRMED, SettingOutcome.CONFIRMED), memory.records.value.changes.map { it.outcome })
    }

    @Test
    fun `without the band's heart settings there is nothing to send it with`() = runTest {
        val settings = sync()
        assertFalse("not told yet", settings.writeRhythm(true))
        settings.tells(told)
        link.isReady = false
        assertFalse("out of reach", settings.writeRhythm(true))
        ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
        assertFalse(settings.writeRhythm(true))
        assertNull(chosen)
        assertTrue(memory.records.value.changes.isEmpty())
        assertTrue(link.commands.isEmpty())
    }

    @Test
    fun `with nothing to remember the choice it isn't sent`() = runTest {
        val support = BandSupport(context, backgroundScope, flowOf("AA:BB"), flowOf("M2459B1"))
        val settings = BandSettingsSync(link, backgroundScope, support) { null }
        runCurrent()
        settings.tells(told)
        assertFalse(settings.writeRhythm(true))
        assertTrue(link.commands.isEmpty())
    }

    @Test
    fun `a choice the band never answered goes out again on the next connection, once`() = runTest {
        val settings = sync()
        settings.tells(told)
        settings.writeRhythm(true)
        settings.outOfReach()
        assertEquals(SettingOutcome.NO_REPLY, outcome)
        link.sent.clear()

        settings.tells(alerting) // changed on the wrist meanwhile
        assertEquals(listOf("8/11"), link.commands)
        wrote(alerting.check(true))
        assertEquals(SettingOutcome.WAITING, outcome)
        settings.tells(alerting) // asked for before it went out
        assertEquals(1, link.count("8/11"))
        settings.answers(0)
        settings.tells(alerting)
        assertEquals(SettingOutcome.CONFIRMED, outcome)
        assertEquals("one change, though it went twice", listOf(SettingOutcome.CONFIRMED), memory.records.value.changes.map { it.outcome })

        settings.outOfReach()
        settings.tells(alerting)
        assertEquals("the band has it", 1, link.count("8/11"))
    }

    @Test
    fun `a silent band isn't told again and again`() = runTest {
        val settings = sync()
        settings.tells(told)
        settings.writeRhythm(true)
        advanceTimeBy(20_000)
        assertEquals(SettingOutcome.NO_REPLY, outcome)
        assertEquals("true", chosen)
        repeat(3) { settings.tells(told) }
        assertEquals("not on this connection", 1, link.count("8/11"))
    }

    @Test
    fun `a yes that comes late counts`() = runTest {
        val settings = sync()
        settings.tells(told)
        settings.writeRhythm(true)
        advanceTimeBy(6_000)
        settings.answers(0)
        assertEquals(SettingOutcome.CONFIRMED, outcome)
    }

    @Test
    fun `after a no the band gets back what it had, and hears no more of the check`() = runTest {
        val settings = sync()
        settings.tells(told)
        settings.writeRhythm(true)
        settings.answers(Incoming.NOT_TAKEN)
        assertEquals(SettingOutcome.REFUSED, outcome)
        assertNull(chosen)
        assertEquals(listOf("8/11", "8/11", "8/10"), link.commands)
        wrote(told)
        settings.answers(0)
        settings.tells(told)
        settings.write(SettingKind.HEART_RATE, alerting)
        wrote(alerting)
        settings.outOfReach()
        link.sent.clear()
        settings.tells(told)
        assertEquals("nor on the next connection", emptyList<String>(), link.commands)
    }

    @Test
    fun `the check the band took before stays when it turns down the next choice`() = runTest {
        val settings = sync()
        settings.tells(told)
        settings.writeRhythm(true)
        settings.answers(0)
        settings.writeRhythm(false)
        settings.answers(Incoming.NOT_TAKEN)
        assertEquals("true", chosen)
        wrote(told.check(true))
    }

    @Test
    fun `each answer is about the oldest write without one`() = runTest {
        val settings = sync()
        settings.tells(told)
        settings.write(SettingKind.HEART_RATE, alerting) // before anyone chose the check
        settings.writeRhythm(true)
        settings.write(SettingKind.HEART_RATE, HeartRateSettings.read(alerting).copy(highThreshold = 70).applyTo(alerting))
        assertEquals(3, link.count("8/11"))
        settings.answers(0)
        assertEquals("that was about the first", SettingOutcome.WAITING, outcome)
        settings.answers(0)
        assertEquals(SettingOutcome.CONFIRMED, outcome)
        settings.answers(Incoming.NOT_TAKEN)
        assertEquals("it was the limit that the band turned down", SettingOutcome.CONFIRMED, outcome)
        assertEquals("true", chosen)
        wrote(told.check(true))
    }

    @Test
    fun `a write that never had an answer doesn't take the one of the choice`() = runTest {
        val settings = sync()
        settings.tells(told)
        settings.write(SettingKind.HEART_RATE, alerting)
        advanceTimeBy(20_000)
        settings.writeRhythm(true)
        settings.answers(0)
        assertEquals("silence", SettingOutcome.CONFIRMED, outcome)

        settings.write(SettingKind.HEART_RATE, alerting)
        settings.outOfReach()
        settings.tells(told)
        settings.writeRhythm(false)
        settings.answers(Incoming.NOT_TAKEN)
        assertEquals("a lost link", SettingOutcome.REFUSED, outcome)
    }

    @Test
    fun `switched on and off again before the band answers, off is what stays`() = runTest {
        val settings = sync()
        settings.tells(told)
        settings.writeRhythm(true)
        settings.writeRhythm(false)
        wrote(told.check(false))
        settings.answers(0)
        assertEquals("false", chosen)
        assertEquals(SettingOutcome.WAITING, outcome)
        settings.answers(0)
        assertEquals("false", chosen)
        assertEquals(SettingOutcome.CONFIRMED, outcome)
        val change = memory.records.value.changes.single()
        assertEquals("false" to "false", change.before to change.after)
    }

    @Test
    fun `the diagnostic has the last choice and how it ended`() = runTest {
        val settings = sync()
        fun told() = settings.report().filter { "rhythm" in it }
        settings.tells(this@IrregularRhythmCheckTest.told)
        assertEquals("nobody chose", emptyList<String>(), told())
        settings.writeRhythm(true)
        assertEquals(listOf("Irregular rhythm check, which the band never tells: on, last one sent waiting"), told())
        settings.answers(0)
        assertEquals(listOf("Irregular rhythm check, which the band never tells: on, last one sent confirmed"), told())
        settings.writeRhythm(false)
        settings.answers(Incoming.NOT_TAKEN)
        assertEquals(listOf("Irregular rhythm check, which the band never tells: on, last one sent refused"), told())
        settings.answers(0) // what it had, sent back to it
        settings.writeRhythm(false)
        settings.answers(0)
        assertEquals(listOf("Irregular rhythm check, which the band never tells: off, last one sent confirmed"), told())
    }

    /** Another model, or a later firmware. */
    @Test
    fun `a band that does tell it is believed`() = runTest {
        val settings = sync()
        settings.tells(told)
        settings.writeRhythm(true)
        settings.outOfReach()
        link.sent.clear()
        settings.tells(told.check(false))
        assertEquals("it says what it has", emptyList<String>(), link.commands)
        settings.write(SettingKind.HEART_RATE, alerting.check(false))
        wrote(alerting.check(false))
    }
}
