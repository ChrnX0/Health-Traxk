package club.touchtech.openmemeband.protocol.activity

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32

// Night recordings for the tests, byte by byte as docs/protocol/spec-night-recording.md describes them. All made up.

/** A study's file as the band sends it: the ID, [content] and the CRC of both. */
internal fun studyFile(id: StudyFileId, content: ByteArray, band: Int = 1): StudyFile {
    val raw = id.toBytes() + content
    val crc = CRC32().apply { update(raw) }.value
    return StudyFile.parse(raw + ByteArray(4) { (crc shr (8 * it)).toByte() }, band)
}

/** The recording that began at [start], Unix seconds, 3 hours west of UTC. */
internal fun recordingId(start: Long) =
    StudyFileId(start, zoneQuarterHours = -12, version = 1, StudyFileId.TYPE_NIGHT_RECORDING, StudyFileId.PART_REPORT, study = 1)

/** What the report says before its packets: times in Unix seconds, a [heart] rate every so many [seconds] from [asleep] on. */
internal fun ByteArrayOutputStream.recordingHead(
    finished: Boolean,
    asleep: Long,
    awake: Long,
    heart: List<Int> = emptyList(),
    slept: Long = 0,
    seconds: Int = 60,
) {
    write(0); write(if (finished) 1 else 0); le(asleep, 4); le(awake, 4)
    le(seconds.toLong(), 2); le(heart.size.toLong(), 2); le(asleep, 4); heart.forEach { write(it) }
    le(slept, 4)
}

/** One packet, with its time in Unix ms. */
internal fun ByteArrayOutputStream.recordingPacket(type: Int, ms: Long, data: ByteArray = ByteArray(0)) {
    write(hexBytes("FB FA FC FF 11")); le(ms, 8); write(1); write(type); be(data.size); write(data)
}

private fun ByteArrayOutputStream.be(v: Int) { write(v shr 8); write(v and 0xFF) }

/** A beat of the green light as a row holds it: readings since the one before, readings of rise, height ÷ 10. */
internal class GreenRow(val interval: Int, val rise: Int = 0, val height: Int = 0)

/** A beat of the red or the infrared light: readings since the one before, height ÷ 10, half the swing ÷ 10, level ÷ 400. */
internal class DeepRow(val interval: Int, val height: Int = 0, val swing: Int = 0, val level: Int = 0)

/** Ten minutes of measures: four lists side by side, padded with zeros to the longest and to 600 rows. [wrist] holds angle and movement. */
internal fun recordingBlock(
    green: List<GreenRow> = emptyList(),
    red: List<DeepRow> = emptyList(),
    infrared: List<DeepRow> = emptyList(),
    wrist: List<Pair<Int, Int>> = emptyList(),
): ByteArray {
    val rows = maxOf(600, green.size, red.size, infrared.size)
    return ByteArrayOutputStream().apply {
        for (i in 0 until rows) {
            val g = green.getOrNull(i) ?: GreenRow(0)
            write(g.interval); write(g.rise); be(g.height)
            for (deep in listOf(red, infrared)) {
                val d = deep.getOrNull(i) ?: DeepRow(0)
                write(d.interval); be(d.height); be(d.swing); be(d.level)
            }
            val (angle, movement) = wrist.getOrNull(i) ?: (0 to 0)
            write(angle); write(movement)
        }
    }.toByteArray()
}
