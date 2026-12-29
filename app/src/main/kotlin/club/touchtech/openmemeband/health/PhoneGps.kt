package club.touchtech.openmemeband.health

import android.content.Context
import android.location.Location
import android.os.SystemClock
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.lastHeard
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.GpsLoan
import club.touchtech.openmemeband.protocol.activity.LiveSession
import club.touchtech.openmemeband.protocol.activity.LiveWorkout
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.activity.SportZones
import club.touchtech.openmemeband.protocol.activity.WorkoutMessage
import club.touchtech.openmemeband.protocol.features.Incoming
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Follows a workout begun on the wrist, and lends it the phone's GPS outdoors (the Band 10 has none): answer the band's 8/30,
 * stream a fix a second with 8/48 until the band reports the end, then have its record fetched ([AwaitedWorkout]). Points are also
 * kept on the phone as a fallback route.
 *
 * The question itself (8/30) says nothing about a workout: the page one begins from asks it too, and then the workout's own page
 * every five seconds for as long as it can be seen. What goes on is told by the start (8/26), by the numbers (8/50) and by the
 * band when asked (8/29). See docs/protocol/spec-activity-sleep-workouts.md §7.
 */
class PhoneGps(
    private val context: Context,
    private val connection: BandLink,
    private val scope: CoroutineScope,
    private val store: HealthStore,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Where each heart-rate zone of a sport starts; null while unknown. */
    private val zones: (sport: Int) -> List<Int>? = { null },
    /** See [WorkoutPulse]. */
    onNeedsPulse: (Boolean) -> Unit = {},
    /** The band says that the workout ended this moment, see [AfterWorkout]. Not told of an end that comes out later. */
    private val onOver: () -> Unit = {},
    /** The band has one going after all. If the last one told as over wasn't [Ended.sure], it may be that one. */
    private val onGoesOn: () -> Unit = {},
    private val onFinished: (Ended) -> Unit,
) {
    /** One that is over, or taken for over, whose record the band has yet to hand over. Its moments are in seconds since 1970. */
    data class Ended(
        val sport: Int?,
        /** When the app first heard of it. */
        val since: Long,
        /** Whether that was its start. Otherwise it may have begun long before. */
        val fromStart: Boolean,
        /** When it ended; null if nobody heard that. */
        val at: Long? = null,
        /** How long it ran, without its pauses; null if not known. */
        val seconds: Int? = null,
        /** When the band was last heard, if it has been out of reach for so long that nobody waits for the workout itself any more. */
        val lostAt: Long? = null,
        /** False while it is only taken for over: the band may still say that it goes on. */
        val sure: Boolean = true,
    )

    data class State(
        /** Lending the phone's location, to a workout or to the page that one may begin from. */
        val active: Boolean = false,
        /** A workout is going on, with or without the phone's location. */
        val running: Boolean = false,
        /** When it started, on the phone's own clock ([SystemClock.elapsedRealtime]) and moved on by each pause; null if unknown. */
        val startedAt: Long? = null,
        /** Set while it is paused. */
        val pausedAt: Long? = null,
        val sport: Int? = null,
        val fixes: Int = 0,
        /** Null while there is no recent reading: an old one is never kept as if it were the current one. */
        val heartRate: Int? = null,
        /** When the last pulse arrived, on the clock of [startedAt]; null before the first. */
        val pulseAt: Long? = null,
        val kcal: Int? = null,
        val distanceM: Int? = null,
        val note: String? = null,
        /** What the app works out while it runs; null before the band's first numbers. */
        val session: LiveSession.Snapshot? = null,
        /** When the band was last heard before the link dropped, while nobody knows whether it still runs ([running] is false then). */
        val lostAt: Long? = null,
        /** Begun by the phone ([PhoneWorkout]), which goes on with it out of the band's reach: [running] stays true then. */
        val byPhone: Boolean = false,
    ) {
        /** The pulse of the moment [now], on the clock of [startedAt]; null once the last one is too old to pass for it. */
        fun pulse(now: Long): Int? = heartRate?.takeIf { pulseAt == null || now - pulseAt <= WorkoutPulse.OLD_MS }

        /**
         * [lostAt] while the workout may still be going on out of reach. Both this and [pulse] go by the clock, since no timer of
         * this class runs while the phone sleeps.
         */
        fun lostSince(now: Long, link: LinkState): Long? =
            // Turned off by the user: there is no band to wait for. One of the phone's own doesn't wait: it goes on.
            lostAt?.takeIf { byPhone || link !is LinkState.Idle && link !is LinkState.Failed && now - it < SAME_WORKOUT_MS }

        /** When its time came to a stand: paused, or out of reach where nobody knows what came after. Null while it counts. */
        fun stoppedAt(lostAt: Long?): Long? = pausedAt ?: lostAt?.takeUnless { byPhone }
    }

    private val prefs = context.getSharedPreferences("phone_gps", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    val enabled: Boolean get() = prefs.getBoolean("enabled", true)

    @Synchronized
    fun setEnabled(on: Boolean) {
        prefs.edit().putBoolean("enabled", on).apply()
        if (!on) {
            loan.clear()
            stop("turned off")
        }
    }

    private val location = WorkoutGps(context, scope, onFix = ::onFix)
    private var replied = false

    /** Whether the band was last told that no place is found yet. */
    private var searching = false
    private val loan = GpsLoan()
    private var version = 2
    private var lastStats = 0L
    private var lastFixTime = 0L
    private var replyTimer: Job? = null
    private var watchdog: Job? = null
    private var quietWatch: Job? = null
    private var pulseWatch: Job? = null
    private var lostTimer: Job? = null

    /** When the band was last heard before the link dropped mid-workout; its stats after that mean it still runs. */
    private var cutAt: Long? = null
    private var session = LiveSession(null)

    /** Whether this workout has sent any 8/50. A strength workout may send none, so its silence means nothing. */
    private var heardStats = false

    /** Whether the band said that it began: its numbers alone may tell of it too. */
    private var begun = false

    /** The [first] and the [last] time that the band asked for the phone's location, and for which sport. */
    private class Question(val first: Long, val last: Long, val sport: Int)

    /** Since the band last said that one began or ended, or came back. */
    private var question: Question? = null

    /** When the band last said that it has this one going, and when it was last asked or came back. */
    private var saidAt = 0L
    private var checkedAt = 0L

    /** When it ended, so that what the band said before that and comes later counts for nothing. Null once another may have begun. */
    private var overAt: Long? = null

    private val pulses = WorkoutPulse(onNeedsPulse)

    /** When the app first heard of this workout, in seconds since 1970, to find its file after a sync. */
    private var startedOn: Long? = null

    /** The same moment on the clock that nobody can set. */
    private var startedOnClock = 0L

    /** Whether the link was lost after that, and the band came back with one going. Its end and the start of another one may have been missed. */
    private var wasCut = false

    /** Whether it goes on only as far as anyone knows: the band is back and has said nothing of it yet. */
    private var assumed = false

    /** Whether the link was lost during this workout, and the band is yet to say what became of it. */
    val unsure: Boolean @Synchronized get() = _state.value.let { it.lostAt != null || it.running && assumed }

    /** The start of a file that reached up to the moment it came. If the band lists files that still grow, it is of the workout that goes on. */
    private var growing: Long? = null
    private var counts = Counts()

    /** When it was last written down, see [KeptWorkout]. */
    private var keptAt = 0L
    private val lastWorkout = context.getSharedPreferences("last_live_workout", Context.MODE_PRIVATE)

    /** What each stream brought during the workout, for the diagnostic report. Not [whole] when the app missed a part of it. */
    private class Counts(val whole: Boolean = true) {
        var stats = 0
        var statsPulses = 0
        var statsCalories = 0
        var livePulses = 0
        var asked = 0
        var answers = 0
        var dayCalories: IntRange? = null
    }

    /** The numbers of the 8/50 fields the last workout brought that nobody has confirmed. */
    private var unknownFields: Set<Int> = emptySet()
    private var opens = 0
    private var sessions = 0

    /** Takes up the workout that was going on when Android closed the app. Until the band speaks it is out of reach, as after a lost link. */
    @Synchronized
    fun start() {
        val kept = KeptWorkout.read(context)
        if (kept == null || SystemClock.elapsedRealtime() - kept.seen !in 0..<SAME_WORKOUT_MS) return KeptWorkout.forget(context)
        LogBook.i("Workout: the app was closed in the middle of one")
        newSession(kept.sport, kept.session, whole = false)
        if (kept.pausedAt != null) session.pause()
        heardStats = kept.heardStats
        begun = kept.begun
        startedOn = kept.startedOn
        startedOnClock = kept.startedOnClock
        kept.loan?.let(loan::cut)
        _state.value = State(
            sport = kept.sport, startedAt = kept.startedAt, pausedAt = kept.pausedAt, kcal = kept.kcal, distanceM = kept.distanceM,
            session = kept.session?.let { session.snapshot() }, lostAt = kept.seen,
        )
        waitForBand(kept.seen)
    }

    @Synchronized
    fun onDisconnected() {
        overAt = null
        question = null
        // While it still says that the workout has the phone's location, to get that back.
        keep(now = true)
        // A page that is only open asks again.
        if (lentToWorkout()) loan.cut(answered = replied)
        stop("band disconnected")
        // Said again on every step of the reconnecting; only the first one cuts the workout.
        if (!_state.value.running) return
        val last = connection.lastHeard()
        ended(lostAt = last)
        waitForBand(last)
    }

    /** Out of reach [since] then. The band has a while to come back and show that the workout goes on. */
    private fun waitForBand(since: Long) {
        cutAt = since
        lostTimer = watch(LOST_CHECK_MS) {
            val waiting = SystemClock.elapsedRealtime() - since < SAME_WORKOUT_MS
            if (!waiting) {
                val end = told(lostAt = since, sure = false)
                _state.update { it.copy(lostAt = null) }
                KeptWorkout.forget(context)
                onFinished(end)
            }
            waiting
        }
    }

    /** Writes the workout down for [start] to find: [now] when something changed, otherwise every half minute. */
    private fun keep(now: Boolean = false) {
        val s = _state.value
        val clock = SystemClock.elapsedRealtime()
        if (!s.running || !now && clock - keptAt < KEEP_MS) return
        keptAt = clock
        KeptWorkout(
            s.sport, s.startedAt, s.pausedAt, s.kcal, s.distanceM, startedOn, startedOnClock, begun, heardStats,
            loan = replied.takeIf { lentToWorkout() }, session = s.session?.let { session.save() }, seen = connection.lastHeard(clock),
        ).write(context)
    }

    /**
     * Looks every [everyMs] until [look] says false, never in the middle of a message from the band. A timer stands still
     * while the phone sleeps, so [look] goes by the clock and not by how often it was asked.
     */
    private fun watch(everyMs: Long, look: () -> Boolean): Job = scope.launch {
        do {
            delay(everyMs)
            val more = synchronized(this@PhoneGps) { isActive && look() }
        } while (more)
    }

    /** One 8/47 update. It has the pulse of any workout, even of one that sends no 8/50. */
    @Synchronized
    fun onPulse(stats: RealtimeStats) {
        if (!_state.value.running) return
        stats.calories?.let { counts.dayCalories = (counts.dayCalories?.first ?: it)..it }
        val bpm = stats.heartRate?.takeIf { it in WorkoutPulse.POSSIBLE } ?: return
        val now = SystemClock.elapsedRealtime()
        counts.livePulses++
        if (!pulses.other(now, bpm)) return
        // While 8/50 arrives without a pulse, the session takes this one along with it.
        if (!heardStats || now - lastStats > WorkoutPulse.SAME_MOMENT_MS) session.add(now, WorkoutMessage.Stats(bpm, null, null, null))
        _state.update { it.copy(heartRate = bpm, pulseAt = now, session = session.snapshot()) }
        keep()
    }

    /**
     * After a sync: the band writes a workout's file when it ends, so finding it means the end was missed. Without one,
     * [reconnected] brings back a workout that sends no 8/50, as one that is paused, since nothing else would say that it goes on.
     */
    suspend fun onSynced(reconnected: Boolean = false) {
        val since = startedOn ?: return
        // The first to end after that. Its start says less: it may lie long before the app heard of it, and the workout before can have begun a moment ago.
        val file = withContext(io) {
            store.workoutsIn(since, System.currentTimeMillis() / 1000 + CLOCK_SLACK_S).lastOrNull { it.fromBand }
        }
        settle(file, reconnected)
    }

    @Synchronized
    private fun settle(file: HealthStore.Workout?, reconnected: Boolean) {
        val s = _state.value
        val heardOf = s.running && !assumed
        when {
            file != null && heardOf && goesOnDespite(file) -> Unit
            file != null && heardOf && goingAfter(file) -> anotherGoesOn()
            file != null -> {
                if (s.running || s.lostAt != null) {
                    LogBook.i("Workout: its file is here, so it is over")
                    loan.clear()
                    stop("workout finished")
                    ended()
                }
                // Also of one that was given up before its file came: its end is told no more.
                cutAt = null
                val rise = lastWorkout.getInt("rise", 0)
                val kcal = file.kcal ?: 0
                if (rise > 0 && kcal > 0) lastWorkout.edit().putInt("ratio", rise * 100 / kcal).apply()
                startedOn = null
            }
            reconnected && s.lostAt != null && (!heardStats || s.pausedAt != null) -> {
                goOn { it }
                assumed = true
            }
        }
    }

    /**
     * Numbers that still come say more than a file, unless it came whole after a lost link: then they are of another workout, begun out of
     * reach. A file that reaches up to now ends nothing: the band lists the night's while it grows, and nobody has checked that it never does
     * so with a workout's.
     */
    private fun goesOnDespite(file: HealthStore.Workout): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (endOf(file) > now - GROWING_S * 1000) {
            growing = file.start
            return true
        }
        // The workout before ended as this one began: a moment later even, by the band's clock.
        val since = startedOn ?: 0
        val before = file.start < since - CLOCKS_APART_S && file.end < since + CLOCKS_APART_S
        val missed = wasCut && !before && file.start != growing
        return !missed && heardStats && now - lastStats <= STATS_TIMEOUT_MS
    }

    /** Whether the band was heard to have one going after a lost link and after the end of [file]. */
    private fun goingAfter(file: HealthStore.Workout) = wasCut && (if (heardStats) maxOf(lastStats, saidAt) else saidAt) > endOf(file)

    /** The end of [file] on the clock that nobody can set. */
    private fun endOf(file: HealthStore.Workout) = startedOnClock + (file.end - (startedOn ?: 0)) * 1000

    /** The one known ended out of reach and another one began there. Since when that one runs isn't known, and what the other had counted isn't its own. */
    private fun anotherGoesOn() {
        LogBook.i("Workout: its file is here, so what goes on is another one")
        newSession(_state.value.sport, whole = false)
        if (_state.value.pausedAt != null) session.pause()
        markStart()
        goOn { it.copy(startedAt = null, session = null) }
        // Only its numbers may have told of it, and they don't say which sport it is.
        ask()
    }

    /** The band shows that the workout cut by the lost link still runs. */
    private fun goOn(change: (State) -> State) {
        if (cutAt != null) wasCut = true
        cutAt = null
        assumed = false
        onGoesOn()
        lostTimer?.cancel()
        lastStats = SystemClock.elapsedRealtime()
        checkedAt = lastStats
        _state.update { change(it.copy(running = true, lostAt = null)) }
        watchQuiet()
        watchPulse()
        // It has brought no pulse so far, so there is nothing to wait for.
        if (pulses.ownAt == null) pulses.ask(SystemClock.elapsedRealtime())
        if (!_state.value.active && enabled && canLocate()) loan.resume()?.let(::resume)
        keep(now = true)
    }

    @Synchronized
    fun onBand(event: Incoming) {
        if (event !is Incoming.Workout) return
        when (val m = event.message) {
            is WorkoutMessage.Open -> {
                onOpen(m)
                keep()
            }
            is WorkoutMessage.Status -> {
                onStatus(m)
                keep(now = true)
            }
            is WorkoutMessage.Running -> {
                onRunning(m)
                keep(now = true)
            }
            is WorkoutMessage.Answer -> Unit
            is WorkoutMessage.Stats -> {
                // Still in the queue when the link dropped or the workout ended: it says nothing about now.
                if (!connection.isReady || overAt != null) return
                val now = SystemClock.elapsedRealtime()
                lastStats = now
                assumed = false
                // It began while the link or the app was down, and the band won't say so again.
                val unheard = cutAt == null && !_state.value.running
                if (unheard) _state.update { State(active = it.active, sport = question?.sport, fixes = it.fixes, note = it.note) }
                // What is counted up never goes down: fewer calories are those of another one, begun out of reach. None may be a number not there yet.
                val fewer = m.calories in 1..<(_state.value.kcal ?: 0)
                val sure = if (unheard) false else cutAt?.let { at -> now - at < SAME_WORKOUT_MS && !fewer }
                if (sure == false) {
                    newSession(_state.value.sport, whole = false)
                    begun = false
                    markStart()
                    _state.update { it.copy(kcal = null, distanceM = null) }
                }
                // A pause may have ended unheard while the band was out of reach.
                if (sure == true) session.resume()
                heardStats = true
                counts.stats++
                if (m.calories != null) counts.statsCalories++
                val own = m.heartRate?.takeIf { it in WorkoutPulse.POSSIBLE }
                if (own != null) counts.statsPulses++
                val bpm = pulses.own(now, own)
                session.add(now, m.copy(heartRate = bpm))
                unknownFields += m.raw.fields
                _state.update {
                    it.copy(
                        heartRate = bpm ?: it.heartRate, pulseAt = if (bpm != null) now else it.pulseAt, distanceM = m.distanceM ?: it.distanceM, kcal = m.calories ?: it.kcal,
                        session = session.snapshot(),
                    )
                }
                if (sure != null) {
                    // After a long gap it may be another workout, and a pause may have ended unheard: how long it has run is then not known.
                    goOn { s -> s.copy(startedAt = s.startedAt.takeIf { sure && s.pausedAt == null }, pausedAt = null) }
                }
                lookForPulse()
                // Reconnected mid-workout: with its screen dark the band asks for nothing, so pick the stream back up.
                if (!_state.value.active && enabled && canLocate()) loan.resume()?.let(::resume)
                keep()
            }
        }
    }

    /** The band has one of the phone's own going ([PhoneWorkout]), so none of the wrist's any more. */
    @Synchronized
    fun giveWay() {
        val why = "the phone's own took its place"
        if (_state.value.running || cutAt != null) missedEnd(why) else if (_state.value.active) stop(why)
    }

    /** A page on the wrist asked and [PhoneWorkout] answered: one of the phone's own is just over. The next one may begin from that page. */
    @Synchronized
    fun overheard(m: WorkoutMessage.Open) {
        val now = SystemClock.elapsedRealtime()
        question = Question(question?.first ?: now, now, m.sport)
    }

    private fun canLocate() = location.allowed()

    /** Whether there is one that runs, or that may still do so out of reach or without a word. */
    private fun known() = _state.value.running || stillCut()

    /** Whether the location goes to the workout that runs, and not only to a page that may begin one. */
    private fun lentToWorkout() = with(_state.value) { active && running && sport?.let(Sports::wantsGps) != false }

    private fun markStart() {
        startedOn = System.currentTimeMillis() / 1000
        startedOnClock = SystemClock.elapsedRealtime()
        // A link lost before that cut another one.
        cutAt = null
        wasCut = false
        assumed = false
    }

    private fun newSession(sport: Int?, from: LiveSession.Saved? = null, whole: Boolean = true) {
        session = LiveSession(zones(sport ?: SportZones.ALL_SPORTS), from)
        unknownFields = emptySet()
        heardStats = false
        pulses.begin(SystemClock.elapsedRealtime())
        counts = Counts(whole)
    }

    /** With [lostAt] it isn't over, only out of reach. Said in one step: without it, even for a moment, it would look like the end. */
    private fun ended(lostAt: Long? = null) {
        quietWatch?.cancel()
        pulseWatch?.cancel()
        lostTimer?.cancel()
        pulses.letGo()
        if (_state.value.running) lastWorkout.edit().putString("streams", streams()).putInt("rise", counts.dayCalories?.takeIf { counts.whole }?.let { it.last - it.first } ?: 0).remove("ratio").apply()
        _state.update { it.copy(running = false, lostAt = lostAt, heartRate = it.heartRate.takeIf { lostAt == null }) }
        if (lostAt == null) KeptWorkout.forget(context)
    }

    /** [lookForPulse] every few seconds while the phone is awake. Asleep, only a message from the band makes it look. */
    private fun watchPulse() {
        pulseWatch?.cancel()
        pulseWatch = watch(PULSE_CHECK_MS) {
            lookForPulse()
            askAgain()
            keep()
            true
        }
    }

    /** Of a workout that began away from the phone the band tells no start and, but for one that uses GPS, no pause and no end: it has to be asked. */
    private fun askAgain() {
        if (SystemClock.elapsedRealtime() - checkedAt >= CHECK_EVERY_MS) ask()
    }

    private fun ask() {
        checkedAt = SystemClock.elapsedRealtime()
        counts.asked++
        connection.send(LiveWorkout.ask(), "is the workout still going on?", quiet = true)
    }

    /** Drops a pulse that got old, and asks for the general live stream for as long as the workout's own messages bring none. */
    private fun lookForPulse() {
        val now = SystemClock.elapsedRealtime()
        val s = _state.value
        if (s.heartRate != null && s.pulse(now) == null) _state.update { it.copy(heartRate = null) }
        val forgotten = s.pausedAt != null && now - s.pausedAt > SAME_WORKOUT_MS
        if (forgotten) pulses.letGo() else pulses.look(now)
    }

    /**
     * Without the phone's location nothing else notices a workout whose end never arrives. One that says nothing at all may be out
     * of reach, which ends nothing: a workout is over once the band goes on about other things, as it does when it is asked.
     */
    private fun watchQuiet() {
        quietWatch?.cancel()
        val since = SystemClock.elapsedRealtime()
        quietWatch = watch(QUIET_CHECK_MS) {
            val s = _state.value
            val heard = connection.lastHeard()
            val quiet = !s.active && s.pausedAt == null &&
                if (heardStats) heard - maxOf(lastStats, saidAt) > STATS_TIMEOUT_MS else heard - maxOf(since, saidAt) > NO_STATS_TIMEOUT_MS
            if (quiet) wentQuiet()
            !quiet
        }
    }

    /** No word of it for so long that it is taken as over. Should there be one again, it goes on, with its GPS. */
    private fun wentQuiet() {
        val end = told(sure = false)
        if (_state.value.active) loan.cut(answered = replied)
        stop("nothing heard of the workout for too long")
        ended()
        cutAt = SystemClock.elapsedRealtime()
        onFinished(end)
    }

    /** A page on the wrist wants the phone's location. It hears back each time, and only that: see the head of this class. */
    private fun onOpen(m: WorkoutMessage.Open) {
        // Still in the queue when the link dropped: nobody waits for the answer.
        if (!connection.isReady) return
        val now = SystemClock.elapsedRealtime()
        val before = question
        question = Question(before?.first ?: now, now, m.sport)
        opens++
        version = LiveWorkout.pickVersion(m.versions)
        // Asked every few seconds for hours: only what is new is worth a line in the log.
        val again = before?.sport == m.sport
        if (!again) LogBook.i("Workout: band asks for GPS (sport ${m.sport}, versions ${m.versions})")
        val why = if (!enabled) "phone GPS is off" else if (!canLocate()) "no location permission" else null
        val justOver = overAt.let { it != null && now - it <= WorkoutPulse.SAME_MOMENT_MS }
        if (!justOver) overAt = null
        when {
            // It asks indoors too. Say yes but lend no location, so that such a workout never gets a route.
            !Sports.wantsGps(m.sport) -> {
                if (!known()) stop("another sport's page is open")
                answer(LiveWorkout.CODE_OK, LiveWorkout.ACCURACY_LOW, "not needed (sport ${m.sport})", quiet = again)
            }
            why != null -> {
                _state.update { it.copy(note = "Band asked for GPS, but $why") }
                answer(LiveWorkout.CODE_NO_PERMISSION, LiveWorkout.ACCURACY_UNKNOWN, "refused ($why)", quiet = again)
            }
            // The page of that one, which is about to close.
            justOver -> agree("at the end", quiet = again)
            else -> lend(m.sport, again)
        }
        if (!_state.value.running) askAgain()
    }

    /** Turns the phone's location on for the page of [sport], so that it is there once the workout begins. */
    private fun lend(sport: Int, again: Boolean) {
        if (!known()) {
            loan.clear()
            _state.update { State(active = it.active, sport = sport, fixes = if (it.active) it.fixes else 0, note = it.note) }
        }
        if (_state.value.active) {
            // Otherwise the first yes is still to come, and soon.
            if (replied) agree("again", quiet = again)
            return
        }
        replied = false
        _state.update { it.copy(active = true, note = WAITING) }
        sessions++
        startListening()
        // Say yes after a few seconds even without a fix.
        replyTimer?.cancel()
        replyTimer = scope.launch {
            delay(REPLY_WITHOUT_FIX_MS)
            if (!replied && _state.value.active) reply("no fix yet")
        }
        startWatchdog()
    }

    private fun answer(code: Int, accuracy: Int, what: String, quiet: Boolean = false) =
        connection.send(LiveWorkout.openReply(code, version, accuracy), "workout GPS $what", quiet = quiet)

    @Synchronized
    private fun reply(why: String) {
        replied = true
        keep(now = true)
        agree(why)
    }

    /** Yes, and how good the phone's signal is: the wrist shows it in bars, or goes on searching while the phone does. */
    private fun agree(why: String, quiet: Boolean = false) {
        val signal = location.signal()
        searching = signal == LiveWorkout.ACCURACY_UNKNOWN
        answer(LiveWorkout.CODE_OK, signal, "ok ($why)", quiet)
    }

    private fun onStatus(m: WorkoutMessage.Status) {
        LogBook.i("Workout: status ${m.status} (sport ${m.sport}, ${m.fileIds.size} files)")
        assumed = false
        when (m.status) {
            0 -> {
                val asked = question
                question = null
                // The wrist counts 3, 2, 1 between its first question and the start. Without that it is one already going, said once more.
                if (asked == null || SystemClock.elapsedRealtime() - asked.first < COUNT_DOWN_MS) again(m.sport) else begins(m.sport ?: asked.sport)
            }
            1 -> {
                joinUnheard(m.sport)
                // Paused already before the link dropped: it went on and stopped again unheard, so the time is lost.
                if (stillCut()) goOn { s -> s.copy(startedAt = s.startedAt.takeIf { s.pausedAt == null }, pausedAt = null) }
                session.pause()
                _state.update { it.copy(note = "Paused", pausedAt = it.pausedAt ?: SystemClock.elapsedRealtime()) }
            }
            2 -> {
                joinUnheard(m.sport)
                // Running before the link dropped: the pause that ends now began unheard, so the time is lost.
                if (stillCut()) goOn { s -> s.copy(startedAt = s.startedAt.takeIf { s.pausedAt != null }) }
                session.resume()
                val now = SystemClock.elapsedRealtime()
                // The band says nothing while paused; it gets the usual time to speak up again.
                lastStats = now
                // The time paused is left out of how long it has run.
                _state.update { it.copy(note = "Running", startedAt = it.startedAt?.plus(now - (it.pausedAt ?: now)), pausedAt = null) }
            }
            3 -> {
                question = null
                // Still in the queue when the link dropped: that was not now. Told before the pulse is let go of, so that it goes on without a break.
                if (connection.isReady) onOver()
                // Said twice, it is the same end.
                val again = overAt != null && !_state.value.running && cutAt == null
                finished(told(m.sport, at = connection.lastHeard()).takeUnless { again })
                LogBook.i(liveFields())
            }
        }
    }

    /** It is over, and [end] is what there is to tell of that. */
    private fun finished(end: Ended?) {
        loan.clear()
        stop("workout finished")
        cutAt = null
        overAt = SystemClock.elapsedRealtime()
        ended()
        end?.let(onFinished)
    }

    private fun missedEnd(why: String) {
        LogBook.i("Workout: its end was missed, $why")
        finished(told())
    }

    /** What is known of the one that is over, or given up, for whoever waits for its record. [at] and [lostAt] are on the clock that nobody can set. */
    private fun told(sport: Int? = null, at: Long? = null, lostAt: Long? = null, sure: Boolean = true): Ended {
        val s = _state.value
        // The band can also end one that the app never heard of.
        val since = startedOn.takeIf { s.running || cutAt != null }
        val ran = if (at == null || since == null || s.startedAt == null) null else (s.pausedAt ?: at) - s.startedAt
        return Ended(
            sport ?: s.sport, since ?: (System.currentTimeMillis() / 1000 - UNHEARD_S), fromStart = since != null && counts.whole,
            at?.let(::dated), ran?.let { (it / 1000).toInt() }, lostAt?.let(::dated), sure,
        )
    }

    /** The date of [moment], which is on the clock that nobody can set. */
    private fun dated(moment: Long) = (System.currentTimeMillis() - (SystemClock.elapsedRealtime() - moment)) / 1000

    /** It begins this moment. One still taken as going on has ended without a word. */
    private fun begins(sport: Int) {
        if (known()) missedEnd("another one begins")
        overAt = null
        cutAt = null
        lostTimer?.cancel()
        newSession(sport)
        begun = true
        markStart()
        val now = SystemClock.elapsedRealtime()
        checkedAt = now
        saidAt = now
        val outdoors = Sports.wantsGps(sport)
        if (!outdoors) stop("the workout needs none")
        _state.update { State(active = it.active, running = true, startedAt = now, sport = sport, fixes = if (it.active) it.fixes else 0, note = "Workout running") }
        if (outdoors && !_state.value.active && enabled && canLocate()) resume(answered = true)
        watchQuiet()
        watchPulse()
        // Not left to a timer: with the phone in a pocket none runs, and a workout that sends no 8/50 wakes it no more.
        pulses.ask(now)
    }

    /** Of a workout nobody knew of: it began while the link or the app was down. How long it has run isn't known. */
    private fun joinUnheard(sport: Int?) {
        if (sport != null && !Sports.wantsGps(sport)) stop("the workout needs none")
        if (known()) return
        _state.update { State(active = it.active, sport = sport, fixes = it.fixes, note = it.note) }
        newSession(sport, whole = false)
        begun = true
        overAt = null
        markStart()
        goOn { it }
    }

    /** The band has [sport] going, and it didn't begin just now. */
    private fun hasGoing(sport: Int) {
        val before = _state.value.sport
        if (known() && before != null && before != sport) missedEnd("another one is going")
        joinUnheard(sport)
        if (stillCut()) goOn { it }
        assumed = false
        begun = true
        _state.update { it.copy(sport = sport) }
        saidAt = SystemClock.elapsedRealtime()
    }

    /** Outdoors the band says the start again once the link is back, to get the phone's location for the workout it has going. */
    private fun again(sport: Int?) {
        hasGoing(sport ?: return)
        if (_state.value.active || !Sports.wantsGps(sport) || !enabled || !canLocate()) return
        loan.clear()
        resume(answered = true)
    }

    /** What the band has going, when asked. It says neither since when nor how long it stood still. */
    private fun onRunning(m: WorkoutMessage.Running) {
        // Still in the queue when the link dropped: it says nothing about now.
        if (!connection.isReady) return
        counts.answers++
        val sport = m.sport
        if (sport == null) {
            // A band that never named one of the wrist's may not do so at all: nobody has seen a real one answer this.
            if ((_state.value.running || cutAt != null) && prefs.getBoolean(NAMES_THEM, false)) missedEnd("the band has none going")
            return
        }
        prefs.edit().putBoolean(NAMES_THEM, true).apply()
        hasGoing(sport)
        if (m.paused == (_state.value.pausedAt != null)) return
        if (m.paused) session.pause() else session.resume()
        // It changed and nobody heard when.
        _state.update { it.copy(startedAt = null, pausedAt = if (m.paused) saidAt else null) }
    }

    private fun stillCut() = cutAt?.let { SystemClock.elapsedRealtime() - it < SAME_WORKOUT_MS } == true

    private fun resume(answered: Boolean) {
        replied = answered
        searching = false
        LogBook.i("Workout: lending the location to the one going on")
        _state.update { it.copy(active = true, note = WAITING) }
        startListening()
        startWatchdog()
    }

    private fun startWatchdog() {
        watchdog?.cancel()
        lastStats = SystemClock.elapsedRealtime()
        watchdog = watch(QUIET_CHECK_MS) {
            if (!lentToWorkout()) {
                val wanted = question.let { it != null && SystemClock.elapsedRealtime() - it.last <= STATS_TIMEOUT_MS }
                if (!wanted) stop("nobody asks for it any more")
                return@watch wanted
            }
            // Paused, the band can go quiet without the workout being over; only a very long pause is a lost end.
            // The same goes for a workout that never sent any numbers: its silence says nothing.
            val limit = if (_state.value.pausedAt != null || !heardStats) PAUSE_TIMEOUT_MS else STATS_TIMEOUT_MS
            val quiet = connection.lastHeard() - maxOf(lastStats, saidAt) > limit
            if (quiet) wentQuiet()
            !quiet
        }
    }

    private fun startListening() = location.start { _state.update { it.copy(note = "Location unavailable") } }

    private fun stop(why: String) {
        replyTimer?.cancel()
        watchdog?.cancel()
        if (location.stop()) LogBook.i("Workout: GPS stopped ($why), ${_state.value.fixes} fixes sent")
        replied = false
        if (_state.value.active) _state.update { it.copy(active = false, note = "Stopped: $why") }
    }

    private fun onFix(place: Location) {
        if (!_state.value.active) return
        val fix = place.toFix()
        if (fix.time == lastFixTime) return
        lastFixTime = fix.time
        if (!replied || searching) reply("first fix")
        // No position or log line: only the count.
        connection.send(LiveWorkout.location(fix, place.signal()), "workout location", quiet = true)
        _state.update { it.copy(fixes = it.fixes + 1, note = "Sharing location") }
        // Where the phone was while a page was only open is part of no workout.
        if (!_state.value.running) return
        scope.launch(io) {
            store.whenRoom { putRoute(0, listOf(HealthStore.Point(fix.time, fix.lat, fix.lon, fix.altitudeM, fix.accuracyM?.toDouble())), source = 1) }
        }
    }

    fun report(): List<String> = listOf(
        "Phone GPS: ${if (enabled) "on" else "off"}, permission ${canLocate()}, band asked $opens times, sessions $sessions, " +
            "fixes sent ${_state.value.fixes}, ${_state.value.note ?: "idle"}",
        liveFields(),
        "Last live workout: ${if (_state.value.running) streams() else lastWorkout.getString("streams", null) ?: "none"}" +
            if (lastWorkout.contains("ratio")) "; 8/47 calories rose ${lastWorkout.getInt("ratio", 0)}% of the workout file's" else "",
    )

    /** How much each stream brought. Never the values. */
    private fun streams(): String = with(counts) {
        "$stats of 8/50 ($statsPulses with a pulse, $statsCalories with calories), $livePulses pulses of 8/47, " +
            "${if (begun) "its start said" else "no word of its start"}${if (whole) "" else ", not counted from its start"}" +
            ", asked $asked times whether it went on, $answers answers"
    }

    /** Which unconfirmed 8/50 fields came, and in what unit each fits what distance and steps say. Never their values. */
    private fun liveFields(): String = "Live workout fields beyond 1-4: ${unknownFields.sorted().ifEmpty { "none" }}" +
        LiveSession.Field.entries.map { it to session.check(it) }.filter { (_, check) -> check.compared > 0 }
            .joinToString("") { (field, check) -> "; ${field.name.lowercase()} ${check.unit ?: "no unit fits"} (${check.matched} of ${check.compared})" }

    companion object {
        private const val WAITING = "Waiting for a GPS fix"
        private const val REPLY_WITHOUT_FIX_MS = 4_000L

        /** A little less than the three seconds that the wrist counts, as either message may be late. */
        private const val COUNT_DOWN_MS = 2_000L
        private const val STATS_TIMEOUT_MS = 60_000L

        /** A workout that never sends stats is taken as over after this long. */
        private const val NO_STATS_TIMEOUT_MS = 4 * 3_600_000L

        /** A pause this long means the end was missed; the location must not stay on for nothing. */
        private const val PAUSE_TIMEOUT_MS = 2 * 3_600_000L
        private const val SAME_WORKOUT_MS = 10 * 60_000L
        private const val QUIET_CHECK_MS = 10_000L

        /** The screens stop showing it by the clock, and nothing of it is there until this has looked as well. */
        private const val LOST_CHECK_MS = 5_000L
        private const val KEEP_MS = 30_000L
        private const val CHECK_EVERY_MS = 60_000L

        /** How long ago one that nobody knew of may have ended. */
        private const val UNHEARD_S = 60L

        /** Set once the band has answered 8/29 with a workout begun on the wrist. */
        private const val NAMES_THEM = "names_wrist_workouts"

        private const val PULSE_CHECK_MS = 5_000L
        private const val CLOCK_SLACK_S = 60L

        /** How far the clocks of the band and the phone may be apart: the phone sets the band's each time they connect. */
        private const val CLOCKS_APART_S = 10L
        private const val GROWING_S = 120L
    }
}
