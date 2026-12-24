package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.features.UsageRecord.Line
import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import java.util.zip.CRC32
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs

class UsageRecordTest {
    private val t = 1_766_000_000L

    /** A file the way the band wraps it: the length of its path, the path, five zeros, the text and a checksum of it all. */
    private fun whole(text: String, path: String = "/data/usage_stats/23034_eventdata_1"): ByteArray {
        val body = byteArrayOf(path.length.toByte()) + path.toByteArray() + ByteArray(5) + text.toByteArray()
        val crc = CRC32().apply { update(body) }.value
        return body + ByteArray(4) { (crc shr (8 * it)).toByte() }
    }

    private fun segments(raw: ByteArray, size: Int = 40): List<ByteArray> {
        val parts = raw.toList().chunked(size)
        return parts.mapIndexed { i, p ->
            byteArrayOf(0, 0x83.toByte(), parts.size.toByte(), (parts.size shr 8).toByte(), (i + 1).toByte(), ((i + 1) shr 8).toByte()) + p.toByteArray()
        }
    }

    @Test
    fun `asks for the statistics and for nothing else`() {
        // Any other value in field 1 would ask for a log.
        assertContentEquals(byteArrayOf(8, 2, 0x10, 80, 0x22, 5, 0x92.toByte(), 3, 2, 8, 2), UsageRecord.request())
        val system = ProtoMessage.parse(UsageRecord.request()).message(4)
        assertEquals(setOf(50), system?.fieldNumbers?.toSet())
    }

    @Test
    fun `a file is put together from its parts and tells its lines`() {
        val text = "1,5,$t,7\n1,18,${t + 60},0\n"
        val files = UsageRecord.assembler()
        val parts = segments(whole(text))
        val done = assertIs<BulkFileAssembler.Result.Complete>(parts.map(files::feed).last())
        assertEquals("/data/usage_stats/23034_eventdata_1", done.file.name)
        assertEquals(text, done.file.content.decodeToString())
        assertEquals(listOf(Line(1, "5", t, 7, ""), Line(1, "18", t + 60, 0, "")), UsageRecord.read(done.file.content).lines)
    }

    @Test
    fun `a picture of the screen is no usage file, and a usage file no picture`() {
        val part = segments(whole("1,5,$t,7\n")).first()
        assertEquals(ScreenshotAssembler.Result.NotScreenshot, ScreenshotAssembler().feed(part))
        assertEquals(BulkFileAssembler.Result.NotThisKind, UsageRecord.assembler().feed(part.copyOf().also { it[1] = 0x85.toByte() }))
    }

    @Test
    fun `every kind of line is kept with all it says`() {
        val text = """
            1,5,$t,7
            2,com.xiaomi.weather,$t,12,3
            3,3,$t,2880,20,1,95,4,170,0
            5,15,$t,0,2,0,0,0,0,0
        """.trimIndent() + "\n"
        assertEquals(
            listOf(
                Line(1, "5", t, 7, ""),
                Line(2, "com.xiaomi.weather", t, 12, "3"),
                Line(3, "3", t, 2880, "20,1,95,4,170,0"),
                Line(5, "15", t, 0, "2,0,0,0,0,0"),
            ),
            UsageRecord.read(text.toByteArray()).lines,
        )
    }

    @Test
    fun `the headers that come in the middle of the text are no lines and no mistake`() {
        // The band writes them again at the start of each of its blocks of 4 KB.
        val header = "system_version:3.2.7\n23034_event_data_2025-12-17_20-13-20\n"
        val read = UsageRecord.read("${header}1,5,$t,7\n${header}1,2,${t + 9},4\n".toByteArray())
        assertEquals(listOf("5", "2"), read.lines.map { it.code })
        assertEquals(emptyList(), read.unread)
    }

    @Test
    fun `a line that can't be right is left out, and tells its shape without its numbers`() {
        val read = UsageRecord.read("1,5,$t\n1,5,abc,7\n1,5,12,7\n1,5,$t,-3\n4,1,texto livre\n1,2,$t,4\r\n\n".toByteArray())
        assertEquals(listOf(Line(1, "2", t, 4, "")), read.lines)
        assertEquals(listOf("9,9,9999999999", "9,9,abc,9", "9,9,99,9", "9,9,9999999999,-9", "9,9,texto livre"), read.unread)
    }

    @Test
    fun `a file full of nonsense doesn't fill the report`() {
        val read = UsageRecord.read((1..500).joinToString("") { "9".repeat(300) + ",$it\n" }.toByteArray())
        assertEquals(emptyList(), read.lines)
        assertEquals(500, read.skipped)
        assertEquals(1, read.unread.size, "the same shape is told once")
        assertEquals(80, read.unread.single().length)
    }

    @Test
    fun `the end of a file cut by the band's memory isn't read as a shorter number`() {
        // Without its line break the last line may be missing digits.
        assertEquals(listOf(7L), UsageRecord.read("1,5,$t,7\n1,5,${t + 60},1".toByteArray()).lines.map { it.seconds })
    }
}
