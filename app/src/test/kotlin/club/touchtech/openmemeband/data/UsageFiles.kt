package club.touchtech.openmemeband.data

import java.util.zip.CRC32

/** The files in which a band tells its own use, as they come on the bulk channel (docs/protocol/spec-usage-record.md). */
object UsageFiles {
    private const val NAME = "/data/usage_stats/23034_eventdata_"

    /** What the band writes at the start of each of its blocks. */
    const val HEADER = "system_version:3.2.7\n23034_event_data_2026-12-20_08-00-00\n"

    /** [lines] in a file, in pieces of [size] bytes. */
    fun of(vararg lines: String, number: Int = 1, size: Int = 400): List<ByteArray> {
        val name = "$NAME$number".toByteArray()
        val body = byteArrayOf(name.size.toByte()) + name + ByteArray(5) + (HEADER + lines.joinToString("") { "$it\n" }).toByteArray()
        val crc = CRC32().apply { update(body) }.value
        val parts = (body + ByteArray(4) { (crc shr (8 * it)).toByte() }).toList().chunked(size)
        fun u16(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())
        return parts.mapIndexed { i, part -> byteArrayOf(0, 0x83.toByte()) + u16(parts.size) + u16(i + 1) + part.toByteArray() }
    }
}
