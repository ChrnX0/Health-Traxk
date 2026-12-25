package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SensorProfilesTest {
    private val heart = ProtoWriter().bool(1, false).uint(2, 10).bool(3, true).uint(4, 130)
        .message(5, ProtoWriter().bool(1, false)).uint(9, 2).uint(99, 7).toByteArray()
    private val spo2 = ProtoWriter().uint(2, 0).message(4, ProtoWriter().bool(1, true).uint(2, 85)).toByteArray()
    private val stress = ProtoWriter().bool(1, false).toByteArray()
    private val band = mapOf(SettingKind.HEART_RATE to heart, SettingKind.SPO2 to spo2, SettingKind.STRESS to stress)

    @Test
    fun `a profile changes only the fields the band sent`() {
        val changes = SensorProfiles.changes(SensorProfile.SLEEP.targets, band)
        assertEquals(listOf(SensorField.SLEEP_ADVANCED, SensorField.SLEEP_BREATHING, SensorField.SPO2_MODE), changes.map { it.field })
        val written = SensorProfiles.writes(changes, band)
        assertEquals(setOf(SettingKind.HEART_RATE, SettingKind.SPO2), written.keys)
        val hr = written.getValue(SettingKind.HEART_RATE)
        assertEquals(SleepTrackingSettings(true, true, null), SleepTrackingSettings.read(hr))
        // Alerts and unknown fields stay.
        assertEquals(130, HeartRateSettings.read(hr).highThreshold)
        assertTrue(HeartRateSettings.read(hr).highAlert)
        assertEquals(7, ProtoMessage.parse(hr).int(99))
        assertNull(ProtoMessage.parse(hr).message(8))
        assertEquals(SpO2Settings(2, true, 85), SpO2Settings.read(written.getValue(SettingKind.SPO2)))
    }

    @Test
    fun `during sleep is all day on a band that doesn't know it`() {
        fun sleep(spo2: ByteArray) = SensorProfiles.changes(SensorProfile.SLEEP.targets, mapOf(SettingKind.SPO2 to spo2))
        assertEquals(listOf(SensorProfiles.Change(SensorField.SPO2_MODE, from = 0, to = 2)), sleep(spo2))
        assertTrue(sleep(ProtoWriter().uint(2, 2).toByteArray()).isEmpty(), "already all day: nothing to change")
        // A band with a choice of frequency has the three.
        assertEquals(listOf(SensorProfiles.Change(SensorField.SPO2_MODE, from = 2, to = 1)), sleep(ProtoWriter().bool(1, true).uint(2, 2).uint(3, 30).toByteArray()))
    }

    @Test
    fun `all day is during sleep on a band that can't do it all day`() {
        val onlyAsleep = mapOf(SettingKind.SPO2 to ProtoWriter().bool(1, false).uint(2, 0).uint(3, 30).toByteArray())
        val change = SensorProfiles.changes(mapOf(SensorField.SPO2_MODE to 2), onlyAsleep)
        assertEquals(listOf(SensorProfiles.Change(SensorField.SPO2_MODE, from = 0, to = 1)), change)
    }

    @Test
    fun `going back restores the exact values`() {
        for (profile in SensorProfile.entries) {
            val before = SensorProfiles.snapshot(band)
            val after = band + SensorProfiles.writes(SensorProfiles.changes(profile.targets, band), band)
            assertTrue(SensorProfiles.changes(profile.targets, after).isEmpty(), "$profile")
            val back = after + SensorProfiles.writes(SensorProfiles.changes(before, after), after)
            back.forEach { (kind, raw) -> assertContentEquals(band[kind], raw, "$profile $kind") }
        }
    }

    /** "Autonomia" switches the stress off, and "Sono" has no value for it. */
    @Test
    fun `the next profile puts back what only the one before it changed`() {
        val mine = band + (SettingKind.STRESS to ProtoWriter().bool(1, true).toByteArray())
        val before = SensorProfiles.snapshot(mine)
        val saving = mine + SensorProfiles.writes(SensorProfiles.changes(SensorProfile.ENDURANCE.targets, mine), mine)
        assertEquals(0, SensorField.STRESS.read(saving.getValue(SettingKind.STRESS)))
        val next = SensorProfiles.changes(SensorProfiles.wanted(SensorProfile.SLEEP, before), saving)
        assertTrue(SensorProfiles.Change(SensorField.STRESS, from = 0, to = 1) in next, "$next")
        assertTrue(SensorProfiles.Change(SensorField.HEART_RATE_INTERVAL, from = 30, to = 10) in next, "$next")
        assertEquals(1, SensorProfiles.wanted(SensorProfile.TRAINING, before)[SensorField.HEART_RATE_INTERVAL], "its own value wins")
        assertEquals(SensorProfile.SLEEP.targets, SensorProfiles.wanted(SensorProfile.SLEEP, emptyMap()))
    }

    @Test
    fun `heart rate switched off is turned on and back off`() {
        val off = mapOf(SettingKind.HEART_RATE to ProtoWriter().bool(1, true).uint(2, 0).toByteArray())
        val before = SensorProfiles.snapshot(off)
        assertEquals(SensorField.OFF, before[SensorField.HEART_RATE_INTERVAL])
        val on = SensorProfiles.writes(SensorProfiles.changes(SensorProfile.TRAINING.targets, off), off)
        assertEquals(1, SensorField.HEART_RATE_INTERVAL.read(on.getValue(SettingKind.HEART_RATE)))
        val back = SensorProfiles.writes(SensorProfiles.changes(before, on), on)
        assertEquals(false, HeartRateSettings.read(back.getValue(SettingKind.HEART_RATE)).enabled)
    }

    @Test
    fun `saved values aren't put back until the band reports every one`() {
        val before = SensorProfiles.snapshot(band)
        assertEquals(before.keys, SensorProfiles.unread(before, emptyMap()))
        assertEquals(setOf(SensorField.STRESS), SensorProfiles.unread(before, band - SettingKind.STRESS))
        assertEquals(emptySet(), SensorProfiles.unread(before, band))
    }

    @Test
    fun `nothing read, nothing to write`() {
        assertTrue(SensorProfiles.changes(SensorProfile.ENDURANCE.targets, emptyMap()).isEmpty())
    }
}
