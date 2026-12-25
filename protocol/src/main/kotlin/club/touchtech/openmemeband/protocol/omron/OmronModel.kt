package club.touchtech.openmemeband.protocol.omron

import java.time.LocalDateTime

/**
 * What a device says of the places that it keeps for one person.
 *
 * [newest] is the place of the last measurement, null when there is none. [holds] is how many places, from the first on, may hold one: what
 * is still written after them was deleted on the device, by whoever used it before.
 */
public data class OmronShelf(val newest: Int?, val holds: Int)

/**
 * The two devices that this app reads, and where each one keeps what it measured. Once its places are full, a device writes over the oldest
 * one.
 */
public enum class OmronModel(
    /** What Omron calls it, the same in every language. */
    public val code: String,
    /** How many people it tells apart. */
    public val people: Int,
    /** How many measurements it keeps for each of them. */
    public val kept: Int,
    /** How many bytes each of them takes. */
    public val recordSize: Int,
    /** How many of them fit in one message. */
    private val atOnce: Int,
    private val starts: List<Int>,
    /** Where it says how many there are. */
    public val index: OmronBlock,
    /** Where its clock is, for the one where somebody has found it. */
    public val clock: OmronBlock?,
) {
    /** The HBF-222T, which has other names in some countries: VIVA, BCM-500. */
    SCALE("HBF-222T", 4, 30, 32, 1, listOf(0x02C0, 0x06A0, 0x0A80, 0x0E60), OmronBlock(0x01A0, 8), null),

    /** The HEM-6232T: RS7 Intelli IT, BP4350. */
    PRESSURE("HEM-6232T", 2, 100, 14, 3, listOf(0x02E8, 0x0860), OmronBlock(0x0260, 16), OmronBlock(0x028C, 16)),
    ;

    /** The first [places] of a [person], both counted from zero. A measurement is never parted between two of these. */
    public fun blocks(person: Int, places: Int = kept): List<OmronBlock> =
        (0 until places).chunked(atOnce).map { OmronBlock(starts[person] + it.first() * recordSize, it.size * recordSize) }

    /** Null for a record that isn't one, because it was cut or spoiled. */
    public fun reading(record: ByteArray): OmronReading? = when (this) {
        SCALE -> bodyReading(record)
        PRESSURE -> pressureReading(record)
    }

    /** Whether nothing was ever written there. */
    public fun empty(record: ByteArray): Boolean = record.all { it == 0xFF.toByte() } || record.all { it == 0.toByte() }

    /** What it says of each person's places. Null when it says nothing that can be understood. */
    public fun shelves(bytes: ByteArray): List<OmronShelf>? {
        if (bytes.size < index.size || bytes.all { it == 0xFF.toByte() }) return null
        return (0 until people).map { person -> if (this == SCALE) scaleShelf(bytes.at(person)) else pressureShelf(bytes.word(2 * person), bytes.word(8 + 4 * person)) }
    }

    /** One bit says whether the others are even in number, so 0x80 can't be a place: it is what stands there when nothing is kept. */
    private fun scaleShelf(byte: Int) = if (byte == 0x80) NONE else OmronShelf(before(byte and 0x3F), kept)

    /** The place that comes next, and how many the person has measured since the beginning. */
    private fun pressureShelf(cursor: Int, counted: Int): OmronShelf {
        val next = cursor and 0xFF
        // The next place is the first one both when nothing is kept and when the last place was just written.
        if (next == 0 && (counted == 0 || counted % kept != 0)) return NONE
        return OmronShelf(before(next), if (counted == next) next else kept)
    }

    private fun before(next: Int) = (next + kept - 1) % kept

    /** The time on its [clock]. */
    public fun time(bytes: ByteArray): LocalDateTime? = if (this == PRESSURE) pressureClock(bytes) else null

    public companion object {
        private val NONE = OmronShelf(null, 0)

        /**
         * The device that goes by this [name]. Before the phone knows it, a device calls itself "BLEsmart_" and a number, in which the first
         * four digits tell a scale from a monitor; after that it goes by the name of its model or of its shop.
         */
        public fun named(name: String?): OmronModel? {
            val name = name?.trim()?.uppercase() ?: return null
            return when {
                SCALES.any(name::startsWith) -> SCALE
                MONITORS.any(name::startsWith) -> PRESSURE
                else -> null
            }
        }

        /** Whether it is a device of the same maker with its memory laid out in some other way. */
        public fun isAnother(name: String): Boolean = named(name) == null && ANOTHER.containsMatchIn(name.trim().uppercase())

        private val SCALES = listOf("BLESMART_0001", "HBF-222T", "VIVA", "OMRON VIVA", "BCM-500", "OMRON BCM-500")
        private val MONITORS = listOf("BLESMART_0000", "HEM-6232T", "HEM-6233T", "BP4350", "RS7 INTELLI IT", "WRIST BLOOD PRESSURE MONITOR")
        private val ANOTHER = Regex("^(HEM|HBF|HN|BCM|BP)-?\\d")
    }
}

/** What a device calls out to whoever is near, under the number of its maker. */
public data class OmronCall(
    /** Its "P" is blinking. */
    val waitsForApp: Boolean,
    val clockSet: Boolean,
    /** How many people it knows. */
    val people: Int,
) {
    public companion object {
        /** Omron's number among the makers of Bluetooth devices. */
        public const val MAKER: Int = 0x020E

        /** Null for a call in a form that nobody has described. */
        public fun of(bytes: ByteArray): OmronCall? {
            if (bytes.size < 2 || bytes.at(0) !in FORMS) return null
            val said = bytes.at(1)
            return OmronCall(waitsForApp = said and 8 != 0, clockSet = said and 4 == 0, people = said and 3)
        }

        private val FORMS = setOf(1, 2, 3, 6, 8, 9)
    }
}

private fun ByteArray.word(at: Int) = at(at) shl 8 or at(at + 1)
