package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.Fields
import club.touchtech.openmemeband.protocol.features.DeviceSettings
import club.touchtech.openmemeband.protocol.features.HeartRateSettings
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.IrregularRhythmSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.SpO2Settings
import java.time.Duration
import kotlin.concurrent.thread
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/** Reading and writing the band's settings: retries, silence, refusals and read-back. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class BandSettingsSyncTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val link = FakeBandLink()

    /** An empty message is a valid answer: every field at its default. */
    private val answer = ByteArray(0)

    @Before
    fun forget() {
        context.getSharedPreferences("band_support", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun TestScope.sync(memory: SettingMemory? = null): BandSettingsSync {
        val support = BandSupport(context, backgroundScope, flowOf("AA:BB"), flowOf(null))
        return BandSettingsSync(link, backgroundScope, support, memory) { null }.also { runCurrent() }
    }

    private fun TestScope.memory() = SettingMemory(context, backgroundScope, flowOf("AA:BB")).also { runCurrent() }

    @Test
    fun `a silent setting is asked twice, then hidden`() = runTest {
        val settings = sync()
        settings.refresh(SettingKind.STRESS)
        advanceTimeBy(5_001)
        assertEquals(listOf("8/14", "8/14"), link.commands)
        assertFalse(SettingKind.STRESS in settings.unsupported.value)
        advanceTimeBy(20_000)
        assertEquals("no third try", 2, link.sent.size)
        assertTrue(SettingKind.STRESS in settings.noAnswer.value)
        assertTrue(SettingKind.STRESS in settings.unsupported.value)
    }

    @Test
    fun `an answer stops the retry and shows the setting`() = runTest {
        val settings = sync()
        settings.refresh(SettingKind.STRESS)
        settings.onBand(Incoming.Setting(SettingKind.STRESS, answer))
        advanceTimeBy(20_000)
        assertEquals(1, link.sent.size)
        assertArrayEquals(answer, settings.values.value[SettingKind.STRESS])
        assertFalse(SettingKind.STRESS in settings.unsupported.value)
    }

    @Test
    fun `a setting the band answered before stays shown through a silent connection`() = runTest {
        val settings = sync()
        settings.onBand(Incoming.Setting(SettingKind.STRESS, answer))
        settings.onDisconnected()
        settings.refresh(SettingKind.STRESS)
        advanceTimeBy(20_000)
        assertTrue(SettingKind.STRESS in settings.noAnswer.value)
        assertFalse(SettingKind.STRESS in settings.unsupported.value)
    }

    @Test
    fun `a setting that this band answers comes back by itself after a silence`() = runTest {
        val settings = sync()
        settings.onBand(Incoming.Setting(SettingKind.STRESS, answer))
        settings.onDisconnected()
        listOf(SettingKind.STRESS, SettingKind.SPO2).forEach(settings::refresh)
        advanceTimeBy(20_000)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(20))
        link.sent.clear()
        settings.readAgain()
        advanceTimeBy(20_000)
        assertEquals("not the one it never answered", listOf("8/14"), link.commands)
        settings.onBand(Incoming.Setting(SettingKind.STRESS, answer))
        assertFalse(SettingKind.STRESS in settings.noAnswer.value)
    }

    @Test
    fun `a refused setting is hidden and asked once on the next connection`() = runTest {
        val settings = sync()
        settings.refresh(SettingKind.STRESS)
        settings.onBand(Incoming.Ack(8, 14, status = 1))
        runCurrent()
        assertTrue(SettingKind.STRESS in settings.unsupported.value)

        settings.onDisconnected()
        link.sent.clear()
        settings.refresh(SettingKind.STRESS)
        advanceTimeBy(20_000)
        assertEquals(1, link.sent.size)
        assertTrue(SettingKind.STRESS in settings.unsupported.value)
    }

    @Test
    fun `a setting is unknown until the band tells it, turns it down or stays silent`() = runTest {
        val settings = sync()
        fun unknown(kind: SettingKind): Boolean {
            runCurrent()
            return kind in settings.unknown.value
        }
        assertTrue(unknown(SettingKind.STRESS))
        listOf(SettingKind.STRESS, SettingKind.SPO2, SettingKind.STANDING).forEach(settings::refresh)
        settings.onBand(Incoming.Setting(SettingKind.STRESS, answer))
        settings.onBand(Incoming.Ack(8, 8, status = 1))
        assertFalse("told", unknown(SettingKind.STRESS))
        assertFalse("turned down", unknown(SettingKind.SPO2))
        assertTrue("asked", unknown(SettingKind.STANDING))
        advanceTimeBy(10_001)
        assertFalse("no answer to any try", unknown(SettingKind.STANDING))
        settings.onDisconnected()
        assertTrue("it can be another by the next connection", unknown(SettingKind.STRESS))
        assertFalse("this band hasn't got it", unknown(SettingKind.SPO2))
        settings.refresh(SettingKind.STRESS)
        advanceTimeBy(10_001)
        assertFalse("it answered on another day, and not on this one", unknown(SettingKind.STRESS))
    }

    @Test
    fun `a write shows at once and what the band kept is read back`() = runTest {
        val settings = sync()
        val changed = byteArrayOf(8, 1)
        assertTrue(settings.write(SettingKind.STRESS, changed))
        assertArrayEquals(DeviceSettings.write(SettingKind.STRESS, changed), link.sent.single())
        assertArrayEquals(changed, settings.values.value[SettingKind.STRESS])

        settings.onBand(Incoming.Ack(8, 15, status = 0))
        assertEquals(listOf("8/15", "8/14"), link.commands)
        settings.onBand(Incoming.Setting(SettingKind.STRESS, answer))
        assertArrayEquals("the band has the last word", answer, settings.values.value[SettingKind.STRESS])
    }

    private fun shown(vararg goals: Int) = Fields().apply { goals.forEach { message(1, Fields().int(1, it)) } }.encode()

    /** docs/protocol/spec-band-settings-extra.md §7: a Band 10 takes the goals on its screen, and never says that it did. */
    @Test
    fun `what the band takes without a word is read back at once`() = runTest {
        val memory = memory()
        val settings = sync(memory)
        settings.onBand(Incoming.Setting(SettingKind.GOALS_SHOWN, shown(1, 2, 3)))
        assertTrue(settings.write(SettingKind.GOALS_SHOWN, shown(1, 2, 4)))
        runCurrent()
        assertEquals("the band drops the second of two sent together", listOf("8/43"), link.commands)
        advanceTimeBy(1_000)
        assertEquals(listOf("8/43", "8/42"), link.commands)
        settings.onBand(Incoming.Setting(SettingKind.GOALS_SHOWN, shown(1, 2, 4)))
        assertEquals(SettingOutcome.CONFIRMED, memory.records.value.changes.single().outcome)
        advanceTimeBy(30_000)
        assertEquals("nothing more to ask", 2, link.sent.size)
    }

    @Test
    fun `a reading asked for before such a change says nothing of it`() = runTest {
        val memory = memory()
        val settings = sync(memory)
        settings.onBand(Incoming.Setting(SettingKind.GOALS_SHOWN, shown(1, 2, 3)))
        settings.refresh(SettingKind.GOALS_SHOWN)
        assertTrue(settings.write(SettingKind.GOALS_SHOWN, shown(1, 2, 4)))
        advanceTimeBy(1_000)
        settings.onBand(Incoming.Setting(SettingKind.GOALS_SHOWN, shown(1, 2, 3)))
        assertArrayEquals(shown(1, 2, 4), settings.values.value[SettingKind.GOALS_SHOWN])
        assertEquals(SettingOutcome.WAITING, memory.records.value.changes.single().outcome)
        advanceTimeBy(5_000)
        assertEquals(listOf("8/42", "8/43", "8/42"), link.commands)
        settings.onBand(Incoming.Setting(SettingKind.GOALS_SHOWN, shown(1, 2, 4)))
        assertEquals(SettingOutcome.CONFIRMED, memory.records.value.changes.single().outcome)
    }

    @Test
    fun `nothing changes on screen when the write can't go out`() = runTest {
        val settings = sync()
        link.isReady = false
        assertFalse(settings.write(SettingKind.STRESS, byteArrayOf(8, 1)))
        assertTrue(settings.values.value.isEmpty())
    }

    @Test
    fun `an unreadable setting is not kept`() = runTest {
        val settings = sync()
        settings.onBand(Incoming.Setting(SettingKind.STRESS, byteArrayOf(8)))
        assertTrue(settings.values.value.isEmpty())
    }

    @Test
    fun `settings are read one at a time after login`() = runTest {
        val settings = sync()
        var done = false
        settings.refreshAll { done = true }
        runCurrent()
        assertEquals("the band drops the second of two reads sent together", 1, link.sent.size)
        advanceTimeBy(401)
        assertEquals(2, link.sent.size)
        advanceTimeBy(400L * SettingKind.entries.size)
        assertTrue(done)
    }

    /** The heart rate message holds many settings. Here one of them is changed on the wrist, and the app is not told. */
    private val heart = HeartRateSettings(true, 10, false, 120, false, 40).applyTo(IrregularRhythmSettings(false).applyTo(answer))
    private val onWrist = IrregularRhythmSettings(true).applyTo(heart)

    private fun highAlert(raw: ByteArray) = HeartRateSettings.read(raw).copy(highAlert = true).applyTo(raw)

    @Test
    fun `a change goes out on top of what was changed on the wrist`() = runTest {
        val memory = memory()
        val settings = sync(memory)
        settings.onBand(Incoming.Setting(SettingKind.HEART_RATE, heart))
        ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
        assertTrue(settings.write(SettingKind.HEART_RATE, highAlert(heart)))
        assertTrue("shown at once", HeartRateSettings.read(settings.values.value.getValue(SettingKind.HEART_RATE)).highAlert)
        assertEquals("first what the band has now", listOf("8/10"), link.commands)

        settings.onBand(Incoming.Setting(SettingKind.HEART_RATE, onWrist))
        assertEquals(listOf("8/10", "8/11"), link.commands)
        assertArrayEquals(DeviceSettings.write(SettingKind.HEART_RATE, highAlert(onWrist)), link.sent.last())
        assertArrayEquals(highAlert(onWrist), settings.values.value[SettingKind.HEART_RATE])
        val change = memory.records.value.changes.single()
        assertEquals("taking it back leaves the wrist's choice alone", onWrist.toHexString(), change.before)
        assertEquals(SettingOutcome.WAITING, change.outcome)

        settings.onBand(Incoming.Ack(8, 11, status = 0))
        settings.onBand(Incoming.Setting(SettingKind.HEART_RATE, highAlert(onWrist)))
        assertEquals(SettingOutcome.CONFIRMED, memory.records.value.changes.single().outcome)
    }

    @Test
    fun `without an answer a change goes out as it is`() = runTest {
        val settings = sync()
        settings.onBand(Incoming.Setting(SettingKind.HEART_RATE, heart))
        ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
        settings.write(SettingKind.HEART_RATE, highAlert(heart))
        advanceTimeBy(1_001)
        assertEquals(listOf("8/10", "8/11"), link.commands)
        assertArrayEquals(DeviceSettings.write(SettingKind.HEART_RATE, highAlert(heart)), link.sent.last())
    }

    @Test
    fun `two changes in a row go out as one`() = runTest {
        val settings = sync()
        settings.onBand(Incoming.Setting(SettingKind.HEART_RATE, heart))
        ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
        settings.write(SettingKind.HEART_RATE, highAlert(heart))
        val shown = settings.values.value.getValue(SettingKind.HEART_RATE)
        settings.write(SettingKind.HEART_RATE, HeartRateSettings.read(shown).copy(intervalMinutes = 30).applyTo(shown))
        settings.onBand(Incoming.Setting(SettingKind.HEART_RATE, onWrist))
        assertEquals(listOf("8/10", "8/11"), link.commands)
        val now = settings.values.value.getValue(SettingKind.HEART_RATE)
        assertEquals(HeartRateSettings(true, 30, true, 120, false, 40), HeartRateSettings.read(now))
        assertEquals(IrregularRhythmSettings(true), IrregularRhythmSettings.read(now))
        assertArrayEquals(DeviceSettings.write(SettingKind.HEART_RATE, now), link.sent.last())
        advanceTimeBy(1_001)
        assertEquals("only once", 1, link.count("8/11"))
    }

    /** A page has both alerts from one reading: with the second made on that, the first would go back. */
    @Test
    fun `two changes made from the same drawing are both kept`() = runTest {
        val settings = sync()
        assertFalse("not told yet", settings.change(SettingKind.HEART_RATE, ::highAlert))
        assertEquals(emptyList<String>(), link.commands)
        settings.onBand(Incoming.Setting(SettingKind.HEART_RATE, heart))
        ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
        assertTrue(settings.change(SettingKind.HEART_RATE, ::highAlert))
        assertTrue(settings.change(SettingKind.HEART_RATE) { HeartRateSettings.read(it).copy(lowAlert = true).applyTo(it) })
        settings.onBand(Incoming.Setting(SettingKind.HEART_RATE, onWrist))
        val now = settings.values.value.getValue(SettingKind.HEART_RATE)
        assertEquals(HeartRateSettings.read(onWrist).copy(highAlert = true, lowAlert = true), HeartRateSettings.read(now))
        assertEquals("the wrist's own choice", IrregularRhythmSettings(true), IrregularRhythmSettings.read(now))
        assertArrayEquals(DeviceSettings.write(SettingKind.HEART_RATE, now), link.sent.last())
    }

    /** The band told something newer that the page hadn't drawn yet. */
    @Test
    fun `a change is made on what the band told last`() = runTest {
        val settings = sync()
        settings.onBand(Incoming.Setting(SettingKind.HEART_RATE, heart))
        settings.onBand(Incoming.Setting(SettingKind.HEART_RATE, onWrist))
        settings.change(SettingKind.HEART_RATE, ::highAlert)
        assertArrayEquals(DeviceSettings.write(SettingKind.HEART_RATE, highAlert(onWrist)), link.sent.last())
    }

    /** The band's answers come on another thread than the one of the page. */
    @Test
    fun `an answer that comes in the middle of a change waits for it`() = runTest {
        val settings = sync()
        settings.onBand(Incoming.Setting(SettingKind.HEART_RATE, heart))
        ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
        val answer = thread(start = false) { settings.onBand(Incoming.Setting(SettingKind.HEART_RATE, onWrist)) }
        settings.change(SettingKind.HEART_RATE) { raw ->
            answer.start()
            answer.join(200)
            highAlert(raw)
        }
        answer.join()
        assertArrayEquals("the wrist's choice and the one made here", DeviceSettings.write(SettingKind.HEART_RATE, highAlert(onWrist)), link.sent.last())
    }

    /** 120, then 110, then 120 again, while the wrist had chosen 140: here the last word is 120, though it is what was shown before. */
    @Test
    fun `a value touched and put back is still a choice`() = runTest {
        val settings = sync()
        settings.onBand(Incoming.Setting(SettingKind.HEART_RATE, heart))
        ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
        fun limit(raw: ByteArray, bpm: Int) = HeartRateSettings.read(raw).copy(highThreshold = bpm).applyTo(raw)
        for (bpm in listOf(110, 120)) settings.write(SettingKind.HEART_RATE, limit(settings.values.value.getValue(SettingKind.HEART_RATE), bpm))
        settings.onBand(Incoming.Setting(SettingKind.HEART_RATE, limit(onWrist, 140)))
        assertArrayEquals(DeviceSettings.write(SettingKind.HEART_RATE, limit(onWrist, 120)), link.sent.last())
    }

    /** Three switches of one page, touched one after the other faster than the band answers. */
    @Test
    fun `the answer to an earlier change says nothing about the next one`() = runTest {
        val settings = sync()
        fun shown() = settings.values.value.getValue(SettingKind.HEART_RATE)
        settings.onBand(Incoming.Setting(SettingKind.HEART_RATE, heart))
        settings.write(SettingKind.HEART_RATE, highAlert(heart))
        settings.write(SettingKind.HEART_RATE, HeartRateSettings.read(shown()).copy(intervalMinutes = 30).applyTo(shown()))
        settings.onBand(Incoming.Ack(8, 11, status = 0))
        settings.onBand(Incoming.Setting(SettingKind.HEART_RATE, highAlert(heart)))
        assertEquals("the second is still on its way", 30, HeartRateSettings.read(shown()).intervalMinutes)

        val third = IrregularRhythmSettings(true).applyTo(shown())
        settings.write(SettingKind.HEART_RATE, third)
        assertArrayEquals("and the third takes it along", DeviceSettings.write(SettingKind.HEART_RATE, third), link.sent.last())
        assertEquals(HeartRateSettings(true, 30, true, 120, false, 40), HeartRateSettings.read(third))

        repeat(2) { settings.onBand(Incoming.Ack(8, 11, status = 0)) }
        settings.onBand(Incoming.Setting(SettingKind.HEART_RATE, heart))
        assertArrayEquals("the band has the last word", heart, shown())
    }

    @Test
    fun `out of reach before the band answers, nothing goes out later`() = runTest {
        val settings = sync()
        settings.onBand(Incoming.Setting(SettingKind.HEART_RATE, heart))
        ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
        settings.write(SettingKind.HEART_RATE, highAlert(heart))
        settings.onDisconnected()
        settings.onBand(Incoming.Setting(SettingKind.HEART_RATE, onWrist))
        advanceTimeBy(20_000)
        assertEquals(listOf("8/10"), link.commands)
        assertArrayEquals(onWrist, settings.values.value[SettingKind.HEART_RATE])
    }

    /** Blood oxygen as a Band 10 tells it: all day, no choice of how often, and 0 for the limit of an alert that is off. */
    private fun oxygen(alert: Boolean, limit: Int) =
        Fields().bool(1, true).int(2, 2).int(3, 0).message(4, Fields().bool(1, alert).int(2, limit)).encode()

    private val oxygenKey = BandSupport.setting(SettingKind.SPO2)

    /** It has already taken what comes before the limit: the alert is on by then, with a limit that nothing on it goes by. */
    @Test
    fun `after a no the band gets back what it had`() = runTest {
        val memory = memory()
        val settings = sync(memory)
        val had = oxygen(alert = false, limit = 0)
        settings.onBand(Incoming.Setting(SettingKind.SPO2, had))
        settings.write(SettingKind.SPO2, SpO2Settings(mode = 2, lowAlert = true, lowThreshold = 70).applyTo(had))
        settings.onBand(Incoming.Ack(8, 9, Incoming.NOT_TAKEN))
        assertEquals("put back, and only then read", listOf("8/9", "8/9", "8/8"), link.commands)
        assertArrayEquals(DeviceSettings.write(SettingKind.SPO2, had), link.sent[1])
        assertArrayEquals(had, settings.values.value[SettingKind.SPO2])
        assertEquals(SettingOutcome.REFUSED, memory.records.value.changes.single().outcome)

        settings.onBand(Incoming.Ack(8, 9, Incoming.NOT_TAKEN))
        assertEquals("tried only once", 2, link.count("8/9"))
        assertEquals("nobody asked for that one", 1, memory.records.value.changes.size)
    }

    @Test
    fun `a change made right after a no isn't taken for what the band goes back to`() = runTest {
        val memory = memory()
        val settings = sync(memory)
        val old = oxygen(alert = false, limit = 0)
        val wanted = oxygen(alert = true, limit = 85)
        settings.onBand(Incoming.Setting(SettingKind.SPO2, old))
        settings.write(SettingKind.SPO2, oxygen(alert = true, limit = 70))
        settings.onBand(Incoming.Ack(8, 9, Incoming.NOT_TAKEN))
        settings.write(SettingKind.SPO2, wanted)
        assertEquals(listOf("8/9", "8/9", "8/8", "8/9"), link.commands)
        settings.onBand(Incoming.Ack(8, 9, status = 0)) // it went back
        settings.onBand(Incoming.Setting(SettingKind.SPO2, old)) // asked for before the change
        assertArrayEquals("the change is still on its way", wanted, settings.values.value[SettingKind.SPO2])
        assertEquals(SettingOutcome.WAITING, memory.records.value.lastChange(oxygenKey)?.outcome)
        settings.onBand(Incoming.Ack(8, 9, status = 0))
        settings.onBand(Incoming.Setting(SettingKind.SPO2, wanted))
        assertEquals(SettingOutcome.CONFIRMED, memory.records.value.lastChange(oxygenKey)?.outcome)
    }

    @Test
    fun `a setting the band says it doesn't have isn't sent twice`() = runTest {
        val settings = sync()
        settings.onBand(Incoming.Setting(SettingKind.SPO2, oxygen(alert = false, limit = 0)))
        settings.write(SettingKind.SPO2, oxygen(alert = true, limit = 90))
        settings.onBand(Incoming.Ack(8, 9, status = 1))
        assertEquals(listOf("8/9", "8/8"), link.commands)
    }

    /** How the app was until December 2026: it turned the alert on with the limit 0, and took the band's no for a yes. */
    private fun leftHalfOn(memory: SettingMemory, asked: ByteArray) {
        memory.sent(oxygenKey, oxygen(alert = false, limit = 0).toHexString(), asked.toHexString())
        memory.read(oxygenKey, oxygen(alert = true, limit = 80).toHexString(), settles = true, same = { a, b -> a == b }, proves = { _, _ -> emptySet() })
        assertEquals(SettingOutcome.KEPT_OTHER, memory.records.value.changes.single().outcome)
    }

    @Test
    fun `an oxygen alert that an older version left half on is turned on for good`() = runTest {
        val memory = memory()
        val settings = sync(memory)
        leftHalfOn(memory, asked = oxygen(alert = true, limit = 0))
        val told = oxygen(alert = true, limit = 80)
        settings.onBand(Incoming.Setting(SettingKind.SPO2, told))
        assertEquals(listOf("8/9"), link.commands)
        assertArrayEquals("the same values, which the band can use", DeviceSettings.write(SettingKind.SPO2, told), link.sent.single())
        settings.onBand(Incoming.Ack(8, 9, status = 0))
        settings.onBand(Incoming.Setting(SettingKind.SPO2, told))
        settings.onDisconnected()
        settings.onBand(Incoming.Setting(SettingKind.SPO2, told))
        assertEquals("only once", 1, link.count("8/9"))
    }

    @Test
    fun `one left half on as the connection fell is turned on for good too`() = runTest {
        val memory = memory()
        val settings = sync(memory)
        memory.sent(oxygenKey, oxygen(alert = false, limit = 0).toHexString(), oxygen(alert = true, limit = 0).toHexString())
        memory.onDisconnected()
        val told = oxygen(alert = true, limit = 80)
        settings.onBand(Incoming.Setting(SettingKind.SPO2, told))
        assertEquals(listOf("8/9"), link.commands)
        assertArrayEquals(DeviceSettings.write(SettingKind.SPO2, told), link.sent.single())
    }

    @Test
    fun `an oxygen alert that the band itself tells without a limit is left alone`() = runTest {
        val memory = memory()
        val settings = sync(memory)
        val told = oxygen(alert = true, limit = 0)
        memory.sent(oxygenKey, oxygen(alert = false, limit = 0).toHexString(), told.toHexString())
        memory.onDisconnected()
        repeat(2) { settings.onBand(Incoming.Setting(SettingKind.SPO2, told)) }
        assertEquals("sent again it would say no more than before", emptyList<String>(), link.commands)
    }

    @Test
    fun `an oxygen alert that isn't half on is left alone`() = runTest {
        val memory = memory()
        val settings = sync(memory)
        settings.onBand(Incoming.Setting(SettingKind.SPO2, oxygen(alert = true, limit = 80)))
        assertEquals("nothing was changed from here", emptyList<String>(), link.commands)

        leftHalfOn(memory, asked = oxygen(alert = true, limit = 0))
        settings.onBand(Incoming.Setting(SettingKind.SPO2, oxygen(alert = false, limit = 0)))
        assertEquals("the band started again and it is off", emptyList<String>(), link.commands)
    }

    @Test
    fun `a limit the band changed by itself is left alone`() = runTest {
        val memory = memory()
        val settings = sync(memory)
        leftHalfOn(memory, asked = oxygen(alert = true, limit = 90))
        settings.onBand(Incoming.Setting(SettingKind.SPO2, oxygen(alert = true, limit = 80)))
        assertEquals(emptyList<String>(), link.commands)
    }
}
