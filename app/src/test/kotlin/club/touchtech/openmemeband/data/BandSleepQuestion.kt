package club.touchtech.openmemeband.data

/**
 * The question a made-up Band 10 asks its wearer every day, whether to fill in the sleep diary, and at which times. How it keeps and tells
 * them was read in the program of firmware 3.2.7 (docs/protocol/spec-band-settings-extra.md §12). No real band has been seen doing it yet.
 */
class BandSleepQuestion {
    @Volatile var on = false

    /** Each an hour and a minute, in the order they came. */
    @Volatile var times = emptyList<Pair<Int, Int>>()

    /** 8/63. The times are told also while it doesn't ask. */
    internal fun told(): Fields = Fields().bool(1, on).also { all -> times.forEach { (hour, minute) -> all.message(2, Fields().int(1, hour).int(2, minute)) } }

    /** 8/69. New times count only together with an "on", and only as many as it has room for. */
    internal fun take(asked: Message) {
        on = asked.int(1) == 1
        val sent = asked.all(2).map(::Message)
        if (on && sent.size in 1..ROOM) times = sent.map { it.int(1)!! to it.int(2)!! }
    }

    private companion object {
        const val ROOM = 12
    }
}
