package club.touchtech.openmemeband.data

/**
 * What makes a notice a live one, as the program of firmware 3.2.7 reads it (docs/protocol/spec-notifications-calls-find.md §1.9). It
 * takes some parts without looking whether they came: a message without them breaks the simulated band, and so the test that sent it.
 */
class LiveCard private constructor(val title: String, val text: String, val note: String?, val percent: Int?, val quiet: Boolean) {
    override fun toString() = listOfNotNull(title, text, note, percent?.let { "bar at $it" }, "quiet".takeIf { quiet }).joinToString(" | ")

    companion object {
        /** The layouts that have a line over a bar. The other two have two lines of text and nothing else. */
        private val WITH_BAR = 3..4

        fun read(live: Message): LiveCard {
            val layout = live.int(1)
            check(layout in 1..4) { "no layout $layout" }
            check(live.int(7) == null) { "an order number: what comes later with a smaller one would be ignored" }
            val note = live.message(4)
            val bar = live.message(5)
            if (layout in WITH_BAR) {
                check(note?.text(1) != null) { "layout $layout without the line over the bar, which the band reads all the same" }
                check(note?.bytes(2)?.firstOrNull() == 0xFF.toByte()) { "without a colour of its own that line is black on black" }
                check(bar != null) { "layout $layout without a bar: the hour has no place" }
            } else {
                check(note == null && bar == null) { "layout $layout shows neither the line nor the bar" }
            }
            return LiveCard(
                title = checkNotNull(live.message(2)?.text(1)) { "the band reads the title without looking" },
                text = checkNotNull(live.message(3)?.text(1)) { "the band reads the text without looking" },
                note = note?.text(1),
                percent = bar?.int(2),
                quiet = live.int(6) == 1,
            )
        }
    }
}
