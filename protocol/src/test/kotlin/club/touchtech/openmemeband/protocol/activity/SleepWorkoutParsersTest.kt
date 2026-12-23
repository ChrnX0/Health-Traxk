package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SleepWorkoutParsersTest {
    private fun hex(s: String) = s.split(Regex("\\s+")).filter { it.isNotEmpty() }.map { it.toInt(16).toByte() }.toByteArray()

    private val night = hex(
        """
        38 C5 00 6B 04 02 0C 00 FF FF 52 50 55 01 02 B3
        01 38 C5 00 6B 58 2C 01 6B 4B 14 01 5F 00 0E 01
        46 00 05 00 52 38 C5 00 6B 03 40 CC 00 6B 02 F8
        D7 00 6B 03 B0 E3 00 6B 04 B8 EA 00 6B 03 20 FB
        00 6B 02 AC 05 01 6B 05 D8 06 01 6B 03 40 17 01
        6B 04 A0 20 01 6B 03 58 2C 01 6B 05 D2 37 BA D4
        """,
    )

    private val cycling = hex(
        """
        78 48 01 6B 04 06 DD 00 F7 FF FF 5F FB 90 80 06
        00 78 48 01 6B 05 57 01 6B 8D 0E 00 00 10 0E 00
        00 B6 4E 00 00 62 02 08 02 5F 00 00 00 A4 01 00
        00 33 33 A1 41 CD CC 18 42 8A AB 5C 00 80 38 43
        00 00 33 43 33 33 51 42 9A 99 C1 42 00 00 F8 41
        66 66 46 40 03 9A 99 99 3F 01 00 00 00 1C 00 00
        78 00 00 00 84 03 00 00 DC 05 00 00 20 03 00 00
        95 01 00 00 10 0E 00 00 F4 01 20 4E 00 00 00 00
        00 00 00 60 00 02 00 00 00 00 00 00 00 00 00 00
        00 00 00 00 06 00 00 00 00 00 E1 51 F0 EA
        """,
    )

    /** [file] with four bytes at [at] holding [value], and its checksum right again. */
    private fun damaged(file: ByteArray, at: Int, value: Long): ActivityFile {
        val body = file.copyOf(file.size - 4)
        repeat(4) { body[at + it] = (value shr (8 * it)).toByte() }
        val crc = java.util.zip.CRC32().apply { update(body) }.value
        return ActivityFile.parse(body + ByteArray(4) { (crc shr (8 * it)).toByte() })
    }

    @Test
    fun `a night of days, or days away from its own file, is left out`() {
        val start = 1795212600L
        fun nights(at: Int, value: Long) = SleepParsers.parse(damaged(night, at, value))!!
        assertEquals(1, nights(17, start).value.size)
        nights(21, start + 86_401).let { assertEquals(emptyList(), it.value); assertEquals("1 sleeps with impossible times left out", it.notes.last()) }
        assertEquals(emptyList(), nights(17, start - 4 * 86_400).value)
    }

    @Test
    fun `a workout keeps its file's time when the ones inside are impossible`() {
        val good = WorkoutParsers.summary(ActivityFile.parse(cycling))!!.value
        val at = 17
        assertEquals(good.start, WorkoutParsers.summary(damaged(cycling, at, good.start + 9_000_000))!!.value.start)
        val long = WorkoutParsers.summary(damaged(cycling, at + 4, good.start + 9_000_000))!!.value
        assertEquals(good.start + good.durationS!!, long.end)
    }

    @Test
    fun `night sleep worked example`() {
        val file = ActivityFile.parse(night)
        assertTrue(file.crcOk)
        assertEquals(ActivityKind.SLEEP_STAGES, file.id.kind)
        val (sessions, notes) = SleepParsers.parse(file)!!
        assertEquals(emptyList(), notes)
        val s = sessions.single()
        assertEquals(1795212600L, s.start)
        assertEquals(1795239000L, s.end)
        assertEquals(82, s.score)
        assertEquals(95, s.deepMin)
        assertEquals(270, s.lightMin)
        assertEquals(70, s.remMin)
        assertEquals(5, s.awakeMin)
        assertEquals(10, s.segments.size)
        assertEquals(SleepSegment(1795212600L, 1795214400L, SleepStage.LIGHT), s.segments.first())
        assertEquals(SleepStage.AWAKE, s.segments[6].stage)
        assertEquals(95, s.minutes(SleepStage.DEEP))
        assertEquals(270, s.minutes(SleepStage.LIGHT))
        assertEquals(70, s.minutes(SleepStage.REM))
    }

    @Test
    fun `all-day sleep stage packets`() {
        // v4: validity (HR flag only), finished, bed, wake, quality, one HR series of 3, then a 0x11 stage packet.
        val body = java.io.ByteArrayOutputStream().apply {
            fun le(v: Long, n: Int) = repeat(n) { write((v shr (8 * it)).toInt() and 0xFF) }
            write(0b1111_0000) // bed, wake, quality, HR series
            write(1)
            le(1795212600, 4); le(1795239000, 4); write(80)
            le(60, 2); le(3, 2); le(1795212600, 4); write(60); write(58); write(0)
            // a "fell asleep" marker: its length field is flags, and no payload follows
            write(hex("FB FA FC FF 11")); le(1795212600, 8); write(0); write(0x02); write(0x01); write(0x05)
            // packet: magic, header 17, u64 ts, parity, type 0x11, BE length 4: light 30 min, deep 60 min
            write(hex("FB FA FC FF 11")); le(1795212600, 8); write(0); write(0x11); write(0); write(4)
            write(hex("10 1E 20 3C"))
        }.toByteArray()
        val raw = hex("38 C5 00 6B 04 04 20 00") + body
        val crc = java.util.zip.CRC32().apply { update(raw) }.value
        val file = ActivityFile.parse(raw + byteArrayOf(crc.toByte(), (crc shr 8).toByte(), (crc shr 16).toByte(), (crc shr 24).toByte()))
        assertEquals(8, file.id.subtype)
        val (sessions, _) = SleepParsers.parse(file)!!
        val s = sessions.single()
        assertEquals(1795212600L, s.start)
        assertEquals(1795212600L + 90 * 60, s.end)
        assertEquals(listOf(SleepStage.LIGHT, SleepStage.DEEP), s.segments.map { it.stage })
        assertEquals(59, s.avgHr)
    }

    @Test
    fun `an all-day file without stages tells a day nap from a night`() {
        fun nap(startsAt: Int, minutes: Int): Boolean {
            val start = 1795212600L / 86_400 * 86_400 + startsAt * 3600 // the file's zone is UTC
            val body = java.io.ByteArrayOutputStream().apply {
                fun le(v: Long, n: Int) = repeat(n) { write((v shr (8 * it)).toInt() and 0xFF) }
                write(0b1110_0000) // bed, wake, quality
                write(1)
                le(start, 4); le(start + minutes * 60, 4); write(80)
            }.toByteArray()
            val raw = hex("38 C5 00 6B 00 04 20 00") + body
            val crc = java.util.zip.CRC32().apply { update(raw) }.value
            val session = SleepParsers.parse(ActivityFile.parse(raw + ByteArray(4) { (crc shr (8 * it)).toByte() }))!!.value.single()
            assertTrue(session.segments.isEmpty())
            return session.nap
        }
        assertTrue(nap(startsAt = 14, minutes = 55))
        assertFalse(nap(startsAt = 14, minutes = 200))
        assertFalse(nap(startsAt = 1, minutes = 100))
    }

    @Test
    fun `all-day sleep attributes readings to each session by time`() {
        val start = 1795212600L
        val body = java.io.ByteArrayOutputStream().apply {
            fun le(v: Long, n: Int) = repeat(n) { write((v shr (8 * it)).toInt() and 0xFF) }
            fun packet(time: Long) {
                write(hex("FB FA FC FF 11"))
                le(time, 8); write(0); write(0x11); write(0); write(2)
                write(hex("10 02")) // 2 minutes of light sleep
            }
            write(0xFF); write(0xC0) // v5 flags, HR and SpO₂ present
            write(1); le(start, 4); le(start + 300, 4); write(80)
            write(ByteArray(17))
            le(60, 2); le(6, 2); le(start, 4)
            write(byteArrayOf(60, 64, 95, 72, 0, 110))
            le(60, 2); le(6, 2); le(start, 4)
            write(byteArrayOf(98, 96, 80, 92, 94, 70))
            packet(start)
            packet(start + 180)
        }.toByteArray()
        val raw = hex("38 C5 00 6B 04 05 20 00") + body
        val crc = java.util.zip.CRC32().apply { update(raw) }.value
        val packet = ActivityFile.parse(raw + ByteArray(4) { (crc shr (8 * it)).toByte() })
        val sessions = SleepParsers.parse(packet)!!.value
        assertEquals(listOf(62, 72), sessions.map { it.avgHr })
        assertEquals(listOf(97, 93), sessions.map { it.avgSpo2 })
        val first = SleepParsers.readings(packet, sessions[0].start, sessions[0].end)!!
        assertEquals(listOf(SleepReading(start, 60), SleepReading(start + 60, 64)), first.heartRate?.samples)
        val second = SleepParsers.readings(packet, sessions[1].start, sessions[1].end)!!
        assertEquals(listOf(SleepReading(start + 180, 72)), second.heartRate?.samples)
        assertEquals(SleepReadingSeries(60, listOf(SleepReading(start + 180, 92), SleepReading(start + 240, 94))), second.oxygen)
        assertEquals(listOf(first, second), SleepParsers.readingsForWindows(packet, sessions.map { it.start to it.end }))
        assertEquals(listOf(null, null), SleepParsers.readingsForWindows(ActivityFile.parse(night), listOf(0L to 1L, start to start + 60)))
    }

    /** A v5 all-day file: asleep from [start] for two hours, then a second sleep, with the header's five extra fields. */
    private fun allDayV5(start: Long, inBed: Long, duration: Long, secondWake: Long, flags: Int = 0xDF): ActivityFile {
        val body = java.io.ByteArrayOutputStream().apply {
            fun le(v: Long, n: Int) = repeat(n) { write((v shr (8 * it)).toInt() and 0xFF) }
            write(flags); write(0)
            write(1); le(start, 4); le(start + 7_200, 4); write(0)
            le(7, 4); write(0); le(duration, 4); le(inBed, 4); le(secondWake, 4)
            for (at in listOf(start, start + 40_000)) {
                write(hex("FB FA FC FF 11")); le(at, 8); write(0); write(0x11); write(0); write(2)
                write(hex("10 78")) // 120 minutes of light sleep
            }
        }.toByteArray()
        val raw = hex("38 C5 00 6B 04 05 21 00") + body
        val crc = java.util.zip.CRC32().apply { update(raw) }.value
        return ActivityFile.parse(raw + ByteArray(4) { (crc shr (8 * it)).toByte() })
    }

    @Test
    fun `the time in bed goes with the sleep it led to, and only when the band's own numbers agree`() {
        val start = 1795212600L
        val wake = start + 7_200
        fun inBed(file: ActivityFile) = SleepParsers.parse(file)!!.value.map { it.inBed }
        assertEquals(listOf(start - 600, null), inBed(allDayV5(start, start - 600, 7_800, wake)))
        assertEquals(listOf(start, null), inBed(allDayV5(start, start, 7_200, wake)), "asleep at once")
        val none = listOf(null, null)
        assertEquals(none, inBed(allDayV5(start, 0, 0, 0)), "not filled in")
        assertEquals(none, inBed(allDayV5(start, start - 600, 7_800, wake, flags = 0xDD)), "marked invalid")
        assertEquals(none, inBed(allDayV5(start, start - 600, 9_000, wake)), "its length says something else")
        assertEquals(none, inBed(allDayV5(start, start + 600, 6_600, wake)), "in bed after falling asleep")
        assertEquals(none, inBed(allDayV5(start, start - 20_000, 27_200, wake)), "hours before")
        assertEquals(none, inBed(allDayV5(start, start - 600, 11_400, wake + 3_600)), "another wake-up time")
        // Two of version 5's fields are unexplained: the log says they were filled in, and no more.
        assertEquals("header 0 1 3 4 5 7", SleepParsers.parse(allDayV5(start, 0, 0, 0, flags = 0xDD))!!.census!!.substringAfter("census: ").substringBefore(";"))
    }

    @Test
    fun `workout summary worked example`() {
        val file = ActivityFile.parse(cycling)
        assertTrue(file.crcOk)
        assertEquals(ActivityKind.WORKOUT_SUMMARY, file.id.kind)
        val (w, notes) = WorkoutParsers.summary(file)!!
        assertEquals(emptyList(), notes)
        assertEquals(6, w.sport)
        assertEquals(23, w.fileSubtype)
        assertEquals(1795246200L, w.start)
        assertEquals(1795249925L, w.end)
        assertEquals(3725, w.durationS)
        assertEquals(20150, w.distanceM)
        assertEquals(610, w.totalKcal)
        assertEquals(520, w.activeKcal)
        assertEquals(138, w.avgHr)
        assertEquals(171, w.maxHr)
        assertEquals(92, w.minHr)
        assertEquals(20.15f, w.avgSpeedKmh!!, 0.01f)
        assertEquals(184.5f, w.ascentM!!, 0.01f)
        assertEquals(3.1f, w.aerobicEffect!!, 0.01f)
        assertNull(w.vo2max)
        assertEquals(96, w.trainingLoad)
        assertEquals(28, w.recoveryHours)
        assertEquals(listOf(120, 900, 1500, 800, 405), w.hrZones)
        // v6 has no zone limits (they start at v7); the zone method byte is 0, % of max HR.
        assertNull(w.hrZoneLowerLimits)
        assertEquals(0, w.hrZoneMethod)
    }

    @Test
    fun `workout summary rejects a wrong version`() {
        val v5 = cycling.copyOfRange(0, cycling.size - 4).also { it[5] = 5 }
        val crc = java.util.zip.CRC32().apply { update(v5) }.value
        val file = ActivityFile.parse(v5 + byteArrayOf(crc.toByte(), (crc shr 8).toByte(), (crc shr 16).toByte(), (crc shr 24).toByte()))
        // v5 has a 6-byte validity: the file decodes to the wrong length and says so.
        val parsed = WorkoutParsers.summary(file)!!
        assertTrue(parsed.notes.isNotEmpty())
    }

    @Test
    fun `gps track and details`() {
        val body = java.io.ByteArrayOutputStream().apply {
            fun le(v: Long, n: Int) = repeat(n) { write((v shr (8 * it)).toInt() and 0xFF) }
            fun f(v: Float) = le(v.toRawBits().toLong(), 4)
            write(0xF8) // time, lon, lat, accuracy, speed valid
            le(1795246200, 4); f(13.405f); f(52.52f); f(4f); le((56 shl 4).toLong(), 2)
            le(1795246201, 4); f(0f); f(0f); f(4f); le(0, 2) // no fix: skipped
        }.toByteArray()
        val raw = hex("78 48 01 6B 04 02 DE 00") + body
        val crc = java.util.zip.CRC32().apply { update(raw) }.value
        val file = ActivityFile.parse(raw + byteArrayOf(crc.toByte(), (crc shr 8).toByte(), (crc shr 16).toByte(), (crc shr 24).toByte()))
        assertEquals(ActivityKind.WORKOUT_GPS, file.id.kind)
        val points = WorkoutParsers.gps(file)!!.value
        assertEquals(1, points.size)
        assertEquals(52.52, points[0].lat, 1e-4)
        assertEquals(13.405, points[0].lon, 1e-4)
        assertEquals(5.6f, points[0].speedMs!!, 0.01f)

        // Cycling details v3: groups cal, HR, altitude, distance, speed, cadence; one segment of 2 records.
        val details = java.io.ByteArrayOutputStream().apply {
            fun le(v: Long, n: Int) = repeat(n) { write((v shr (8 * it)).toInt() and 0xFF) }
            write(hex("CC CC CC"))
            le(100f.toRawBits().toLong(), 4); le(2, 4); le(1795246200, 4); write(0x7F); le(10, 4)
            write(1); write(120); write(0x45); write(5); le(180, 2); write(80)
            write(1); write(122); write(0x05); write(6); le(190, 2); write(82)
        }.toByteArray()
        val rawD = hex("78 48 01 6B 04 03 DC 00") + details
        val crcD = java.util.zip.CRC32().apply { update(rawD) }.value
        val d = WorkoutParsers.details(ActivityFile.parse(rawD + byteArrayOf(crcD.toByte(), (crcD shr 8).toByte(), (crcD shr 16).toByte(), (crcD shr 24).toByte())))!!
        assertEquals(emptyList(), d.notes)
        val samples = d.value.segments.single()
        assertEquals(listOf(120, 122), samples.map { it.heartRate })
        assertEquals(100.5, samples[0].altitudeM!!, 1e-6)
        assertEquals(100.0, samples[1].altitudeM!!, 1e-6)
        assertEquals(11.0, samples[1].distanceM!!, 1e-6)
        assertEquals(5.0, samples[0].speed!!, 1e-6)
        assertEquals(82, samples[1].cadence)
    }

    /** A per-second file: [flags] says which sport's (docs/protocol/spec-activity-sleep-workouts.md §1.1), [groups] which readings each second has. */
    private fun seconds(flags: Int, version: Int, groups: String, head: java.io.ByteArrayOutputStream.() -> Unit = {}, tail: Int, vararg records: List<Int>): WorkoutDetails {
        val body = java.io.ByteArrayOutputStream().apply {
            fun le(v: Long, n: Int) = repeat(n) { write((v shr (8 * it)).toInt() and 0xFF) }
            write(hex("78 48 01 6B 04")); write(version); write(flags); write(0); write(hex(groups)); head()
            le(records.size.toLong(), 4); le(1795246200, 4)
            repeat(tail) { write(0) }
            records.forEach { record -> record.forEach { write(it) } }
        }.toByteArray()
        val crc = java.util.zip.CRC32().apply { update(body) }.value
        val parsed = WorkoutParsers.details(ActivityFile.parse(body + ByteArray(4) { (crc shr (8 * it)).toByte() }))!!
        assertEquals(emptyList(), parsed.notes)
        return parsed.value
    }

    @Test
    fun `each sport's calories are read from their own place in a second`() {
        fun kcal(details: WorkoutDetails) = details.segments.single().map { it.heartRate to it.kcal }
        val altitude: java.io.ByteArrayOutputStream.() -> Unit = { write(byteArrayOf(0, 0, 0, 0)) }
        assertEquals(listOf(121 to 1, 122 to 0), kcal(seconds(0xA0, 3, "CC CC", tail = 1, records = arrayOf(listOf(121, 1, 0, 0), listOf(122, 0, 0, 0)))), "strength and other training")
        assertEquals(listOf(121 to 1), kcal(seconds(0xC0, 1, "CC", tail = 0, records = arrayOf(listOf(121, 1)))), "intervals")
        assertEquals(listOf(121 to 2), kcal(seconds(0xB4, 4, "CC C0", tail = 5, records = arrayOf(listOf(121, 2, 24)))), "rowing machine")
        assertEquals(listOf(121 to 1), kcal(seconds(0xDC, 1, "CC CC", head = altitude, tail = 1, records = arrayOf(listOf(1, 121, 0, 5)))), "cycling")
        // With the steps, or the turns, of the same second in the lower half of the byte.
        assertEquals(listOf(121 to 1, 122 to 0), kcal(seconds(0xD8, 1, "CC CC", head = altitude, tail = 1, records = arrayOf(listOf(0x13, 121, 0, 28), listOf(0x02, 122, 0, 28)))), "running and walking")
        assertEquals(listOf(121 to 1), kcal(seconds(0x8C, 1, "CC C0", tail = 0, records = arrayOf(listOf(0x13, 121, 28)))), "treadmill")
        assertEquals(listOf(121 to 1), kcal(seconds(0x9C, 2, "CC CC", tail = 0, records = arrayOf(listOf(0x11, 121, 5, 3)))), "indoor cycling")
    }

    @Test
    fun `calories nobody burns in a second, or not in the file, are unknown`() {
        assertEquals(listOf(null), seconds(0xA0, 3, "CC CC", tail = 1, records = arrayOf(listOf(121, 0xFF, 0, 0))).segments.single().map { it.kcal })
        assertEquals(listOf(null), seconds(0xA0, 3, "C0 CC", tail = 1, records = arrayOf(listOf(121, 0, 0))).segments.single().map { it.kcal })
    }

    @Test
    fun `live workout messages match the spec hex`() {
        val open = hex("08 08 10 1E 52 09 CA 01 06 08 06 10 02 18 06")
        assertEquals(Incoming.Workout(WorkoutMessage.Open(6, listOf(2), 6)), Incoming.parse(8, 30, open))
        assertContentEquals(hex("08 08 10 1E 52 09 D2 01 06 08 00 10 02 18 02"), LiveWorkout.openReply(0, 2, 2))
        val started = hex("08 08 10 1A 52 11 A2 01 0E 08 F8 90 85 D8 06 12 02 08 08 18 06 20 00")
        val status = (Incoming.parse(8, 26, started) as Incoming.Workout).message as WorkoutMessage.Status
        assertTrue(status.started)
        assertEquals(1795246200L, status.time)
        assertEquals(6, status.sport)
        val loc = LiveWorkout.location(PhoneFix(1795246260, lat = 52.52, lon = 13.405, speedMs = 5.6f, accuracyM = 4f))
        assertContentEquals(
            hex("08 08 10 30 52 27 C2 02 24 08 02 10 B4 91 85 D8 06 19 8F C2 F5 28 5C CF 2A 40 21 C3 F5 28 5C 8F 42 4A 40 35 33 33 B3 40 45 00 00 80 40"),
            loc,
        )
        val stats = hex("08 08 10 32 52 0C D2 02 09 08 37 10 8B 05 18 00 20 00")
        assertEquals(Incoming.Workout(WorkoutMessage.Stats(55, 651, 0, 0)), Incoming.parse(8, 50, stats))
        // Finished, with file IDs.
        val ids = hex("78 48 01 6B 04 06 DD 78 48 01 6B 04 03 DC")
        val fin = ProtoWriter().uint(1, 8).uint(2, 26).message(10, ProtoWriter().message(20, ProtoWriter().uint(4, 3).bytes(5, ids))).toByteArray()
        val done = (Incoming.parse(8, 26, fin) as Incoming.Workout).message as WorkoutMessage.Status
        assertTrue(done.finished)
        assertEquals(2, done.fileIds.size)
        assertFailsWith<IllegalStateException> { check(false) }
    }
}
