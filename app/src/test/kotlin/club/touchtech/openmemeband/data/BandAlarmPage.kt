package club.touchtech.openmemeband.data

/**
 * What a made-up Band 10 shows while an alarm rings: one of its own or one of the phone's, for they share the page. What it does was
 * read in the program of firmware 3.2.7 (docs/protocol/spec-weather-music-schedule.md §3.5). No real band has been seen doing it yet.
 */
class BandAlarmPage(private val band: SimulatedBand) {
    /** An alarm that rings. [id] and [at] are what the phone sent with it; one of the band's own has neither. */
    class Ring(val id: Int?, val at: Int?)

    @Volatile var page: Ring? = null
        private set

    /** A band without this answers as to anything it doesn't know. */
    @Volatile var known = true

    /** How often it began to ring for the phone. */
    @Volatile var rings = 0
        private set

    /** Takes what the phone sends with a 17/16. */
    fun take(order: Message?) {
        if (!known) return band.send(17, 16, no = true) { it.int(SimulatedBand.STATUS, 1) }
        val alarm = order?.message(2) ?: return
        if (order.int(1) == 0) {
            rings++
            show(Ring(alarm.int(1), alarm.int(2)))
        } else {
            // It doesn't look at which alarm is over: one of its own goes too.
            page = null
        }
    }

    /** One of its own alarms begins to ring. */
    fun ringOwn() = show(Ring(null, null))

    private fun show(ring: Ring) {
        page = ring
        band.after(RINGS_MS) { if (page === ring) leave(LATER) }
    }

    /** "Desativado", the button that ends an alarm. */
    fun turnOff() = leave(OFF)

    /** "Adiar". */
    fun putOff() = leave(LATER)

    private fun leave(how: Int) {
        val ring = checkNotNull(page) { "nothing rings" }
        page = null
        val id = ring.id ?: return
        band.send(17, 16) { it.message(19, Fields().message(16, Fields().int(1, how).message(2, Fields().int(1, id).int(2, ring.at ?: 0)))) }
    }

    private companion object {
        const val OFF = 1
        const val LATER = 2

        /** With nobody touching it the band puts the alarm off by itself, and never rings again for it. */
        const val RINGS_MS = 60_000L
    }
}
