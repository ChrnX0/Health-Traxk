package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.StudyFile
import club.touchtech.openmemeband.protocol.activity.StudyFileId
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32

// Night recordings for the tests, as docs/protocol/spec-night-recording.md describes them. All made up.

/** The recording that began at [start], Unix seconds, [quarterHours] east of UTC: 3 hours west of it, unless a test says otherwise. */
internal fun recordingId(start: Long, quarterHours: Int = -12) =
    StudyFileId(start, quarterHours, version = 1, StudyFileId.TYPE_NIGHT_RECORDING, StudyFileId.PART_REPORT, study = 1)

/**
 * A night asleep from ten minutes after [start] to [awake], with [blocks] of ten minutes in which every light saw a beat a second and the arm
 * lay still. [seen]: for how many seconds of each block the green, the red and the infrared light had the pulse. [heart]: the band's own heart
 * rate, a minute each from falling asleep on. [cut]: only the first bytes the band wrote, with the CRC of what there is.
 */
internal fun recording(
    start: Long,
    finished: Boolean = true,
    awake: Long = start + 8 * 3_600,
    blocks: Int = 1,
    band: Int = 1,
    seen: List<Int> = listOf(600, 600, 600),
    cut: Int? = null,
    quarterHours: Int = -12,
    heart: List<Int> = listOf(58, 57, 56),
): StudyFile {
    val asleep = start + 600
    val content = ByteArrayOutputStream().apply {
        write(0); write(if (finished) 1 else 0); le(asleep, 4); le(awake, 4)
        le(60, 2); le(heart.size.toLong(), 2); le(asleep, 4); heart.forEach { write(it) }
        le(awake - asleep, 4)
        packet(0x65, start * 1000, byteArrayOf(0x02, 0, 0, 1))
        packet(4, start * 1000)
        packet(1, asleep * 1000)
        repeat(blocks) { packet(0, (start + 8 + it * 600L) * 1000, block(seen)) }
        packet(2, awake * 1000)
    }.toByteArray()
    require(cut == null || cut < content.size) { "nothing to cut" }
    val raw = recordingId(start, quarterHours).toBytes() + if (cut == null) content else content.copyOf(cut)
    val crc = CRC32().apply { update(raw) }.value
    return StudyFile.parse(raw + ByteArray(4) { (crc shr (8 * it)).toByte() }, band)
}

private fun ByteArrayOutputStream.le(v: Long, n: Int) = repeat(n) { write((v shr (8 * it)).toInt() and 0xFF) }

private fun ByteArrayOutputStream.packet(type: Int, ms: Long, data: ByteArray = ByteArray(0)) {
    write(byteArrayOf(-5, -6, -4, -1, 0x11)); le(ms, 8); write(1); write(type); write(data.size shr 8); write(data.size and 0xFF); write(data)
}

/** 600 rows, each with a beat of every light [seen] to have one 25 readings after the one before, and a second of the arm at 90 degrees. */
private fun block(seen: List<Int>): ByteArray {
    val row = byteArrayOf(25, 6, 0, 40, 25, 0, 30, 0, 12, 0, 90, 25, 0, 35, 0, 14, 0, 95, 90, 0)
    // The light each column is about; the last two are the arm's.
    val light = List(4) { 0 } + List(7) { 1 } + List(7) { 2 }
    return ByteArray(600 * row.size) { i -> if (light.getOrNull(i % row.size)?.let { i / row.size >= seen[it] } == true) 0 else row[i % row.size] }
}
