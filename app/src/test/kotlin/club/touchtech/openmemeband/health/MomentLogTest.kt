package club.touchtech.openmemeband.health

import android.content.Context
import android.database.sqlite.SQLiteException
import club.touchtech.openmemeband.data.Unsaved
import club.touchtech.openmemeband.data.noRoomFor
import club.touchtech.openmemeband.health.MomentLog.LeftOut
import club.touchtech.openmemeband.health.MomentLog.Noted
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.discovery.LifeMoments
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Call
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Message
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Played
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Stay
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Used
import club.touchtech.openmemeband.protocol.discovery.LifeThing.Group
import club.touchtech.openmemeband.protocol.discovery.StayPoints
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What goes on around the person, as it is kept on their phone. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class MomentLogTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val log by lazy { MomentLog(context) }
    private val now = System.currentTimeMillis() / 1000

    private val ana = Message(now - 500, "Ana", crowd = false)
    private val works = Message(now - 100, "Obra", crowd = true)

    @Test
    fun `what was noted comes back, the oldest first, also after the app begins anew`() {
        log.message("chat", works)
        log.message("chat", ana)
        val calls = listOf(Call(Span(now - 3_000, now - 2_000), null), Call(Span(now - 900, now - 600), "Ana"))
        calls.reversed().forEach { log.call("chat", it) }
        val played = listOf(Played(Span(now - 5_000, now - 4_500), null), Played(Span(now - 4_000, now - 3_000), "Marisa"))
        played.reversed().forEach { log.played("songs", it) }
        val used = listOf(Used(Span(now - 1_800, now - 1_400), "game"), Used(Span(now - 800, now - 400), "mail"))
        assertNull(log.appsReadUntil())
        log.used(used.reversed(), again = now - 60)
        log.close()

        val again = MomentLog(context)
        assertEquals(listOf(ana, works), again.messages())
        assertEquals(calls, again.calls())
        assertEquals(played, again.played())
        assertEquals(used, again.used())
        assertEquals(now - 60, again.appsReadUntil())
        assertEquals(Noted(messages = 2, calls = 2, played = 2, apps = 2, visits = 0, since = now - 5_000), again.noted())
        again.close()
    }

    @Test
    fun `the same told again is no other one`() {
        repeat(2) { log.message("chat", ana) }
        log.played("songs", Played(Span(now - 400, now - 390), "Marisa"))
        log.played("songs", Played(Span(now - 400, now - 100), "Marisa"))
        log.used(listOf(Used(Span(now - 900, now - 500), "mail")), again = now - 900)
        log.used(listOf(Used(Span(now - 900, now - 400), "mail")), again = now - 60)
        assertEquals(listOf(ana), log.messages())
        assertEquals("with its last end", listOf(Played(Span(now - 400, now - 100), "Marisa")), log.played())
        assertEquals(listOf(Used(Span(now - 900, now - 400), "mail")), log.used())
        assertEquals(now - 60, log.appsReadUntil())
    }

    @Test
    fun `whoever is left out is gone in every spelling, until they are taken back`() {
        log.message("chat", Message(now - 300, "Ana Souza", crowd = false))
        log.message("sms", Message(now - 200, "~ana  souza ", crowd = false))
        log.message("chat", Message(now - 100, "Bia", crowd = false))
        log.call("chat", Call(Span(now - 900, now - 600), "Ana Souza"))
        log.call("chat", Call(Span(now - 1_900, now - 1_600), null))
        log.played("songs", Played(Span(now - 4_000, now - 3_000), "Ana Souza"))
        val before = log.changes.value
        val her = LeftOut(Group.PERSON, LifeMoments.keyOf("Ana Souza"), "Ana Souza")

        log.leaveOut(her)
        assertEquals(listOf("Bia"), log.messages().map { it.who })
        assertEquals("a call with nobody knows whom stays", listOf(null), log.calls().map { it.who })
        assertEquals("who sings is somebody else", listOf<String?>("Ana Souza"), log.played().map { it.artist })
        assertEquals(listOf(her), log.leftOut())
        assertEquals(true to false, log.isLeftOut(Group.PERSON, "ana souza") to log.isLeftOut(Group.ARTIST, "ana souza"))
        assertTrue("whoever shows it knows", log.changes.value > before)

        log.takeBack(her)
        assertEquals(emptyList<LeftOut>(), log.leftOut())
        assertFalse(log.isLeftOut(Group.PERSON, "ana souza"))
        assertEquals("what was forgotten stays so", listOf("Bia"), log.messages().map { it.who })
    }

    @Test
    fun `an app and an artist that are left out are gone, and the others stay`() {
        log.used(listOf(Used(Span(now - 900, now - 500), "mail"), Used(Span(now - 400, now - 50), "game")), again = now)
        listOf("Marisa", "Djavan").forEachIndexed { i, artist -> log.played("songs", Played(Span(now - 400 + i * 200, now - 300 + i * 200), artist)) }
        log.played("radio", Played(Span(now - 2_000, now - 1_000), null))
        log.leaveOut(LeftOut(Group.APP, "game", "Joguinho"))
        log.leaveOut(LeftOut(Group.ARTIST, "marisa", "Marisa"))
        assertEquals(listOf("mail"), log.used().map { it.app })
        assertEquals(listOf(null, "Djavan"), log.played().map { it.artist })
        assertEquals(listOf("Joguinho", "Marisa"), log.leftOut().map { it.name })
    }

    /** At this minute the phone was found so many [metres] from home. */
    private fun MomentLog.at(minute: Int, metres: Int) = found(StayPoints.Fix(BEGIN + minute * 60L, -23.5 + metres / 111_195.0, -46.6, 40.0))
    private fun stay(from: Int, until: Int, place: Long) = Stay(Span(BEGIN + from * 60L, BEGIN + until * 60L), place)
    private fun wayKept() = log.readableDatabase.rawQuery("SELECT at FROM fixes ORDER BY at", null).use { rows -> rows.map { ((it.getLong(0) - BEGIN) / 60).toInt() } }

    /** An hour at home, forty minutes on the way, an hour at work, and home again. */
    private fun goToWork() {
        for (m in 0..60 step 10) log.at(m, 0)
        for (m in 65..100 step 5) log.at(m, (m - 60) * 200)
        for (m in 105..165 step 10) log.at(m, 9_000)
    }

    private fun goHome() {
        for (m in 170..205 step 5) log.at(m, (210 - m) * 200)
        for (m in 210..270 step 10) log.at(m, 20)
    }

    @Test
    fun `where the phone stopped is kept, and nothing of the way between`() {
        for (m in 0..60 step 10) log.at(m, 0)
        assertEquals("nobody knows yet how long it stays", emptyList<Stay>(), log.stays())
        goToWork()
        assertEquals(listOf(stay(0, 60, 1)), log.stays())
        assertEquals("only what may still become a stop", (105..165 step 10).toList(), wayKept())
        goHome()
        assertEquals(listOf(stay(0, 60, 1), stay(105, 165, 2)), log.stays())
        assertEquals((210..270 step 10).toList(), wayKept())
        log.at(280, 5_000)
        log.at(290, 7_000)
        assertEquals("home is the same place again", listOf(stay(0, 60, 1), stay(105, 165, 2), stay(210, 270, 1)), log.stays())
        assertEquals(listOf(1L, 2L), log.places().map { it.at.id })
        assertEquals(9_000.0, (log.places()[1].at.lat - log.places()[0].at.lat) * 111_195, 100.0)

        log.forgetWay()
        assertEquals(emptyList<Int>(), wayKept())
        assertEquals(3, log.stays().size)
    }

    @Test
    fun `on the way for hours, only the last of it is kept`() {
        for (m in 0..300 step 5) log.at(m, m * 1_000)
        assertEquals((260..300 step 5).toList(), wayKept())
        assertEquals(emptyList<StayPoints.Place>(), log.places().map { it.at })
    }

    @Test
    fun `a place gets a name, or none again`() {
        goToWork()
        val before = log.changes.value
        log.namePlace(1, "  Casa ")
        assertEquals(listOf<String?>("Casa"), log.places().map { it.name })
        assertTrue(log.changes.value > before)
        log.namePlace(1, " ")
        assertEquals(listOf<String?>(null), log.places().map { it.name })
    }

    @Test
    fun `at a place that is left out nobody was`() {
        goToWork()
        goHome()
        log.leaveOut(LeftOut(Group.PLACE, "2", "Trabalho"))
        assertEquals(listOf(stay(0, 60, 1)), log.stays())
        for (m in 280..310 step 5) log.at(m, 9_000)
        for (m in 315..320 step 5) log.at(m, 0)
        assertEquals("it is known for what it is", listOf(1L, 2L), log.places().map { it.at.id })
        assertEquals(listOf(stay(0, 60, 1), stay(210, 270, 1)), log.stays())
    }

    @Test
    fun `erased, it knows only whom to leave out`() {
        log.message("chat", ana)
        log.call("chat", Call(Span(now - 900, now - 600), "Ana"))
        log.played("songs", Played(Span(now - 400, now - 100), "Marisa"))
        log.used(listOf(Used(Span(now - 900, now - 500), "mail")), again = now - 60)
        goToWork()
        goHome()
        log.leaveOut(LeftOut(Group.PERSON, "bia", "Bia"))
        log.leaveOut(LeftOut(Group.PLACE, "2", "Trabalho"))
        val before = log.changes.value

        log.erase(now)
        assertEquals(Noted(0, 0, 0, 0, 0, null), log.noted())
        assertFalse(log.noted().any)
        assertEquals(emptyList<Int>() to emptyList<MomentLog.Place>(), wayKept() to log.places())
        assertEquals("the place has no number any more", listOf("Bia"), log.leftOut().map { it.name })
        assertEquals("and Android still knows the apps of before", now, log.appsReadUntil())
        assertTrue(log.changes.value > before)
    }

    @Test
    fun `nothing from before comes back once it was erased`() {
        log.erase(now - 1_000)
        // Still to be read in the shade, or still going on.
        log.message("chat", Message(now - 1_001, "Ana", crowd = false))
        log.call("chat", Call(Span(now - 1_500, now - 500), "Ana"))
        log.played("songs", Played(Span(now - 1_500, now - 500), "Marisa"))
        assertFalse(log.noted().any)
        log.message("chat", ana)
        log.call("chat", Call(Span(now - 1_000, now - 500), "Ana"))
        log.played("songs", Played(Span(now - 900, now - 500), "Marisa"))
        assertEquals(Noted(1, 1, 1, 0, 0, now - 1_000), log.noted())
        // The phone's clock was a year ahead as it was erased.
        log.erase(now + 365 * 86_400)
        log.message("chat", ana)
        assertEquals(listOf(ana), log.messages())
    }

    @Test
    fun `only what began in the time picked is erased`() {
        log.message("chat", ana)
        log.message("chat", works)
        log.call("chat", Call(Span(now - 900, now - 600), "Ana"))
        log.played("songs", Played(Span(now - 901, now - 600), "Marisa"))
        val game = Used(Span(now - 499, now - 50), "game")
        log.used(listOf(Used(Span(now - 900, now - 100), "mail"), game), again = now - 60)
        goToWork()
        goHome()
        val before = log.changes.value

        val picked = now - 900..now - 500
        assertEquals(3, log.count(picked))
        assertEquals(3, log.erase(now, picked))
        assertEquals(0, log.count(picked))
        assertEquals(Noted(messages = 1, calls = 0, played = 1, apps = 1, visits = 2, since = BEGIN), log.noted())
        assertEquals(listOf(works) to listOf(game), log.messages() to log.used())
        assertTrue(log.changes.value > before)
        assertEquals("what came after it is still to be read", now - 60, log.appsReadUntil())
        log.message("chat", ana)
        assertEquals("and is still noted", listOf(ana, works), log.messages())
    }

    @Test
    fun `erased up to now, nothing from before comes back, and a place that has a name stays known`() {
        goToWork()
        goHome()
        log.namePlace(1, "Casa")
        log.message("chat", ana)
        log.used(listOf(Used(Span(now - 900, now - 500), "mail")), again = now - 60)
        assertTrue(wayKept().isNotEmpty())
        assertEquals(4, log.erase(now, BEGIN..now + 86_400))
        assertFalse(log.noted().any)
        assertEquals(listOf<String?>("Casa"), log.places().map { it.name })
        assertEquals(emptyList<Int>() to now, wayKept() to log.appsReadUntil())
        log.message("chat", ana)
        assertFalse(log.noted().any)
    }

    @Test
    fun `where a full phone has no room to erase a part, whoever asked for it is told, and all is as it was`() {
        log.message("chat", ana)
        nothingChanges(true)
        assertThrows(SQLiteException::class.java) { log.erase(now, 0..now) }
        nothingChanges(false)
        assertEquals(listOf(ana), log.messages())
        assertNull("and so all is still to be noted", log.appsReadUntil())
    }

    @Test
    fun `a place is another one after it was erased`() {
        goToWork()
        log.erase(BEGIN)
        for (m in 0..60 step 10) log.at(m, 0)
        for (m in 65..70 step 5) log.at(m, 9_000)
        assertNotEquals(1L, log.places().single().at.id)
    }

    @Test
    fun `what the person decided is there when the app begins anew, and also when the rest was lost`() {
        goToWork()
        goHome()
        log.namePlace(1, "Casa")
        log.leaveOut(LeftOut(Group.PLACE, "2", "Trabalho"))
        log.leaveOut(LeftOut(Group.PERSON, "ana", "Ana"))
        log.close()
        MomentLog(context).use { again ->
            assertEquals(listOf(1L to "Casa", 2L to null), again.places().map { it.at.id to it.name })
            assertEquals(listOf("Ana", "Trabalho"), again.leftOut().map { it.name })
        }
        // Android takes a damaged file away, and the next one begins empty.
        assertTrue(context.deleteDatabase("moments.db"))
        for (m in 0..60 step 10) log.at(m, 20_000)
        for (m in 65..70 step 5) log.at(m, 30_000)
        assertEquals("a place that was never there before is neither home nor left out", listOf(3L to null), log.places().map { it.at.id to it.name })
        assertEquals(listOf(stay(0, 60, 3)), log.stays())
    }

    @Test
    fun `what the person decides waits on a full phone, and is written once there is room`() {
        val file = File(context.filesDir, "moment_choices.json")
        fun decided() = MomentLog(context).use { again -> again.leftOut().map { it.name } to again.places().map { it.name } }
        fun full(then: () -> Unit) {
            noRoomFor(File("$file.new"))
            then()
        }
        goToWork()
        full { log.namePlace(1, "Casa") }
        full { log.leaveOut(LeftOut(Group.PERSON, "ana", "Ana")) }
        assertEquals("the app goes on with it", listOf("Ana") to listOf("Casa"), log.leftOut().map { it.name } to log.places().map { it.name })
        assertEquals("the person is told", Unsaved.State(noRoom = true), runBlocking { Unsaved.state.first() })
        assertEquals(emptyList<String>() to listOf<String?>(null), decided())
        runBlocking { Unsaved.tryAgain() }
        assertNull(runBlocking { Unsaved.state.first() })
        assertEquals(listOf("Ana") to listOf("Casa"), decided())
    }

    /** On a full phone the file can't even be changed: what changes goes to another one first, and there is no room for that. */
    private fun nothingChanges(so: Boolean) = log.writableDatabase.execSQL("PRAGMA query_only = $so")

    @Test
    fun `whoever is left out while nothing can be deleted is gone with the next time that something can`() {
        log.message("chat", ana)
        log.message("chat", works)
        nothingChanges(true)
        log.leaveOut(LeftOut(Group.PERSON, "ana", "Ana"))
        assertEquals("left out" to 2, (if (log.isLeftOut(Group.PERSON, "ana")) "left out" else "") to log.messages().size)
        nothingChanges(false)
        log.prune(now - 1_000)
        assertEquals(listOf(works), log.messages())
    }

    @Test
    fun `erased is erased also where nothing can be deleted`() {
        log.message("chat", ana)
        goToWork()
        log.namePlace(1, "Casa")
        log.leaveOut(LeftOut(Group.PERSON, "bia", "Bia"))
        nothingChanges(true)
        log.erase(now - 100)
        assertEquals(Noted(0, 0, 0, 0, 0, null) to emptyList<MomentLog.Place>(), log.noted() to log.places())
        assertEquals(listOf("Bia"), log.leftOut().map { it.name })
        assertEquals("and Android still knows the apps of before", now - 100, log.appsReadUntil())
        log.message("chat", ana)
        log.message("chat", works)
        assertEquals("from then on it goes on", listOf(works), log.messages())
    }

    @Test
    fun `where the file can't be opened nothing is known, and the person decides all the same`() {
        // For a test nothing is locked. A folder in its place is no file, whoever asks for it.
        assertTrue(File(context.getDatabasePath("moments.db"), "x").mkdirs())
        assertEquals(List(5) { emptyList<Any>() }, listOf(log.messages(), log.calls(), log.played(), log.used(), log.stays()))
        assertEquals(Noted(0, 0, 0, 0, 0, null) to emptyList<MomentLog.Place>(), log.noted() to log.places())
        assertNull(log.appsReadUntil())
        log.leaveOut(LeftOut(Group.PERSON, "ana", "Ana"))
        log.erase(now)
        assertEquals(listOf("Ana") to now, log.leftOut().map { it.name } to log.appsReadUntil())
    }

    /** What was in a copy that can't be read nobody knows. It may be the name of a place. */
    @Test
    fun `erased, no copy of the choices that was set aside stays either`() {
        val file = File(context.filesDir, "moment_choices.json").apply { writeText("{\"names\": {\"1\": \"Casa") }
        assertEquals(emptyList<LeftOut>(), log.leftOut())
        assertTrue(File("$file.damaged").exists())
        log.erase(now)
        assertEquals(listOf(file.name), context.filesDir.list()!!.filter { it.startsWith(file.name) })
    }

    /** On a phone the last changes are in a file of their own, and stay there until it begins anew. */
    @Test
    fun `what was erased is no longer in the files either`() {
        log.setWriteAheadLoggingEnabled(true)
        val names = (1..400).map { "Zenaide número $it" }
        names.forEachIndexed { i, name -> log.message("chat", Message(now - i, name, crowd = false)) }
        fun inFiles() = context.getDatabasePath("moments.db").parentFile!!.listFiles()!!.filter { it.name.startsWith("moments.db") }.any { "Zenaide" in it.readBytes().toString(Charsets.ISO_8859_1) }
        assertTrue(inFiles())
        log.erase(now)
        assertFalse(inFiles())
    }

    /** What somebody calls a place tells where they go. Whom to leave out stays, or they would come back. */
    @Test
    fun `erased, the names of the places are in no file either`() {
        goToWork()
        goHome()
        log.namePlace(1, "Casa da Zenaide")
        log.leaveOut(LeftOut(Group.PLACE, "2", "Oficina"))
        log.leaveOut(LeftOut(Group.PERSON, "bia", "Bia"))
        fun written() = File(context.filesDir, "moment_choices.json").readText().let { file -> listOf("Casa da Zenaide", "Oficina", "Bia").filter { it in file } }
        assertEquals(listOf("Casa da Zenaide", "Oficina", "Bia"), written())
        log.erase(now)
        assertEquals(listOf("Bia"), written())
    }

    @Test
    fun `what is a year old goes, and with it the places nobody goes to any more`() {
        log.message("chat", ana)
        log.message("chat", works)
        log.call("chat", Call(Span(now - 900, now - 600), "Ana"))
        log.played("songs", Played(Span(now - 900, now - 100), "Marisa"))
        log.used(listOf(Used(Span(now - 900, now - 500), "mail"), Used(Span(now - 400, now - 50), "game")), again = now)
        log.prune(now - 500)
        assertEquals(Noted(messages = 2, calls = 0, played = 0, apps = 1, visits = 0, since = now - 500), log.noted())

        goToWork()
        goHome()
        for (m in 280..310 step 10) log.at(m, 20_000)
        for (m in 320..350 step 10) log.at(m, 30_000)
        for (m in 360..370 step 10) log.at(m, 40_000)
        assertEquals(listOf(1L, 2L, 3L, 4L), log.places().map { it.at.id })
        log.namePlace(2, "Trabalho")
        log.leaveOut(LeftOut(Group.PLACE, "3", "Bar"))
        log.prune(BEGIN + 330 * 60L)
        assertEquals("one with a name and one that is left out stay known", listOf(2L, 3L), log.places().map { it.at.id })
    }

    private companion object {
        /** Early on a day of 2026. */
        const val BEGIN = 1_790_000_000L
    }
}
