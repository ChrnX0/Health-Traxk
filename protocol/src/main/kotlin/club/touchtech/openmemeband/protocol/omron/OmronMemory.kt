package club.touchtech.openmemeband.protocol.omron

/** A measurement with the [bytes] that it came in, kept because nobody knows yet what all of them say. */
public class OmronRecord(
    /** Where the device keeps it, counted from zero. */
    public val place: Int,
    public val bytes: ByteArray,
    public val reading: OmronReading,
)

/** What was found for one person, from the oldest measurement to the newest one. */
public class OmronFound(
    public val records: List<OmronRecord>,
    /** How many were written there and can't be measurements. */
    public val broken: Int,
    /** How many places the device didn't tell of. */
    public val unread: Int,
)

/**
 * Makes sense of the [places] of a person, in their order; null is one that couldn't be read. [shelf] is what the device says of them, null
 * when it wasn't understood.
 */
public fun OmronModel.find(shelf: OmronShelf?, places: List<ByteArray?>): OmronFound {
    val held = places.take(shelf?.holds ?: places.size)
    val written = held.withIndex().filter { (_, bytes) -> bytes != null && !empty(bytes) }
    val records = written.mapNotNull { (place, bytes) -> reading(bytes!!)?.let { OmronRecord(place, bytes, it) } }
    val newest = records.firstOrNull { it.place == shelf?.newest }
    // The place after the newest one is the oldest.
    val order = compareBy<OmronRecord>({ it.reading.at }, { (it.place - (newest?.place ?: -1) - 1).mod(kept) })
    return OmronFound(
        records = records.filterNot { newest != null && wasDeletedBefore(newest.reading, it.reading) }.sortedWith(order),
        broken = written.size - records.size,
        unread = held.count { it == null },
    )
}

/**
 * Deleting on a scale only takes it back to its first place and to number 1. So one that is older than the [newest] and has a higher number
 * is from before. The time alone wouldn't tell: the clock goes back when the batteries are changed.
 */
private fun wasDeletedBefore(newest: OmronReading, other: OmronReading): Boolean =
    newest is BodyReading && other is BodyReading && other.at < newest.at && (other.number - newest.number and 0xFFFF) in 1..0x7FFF
