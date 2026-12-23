package club.touchtech.openmemeband.protocol.activity

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32

// All-day sleep files for the tests, byte by byte as docs/protocol/spec-activity-sleep-workouts.md §2.5 describes them.

internal fun hexBytes(s: String): ByteArray = s.split(" ").filter { it.isNotEmpty() }.map { it.toInt(16).toByte() }.toByteArray()

internal fun ByteArrayOutputStream.le(v: Long, n: Int) = repeat(n) { write((v shr (8 * it)).toInt() and 0xFF) }

/** One packet with its time as the band writes it, in nanoseconds or seconds: [ts] goes in as it is. */
internal fun ByteArrayOutputStream.packet(type: Int, ts: Long, payload: ByteArray) {
    write(hexBytes("FB FA FC FF 11")); le(ts, 8); write(0); write(type); write(payload.size shr 8); write(payload.size and 0xFF)
    write(payload)
}

/** An activity file: its 8-byte [id], [body] and the CRC. */
internal fun activityFile(id: String, body: ByteArray): ActivityFile {
    val raw = hexBytes(id) + body
    val crc = CRC32().apply { update(raw) }.value
    return ActivityFile.parse(raw + ByteArray(4) { (crc shr (8 * it)).toByte() })
}

/** A v4 all-day sleep file of 8 hours from [bed]: header, one HR series of 3, then [packets]. */
internal fun allDaySleepFile(bed: Long, packets: ByteArrayOutputStream.() -> Unit): ActivityFile {
    val body = ByteArrayOutputStream().apply {
        write(0b1111_0000)
        write(1)
        le(bed, 4); le(bed + 8 * 3600, 4); write(80)
        le(60, 2); le(3, 2); le(bed, 4); write(60); write(58); write(0)
        packets()
    }.toByteArray()
    return activityFile("38 C5 00 6B 04 04 20 00", body)
}
