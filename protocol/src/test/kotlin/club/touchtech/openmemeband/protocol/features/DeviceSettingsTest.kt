package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.hex
import club.touchtech.openmemeband.protocol.toHex
import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoPatch
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeviceSettingsTest {
    // Heart-rate settings as a band might send them, with fields we don't model (5, 7, 9, 99).
    private val hrRaw = ProtoWriter()
        .bool(1, false)
        .uint(2, 10)
        .bool(3, true)
        .uint(4, 130)
        .message(5, ProtoWriter().bool(1, true))
        .uint(7, 1)
        .message(8, ProtoWriter().bool(1, false).uint(2, 45).uint(3, 77))
        .uint(9, 1)
        .string(99, "keep me")
        .toByteArray()

    @Test
    fun `patching leaves untouched fields byte for byte`() {
        assertContentEquals(hrRaw, ProtoPatch(hrRaw).toByteArray())
        val patched = ProtoMessage.parse(ProtoPatch(hrRaw).uint(2, 30).toByteArray())
        assertEquals(30, patched.int(2))
        assertEquals("keep me", patched.string(99))
        assertEquals(1, patched.int(9))
        assertEquals(1, patched.int(7))
        assertEquals(true, patched.message(5)!!.bool(1))
    }

    @Test
    fun `heart rate read and write keep unknown nested fields`() {
        val hr = HeartRateSettings.read(hrRaw)
        assertEquals(HeartRateSettings(enabled = true, intervalMinutes = 10, highAlert = true, highThreshold = 130, lowAlert = false, lowThreshold = 45), hr)
        val out = ProtoMessage.parse(hr.copy(enabled = false, lowAlert = true).applyTo(hrRaw))
        assertEquals(true, out.bool(1), "field 1 means disabled")
        assertEquals(true, out.message(8)!!.bool(1))
        assertEquals(77, out.message(8)!!.int(3), "unknown field inside the low-alert message survives")
        assertEquals("keep me", out.string(99))
    }

    @Test
    fun `the heart rate alerts stop when it is measured less than every 10 minutes`() {
        val hr = HeartRateSettings(enabled = true, intervalMinutes = 0, highAlert = true, highThreshold = 120, lowAlert = false, lowThreshold = 40)
        assertEquals(listOf(0 to false, 1 to false, 10 to false, 30 to true), HeartRateSettings.INTERVALS.map { it to hr.copy(intervalMinutes = it).alertsStopped })
        assertEquals(true, hr.copy(enabled = false).alertsStopped)
        assertEquals(true, hr.copy(intervalMinutes = 30, highAlert = false, lowAlert = true).alertsStopped)
        assertEquals(false, hr.copy(intervalMinutes = 30, highAlert = false).alertsStopped, "there is none to stop")
    }

    @Test
    fun `only the high heart rate limits a Band 10 keeps are offered`() {
        // Tried on a Band 10, firmware 3.2.7: 105, 115, 125, 135 and 145 are answered and dropped.
        assertEquals(listOf(100, 110, 120, 130, 140, 150), HeartRateSettings.HIGH_THRESHOLDS)
    }

    @Test
    fun `sleep tracking lives in the heart rate settings`() {
        // hrRaw has 5 {1: true} and 9 = 1, no 11.
        val sleep = SleepTrackingSettings.read(hrRaw)
        assertEquals(SleepTrackingSettings(advanced = true, breathingQuality = true, respiratoryRate = null), sleep)
        val out = ProtoMessage.parse(sleep.copy(advanced = false, breathingQuality = false).applyTo(hrRaw))
        assertEquals(false, out.message(5)!!.bool(1))
        assertEquals(2, out.int(9))
        assertNull(out.int(11), "a switch the band doesn't offer isn't created")
        assertEquals(10, out.int(2), "heart-rate fields untouched")
        assertEquals("keep me", out.string(99))
        assertEquals(SleepTrackingSettings(null, null, null), SleepTrackingSettings.read(ByteArray(0)))
    }

    @Test
    fun `irregular rhythm is offered only when the band sends field 10`() {
        assertNull(IrregularRhythmSettings.read(hrRaw))
        assertNull(IrregularRhythmSettings.read(ProtoPatch(hrRaw).uint(10, 0).toByteArray()))
        val off = ProtoPatch(hrRaw).uint(10, 2).toByteArray()
        assertEquals(IrregularRhythmSettings(false), IrregularRhythmSettings.read(off))
        val on = IrregularRhythmSettings(true).applyTo(off)
        assertContentEquals(ProtoPatch(hrRaw).uint(10, 1).toByteArray(), on, "only field 10 changes")
        // The other heart-rate switches write the same message and must keep it.
        assertEquals(IrregularRhythmSettings(true), IrregularRhythmSettings.read(HeartRateSettings.read(on).copy(enabled = false).applyTo(on)))
    }

    @Test
    fun `blood oxygen frequency is offered only when the band sends one`() {
        val raw = ProtoWriter().bool(1, true).uint(2, 2).uint(3, 30).string(99, "keep me").toByteArray()
        assertNull(SpO2Frequency.read(ByteArray(0)))
        assertNull(SpO2Frequency.read(ProtoWriter().uint(3, 0).toByteArray()))
        assertEquals(SpO2Frequency(30), SpO2Frequency.read(raw))
        val out = ProtoMessage.parse(SpO2Frequency(10).applyTo(raw))
        assertEquals(10, out.int(3))
        assertEquals(2, out.int(2))
        assertEquals(true, out.bool(1))
        assertEquals("keep me", out.string(99))
    }

    /** What a Band 10 (firmware 3.2.7) says of blood oxygen: no choice of frequency, and no limit while the low alert is off. */
    private fun spo2OfABand10(mode: Int, alert: Boolean = false, limit: Int = 0) =
        ProtoWriter().bool(1, true).uint(2, mode).uint(3, 0).message(4, ProtoWriter().bool(1, alert).uint(2, limit)).toByteArray()

    @Test
    fun `a band without a choice of frequency only measures blood oxygen all day or never`() {
        assertEquals(listOf(0, 2), SpO2Settings.modes(spo2OfABand10(mode = 0)))
        assertEquals(listOf(0, 2), SpO2Settings.modes(ByteArray(0)))
    }

    @Test
    fun `with a choice of frequency there is also during sleep`() {
        assertEquals(listOf(0, 1, 2), SpO2Settings.modes(ProtoWriter().bool(1, true).uint(2, 0).uint(3, 30).toByteArray()))
        assertEquals(listOf(0, 1, 2), SpO2Settings.modes(ProtoWriter().uint(2, 0).uint(3, 10).toByteArray()))
        assertEquals(listOf(0, 1), SpO2Settings.modes(ProtoWriter().bool(1, false).uint(2, 0).uint(3, 30).toByteArray()), "field 1 false: the band can't do it all day")
    }

    @Test
    fun `the low oxygen alert switched on goes out with a limit the band can use`() {
        val spo2 = SpO2Settings.read(spo2OfABand10(mode = 2))
        assertEquals(SpO2Settings(mode = 2, lowAlert = false, lowThreshold = 90), spo2)
        val out = ProtoMessage.parse(spo2.copy(lowAlert = true).applyTo(spo2OfABand10(mode = 2)))
        assertEquals(true, out.message(4)!!.bool(1))
        assertEquals(90, out.message(4)!!.int(2))
    }

    @Test
    fun `another change to blood oxygen leaves the low alert as the band has it`() {
        val off = spo2OfABand10(mode = 2)
        assertEquals(setOf(2), SettingValues.changed(off, SpO2Settings.read(off).copy(mode = 0).applyTo(off)))
        val on = spo2OfABand10(mode = 2, alert = true, limit = 85)
        assertEquals(setOf(2), SettingValues.changed(on, SpO2Settings.read(on).copy(mode = 0).applyTo(on)))
        // The band can't read the alert without a limit.
        assertEquals(0, ProtoMessage.parse(SpO2Settings(0, false, 90).applyTo(ByteArray(0))).message(4)!!.int(2))
    }

    @Test
    fun `an alert that is on and has no limit is one the band says no to`() {
        assertEquals(true, SpO2Settings.alertWithoutLimit(spo2OfABand10(mode = 2, alert = true, limit = 0)))
        assertEquals(false, SpO2Settings.alertWithoutLimit(spo2OfABand10(mode = 2, alert = true, limit = 80)))
        assertEquals(false, SpO2Settings.alertWithoutLimit(spo2OfABand10(mode = 2, alert = false, limit = 0)))
        assertEquals(false, SpO2Settings.alertWithoutLimit(ByteArray(0)))
    }

    @Test
    fun `the stand-up pause needs both times and lasts at least an hour`() {
        fun time(h: Int, m: Int) = ProtoWriter().uint(1, h).uint(2, m)
        val base = ProtoWriter().bool(1, true).message(2, time(8, 0)).message(3, time(22, 0)).bool(4, false).uint(5, 2).message(6, time(12, 0))
        assertNull(StandingPause.read(base.toByteArray()), "no end time: not offered")
        val raw = base.message(7, time(14, 0)).toByteArray()
        val pause = StandingPause.read(raw)!!
        assertEquals(StandingPause(false, DayTime(12, 0), DayTime(14, 0)), pause)

        val written = pause.copy(enabled = true).withStart(DayTime(13, 30)).applyTo(raw)
        assertEquals(StandingPause(true, DayTime(13, 30), DayTime(14, 30)), StandingPause.read(written))
        assertEquals(StandingSettings.read(raw), StandingSettings.read(written), "the reminder's own times stay")
        assertEquals(2, ProtoMessage.parse(written).int(5))

        assertEquals(StandingPause(false, DayTime(10, 15), DayTime(11, 15)), pause.withEnd(DayTime(11, 15)))
        assertEquals(StandingPause(false, DayTime(22, 59), DayTime(23, 59)), pause.withStart(DayTime(23, 40)))
        assertEquals(StandingPause(false, DayTime(0, 0), DayTime(1, 0)), pause.withEnd(DayTime(0, 10)))
    }

    @Test
    fun `missing fields get sensible defaults and are created on write`() {
        val sleep = SleepModeSettings.read(ByteArray(0))
        assertEquals(SleepModeSettings(false, DayTime(23, 0), DayTime(7, 0)), sleep)
        val out = ProtoMessage.parse(sleep.copy(enabled = true, start = DayTime(22, 30)).applyTo(ByteArray(0)))
        assertEquals(true, out.bool(1))
        assertEquals(22, out.message(2)!!.message(1)!!.int(1))
        assertEquals(30, out.message(2)!!.message(1)!!.int(2))
        assertEquals(7, out.message(2)!!.message(2)!!.int(1))
    }

    /** A Band 10 always tells the last number of both, and drops a whole message that lacks it, without a word. */
    @Test
    fun `a part the band never told of is written whole`() {
        fun part(written: ByteArray) = ProtoMessage.parse(written).message(2)!!
        val sleep = SleepModeSettings.read(ByteArray(0))
        val stress = StressSettings(allDay = true, relaxReminder = true)
        assertEquals(0, part(sleep.applyTo(ByteArray(0))).int(3))
        assertEquals(80, part(stress.applyTo(ByteArray(0))).int(2))
        val told = ProtoWriter().message(2, ProtoWriter().uint(2, 70).uint(3, 5)).toByteArray()
        assertEquals(5, part(sleep.applyTo(told)).int(3))
        assertEquals(70, part(stress.applyTo(told)).int(2))
    }

    @Test
    fun `requests, writes and replies`() {
        val get = ProtoMessage.parse(DeviceSettings.request(SettingKind.SPO2))
        assertEquals(8, get.int(1))
        assertEquals(8, get.int(2))

        val raw = SpO2Settings(2, true, 85).applyTo(ByteArray(0))
        val set = ProtoMessage.parse(DeviceSettings.write(SettingKind.SPO2, raw))
        assertEquals(9, set.int(2))
        assertContentEquals(raw, set.message(10)!!.bytes(7))

        val reply = ProtoWriter().uint(1, 8).uint(2, 8).message(10, ProtoWriter().bytes(7, raw)).toByteArray()
        val parsed = Incoming.parse(8, 8, reply) as Incoming.Setting
        assertEquals(SettingKind.SPO2, parsed.kind)
        assertEquals(SpO2Settings(2, true, 85), SpO2Settings.read(parsed.raw))

        // A get the band doesn't support comes back as a status-only ack.
        assertEquals(Incoming.Ack(8, 14, 1), Incoming.parse(8, 14, ProtoWriter().uint(1, 8).uint(2, 14).uint(100, 1).toByteArray()))
        assertNull(Incoming.parse(8, 14, ProtoWriter().uint(1, 8).uint(2, 14).toByteArray()))
    }

    @Test
    fun `write answers seen from a Band 10 are acks`() {
        // Both were logged after SpO2 writes. An empty field 10 is a yes.
        val empty = ProtoWriter().uint(1, 8).uint(2, 9).bytes(10, ByteArray(0)).toByteArray()
        assertEquals(Incoming.Ack(8, 9, 0), Incoming.parse(8, 9, empty))
        // 10 { 3: "" } is a no: the band's program answers it to a limit it doesn't have.
        fun notTaken(subtype: Int) = ProtoWriter().uint(1, 8).uint(2, subtype).message(10, ProtoWriter().bytes(3, ByteArray(0))).toByteArray()
        assertEquals(Incoming.Ack(8, 9, 3), Incoming.parse(8, 9, notTaken(9)))
        assertEquals(Incoming.Ack(8, 11, 3), Incoming.parse(8, 11, notTaken(11)))
        // 7/12 { 9 { 11: 0 } } after writing quick replies.
        val canned = ProtoWriter().uint(1, 7).uint(2, 12).message(9, ProtoWriter().uint(11, 0)).toByteArray()
        assertEquals(Incoming.Ack(7, 12, 0), Incoming.parse(7, 12, canned))
    }

    @Test
    fun `quick replies that the band didn't store are turned down`() {
        // Read in the band's program, not seen from a band: it says no in the same field as the yes, and never with a status.
        fun answer(code: Int) = ProtoWriter().uint(1, 7).uint(2, 12).message(9, ProtoWriter().uint(11, code)).toByteArray()
        assertEquals(Incoming.Ack(7, 12, 3), Incoming.parse(7, 12, answer(2)))
        // 1: it stored some of them. Which ones, its list tells.
        assertEquals(Incoming.Ack(7, 12, 0), Incoming.parse(7, 12, answer(1)))
    }

    @Test
    fun `an order of apps that the band can't use is turned down`() {
        // Read in the band's program, not seen from a band: field 3 comes in place of the list.
        fun answer(field: Int) = ProtoWriter().uint(1, 2).uint(2, 30).message(4, ProtoWriter().bytes(field, ByteArray(0))).toByteArray()
        assertEquals(Incoming.Ack(2, 30, 3), Incoming.parse(2, 30, answer(3)))
        assertEquals(Incoming.Ack(2, 30, 0), Incoming.parse(2, 30, answer(10)))
    }

    @Test
    fun `raise to wake and language`() {
        val raw = RaiseToWakeSettings(1, DayTime(7, 0), DayTime(23, 30)).applyTo(ByteArray(0))
        val set = ProtoMessage.parse(DeviceSettings.write(SettingKind.RAISE_TO_WAKE, raw))
        assertEquals(2, set.int(1))
        assertEquals(25, set.int(2))
        assertEquals(1, set.message(4)!!.message(7)!!.int(1))
        val lang = ProtoMessage.parse(DeviceSettings.language("en_gb"))
        assertEquals(6, lang.int(2))
        assertEquals("en_gb", lang.message(4)!!.message(20)!!.string(1))
    }

    @Test
    fun `user info carries profile and goals`() {
        val profile = UserProfile(175, 70.5f, java.time.LocalDate.of(2000, 3, 9), 1, goalSteps = 10_000, maxHeartRateOverride = 190)
        val cmd = ProtoMessage.parse(DeviceSettings.userInfo(profile))
        assertEquals(8, cmd.int(1))
        assertEquals(0, cmd.int(2))
        val info = cmd.message(10)!!.message(1)!!
        assertEquals(175, info.int(1))
        assertEquals(20000309, info.int(3))
        assertEquals(1, info.int(4))
        assertEquals(190, info.int(5))
        assertEquals(10_000, info.int(7))
        assertEquals(12, info.int(9))
        assertEquals(30, info.int(11))
    }

    /** A Band 10 keeps each of them in one byte or two. It drops the whole message, without a word, when one of them doesn't fit. */
    @Test
    fun `a goal too large for the band doesn't cost it the rest of the profile`() {
        val profile = UserProfile(
            heightCm = 70_000, weightKg = 70.5f, birthday = java.time.LocalDate.of(2000, 3, 9), sex = 1,
            goalSteps = 100_000, goalCalories = 70_000, goalStandingHours = 300, goalMovingMinutes = 70_000, maxHeartRateOverride = 70_000,
        )
        val info = ProtoMessage.parse(DeviceSettings.userInfo(profile)).message(10)!!.message(1)!!
        for (field in listOf(1, 5, 6, 7, 11)) assertEquals(65_535, info.int(field), "field $field")
        assertEquals(255, info.int(9))
        assertEquals(20000309, info.int(3))
    }

    @Test
    fun `off-wrist lock drops the pin and writes only the state`() {
        val reply = ProtoWriter().uint(1, 2).uint(2, 9)
            .message(4, ProtoWriter().message(19, ProtoWriter().uint(1, 2).string(2, "123456").uint(3, 0)))
            .toByteArray()
        val setting = Incoming.parse(2, 9, reply) as Incoming.Setting
        assertEquals(SettingKind.OFF_WRIST_LOCK, setting.kind)
        val stored = ProtoMessage.parse(setting.raw)
        assertNull(stored.bytes(2), "the PIN is never kept")
        val lock = OffWristLock.read(setting.raw)
        assertEquals(true, lock.enabled)
        assertContentEquals(ProtoWriter().uint(1, 1).toByteArray(), lock.withEnabled(false))
        assertContentEquals(ProtoWriter().uint(1, 3).toByteArray(), OffWristLock(3).withEnabled(true))
        // Writes are acked with a status-only or empty echo.
        assertEquals(Incoming.Ack(2, 21, 0), Incoming.parse(2, 21, ProtoWriter().uint(1, 2).uint(2, 21).toByteArray()))
    }

    @Test
    fun `workout heart-rate alert is Health 8 field 6`() {
        assertNull(WorkoutHeartRateAlert.read(hrRaw), "no field 6: the band doesn't offer it")

        val withWorkout = ProtoPatch(hrRaw).message(6) { bool(1, false).uint(2, 170).uint(3, 9) }.toByteArray()
        val alert = WorkoutHeartRateAlert.read(withWorkout)
        assertEquals(WorkoutHeartRateAlert(enabled = false, threshold = 170), alert)

        val out = ProtoMessage.parse(alert!!.copy(enabled = true, threshold = 185).applyTo(withWorkout))
        assertEquals(true, out.message(6)!!.bool(1))
        assertEquals(185, out.message(6)!!.int(2))
        assertEquals(9, out.message(6)!!.int(3), "unknown field inside the workout alert survives")
        assertEquals(true, out.bool(3), "resting high alert untouched")
        assertEquals(130, out.int(4))
        assertEquals(45, out.message(8)!!.int(2), "low alert untouched")
        assertEquals("keep me", out.string(99))

        // An empty field 6 still means "offered"; the threshold falls back to the lowest choice.
        val empty = ProtoPatch(hrRaw).bytes(6, ByteArray(0)).toByteArray()
        assertEquals(WorkoutHeartRateAlert(false, 160), WorkoutHeartRateAlert.read(empty))
    }

    @Test
    fun `night mode is System 23 read with 2-10 and written with 2-11`() {
        val get = ProtoMessage.parse(DeviceSettings.request(SettingKind.NIGHT_MODE))
        assertEquals(2, get.int(1))
        assertEquals(10, get.int(2))

        // A reply as the documented layout describes it: 1 mode, 2 start, 3 end, plus a field we don't know.
        val body = ProtoWriter()
            .uint(1, 3)
            .message(2, ProtoWriter().uint(1, 21).uint(2, 15))
            .message(3, ProtoWriter().uint(1, 6).uint(2, 45))
            .uint(7, 5)
            .toByteArray()
        val reply = ProtoWriter().uint(1, 2).uint(2, 10).message(4, ProtoWriter().bytes(23, body)).toByteArray()
        val setting = Incoming.parse(2, 10, reply) as Incoming.Setting
        assertEquals(SettingKind.NIGHT_MODE, setting.kind)
        val night = NightModeSettings.read(setting.raw)
        assertEquals(NightModeSettings(NightModeSettings.SCHEDULED, DayTime(21, 15), DayTime(6, 45)), night)

        val raw = night.copy(mode = NightModeSettings.OFF).applyTo(setting.raw)
        val set = ProtoMessage.parse(DeviceSettings.write(SettingKind.NIGHT_MODE, raw))
        assertEquals(2, set.int(1))
        assertEquals(11, set.int(2))
        val written = set.message(4)!!.message(23)!!
        assertEquals(1, written.int(1))
        assertEquals(21, written.message(2)!!.int(1))
        assertEquals(5, written.int(7), "unknown field survives")
        assertEquals(Incoming.Ack(2, 11, 0), Incoming.parse(2, 11, ProtoWriter().uint(1, 2).uint(2, 11).toByteArray()))
        // A band without night mode refuses the read.
        assertEquals(Incoming.Ack(2, 10, 1), Incoming.parse(2, 10, ProtoWriter().uint(1, 2).uint(2, 10).uint(100, 1).toByteArray()))
    }

    @Test
    fun `night mode defaults when the band sends no times`() {
        assertEquals(NightModeSettings(NightModeSettings.OFF, DayTime(22, 0), DayTime(7, 0)), NightModeSettings.read(ByteArray(0)))
        val sunset = ProtoWriter().uint(1, 2).toByteArray()
        assertEquals(NightModeSettings(NightModeSettings.SUNSET, DayTime(19, 30), DayTime(6, 30)), NightModeSettings.read(sunset))
    }

    @Test
    fun `erase and unpair is 2-0 with System 1 = 1`() {
        val cmd = ProtoMessage.parse(DeviceSettings.eraseAndUnpair())
        assertEquals(2, cmd.int(1))
        assertEquals(0, cmd.int(2))
        assertEquals(1, cmd.message(4)!!.int(1))
        assertEquals(setOf(1), cmd.message(4)!!.fieldNumbers, "nothing else in the System message")
    }

    @Test
    fun `goal alert`() {
        val raw = ProtoWriter().bool(1, false).uint(2, 1).toByteArray()
        assertEquals(GoalAlertSettings(false), GoalAlertSettings.read(raw))
        val out = ProtoMessage.parse(GoalAlertSettings(true).applyTo(raw))
        assertEquals(true, out.bool(1))
        assertEquals(1, out.int(2))
    }

    @Test
    fun `vitality alerts keep fields we don't model`() {
        val raw = ProtoWriter().bool(1, true).bool(2, false).uint(9, 5).toByteArray()
        assertEquals(VitalitySettings(sevenDay = true, daily = false), VitalitySettings.read(raw))
        val set = ProtoMessage.parse(DeviceSettings.write(SettingKind.VITALITY, VitalitySettings(false, true).applyTo(raw)))
        assertEquals(8, set.int(1))
        assertEquals(36, set.int(2))
        val body = set.message(10)!!.message(14)!!
        assertEquals(false, body.bool(1))
        assertEquals(true, body.bool(2))
        assertEquals(5, body.int(9))
    }

    private fun goals(current: List<Int>, supported: List<Int>): ByteArray {
        val w = ProtoWriter()
        current.forEach { w.message(1, ProtoWriter().uint(1, it).uint(7, it * 10)) }
        supported.forEach { w.message(2, ProtoWriter().uint(1, it)) }
        return w.toByteArray()
    }

    @Test
    fun `choosing a goal changes only its own place`() {
        val raw = goals(listOf(2, 3, 1), listOf(1, 2, 3, 4))
        val shown = GoalsShown.read(raw)
        assertEquals(GoalsShown.MOVING, shown.chosen)
        assertEquals(true, shown.canChoose)
        val out = shown.choose(GoalsShown.STANDING, raw)
        assertEquals(GoalsShown(listOf(2, 4, 1), listOf(1, 2, 3, 4)), GoalsShown.read(out))
        assertEquals(listOf(20, 30, 10), ProtoMessage.parse(out).messages(1).map { it.int(7) }, "unknown fields survive")
        assertContentEquals(raw, shown.choose(1, raw), "steps can't take that place")
        val set = ProtoMessage.parse(DeviceSettings.write(SettingKind.GOALS_SHOWN, out))
        assertEquals(43, set.int(2))
        assertContentEquals(out, set.message(10)!!.bytes(38))
    }

    @Test
    fun `no goal choice when the band doesn't offer one`() {
        for (raw in listOf(
            goals(listOf(1, 2), listOf(1, 2, 3, 4)),
            goals(listOf(1, 3, 4), listOf(1, 2, 3, 4)),
            goals(listOf(1, 2, 3), listOf(1, 2, 3)),
            ByteArray(0),
        )) {
            val shown = GoalsShown.read(raw)
            assertEquals(false, shown.canChoose)
            assertContentEquals(raw, shown.choose(GoalsShown.STANDING, raw))
        }
    }

    @Test
    fun `screen on for notifications is a bare bool`() {
        val kind = SettingKind.SCREEN_ON_NOTIFICATIONS
        val get = ProtoMessage.parse(DeviceSettings.request(kind))
        assertEquals(7, get.int(1))
        assertEquals(6, get.int(2))
        assertEquals(0, get.bytes(9)!!.size)

        fun reply(body: ProtoWriter) = ProtoWriter().uint(1, 7).uint(2, 6).message(9, body).toByteArray()
        val on = Incoming.parse(7, 6, reply(ProtoWriter().bool(7, true))) as Incoming.Setting
        assertEquals(kind, on.kind)
        assertEquals(true, ScreenOnSettings.read(on.raw).enabled)
        val off = Incoming.parse(7, 6, reply(ProtoWriter())) as Incoming.Setting
        assertEquals(false, ScreenOnSettings.read(off.raw).enabled)

        val set = ProtoMessage.parse(DeviceSettings.write(kind, ScreenOnSettings(false).applyTo(on.raw)))
        assertEquals(7, set.int(2))
        assertEquals(0, set.message(9)!!.int(7))
        assertEquals(Incoming.Ack(7, 6, 1), Incoming.parse(7, 6, ProtoWriter().uint(1, 7).uint(2, 6).uint(100, 1).toByteArray()))
    }

    @Test
    fun `the band tells its study of the night by type, and only the one for apnea counts`() {
        val kind = SettingKind.NIGHT_RECORDING
        val get = ProtoMessage.parse(DeviceSettings.request(kind))
        assertEquals(listOf(8, 78), listOf(get.int(1), get.int(2)))
        assertEquals(setOf(1, 2), get.fieldNumbers, "asked with nothing else")

        fun reply(study: ProtoWriter) = ProtoWriter().uint(1, 8).uint(2, 78)
            .message(10, ProtoWriter().message(62, ProtoWriter().message(1, study))).toByteArray()
        fun told(command: ByteArray): Boolean {
            val setting = Incoming.parse(8, 78, command) as Incoming.Setting
            assertEquals(kind, setting.kind)
            return NightRecordingSettings.read(setting.raw).enabled
        }
        assertEquals(true, told(reply(ProtoWriter().uint(1, 8).bool(2, true))))
        assertEquals(false, told(reply(ProtoWriter().uint(1, 8).bool(2, false))))
        assertEquals(false, told(reply(ProtoWriter().uint(1, 0).bool(2, false))), "nobody ever set one")
        assertEquals(false, told(reply(ProtoWriter().uint(1, 5).bool(2, true))), "another study")
        assertEquals(false, told(ProtoWriter().uint(1, 8).uint(2, 78).message(10, ProtoWriter().message(62, ProtoWriter())).toByteArray()))
        assertNull(Incoming.parse(8, 78, ProtoWriter().uint(1, 8).uint(2, 78).toByteArray()))
        assertEquals(Incoming.Ack(8, 78, 1), Incoming.parse(8, 78, ProtoWriter().uint(1, 8).uint(2, 78).uint(100, 1).toByteArray()))
    }

    @Test
    fun `the band takes the study of the night only with its number, type, state and time`() {
        fun sent(on: Boolean): ProtoMessage {
            val command = ProtoMessage.parse(DeviceSettings.write(SettingKind.NIGHT_RECORDING, NightRecordingSettings(on).applyTo(ByteArray(0))))
            assertEquals(listOf(8, 76), listOf(command.int(1), command.int(2)))
            return command.message(10)!!.message(60)!!
        }
        val before = System.currentTimeMillis() / 1000
        val on = sent(true)
        assertEquals(setOf(1, 2, 3, 4), on.fieldNumbers)
        assertEquals(listOf(1, 8, 1), listOf(on.int(1), on.int(2), on.int(3)))
        assertTrue(on.uint(4)!! in before..System.currentTimeMillis() / 1000, "Unix seconds")
        val off = sent(false)
        assertEquals(setOf(1, 2, 3, 4), off.fieldNumbers, "an off that is left out would be refused")
        assertEquals(0, off.int(3))
        assertEquals(Incoming.Ack(8, 76, 3), Incoming.parse(8, 76, ProtoWriter().uint(1, 8).uint(2, 76).uint(100, 3).toByteArray()))
    }

    @Test
    fun `light and movement are switched on with the number beside them as the band sent it`() {
        val kind = SettingKind.LIGHT_AND_MOVEMENT
        assertEquals("0808103d", DeviceSettings.request(kind).toHex())
        // Read in the band's program, not seen from a band.
        val told = Incoming.parse(8, 61, hex("08 08 10 3d 52 07 d2 03 04 08 00 10 07")) as Incoming.Setting
        assertEquals(kind, told.kind)
        assertEquals(LightMovementSettings(false), LightMovementSettings.read(told.raw))

        val on = LightMovementSettings(true).applyTo(told.raw)
        assertEquals("0808103e5207d2030408011007", DeviceSettings.write(kind, on).toHex())
        assertEquals("0808103e5207d2030408001007", DeviceSettings.write(kind, LightMovementSettings(false).applyTo(on)).toHex())
        assertEquals(Incoming.Ack(8, 62, 0), Incoming.parse(8, 62, hex("08 08 10 3e a0 06 00")))
        assertEquals(Incoming.Ack(8, 62, 3), Incoming.parse(8, 62, hex("08 08 10 3e a0 06 03")), "it couldn't keep it")
    }

    @Test
    fun `light and movement never go out without both fields, which the band needs`() {
        assertEquals("08011000", LightMovementSettings(true).applyTo(ByteArray(0)).toHex())
        assertEquals("08001000", LightMovementSettings(false).applyTo(ByteArray(0)).toHex())
    }

    @Test
    fun `the question about the sleep diary goes with all its hours`() {
        val kind = SettingKind.SLEEP_DIARY_REMINDER
        assertEquals("0808103f", DeviceSettings.request(kind).toHex())
        // Read in the band's program, not seen from a band.
        val told = Incoming.parse(8, 63, hex("08 08 10 3f 52 11 da 03 0e 08 01 12 04 08 16 10 00 12 04 08 07 10 1e")) as Incoming.Setting
        assertEquals(kind, told.kind)
        assertEquals(SleepDiaryReminder(true, listOf(DayTime(7, 30), DayTime(22, 0))), SleepDiaryReminder.read(told.raw), "in the order of the day")
        assertEquals(listOf(DayTime(7, 5), DayTime(7, 30)), SleepDiaryReminder.read(hex("08 01 12 04 08 07 10 1e 12 04 08 07 10 05")).times)
        assertEquals(listOf(DayTime(0, 30), DayTime(7, 0)), SleepDiaryReminder.read(hex("08 01 12 02 08 07 12 02 10 1e")).times, "a zero left out")

        val changed = SleepDiaryReminder(true, listOf(DayTime(9, 5), DayTime(0, 0), DayTime(9, 5))).applyTo(told.raw)
        assertEquals("080810455211da030e0801120408001000120408091005", DeviceSettings.write(kind, changed).toHex(), "each hour once")
        assertEquals(Incoming.Ack(8, 69, 0), Incoming.parse(8, 69, hex("08 08 10 45 a0 06 00")))
        assertEquals(Incoming.Ack(8, 69, 3), Incoming.parse(8, 69, hex("08 08 10 45 a0 06 03")), "it couldn't keep it")
    }

    @Test
    fun `switched off, the question about the sleep diary keeps the hours that the band has`() {
        val told = hex("08 01 12 04 08 07 10 1e 12 04 08 16 10 00")
        // The band takes new hours only together with an "on": others here would seem to be taken.
        assertEquals("080012040807101e120408161000", SleepDiaryReminder(false, listOf(DayTime(12, 0))).applyTo(told).toHex())
        assertEquals(SleepDiaryReminder(false, emptyList()), SleepDiaryReminder.read(ByteArray(0)))
        assertEquals("0800", SleepDiaryReminder(false, emptyList()).applyTo(ByteArray(0)).toHex())
    }

    @Test
    fun `the question about the sleep diary is never on without an hour, nor with more than the band has room for`() {
        // With none it would go on asking at the hours it had. With more than twelve it would count hours it doesn't have.
        assertEquals("0800", SleepDiaryReminder(true, emptyList()).applyTo(ByteArray(0)).toHex())
        val many = SleepDiaryReminder(true, (0..15).map { DayTime(it, 0) })
        assertEquals(12, ProtoMessage.parse(many.applyTo(ByteArray(0))).messages(2).size)
        assertEquals((0..11).map { DayTime(it, 0) }, SleepDiaryReminder.read(many.applyTo(ByteArray(0))).times)
    }

    @Test
    fun `the first hour is half an hour after one mostly gets up, in fives, and eight when that isn't known`() {
        assertEquals(DayTime(8, 0), SleepDiaryReminder.firstTime(null))
        assertEquals(DayTime(7, 30), SleepDiaryReminder.firstTime(7 * 60))
        assertEquals(DayTime(7, 15), SleepDiaryReminder.firstTime(6 * 60 + 47), "the nearest five minutes")
        assertEquals(DayTime(7, 20), SleepDiaryReminder.firstTime(6 * 60 + 48))
        assertEquals(DayTime(0, 0), SleepDiaryReminder.firstTime(23 * 60 + 28), "over midnight")
        assertEquals(DayTime(0, 15), SleepDiaryReminder.firstTime(23 * 60 + 45))
    }

    @Test
    fun `an hour of the question about the sleep diary is added, moved or taken away, and the last one stays`() {
        val two = SleepDiaryReminder(true, listOf(DayTime(7, 30), DayTime(21, 0)))
        fun hours(out: DayTime?, into: DayTime?) = two.replacing(out, into).times.joinToString()
        assertEquals("07:30, 12:15, 21:00", hours(null, DayTime(12, 15)))
        assertEquals("21:00, 22:10", hours(DayTime(7, 30), DayTime(22, 10)), "in the order of the day")
        assertEquals("07:30", hours(DayTime(21, 0), null))
        assertEquals("21:00", hours(DayTime(7, 30), DayTime(21, 0)), "two at the same hour are one")
        assertEquals("07:30, 21:00", hours(null, DayTime(7, 30)))
        assertEquals("07:30, 21:00", hours(DayTime(5, 0), null), "it was taken away before")
        assertTrue(two.replacing(null, DayTime(12, 15)).enabled)
        assertFalse(two.copy(enabled = false).replacing(null, DayTime(12, 15)).enabled)
        val one = SleepDiaryReminder(true, listOf(DayTime(7, 30)))
        assertEquals(one, one.replacing(DayTime(7, 30), null), "the switch is what stops it")
    }

    @Test
    fun `the band has no room for a thirteenth hour`() {
        val full = SleepDiaryReminder(true, (6..17).map { DayTime(it, 0) })
        assertEquals(full, full.replacing(null, DayTime(5, 0)), "it would push out the last one")
        assertEquals(DayTime(5, 0), full.replacing(DayTime(17, 0), DayTime(5, 0)).times.first())
        // Another app may have put more there than it holds: they can be taken away one by one.
        val over = full.copy(times = full.times + DayTime(20, 0) + DayTime(21, 0))
        assertEquals(full.times + DayTime(21, 0), over.replacing(DayTime(20, 0), null).times)
    }

    @Test
    fun `device state reply and changes`() {
        assertEquals(78, ProtoMessage.parse(DeviceState.request()).int(2))
        val full = ProtoWriter().bool(1, false).uint(2, 80).bool(3, true).bool(4, false)
        val reply = ProtoWriter().uint(1, 2).uint(2, 78).message(4, ProtoWriter().message(48, full)).toByteArray()
        val first = (Incoming.parse(2, 78, reply) as Incoming.BandState).state
        assertEquals(DeviceState(charging = false, worn = true, asleep = false), first)

        // 1 yes, 2 no; what a change leaves out stays as it was.
        val change = ProtoWriter().uint(1, 2).uint(2, 79).message(4, ProtoWriter().message(49, ProtoWriter().uint(2, 2).uint(3, 0))).toByteArray()
        val next = (Incoming.parse(2, 79, change) as Incoming.BandState).state
        assertEquals(DeviceState(null, false, null), next)
        assertEquals(DeviceState(charging = false, worn = false, asleep = false), first.with(next))
    }
}
