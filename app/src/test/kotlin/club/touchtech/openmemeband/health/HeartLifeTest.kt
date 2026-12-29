package club.touchtech.openmemeband.health

import android.Manifest.permission.READ_CALENDAR
import android.Manifest.permission.READ_CALL_LOG
import android.Manifest.permission.READ_CONTACTS
import android.app.Application
import club.touchtech.openmemeband.data.PhoneCalendar
import club.touchtech.openmemeband.data.PhoneCalendar.Event
import club.touchtech.openmemeband.data.PhoneCalendar.Guest
import club.touchtech.openmemeband.data.PhoneCallLog
import club.touchtech.openmemeband.data.PhoneContacts
import club.touchtech.openmemeband.features.MomentSource
import club.touchtech.openmemeband.features.MomentSource.CALENDAR
import club.touchtech.openmemeband.features.MomentSource.CALLS
import club.touchtech.openmemeband.features.MomentSource.MESSAGES
import club.touchtech.openmemeband.features.MomentSource.PLACES
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.discovery.Habits.Answer
import club.touchtech.openmemeband.protocol.discovery.HeartMovers
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Call
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Message
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Played
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Used
import club.touchtech.openmemeband.protocol.discovery.LifeThing
import club.touchtech.openmemeband.protocol.discovery.LifeThing.Group
import club.touchtech.openmemeband.protocol.discovery.LifeThing.Kind
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What the phone knows of the days held against the pulse that the band gave of them. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class HeartLifeTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private lateinit var store: HealthStore
    private lateinit var log: MomentLog
    private lateinit var calendar: PhoneCalendar
    private lateinit var calls: PhoneCallLog

    @Before
    fun open() {
        app.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
        listOf("health.db", "moments.db").forEach(app::deleteDatabase)
        store = HealthStore(app)
        log = MomentLog(app)
        calendar = PhoneCalendar.setUp()
        calls = PhoneCallLog.setUp()
        PhoneContacts.setUp()
        shadowOf(app).grantPermissions(READ_CALENDAR, READ_CALL_LOG, READ_CONTACTS)
    }

    @After
    fun close() {
        store.close()
        log.close()
    }

    private fun at(time: String, back: Int): Long = today.minusDays(back.toLong()).atTime(LocalTime.parse(time)).atZone(zone).toEpochSecond()

    private fun span(back: Int, from: String, to: String) = Span(at(from, back), at(to, back))

    /**
     * The days from [back] days ago until yesterday, slept from eleven to seven and at 70 beats a minute but for the hours that one of the [faster] has, at 80.
     * On the days [awake] nobody knows when the night was.
     */
    private fun lived(back: Int = DAYS, faster: List<Span> = emptyList(), awake: Set<Int> = emptySet()) {
        for (day in back downTo 1) {
            if (day !in awake) {
                val night = Span(at("23:00", day + 1), at("07:00", day))
                store.putSleep(
                    HealthStore.Sleep(night.start, night.end, 0, 0, 8 * 60, 0, 0, null, 52, 96, false), listOf(HealthStore.Stage(night.start, night.end, SleepStage.LIGHT)), "sleep$day",
                )
            }
            store.putMinutes(0, (at("07:00", day) until at("23:00", day) step 60).map { MinuteSample(it, heartRate = if (faster.any { one -> it in one.start until one.end }) 80 else 70) })
        }
        store.notifyChanged()
    }

    private fun life(vararg sources: MomentSource) = HeartLife.of(app, store, log, sources.toSet(), zone)

    private fun HeartLife.kinds() = found.keys.mapTo(HashSet()) { it.kind }

    /** What is told of the only thing of this [kind]. */
    private fun HeartLife.one(kind: Kind) = found.entries.single { it.key.kind == kind }.value

    /** Every third day, how many days ago: on these there is something, so that there are days off and workdays both with and without it, whatever today is. */
    private val each = (3..DAYS step 3).toList()

    /** The meeting of these days, from ten to eleven. */
    private fun board() = each.map { span(it, "10:00", "11:00") }

    private fun visit(span: Span, place: Int) = log.writableDatabase.execSQL("INSERT INTO visits VALUES (?, ?, ?)", arrayOf<Any>(span.start, span.end, place))

    @Test
    fun `where what was noted can't be opened the calendar and the calls still tell`() {
        lived(faster = board())
        calendar.events += board().map { Event("Diretoria", it.start, it.end) }
        // For a test nothing is locked. A folder in its place is no file, whoever asks for it.
        assertTrue(File(app.getDatabasePath("moments.db"), "x").mkdirs())
        val life = life(*MomentSource.entries.toTypedArray())
        assertEquals(setOf(Kind.MEETING, Kind.MEETINGS), life.kinds())
        assertEquals(Answer.HIGHER, life.one(Kind.MEETING).answer)
    }

    @Test
    fun `the meeting that makes the heart beat faster is found, and the one that doesn't is told apart`() {
        lived(faster = board())
        calendar.events += board().map { Event("Diretoria", it.start, it.end, guests = listOf(Guest("chefe@example.com", "Chefe"))) }
        calendar.events += (2..DAYS step 3).map { Event("Almoço", at("12:00", it), at("13:00", it)) }
        val life = life(CALENDAR)
        val board = LifeThing(Kind.MEETING, "diretoria")
        assertEquals("Diretoria", life.names[board])
        assertEquals(Answer.HIGHER, life.found.getValue(board).answer)
        assertEquals(10.0, life.found.getValue(board).by!!.value, 0.2)
        assertEquals(DAYS / 3, life.found.getValue(board).days)
        assertEquals(Answer.HIGHER, life.one(Kind.MET).answer)
        assertEquals("Chefe", life.names[LifeThing(Kind.MET, "chefe")])
        assertEquals(Answer.ALIKE, life.found.getValue(LifeThing(Kind.MEETING, "almoço")).answer)

        val course = life.course(board)
        assertEquals(listOf(0.0, 0.0, 0.0, 0.0), course.before.map { it!!.value })
        assertEquals(listOf(10.0, 10.0, 10.0, 10.0), course.during.map { it!!.value })
        // That a meeting is one of all meetings goes without saying.
        assertEquals(listOf(LifeThing(Kind.MET, "chefe")), life.along(board).map { it.first })
    }

    @Test
    fun `what is always there with it but calms at other times isn't told as its reason`() {
        lived(faster = board())
        for (back in 1..DAYS) {
            if (back in each) {
                calendar.events += Event("Diretoria", at("10:00", back), at("11:00", back))
                log.played("com.music", Played(span(back, "10:00", "11:00"), "Marisa Monte"))
                log.message("com.chat", Message(at("10:10", back), "Bia"))
            }
            if (back % 3 != 1) for (hour in 14..18) {
                log.played("com.music", Played(span(back, "$hour:00", "$hour:50"), "Marisa Monte"))
                store.putMinutes(0, (at("$hour:00", back) until at("$hour:50", back) step 60).map { MinuteSample(it, heartRate = 60) })
            }
        }
        store.notifyChanged()
        val life = life(CALENDAR, MESSAGES, MomentSource.MUSIC)
        assertEquals(Answer.HIGHER, life.one(Kind.MEETING).answer)
        assertEquals(Answer.LOWER, life.one(Kind.ARTIST).answer)
        assertEquals(listOf(Kind.WROTE), life.along(LifeThing(Kind.MEETING, "diretoria")).map { it.first.kind })
    }

    @Test
    fun `each source brings its own, and only while it is on`() {
        lived()
        for (back in each) {
            calendar.events += Event("Aula", at("10:00", back), guests = listOf(Guest("ana@example.com", "Ana")))
            calls.calls += PhoneCallLog.Call(at("11:30", back), 300, "+5511987654321")
            log.call("com.chat", Call(span(back, "12:00", "12:10"), "Bia"))
            log.message("com.chat", Message(at("13:00", back), "Bia"))
            log.message("com.chat", Message(at("14:00", back), "Família", crowd = true))
            log.played("com.music", Played(span(back, "15:00", "15:20"), "Marisa Monte"))
            visit(Span(at("19:00", back + 1), at("08:00", back)), place = 1)
            visit(span(back, "16:00", "18:00"), place = 2)
        }
        log.used(each.map { Used(span(it, "20:00", "20:30"), "com.social") }, again = 0)

        assertEquals(emptySet<Kind>(), life().kinds())
        val of = mapOf(
            CALENDAR to setOf(Kind.MEETINGS, Kind.MEETING, Kind.MET),
            CALLS to setOf(Kind.CALLS, Kind.CALLED),
            MESSAGES to setOf(Kind.MESSAGES, Kind.WROTE, Kind.CHAT),
            MomentSource.MUSIC to setOf(Kind.MUSIC, Kind.ARTIST),
            MomentSource.APPS to setOf(Kind.APP),
            PLACES to setOf(Kind.OUT, Kind.PLACE),
        )
        for (source in MomentSource.entries) assertEquals("$source", of.getValue(source), life(source).kinds())
        val all = life(*MomentSource.entries.toTypedArray())
        assertEquals(of.values.flatten().toSet(), all.kinds())
        assertEquals("the calls of the phone and those of another app", setOf("+55 11 98765-4321", "bia"), all.found.keys.filter { it.kind == Kind.CALLED }.mapTo(HashSet()) { it.key })
        assertTrue("home is none of the things", all.found.keys.none { it == LifeThing(Kind.PLACE, "1") })
        assertEquals(all.found.mapValues { each.size }, all.found.mapValues { it.value.days })
    }

    @Test
    fun `only what the band has already given the pulse of`() {
        lived(back = 3)
        // The last reading is of yesterday at 22:59, and what a message brings goes on for 20 minutes.
        for (time in listOf("12:00", "22:40", "22:41")) log.message("com.chat", Message(at(time, 1), time))
        log.message("com.chat", Message(at("00:10", 0), "today"))
        assertEquals(setOf("12:00", "22:40"), life(MESSAGES).found.keys.filter { it.kind == Kind.WROTE }.mapTo(HashSet()) { it.key })
    }

    @Test
    fun `without a reading there is nothing to tell of`() {
        log.message("com.chat", Message(at("12:00", 1), "Ana"))
        calendar.events += Event("Aula", at("10:00", 1))
        assertEquals(emptyMap<LifeThing, Any>(), life(*MomentSource.entries.toTypedArray()).found)
    }

    @Test
    fun `what the person left out isn't there, neither alone nor with the others`() {
        lived(back = 8)
        for (back in 1..6) {
            for ((time, who) in listOf("12:00" to "Ana", "15:00" to "Bia")) log.message("com.chat", Message(at(time, back), who))
            calendar.events += Event("Aula", at("10:00", back), guests = listOf(Guest("ana@example.com", "Ana"), Guest("caio@example.com", "Caio")))
        }
        assertEquals(12, life(MESSAGES).one(Kind.MESSAGES).moments.size)
        log.leaveOut(MomentLog.LeftOut(Group.PERSON, "ana", "Ana"))
        val life = life(MESSAGES, CALENDAR)
        assertEquals(setOf("bia", "caio"), life.found.keys.filter { it.kind.group == Group.PERSON }.mapTo(HashSet()) { it.key })
        assertEquals(6, life.one(Kind.MESSAGES).moments.size)
        log.leaveOut(MomentLog.LeftOut(Group.MEETING, "aula", "Aula"))
        assertEquals(setOf(Kind.MESSAGES, Kind.WROTE), life(MESSAGES, CALENDAR).kinds())
    }

    @Test
    fun `it is only worked out again when there is something new in it`() {
        lived()
        for (back in each) log.message("com.chat", Message(at("12:00", back), "Ana"))
        val first = life(MESSAGES).found
        val asked = store.operations()
        assertEquals(first, life(MESSAGES).found)
        assertEquals("the second time from what was read", asked, store.operations())

        log.message("com.chat", Message(at("16:00", 1), "Bia"))
        val written = life(MESSAGES).found
        assertEquals("with one more message", first.keys + LifeThing(Kind.WROTE, "bia"), written.keys)
        assertEquals("the pulse is the same", asked, store.operations())

        // A day that was marked counts neither with nor without it.
        for (back in each.drop(1).take(3)) SleepDiaryStore.save(app, today.minusDays(back.toLong()).toEpochDay(), SleepDiaryStore.Entry(factors = setOf(SleepDiaryStore.Factor.ILLNESS.key)))
        assertEquals(written.getValue(LifeThing(Kind.MESSAGES)).days - 3, life(MESSAGES).one(Kind.MESSAGES).days)

        store.putMinutes(0, (at("12:00", each.first()) until at("12:20", each.first()) step 60).map { MinuteSample(it, heartRate = 100) })
        store.notifyChanged()
        val ana = life(MESSAGES).found.getValue(LifeThing(Kind.WROTE, "ana")).moments
        assertEquals("a new reading", listOf(100.0, 70.0), ana.take(2).map { it.pulse })
    }

    @Test
    fun `neither a morning whose night nobody knows nor a workout counts`() {
        lived(back = 12, awake = setOf(2))
        store.putWorkout(HealthStore.Workout(at("15:00", 1), at("16:00", 1), 0, 1, 1, 3_600, null, null, null, null, null, null, null, null, null, null, null, null), "workout")
        store.notifyChanged()
        for (back in 1..2) for (time in listOf("10:00", "13:00", "15:30", "16:30", "17:10")) log.message("com.chat", Message(at(time, back), "$time, $back"))
        val read = life(MESSAGES).found.filterKeys { it.kind == Kind.WROTE }.mapValues { it.value.moments.single().pulse }
        val none = read.filterValues { it == null }.keys.mapTo(HashSet()) { it.key }
        assertEquals("the morning of that day, the workout and the hour after it", setOf("10:00, 2", "15:30, 1", "16:30, 1"), none)
    }

    @Test
    fun `what the steps do to the pulse isn't put down to anything else`() {
        lived()
        for (back in each) {
            val walk = at("12:00", back) until at("12:40", back) step 60
            store.putMinutes(0, walk.map { MinuteSample(it, steps = 15, heartRate = 75) })
            log.message("com.chat", Message(at("12:10", back), "Ana"))
            log.message("com.chat", Message(at("12:10", back - 1), "Bia"))
        }
        store.notifyChanged()
        val life = life(MESSAGES)
        for (who in listOf("ana", "bia")) assertEquals(0.0, life.found.getValue(LifeThing(Kind.WROTE, who)).by!!.value, 1.0)
    }

    @Test
    fun `each kind of thing is looked at by itself, so that many of one hide none of another`() {
        lived()
        // On most days faster, and on some not. Luck brings that once in some fifty people: too often among 15 things, and not among two.
        val more = listOf(5, 14, -3, 8, 3, 14, -2, 7, 12, 2, 6, 4)
        for ((i, back) in each.withIndex()) {
            val from = at("12:00", back)
            store.putMinutes(0, (from until from + 1_200 step 60).map { MinuteSample(it, heartRate = 70 + more[i]) })
            log.message("com.chat", Message(from, "Ana"))
        }
        store.notifyChanged()
        val ana = LifeThing(Kind.WROTE, "ana")
        assertEquals(Answer.HIGHER, life(MESSAGES).found.getValue(ana).answer)
        log.used((8..21).filter { it != 12 }.flatMap { hour -> each.map { Used(span(it, "%02d:00".format(hour), "%02d:30".format(hour)), "app$hour") } }, again = 0)
        val all = life(MESSAGES, MomentSource.APPS).found
        assertEquals(13, all.keys.count { it.kind == Kind.APP })
        assertEquals(Answer.HIGHER, all.getValue(ana).answer)
    }

    @Test
    fun `a year back, and nothing older`() {
        val oldest = HeartMovers.WINDOW_DAYS
        for (back in listOf(oldest + 1, oldest, 1)) {
            store.putMinutes(0, (at("12:00", back) until at("14:00", back) step 60).map { MinuteSample(it, heartRate = 70) })
            calendar.events += Event("Aula $back", at("12:30", back), at("13:30", back))
            log.message("com.chat", Message(at("12:30", back), "Ana"))
        }
        store.notifyChanged()
        val life = life(CALENDAR, MESSAGES)
        assertEquals(listOf(at("12:30", 1), at("12:30", oldest)), life.one(Kind.MEETING).moments.map { it.span.start })
        assertEquals("older ones are asked neither of the calendar", 2, life.one(Kind.MEETINGS).moments.size)
    }

    private companion object {
        const val DAYS = 36
    }
}
