package club.touchtech.openmemeband.ui

import android.os.SystemClock
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.BandTraining
import club.touchtech.openmemeband.data.BandWorkout
import club.touchtech.openmemeband.data.DelayClock
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.SimulatedBand.Counters
import club.touchtech.openmemeband.data.SimulatedBand.Telling
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SportCodes
import club.touchtech.openmemeband.health.fromBand
import club.touchtech.openmemeband.health.workoutsIn
import club.touchtech.openmemeband.protocol.rules.Action
import club.touchtech.openmemeband.protocol.rules.Audience
import club.touchtech.openmemeband.protocol.rules.AutomationRule
import club.touchtech.openmemeband.protocol.rules.Trigger
import java.time.Duration
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.shadows.ShadowSystemClock

/**
 * Workouts in no order, begun on the wrist and on the phone, paused and ended on either side, while time goes by, the band comes and goes and
 * Android closes the app. Whatever happens, the app tells of the one going on and of no other, says no time that isn't right, and has each one
 * that is over once.
 */
class RandomWorkoutsTest : RealUse() {
    /** One going on, as whoever trains knows it. All times are those of [SystemClock.elapsedRealtime]. */
    private data class Training(
        val sport: Int,
        val byPhone: Boolean,
        val began: Long,
        val pausedAt: Long? = null,
        val stood: Long = 0,
        /** Nobody told the app when it began, or since when it stands still. */
        val untold: Boolean = false,
        /** It stood still for a while and nobody can know. */
        val hidden: Boolean = false,
    ) {
        fun time(now: Long) = minOf(pausedAt ?: now, now) - began - stood
        fun pause(now: Long) = copy(pausedAt = now)
        fun resume(now: Long) = copy(pausedAt = null, stood = stood + now - pausedAt!!)
    }

    /** One of the phone's own that is over. */
    private data class Kept(val sport: Int, val seconds: Long, val slack: Long)

    private class Act(val name: String, val weight: Int, val can: () -> Boolean, val run: () -> Unit)

    private lateinit var random: Random
    private lateinit var telling: Telling
    private val done = mutableListOf<String>()

    /** The one that the phone began, which goes on here whatever becomes of the band. */
    private var own: Training? = null

    /** The one begun on the wrist. */
    private var worn: Training? = null

    /** That one as the app knew it when the band went out of reach, for as long as the app waits for it. */
    private var known: Training? = null

    /** How often it was paused or went on since then. */
    private var changed = 0
    private var near = true
    private var leftAt = 0L

    /** When the phone last knew that its own went on. */
    private var ownSeen = 0L
    private val kept = mutableListOf<Kept>()
    private val finished = mutableListOf<BandWorkout>()
    private var closedOnce = false

    private val phone get() = app.features.health.phone
    private fun now() = SystemClock.elapsedRealtime()
    private fun name(sport: Int) = app.getString(SportCodes.byCode(sport)!!.nameRes)
    private fun stored(): List<HealthStore.Workout> = app.features.health.store.workoutsIn(0, Long.MAX_VALUE)

    private val acts = listOf(
        Act("one begins on the wrist", 7, { band.exercise == null }) { beginsOnTheWrist() },
        Act("it is paused on the wrist", 4, { band.exercise?.let { it.counts && !it.paused } == true }) { wristPauses() },
        Act("it goes on, on the wrist", 7, { band.exercise?.paused == true }) { wristResumes() },
        Act("it is ended on the wrist", 4, { band.exercise?.counts == true }) { wristEnds() },
        Act("a page is only looked at on the wrist", 2, { band.exercise == null }) { looksOnly() },
        Act("one is begun on the phone", 7, { own == null }) { beginsOnThePhone() },
        Act("it is paused on the phone", 4, { own?.let { it.pausedAt == null } == true }) { phonePauses() },
        Act("it goes on, on the phone", 7, { own?.pausedAt != null }) { phoneResumes() },
        Act("it is ended on the phone", 4, { own != null }) { phoneEnds() },
        Act("the band goes out of reach", 5, { near }) { leaves() },
        Act("the band is back", 9, { !near }) { returns() },
        Act("minutes go by", 6, { true }) { minutes() },
        Act("Android closes the app", 4, { true }) { closes() },
        Act("a sync", 2, { near }) { app.features.health.syncer.sync(background = false) },
        Act("the phone is put away for a while", 2, { true }) {
            leave()
            minutes()
            comeBack()
        },
    )

    // --- on the wrist ---

    /**
     * The seconds that the band counts go by faster than those on the wall, so the end of a workout may lie ahead. Nobody begins one before the
     * last is over, and no two begin in one second.
     */
    private fun apart() {
        val last = maxOf(finished.maxOfOrNull { it.end } ?: 0, stored().maxOfOrNull { it.start } ?: 0, lastStart)
        while (System.currentTimeMillis() / 1000 <= last) Thread.sleep(50)
        lastStart = System.currentTimeMillis() / 1000
    }

    private var lastStart = 0L

    private fun beginsOnTheWrist() {
        apart()
        band.startWorkout(SPORTS.random(random), telling)
        assertTrue("the wrist never began it", await { band.exercise?.counts == true })
        worn = Training(band.exercise!!.sport, byPhone = false, now(), untold = !near)
    }

    /** What is paused or goes on out of reach, the app hears of too late to know when. Both, one after the other, it never hears of. */
    private fun unheard(it: Training): Training {
        if (near) return it
        changed++
        return it.copy(untold = true, hidden = it.hidden || known != null && changed > 1)
    }

    private fun wristPauses() {
        band.pauseWorkout()
        if (band.exercise!!.byPhone) own = own!!.pause(now()) else worn = unheard(worn!!.pause(now()))
    }

    private fun wristResumes() {
        band.resumeWorkout()
        if (band.exercise!!.byPhone) own = own!!.resume(now()) else worn = unheard(worn!!.resume(now()))
    }

    private fun wristEnds() {
        if (band.exercise!!.byPhone) {
            steady()
            band.finishWorkout()
            over(now())
        } else {
            // Nobody knows how long the band takes to write one down.
            band.training.filesAfterMs = random.nextLong(0, 25_000)
            finished += band.finishWorkout()
            worn = null
        }
    }

    private fun looksOnly() {
        band.openWorkoutPage(SPORTS.random(random))
        settle(random.nextLong(200, 6_000))
        band.leaveWorkoutPage()
    }

    // --- on the phone ---

    private fun beginsOnThePhone() {
        apart()
        val sport = SPORTS.random(random)
        phone.begin(sport)
        // Out of reach it can't, and the band has no room for two.
        if (!near || worn != null) return
        assertTrue("the phone never began it: ${phone.state.value}", await { phone.state.value.live != null })
        own = Training(sport, byPhone = true, now())
    }

    private fun phonePauses() {
        phone.pause()
        own = own!!.pause(now())
        ownSeen = now()
    }

    private fun phoneResumes() {
        phone.resume()
        own = own!!.resume(now())
        ownSeen = now()
    }

    private fun phoneEnds() {
        steady()
        phone.finish()
        over(now())
    }

    /** One of a minute is kept and a shorter one isn't: none ends near that line. */
    private fun steady() {
        val t = own ?: return
        if (t.pausedAt == null && t.time(now()) in 40_000..80_000) goes(Duration.ofSeconds(45))
    }

    /** The phone's own is over, and was at [at]. */
    private fun over(at: Long, slack: Long = 6) {
        val t = own!!
        val seconds = t.time(at) / 1_000
        if (seconds >= 60) kept += Kept(t.sport, seconds, slack)
        own = null
    }

    // --- time, the link and the app ---

    /** Near, no phone goes for long without a word from the band, which counts once a second: a long while is made of short ones. */
    private fun goes(time: Duration) {
        var left = time.toMillis()
        while (left > 0) {
            val step = if (near) minOf(left, 30_000) else left
            ShadowSystemClock.advanceBy(Duration.ofMillis(step))
            if (near) DelayClock.giveTime(1_100)
            settle(if (near) 1_200 else 300)
            left -= step
        }
    }

    private fun minutes() {
        goes(Duration.ofSeconds(random.nextLong(20, if (near) 150 else 420)))
        waits()
    }

    /** Ten minutes out of reach, and nobody knows any more. Nothing is asked near that line. */
    private fun waits() {
        if (near) return
        while (now() - leftAt in LINE || own?.pausedAt == null && now() - ownSeen in LINE) goes(Duration.ofMinutes(1))
        if (now() - leftAt > LINE.last) known = null
        if (own != null && own!!.pausedAt == null && now() - ownSeen > LINE.last) over(ownSeen, if (closedOnce) 36 else 6)
    }

    private fun leaves() {
        steady()
        band.carryAway(noticedAfterMs = random.nextLong(100, 3_000))
        gone()
        assertTrue("the phone never noticed", await { app.bandManager.link.value !is LinkState.Connected })
    }

    private fun gone() {
        near = false
        leftAt = now()
        ownSeen = leftAt
        known = worn
        changed = 0
    }

    private fun returns() {
        waits()
        band.turnOn()
        isBack()
    }

    private fun isBack() {
        connected()
        near = true
        // Another one was begun on the wrist meanwhile: this one was over by then.
        if (own != null && worn != null) over(minOf(ownSeen, now()), if (closedOnce) 36 else 6)
        // After so long it may as well be another one.
        worn = worn?.let { if (known == null || known!!.began != it.began) it.copy(untold = true) else it }
        known = null
    }

    private fun closes() {
        steady()
        // The app writes down every half a minute how far it is, by a clock that the jumps of [goes] don't move.
        settle(9_000)
        closedOnce = true
        val wasNear = near
        val at = now()
        closedByAndroid(away = random.nextLong(5, 200)) {
            if (near) {
                gone()
                // Closed, it saw nothing of what went by since.
                ownSeen = at
            }
            repeat(random.nextInt(3)) {
                val act = pick(acts.take(5))
                done += "  meanwhile: ${act.name}"
                act.run()
            }
        }
        waits()
        // Android starts the service again by itself, and that one calls for the band.
        assertTrue("nobody calls for the band", await { runServices(); app.bandManager.link.value !is LinkState.Idle })
        open()
        tap("Treinos")
        if (wasNear) isBack()
    }

    // --- what has to be true ---

    private fun problems(): List<String> = buildList {
        val now = now()
        val link = app.bandManager.link.value
        val s = app.features.health.workout.value
        if (near && link !is LinkState.Connected) return listOf(NO_LINK)
        val lostAt = s.lostSince(now, link)
        val goes = s.running || lostAt != null
        val tells = own ?: if (near) worn else known
        val shown = shade().filter { line -> SPORTS.any { name(it) in line } }
        val page = texts()
        fun differs(what: String, app: Any?, right: Any?) {
            if (app != right) add("$what: $app, not $right")
        }
        differs("whether one goes on", goes, tells != null)
        // Out of reach nothing gets to the wrist anyway.
        if (near) differs("the rule for workouts holds", !app.features.automations.lets(call = false, name = "Ana"), tells != null)
        if (tells != null && goes) {
            differs("its sport", s.sport, tells.sport)
            differs("begun on the phone", s.byPhone, tells.byPhone)
            differs("paused", s.pausedAt != null, tells.pausedAt != null)
            differs("out of reach", lostAt != null, !near)
            val told = s.startedAt?.let { (s.stoppedAt(lostAt) ?: now) - it }
            val right = tells.time(if (!near && !tells.byPhone) leftAt else now)
            when {
                told == null -> if (!tells.untold) add("no time is told")
                tells.hidden -> Unit
                abs(told - right) > SLACK_MS -> add("its time is ${told / 1000} s, not ${right / 1000} s")
            }
            val heart = band.counters.heartRate
            if (near && tells.pausedAt == null) differs("the pulse", s.pulse(now), heart)
            differs("notices of it", shown.size, 1)
            shown.singleOrNull()?.let { line ->
                differs("the notice names it", name(tells.sport) in line, true)
                differs("the notice says it is out of reach", "Sem contato" in line, !near)
                if (near) differs("the notice says it is paused", "Pausado" in line, tells.pausedAt != null)
                if (near && tells.pausedAt == null) differs("the notice has the pulse", "$heart bpm" in line, true)
            }
            differs("the card says it is out of reach", page.any { "SEM CONTATO" in it }, !near)
            if (near) differs("the card says it is paused", page.any { "Em pausa" in it }, tells.pausedAt != null)
        } else if (tells == null) {
            differs("notices of none", shown, emptyList<String>())
            for (word in listOf("AO VIVO", "SEM CONTATO", "Em pausa")) differs("the page says $word", page.any { word in it }, false)
        }
        if (near) {
            val e = band.exercise
            differs("the wrist has one", e != null, tells != null)
            if (e != null && tells != null && tells.byPhone) {
                differs("the wrist's is the phone's", e.byPhone, true)
                differs("the sport on the wrist", e.sport, tells.sport)
                differs("paused on the wrist", e.paused, tells.pausedAt != null)
                val seconds = e.shown[BandTraining.SECONDS] ?: 0
                if (abs(seconds - tells.time(now) / 1_000) > SLACK_MS / 1_000) add("the wrist shows $seconds s, not ${tells.time(now) / 1_000} s")
            }
            differs("those of the wrist that are kept", stored().filter { it.fromBand }.map { it.start }.sorted(), finished.map { it.start }.sorted())
            differs("the one still on its way", app.features.health.awaited.state.value, null)
        }
        val ours = stored().filter { it.fromPhone }.sortedBy { it.start }
        if (ours.size != kept.size || ours.zip(kept).any { (w, k) -> w.sport != k.sport || abs((w.durationS ?: 0) - k.seconds) > k.slack }) {
            add("of the phone's own are kept ${ours.map { it.sport to it.durationS }}, not $kept")
        }
    }

    private fun story() = "\nafter\n${done.joinToString("\n")}\nlog\n${app.bandManager.log.value.takeLast(25).joinToString("\n")}"

    private fun check() {
        waits()
        var since = DelayClock.now()
        val wrong = linkedSetOf<List<String>>()
        val fine = await {
            problems().also {
                if (it.isNotEmpty()) wrong += it
                // How long the app waits before it calls for a band again is a matter of its own.
                if (NO_LINK in it) since = DelayClock.now()
            }.isEmpty()
        }
        val took = Duration.ofNanos(DelayClock.now() - since).toMillis()
        done += "  $took ms, near $near, own $own, worn $worn, known $known"
        assertTrue("${problems()}, before that ${wrong.toList().takeLast(6)}, ${app.features.health.workout.value}${story()}", fine)
        assertTrue("only after $took ms: $wrong${story()}", took < 90_000)
        if (near) ownSeen = now()
        band.counters = band.counters.copy(heartRate = random.nextInt(75, 175))
    }

    private fun pick(among: List<Act>): Act {
        val can = among.filter { it.can() }
        var at = random.nextInt(can.sumOf { it.weight })
        return can.first { a -> (at < a.weight).also { at -= a.weight } }
    }

    private fun live(seed: Int, acts: Int) {
        random = Random(seed)
        telling = Telling.entries.random(random)
        done += "the band tells $telling"
        band.counters = Counters(4_000, 210, 112, 5)
        use()
        assertTrue("no sync came", await { app.features.health.syncer.status.value.lastSyncMillis != null })
        await { app.features.automations.view.value != null }
        app.features.automations.edit { listOf(AutomationRule("quiet", Trigger.WorkoutStarted, Action.LetThrough(Audience.NOBODY))) }
        tap("Treinos")
        check()
        repeat(acts) {
            val act = pick(this.acts)
            done += act.name
            runCatching(act.run).onFailure { throw AssertionError("${it.message}${story()}", it) }
            check()
        }
        done += "the end"
        if (!near) {
            returns()
            check()
        }
        if (own != null) phoneEnds()
        if (worn != null) wristEnds()
        check()
    }

    @Test
    fun `workouts in no order`() = live(seed = 18, acts = 40)

    @Test
    fun `workouts in another order`() = live(seed = 21, acts = 40)

    private companion object {
        /** Strength, running outdoors, running and walking indoors. */
        val SPORTS = listOf(308, 1, 3, 333)
        const val NO_LINK = "no link"
        const val SLACK_MS = 6_000L

        /** Around the ten minutes for which the app waits for a band out of reach. */
        val LINE = 8 * 60_000L..12 * 60_000L
    }
}
