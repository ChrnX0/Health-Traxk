package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.Fields
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.features.SensorProfileSwitch.End
import club.touchtech.openmemeband.health.LifeModeStore
import club.touchtech.openmemeband.health.SensorProfileStore
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.protocol.activity.LifeModes
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.SensorField
import club.touchtech.openmemeband.protocol.features.SensorProfile
import club.touchtech.openmemeband.protocol.features.SensorProfiles
import club.touchtech.openmemeband.protocol.features.SettingKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A profile is three settings, one after the other, and the link can drop between two of them. What the band had told goes
 * with the link, and then nothing is left that differs from what was asked: that isn't the same as having it all.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class SensorProfileSwitchTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val link = FakeBandLink()
    private val memory = SettingMemory(context, scope, flowOf(BAND))
    private val sync = BandSettingsSync(link, scope, BandSupport(context, scope, flowOf(BAND), flowOf(null)), memory) { null }

    /** The band by the name that the app has for it. */
    @Volatile private var name = BAND
    private val profiles = SensorProfileSwitch(context, scope, sync, memory) { name }

    /** The band's own: every 10 minutes, oxygen all day, stress on. */
    private val has = mutableMapOf(
        SettingKind.HEART_RATE to Fields().bool(1, false).int(2, 10).bool(3, false).int(4, 120).encode(),
        SettingKind.SPO2 to Fields().bool(1, false).int(2, 2).encode(),
        SettingKind.STRESS to Fields().bool(1, true).encode(),
    )

    init {
        link.onSend = { bytes ->
            scope.launch {
                delay(20)
                answer(bytes)
            }
        }
    }

    private fun answer(bytes: ByteArray) {
        val (type, subtype) = FakeBandLink.commandOf(bytes).split("/").map(String::toInt)
        SettingKind.forGet(type, subtype)?.let { kind -> sync.onBand(Incoming.Setting(kind, has.getValue(kind))) }
        SettingKind.forSet(type, subtype)?.let { kind ->
            has[kind] = checkNotNull(Message(bytes).message(10)?.bytes(BODIES.getValue(kind)))
            sync.onBand(Incoming.Ack(type, subtype, status = 0))
        }
    }

    @After
    fun rest() = scope.cancel()

    private fun <T> soon(act: suspend () -> T): T = runBlocking { withTimeout(20_000) { act() } }

    private fun readAll() = soon {
        SensorProfiles.kinds.forEach(sync::refresh)
        sync.values.first { it.keys.containsAll(SensorProfiles.kinds) }
        // What is still unknown is worked out from the values, a moment after them.
        sync.unknown.first { unknown -> SensorProfiles.kinds.none { it in unknown } }
    }

    /** The link drops as soon as the band has confirmed the heart rate, before the next setting goes out. */
    private fun cutAfterTheHeartRate(change: () -> End?): End? {
        val key = BandSupport.setting(SettingKind.HEART_RATE)
        // In place, while the answer is still being written down: whoever waits for it only goes on after this.
        val cut = scope.launch(Dispatchers.Unconfined) {
            memory.records.first { it.lastChange(key)?.outcome == SettingOutcome.WAITING }
            memory.records.first { it.lastChange(key)?.outcome == SettingOutcome.CONFIRMED }
            link.lose()
            sync.onDisconnected()
            memory.onDisconnected()
        }
        return change().also { cut.cancel() }
    }

    private fun minutes() = Message(has.getValue(SettingKind.HEART_RATE)).int(2)

    private fun kept() = SensorProfileStore.read(context, BAND)?.before?.get(SensorField.HEART_RATE_INTERVAL)

    @Test
    fun `a profile cut between two settings is not done`() {
        readAll()
        val end = cutAfterTheHeartRate { soon { profiles.apply(SensorProfile.ENDURANCE)?.await() } }
        assertEquals(End.PARTLY, end)
        assertEquals(30, minutes())
        assertEquals("the stress was never sent", 0, link.count("8/15"))
        assertEquals("what it was before", 10, kept())
    }

    /** Here a mistake is for good: what isn't put back yet is only on the phone. */
    @Test
    fun `going back cut between two settings keeps what is still to be put back`() {
        readAll()
        assertEquals(End.DONE, soon { profiles.apply(SensorProfile.ENDURANCE)?.await() })
        val end = cutAfterTheHeartRate { soon { profiles.restore()?.await() } }
        assertEquals(End.PARTLY, end)
        assertEquals(10, minutes())
        assertEquals("what it was before", 10, kept())
        link.isReady = true
        readAll()
        assertEquals(End.DONE, soon { profiles.restore()?.await() })
        assertEquals(1, Message(has.getValue(SettingKind.STRESS)).int(1))
        assertNull(kept())
    }

    /** Until a band has told its own name, the app goes on with that of the one before. */
    @Test
    fun `a mode doesn't put back on another band what it changed on the one before`() {
        readAll()
        assertEquals(End.DONE, soon { profiles.apply(SensorProfile.ENDURANCE)?.await() })
        val period = LifeModes.Period("p", LifeMode.TRAVEL, 1, 2, sensors = true, band = BAND)
        LifeModeStore.save(context, period)
        sync.onDisconnected()
        has[SettingKind.HEART_RATE] = Fields().bool(1, false).int(2, 5).bool(3, false).int(4, 120).encode()
        val modes = LifeModeSwitch(context, scope, BandAlarms(link, scope), profiles) { name }
        val end = soon {
            val change = modes.putBack(period)
            delay(500)
            name = "AA:BB:CC:DD:EE:02"
            readAll()
            change?.await()
        }
        assertEquals(LifeModeSwitch.Status.NOT_CONFIRMED, end)
        assertEquals("what the other one had", 5, minutes())
        assertEquals("still owed", listOf(period), LifeModeStore.periods(context))
        assertEquals("what it was before", 10, kept())
    }

    private companion object {
        const val BAND = "AA:BB:CC:DD:EE:FF"

        /** Where each setting is in the message that writes it. */
        val BODIES = mapOf(SettingKind.HEART_RATE to 8, SettingKind.SPO2 to 7, SettingKind.STRESS to 10)
    }
}
