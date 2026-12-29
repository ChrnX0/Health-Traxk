package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Call
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Meeting
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Message
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Played
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Stay
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Used
import club.touchtech.openmemeband.protocol.discovery.LifeThing.Kind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** How what the phone knows of a day becomes the things that the pulse is held against. */
class LifeMomentsTest {
    private val end = 1_000_000L

    /** From one minute to another. */
    private fun span(from: Int, to: Int) = Span(from * 60L, to * 60L)

    private fun LifeMoments.of(kind: Kind, key: String = "") = things[LifeThing(kind, key)]

    @Test
    fun `a meeting counts for its title, for each of the others and among all of them`() {
        val told = LifeMoments.of(listOf(Meeting(span(60, 90), "  Budget  review ", listOf("Ana", "Bruno Lima"))), until = end)
        assertEquals(setOf(LifeThing(Kind.MEETINGS), LifeThing(Kind.MEETING, "budget review"), LifeThing(Kind.MET, "ana"), LifeThing(Kind.MET, "bruno lima")), told.things.keys)
        assertEquals(setOf(listOf(span(60, 90))), told.things.values.toSet())
        assertEquals("Budget review", told.names[LifeThing(Kind.MEETING, "budget review")])
        assertEquals("Bruno Lima", told.names[LifeThing(Kind.MET, "bruno lima")])
        assertNull(told.names[LifeThing(Kind.MEETINGS)])
    }

    @Test
    fun `the same meeting on two days is one thing, whatever date, hour or number is written after its name`() {
        val titles = listOf("Reunião de vendas", "reunião  de vendas", "Reunião de vendas 12/05", "Reunião de vendas - 19/05/2026", "Reunião de vendas (3)", "Reunião de vendas nº 4", "Reunião de vendas 10h30", "Reunião de vendas #7 12.05")
        val told = LifeMoments.of(titles.mapIndexed { i, title -> Meeting(span(i * 1440, i * 1440 + 30), title) }, until = end)
        assertEquals(setOf(LifeThing(Kind.MEETINGS), LifeThing(Kind.MEETING, "reunião de vendas")), told.things.keys)
        assertEquals(titles.size, told.of(Kind.MEETING, "reunião de vendas")!!.size)
        // What is left of these without the number would say nothing, or the number is what they are called by.
        for (whole in listOf("1:1", "12/05", "A 3", "Sala B12", "1:1 com Ana", "Q3")) assertEquals(whole, LifeMoments.withoutNumber(whole))
    }

    @Test
    fun `it is called as it was last written`() {
        val told = LifeMoments.of(messages = listOf(Message(100_000, "ANA PAULA"), Message(500_000, "Ana Paula"), Message(300_000, "~ana  paula")), until = end)
        assertEquals(mapOf(LifeThing(Kind.WROTE, "ana paula") to "Ana Paula"), told.names)
    }

    @Test
    fun `a number is the same one with other dashes and with marks that nobody sees`() {
        // As a phone writes it in its list of calls, and as an app does that marks which way it is read.
        val written = listOf("+55 11 98765-4321", "\u202A+55 11 98765\u20114321\u202C", "\u2066+55\u00A011\u00A098765\u20134321\u2069", "~\u200E+55 11 98765-4321")
        assertEquals(setOf("+55 11 98765-4321"), written.map(LifeMoments::keyOf).toSet())
        val told = LifeMoments.of(calls = listOf(Call(span(0, 10), written[1])), messages = listOf(Message(500_000, written[0])), until = end)
        assertEquals("+55 11 98765\u20114321", told.names.getValue(LifeThing(Kind.CALLED, "+55 11 98765-4321")))
        assertEquals("+55 11 98765-4321", told.names.getValue(LifeThing(Kind.WROTE, "+55 11 98765-4321")))
        // A heart is the same heart in black or in colour, and is still drawn as it was written.
        assertEquals(LifeMoments.keyOf("Ana \u2764"), LifeMoments.keyOf("Ana \u2764\uFE0F"))
        assertEquals(listOf("Ana \u2764\uFE0F"), LifeMoments.of(messages = listOf(Message(500_000, "Ana \u2764\uFE0F")), until = end).names.values.toList())
        assertEquals(setOf(LifeThing(Kind.MESSAGES)), LifeMoments.of(messages = listOf(Message(500_000, "\u200D")), until = end).things.keys)
    }

    @Test
    fun `a trip, a shift and what has no time or name are no meetings`() {
        val told = LifeMoments.of(listOf(Meeting(span(0, 481), "Trip"), Meeting(span(600, 600), "Reminder"), Meeting(span(700, 730), "  ")), until = end)
        assertEquals(mapOf(LifeThing(Kind.MEETINGS) to listOf(span(700, 730))), told.things)
        assertEquals(2, LifeMoments.of(listOf(Meeting(span(0, 480), "Course")), until = end).things.size)
    }

    @Test
    fun `one inside another is part of it`() {
        val told = LifeMoments.of(listOf(Meeting(span(0, 60), "Course"), Meeting(span(10, 20), "Pause"), Meeting(span(50, 80), "Talk")), until = end)
        assertEquals(listOf(span(0, 80)), told.of(Kind.MEETINGS))
        assertEquals(listOf(span(10, 20)), told.of(Kind.MEETING, "pause"))
    }

    @Test
    fun `with a crowd it is nobody's meeting`() {
        fun met(people: Int) = LifeMoments.of(listOf(Meeting(span(0, 60), "All hands", List(people) { "Person ${'a' + it}" })), until = end).things.keys.count { it.kind == Kind.MET }
        assertEquals(10, met(10))
        assertEquals(0, met(11))
    }

    @Test
    fun `a call goes on for five minutes in one's mind, with whom it was if that is known`() {
        val told = LifeMoments.of(calls = listOf(Call(span(10, 12), "Ana"), Call(span(100, 101), null), Call(span(200, 200), "Ana")), until = end)
        assertEquals(listOf(span(10, 17)), told.of(Kind.CALLED, "ana"))
        assertEquals(listOf(span(10, 17), span(100, 106)), told.of(Kind.CALLS))
        assertEquals(2, told.things.size)
    }

    @Test
    fun `messages count for twenty minutes, and those that follow each other are one moment`() {
        val told = LifeMoments.of(messages = listOf(0, 15, 34, 100).map { Message(it * 60L, "Ana") } + Message(40 * 60L, "Family", crowd = true), until = end)
        assertEquals(listOf(span(0, 54), span(100, 120)), told.of(Kind.WROTE, "ana"))
        assertEquals(listOf(span(40, 60)), told.of(Kind.CHAT, "family"))
        assertEquals(listOf(span(0, 60), span(100, 120)), told.of(Kind.MESSAGES))
    }

    @Test
    fun `a chat of several people called like a person isn't that person`() {
        val told = LifeMoments.of(messages = listOf(Message(0, "Ana"), Message(9_000, "Ana", crowd = true)), until = end)
        assertEquals(listOf(Span(0, 1200)), told.of(Kind.WROTE, "ana"))
        assertEquals(listOf(Span(9_000, 10_200)), told.of(Kind.CHAT, "ana"))
    }

    @Test
    fun `music counts from three minutes on, with its short pauses`() {
        val told = LifeMoments.of(played = listOf(Played(span(0, 2), "Caetano"), Played(span(6, 8), "Caetano"), Played(span(8, 10), "Gil"), Played(span(40, 45), null)), until = end)
        assertEquals(listOf(span(0, 8)), told.of(Kind.ARTIST, "caetano"))
        assertNull(told.of(Kind.ARTIST, "gil"))
        assertEquals(listOf(span(0, 10), span(40, 45)), told.of(Kind.MUSIC))
    }

    @Test
    fun `an app counts from five minutes on, by its own name`() {
        val told = LifeMoments.of(used = listOf(Used(span(0, 5), "com.Bank.App"), Used(span(20, 24), "com.Bank.App")), until = end)
        assertEquals(mapOf(LifeThing(Kind.APP, "com.Bank.App") to listOf(span(0, 5))), told.things)
    }

    @Test
    fun `anywhere but at home is out, and home itself is nothing`() {
        val stays = listOf(Stay(span(0, 480), 1), Stay(span(540, 1000), 2), Stay(span(1010, 1060), 3), Stay(span(1080, 1900), 1))
        val told = LifeMoments.of(stays = stays, home = 1, until = end)
        assertEquals(setOf(LifeThing(Kind.OUT), LifeThing(Kind.PLACE, "2"), LifeThing(Kind.PLACE, "3")), told.things.keys)
        assertEquals(listOf(span(540, 1000), span(1010, 1060)), told.of(Kind.OUT))
        // Where home isn't known yet nobody can tell who is out.
        assertEquals(setOf("1", "2", "3"), LifeMoments.of(stays = stays, until = end).things.keys.mapTo(HashSet()) { it.key })
    }

    @Test
    fun `of what is left out nothing is told, not even among the others`() {
        val out = setOf(
            LifeThing.Group.MEETING to "doctor", LifeThing.Group.PERSON to "ana", LifeThing.Group.ARTIST to "gil", LifeThing.Group.APP to "com.bank.app",
            LifeThing.Group.PLACE to "2",
        )
        fun told(leftOut: Set<Pair<LifeThing.Group, String>>) = LifeMoments.of(
            listOf(Meeting(span(0, 60), "Doctor 12/05", listOf("Bia")), Meeting(span(100, 160), "Lunch", listOf("~ANA", "Bia")), Meeting(span(200, 230), "Gil")),
            listOf(Call(span(300, 310), "Ana"), Call(span(400, 410), null)),
            listOf(Message(500 * 60L, "Ana"), Message(600 * 60L, "Ana ", crowd = true), Message(700 * 60L, "Bia")),
            listOf(Played(span(800, 810), "Gil"), Played(span(900, 910), null)),
            listOf(Used(span(1000, 1010), "com.bank.app"), Used(span(1100, 1110), "gil")),
            listOf(Stay(span(1200, 1300), 1), Stay(span(1400, 1500), 2), Stay(span(1600, 1700), 3)),
            home = 1, until = end, leftOut = leftOut,
        )
        val left = told(out)
        assertEquals(
            setOf(
                LifeThing(Kind.MEETINGS), LifeThing(Kind.MEETING, "lunch"), LifeThing(Kind.MEETING, "gil"), LifeThing(Kind.MET, "bia"), LifeThing(Kind.CALLS),
                LifeThing(Kind.MESSAGES), LifeThing(Kind.WROTE, "bia"), LifeThing(Kind.MUSIC), LifeThing(Kind.APP, "gil"), LifeThing(Kind.OUT), LifeThing(Kind.PLACE, "3"),
            ),
            left.things.keys,
        )
        assertEquals(listOf(span(100, 160), span(200, 230)), left.of(Kind.MEETINGS))
        assertEquals(listOf(span(100, 160)), left.of(Kind.MET, "bia"))
        assertEquals(listOf(span(400, 415)), left.of(Kind.CALLS))
        assertEquals(listOf(span(700, 720)), left.of(Kind.MESSAGES))
        assertEquals(listOf(span(900, 910)), left.of(Kind.MUSIC))
        assertEquals(listOf(span(1600, 1700)), left.of(Kind.OUT))
        assertEquals(out.mapTo(HashSet()) { it.second }, (told(emptySet()).things.keys - left.things.keys).mapTo(HashSet()) { it.key })
    }

    @Test
    fun `what still goes on waits until it is over`() {
        val meetings = listOf(Meeting(span(0, 60), "One"), Meeting(span(100, 160), "Two"))
        assertEquals(setOf("", "one"), LifeMoments.of(meetings, until = 159 * 60L).things.keys.mapTo(HashSet()) { it.key })
        assertEquals(setOf("", "one", "two"), LifeMoments.of(meetings, until = 160 * 60L).things.keys.mapTo(HashSet()) { it.key })
    }
}
