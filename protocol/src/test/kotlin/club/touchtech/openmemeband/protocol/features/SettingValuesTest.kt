package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SettingValuesTest {
    @Test
    fun `every setting reads an empty message`() {
        SettingKind.entries.forEach { assertTrue(SettingValues.same(it, ByteArray(0), ByteArray(0)), it.name) }
    }

    @Test
    fun `a left out off is the same as an off`() {
        val sent = StressSettings(allDay = false, relaxReminder = false).applyTo(ByteArray(0))
        assertTrue(sent.isNotEmpty())
        assertTrue(SettingValues.same(SettingKind.STRESS, sent, ByteArray(0)))
    }

    @Test
    fun `field order and unknown fields don't matter`() {
        val a = ProtoWriter().bool(1, true).bool(2, false).toByteArray()
        val b = ProtoWriter().uint(9, 7).bool(2, false).bool(1, true).toByteArray()
        assertTrue(SettingValues.same(SettingKind.VITALITY, a, b))
    }

    @Test
    fun `a change in any part of the heart rate settings counts`() {
        val raw = HeartRateSettings(true, 10, false, 120, false, 40).applyTo(ProtoWriter().uint(10, 2).toByteArray())
        assertFalse(SettingValues.same(SettingKind.HEART_RATE, raw, IrregularRhythmSettings(true).applyTo(raw)))
        assertFalse(SettingValues.same(SettingKind.HEART_RATE, raw, HeartRateSettings.read(raw).copy(intervalMinutes = 30).applyTo(raw)))
    }

    @Test
    fun `the order of the band's sports counts`() {
        fun item(code: Int) = ProtoWriter().uint(1, code).bool(2, true).toByteArray()
        val ab = ProtoWriter().bytes(1, item(1)).bytes(1, item(2)).toByteArray()
        val ba = ProtoWriter().bytes(1, item(2)).bytes(1, item(1)).toByteArray()
        assertFalse(SettingValues.same(SettingKind.WORKOUT_LIST, ab, ba))
    }

    @Test
    fun `broken bytes never match`() {
        val broken = byteArrayOf(8)
        assertFalse(SettingValues.readable(SettingKind.STRESS, broken))
        assertFalse(SettingValues.same(SettingKind.STRESS, broken, broken))
    }
}
