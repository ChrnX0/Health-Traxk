package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.protocol.features.DeviceSettings
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.SettingKind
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
}
