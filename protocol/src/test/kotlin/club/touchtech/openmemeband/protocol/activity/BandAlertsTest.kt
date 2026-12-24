package club.touchtech.openmemeband.protocol.activity

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BandAlertsTest {
    /** 20 December 2026, 00:00 in São Paulo. The band dates the file at the day's midnight plus the kind it holds. */
    private val midnight = 1_797_735_600L

    /** 14:02:05 of that day. */
    private val start = 1_797_786_125L

    /** That day's file, as the band dates it, with these [records]. */
    private fun file(version: Int, records: ByteArrayOutputStream.() -> Unit) =
        activityFile("B1 44 27 6B F4 %02X 24 00".format(version), ByteArrayOutputStream().apply(records).toByteArray())

    /** One record of version 2, with a reading a minute. */
    private fun ByteArrayOutputStream.record(type: Int, from: Long, to: Long, limit: Int, vararg values: Int) {
        le(from, 4)
        le(to, 4)
        write(type)
        write(limit)
        le(values.size.toLong(), 2)
        values.forEachIndexed { i, v ->
            le(from + i * 60L, 4)
            write(v)
        }
    }

    @Test
    fun `a high pulse the band kept, byte by byte`() {
        val raw = hexBytes(
            "B1 44 27 6B F4 02 24 00 " + // the ID: midnight + 1, UTC-3, version 2, daily subtype 9; then the reserved byte
                "0D 0A 28 6B A1 0C 28 6B 01 64 03 00 " + // from 14:02:05 to 14:13:05, high pulse, limit 100, three readings
                "0D 0A 28 6B 68 49 0A 28 6B 76 85 0A 28 6B 6D " + // 104, 118 and 109 bpm, a minute apart
                "80 43 17 2C",
        )
        val file = ActivityFile.parse(raw)
        assertTrue(file.crcOk)
        assertEquals(ActivityKind.ALERTS, file.id.kind)
        val (alerts, notes) = BandAlertsParser.parse(file)!!
        assertEquals(
            listOf(
                BandAlert(
                    BandAlertKind.HIGH_HEART_RATE,
                    start = 1_797_786_125L,
                    end = 1_797_786_785L,
                    limit = 100,
                    readings = listOf(
                        AlertReading(1_797_786_125L, 104),
                        AlertReading(1_797_786_185L, 118),
                        AlertReading(1_797_786_245L, 109),
                    ),
                ),
            ),
            alerts,
        )
        assertEquals(104, alerts.single().lowest)
        assertEquals(118, alerts.single().highest)
        assertEquals(emptyList(), notes)
    }

    @Test
    fun `a file of version 1 tells no limit`() {
        val raw = hexBytes("B3 44 27 6B F4 01 24 00 0D 0A 28 6B A1 0C 28 6B 03 01 00 2B 0A 28 6B 54 D4 37 AE B6")
        val (alerts, notes) = BandAlertsParser.parse(ActivityFile.parse(raw))!!
        val alert = alerts.single()
        assertEquals(BandAlertKind.LOW_SPO2, alert.kind)
        assertNull(alert.limit)
        assertEquals(listOf(AlertReading(1_797_786_155L, 84)), alert.readings)
        assertEquals(emptyList(), notes)
    }

    @Test
    fun `an irregular rhythm is only a stretch of time`() {
        val rhythm = BandAlert(BandAlertKind.IRREGULAR_RHYTHM, start, start + 900, limit = null, readings = emptyList())
        assertEquals(Parsed(listOf(rhythm)), BandAlertsParser.parse(file(2) { record(5, start, start + 900, limit = 0) }))
        assertNull(rhythm.lowest)
        assertNull(rhythm.highest)
        val version1 = file(1) {
            le(start, 4)
            le(start + 900, 4)
            write(byteArrayOf(5, 0, 0))
        }
        assertEquals(Parsed(listOf(rhythm)), BandAlertsParser.parse(version1))
    }

    @Test
    fun `the file of a day grows, one record after the other`() {
        val (alerts, notes) = BandAlertsParser.parse(
            file(2) {
                record(1, start, start + 660, 100, 104, 118)
                record(2, start + 3_600, start + 4_200, 50, 47, 44, 46)
                record(3, start + 7_200, start + 7_800, 90, 88)
                record(4, start + 9_000, start + 9_600, 80, 86, 91, 83)
            },
        )!!
        assertEquals(
            listOf(BandAlertKind.HIGH_HEART_RATE, BandAlertKind.LOW_HEART_RATE, BandAlertKind.LOW_SPO2, BandAlertKind.HIGH_STRESS),
            alerts.map { it.kind },
        )
        assertEquals(listOf(100, 50, 90, 80), alerts.map { it.limit })
        assertEquals(listOf(104 to 118, 44 to 47, 88 to 88, 83 to 91), alerts.map { it.lowest to it.highest })
        assertEquals(emptyList(), notes)
    }

    @Test
    fun `a day without occurrences is an empty file, not an unknown one`() {
        assertEquals(Parsed<List<BandAlert>>(emptyList()), BandAlertsParser.parse(file(2) { }))
    }

    @Test
    fun `more than 255 readings are counted whole`() {
        val (alerts, notes) = BandAlertsParser.parse(
            file(2) {
                record(3, start, start + 18_000, 90, *IntArray(300) { 85 })
                record(5, start + 20_000, start + 20_300, 0)
            },
        )!!
        assertEquals(listOf(300, 0), alerts.map { it.readings.size })
        assertEquals(emptyList(), notes)
    }

    @Test
    fun `a file cut in the middle keeps what is whole`() {
        val cutInARecord = BandAlertsParser.parse(
            file(2) {
                record(1, start, start + 660, 100, 104, 118)
                le(start + 3_600, 4) // the next one never got further than its start
            },
        )!!
        assertEquals(listOf(start), cutInARecord.value.map { it.start })
        assertEquals(listOf("alerts v2: 4 trailing bytes after 1 records"), cutInARecord.notes)

        val cutInTheReadings = BandAlertsParser.parse(
            file(2) {
                le(start, 4)
                le(start + 660, 4)
                write(byteArrayOf(1, 100, 3, 0)) // three readings announced, one and a half there
                le(start, 4)
                write(104)
                le(start + 60, 4)
            },
        )!!
        assertEquals(listOf(AlertReading(start, 104)), cutInTheReadings.value.single().readings)
        assertEquals(listOf("alerts v2: 4 trailing bytes after 1 records"), cutInTheReadings.notes)
    }

    @Test
    fun `a value the sensor can't have read is left out`() {
        val (alerts, _) = BandAlertsParser.parse(
            file(2) {
                record(1, start, start + 660, 100, 0, 1, 254, 255)
                record(2, start + 1_000, start + 1_660, 40, 0, 1, 254, 255)
                record(3, start + 2_000, start + 2_660, 90, 0, 1, 100, 101)
                record(4, start + 3_000, start + 3_660, 80, 0, 1, 100, 101)
            },
        )!!
        assertEquals(listOf(listOf(1, 254), listOf(1, 254), listOf(1, 100), listOf(1, 100)), alerts.map { a -> a.readings.map { it.value } })
    }

    @Test
    fun `a pulse record without a single reading isn't one`() {
        val (alerts, notes) = BandAlertsParser.parse(
            file(2) {
                record(1, start, start + 660, 100)
                record(2, start + 1_000, start + 1_660, 50, 0, 255)
                record(1, start + 2_000, start + 2_660, 100, 121)
            },
        )!!
        assertEquals(listOf(start + 2_000), alerts.map { it.start })
        assertEquals(listOf("alerts v2: 2 of 3 records left out"), notes)
    }

    @Test
    fun `a kind of a newer band is stepped over`() {
        val (alerts, notes) = BandAlertsParser.parse(
            file(2) {
                record(9, start, start + 660, 7, 1, 2, 3)
                record(0, start + 700, start + 800, 0)
                record(1, start + 2_000, start + 2_660, 100, 121)
            },
        )!!
        assertEquals(listOf(start + 2_000), alerts.map { it.start })
        assertEquals(listOf("alerts v2: 2 of 3 records left out"), notes)
    }

    @Test
    fun `a time that has nothing to do with the file's day is not shown`() {
        val (alerts, notes) = BandAlertsParser.parse(
            file(2) {
                record(1, 0, 660, 100, 121)
                record(1, midnight + 1 - 2 * 86_400 - 1, midnight, 100, 121)
                record(1, midnight + 1 - 2 * 86_400, midnight, 100, 122)
                record(1, midnight + 1 + 2 * 86_400, midnight + 1 + 2 * 86_400 + 60, 100, 123)
                record(1, midnight + 1 + 2 * 86_400 + 1, midnight + 1 + 2 * 86_400 + 60, 100, 121)
            },
        )!!
        assertEquals(listOf(122, 123), alerts.map { it.highest })
        assertEquals(listOf("alerts v2: 3 of 5 records left out"), notes)
    }

    @Test
    fun `an end that makes no sense leaves the start`() {
        val (alerts, _) = BandAlertsParser.parse(
            file(2) {
                record(1, start, start - 60, 100, 121)
                record(5, start + 100, 0, 0)
                record(5, start + 200, start + 200 + 2 * 86_400, 0)
                record(5, start + 300, 0xFFFF_FFFFL, 0)
            },
        )!!
        assertEquals(listOf(0L, 0L, 2 * 86_400L, 0L), alerts.map { it.end - it.start })
    }

    @Test
    fun `a layout of another version is not guessed`() {
        assertTrue(BandAlertsParser.supports(1))
        assertTrue(BandAlertsParser.supports(2))
        assertNull(BandAlertsParser.parse(file(0) { record(1, start, start + 660, 100, 121) }))
        assertNull(BandAlertsParser.parse(file(3) { record(1, start, start + 660, 100, 121) }))
    }

    @Test
    fun `only this file is one of occurrences`() {
        fun kind(flags: Int) = ActivityFileId(midnight, -12, 2, flags shr 7, flags shr 2 and 0x1F, flags and 3).kind
        assertEquals(ActivityKind.ALERTS, kind(0x24))
        assertEquals("alerts", ActivityKind.ALERTS.label)
        // Its other detail types, the workout of the same number and the neighbours were never seen.
        assertEquals(listOf(ActivityKind.OTHER, ActivityKind.OTHER), listOf(0x25, 0x28).map(::kind))
        assertEquals(ActivityKind.WORKOUT_DETAILS, kind(0xA4))
        assertEquals(ActivityKind.SLEEP_DETAILS, kind(0x20))
    }
}
