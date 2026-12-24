package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.features.Incoming
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs

class StudySyncTest {
    private val idBytes = hexBytes("00 86 2C 6B F4 01 11 04 03 02 01")
    private val id = StudyFileId.parse(idBytes)
    private val other = id.copy(timestamp = id.timestamp - 86_400)

    private fun assertCommand(expected: String, actual: ByteArray) = assertContentEquals(hexBytes(expected), actual)

    @Test
    fun `asks for today's files as a sync nobody asked for, which wakes no one`() =
        assertCommand("08 08 10 47 52 04 2A 02 08 01", StudySync.todayIds())

    @Test
    fun `asks for the files of earlier days`() = assertCommand("08 08 10 48", StudySync.pastIds())

    @Test
    fun `asks for one file, and says it is stored`() {
        assertCommand("08 08 10 49 52 0D 12 0B 00 86 2C 6B F4 01 11 04 03 02 01", StudySync.request(id))
        assertCommand("08 08 10 4B 52 0D 1A 0B 00 86 2C 6B F4 01 11 04 03 02 01", StudySync.ack(id))
    }

    /** `08 08 10 <subtype>`, then the health message [body]. */
    private fun reply(subtype: Int, body: ByteArray) = hexBytes("08 08") + byteArrayOf(0x10, subtype.toByte(), 0x52, body.size.toByte()) + body

    private fun ids(field: Int, vararg ids: StudyFileId): ByteArray {
        val packed = ids.fold(ByteArray(0)) { acc, i -> acc + i.toBytes() }
        return byteArrayOf((field shl 3 or 2).toByte(), packed.size.toByte()) + packed
    }

    @Test
    fun `reads the list of files`() {
        val today = Incoming.parse(8, 71, reply(71, ids(2, id, other)))
        assertEquals(Incoming.StudyFileIds(true, listOf(id, other)), today)
        val past = Incoming.parse(8, 72, reply(72, ids(2, other)))
        assertEquals(Incoming.StudyFileIds(false, listOf(other)), past)
    }

    @Test
    fun `reads a list of a single file, and one with no files`() {
        assertEquals(Incoming.StudyFileIds(true, listOf(id)), Incoming.parse(8, 71, reply(71, ids(3, id))))
        assertEquals(Incoming.StudyFileIds(true, emptyList()), Incoming.parse(8, 71, reply(71, ByteArray(0))))
        assertEquals(Incoming.StudyFileIds(true, emptyList()), Incoming.parse(8, 71, hexBytes("08 08 10 47")))
    }

    @Test
    fun `a list cut in the middle of an id is not a list`() {
        val cut = ids(2, id, other).dropLast(1).toByteArray().also { it[1] = 21 }
        assertEquals(Incoming.StudyFileIds(true, null), Incoming.parse(8, 71, reply(71, cut)))
    }

    @Test
    fun `an id of zeros and a repeated one are left out`() {
        val zeros = StudyFileId.parse(ByteArray(StudyFileId.SIZE))
        assertEquals(Incoming.StudyFileIds(true, listOf(id)), Incoming.parse(8, 71, reply(71, ids(2, zeros, id, id))))
    }

    private fun chunks(raw: ByteArray, size: Int): List<ByteArray> {
        val parts = raw.toList().chunked(size)
        return parts.mapIndexed { i, p ->
            byteArrayOf(parts.size.toByte(), (parts.size shr 8).toByte(), (i + 1).toByte(), ((i + 1) shr 8).toByte()) + p.toByteArray()
        }
    }

    @Test
    fun `joins a night of chunks into the file`() {
        val file = studyFile(id, ByteArray(1_200_000) { (it * 31 shr 3).toByte() })
        val chunks = chunks(file.raw, 4092)
        assertEquals(294, chunks.size)
        val assembler = StudyFileAssembler()
        for ((i, chunk) in chunks.dropLast(1).withIndex()) assertEquals(StudyFileAssembler.Result.Progress(i + 1, 294), assembler.feed(chunk))
        val whole = assertIs<StudyFileAssembler.Result.Complete>(assembler.feed(chunks.last())).file
        assertEquals(id, whole.id)
        assertContentEquals(file.raw, whole.raw)
    }

    @Test
    fun `a missing chunk drops the file, and the next one starts clean`() {
        val chunks = chunks(studyFile(id, ByteArray(40) { it.toByte() }).raw, 10)
        val assembler = StudyFileAssembler()
        assembler.feed(chunks[0])
        assertIs<StudyFileAssembler.Result.Error>(assembler.feed(chunks[2]))
        assertIs<StudyFileAssembler.Result.Error>(assembler.feed(chunks[3]))
        val results = chunks.map(assembler::feed)
        assertEquals(id, assertIs<StudyFileAssembler.Result.Complete>(results.last()).file.id)
    }

    @Test
    fun `refuses a file with a bad checksum, and one with no room for an id`() {
        val damaged = studyFile(id, ByteArray(40)).raw.also { it[20] = 1 }
        assertIs<StudyFileAssembler.Result.Error>(chunks(damaged, 100).map(StudyFileAssembler()::feed).single())
        assertIs<StudyFileAssembler.Result.Error>(StudyFileAssembler().feed(hexBytes("01 00 01 00 AA BB CC")))
        assertIs<StudyFileAssembler.Result.Error>(StudyFileAssembler().feed(hexBytes("01 00")))
    }
}
