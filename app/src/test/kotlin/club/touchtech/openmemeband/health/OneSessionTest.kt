package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import java.io.File
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** One workout is one session in the log, wherever each of its sets was noted. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class OneSessionTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val now = System.currentTimeMillis() / 1000
    private var notes = 0

    @Before
    fun clean() {
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
    }

    /** What the wrist sends of the workout that it began at [start]: a set at each of the times [at], or with [undo] that it is taken back. It gets here [heard]. */
    private fun onTheWrist(start: Long, vararg at: Long, undo: Boolean = false, heard: Long = now) {
        val said = at.map { if (undo) """{"i":"${notes++}","k":"undo","st":$start,"at":$it}""" else """{"i":"${notes++}","k":"set","st":$start,"at":$it,"x":"Remada","r":8,"w":40}""" }
        TraxkNotes.take(context, JSONArray(said.toString()), heard)
    }

    /** A set added at [at] on the page that was opened at [page]. Gives back when the session where it went began. */
    private fun onThePhone(page: Long, at: Long, alone: Boolean = false): Long =
        StrengthLogStore.change(context, { StrengthLog.ofPhone(it, page, at, alone) }) { StrengthLog.add(it, "Supino", StrengthLog.Entry(10, 60.0, at)) }

    private fun sessions() = StrengthLogStore.sessions(context)

    /** The sets of [session], each by where it came from and how long ago it was. */
    private fun sets(session: StrengthLog.Session) = session.exercises.flatMap { it.sets }.sortedBy { it.at }.map { (if (it.wrist) "wrist " else "phone ") + (now - it.at) }

    @Test
    fun `a set noted on the wrist goes into the session begun on the phone`() {
        assertEquals(now - 600, onThePhone(now - 600, now - 500))
        onTheWrist(now - 300, now - 300, now - 100)
        assertEquals(now - 600, onThePhone(now - 600, now - 50))
        assertEquals(listOf("phone 500", "wrist 300", "wrist 100", "phone 50"), sets(sessions().single()))
        assertTrue("the wrist goes on with it", sessions().single().isOf(now - 300))
    }

    @Test
    fun `a set added on the phone goes into the workout begun on the wrist`() {
        onTheWrist(now - 600, now - 600, now - 400)
        assertEquals(now - 600, onThePhone(now - 60, now - 30))
        onTheWrist(now - 600, now - 10)
        assertEquals(listOf("wrist 600", "wrist 400", "phone 30", "wrist 10"), sets(sessions().single()))
        assertTrue("its page still finds it", sessions().single().isOf(now - 60))
    }

    @Test
    fun `a session asked for while another went on is one of its own`() {
        onTheWrist(now - 600, now - 600)
        assertEquals(now - 60, onThePhone(now - 60, now - 30, alone = true))
        onTheWrist(now - 600, now - 10)
        assertEquals(listOf(listOf("wrist 600", "wrist 10"), listOf("phone 30")), sessions().sortedBy { it.start }.map(::sets))
    }

    @Test
    fun `whoever ends a workout on the wrist and begins another has two`() {
        onTheWrist(now - 600, now - 600)
        onTheWrist(now - 300, now - 300)
        assertEquals(2, sessions().size)
    }

    /** The band was away from the phone: what it noted first gets here last, and the session begins when the workout did. */
    @Test
    fun `notes that come late take the session back to its beginning, and its page doesn't lose it`() {
        val page = now - 600
        onThePhone(page, now - 500)
        onTheWrist(now - 1_800, now - 1_800, now - 1_500)
        val session = sessions().single()
        assertEquals(now - 1_800, session.start)
        assertEquals(listOf("wrist 1800", "wrist 1500", "phone 500"), sets(session))
        assertEquals(now - 1_800, onThePhone(page, now - 20))
        StrengthLogStore.note(context, page.toString(), "ombro bem")
        assertEquals("ombro bem", sessions().single().note)
        StrengthLogStore.change(context, page) { it.copy(note = "") }
        assertEquals("", sessions().single().note)
        StrengthLogStore.delete(context, page.toString())
        assertEquals(emptyList<StrengthLog.Session>(), sessions())
    }

    @Test
    fun `what the wrist takes back is its own set, even one of the same second as another`() {
        onThePhone(now - 600, now - 500)
        onTheWrist(now - 500, now - 500)
        assertEquals(listOf("phone 500", "wrist 499"), sets(sessions().single()))
        onTheWrist(now - 500, now - 500)
        assertEquals("the same one sent again", 2, sessions().single().setCount)
        onTheWrist(now - 500, now - 500, undo = true)
        assertEquals(listOf("phone 500"), sets(sessions().single()))
        onTheWrist(now - 500, now - 500, undo = true)
        assertEquals(listOf("phone 500"), sets(sessions().single()))
    }

    @Test
    fun `the wrist takes its set back also when the one of the phone that had its second is gone`() {
        onThePhone(now - 600, now - 500)
        onTheWrist(now - 500, now - 500, now - 499)
        assertEquals(listOf("phone 500", "wrist 499", "wrist 498"), sets(sessions().single()))
        StrengthLogStore.change(context, now - 600) { StrengthLog.without(it, listOf(now - 500)) }
        onTheWrist(now - 500, now - 500, undo = true)
        assertEquals("the first of the two, and not the other", listOf("wrist 498"), sets(sessions().single()))
        onTheWrist(now - 500, now - 500, undo = true)
        assertEquals("it was taken back already", listOf("wrist 498"), sets(sessions().single()))
    }

    /** Both began before the wrist knew what time it was, and the second one went on after that. */
    @Test
    fun `what puts the clock of one workout right leaves the one that it was joined with alone`() {
        onTheWrist(100, 100, 160, heard = now - 3_000)
        onTheWrist(500, 500, 560, heard = now - 600)
        assertEquals(listOf(listOf("wrist 3060", "wrist 3000"), listOf("wrist 660", "wrist 600")), sessions().sortedBy { it.start }.map(::sets))
        StrengthLogStore.join(context, now - 3_060, now - 660)
        onTheWrist(500, now - 900)
        assertEquals(listOf("wrist 3060", "wrist 3000", "wrist 961", "wrist 901", "wrist 900"), sets(sessions().single()))
    }

    /** With a guessed time in it nothing of a session can be put beside what was measured then: the sets of the phone would lose that. */
    @Test
    fun `sets of a wrist whose clock was wrong stay apart from those of the phone`() {
        onThePhone(now - 600, now - 500)
        onTheWrist(100, 100, 220)
        val (guessed, phone) = sessions().partition { it.estimated }
        assertEquals(listOf("phone 500"), sets(phone.single()))
        assertEquals(listOf("wrist 120", "wrist 0"), sets(guessed.single()))
    }

    @Test
    fun `a clock found to be ahead moves the sets of the wrist and none of the phone`() {
        onThePhone(now - 600, now - 200)
        // An hour ahead, sent 55 minutes after it began: only the last one can't be.
        val ahead = now + 300
        onTheWrist(ahead, ahead, ahead + 60)
        assertEquals(1, sessions().size)
        onTheWrist(ahead, ahead + 3_300)
        val session = sessions().single()
        assertEquals(listOf("wrist 3300", "wrist 3240", "phone 200", "wrist 0"), sets(session))
        assertEquals(now - 3_300, session.start)
        assertTrue("its page", session.isOf(now - 600))
    }

    @Test
    fun `two sessions are joined in the file, once`() {
        onThePhone(now - 900, now - 800)
        onThePhone(now - 300, now - 200, alone = true)
        StrengthLogStore.note(context, (now - 300).toString(), "ombro bem")
        StrengthLogStore.join(context, now - 300, now - 900)
        val one = sessions().single()
        assertEquals(listOf("phone 800", "phone 200"), sets(one))
        assertEquals("ombro bem", one.note)
        StrengthLogStore.join(context, now - 300, now - 900)
        StrengthLogStore.join(context, now - 300, now - 5_000)
        assertEquals("nothing more to join", listOf(one), sessions())
    }

    @Test
    fun `a session keeps by which starts it goes, which sets are of the wrist and what that said of them`() {
        val sets = listOf(StrengthLog.Entry(8, 40.0, now - 60), StrengthLog.Entry(9, 40.0, now, wrist = true, said = StrengthLog.Said(100, 190)))
        val session = StrengthLog.Session((now - 90).toString(), now - 90, listOf(StrengthLog.Exercise("Remada", sets)), starts = listOf(now - 80, now - 70))
        StrengthLogStore.change(context, now - 90) { session }
        assertEquals(listOf(session), sessions())
    }

    @Test
    fun `a log of before says neither, and is read as it was`() {
        File(context.filesDir, "strength_log.json").writeText("""{"sessions":[{"id":"90","start":90,"note":"","exercises":[{"name":"Remada","sets":[{"reps":8,"kg":40,"at":100}]}]}]}""")
        val old = sessions().single()
        assertEquals(StrengthLog.Session("90", 90, listOf(StrengthLog.Exercise("Remada", listOf(StrengthLog.Entry(8, 40.0, 100))))), old)
        assertFalse(old.isOf(100))
    }
}
