package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.discovery.AppsInFront.Change
import club.touchtech.openmemeband.protocol.discovery.AppsInFront.What.DARK
import club.touchtech.openmemeband.protocol.discovery.AppsInFront.What.GONE
import club.touchtech.openmemeband.protocol.discovery.AppsInFront.What.SHOWN
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Used
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** How long an app was in front, out of the changes that Android notes. */
class AppsInFrontTest {
    private fun shown(at: Int, app: String, page: String = "one") = Change(at.toLong(), app, SHOWN, page)
    private fun gone(at: Int, app: String, page: String = "one") = Change(at.toLong(), app, GONE, page)
    private fun dark(at: Int) = Change(at.toLong(), null, DARK)
    private fun used(from: Int, to: Int, app: String) = Used(Span(from.toLong(), to.toLong()), app)

    private fun read(vararg changes: Change, until: Int = 100_000) = AppsInFront.of(changes.toList(), until.toLong())

    @Test
    fun `an app is in front until another one, another page or the dark`() {
        assertEquals(listOf(used(0, 400, "a"), used(400, 900, "b")), read(shown(0, "a"), shown(400, "b"), gone(401, "a"), gone(900, "b")).used)
        assertEquals(listOf(used(0, 300, "a")), read(shown(0, "a"), dark(300), gone(310, "a")).used)
    }

    @Test
    fun `its own pages follow each other without a break`() {
        assertEquals(listOf(used(0, 600, "a")), read(shown(0, "a"), gone(200, "a"), shown(200, "a", "two"), gone(600, "a", "two")).used)
        // The one that went may be told of late.
        assertEquals(listOf(used(0, 600, "a")), read(shown(0, "a"), shown(350, "a", "two"), gone(351, "a"), gone(600, "a", "two")).used)
    }

    @Test
    fun `a look at something else doesn't end it, and a longer one does`() {
        assertEquals(listOf(used(0, 760, "a")), read(shown(0, "a"), shown(400, "b"), shown(460, "a"), dark(760)).used)
        assertEquals(listOf(used(0, 400, "a"), used(461, 800, "a")), read(shown(0, "a"), shown(400, "b"), shown(461, "a"), dark(800)).used)
    }

    @Test
    fun `less than five minutes is a look`() {
        assertEquals(emptyList(), read(shown(0, "a"), dark(299)).used)
        assertEquals(1, read(shown(0, "a"), dark(300)).used.size)
    }

    @Test
    fun `what is still in front, or was a moment ago, is read again the next time`() {
        val open = read(shown(0, "a"), dark(400), shown(1_000, "b"), until = 2_000)
        assertEquals(listOf(used(0, 400, "a")), open.used)
        assertEquals(1_000, open.again)
        assertEquals(1_000, read(shown(1_000, "b"), dark(1_960), until = 2_000).again)
        assertEquals(2_000, read(shown(1_000, "b"), dark(1_900), until = 2_000).again)
        assertEquals(700, read(until = 700).again)
    }

    @Test
    fun `read in pieces it is what it is read at once`() {
        repeat(200) { seed ->
            val chance = Random(seed)
            var at = 0
            val changes = List(120) {
                at += chance.nextInt(0, 300)
                val app = "app${chance.nextInt(4)}"
                when (chance.nextInt(10)) {
                    0, 1 -> dark(at)
                    2, 3 -> gone(at, app)
                    else -> shown(at, app)
                }
            } + dark(at + 1)
            val end = at + 1_000L
            val pieces = LinkedHashMap<Pair<Long, String>, Used>()
            var from = 0L
            var until = 0L
            while (until < end) {
                until = minOf(end, until + chance.nextInt(1, 4_000))
                val part = AppsInFront.of(changes.filter { it.at in from until until }, until)
                part.used.forEach { pieces[it.span.start to it.app] = it }
                assertTrue(part.again in from..until, "$seed: ${part.again} of $from to $until")
                from = part.again
            }
            val whole = AppsInFront.of(changes, end).used
            assertEquals(whole.sortedBy { it.app + it.span.start }, pieces.values.sortedBy { it.app + it.span.start }, "seed $seed")
        }
    }
}
