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

    private fun TestScope.sync(): BandSettingsSync {
        val support = BandSupport(context, backgroundScope, flowOf("AA:BB"), flowOf(null))
        return BandSettingsSync(link, backgroundScope, support) { null }.also { runCurrent() }
    }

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
        val memory = SettingMemory(context, backgroundScope, flowOf("AA:BB"))
        val support = BandSupport(context, backgroundScope, flowOf("AA:BB"), flowOf(null))
        val settings = BandSettingsSync(link, backgroundScope, support, memory) { null }
        runCurrent()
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
}
