package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.RestTimesStore
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.health.TraxkNotes
import club.touchtech.openmemeband.health.WellbeingStore
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.protocol.activity.RestTimes
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.Incoming
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the Traxk band app gets from the phone, and where its notes end up. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class TraxkBandAppTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val band = FakeBandLink()
    private val apps = MutableStateFlow<List<BandApp>?>(listOf(BandApp(TraxkBandApp.APP, "Traxk", 1, true, byteArrayOf(1))))
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val link = BandAppLink(band, scope, apps)
    private val synced = MutableSharedFlow<Long>()
    private lateinit var store: HealthStore
    private lateinit var traxk: TraxkBandApp
    private val counts = MutableStateFlow(true)
    private var proofs = 0
    private var syncs = 0
    private var millis = System.currentTimeMillis()

    @Before
    fun open() {
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
        context.deleteDatabase("health.db")
        store = HealthStore(context)
        traxk = phone()
    }

    @After
    fun close() = store.close()

    private fun phone() = TraxkBandApp(context, link, scope, store, synced, counts, { proofs++ }, Dispatchers.Unconfined, clock = { millis }) { syncs++ }

    private fun fromBand(json: String) = link.onBand(Incoming.AppMessage(TraxkBandApp.APP, json.toByteArray()))

    private fun sent(kind: String): List<String> = band.sent.map { it.decodeToString() }.filter { "\"t\":\"$kind\"" in it }

    private val now = System.currentTimeMillis() / 1000

    // --- phone to band ---

    @Test
    fun `hello brings the settings and says when there is no night`() {
        fromBand("""{"t":"hello","v":1}""")
        assertEquals(1, sent("welcome").size)
        assertEquals(1, sent("cfg").size)
        assertEquals(1, sent("night").size)
        assertFalse("\"d\"" in sent("night").single())
        assertEquals(1, syncs)
        millis += 1_000
        // The app repeats hello until it hears welcome.
        fromBand("""{"t":"hello","v":1}""")
        assertEquals(1, sent("cfg").size)
        // Opened again later, it gets everything again.
        millis += 60_000
        fromBand("""{"t":"hello","v":1}""")
        assertEquals(2, sent("cfg").size)
    }

    @Test
    fun `opening it asks the band for a night that may not be over`() {
        store.putSleep(HealthStore.Sleep(now - 4 * 3600, now, 0, 0, 240, 0, 0, null, null, null, nap = false), emptyList(), "a")
        fromBand("""{"t":"hello","v":1}""")
        assertTrue("\"m\":240" in sent("night").single())
        assertEquals(1, syncs)
    }

    @Test
    fun `the last exercises go with their latest set and body weight has no load`() {
        val squat = StrengthLog.Exercise("Squat", listOf(StrengthLog.Entry(8, 60.0, 110), StrengthLog.Entry(6, 62.5, 120)))
        val pull = StrengthLog.Exercise("Pull-up", listOf(StrengthLog.Entry(10, null, 130)))
        StrengthLogStore.change(context, 100) { it.copy(exercises = listOf(squat, pull)) }
        val list = traxk.config().getJSONArray("x")
        assertEquals("Pull-up", list.getJSONObject(0).getString("n"))
        assertFalse(list.getJSONObject(0).has("w"))
        assertEquals(6, list.getJSONObject(1).getInt("r"))
        assertEquals(62.5, list.getJSONObject(1).getDouble("w"), 0.0)
    }

    @Test
    fun `a set from the band joins an exercise with a long name`() {
        val name = "Desenvolvimento com halteres sentado no banco inclinado"
        StrengthLogStore.change(context, now) { StrengthLog.add(it, name, StrengthLog.Entry(8, 20.0, now)) }
        val sent = traxk.config().getJSONArray("x").getJSONObject(0).getString("n")
        TraxkNotes.take(context, JSONArray("""[{"i":"1","k":"set","st":$now,"at":${now + 90},"x":"$sent","r":7}]"""), now + 90)
        assertEquals(2, StrengthLogStore.sessions(context).single().exercises.single().sets.size)
    }

    // --- the plan of the strength sessions, for a wrist app that can keep one ---

    private fun hello() = millis.also { millis += 60_000 }.let { fromBand("""{"t":"hello","v":2}""") }

    private fun ask(version: String, piece: Int) = fromBand("""{"t":"iron","v":"$version","k":$piece}""")

    private fun last(kind: String) = sent(kind).last().let { JSONObject(it.substring(it.indexOf("{\""))) }

    /** Exercise [name] done for a set [daysAgo], or just now. */
    private fun done(name: String, daysAgo: Int) = (now - daysAgo * 86_400L).let { at ->
        StrengthLogStore.change(context, at) { StrengthLog.add(it, name, StrengthLog.Entry(8, 60.0, at)) }
    }

    @Test
    fun `the wrist is told which plan there is and gets the pieces that it asks for`() {
        done("Squat", daysAgo = 2)
        hello()
        val cfg = last("cfg")
        assertFalse("the list is for an older one", cfg.has("x"))
        assertEquals(1, cfg.getInt("in"))
        assertEquals(emptyList<String>(), sent("iron"))
        ask(cfg.getString("iv"), 0)
        val piece = last("iron")
        assertEquals(cfg.getString("iv"), piece.getString("v"))
        assertEquals("Squat", piece.getJSONArray("x").getJSONObject(0).getString("n"))
        // Opened again with nothing new: the same plan, which the wrist has already.
        hello()
        assertEquals(cfg.getString("iv"), last("cfg").getString("iv"))
    }

    @Test
    fun `a plan with nothing in it is one too`() {
        hello()
        ask(last("cfg").getString("iv"), 0)
        assertEquals(RestTimes.USUAL_S, last("iron").getInt("p"))
        assertFalse(last("iron").has("x"))
    }

    @Test
    fun `a rest chosen on the phone is in the plan`() {
        done("Squat", daysAgo = 2)
        hello()
        val before = last("cfg").getString("iv")
        RestTimesStore.choose(context, "Squat", warmUp = false, seconds = 180)
        hello()
        assertNotEquals(before, last("cfg").getString("iv"))
        ask(last("cfg").getString("iv"), 0)
        assertEquals(180, last("iron").getInt("p"))
    }

    @Test
    fun `an old plan asked for again gets the version of the new one instead`() {
        done("Squat", daysAgo = 2)
        hello()
        val old = last("cfg").getString("iv")
        done("Row", daysAgo = 1)
        // Android closed the app in between: what was sent before isn't known any more.
        traxk = phone()
        ask(old, 0)
        assertEquals(emptyList<String>(), sent("iron"))
        assertEquals(2, sent("cfg").size)
        val new = last("cfg").getString("iv")
        assertNotEquals(old, new)
        ask(new, 0)
        assertEquals(1, sent("iron").size)
        ask(new, 7)
        assertEquals("a piece there isn't", 1, sent("iron").size)
    }

    @Test
    fun `the phone opened again after Android closed it still answers for the same plan`() {
        done("Squat", daysAgo = 2)
        hello()
        val version = last("cfg").getString("iv")
        traxk = phone()
        ask(version, 0)
        assertEquals(version, last("iron").getString("v"))
    }

    @Test
    fun `sets of a session that is over change the plan and the wrist is told, those of one under way don't`() {
        done("Squat", daysAgo = 2)
        hello()
        val before = last("cfg").getString("iv")
        fromBand("""{"t":"notes","e":[${notedSet(1, now - 60, now - 60)}]}""")
        assertEquals("the session goes on", 1, sent("cfg").size)
        val old = now - 86_400
        fromBand("""{"t":"notes","e":[${notedSet(2, old, old)}]}""")
        assertEquals(2, sent("cfg").size)
        assertNotEquals(before, last("cfg").getString("iv"))
        // Nothing changes in it with a note that was filed already.
        fromBand("""{"t":"notes","e":[${notedSet(2, old, old)}]}""")
        assertEquals(2, sent("cfg").size)
    }

    @Test
    fun `an older wrist app is only told of its exercises when it says hello`() {
        done("Squat", daysAgo = 2)
        fromBand("""{"t":"hello","v":1}""")
        assertEquals("Squat", last("cfg").getJSONArray("x").getJSONObject(0).getString("n"))
        assertFalse(last("cfg").has("iv"))
        fromBand("""{"t":"notes","e":[${notedSet(2, now - 86_400, now - 86_400)}]}""")
        assertEquals(1, sent("cfg").size)
    }

    @Test
    fun `an exercise whose name wouldn't come back whole isn't in the plan`() {
        done("Row", daysAgo = 2)
        done("Squat ".repeat(21).trim(), daysAgo = 1)
        hello()
        ask(last("cfg").getString("iv"), 0)
        assertEquals("""[{"n":"Row","s":[[8,60]]}]""", last("iron").getJSONArray("x").toString())
        assertEquals("[[[0,1]]]", last("iron").getJSONArray("q").toString())
    }

    @Test
    fun `a warm-up noted on the wrist is one in the log`() {
        take(listOf("""{"i":"1","k":"set","st":$now,"at":$now,"x":"Row","r":10,"w":20,"u":1}""", notedSet(2, now, now + 90)), now + 90)
        val sets = StrengthLogStore.sessions(context).single().exercises.single().sets
        assertEquals(listOf(true, false), sets.map { it.warmUp })
    }

    // --- the repetitions that the wrist counts ---

    @Test
    fun `the wrist counts unless that is switched off here, and hears of a change at once`() {
        done("Squat", daysAgo = 2)
        counts.value = false
        assertEquals("nobody has opened it since the phone began", emptyList<String>(), sent("cfg"))
        hello()
        assertFalse(last("cfg").getBoolean("c"))
        val plan = last("cfg").getString("iv")
        millis += 3 * 3600_000 // in the middle of a long workout
        counts.value = true
        assertEquals(2, sent("cfg").size)
        assertFalse("it is what one does that was told nothing: ${last("cfg")}", last("cfg").has("c"))
        assertEquals("the same plan, or it would be asked for again", plan, last("cfg").getString("iv"))
        counts.value = false
        assertFalse(last("cfg").getBoolean("c"))
    }

    @Test
    fun `a set that came with the wrist's own count shows that it can count, and is kept as it was confirmed`() {
        fromBand("""{"t":"notes","e":[{"i":"1","k":"mood","m":"a","at":$now,"v":4,"c":3},${notedSet(2, now - 600, now - 500)}]}""")
        assertEquals(0, proofs)
        fromBand("""{"t":"notes","e":[{"i":"3","k":"set","st":${now - 600},"at":${now - 300},"x":"Row","r":9,"from":${now - 340},"to":${now - 310},"c":8}]}""")
        assertEquals(1, proofs)
        assertEquals(listOf(8, 9), StrengthLogStore.sessions(context).single().exercises.single().sets.map { it.reps })
        fromBand("""{"t":"notes","e":[{"i":"4","k":"set","st":${now - 600},"at":${now - 100},"x":"Row","r":9,"from":${now - 140},"to":${now - 110},"c":9}]}""")
        assertTrue(traxk.report().single(), "2 sets counted on the wrist, 1 of them as confirmed" in traxk.report().single())
    }

    @Test
    fun `the rest after a set counted on the wrist is from when its movement ended`() {
        // Closed 40 s after the arm stopped. The next one says an end that can't be its own, after it was closed.
        fromBand("""{"t":"notes","e":[{"i":"1","k":"set","st":${now - 600},"at":${now - 300},"x":"Row","r":9,"from":${now - 370},"to":${now - 340},"c":9},{"i":"2","k":"set","st":${now - 600},"at":${now - 200},"x":"Row","r":9,"to":${now - 100},"c":9}]}""")
        val session = StrengthLogStore.sessions(context).single()
        assertEquals(listOf(now - 340, null), session.exercises.single().sets.map { it.stopped })
        assertEquals(mapOf(now - 200 to 140), StrengthLog.rests(session))
    }

    @Test
    fun `the log tells how each set was counted, without what was lifted`() {
        fun lines() = LogBook.tail.value.filter { "Traxk: a set" in it }.map { it.substringAfter("Traxk: ") }
        val before = lines().size
        fromBand("""{"t":"notes","e":[{"i":"1","k":"set","st":${now - 600},"at":${now - 500},"x":"Row","r":10,"w":57.5,"c":12,"hz":50},{"i":"2","k":"set","st":${now - 600},"at":${now - 400},"x":"Row","r":8,"hz":17,"no":"gap"}]}""")
        // Without a reading rate nobody listened, and there is nothing to say; a reason that isn't one of ours isn't copied.
        fromBand("""{"t":"notes","e":[{"i":"3","k":"set","st":${now - 600},"at":${now - 300},"x":"Row","r":9},{"i":"4","k":"set","st":${now - 600},"at":${now - 200},"x":"Row","r":9,"hz":0,"no":"whatever Row 57.5"}]}""")
        assertEquals(
            listOf(
                "a set counted 2 above what was confirmed, 50 readings a second",
                "a set not counted, 17 readings a second, stopped: gap",
                "a set not counted, 0 readings a second, stopped: other",
            ),
            lines().drop(before),
        )
    }

    @Test
    fun `the night goes with its strip and leaves out what isn't known`() {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val end = today.atTime(7, 0).atZone(zone).toEpochSecond()
        val start = end - 8 * 3600
        val stages = listOf(HealthStore.Stage(start, start + 4 * 3600, SleepStage.DEEP), HealthStore.Stage(start + 4 * 3600, end, SleepStage.LIGHT))
        store.putSleep(HealthStore.Sleep(start, end, 0, 240, 240, 0, 0, null, null, null, nap = false), stages, "a")
        val (date, night) = traxk.night(end + 3600, zone)
        assertEquals(today, date)
        assertEquals(today.toString(), night.getString("d"))
        assertEquals(480, night.getInt("m"))
        assertEquals("d".repeat(23) + "l".repeat(23), night.getString("s"))
        listOf("u", "hu", "v", "vu").forEach { assertFalse(it, night.has(it)) }
    }

    @Test
    fun `it opens on the band only when it is there`() {
        assertTrue(traxk.openOnBand())
        apps.value = emptyList()
        assertFalse(traxk.openOnBand())
        assertNull(traxk.installed())
    }

    // --- band to phone ---

    @Test
    fun `notes are filed and confirmed`() {
        fromBand(
            """{"t":"notes","e":[{"i":"1","k":"mood","m":"a","at":$now,"v":4},""" +
                """{"i":"2","k":"set","st":${now - 60},"at":${now - 30},"x":"Squat","r":8,"w":62.5},{"i":"3","k":"set","st":${now - 60},"at":$now,"x":"squat","r":6}]}""",
        )
        assertEquals(listOf(Wellbeing.Mood("a", now, 4)), WellbeingStore.moods(context))
        val session = StrengthLogStore.sessions(context).single()
        assertEquals(now - 60, session.start)
        fun set(reps: Int, kg: Double?, at: Long) = StrengthLog.Entry(reps, kg, at, wrist = true, said = StrengthLog.Said(now - 60, at))
        assertEquals(listOf(set(8, 62.5, now - 30), set(6, null, now)), session.exercises.single().sets)
        assertTrue("""["1","2","3"]""" in sent("ok").single())
    }

    @Test
    fun `a note sent again changes nothing, even after it was deleted here`() {
        val notes = """[{"i":"1","k":"mood","m":"a","at":$now,"v":4},{"i":"2","k":"set","st":$now,"at":$now,"x":"Row","r":8}]"""
        TraxkNotes.take(context, JSONArray(notes), now)
        WellbeingStore.deleteMood(context, "a")
        StrengthLogStore.delete(context, now.toString())
        assertEquals(listOf("1", "2"), TraxkNotes.take(context, JSONArray(notes), now))
        assertEquals(emptyList<Wellbeing.Mood>(), WellbeingStore.moods(context))
        assertEquals(emptyList<StrengthLog.Session>(), StrengthLogStore.sessions(context))
    }

    @Test
    fun `a corrected mood replaces the first and an undone set goes`() {
        TraxkNotes.take(context, JSONArray("""[{"i":"1","k":"mood","m":"a","at":$now,"v":4},{"i":"2","k":"mood","m":"a","at":$now,"v":2}]"""), now)
        assertEquals(listOf(2), WellbeingStore.moods(context).map { it.level })
        TraxkNotes.take(context, JSONArray("""[{"i":"3","k":"set","st":$now,"at":$now,"x":"Row","r":8},{"i":"4","k":"undo","st":$now,"at":$now}]"""), now)
        assertEquals(emptyList<StrengthLog.Session>(), StrengthLogStore.sessions(context))
    }

    /** A session goes with its last set, but not what was written about it. */
    @Test
    fun `an undo of the only set leaves the note written on the phone`() {
        TraxkNotes.take(context, JSONArray("""[{"i":"1","k":"set","st":$now,"at":$now,"x":"Row","r":8}]"""), now)
        StrengthLogStore.change(context, now) { it.copy(note = "ombro bem") }
        TraxkNotes.take(context, JSONArray("""[{"i":"2","k":"undo","st":$now,"at":$now}]"""), now)
        assertEquals("ombro bem", StrengthLogStore.sessions(context).single().note)
    }

    @Test
    fun `an undo leaves the sets written on the phone alone`() {
        val mine = StrengthLog.Session(now.toString(), now, listOf(StrengthLog.Exercise("Row", listOf(StrengthLog.Entry(8, 40.0, now + 5)))), "mine")
        StrengthLogStore.change(context, now) { mine }
        TraxkNotes.take(context, JSONArray("""[{"i":"1","k":"set","st":$now,"at":${now + 9},"x":"Row","r":7},{"i":"2","k":"undo","st":$now,"at":${now + 9}}]"""), now)
        assertEquals(listOf(mine), StrengthLogStore.sessions(context))
    }

    @Test
    fun `what can't be read is let go, and a wrong clock doesn't lose a mood`() {
        val notes = """[{"i":"1","k":"new thing"},{"i":"2","k":"mood","m":"a","at":$now,"v":9},{"i":"3","k":"set","st":5,"at":9,"x":"Row","r":0},{"i":"4","k":"mood","m":"b","at":12,"v":3},{"k":"mood"}]"""
        assertEquals(listOf("1", "2", "3", "4"), TraxkNotes.take(context, JSONArray(notes), now))
        assertEquals(listOf(Wellbeing.Mood("b", now, 3)), WellbeingStore.moods(context))
        assertEquals(emptyList<StrengthLog.Session>(), StrengthLogStore.sessions(context))
    }

    @Test
    fun `a wrong clock on the band doesn't lose a set`() {
        fun set(id: String, at: Long) = """{"i":"$id","k":"set","st":100,"at":$at,"x":"Row","r":8,"w":40}"""
        TraxkNotes.take(context, JSONArray("[${set("1", 100)},${set("2", 220)}]"), now)
        // Still wrong an hour later, in another message: the same workout, with its own pace.
        TraxkNotes.take(context, JSONArray("[${set("3", 340)}]"), now + 3600)
        val session = StrengthLogStore.sessions(context).single()
        assertEquals(now - 120, session.start)
        assertEquals(listOf(now - 120, now, now + 120), session.exercises.single().sets.map { it.at })
        TraxkNotes.take(context, JSONArray("""[{"i":"4","k":"undo","st":100,"at":340}]"""), now + 3600)
        assertEquals(2, StrengthLogStore.sessions(context).single().setCount)
    }

    @Test
    fun `a clock put right during the workout keeps its sets together and in order`() {
        fun set(id: String, at: Long) = """{"i":"$id","k":"set","st":100,"at":$at,"x":"Row","r":8}"""
        TraxkNotes.take(context, JSONArray("[${set("1", 100)},${set("2", 220)},${set("3", now)}]"), now + 5)
        val session = StrengthLogStore.sessions(context).single()
        assertEquals(listOf(now - 121, now - 1, now), session.exercises.single().sets.map { it.at })
        assertEquals(now - 121, session.start)
    }

    private fun notedSet(id: Int, start: Long, at: Long) = """{"i":"$id","k":"set","st":$start,"at":$at,"x":"Row","r":8}"""

    private fun take(sets: List<String>, at: Long) = TraxkNotes.take(context, JSONArray(sets.toString()), at)

    @Test
    fun `a long workout with a wrong clock keeps every set over several messages`() {
        for (start in listOf(100L, now + 86_400)) {
            val sets = (0 until 24).map { notedSet(it + (start % 1000).toInt() * 100, start, start + it * 120L) }
            sets.chunked(8).forEach { take(it, now) }
            val session = StrengthLogStore.sessions(context).single()
            assertEquals((0 until 24).map { now - (23 - it) * 120L }, session.exercises.single().sets.map { it.at })
            assertEquals(now - 23 * 120, session.start)
            assertTrue(session.exercises.single().sets.all { it.estimated })
            StrengthLogStore.delete(context, session.id)
        }
    }

    @Test
    fun `a clock an hour ahead stays corrected once its times have passed`() {
        val start = now + 3600
        take(listOf(notedSet(1, start, start)), now)
        take(listOf(notedSet(2, start, start + 3300)), now + 3300)
        assertEquals(listOf(now, now + 3300), StrengthLogStore.sessions(context).single().exercises.single().sets.map { it.at })
        take(listOf("""{"i":"3","k":"undo","st":$start,"at":${start + 3300}}"""), now + 7200)
        assertEquals(1, StrengthLogStore.sessions(context).single().setCount)
    }

    @Test
    fun `sets that looked right join the workout when a later one shows the clock was ahead`() {
        // An hour ahead, sent 55 minutes after it began.
        val start = now + 300
        take(listOf(notedSet(1, start, start), notedSet(2, start, start + 60)), now)
        take(listOf(notedSet(3, start, start + 3300)), now)
        val session = StrengthLogStore.sessions(context).single()
        assertEquals(listOf(now - 3300, now - 3240, now), session.exercises.single().sets.map { it.at })
        assertTrue(session.estimated)
    }

    @Test
    fun `a clock put right in a later message moves the sets before it`() {
        take(listOf(notedSet(1, 100, 100), notedSet(2, 100, 220)), now)
        take(listOf(notedSet(3, 100, now - 600)), now)
        val sets = StrengthLogStore.sessions(context).single().exercises.single().sets
        assertEquals(listOf(now - 721, now - 601, now - 600), sets.map { it.at })
        assertEquals(listOf(true, true, false), sets.map { it.estimated })
    }
}
