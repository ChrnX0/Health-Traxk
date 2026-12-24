package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.IrregularRhythmSettings
import club.touchtech.openmemeband.protocol.features.MiscSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.StressSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the app remembers about each setting, and how a change ends. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class SettingMemoryTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val link = FakeBandLink()
    private val address = MutableStateFlow<String?>("AA:BB")
    private var now = 1_000_000L

    private val off = StressSettings(allDay = false, relaxReminder = false).applyTo(ByteArray(0))
    private val on = StressSettings(allDay = true, relaxReminder = false).applyTo(ByteArray(0))
    private val stress = BandSupport.setting(SettingKind.STRESS)

    @Before
    fun forget() {
        listOf("band_support", SettingMemory.PREFS).forEach { context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
    }

    private fun TestScope.memory() = SettingMemory(context, backgroundScope, address) { now }.also { runCurrent() }

    private fun TestScope.sync(memory: SettingMemory): BandSettingsSync {
        val support = BandSupport(context, backgroundScope, flowOf("AA:BB"), flowOf(null))
        return BandSettingsSync(link, backgroundScope, support, memory) { null }.also { runCurrent() }
    }

    private fun SettingMemory.outcome(key: String = stress) = records.value.lastChange(key)?.outcome

    @Test
    fun `the last value read survives the connection and the app`() = runTest {
        val memory = memory()
        val settings = sync(memory)
        settings.onBand(Incoming.Setting(SettingKind.STRESS, on))
        settings.onDisconnected()
        memory.onDisconnected()
        val again = memory().records.value.values.getValue(stress)
        assertArrayEquals(on, again.value.hexToByteArray())
        assertEquals(now, again.readAt)
    }

    @Test
    fun `each band has its own memory`() = runTest {
        val memory = memory()
        memory.read(stress, "01")
        address.value = "CC:DD"
        runCurrent()
        assertTrue(memory.records.value.values.isEmpty())
        address.value = "AA:BB"
        runCurrent()
        assertEquals("01", memory.records.value.values.getValue(stress).value)
    }

    @Test
    fun `a write read back the same is confirmed`() = runTest {
        val memory = memory()
        val settings = sync(memory)
        settings.onBand(Incoming.Setting(SettingKind.STRESS, off))
        settings.write(SettingKind.STRESS, on)
        assertEquals(SettingOutcome.WAITING, memory.outcome())
        settings.onBand(Incoming.Ack(8, 15, status = 0))
        settings.onBand(Incoming.Setting(SettingKind.STRESS, on))
        assertEquals(SettingOutcome.CONFIRMED, memory.outcome())
        assertTrue(stress in memory.records.value.proven)
        advanceTimeBy(60_000)
        assertEquals(SettingOutcome.CONFIRMED, memory.outcome())
    }

    @Test
    fun `a refused write goes back to the value before it`() = runTest {
        val memory = memory()
        val settings = sync(memory)
        settings.onBand(Incoming.Setting(SettingKind.STRESS, off))
        settings.write(SettingKind.STRESS, on)
        settings.onBand(Incoming.Ack(8, 15, status = 1))
        assertEquals(SettingOutcome.REFUSED, memory.outcome())
        assertArrayEquals("even before the read-back", off, settings.values.value[SettingKind.STRESS])
        settings.onBand(Incoming.Setting(SettingKind.STRESS, off))
        assertEquals(SettingOutcome.REFUSED, memory.outcome())
        assertFalse(stress in memory.records.value.proven)
    }

    @Test
    fun `a band that takes the write but keeps its value is told apart`() = runTest {
        val memory = memory()
        val settings = sync(memory)
        settings.write(SettingKind.STRESS, on)
        settings.onBand(Incoming.Ack(8, 15, status = 0))
        settings.onBand(Incoming.Setting(SettingKind.STRESS, off))
        assertEquals(SettingOutcome.KEPT_OTHER, memory.outcome())
        assertArrayEquals(off, settings.values.value[SettingKind.STRESS])
    }

    @Test
    fun `a write nobody answers is asked about twice, then has no reply`() = runTest {
        val memory = memory()
        val settings = sync(memory)
        settings.onBand(Incoming.Setting(SettingKind.STRESS, off))
        settings.write(SettingKind.STRESS, on)
        advanceTimeBy(14_000)
        assertEquals(SettingOutcome.WAITING, memory.outcome())
        advanceTimeBy(2_000)
        assertEquals(SettingOutcome.NO_REPLY, memory.outcome())
        assertEquals(listOf("8/15", "8/14", "8/14"), link.commands)
        assertArrayEquals("shows what the band last said", off, settings.values.value[SettingKind.STRESS])
    }

    @Test
    fun `an old answer that crosses a write says nothing about it`() = runTest {
        val memory = memory()
        val settings = sync(memory)
        settings.refresh(SettingKind.STRESS)
        settings.write(SettingKind.STRESS, on)
        settings.onBand(Incoming.Setting(SettingKind.STRESS, off))
        assertEquals(SettingOutcome.WAITING, memory.outcome())
        assertArrayEquals(on, settings.values.value[SettingKind.STRESS])
    }

    @Test
    fun `a dropped link leaves no reply, and the next connection settles it`() = runTest {
        val memory = memory()
        val settings = sync(memory)
        settings.write(SettingKind.STRESS, on)
        settings.onDisconnected()
        memory.onDisconnected()
        assertEquals(SettingOutcome.NO_REPLY, memory.outcome())
        settings.onBand(Incoming.Setting(SettingKind.STRESS, on))
        assertEquals(SettingOutcome.CONFIRMED, memory.outcome())
    }

    @Test
    fun `a third value found later says nothing about a change nobody answered`() = runTest {
        val memory = memory()
        memory.read("any", "a")
        memory.sent("any", "a", "b")
        memory.onDisconnected()
        memory.read("any", "c")
        assertEquals(SettingOutcome.NO_REPLY, memory.outcome("any"))
        memory.read("any", "a")
        assertEquals(SettingOutcome.KEPT_OTHER, memory.outcome("any"))
    }

    @Test
    fun `quick changes become one, back to the first value`() = runTest {
        val memory = memory()
        val settings = sync(memory)
        settings.onBand(Incoming.Setting(SettingKind.STRESS, off))
        settings.write(SettingKind.STRESS, on)
        settings.write(SettingKind.STRESS, StressSettings(allDay = true, relaxReminder = true).applyTo(on))
        val change = memory.records.value.changes.single()
        assertArrayEquals(off, change.before!!.hexToByteArray())
    }

    @Test
    fun `a shared message only proves the part that changed`() = runTest {
        val memory = memory()
        val settings = sync(memory)
        val before = IrregularRhythmSettings(false).applyTo(ByteArray(0))
        settings.onBand(Incoming.Setting(SettingKind.HEART_RATE, before))
        val after = IrregularRhythmSettings(true).applyTo(before)
        settings.write(SettingKind.HEART_RATE, after)
        settings.onBand(Incoming.Ack(8, 11, status = 0))
        settings.onBand(Incoming.Setting(SettingKind.HEART_RATE, after))
        assertTrue(BandSettingsSync.IRREGULAR_RHYTHM in memory.records.value.proven)
        assertFalse(BandSettingsSync.SPO2_FREQUENCY in memory.records.value.proven)
    }

    @Test
    fun `what has no read-back waits for its acknowledgement`() = runTest {
        val memory = memory()
        fun outcome() = memory.records.value.deliveries["language"]?.outcome
        memory.delivered("language")
        assertEquals(SettingOutcome.WAITING, outcome())
        advanceTimeBy(9_000)
        assertEquals(SettingOutcome.NO_REPLY, outcome())
        memory.delivered("language")
        memory.acknowledged("language", 0)
        assertEquals(SettingOutcome.CONFIRMED, outcome())
        advanceTimeBy(9_000)
        assertEquals(SettingOutcome.CONFIRMED, outcome())
    }

    @Test
    fun `sent again before the answer came, the first answer is not the second's`() = runTest {
        val memory = memory()
        fun outcome() = memory.records.value.deliveries["language"]?.outcome
        memory.delivered("language") // by the app, at login
        memory.delivered("language") // by the user, right after
        memory.acknowledged("language", 0)
        assertEquals(SettingOutcome.WAITING, outcome())
        memory.acknowledged("language", 1)
        assertEquals(SettingOutcome.REFUSED, outcome())
        memory.delivered("language")
        memory.acknowledged("language", 0)
        assertEquals("the count starts again", SettingOutcome.CONFIRMED, outcome())
    }

    @Test
    fun `sent twice and answered once, that answer counts when no other comes`() = runTest {
        val memory = memory()
        fun outcome() = memory.records.value.deliveries["language"]?.outcome
        memory.delivered("language")
        memory.delivered("language")
        memory.acknowledged("language", 0)
        advanceTimeBy(9_000)
        assertEquals(SettingOutcome.CONFIRMED, outcome())
        memory.delivered("language")
        advanceTimeBy(9_000)
        assertEquals("an old answer is not kept for later", SettingOutcome.NO_REPLY, outcome())
    }

    @Test
    fun `what a lost link left unanswered doesn't hold back the next answer`() = runTest {
        val memory = memory()
        fun outcome() = memory.records.value.deliveries["language"]?.outcome
        memory.delivered("language")
        memory.onDisconnected()
        assertEquals(SettingOutcome.NO_REPLY, outcome())
        memory.delivered("language")
        memory.acknowledged("language", 0)
        assertEquals(SettingOutcome.CONFIRMED, outcome())

        memory.delivered("language")
        address.value = "CC:DD"
        runCurrent()
        memory.delivered("language")
        memory.acknowledged("language", 0)
        assertEquals("another band", SettingOutcome.CONFIRMED, outcome())
    }

    @Test
    fun `general settings are confirmed, refused or left without an answer`() = runTest {
        val memory = memory()
        val misc = MiscSettingsFeed(link, backgroundScope, memory)
        misc.onBand(Incoming.Misc(MiscSettings(onlyWhenWorn = false)))
        misc.writeNotifications(MiscSettings(onlyWhenWorn = true))
        misc.onBand(Incoming.Ack(2, 15, status = 0))
        misc.onBand(Incoming.Misc(MiscSettings(onlyWhenWorn = true)))
        assertEquals(SettingOutcome.CONFIRMED, memory.outcome(MiscSettingsFeed.ONLY_WORN))

        misc.writeNotifications(MiscSettings(onlyWhenWorn = false))
        misc.onBand(Incoming.Ack(2, 15, status = 1))
        assertEquals(SettingOutcome.REFUSED, memory.outcome(MiscSettingsFeed.ONLY_WORN))
        assertEquals(true, misc.values.value.onlyWhenWorn)

        misc.onBand(Incoming.Misc(MiscSettings(wearingMode = 0)))
        misc.writeWearingMode(1)
        assertEquals(1, misc.values.value.wearingMode)
        advanceTimeBy(11_000)
        assertEquals("shows what the band last said", 0, misc.values.value.wearingMode)
        assertEquals(SettingOutcome.NO_REPLY, memory.outcome(MiscSettingsFeed.WEARING))
        assertEquals("the band is asked what it kept", "2/14", link.commands.last())
    }

    @Test
    fun `alerts with the wrist down are confirmed or refused like any other setting`() = runTest {
        val memory = memory()
        val misc = MiscSettingsFeed(link, backgroundScope, memory)
        misc.onBand(Incoming.Misc(MiscSettings(whenWristDown = true)))
        misc.writeNotifications(MiscSettings(whenWristDown = false))
        misc.onBand(Incoming.Ack(2, 15, status = 1))
        assertEquals(SettingOutcome.REFUSED, memory.outcome(MiscSettingsFeed.WRIST_DOWN))
        assertEquals(true, misc.values.value.whenWristDown)
        assertTrue(misc.write(MiscSettingsFeed.WRIST_DOWN, "false"))
        misc.onBand(Incoming.Ack(2, 15, status = 0))
        misc.onBand(Incoming.Misc(MiscSettings(whenWristDown = false)))
        advanceTimeBy(20_000)
        assertEquals(SettingOutcome.CONFIRMED, memory.outcome(MiscSettingsFeed.WRIST_DOWN))
        assertEquals("nothing undoes a confirmed change later", false, misc.values.value.whenWristDown)
    }

    @Test
    fun `what was kept as a wrist gesture is now what it always was`() = runTest {
        // The app first took the switch for a gesture and kept the band's own numbers.
        memory().apply {
            read("misc_wrist_gesture", "1")
            sent("misc_wrist_gesture", "1", "2")
            read("misc_wrist_gesture", "2")
        }
        val r = memory().records.value
        assertEquals("false", r.values[MiscSettingsFeed.WRIST_DOWN]?.value)
        assertEquals("true" to "false", r.lastChange(MiscSettingsFeed.WRIST_DOWN)?.let { it.before to it.after })
        assertEquals(setOf(MiscSettingsFeed.WRIST_DOWN), r.proven)
        assertTrue("misc_wrist_gesture" !in r.values)
    }

    @Test
    fun `a list is proven to work once the band keeps a change to it`() = runTest {
        val memory = memory()
        memory.noted(BandListKeys.TASKS, ListEdit.SAVE, SettingOutcome.KEPT_OTHER)
        memory.noted(BandListKeys.TASKS, ListEdit.SAVE, SettingOutcome.NO_REPLY)
        assertTrue(memory.records.value.proven.isEmpty())
        memory.noted(BandListKeys.TASKS, ListEdit.SAVE, SettingOutcome.CONFIRMED)
        assertEquals(setOf(BandListKeys.TASKS), memory.records.value.proven)
    }

    @Test
    fun `what the band did by itself can prove something too, for that band only`() = runTest {
        val memory = memory()
        memory.proved("phone_alarm")
        assertEquals(setOf("phone_alarm"), memory.records.value.proven)
        assertTrue("nobody changed a thing", memory.records.value.changes.isEmpty())
        assertEquals("kept", setOf("phone_alarm"), memory().records.value.proven)
        address.value = "CC:DD"
        runCurrent()
        assertTrue(memory.records.value.proven.isEmpty())
    }

    @Test
    fun `how a change ended is told once`() = runTest {
        val memory = memory()
        val told = mutableListOf<SettingAnswer>()
        backgroundScope.launch { memory.answers.collect { told += it } }
        val settings = sync(memory)
        settings.onBand(Incoming.Setting(SettingKind.STRESS, off))
        settings.write(SettingKind.STRESS, on)
        settings.onBand(Incoming.Ack(8, 15, status = 1))
        settings.onBand(Incoming.Setting(SettingKind.STRESS, off))
        memory.delivered("language")
        memory.acknowledged("language", 0)
        advanceTimeBy(60_000)
        assertEquals(listOf(SettingAnswer(stress, SettingOutcome.REFUSED), SettingAnswer("language", SettingOutcome.CONFIRMED)), told)
    }

    /** Who waits for the end of a change looks next at what the band has, and must not find there what was asked of it. */
    @Test
    fun `as the end of a change is told, the value is already the one the band has`() = runTest {
        val memory = memory()
        val settings = sync(memory)
        val found = mutableListOf<Pair<SettingOutcome, Boolean>>()
        // Unconfined: it looks in the very moment it is told.
        backgroundScope.launch(Dispatchers.Unconfined) {
            memory.records.mapNotNull { it.lastChange(stress)?.outcome }.distinctUntilChanged().filter { it != SettingOutcome.WAITING }
                .collect { found += it to settings.values.value.getValue(SettingKind.STRESS).contentEquals(on) }
        }
        settings.onBand(Incoming.Setting(SettingKind.STRESS, off))
        settings.write(SettingKind.STRESS, on)
        settings.onBand(Incoming.Ack(8, 15, status = 0))
        settings.onBand(Incoming.Setting(SettingKind.STRESS, off))
        settings.write(SettingKind.STRESS, on)
        settings.onBand(Incoming.Ack(8, 15, status = 1))
        settings.onBand(Incoming.Setting(SettingKind.STRESS, off))
        settings.write(SettingKind.STRESS, on)
        advanceTimeBy(16_000)
        settings.write(SettingKind.STRESS, on)
        settings.onBand(Incoming.Ack(8, 15, status = 0))
        settings.onBand(Incoming.Setting(SettingKind.STRESS, on))
        val expected = listOf(
            SettingOutcome.KEPT_OTHER to false, SettingOutcome.REFUSED to false, SettingOutcome.NO_REPLY to false, SettingOutcome.CONFIRMED to true,
        )
        assertEquals(expected, found)
    }

    @Test
    fun `phone changes are kept apart from the band's and clear together`() = runTest {
        val memory = memory()
        memory.changedOnPhone(PhoneSettings.MUSIC, "true", "false")
        memory.sent(stress, null, "01")
        address.value = null
        runCurrent()
        assertEquals(listOf(PhoneSettings.MUSIC), memory.records.value.changes.map { it.key })
        address.value = "AA:BB"
        runCurrent()
        assertEquals(2, memory.records.value.changes.size)
        memory.clearChanges()
        assertTrue(memory().records.value.changes.isEmpty())
        assertNull(memory.outcome())
    }
}
