package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StudyFileTest {
    // 23:40 of 23 December 2026, 3 hours west of UTC; version 1; the report of a type 4 study; study number 0x01020304.
    private val bytes = hexBytes("00 86 2C 6B F4 01 11 04 03 02 01")

    @Test
    fun `an id says when, where, which study and which part`() {
        val id = StudyFileId.parse(bytes)
        assertEquals(0x6B2C8600L, id.timestamp)
        assertEquals(-3 * 3600, id.zoneOffsetSeconds)
        assertEquals(1, id.version)
        assertEquals(StudyFileId.TYPE_NIGHT_RECORDING, id.type)
        assertEquals(StudyFileId.PART_REPORT, id.part)
        assertEquals(0x01020304L, id.study)
        assertContentEquals(bytes, id.toBytes())
    }

    @Test
    fun `numbers with the top bit set stay positive and come back the same`() {
        val high = hexBytes("FF FF FF FF 80 FF FE FF FF FF FF")
        val id = StudyFileId.parse(high)
        assertEquals(0xFFFF_FFFFL, id.timestamp)
        assertEquals(0xFFFF_FFFFL, id.study)
        assertEquals(255, id.version)
        assertEquals(63, id.type)
        assertEquals(2, id.part)
        assertContentEquals(high, id.toBytes())
    }

    @Test
    fun `only the report of a type 4 study, in version 1, is a night recording we can read`() {
        val id = StudyFileId.parse(bytes)
        assertTrue(id.isNightRecording)
        assertFalse(id.copy(part = 0).isNightRecording)
        assertFalse(id.copy(part = 2).isNightRecording)
        assertFalse(id.copy(type = 3).isNightRecording)
        assertFalse(id.copy(version = 2).isNightRecording)
    }

    @Test
    fun `the same id from two bands gives two keys`() {
        val id = StudyFileId.parse(bytes)
        assertEquals("00862c6bf4011104030201", id.key())
        assertEquals(id.key(), id.key(band = 1))
        assertEquals("00862c6bf4011104030201-2", id.key(band = 2))
    }

    @Test
    fun `a file knows its id, its band and what is between the id and the checksum`() {
        val file = studyFile(StudyFileId.parse(bytes), hexBytes("0A 0B 0C"))
        assertEquals(StudyFileId.parse(bytes), file.id)
        assertContentEquals(hexBytes("0A 0B 0C"), file.content)
        assertTrue(file.crcOk)
        assertEquals("00862c6bf4011104030201", file.key)
        assertEquals("00862c6bf4011104030201-2", StudyFile.parse(file.raw, band = 2).key)
        val damaged = file.raw.clone().also { it[12] = 0x7F }
        assertFalse(StudyFile.parse(damaged).crcOk)
    }
}
