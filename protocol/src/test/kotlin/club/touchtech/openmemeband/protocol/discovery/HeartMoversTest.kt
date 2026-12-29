package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.discovery.Habits.Answer
import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Position
import kotlin.math.abs
import kotlin.math.exp
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What goes along with a faster or a calmer heart, on made-up days. On those of real people it was measured apart: docs/motor-de-descobertas.md. */
class HeartMoversTest {
    /** Every Monday from 10:00 to 11:00. */
    private fun MadeUpPulse.mondays(start: String = "10:00", end: String = "11:00") = (0 until days step 7).map { span(it, start, end) }

    @Test
    fun `a meeting that raises the pulse does, and one that calms it does`() {
        for ((more, answer) in listOf(8.0 to Answer.HIGHER, -8.0 to Answer.LOWER)) {
            val life = MadeUpPulse(84)
            val found = life.raise(life.mondays(), more).of(life.mondays())
            assertEquals(answer, found.answer)
            assertEquals(12, found.days)
            val by = assertNotNull(found.by)
            assertEquals(more, by.value, 0.2)
            assertTrue(more in by.low..by.high && by.high - by.low < 3, "$by")
            assertEquals(12, by.nights)
        }
    }

    @Test
    fun `it is found among the days of a life that has odd ones, as large as it is`() {
        var found = 0
        val apart = List(20) { seed ->
            val life = MadeUpPulse(112, Random(seed))
            val told = life.raise(life.mondays(), 10.0).of(life.mondays())
            if (told.answer == Answer.HIGHER) found++
            told.by!!.value
        }
        assertTrue(found >= 16, "$found of 20")
        assertEquals(10.0, apart.average(), 0.8)
    }

    @Test
    fun `what is done at the hour of the highest pulse doesn't raise it`() {
        // From 14:30 to 15:30 the pulse of every day is 16 beats above that of the morning, and still rising just before.
        val life = MadeUpPulse(84)
        val found = life.of((0 until 84 step 7).map { life.span(it, "14:30", "15:30") })
        assertEquals(Answer.ALIKE, found.answer)
        assertEquals(0.0, found.by!!.value, 0.5)
    }

    @Test
    fun `luck alone hardly ever tells anything on a whole page`() {
        val pages = 60
        val wrong = (0 until pages).count { seed ->
            val chance = Random(500 + seed)
            val life = MadeUpPulse(90, Random(9000 + seed))
            val things = (0 until 20).associate { thing ->
                "$thing" to when (thing % 4) {
                    0 -> (thing / 4 until 90 step 7).map { day -> life.span(day, "%02d:00".format(9 + thing / 2), "%02d:00".format(10 + thing / 2)) }
                    1 -> List(40) { life.at(chance.nextInt(90), "08:00") + chance.nextInt(14 * 60) * 60L }.map { Span(it, it + 20 * 60) }
                    2 -> List(25) { life.at(chance.nextInt(90), "08:00") + chance.nextInt(14 * 60) * 60L }.map { Span(it, it + chance.nextInt(6, 45) * 60L) }
                    else -> List(15) { life.at(chance.nextInt(90), "09:00") + chance.nextInt(9 * 60) * 60L }.map { Span(it, it + chance.nextInt(60, 240) * 60L) }
                }
            }
            life.of(things) { it.toInt() % 4 }.values.any { it.answer == Answer.HIGHER || it.answer == Answer.LOWER }
        }
        assertTrue(wrong <= 6, "$wrong of $pages pages of 20 things that do nothing say that one does")
    }

    @Test
    fun `with four days nothing is told, with five it is`() {
        val life = MadeUpPulse(84)
        life.raise(life.mondays(), 20.0)
        val four = life.of(life.mondays().take(4))
        assertEquals(Answer.UNKNOWN, four.answer)
        assertNull(four.by)
        assertEquals(4, four.days)
        assertEquals(20.0, four.moments.first().by!!, 0.5, "each of them is told all the same")
        assertEquals(Answer.HIGHER, life.of(life.mondays().take(5)).answer)
    }

    @Test
    fun `twice on the same day is one day`() {
        val life = MadeUpPulse(28)
        val found = life.of(listOf(0, 2, 4).flatMap { listOf(life.span(it, "09:00", "09:30"), life.span(it, "16:00", "16:30")) })
        assertEquals(3, found.days)
        assertEquals(6, found.moments.size)
        assertNull(found.by)
    }

    @Test
    fun `a day counts by the minutes of its moments`() {
        val life = MadeUpPulse(84)
        val short = life.mondays("09:00", "09:20")
        val long = life.mondays("16:00", "17:00")
        life.raise(short, 12.0)
        assertEquals(12.0 / 4, life.of(short + long).by!!.value, 0.4, "20 minutes at 12 above and 60 at none")
    }

    @Test
    fun `days off are held against days off only`() {
        // At weekends the pulse of 10:00 is 10 lower, every weekend: a brunch on some of them isn't what makes it so.
        val life = MadeUpPulse(84)
        val weekend = (0 until 84).filter { it % 7 >= 5 }
        life.raise(weekend.map { life.span(it, "08:00", "13:00") }, -10.0)
        val found = life.of(weekend.filterIndexed { i, _ -> i % 3 == 0 }.map { life.span(it, "10:00", "11:00") })
        assertEquals(Answer.ALIKE, found.answer)
        assertEquals(0.0, found.by!!.value, 0.3)
    }

    @Test
    fun `what is there on every day of work can't be told, and says why`() {
        val life = MadeUpPulse(56)
        val found = life.of((0 until 56).filter { it % 7 < 5 }.map { life.span(it, "09:00", "18:00") })
        assertEquals(Answer.UNKNOWN, found.answer)
        assertNull(found.by)
        assertEquals(0, found.days)
        assertEquals(40, found.alone)
        assertTrue(found.moments.all { it.pulse != null && it.by == null && it.range == null && !it.counts })
    }

    @Test
    fun `its own minutes on the other days, and those right after them, don't say what is usual`() {
        // On three of the five days of work it raises the pulse, and for half an hour more. The two others tell how it is without it.
        val life = MadeUpPulse(84)
        val moments = (0 until 84).filter { it % 7 in listOf(0, 2, 4) }.map { life.span(it, "10:00", "11:00") }
        life.raise(moments, 9.0).raise(moments.map { Span(it.end, it.end + 1_800) }, 9.0)
        assertEquals(9.0, life.of(moments).by!!.value, 0.2)
        // One right after it every week doesn't look calm beside them.
        assertEquals(9.0, life.of((1 until 84 step 7).map { life.span(it, "11:00", "11:30") } + moments).by!!.value, 1.0)
    }

    @Test
    fun `a day that is odd from the morning on isn't put down to it`() {
        // A cold on four of the twelve Mondays: 15 beats more all day long.
        val life = MadeUpPulse(84)
        life.raise((0 until 84 step 21).map { life.span(it, "07:00", "23:00") }, 15.0)
        val found = life.of(life.mondays("16:00", "16:30"))
        val cold = found.moments.filter { it.by!! > 1 }
        assertEquals(4, cold.size)
        // 85 in 100 of the hour before it is still there right after it, and a little less half an hour later.
        assertTrue(cold.all { it.by!! in 2.0..5.0 }, "${cold.map { it.by }}")
        assertTrue(abs(found.by!!.value) < 1.5, "${found.by}")
    }

    @Test
    fun `what set the hour before apart and fades as it usually does leaves nothing to tell of the moment`() {
        val life = MadeUpPulse(84)
        val begins = life.at(77, "10:00")
        fun more(minute: Int, beats: Double) = life.raise(listOf(Span(begins + minute * 60L, begins + minute * 60L + 60)), beats)
        for (minute in -60 until 0) more(minute, 20.0)
        for (minute in 0 until 120) more(minute, 20 * 0.85 * exp(-(minute + 0.5) / 150))
        for (end in listOf("10:20", "11:00", "12:00")) assertEquals(0.0, life.of(life.mondays(end = end)).moments.first().by!!, 0.2, "until $end")
    }

    @Test
    fun `days marked as unusual count neither with nor without it`() {
        val life = MadeUpPulse(84)
        val ill = (0 until 84 step 7).take(6).map(life::date).toSet()
        life.raise(life.mondays().take(6), 30.0)
        val found = life.of(life.mondays(), ill)
        assertEquals(6, found.days)
        assertEquals(0.0, found.by!!.value, 0.3)
        assertEquals(listOf(true, false), found.moments.map { it.counts }.distinct(), "newest first")
        assertEquals(30.0, found.moments.last().by!!, 0.5, "but how each of them was is told")
        // Nor do they tell how an hour usually is.
        val tuesdays = (1 until 84 step 7).map { life.span(it, "10:00", "11:00") }
        assertEquals(0.0, life.of(tuesdays, ill).moments.first { it.counts }.by!!, 0.3)
    }

    @Test
    fun `a walk to the meeting isn't the meeting`() {
        val life = MadeUpPulse(84)
        life.walk(life.mondays().map { Span(it.start - 600, it.start) }, 100)
        // Of a walk at other times too, or nobody could tell what the steps of this person add.
        life.walk((0 until 84).filter { it % 3 == 1 }.map { life.span(it, "18:00", "18:30") }, 100)
        val found = life.of(life.mondays())
        assertEquals(0.0, found.by!!.value, 1.0)
        assertEquals(Answer.ALIKE, found.answer)
    }

    @Test
    fun `a moment off the wrist, asleep or in a workout says nothing`() {
        val life = MadeUpPulse(84)
        val moments = life.mondays()
        life.lose(moments[0]).train(moments[1])
        val found = life.of(moments + life.span(3, "02:00", "03:00"))
        assertEquals(10, found.days)
        assertEquals(3, found.moments.count { it.pulse == null && it.by == null && !it.counts })
        assertEquals(0, found.alone)
    }

    @Test
    fun `each moment has what was read in it and what is usual at its hour`() {
        val life = MadeUpPulse(84)
        val monday = life.mondays().last()
        life.raise(listOf(monday), 12.0)
        val told = life.of(life.mondays()).moments.first()
        assertEquals(monday, told.span)
        // The pulse of 10:00 to 11:00 is 67 on average, on every other day too.
        assertEquals(79.0, told.pulse!!, 0.6)
        assertEquals(12.0, told.by!!, 0.4)
        val range = assertNotNull(told.range)
        assertTrue(67.0 in range && range.endInclusive - range.start < 5, "$range")
        assertEquals(Position.ABOVE, told.position)
        assertEquals(Position.WITHIN, life.of(life.mondays()).moments[3].position)
    }

    @Test
    fun `a moment is above what is usual only where the two numbers on the page say so`() {
        // A page shows this range as "65 to 77 bpm", and beside it 64.45 as 64 and 77.55 as 78.
        fun moment(pulse: Double?, range: ClosedRange<Double>? = 64.4..77.6) = HeartMovers.Moment(Span(0, 600), pulse, 0.0, range, counts = true)
        assertEquals(65..77, moment(70.0).whole)
        assertEquals(
            listOf(Position.BELOW, Position.WITHIN, Position.WITHIN, Position.ABOVE),
            listOf(64.45, 64.6, 77.4, 77.55).map { moment(it).position },
        )
        assertEquals(listOf(null, null), listOf(moment(null), moment(70.0, range = null)).map { it.position })
    }

    @Test
    fun `about nine in ten common moments are within what is usual, however short`() {
        for (minutes in listOf(10, 30, 120)) {
            var within = 0
            var all = 0
            repeat(12) { seed ->
                val life = MadeUpPulse(90, Random(70 + seed))
                val chance = Random(seed)
                val found = life.of(List(60) { life.at(chance.nextInt(90), "08:30") + chance.nextInt(12 * 60) * 60L }.map { Span(it, it + minutes * 60L) })
                found.moments.mapNotNull { it.position }.let { of -> within += of.count { it == Position.WITHIN }; all += of.size }
            }
            assertTrue(within.toDouble() / all in 0.84..0.95, "$minutes minutes: $within of $all")
        }
    }

    @Test
    fun `those that touch are one, and one that goes on for days is one for each`() {
        val life = MadeUpPulse(84)
        val messages = listOf(life.span(0, "10:00", "10:20"), life.span(0, "10:12", "10:32"), life.span(0, "10:32", "10:52"), life.span(0, "11:30", "11:50"))
        assertEquals(listOf(life.span(0, "11:30", "11:50"), life.span(0, "10:00", "10:52")), life.of(messages).moments.map { it.span })
        val stay = life.of(listOf(Span(life.at(4, "18:00"), life.at(7, "09:00"))))
        assertEquals(listOf(life.span(7, "04:00", "09:00"), Span(life.at(6, "04:00"), life.at(7, "04:00")), Span(life.at(5, "04:00"), life.at(6, "04:00")), Span(life.at(4, "18:00"), life.at(5, "04:00"))), stay.moments.map { it.span })
        assertEquals(4, stay.days, "each held against days of its own kind")
    }

    @Test
    fun `a long moment is held against the other days hour by hour`() {
        // Of a stay from 8:00 to 18:00 only the hours until 11:00 were read, when the pulse is lower than later on.
        val life = MadeUpPulse(84)
        val stays = (0 until 84 step 7).map { life.span(it, "08:00", "18:00") }
        stays.forEach { life.lose(Span(it.start + 3 * 3_600, it.end)) }
        assertEquals(0.0, life.of(stays).by!!.value, 0.5)
    }

    @Test
    fun `what luck brings among many things of one kind has to be surer than the only one of another`() {
        val life = MadeUpPulse(112, Random(3))
        val meeting = life.mondays()
        life.raise(meeting, 4.5)
        val chance = Random(4)
        val apps = (0 until 30).associate { app -> "app $app" to List(20) { life.at(chance.nextInt(112), "08:00") + chance.nextInt(14 * 60) * 60L }.map { Span(it, it + 900) } }
        val alone = life.of(apps + ("meeting" to meeting)) { it.take(3) }.getValue("meeting")
        val among = life.of(apps + ("meeting" to meeting)) { null }.getValue("meeting")
        assertEquals(alone.by, among.by)
        assertEquals(Answer.HIGHER, alone.answer)
        assertEquals(Answer.UNKNOWN, among.answer)
    }

    @Test
    fun `nothing read, nothing there, and what lies outside of what was read`() {
        val life = MadeUpPulse(30)
        assertEquals(HeartMovers.Found(Answer.UNKNOWN, null, 0, 0, emptyList()), life.of(emptyList()))
        assertEquals(emptyList(), life.of(listOf(life.span(-20, "10:00", "11:00"), life.span(40, "10:00", "11:00"))).moments)
        val nothing = PulseWithoutSteps.of(club.touchtech.openmemeband.protocol.activity.HeartRates.of(emptyList()), emptyList(), emptyList(), emptyList(), life.zone)
        assertEquals(emptyList(), HeartMovers.of(nothing, mapOf(1 to life.mondays()), emptySet(), life.calendar) { null }.getValue(1).moments)
        assertEquals(emptyMap(), HeartMovers.of(nothing, emptyMap<Int, List<Span>>(), emptySet(), life.calendar) { null })
        assertTrue(HeartMovers.course(nothing, life.mondays(), emptySet(), life.calendar).let { it.before + it.during + it.after }.all { it == null })
    }

    @Test
    fun `the course tells when it begins and how long it lasts`() {
        val life = MadeUpPulse(84)
        life.raise(life.mondays().map { Span(it.start - 900, it.start) }, 4.0).raise(life.mondays(), 10.0).raise(life.mondays().map { Span(it.end, it.end + 1_800) }, 6.0)
        val course = life.course(life.mondays())
        assertEquals(60, course.minutes)
        assertEquals(listOf(4, 4, 4), listOf(course.before.size, course.during.size, course.after.size))
        fun List<Estimate?>.told() = map { it!!.value }
        listOf(0.0, 0.0, 0.0, 4.0).zip(course.before.told()).forEach { (more, told) -> assertEquals(more, told, 0.6) }
        course.during.told().forEach { assertEquals(10.0, it, 0.6) }
        listOf(6.0, 6.0, 0.0, 0.0).zip(course.after.told()).forEach { (more, told) -> assertEquals(more, told, 0.6) }
    }

    @Test
    fun `the course of moments of any length has its beginning and its end in place`() {
        val life = MadeUpPulse(84)
        // Longer each week. The first half raises the pulse, the second doesn't.
        val moments = (0 until 12).map { week -> life.at(week * 7, "10:00").let { Span(it, it + (30 + 10 * week) * 60L) } }
        life.raise(moments.map { Span(it.start, it.start + it.seconds / 2) }, 10.0)
        val course = life.course(moments)
        assertEquals(90, course.minutes)
        assertEquals(6, course.during.size)
        assertEquals(listOf(10, 10, 10, 0, 0, 0), course.during.map { (it!!.value / 10).let(Math::round).toInt() * 10 })
    }

    @Test
    fun `the next one within the hour after it is no part of that hour`() {
        val life = MadeUpPulse(84)
        val next = life.mondays("11:20", "11:50")
        val course = life.raise(next, 20.0).course(life.mondays() + next)
        (course.before + course.after).forEach { assertEquals(0.0, it!!.value, 0.5) }
    }

    @Test
    fun `read only every ten or thirty minutes, it is told as large as it is`() {
        for (every in listOf(5, 10, 30)) {
            val life = MadeUpPulse(84)
            val chance = Random(every)
            // At any minute: the reading of before it often stands for its first minutes too, and the one after it for its last.
            val messages = (0 until 84 step 2).map { life.at(it, "08:00") + chance.nextInt(13 * 60) * 60L }.map { Span(it, it + 1_200) }
            val found = life.raise(messages, 10.0).of(messages, every = every)
            assertEquals(Answer.HIGHER, found.answer)
            assertEquals(10.0, found.by!!.value, 0.5, "every $every")
            val read = messages.filter { one -> (one.start until one.end step 60).any { (it - life.at(0, "00:00")) / 60 % every == 0L } }
            assertEquals(read.asReversed(), found.moments.filter { it.pulse != null }.map { it.span }, "the others are between two readings")
            assertEquals(read.size, found.days)
            assertEquals(0, found.alone)
        }
    }

    @Test
    fun `what was read right before or after it is no part of it, nor the other way round`() {
        val life = MadeUpPulse(84)
        // Read at 9:30, at 10:00, in it at 10:30, at 11:00 and at 11:30.
        val moments = life.mondays("10:05", "10:35")
        val course = life.raise(moments, 12.0).course(moments, every = 30)
        fun List<Estimate?>.told() = map { it?.value?.let(Math::round)?.toInt() }
        assertEquals(listOf(null, 0, null, 0), course.before.told())
        assertEquals(listOf(null, 12), course.during.told())
        assertEquals(listOf(null, 0, null, 0), course.after.told())
    }

    @Test
    fun `nor does it say how the minutes that it stands for usually are`() {
        val life = MadeUpPulse(84)
        // On two days of the week the reading of 10:30 is one of it, and stands for 10:16 and on. On Mondays it is over before.
        val high = (0 until 84).filter { it % 7 == 1 || it % 7 == 3 }.map { life.span(it, "10:20", "10:40") }
        val mondays = life.mondays("09:50", "10:15")
        val told = life.raise(high, 40.0).of(high + mondays, every = 30).moments.filter { it.span in mondays }
        assertEquals(12, told.size)
        told.forEach { assertEquals(0.0, it.by!!, 0.5) }
    }

    @Test
    fun `the other days tell how its minutes usually are, wherever in the hour they were read`() {
        val life = MadeUpPulse(84)
        // Five minutes on Sundays, and only one in six of the other days off has a reading in those very minutes.
        val short = (6 until 84 step 7).map { life.span(it, "10:%02d".format(it * 5 % 30), "10:%02d".format(it * 5 % 30 + 5)) }
        val found = HeartMovers.of(life.pulse(30) { it * 7 }, mapOf(1 to short), emptySet(), life.calendar) { null }.getValue(1)
        val read = found.moments.filter { it.pulse != null }
        assertTrue(read.isNotEmpty() && read.size < 12, "${read.size}")
        read.forEach { assertEquals(0.0, it.by!!, 0.5) }
    }

    @Test
    fun `what else was there in half of its moments or more`() {
        val life = MadeUpPulse(84)
        val meetings = life.mondays()
        val things = mapOf(
            "meeting" to meetings,
            "coffee" to meetings.take(9).map { Span(it.start - 600, it.start + 600) },
            "messages" to meetings.take(6).map { Span(it.start + 1_200, it.start + 2_400) },
            "a minute" to meetings.map { Span(it.start, it.start + 60) },
            "seldom" to meetings.take(5),
            "after" to meetings.map { Span(it.end, it.end + 3_600) },
        )
        assertEquals(listOf("coffee" to 0.75, "messages" to 0.5), life.along(things, "meeting"))
        assertEquals("meeting" to 1.0, life.along(things, "messages").first())
        assertEquals(emptyList(), life.along(mapOf("it" to emptyList(), "other" to meetings), "it"))
    }

    @Test
    fun `short pieces of something else add up, and of a short moment half is enough`() {
        val life = MadeUpPulse(84)
        val meetings = life.mondays()
        // Three looks of two minutes each.
        val looks = meetings.flatMap { m -> List(3) { Span(m.start + it * 1_200, m.start + it * 1_200 + 120) } }
        assertEquals(listOf("looks" to 1.0), life.along(mapOf("meeting" to meetings, "looks" to looks), "meeting"))
        val calls = meetings.map { Span(it.start, it.start + 360) }
        fun first(minutes: Int) = calls.map { Span(it.start, it.start + minutes * 60) }
        assertEquals(listOf("half" to 1.0), life.along(mapOf("call" to calls, "half" to first(3), "less" to first(2)), "call"))
    }

    @Test
    fun `what is there at that hour on the other days too makes no difference between them`() {
        val life = MadeUpPulse(84)
        val meetings = life.mondays()
        fun mornings(vararg on: Int) = (0 until 84).filter { it % 7 in on }.map { life.span(it, "08:00", "12:00") }
        val things = mapOf(
            "meeting" to meetings,
            // On every workday, on four of the five, and on the day of the meeting and one more.
            "office" to mornings(0, 1, 2, 3, 4),
            "radio" to mornings(0, 1, 2, 3),
            "music" to mornings(0, 1),
            // A workday isn't held against days off, whatever there is on them.
            "friend" to mornings(0, 5, 6),
        )
        assertEquals(listOf("music" to 1.0, "friend" to 1.0), life.along(things, "meeting"))
    }

    @Test
    fun `only the moments that something is told of say what else was there`() {
        val life = MadeUpPulse(84)
        val meetings = life.mondays()
        val things = mapOf("meeting" to meetings, "then" to meetings.take(8), "now" to meetings.drop(8))
        assertEquals("then", life.along(things, "meeting").single().first)
        // Those with somebody else were in days marked as unusual, or the band was off in them.
        assertEquals(listOf("now" to 1.0), life.along(things, "meeting", unusual = (0 until 8).mapTo(HashSet()) { life.date(it * 7) }))
        meetings.take(8).forEach { life.lose(it) }
        assertEquals(listOf("now" to 1.0), life.along(things, "meeting"))
    }

    @Test
    fun `a difference may be due to what else makes the same one, or to what nobody can tell of yet`() {
        fun found(answer: Answer) = HeartMovers.Found(answer, null, 0, 0, emptyList())
        for (own in Answer.entries) {
            val due = Answer.entries.filter { found(own).mayBeDueTo(found(it)) }.toSet()
            val told = own == Answer.HIGHER || own == Answer.LOWER
            assertEquals(told, found(own).told)
            assertEquals(if (told) setOf(own, Answer.UNKNOWN) else emptySet(), due)
        }
    }
}
