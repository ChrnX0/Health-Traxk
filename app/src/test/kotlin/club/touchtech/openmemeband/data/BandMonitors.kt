package club.touchtech.openmemeband.data

/**
 * What a Band 10 does with the settings of heart rate and blood oxygen, by the program of firmware 3.2.7. It goes through a write
 * field by field and stops at the first it can't use. Then it says no, still has what it went through, and the sensors hear of
 * none of it. Only the limits of a high heart rate were seen on a real one too (2026-12-23).
 */
object BandMonitors {
    val HIGH_LIMITS = listOf(100, 110, 120, 130, 140, 150)
    private val LOW_LIMITS = listOf(40, 45, 50)
    private val OXYGEN_LIMITS = listOf(80, 85, 90)

    /** Minutes between two measurements of heart rate; 0 is up to the band. */
    private val EVERY = listOf(0, 1, 10, 30)

    /** What the band has after a write, and whether it said yes. */
    class Kept(val ok: Boolean, val value: ByteArray)

    /** How it takes a write, given what it has, and what it tells when asked. */
    class Ways(val take: (has: Message, asked: Message) -> Kept, val tell: (has: Message) -> ByteArray)

    val heart = Ways(
        take = { has, asked -> Heart(has).let { Kept(it.take(asked), it.encode()) } },
        tell = { Heart(it).tell() },
    )
    val oxygen = Ways(
        take = { has, asked -> Oxygen(has).let { Kept(it.take(asked), it.encode()) } },
        tell = { Oxygen(it).tell() },
    )

    /** An alert and its limit. While it is off nobody looks at the limit that comes with it, and the old one stays. */
    private class Alert(on: Int?, limit: Int?, private val limits: List<Int>) {
        var on = on == 1
            private set
        var limit = limit ?: limits.first()
            private set

        /** False for a limit it can't use. The alert is on by then, with the old one. */
        fun take(on: Int?, limit: Int?): Boolean {
            this.on = on == 1
            if (!this.on) return true
            this.limit = limit?.takeIf { it in limits } ?: return false
            return true
        }
    }

    private class Heart(has: Message) {
        private var off = has.int(1) == 1
        private var every = has.int(2) ?: 0
        private val high = Alert(has.int(3), has.int(4), HIGH_LIMITS)
        private val low = Alert(has.message(8)?.int(1), has.message(8)?.int(2), LOW_LIMITS)
        private var sleep = has.bytes(5)
        private var rhythm = has.int(10)
        private var breathing = has.int(11)

        fun take(asked: Message): Boolean {
            off = asked.int(1) == 1
            if (!off) every = asked.int(2)?.takeIf { it in EVERY } ?: return false
            if (!high.take(asked.int(3), asked.int(4))) return false
            asked.message(8)?.let { if (!low.take(it.int(1), it.int(2))) return false }
            asked.int(10)?.let { rhythm = it }
            asked.bytes(5)?.let { sleep = it }
            asked.int(11)?.let { breathing = it }
            return true
        }

        private fun told() = Fields().bool(1, off).int(2, every).bool(3, high.on).int(4, high.limit).apply {
            sleep?.let { bytes(5, it) }
            message(8, Fields().bool(1, low.on).int(2, low.limit))
            breathing?.let { int(11, it) }
        }

        /** It never tells whether it checks for an irregular rhythm. */
        fun tell() = told().encode()

        fun encode() = told().apply { rhythm?.let { int(10, it) } }.encode()
    }

    private class Oxygen(has: Message) {
        private var allDay = has.int(2) == 2
        private val low = has.message(4).let { Alert(it?.int(1), it?.int(2), OXYGEN_LIMITS) }

        /** All day or never: it doesn't know "during sleep", and doesn't look at how often. */
        fun take(asked: Message): Boolean {
            allDay = asked.int(2) == 2
            return asked.message(4)?.let { low.take(it.int(1), it.int(2)) } ?: true
        }

        private fun told(limit: Int) = Fields().bool(1, true).int(2, if (allDay) 2 else 0).int(3, 0).message(4, Fields().bool(1, low.on).int(2, limit)).encode()

        fun tell() = told(if (low.on) low.limit else 0)

        fun encode() = told(low.limit)
    }
}
