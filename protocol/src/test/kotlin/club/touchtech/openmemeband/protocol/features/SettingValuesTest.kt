package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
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
    fun `light and movement on and off aren't the same, whatever number comes beside them`() {
        fun raw(on: Boolean, number: Int) = ProtoWriter().bool(1, on).uint(2, number).toByteArray()
        val kind = SettingKind.LIGHT_AND_MOVEMENT
        assertFalse(SettingValues.same(kind, raw(true, 7), raw(false, 7)))
        assertTrue(SettingValues.same(kind, raw(true, 7), raw(true, 0)))
    }

    @Test
    fun `the hours of the sleep diary's question count only while it is on, in any order`() {
        fun raw(on: Boolean, vararg hours: Int) = ProtoWriter().bool(1, on).apply { hours.forEach { message(2, ProtoWriter().uint(1, it).uint(2, 0)) } }.toByteArray()
        val kind = SettingKind.SLEEP_DIARY_REMINDER
        assertTrue(SettingValues.same(kind, raw(false, 7), raw(false, 9)), "off, the band takes no hours and tells the ones it had")
        assertTrue(SettingValues.same(kind, raw(false), raw(false, 9)))
        assertTrue(SettingValues.same(kind, raw(true, 7, 22), raw(true, 22, 7)))
        assertFalse(SettingValues.same(kind, raw(true, 7), raw(true, 9)))
        assertFalse(SettingValues.same(kind, raw(true, 7), raw(true, 7, 22)))
        assertFalse(SettingValues.same(kind, raw(true, 7), raw(false, 7)))
    }

    /** It locks as it leaves the wrist and unlocks with the PIN, and nobody has changed a setting. */
    @Test
    fun `a band that is locked now has the same setting as one that isn't`() {
        fun raw(state: Int, locked: Int) = ProtoWriter().uint(1, state).uint(3, locked).toByteArray()
        val kind = SettingKind.OFF_WRIST_LOCK
        assertTrue(SettingValues.same(kind, raw(2, 0), raw(2, 1)))
        assertFalse(SettingValues.same(kind, raw(1, 0), raw(2, 0)))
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
    fun `the limit of an alert that is off doesn't count`() {
        val heart = HeartRateSettings(enabled = true, intervalMinutes = 10, highAlert = false, highThreshold = 120, lowAlert = false, lowThreshold = 40)
        fun sameHeart(a: HeartRateSettings, b: HeartRateSettings) = SettingValues.same(SettingKind.HEART_RATE, a.applyTo(ByteArray(0)), b.applyTo(ByteArray(0)))
        assertTrue(sameHeart(heart, heart.copy(highThreshold = 100)))
        assertTrue(sameHeart(heart, heart.copy(lowThreshold = 50)))
        assertFalse(sameHeart(heart.copy(highAlert = true), heart.copy(highAlert = true, highThreshold = 100)))
        assertFalse(sameHeart(heart.copy(lowAlert = true), heart.copy(lowAlert = true, lowThreshold = 50)))

        fun spo2(on: Boolean, limit: Int) = ProtoWriter().uint(2, 2).message(4, ProtoWriter().bool(1, on).uint(2, limit)).toByteArray()
        assertTrue(SettingValues.same(SettingKind.SPO2, spo2(false, 85), spo2(false, 0)), "a Band 10 says 0 while the alert is off")
        assertFalse(SettingValues.same(SettingKind.SPO2, spo2(true, 85), spo2(true, 80)))
        assertFalse(SettingValues.same(SettingKind.SPO2, spo2(true, 85), spo2(false, 85)))

        fun workout(on: Boolean, limit: Int) = WorkoutHeartRateAlert(on, limit).applyTo(ByteArray(0))
        assertTrue(SettingValues.same(SettingKind.HEART_RATE, workout(false, 170), workout(false, 160)))
        assertFalse(SettingValues.same(SettingKind.HEART_RATE, workout(true, 170), workout(true, 160)))
    }

    @Test
    fun `how often the heart is measured doesn't count while it isn't measured`() {
        val on = HeartRateSettings(enabled = true, intervalMinutes = 10, highAlert = false, highThreshold = 120, lowAlert = false, lowThreshold = 40)
        fun same(a: HeartRateSettings, b: HeartRateSettings) = SettingValues.same(SettingKind.HEART_RATE, a.applyTo(ByteArray(0)), b.applyTo(ByteArray(0)))
        assertTrue(same(on.copy(enabled = false), on.copy(enabled = false, intervalMinutes = 30)))
        assertFalse(same(on, on.copy(intervalMinutes = 30)))
        assertFalse(same(on, on.copy(enabled = false)))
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

    /** The low alert left out, as the band may do with what is off. */
    private val shown = ProtoWriter().uint(2, 10).uint(4, 120).message(8, ProtoWriter().uint(2, 40)).uint(10, 2).toByteArray()

    private fun ByteArray.heart(change: HeartRateSettings.() -> HeartRateSettings) = HeartRateSettings.read(this).change().applyTo(this)

    @Test
    fun `a change goes in on top of what was changed on the wrist`() {
        val now = IrregularRhythmSettings(true).applyTo(shown.heart { copy(intervalMinutes = 30, lowAlert = true) })
        val out = SettingValues.rebase(shown, asked = shown.heart { copy(highAlert = true) }, now)
        assertEquals(HeartRateSettings(true, 30, true, 120, true, 40), HeartRateSettings.read(out))
        assertEquals(IrregularRhythmSettings(true), IrregularRhythmSettings.read(out))
    }

    @Test
    fun `what was changed here and on the wrist is as asked here`() {
        val out = SettingValues.rebase(shown, asked = shown.heart { copy(intervalMinutes = 1) }, now = shown.heart { copy(intervalMinutes = 30) })
        assertEquals(1, HeartRateSettings.read(out).intervalMinutes)
    }

    @Test
    fun `switching off what was on isn't lost`() {
        val on = shown.heart { copy(highAlert = true) }
        val out = SettingValues.rebase(on, asked = on.heart { copy(highAlert = false) }, now = on.heart { copy(intervalMinutes = 30) })
        assertEquals(HeartRateSettings(true, 30, false, 120, false, 40), HeartRateSettings.read(out))
        // Taking a change back may leave the field out.
        assertFalse(HeartRateSettings.read(SettingValues.rebase(on, asked = shown, now = on.heart { copy(intervalMinutes = 30) })).highAlert)
    }

    @Test
    fun `a list that was changed goes out whole`() {
        fun list(vararg codes: Int) = codes.fold(ProtoWriter()) { w, code -> w.bytes(1, ProtoWriter().uint(1, code).bool(2, true).toByteArray()) }.toByteArray()
        assertArrayEquals(list(2, 1, 3), SettingValues.rebase(list(1, 2, 3), asked = list(2, 1, 3), now = list(3, 2, 1)))
        assertArrayEquals(list(3, 2, 1), SettingValues.rebase(list(1, 2, 3), asked = list(1, 2, 3), now = list(3, 2, 1)))
    }

    @Test
    fun `with nothing changed on the wrist it goes out as asked`() {
        val asked = shown.heart { copy(highAlert = true) }
        assertArrayEquals(asked, SettingValues.rebase(shown, asked, now = shown.copyOf()))
    }
}
