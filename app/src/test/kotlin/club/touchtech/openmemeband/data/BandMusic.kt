package club.touchtech.openmemeband.data

import club.touchtech.openmemeband.protocol.features.Music

/**
 * What a made-up Band 10 shows of the phone's music. What it keeps and how its arc moves was read in the program of firmware 3.2.7
 * (docs/protocol/spec-weather-music-schedule.md §2). Nobody has watched it on a wrist yet.
 */
class BandMusic(private val send: (subtype: Int, body: (Fields) -> Unit) -> Unit) {
    /** What it was told last. A field that was left out is as it was before. */
    data class Song(val state: Int = 0, val volume: Int = 0, val title: String = "", val artist: String = "", val at: Int = 0, val length: Int = 0) {
        val playing: Boolean get() = state == 1

        /** How much is over, from 0 to 1, [seconds] after it was told: the band says no time, and moves its arc to the end by itself in the seconds that are left. */
        fun over(seconds: Double): Double = if (length == 0) 0.0 else ((at + if (playing) seconds else 0.0) / length).coerceIn(0.0, 1.0)
    }

    @Volatile var song = Song()
        private set

    /** Takes a 18/1. */
    fun take(r: Message) {
        val info = r.message(20)!!.message(1)!!
        song = Song(
            info.int(1)!!, info.int(2) ?: song.volume, info.text(4) ?: song.title, info.text(5) ?: song.artist, info.int(6) ?: song.at, info.int(7) ?: song.length,
        )
    }

    /** Its music page opens, and asks what plays. */
    fun open() = send(0) {}

    fun press(key: Int) = send(2) { it.message(20, Fields().message(2, Fields().int(1, key))) }

    /**
     * One press of its louder or its quieter: it asks for the level it was last told, 10 up or down, and for nothing at the end of the scale. Whether it
     * counts a second press from the first one isn't known, so here it doesn't.
     */
    fun turn(up: Boolean) {
        val level = (song.volume + if (up) 10 else -10).coerceIn(0, 100)
        if (level != song.volume) send(2) { it.message(20, Fields().message(2, Fields().int(1, Music.KEY_VOLUME).int(2, level))) }
    }
}
