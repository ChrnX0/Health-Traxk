package club.touchtech.openmemeband.ui

import android.app.AlarmManager
import android.os.SystemClock
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.SimulatedBand.Counters
import club.touchtech.openmemeband.data.SimulatedBand.Telling
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.RestAlert
import club.touchtech.openmemeband.health.RestTimesStore
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.health.TraxkNotes
import club.touchtech.openmemeband.protocol.activity.RestTimes
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.workouts.setText
import java.time.Duration
import kotlin.math.abs
import kotlin.random.Random
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowSystemClock

/**
 * A strength session written down on the phone and on the wrist in any order, with the band coming and going, the app closed, and the workout or the session
 * itself ended in the middle of a rest. After each step it is one session, going on or over, the phone waits for the end of the right rest or of none, and
 * only what still holds is told, in both places.
 */
class RandomRestsTest : RealUse() {
    /** The rest after the set of [at]. The phone wakes up at [due], on the clock of [SystemClock.elapsedRealtime]. */
    private data class Rest(val at: Long, val due: Long)

    /** What was told once the rest after the set of [at] was over, and where it can still be read. */
    private data class Told(val at: Long, val text: String, val phone: Boolean, val wrist: Boolean)

    /**
     * One written down [later], once the session was over, has no time of its own: it stands after the others. The wrist knows its own by when it [said]
     * them to be, where another one may have been first.
     */
    private data class OneSet(
        val exercise: String, val at: Long, val warmUp: Boolean, val wrist: Boolean = false, val later: Boolean = false, val said: Long = at,
    )

    private class Act(val name: String, val weight: Int, val can: () -> Boolean, val run: () -> Unit)

    private lateinit var random: Random

    /** Draws on its own when two sets are of one second, so that nothing else is drawn otherwise. */
    private lateinit var clashes: Random
    private val done = mutableListOf<String>()
    private val today = System.currentTimeMillis() / 1000

    /** The start that the page knows the session by, and the one that the wrist says of it, from its first set on. */
    private var page = today
    private var workout: Long? = null

    /** Each note of the wrist has a name of its own: the phone takes none twice. */
    private var notes = 0

    /** By their time. What the wrist noted with the phone far away [waits] there. The session goes by the start of the wrist's workout once it [knows] that. */
    private val sets = mutableListOf<OneSet>()
    private val waits = mutableListOf<OneSet>()
    private var knows = false

    /** When the person said that they were done, and when that they go on after all. The latter only the page knows, for as long as it is there. */
    private var doneAt: Long? = null
    private var goesOn: Long? = null
    private val ended get() = sets.isNotEmpty() && doneAt.let { it != null && it >= sets.last().at }

    /** No rest begins any more, and the log has it among those that were. */
    private val isPast get() = ended || sets.lastOrNull()?.later == true

    /** What the page says. */
    private val isOver get() = ended || isPast && goesOn.let { it == null || sets.last().at > it }

    /** The workouts that the band recorded, from their start to their end. */
    private val recorded = mutableListOf<LongRange>()
    private var rest: Rest? = null
    private var told: Told? = null
    private var buzzed = 0
    private var tells = true
    private var near = true
    private var training = false

    /** The app is in front, with the page of the session on it or with another one over that. */
    private var used = true
    private var covered = false
    private val front get() = used && !covered

    /** Whether there is something to end, on the page or in the log. A workout that is being recorded ends its session by itself. */
    private val canEnd get() = sets.isNotEmpty() && !(training && near) && !(if (covered) isPast else isOver)

    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java))

    private val acts = listOf(
        Act("a set on the phone", 9, { front && (!isOver || waits.isEmpty()) }) { setOnThePhone() },
        // One noted there once the session was over may be of another, and is then kept apart.
        Act("a set on the wrist", 5, { knows || sets.isEmpty() || sets.any { !it.later } && (workout != null || !ended) }) { setOnTheWrist() },
        Act("the wrist takes its last set back", 2, { near && sets.any { it.wrist } }) { undone() },
        Act("the last set is taken out", 2, { sets.isNotEmpty() && goes(sets.last()) }) { takenOut(sets.last()) },
        Act("an earlier set is taken out", 2, { sets.dropLast(1).any(::goes) }) { takenOut(sets.dropLast(1).filter(::goes).random(random)) },
        Act("a set is put right as a warm-up, or as one that counts", 3, { sets.isNotEmpty() }) { putRight(if (random.nextInt(3) > 0) sets.last() else sets.random(random)) },
        Act("another time is chosen", 4, { front && sets.isNotEmpty() && !isPast }) { chosen() },
        Act("telling is switched on or off", 2, { front && sets.isNotEmpty() && !isPast }) { switched() },
        Act("a note is written", 2, { sets.isNotEmpty() }) { StrengthLogStore.note(app, session()!!.id, "Nota ${done.size}") },
        Act("the rest is over", 10, { rest != null }) { over() },
        Act("a quarter of an hour goes by", 2, { rest == null && (near || !training) }) { longAfter() },
        Act("the phone is put away", 4, { used }) {
            leave()
            used = false
        },
        Act("the phone is taken up", 6, { !used }) {
            comeBack()
            used = true
            seen()
        },
        Act("another page is opened", 3, { front }) {
            go(Route.StrengthLog)
            covered = true
        },
        Act("the session is opened again from elsewhere", 2, { front && !isPast }) {
            back()
            page = System.currentTimeMillis() / 1000
            goesOn = null
            go(Route.StrengthSession(page))
            seen()
        },
        Act("the session is opened again from the log", 3, { used && isPast }) {
            if (covered) back()
            back()
            page = session()!!.start
            goesOn = null
            go(Route.StrengthSession(page, alone = true))
            covered = false
            seen()
        },
        Act("the session is ended", 5, { used && canEnd }) { ends() },
        Act("the session is ended by mistake", 3, { used && canEnd }) {
            ends()
            tap("Desfazer")
            resumed()
        },
        Act("the session goes on after all", 7, { front && isOver && sets.any { !it.later } }) {
            moreSets()
            goesOn = maxOf(System.currentTimeMillis() / 1000, sets.last().at)
            tap(STILL)
            resumed()
        },
        Act("the session is seen again", 6, { used && covered }) {
            back()
            covered = false
            seen()
        },
        Act("the band goes out of reach", 3, { near }) { carried() },
        Act("the band is back", 7, { !near }) { returned() },
        Act("a workout begins on the wrist", 2, { near && !training }) { begins() },
        Act("the workout is ended on the wrist", 4, { near && training }) {
            finished()
        },
        Act("Android closes the app", 4, { true }) { closed() },
        Act("the session is deleted", 1, { sets.isNotEmpty() }) {
            StrengthLogStore.delete(app, session()!!.id)
            sets.clear()
            knows = false
            doneAt = null
            stopped()
        },
    )

    // --- the log ---

    /** No two sets end in one second. */
    private fun second(): Long {
        while (System.currentTimeMillis() / 1000 <= ((sets + waits).maxOfOrNull { it.at } ?: 0)) Thread.sleep(50)
        return System.currentTimeMillis() / 1000
    }

    private fun sessions() = StrengthLogStore.sessions(app).filter { it.start >= today }

    private fun session() = sessions().firstOrNull()

    private fun setOnThePhone() {
        second()
        moreSets()
        type("Exercício", EXERCISES.random(random))
        tap("Adicionar série")
        assertTrue("it was never written down", await { session()?.setCount == sets.size + 1 })
        val had = sets.map { it.at }
        val (exercise, set) = session()!!.exercises.flatMap { e -> e.sets.map { e.name to it } }.single { (_, set) -> set.at !in had }
        // With none before it the page is of the workout that it was opened in, which may be over by now.
        val isOver = isOver || sets.isEmpty() && set.later && recorded.any { session()!!.start in it }
        assertEquals("written down once it was over", isOver, set.later)
        sets += OneSet(exercise, set.at, set.warmUp, later = set.later)
        assertEquals("not the last one", sets.maxOf { it.at }, set.at)
        if (!isOver) begun()
    }

    /** The fields of a session that is over wait behind a button. */
    private fun moreSets() {
        if (sees(MORE)) tap(MORE)
    }

    private fun ends() {
        tap(END)
        assertTrue("it is not over", await { session()!!.ended })
        doneAt = session()!!.doneAt
        stopped()
    }

    /** It goes on, and so does the rest after the last set, unless nobody knows when that was done. */
    private fun resumed() {
        assertTrue("it is still over", await { !session()!!.ended })
        doneAt = null
        begun()
    }

    /** Now and then in the very second of the last one of the phone. */
    private fun setOnTheWrist() {
        val same = sets.lastOrNull()?.takeIf { !it.wrist && !it.later && it.at >= (workout ?: 0) && waits.isEmpty() && clashes.nextInt(3) == 0 }
        waits += OneSet(EXERCISES.random(random), same?.at ?: second(), warmUp = false, wrist = true)
        if (workout == null) workout = waits.last().at
        if (near) arrive()
    }

    /** What the wrist noted gets here. It counts its own rests by itself, so a set done there after the last one of the phone ends the rest. */
    private fun arrive() {
        if (waits.isEmpty()) return
        val last = sets.lastOrNull()
        tellPhone(waits.map { """{"i":"${notes++}","k":"set","st":$workout,"at":${it.said},"x":"${it.exercise}","r":${random.nextInt(5, 13)},"w":${40 + sets.size}}""" })
        // One whose second another has by then stands at the next one that is free.
        waits.forEach { set -> sets += set.copy(at = generateSequence(set.said) { it + 1 }.first { at -> sets.none { it.at == at } }) }
        sets.sortBy { it.at }
        waits.clear()
        knows = true
        if (sets.last() != last) stopped()
    }

    private fun undone() {
        val set = sets.filter { it.wrist }.maxBy { it.said }
        tellPhone(listOf("""{"i":"${notes++}","k":"undo","st":$workout,"at":${set.said}}"""))
        gone(set)
    }

    private fun tellPhone(notes: List<String>) = TraxkNotes.take(app, JSONArray(notes.joinToString(",", "[", "]")))

    private fun entry(set: OneSet) = session()!!.exercises.flatMap { it.sets }.single { it.at == set.at }

    private fun takenOut(set: OneSet) {
        val entry = entry(set)
        StrengthLogStore.change(app, session()!!.start, kept = true) { StrengthLog.remove(it, set.exercise, entry) }
        gone(set)
    }

    /** With only those left that were written down later, what waits on the wrist would be of a session of its own. */
    private fun goes(set: OneSet) = waits.isEmpty() || knows || (sets - set).run { isEmpty() || any { !it.later } }

    private fun gone(set: OneSet) {
        sets -= set
        if (rest?.at == set.at) rest = null
        if (told?.at == set.at) told = null
    }

    private fun putRight(set: OneSet) {
        val entry = entry(set)
        StrengthLogStore.change(app, session()!!.start) { StrengthLog.replace(it, set.exercise, entry, entry.copy(warmUp = !set.warmUp)) }
        sets[sets.indexOf(set)] = set.copy(warmUp = !set.warmUp)
        if (rest?.at == set.at) begun()
    }

    private fun chosen() {
        val last = sets.last()
        val before = RestTimes.after(RestTimesStore.choices(app), last.exercise, last.warmUp)
        val (time, seconds) = listOf("1:00" to 60, "1:30" to 90, "2:00" to 120, "3:00" to 180).random(random)
        tap(time)
        // The one that is on already does nothing.
        if (seconds != before) begun()
    }

    private fun switched() {
        tap("Avisar no fim do descanso")
        tells = !tells
        begun()
    }

    // --- the rest ---

    /** The rest after the last set begins, or begins again with another time. */
    private fun begun() {
        assertTrue("nothing was kept", await { RestTimesStore.tells(app) == tells })
        stopped()
        val last = sets.last()
        val left = (last.at + RestTimes.after(RestTimesStore.choices(app), last.exercise, last.warmUp)) * 1000 - System.currentTimeMillis()
        if (tells && left > 0 && !isPast) rest = Rest(last.at, SystemClock.elapsedRealtime() + left)
    }

    private fun stopped() {
        rest = null
        told = null
    }

    /** Whoever sees the session knows how long the rest has been going on. */
    private fun seen() {
        if (front) told = null
    }

    private fun alarm(): ShadowAlarmManager.ScheduledAlarm? =
        alarms.scheduledAlarms.singleOrNull { shadowOf(it.operation).savedIntent.component?.className == RestAlert.Receiver::class.java.name }

    private fun over() {
        val at = rest!!.at
        rings()
        val next = RestTimes.next(StrengthLogStore.sessions(app), session()!!.start, at)!!
        val set = app.resources.setText(next.set)
        told = Told(at, "$OVER | ${next.exercise}${if (next.set.warmUp) ", aquecimento" else ""}: $set".replace('\u00a0', ' '), phone = !front, wrist = near)
        rest = null
        if (near) buzzed++
    }

    /** The phone sleeps until then. */
    private fun rings() {
        ring(::alarm)
        // Nobody does anything else before the app has heard it.
        settle(1_000)
    }

    private fun longAfter() {
        ShadowSystemClock.simulateDeepSleep(Duration.ofSeconds(StrengthLog.MAX_REST_S))
        pass(Duration.ofSeconds(16))
        told = null
        connectedOrAway()
    }

    // --- the band and the app ---

    private fun connectedOrAway() {
        if (near) connected()
    }

    private fun carried() {
        band.carryAway(noticedAfterMs = random.nextLong(100, 3_000))
        near = false
        assertTrue("the phone never noticed", await { app.bandManager.link.value !is LinkState.Connected })
    }

    private fun returned() {
        band.turnOn()
        connected()
        near = true
        // It has shown nothing of what was told while it was away, and won't any more.
        arrive()
    }

    private fun begins() {
        band.startWorkout(308, Telling.NUMBERS)
        training = true
        assertTrue("the workout never began", await { app.features.health.workout.value.running })
    }

    private fun finished() {
        band.finishWorkout().let { recorded += it.start..it.end }
        training = false
        stopped()
    }

    private fun closed() {
        closedByAndroid(away = random.nextLong(3, 12)) {
            if (training && near && random.nextBoolean()) {
                done += "  meanwhile the workout is ended on the wrist"
                finished()
            } else if (random.nextInt(4) == 0) {
                done += "  meanwhile the band is carried away"
                band.carryAway()
                near = false
            }
        }
        assertTrue("nobody calls for the band", await { runServices(); app.bandManager.link.value !is LinkState.Idle })
        open()
        connectedOrAway()
        // By the time on the wall, which here goes slower than the phone's own clock.
        if (rest != null) begun()
        assertTrue("the workout never ended", await { training || !near || app.features.health.workout.value.let { !it.running && it.lostAt == null } })
        go(Route.StrengthSession(page))
        used = true
        covered = false
        goesOn = null
        seen()
    }

    // --- what has to be true ---

    private fun onPhone() = shade().filter { it.startsWith(OVER) }

    private fun onWrist() = band.notices.values.filter { it.app == app.packageName }.map { "${it.title} | ${it.body}".replace('\u00a0', ' ') }

    private fun buzzes() = band.commands.count { it == "7/0" }

    private fun problems(): List<String> = buildList {
        fun differs(what: String, app: Any?, right: Any?) {
            if (app != right) add("$what: $app, not $right")
        }
        val alarm = alarm()
        val left = rest?.let { alarm?.triggerAtMs?.minus(it.due) }
        differs("something wakes the phone up", alarm != null, rest != null)
        if (left != null && abs(left) > 20_000) add("it wakes up ${left / 1000} s away from the end of the rest")
        if (sessions().size > 1) add("one workout is ${sessions().size} sessions")
        val log = session()?.exercises.orEmpty().flatMap { it.sets }.sortedBy { it.at }
        differs("sets written down", log.map { it.at }, sets.map { it.at })
        differs("those with a time of their own", log.filter { it.timed }.map { it.at }, sets.filter { !it.later }.map { it.at })
        differs("it was ended", session()?.ended == true, ended)
        differs("on the phone", onPhone(), listOfNotNull(told?.takeIf { it.phone }?.text))
        if (near) {
            differs("on the wrist", onWrist(), listOfNotNull(told?.takeIf { it.wrist }?.text))
            differs("times it buzzed", buzzes(), buzzed)
        }
        if (front) {
            val page = texts()
            differs("the page counts a rest", page.any { it.startsWith("Descanso: ") || it.startsWith("Pronto: ") }, sets.isNotEmpty() && !isPast)
            differs("sets that count on the page", page.count { it.matches(Regex("""\d+\. .+""")) }, sets.count { !it.warmUp })
            differs("the page can end it", END in page, canEnd)
            if (sets.any { !it.later }) differs("the page says that it is over", MORE in page || STILL in page, isOver)
        }
        if (used && covered) {
            val page = texts()
            differs("the log has one going on", GOING in page, session() != null && !isPast)
            differs("the log can end it", END in page, canEnd)
        }
    }

    private fun story() = "\nafter\n${done.joinToString("\n")}\nlog\n${app.bandManager.log.value.takeLast(25).joinToString("\n")}"

    private fun check() {
        // Nobody does anything else before the app has heard of the last thing.
        settle(300)
        // Ten minutes go by in a wait for nothing, and by then other things are wrong too.
        val first = problems()
        var last = first
        val fine = first.isEmpty() || await { problems().also { last = it }.isEmpty() }
        done += "  $rest, $told, near $near, front $front, ${if (isPast) "over" else "goes on"} on the page ${if (isOver) "too" else ""}"
        assertTrue("$first, and at the end $last${story()}", fine)
    }

    private fun live(seed: Int, acts: Int) {
        random = Random(seed)
        clashes = Random(-seed)
        band.counters = Counters(4_000, 210, 112, 5)
        app.putSession(today - 7 * 86_400, "Supino reto" to "w12x20 w8x40 8x60", "Barra fixa" to "8")
        use()
        go(Route.StrengthSession(page))
        check()
        repeat(acts) {
            val can = this.acts.filter { it.can() }
            var at = random.nextInt(can.sumOf { it.weight })
            val act = can.first { a -> (at < a.weight).also { at -= a.weight } }
            done += act.name
            runCatching(act.run).onFailure { throw AssertionError("${it.message}${story()}", it) }
            check()
        }
    }

    @Test
    fun `sets and their rests in no order`() = live(seed = 10, acts = 40)

    @Test
    fun `sets and their rests in another order`() = live(seed = 18, acts = 40)

    @Test
    fun `sets and their rests in yet another order`() = live(seed = 29, acts = 40)

    private companion object {
        const val OVER = "Fim do descanso"
        const val END = "Encerrar"
        const val MORE = "Anotar mais séries"
        const val STILL = "Ainda estou treinando"
        const val GOING = "Sessão em andamento"
        val EXERCISES = listOf("Supino reto", "Barra fixa", "Agachamento")
    }
}
