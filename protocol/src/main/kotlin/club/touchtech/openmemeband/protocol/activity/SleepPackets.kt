package club.touchtech.openmemeband.protocol.activity

/** One packet the band's sleep programs wrote: its type, its time as they put it, its data. */
internal typealias Packet = Triple<Int, Long, ByteArray>

/** The [packets] in a run of bytes. [whole] when the bytes were nothing else: no packet cut short, none that belong to no packet. */
internal class PacketRun(val packets: List<Packet>, val whole: Boolean)

private val MAGIC = byteArrayOf(0xFB.toByte(), 0xFA.toByte(), 0xFC.toByte(), 0xFF.toByte())

/** The magic number, the header's length (u8), the time (i64 LE), one more byte, the type and the length of the data (u16 BE). */
private const val HEADER = 17

/** Whether a packet may begin at [at]. */
internal fun packetAt(p: ByteArray, at: Int): Boolean = at + MAGIC.size <= p.size && MAGIC.indices.all { p[at + it] == MAGIC[it] }

/**
 * Reads packets from [from] on, skipping to the next magic number when the bytes in between don't line up. [markers] are the types whose
 * length field holds flags, not a byte count: they carry no data.
 */
internal fun readPackets(p: ByteArray, from: Int, markers: Set<Int> = emptySet()): PacketRun {
    val out = ArrayList<Packet>()
    var whole = true
    var read = from
    while (true) {
        val at = (read..p.size - HEADER).firstOrNull { packetAt(p, it) } ?: break
        if (at != read) whole = false
        val headerLength = Bytes.u8(p, at + 4).coerceAtLeast(HEADER)
        val ts = Bytes.u32(p, at + 5) or (Bytes.u32(p, at + 9) shl 32)
        val type = Bytes.u8(p, at + 14)
        val length = if (type in markers) 0 else (Bytes.u8(p, at + 15) shl 8) or Bytes.u8(p, at + 16)
        val start = at + headerLength
        if (start + length > p.size) break
        out += Triple(type, ts, p.copyOfRange(start, start + length))
        read = start + length
    }
    return PacketRun(out, whole && read == p.size)
}
