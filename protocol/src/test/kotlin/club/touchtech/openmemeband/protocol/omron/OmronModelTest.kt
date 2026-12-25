package club.touchtech.openmemeband.protocol.omron

import club.touchtech.openmemeband.protocol.hex
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OmronModelTest {
    @Test
    fun `the memory of each person is read whole, in messages that never part a record`() {
        for ((model, record) in listOf(OmronModel.SCALE to 32, OmronModel.PRESSURE to 14)) {
            for (person in 0 until model.people) {
                val blocks = model.blocks(person)
                assertEquals(model.kept * record, blocks.sumOf { it.size })
                assertTrue(blocks.all { it.size % record == 0 })
                blocks.zipWithNext { one, next -> assertEquals(one.address + one.size, next.address) }
            }
        }
        assertEquals(listOf(0x02C0, 0x06A0, 0x0A80, 0x0E60), (0..3).map { OmronModel.SCALE.blocks(it).first().address })
        assertEquals(listOf(0x02E8, 0x0860), (0..1).map { OmronModel.PRESSURE.blocks(it).first().address })
    }

    @Test
    fun `the memory of one person ends before that of the next one begins`() {
        for (model in OmronModel.entries) {
            for (person in 0 until model.people - 1) {
                val last = model.blocks(person).last()
                assertTrue(last.address + last.size <= model.blocks(person + 1).first().address)
            }
        }
    }

    @Test
    fun `no message asks a scale for more than 48 bytes, or a monitor for more than 44`() {
        assertTrue(OmronModel.SCALE.blocks(0).all { it.size <= 48 })
        assertTrue(OmronModel.PRESSURE.blocks(0).all { it.size <= 44 })
    }

    @Test
    fun `a real index of the monitor tells where the newest measurement of each person is`() {
        // Before one more measurement of the first person, and after it. The second one has none.
        assertEquals(
            listOf(OmronShelf(newest = 32, holds = 33), OmronShelf(newest = null, holds = 0)),
            OmronModel.PRESSURE.shelves(hex("80218000802180000021800000008000")),
        )
        assertEquals(
            listOf(OmronShelf(newest = 33, holds = 34), OmronShelf(newest = null, holds = 0)),
            OmronModel.PRESSURE.shelves(hex("80228000802280000022800000008000")),
        )
    }

    @Test
    fun `a monitor that is full goes round, and all of its places hold something`() {
        // 107 measured: the seventh place was the last one written.
        assertEquals(OmronShelf(newest = 6, holds = 100), OmronModel.PRESSURE.shelves(hex("8007800080648000006b800000008000"))!![0])
        // Exactly 200: the last place was the last one written, and the next is the first.
        assertEquals(OmronShelf(newest = 99, holds = 100), OmronModel.PRESSURE.shelves(hex("800080008000800000c8800000008000"))!![0])
        // What the cursor says to be one after the last.
        assertEquals(OmronShelf(newest = 99, holds = 100), OmronModel.PRESSURE.shelves(hex("80648000800080000064800000008000"))!![0])
    }

    @Test
    fun `a monitor whose readings were deleted holds none, whatever it has counted`() {
        assertEquals(OmronShelf(newest = null, holds = 0), OmronModel.PRESSURE.shelves(hex("80008000800080000025800000008000"))!![0])
    }

    @Test
    fun `when the counts of the monitor don't agree, all of its places are looked at`() {
        // Three written since something was deleted, 37 counted.
        assertEquals(OmronShelf(newest = 2, holds = 100), OmronModel.PRESSURE.shelves(hex("80038000800380000025800000008000"))!![0])
    }

    @Test
    fun `the index of the scale has a byte for each person`() {
        // Twenty five kept, one of them the last; nothing for the second; the ring gone round for the third; the fourth with its last place just written.
        assertEquals(
            listOf(
                OmronShelf(newest = 24, holds = 30), OmronShelf(newest = null, holds = 0),
                OmronShelf(newest = 4, holds = 30), OmronShelf(newest = 29, holds = 30),
            ),
            OmronModel.SCALE.shelves(hex("9980c51e8380809e")),
        )
    }

    @Test
    fun `an index that can't be is none`() {
        assertNull(OmronModel.SCALE.shelves(hex("99808080")))
        assertNull(OmronModel.PRESSURE.shelves(ByteArray(15)))
        // Nothing written yet, as in a memory that was erased.
        assertNull(OmronModel.SCALE.shelves(ByteArray(8) { -1 }))
        assertNull(OmronModel.PRESSURE.shelves(ByteArray(16) { -1 }))
    }

    @Test
    fun `a real clock of the monitor`() {
        assertEquals(OmronBlock(0x028C, 16), OmronModel.PRESSURE.clock)
        assertEquals(LocalDateTime.of(2026, 5, 14, 10, 6, 8), OmronModel.PRESSURE.time(hex("50c0000300000000051a0a0e0806a758")))
        assertNull(OmronModel.PRESSURE.time(hex("50c0000300000000001a0a0e0806a758")))
        assertNull(OmronModel.PRESSURE.time(ByteArray(16) { -1 }))
        assertNull(OmronModel.PRESSURE.time(ByteArray(3)))
        // Nobody knows where a scale keeps its own.
        assertNull(OmronModel.SCALE.clock)
        assertNull(OmronModel.SCALE.time(ByteArray(16)))
    }

    @Test
    fun `a device is known by the name that it calls out, and by its own name once the phone knows it`() {
        for (name in listOf("BLEsmart_00010408F0A1B2C3D4E5", "BLESmart_00010208F0A1B2C3D4E5", "HBF-222T", "HBF-222T-LA", "HBF-222T_E", "VIVA", "OMRON VIVA", "BCM-500")) {
            assertEquals(OmronModel.SCALE, OmronModel.named(name), name)
        }
        for (name in listOf("BLEsmart_0000010CF0A1B2C3D4E5", "HEM-6232T", "HEM-6232T-E", "HEM-6233T", "BP4350", "RS7 Intelli IT", "Wrist Blood Pressure Monitor")) {
            assertEquals(OmronModel.PRESSURE, OmronModel.named(name), name)
        }
        for (name in listOf(null, "", "Mi Smart Band 10", "Galaxy Watch", "BLEsmart_", "BLEsmart_0002")) assertNull(OmronModel.named(name), name)
    }

    @Test
    fun `another model of the same maker keeps its memory in another way, and is told apart`() {
        for (name in listOf("HEM-7322T", "HEM-7155T-ALRU", "HBF-702T", "HN-300T2", "BP7450")) {
            assertTrue(OmronModel.isAnother(name), name)
            assertNull(OmronModel.named(name), name)
        }
        for (name in listOf("HBF-222T", "HEM-6232T-Z", "BP4350", "VIVA", "Balança", "", "BLEsmart_00010408F0A1B2C3D4E5")) assertFalse(OmronModel.isAnother(name), name)
    }

    @Test
    fun `what a device calls out says whether it waits for a new app, and whether its clock was set`() {
        assertEquals(OmronCall(waitsForApp = true, clockSet = true, people = 0), OmronCall.of(hex("0108")))
        assertEquals(OmronCall(waitsForApp = false, clockSet = true, people = 1), OmronCall.of(hex("0101070000")))
        assertEquals(OmronCall(waitsForApp = false, clockSet = false, people = 2), OmronCall.of(hex("0306a1")))
        assertEquals(OmronCall(waitsForApp = true, clockSet = false, people = 0), OmronCall.of(hex("090c00000000000000")))
        // A form that nobody has described.
        assertNull(OmronCall.of(hex("7708")))
        assertNull(OmronCall.of(hex("01")))
        assertNull(OmronCall.of(ByteArray(0)))
    }
}
