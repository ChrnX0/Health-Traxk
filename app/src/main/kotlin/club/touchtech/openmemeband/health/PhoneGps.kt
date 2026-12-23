package club.touchtech.openmemeband.health

import android.content.Context
import android.location.Location
import android.os.SystemClock
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.data.LinkState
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
 * Lends the phone's GPS to an outdoor workout started on the band (the Band 10 has none):
 * answer the band's 8/30, stream a fix a second with 8/48 until the band reports the end, then sync
 * the workout files. Points are also kept on the phone as a fallback route.
 * See docs/protocol/spec-activity-sleep-workouts.md §7.
 */
class PhoneGps(
    private val context: Context,
    private val connection: BandLink,
    private val scope: CoroutineScope,
    private val store: HealthStore,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Where each heart-rate zone of a sport starts; null while unknown. */
    private val zones: (sport: Int) -> List<Int>? = { null },
    /**
     * True: the workout's own messages (8/50) bring no pulse, so it has to come from the band's general live stream (8/47).
     * Said again while that stream stays silent. False: no longer needed.
     */
    private val onNeedsPulse: (Boolean) -> Unit = {},
    private val onFinished: () -> Unit,
) {
    data class State(
        /** Lending the phone's location. */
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
        /** When the link dropped mid-workout, while nobody knows whether it still runs ([running] is false then). */
        val lostAt: Long? = null,
        /** Begun by the phone ([PhoneWorkout]), which goes on with it out of the band's reach: [running] stays true then. */
        val byPhone: Boolean = false,
    ) {
        /** The pulse of the moment [now], on the clock of [startedAt]; null once the last one is too old to pass for it. */
        fun pulse(now: Long): Int? = heartRate?.takeIf { pulseAt == null || now - pulseAt <= PULSE_OLD_MS }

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

    private val location = PhoneLocation(context, scope, ::onFix)
    private var replied = false
    private val loan = GpsLoan()
    private var version = 2
    private var lastStats = 0L
    private var lastFixTime = 0L
    private var replyTimer: Job? = null
    private var watchdog: Job? = null
    private var quietWatch: Job? = null
    private var pulseWatch: Job? = null
    private var lostTimer: Job? = null

    /** When the link dropped mid-workout; its stats after that mean it still runs. */
    private var cutAt: Long? = null
    private var session = LiveSession(null)

    /** Whether this workout has sent any 8/50. A strength workout may send none, so its silence means nothing. */
    private var heardStats = false

    /** Whether the band said that it began. Backing out while it still looks for the GPS may end it without a word. */
    private var begun = false

    /** The band asked for the phone's location, as it does before any workout begins. A start without that is of one already going. */
    private var asked = false

    /** When the band last said that it has this one going, and when it was last asked or came back. */
    private var saidAt = 0L
    private var checkedAt = 0L

    /** The band said that it ended, so an 8/50 still on its way says nothing. Until the link drops: another may begin unheard then. */
    private var over = false

    /** When 8/50 last brought a pulse. */
    private var statsPulseAt: Long? = null

    /** Since when it has brought one without a gap. */
    private var steadySince = 0L

    /** From when on 8/50 could have brought its first pulse. */
    private var pulseDueSince = 0L

    /** The last pulse of 8/47 and when it came. */
    private var livePulse: Pair<Long, Int>? = null
    private var needsPulse = false
    private var askedAt = 0L

    /** When the app first heard of this workout, in seconds since 1970, to find its file after a sync. */
    private var startedOn: Long? = null

    /** The same moment on the clock that nobody can set. */
    private var startedOnClock = 0L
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
        over = false
        asked = false
        if (_state.value.active) loan.cut(answered = replied)
        stop("band disconnected")
        // Said again on every step of the reconnecting; only the first one cuts the workout.
        if (!_state.value.running) return
        val now = SystemClock.elapsedRealtime()
        ended(lostAt = now)
        waitForBand(now)
    }

    /** Out of reach [since] then. The band has a while to come back and show that the workout goes on. */
    private fun waitForBand(since: Long) {
        cutAt = since
        lostTimer = watch(LOST_CHECK_MS) {
            val waiting = SystemClock.elapsedRealtime() - since < SAME_WORKOUT_MS
            if (!waiting) {
                _state.update { it.copy(lostAt = null) }
                KeptWorkout.forget(context)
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
            loan = replied.takeIf { s.active }, session = s.session?.let { session.save() }, seen = clock,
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
        val bpm = stats.heartRate?.takeIf { it in PULSE } ?: return
        val now = SystemClock.elapsedRealtime()
        counts.livePulses++
        livePulse = now to bpm
        if (recent(statsPulseAt, now)) return
        // While 8/50 arrives without a pulse, the session takes this one along with it.
        if (!heardStats || now - lastStats > SAME_MOMENT_MS) session.add(now, WorkoutMessage.Stats(bpm, null, null, null))
        _state.update { it.copy(heartRate = bpm, pulseAt = now, session = session.snapshot()) }
        keep()
    }

    private fun recent(at: Long?, now: Long) = at != null && now - at <= SAME_MOMENT_MS

    /**
     * After a sync: the band writes a workout's file when it ends, so finding it means the end was missed. Without one,
     * [reconnected] brings back a workout that sends no 8/50, as one that is paused, since nothing else would say that it goes on.
     */
    suspend fun onSynced(reconnected: Boolean = false) {
        val since = startedOn ?: return
        // The first to end after that. Its start says less: it may lie long before the app heard of it, and the workout before can have begun a moment ago.
        val file = withContext(io) {
            store.workoutsIn(since, System.currentTimeMillis() / 1000 + CLOCK_SLACK_S).lastOrNull { !it.confirmed && !it.fromFile && !it.imported }
        }
        settle(file, reconnected)
    }

    @Synchronized
    private fun settle(file: HealthStore.Workout?, reconnected: Boolean) {
        val s = _state.value
        when {
            file != null && s.running && goesOnDespite(file) -> Unit
            file != null -> {
                if (s.running || s.lostAt != null) {
                    LogBook.i("Workout: its file is here, so it is over")
                    loan.clear()
                    stop("workout finished")
                    cutAt = null
                    ended()
                }
                val rise = lastWorkout.getInt("rise", 0)
                val kcal = file.kcal ?: 0
                if (rise > 0 && kcal > 0) lastWorkout.edit().putInt("ratio", rise * 100 / kcal).apply()
                startedOn = null
            }
            reconnected && s.lostAt != null && (!heardStats || s.pausedAt != null) -> goOn { it }
        }
    }

    /**
     * Numbers that still come say more than a file. Nor does a file that reaches up to now end it: the band lists the night's
     * while it grows, and nobody has checked that it never does so with a workout's.
     */
    private fun goesOnDespite(file: HealthStore.Workout) =
        (heardStats && SystemClock.elapsedRealtime() - lastStats <= STATS_TIMEOUT_MS) ||
            file.end - (startedOn ?: 0) > (SystemClock.elapsedRealtime() - startedOnClock) / 1000 - GROWING_S

    /** The band shows that the workout cut by the lost link still runs. */
    private fun goOn(change: (State) -> State) {
        cutAt = null
        lostTimer?.cancel()
        lastStats = SystemClock.elapsedRealtime()
        checkedAt = lastStats
        _state.update { change(it.copy(running = true, lostAt = null)) }
        watchQuiet()
        watchPulse()
        // It has brought no pulse so far, so there is nothing to wait for.
        if (statsPulseAt == null) needPulse(true)
        if (!_state.value.active && enabled && canLocate()) loan.resume()?.let(::resume)
        keep(now = true)
    }

    @Synchronized
    fun onBand(event: Incoming) {
        if (event !is Incoming.Workout) return
        when (val m = event.message) {
            is WorkoutMessage.Open -> {
                onOpen(m)
                keep(now = true)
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
                if (!connection.isReady || over) return
                val now = SystemClock.elapsedRealtime()
                lastStats = now
                // It began while the link or the app was down, and the band won't say so again.
                val unheard = cutAt == null && !_state.value.running
                if (unheard) _state.value = State()
                val sure = if (unheard) false else cutAt?.let { at -> now - at < SAME_WORKOUT_MS }
                if (sure == false) {
                    newSession(_state.value.sport, whole = false)
                    markStart()
                }
                // A pause may have ended unheard while the band was out of reach.
                if (sure == true) session.resume()
                heardStats = true
                counts.stats++
                if (m.calories != null) counts.statsCalories++
                val own = m.heartRate?.takeIf { it in PULSE }
                if (own != null) {
                    counts.statsPulses++
                    if (statsPulseAt?.let { now - it <= PULSE_WAIT_MS } != true) steadySince = now
                    statsPulseAt = now
                }
                val bpm = own ?: livePulse?.takeIf { recent(it.first, now) }?.second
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
                // Reconnected mid-workout: the band won't ask again, so pick the stream back up.
                if (!_state.value.active && enabled && canLocate()) loan.resume()?.let(::resume)
                keep()
            }
        }
    }

    /** The band has one of the phone's own going ([PhoneWorkout]), so none of the wrist's any more. */
    @Synchronized
    fun giveWay() {
        if (_state.value.running || cutAt != null) missedEnd("the phone's own took its place")
    }

    private fun canLocate() = location.allowed()

    /** The state for a workout of [sport]; the band repeats 8/30, which must not start the time again. */
    private fun started(sport: Int, active: Boolean, note: String?): State {
        val now = _state.value
        cutAt = null
        lostTimer?.cancel()
        watchQuiet()
        val same = now.running && now.sport == sport
        over = false
        if (!same) {
            newSession(sport)
            begun = false
            markStart()
            checkedAt = SystemClock.elapsedRealtime()
            watchPulse()
        }
        return State(
            active = active, running = true, sport = sport, note = note,
            startedAt = if (same) now.startedAt else SystemClock.elapsedRealtime(),
            pausedAt = now.pausedAt.takeIf { same },
            heartRate = now.heartRate.takeIf { same }, pulseAt = now.pulseAt.takeIf { same }, distanceM = now.distanceM.takeIf { same }, kcal = now.kcal.takeIf { same },
            session = now.session.takeIf { same },
        )
    }

    private fun markStart() {
        startedOn = System.currentTimeMillis() / 1000
        startedOnClock = SystemClock.elapsedRealtime()
    }

    private fun newSession(sport: Int?, from: LiveSession.Saved? = null, whole: Boolean = true) {
        session = LiveSession(zones(sport ?: SportZones.ALL_SPORTS), from)
        unknownFields = emptySet()
        heardStats = false
        statsPulseAt = null
        livePulse = null
        counts = Counts(whole)
    }

    /** With [lostAt] it isn't over, only out of reach. Said in one step: without it, even for a moment, it would look like the end. */
    private fun ended(lostAt: Long? = null) {
        quietWatch?.cancel()
        pulseWatch?.cancel()
        lostTimer?.cancel()
        needPulse(false)
        if (_state.value.running) lastWorkout.edit().putString("streams", streams()).putInt("rise", counts.dayCalories?.takeIf { counts.whole }?.let { it.last - it.first } ?: 0).remove("ratio").apply()
        _state.update { it.copy(running = false, lostAt = lostAt, heartRate = it.heartRate.takeIf { lostAt == null }) }
        if (lostAt == null) KeptWorkout.forget(context)
    }

    private fun needPulse(on: Boolean) {
        if (!on && !needsPulse) return
        needsPulse = on
        if (on) askedAt = SystemClock.elapsedRealtime()
        onNeedsPulse(on)
    }

    /** [lookForPulse] every few seconds while the phone is awake. Asleep, only a message from the band makes it look. */
    private fun watchPulse() {
        pulseWatch?.cancel()
        pulseDueSince = SystemClock.elapsedRealtime()
        pulseWatch = watch(PULSE_CHECK_MS) {
            lookForPulse()
            askAgain()
            keep()
            true
        }
    }

    /** The band tells of no pause and no end when the workout began, or went on, away from the phone. */
    private fun askAgain() {
        val now = SystemClock.elapsedRealtime()
        if (now - checkedAt < CHECK_EVERY_MS) return
        checkedAt = now
        counts.asked++
        connection.send(LiveWorkout.ask(), "is the workout still going on?", quiet = true)
    }

    /** Drops a pulse that got old, and asks for the general live stream for as long as the workout's own messages bring none. */
    private fun lookForPulse() {
        val now = SystemClock.elapsedRealtime()
        val s = _state.value
        if (s.heartRate != null && s.pulse(now) == null) _state.update { it.copy(heartRate = null) }
        val forgotten = s.pausedAt != null && now - s.pausedAt > SAME_WORKOUT_MS
        val last = statsPulseAt
        when {
            forgotten -> needPulse(false)
            now - (last ?: pulseDueSince) > PULSE_WAIT_MS ->
                if (!needsPulse || now - maxOf(askedAt, livePulse?.first ?: 0L) > PULSE_ASK_AGAIN_MS) needPulse(true)
            // One pulse now and then would switch the other stream on and off all the time.
            last != null && now - steadySince >= STEADY_MS -> needPulse(false)
        }
    }

    /** Without the phone's location nothing else notices a workout whose end never arrives. */
    private fun watchQuiet() {
        quietWatch?.cancel()
        val since = SystemClock.elapsedRealtime()
        quietWatch = watch(QUIET_CHECK_MS) {
            val s = _state.value
            val now = SystemClock.elapsedRealtime()
            val quiet = !s.active && s.pausedAt == null &&
                if (heardStats) now - maxOf(lastStats, saidAt) > STATS_TIMEOUT_MS else now - maxOf(since, saidAt) > NO_STATS_TIMEOUT_MS
            if (quiet) wentQuiet()
            !quiet
        }
    }

    /** Silent for so long that it is taken as over. Should it speak again, it goes on, with its GPS. */
    private fun wentQuiet() {
        if (_state.value.active) loan.cut(answered = replied)
        stop("nothing heard of the workout for too long")
        ended()
        cutAt = SystemClock.elapsedRealtime()
    }

    private fun onOpen(m: WorkoutMessage.Open) {
        opens++
        asked = true
        loan.clear()
        version = LiveWorkout.pickVersion(m.versions)
        LogBook.i("Workout: band asks for GPS (sport ${m.sport}, versions ${m.versions})")
        if (!Sports.wantsGps(m.sport)) {
            // The band asks at the start of every workout. Say yes but lend no
            // location to an indoor or strength workout, so it never gets a route.
            stop("another workout started")
            connection.send(LiveWorkout.openReply(LiveWorkout.CODE_OK, version, LiveWorkout.ACCURACY_LOW), "workout GPS not needed (sport ${m.sport})")
            _state.value = started(m.sport, active = false, note = null)
            return
        }
        if (!enabled || !canLocate()) {
            val why = if (!enabled) "phone GPS is off" else "no location permission"
            connection.send(LiveWorkout.openReply(LiveWorkout.CODE_NO_PERMISSION, version, LiveWorkout.ACCURACY_UNKNOWN), "workout GPS refused ($why)")
            _state.value = started(m.sport, active = false, note = "Band asked for GPS, but $why")
            return
        }
        if (_state.value.active && replied) {
            // The band repeats 8/30 until it hears back; answer again.
            connection.send(LiveWorkout.openReply(LiveWorkout.CODE_OK, version, LiveWorkout.ACCURACY_HIGH), "workout GPS ok (again)")
            return
        }
        replied = false
        _state.value = started(m.sport, active = true, note = "Waiting for a GPS fix")
        sessions++
        startListening()
        // Newer firmware stops repeating 8/30 quickly: say yes after a few seconds even without a fix.
        replyTimer?.cancel()
        replyTimer = scope.launch {
            delay(REPLY_WITHOUT_FIX_MS)
            if (!replied && _state.value.active) reply("no fix yet")
        }
        startWatchdog()
    }

    @Synchronized
    private fun reply(why: String) {
        replied = true
        keep(now = true)
        connection.send(LiveWorkout.openReply(LiveWorkout.CODE_OK, version, LiveWorkout.ACCURACY_HIGH), "workout GPS ok ($why)")
    }

    private fun onStatus(m: WorkoutMessage.Status) {
        LogBook.i("Workout: status ${m.status} (sport ${m.sport}, ${m.fileIds.size} files)")
        when (m.status) {
            0 -> {
                if (!asked) return again(m.sport)
                asked = false
                if (!_state.value.running) _state.value = started(m.sport ?: 0, _state.value.active, null)
                begun = true
                newSession(_state.value.sport)
                markStart()
                _state.update { it.copy(note = "Workout running", startedAt = SystemClock.elapsedRealtime(), pausedAt = null, session = null) }
                // Not left to a timer: with the phone in a pocket none runs, and a workout that sends no 8/50 wakes it no more.
                if (!needsPulse) needPulse(true)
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
                finished()
                LogBook.i(liveFields())
            }
        }
    }

    /** The band says that it is over, and has its files ready in a moment. */
    private fun finished() {
        loan.clear()
        stop("workout finished")
        cutAt = null
        over = true
        ended()
        scope.launch {
            delay(FILES_READY_DELAY_MS)
            onFinished()
        }
    }

    private fun missedEnd(why: String) {
        LogBook.i("Workout: its end was missed, $why")
        finished()
    }

    /** Of a workout nobody knew of: it began while the link or the app was down. How long it has run isn't known. */
    private fun joinUnheard(sport: Int?) {
        if (_state.value.running || stillCut()) return
        _state.value = State(sport = sport)
        newSession(sport, whole = false)
        begun = true
        over = false
        markStart()
        goOn { it }
    }

    /** The band has [sport] going, and it didn't begin just now. */
    private fun hasGoing(sport: Int) {
        val known = _state.value.sport
        if ((_state.value.running || stillCut()) && known != null && known != sport) missedEnd("another one is going")
        joinUnheard(sport)
        if (stillCut()) goOn { it }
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
            // While it waits for the phone's location it hasn't begun. And a band that never named one of the wrist's may not
            // do so at all: nobody has seen a real one answer this.
            val known = _state.value.running && begun || cutAt != null
            if (known && prefs.getBoolean(NAMES_THEM, false)) missedEnd("the band has none going")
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
        LogBook.i("Workout: stats without a GPS session; resuming location")
        _state.update { it.copy(active = true, note = "Resumed after reconnect") }
        startListening()
        startWatchdog()
    }

    private fun startWatchdog() {
        watchdog?.cancel()
        lastStats = SystemClock.elapsedRealtime()
        watchdog = watch(QUIET_CHECK_MS) {
            // Paused, the band can go quiet without the workout being over; only a very long pause is a lost end.
            // The same goes for a workout that began and never sent any numbers: its silence says nothing.
            val limit = if (_state.value.pausedAt != null || (begun && !heardStats)) PAUSE_TIMEOUT_MS else STATS_TIMEOUT_MS
            val quiet = SystemClock.elapsedRealtime() - maxOf(lastStats, saidAt) > limit
            if (quiet) {
                wentQuiet()
                onFinished()
            }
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

    private fun onFix(location: Location) {
        if (!_state.value.active) return
        val fix = location.toFix()
        if (fix.time == lastFixTime) return
        lastFixTime = fix.time
        if (!replied) reply("first fix")
        val level = when {
            !location.hasAccuracy() -> LiveWorkout.ACCURACY_UNKNOWN
            location.accuracy <= 20 -> LiveWorkout.ACCURACY_HIGH
            location.accuracy <= 50 -> LiveWorkout.ACCURACY_MEDIUM
            else -> LiveWorkout.ACCURACY_LOW
        }
        // No position or log line: only the count.
        connection.send(LiveWorkout.location(fix, level), "workout location", quiet = true)
        _state.update { it.copy(fixes = it.fixes + 1, note = "Sharing location") }
        scope.launch(io) {
            store.putRoute(0, listOf(HealthStore.Point(fix.time, fix.lat, fix.lon, fix.altitudeM, fix.accuracyM?.toDouble())), source = 1)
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
        private const val REPLY_WITHOUT_FIX_MS = 4_000L
        private const val STATS_TIMEOUT_MS = 60_000L

        /** A workout that never sends stats is taken as over after this long. */
        private const val NO_STATS_TIMEOUT_MS = 4 * 3_600_000L

        /** A pause this long means the end was missed; the location must not stay on for nothing. */
        private const val PAUSE_TIMEOUT_MS = 2 * 3_600_000L
        private const val SAME_WORKOUT_MS = 10 * 60_000L
        private const val QUIET_CHECK_MS = 10_000L
        private const val LOST_CHECK_MS = 30_000L
        private const val KEEP_MS = 30_000L
        private const val CHECK_EVERY_MS = 60_000L
        private const val FILES_READY_DELAY_MS = 5_000L

        /** Set once the band has answered 8/29 with a workout begun on the wrist. */
        private const val NAMES_THEM = "names_wrist_workouts"

        /** What can be a person's pulse; the band sends 0 while it is still measuring. */
        private val PULSE = 25..250

        /** Two messages this close speak of the same moment. */
        private const val SAME_MOMENT_MS = 5_000L
        private const val PULSE_CHECK_MS = 5_000L

        /** An 8/50 pulse gets this long to come before the general stream is asked for. */
        private const val PULSE_WAIT_MS = 8_000L
        private const val PULSE_ASK_AGAIN_MS = 30_000L
        private const val STEADY_MS = 30_000L

        /** From this age on a pulse is no longer the current one. */
        private const val PULSE_OLD_MS = 20_000L
        private const val CLOCK_SLACK_S = 60L
        private const val GROWING_S = 120L
    }
}
