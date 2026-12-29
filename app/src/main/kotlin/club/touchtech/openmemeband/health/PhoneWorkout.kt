package club.touchtech.openmemeband.health

import android.content.Context
import android.location.Location
import android.os.SystemClock
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.data.lastHeard
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.ActivitySync
import club.touchtech.openmemeband.protocol.activity.LiveWorkout
import club.touchtech.openmemeband.protocol.activity.PhoneRecord
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.activity.WorkoutMessage
import club.touchtech.openmemeband.protocol.activity.WorkoutOrder
import club.touchtech.openmemeband.protocol.features.Incoming
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.roundToInt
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

/**
 * A workout begun here, on the phone. The band obeys, counts aloud about once a second (8/50) and shows only what it is told
 * (8/49). It keeps no record of it, so this class does: it follows the workout, writes it down and puts it in the history. Out
 * of reach the band ends it, while here it goes on; when the band is back it is told to begin again.
 *
 * What the band does was read in the program of 3.2.7. See docs/protocol/spec-activity-sleep-workouts.md §7.
 */
class PhoneWorkout(
    private val context: Context,
    private val connection: BandLink,
    private val scope: CoroutineScope,
    private val store: HealthStore,
    io: CoroutineDispatcher = Dispatchers.IO,
    /** Where each heart-rate zone of a sport starts; null while unknown. */
    private val zones: (sport: Int) -> List<Int>? = { null },
    /** Whether the person lets a workout use the phone's location. */
    private val gpsEnabled: () -> Boolean = { true },
    /** One worth keeping ended this moment, see [AfterWorkout]. */
    private val onOver: () -> Unit = {},
    /** See [WorkoutPulse]. */
    onNeedsPulse: (Boolean) -> Unit = {},
) {
    /** What became of it, for a screen to tell once. CUT: it ended without anyone saying so here, and is in the history. */
    enum class News { NOT_CONNECTED, NO_ANSWER, UNSUPPORTED, NO_SUCH_SPORT, BUSY, REFUSED, SAVED, CUT, TOO_SHORT }

    /** With [start] when it is in the history. */
    data class Told(val news: News, val sport: Int, val start: Long? = null)

    /** The phone's place, looked for before a start outdoors. [accuracyM] is null until it is found, [at] is when it last came. */
    data class Place(val accuracyM: Int? = null, val at: Long = 0, val failed: Boolean = false)

    data class State(
        val live: PhoneGps.State? = null,
        /** The sport the band was told to begin and hasn't said yes to. */
        val starting: Int? = null,
        val place: Place? = null,
        val told: Told? = null,
    )

    private class Order(val what: WorkoutOrder, val at: Long)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** One at a time and in order: nothing may be forgotten before it is in the history. */
    private val writer = io.limitedParallelism(1)
    private val location = WorkoutGps(context, scope, onFix = ::onFix)
    private val pulses = WorkoutPulse(onNeedsPulse)
    private var timer: Job? = null

    /** The workout going on. */
    private var record: PhoneRecord? = null

    /** The sport of one that is over here, until the band is known to have ended it too. */
    private var ending: Int? = null

    /** A screen is looking for the phone's place, for a start to come. */
    private var looking = false

    /** The orders the band hasn't answered, oldest first. */
    private val waiting = ArrayDeque<Order>()

    /** When the band was last told to begin. */
    private var beginSaidAt = 0L

    /** When the band was last asked what it is doing, and whether it still has to answer. */
    private var askedAt = 0L
    private var asking = false

    /** When the band was last heard before the link dropped, until it has the workout going again. */
    private var lostAt: Long? = null

    /** A pause or its end was pressed here, and the band hasn't said yes. How often it was told again. */
    private var unconfirmed = false
    private var repeats = 0

    /** When the band last counted aloud. */
    private var countedAt = 0L

    /** When the last one was over, and its sport. */
    private var over: Pair<Long, Int>? = null
    private var pulse: Pair<Long, Int>? = null
    private var fixes = 0
    private var lastFix = 0L
    private val route = mutableListOf<HealthStore.Point>()
    private var keptAt = 0L

    /** How often the band did each thing in this one, for the [report], and what became of it. */
    private val tally = sortedMapOf<String, Int>()
    private var outcome = ""
    private val reports = context.getSharedPreferences("phone_workout_reports", Context.MODE_PRIVATE)
    private var earlier = emptyList<String>()

    // --- what the person does ---

    /** Takes up the one that was going on when Android closed the app. Until the band speaks it is out of reach. */
    @Synchronized
    fun takeUp() {
        val kept = KeptRecord.read(context) ?: return
        val r = PhoneRecord(kept.record, measures(kept.record.sport), zones(kept.record.sport))
        record = r
        lostAt = kept.lostAt ?: r.seen
        LogBook.i("Workout: the app was closed in the middle of the phone's own")
        newReport(r.sport)
        count("app reopened")
        val now = clock()
        if (!kept.sameBoot || now < r.seen || tooLong(r, now)) return cut()
        startLocation(r.sport)
        show()
        watchOver()
    }

    /** Looks for the phone's place before a start of [sport], so that the way is known from its first metre. Null: no longer. */
    @Synchronized
    fun look(sport: Int?) {
        looking = sport != null && startLocation(sport)
        if (!looking) letLocationGo()
        _state.update { it.copy(place = if (looking) it.place?.takeUnless(Place::failed) ?: Place() else null) }
    }

    /** The person turned the use of the phone's location on or off, or allowed it. */
    @Synchronized
    fun checkLocation() {
        val sport = record?.sport ?: return
        if (gpsEnabled()) startLocation(sport) else location.stop()
        show()
    }

    @Synchronized
    fun begin(sport: Int) {
        if (record != null || _state.value.starting != null) return
        if (!connection.isReady) return _state.update { it.copy(told = Told(News.NOT_CONNECTED, sport)) }
        newReport(sport)
        _state.update { it.copy(starting = sport, told = null) }
        // With one still going it would say yes and go on with that one.
        ending?.let { if (waiting.isEmpty()) order(WorkoutOrder.FINISH, it) }
        order(WorkoutOrder.START, sport)
    }

    @Synchronized
    fun pause() {
        val r = record?.takeUnless { it.paused } ?: return
        val now = clock()
        // Out of reach nobody else can say that it went on until now.
        if (lostAt != null) r.alive(now)
        r.pause(now)
        pressed(r, WorkoutOrder.PAUSE)
    }

    @Synchronized
    fun resume() {
        val r = record?.takeIf { it.paused } ?: return
        r.resume(clock())
        pressed(r, WorkoutOrder.RESUME)
    }

    private fun pressed(r: PhoneRecord, order: WorkoutOrder) {
        unconfirmed = true
        repeats = 0
        // Not going over there: it is told once it is.
        if (lostAt == null) order(order, r.sport)
        keep(now = true)
        show()
    }

    /** Over at once, whatever the band says. */
    @Synchronized
    fun finish() {
        val sport = record?.sport ?: return
        end(clock(), News.SAVED)
        endThere(sport)
    }

    /** Has the band end it too: now, or once it is back. */
    private fun endThere(sport: Int) {
        ending = sport
        repeats = 0
        order(WorkoutOrder.FINISH, sport)
    }

    @Synchronized
    fun heardNews() = _state.update { it.copy(told = null) }

    // --- the link ---

    /** Every time, and not only for a workout of its own: whoever follows the wrist's has to hear of one that began unheard. */
    @Synchronized
    fun onConnected() = ask()

    @Synchronized
    fun onDisconnected() {
        waiting.clear()
        asking = false
        failed(News.NOT_CONNECTED)
        // Said again on every step of the reconnecting.
        if (record == null || lostAt != null) return
        count("link lost")
        lostAt = connection.lastHeard()
        pulses.letGo()
        keep(now = true)
        show()
    }

    // --- what the band says ---

    /** One 8/47 update of the general live stream. */
    @Synchronized
    fun onPulse(stats: RealtimeStats) {
        val bpm = stats.heartRate?.takeIf { it in WorkoutPulse.POSSIBLE } ?: return
        val r = record?.takeIf { lostAt == null } ?: return
        val now = clock()
        if (!pulses.other(now, bpm)) return
        pulse = now to bpm
        // While the band counts aloud, that message takes this one along with it.
        if (now - countedAt > WorkoutPulse.SAME_MOMENT_MS) r.pulse(now, bpm)
        tick(now)
    }

    /** Returns whether [event] was about a workout of the phone's. */
    @Synchronized
    fun onBand(event: Incoming): Boolean {
        if (event is Incoming.Ack) {
            if (event.type != ActivitySync.TYPE || event.subtype != LiveWorkout.SUB_STATUS) return false
            if (event.status == LiveWorkout.ORDER_DONE) answered(WorkoutMessage.Answer(LiveWorkout.ORDER_DONE)) else refused(event.status)
            return true
        }
        val ours = when (val m = (event as? Incoming.Workout)?.message ?: return false) {
            is WorkoutMessage.Answer -> answered(m).let { true }
            is WorkoutMessage.Running -> onRunning(m)
            is WorkoutMessage.Stats -> onStats(m)
            is WorkoutMessage.Status -> onStatus(m)
            is WorkoutMessage.Open -> onOpen(m)
        }
        tick(clock())
        return ours
    }

    /** Only a status and no answer. 1: the band knows no such command. */
    private fun refused(status: Int?) {
        count("8/26 only a status $status")
        waiting.clear()
        failed(if (status == 1) News.UNSUPPORTED else News.REFUSED)
    }

    private fun answered(m: WorkoutMessage.Answer) {
        LogBook.i("Workout: the band answered ${m.code}")
        count("8/26 answer ${m.code}")
        m.results.forEach { count("8/26 result $it") }
        // A yes that nobody waited for any more: it may have begun after all.
        val order = waiting.removeFirstOrNull() ?: return ask()
        when (order.what) {
            WorkoutOrder.START -> started(m.code)
            WorkoutOrder.FINISH -> ending = null
            WorkoutOrder.PAUSE, WorkoutOrder.RESUME -> when (m.code) {
                LiveWorkout.ORDER_DONE -> {
                    unconfirmed = false
                    record?.alive(clock())
                }
                LiveWorkout.ORDER_NONE_RUNNING -> cut()
                LiveWorkout.ORDER_NOT_FROM_PHONE -> notOurs()
            }
        }
    }

    private fun started(code: Int) {
        val r = record
        val sport = _state.value.starting
        when {
            sport != null -> when (code) {
                LiveWorkout.ORDER_DONE -> began(sport)
                LiveWorkout.ORDER_NOT_FROM_PHONE -> {
                    failed(News.BUSY)
                    ask()
                }
                LiveWorkout.ORDER_NO_SUCH_SPORT -> failed(News.NO_SUCH_SPORT)
                else -> failed(News.REFUSED)
            }
            r != null -> when (code) {
                LiveWorkout.ORDER_DONE -> {
                    found(r)
                    if (r.paused) pressed(r, WorkoutOrder.PAUSE)
                }
                LiveWorkout.ORDER_NOT_FROM_PHONE -> notOurs()
            }
        }
    }

    /** Another one goes on over there. Whoever follows those hears of it by asking. */
    private fun notOurs() {
        cut()
        ask()
    }

    private fun began(sport: Int) {
        val now = clock()
        val r = PhoneRecord(PhoneRecord.Saved(sport, System.currentTimeMillis() / 1000, now), measures(sport), zones(sport))
        record = r
        lostAt = null
        pulse = null
        countedAt = now
        fixes = 0
        lastFix = 0
        unconfirmed = false
        pulses.begin(now)
        startLocation(sport)
        tellWrist(r, now)
        keep(now = true)
        _state.update { it.copy(starting = null, told = null) }
        show()
        watchOver()
    }

    /** The band has it going. */
    private fun found(r: PhoneRecord) {
        val now = clock()
        r.alive(now)
        if (lostAt == null) return
        lostAt = null
        countedAt = now
        pulses.begin(now)
        tellWrist(r, now)
        keep(now = true)
        show()
    }

    private fun onRunning(m: WorkoutMessage.Running): Boolean {
        val sport = m.sport
        val r = record
        // Still in the queue when the link dropped: it says nothing about now.
        if (!connection.isReady) return m.byPhone || r != null
        asking = false
        val starting = _state.value.starting
        if (r != null || starting != null) count("8/29 ${if (sport == null) "none" else if (m.byPhone) "by the phone" else "by the wrist"}")
        when {
            starting != null -> if (waiting.isEmpty()) {
                if (m.byPhone && sport != null && sport != ending) {
                    began(starting)
                } else {
                    failed(News.NO_ANSWER)
                    return onRunning(m)
                }
            }
            r != null -> when {
                m.byPhone && sport != null || sport == r.sport && lostAt == null -> {
                    found(r)
                    agree(r, m.paused)
                }
                sport == null && lostAt == null -> cut()
                // It ended there when the link dropped. Or it is one of the wrist's: that comes out when it is told to begin.
                sport == null || sport == r.sport -> order(WorkoutOrder.START, r.sport)
                else -> {
                    cut()
                    return onRunning(m)
                }
            }
            sport != null && sport == ending -> if (waiting.isEmpty() && repeats++ < MAX_REPEATS) order(WorkoutOrder.FINISH, sport)
            else -> {
                ending = null
                if (sport != null && m.byPhone) began(sport)
            }
        }
        return m.byPhone || r != null
    }

    /** The band is [paused] or not. What was pressed here since is told again; otherwise the band is right. */
    private fun agree(r: PhoneRecord, paused: Boolean) {
        val now = clock()
        when {
            paused == r.paused -> unconfirmed = false
            unconfirmed -> if (repeats++ < MAX_REPEATS) order(if (r.paused) WorkoutOrder.PAUSE else WorkoutOrder.RESUME, r.sport)
            paused -> r.pause(now)
            else -> r.resume(now)
        }
        show()
    }

    private fun onStats(m: WorkoutMessage.Stats): Boolean {
        val now = clock()
        // What it counts before its yes, or was still counting at the end, belongs to no workout.
        val r = record ?: return ending != null || _state.value.starting != null || justOver() != null
        // Still in the queue when the link dropped: it says nothing about now.
        if (!connection.isReady) return true
        countedAt = now
        count(if (r.paused) "8/50 in a pause" else "8/50")
        if (m.heartRate != null) count("8/50 with a pulse")
        m.raw.fields.forEach { count("8/50 field $it") }
        found(r)
        val bpm = pulses.own(now, m.heartRate)
        if (bpm != null) pulse = now to bpm
        r.heard(now, m.copy(heartRate = bpm))
        tellWrist(r, now)
        return true
    }

    private fun onStatus(m: WorkoutMessage.Status): Boolean {
        if (record != null || _state.value.starting != null) count("8/26 status ${m.status}")
        if (m.status == 0) return ours(m.sport) || begunThere()
        val r = record ?: return (ending != null).also { if (m.status == 3) ending = null }
        val now = clock()
        when (m.status) {
            1 -> r.pause(now)
            2 -> r.resume(now)
            3 -> {
                end(now, News.SAVED)
                return true
            }
        }
        r.alive(now)
        unconfirmed = false
        keep(now = true)
        show()
        return true
    }

    /**
     * The page of this one asks for the phone's location every few seconds, for as long as it can be seen: that isn't another one that
     * begins. Nor is a question for another sport, whose page is only open. One that begins on the wrist is told of by a status.
     */
    private fun onOpen(m: WorkoutMessage.Open): Boolean {
        if (m.sport != (record?.sport ?: _state.value.starting ?: ending ?: justOver())) return false
        count("8/30")
        val again = tally.getValue("8/30") > 1
        // The bars on the wrist go only by this answer: the places themselves are the phone's business.
        val signal = if (measures(m.sport).byGps) location.signal() else LiveWorkout.ACCURACY_LOW
        connection.send(LiveWorkout.openReply(LiveWorkout.CODE_OK, LiveWorkout.pickVersion(m.versions), signal), "workout GPS ok", quiet = again)
        return true
    }

    /** The sport of one that was over a moment ago. What the band says before it hears so may still come. */
    private fun justOver() = over?.takeIf { (at) -> clock() - at <= WorkoutPulse.SAME_MOMENT_MS }?.second

    /**
     * Whether a start that the band tells of is the one it was just told to make. By its program it says nothing of those, but
     * to be wrong about that would end every workout as it begins.
     */
    private fun ours(sport: Int?) = clock() - beginSaidAt <= ECHO_MS && (record != null || sport != null && sport == _state.value.starting)

    /** One begins on the wrist: by then this one is over. */
    private fun begunThere(): Boolean {
        ending = null
        cut()
        return false
    }

    // --- the phone's place ---

    private fun onFix(place: Location) = synchronized(this) {
        val r = record
        if (r == null) {
            if (looking) _state.update { it.copy(place = Place(if (place.hasAccuracy()) place.accuracy.roundToInt() else null, clock())) }
            return@synchronized
        }
        val fix = place.toFix()
        if (fix.time == lastFix) return@synchronized
        lastFix = fix.time
        fixes++
        if (r.fix(clock(), fix)) route += HealthStore.Point(fix.time, fix.lat, fix.lon, fix.altitudeM, fix.accuracyM?.toDouble())
        keep()
        show()
    }

    /** Turns the location on if [sport] is measured by it. Returns whether it is on. */
    private fun startLocation(sport: Int): Boolean {
        if (!measures(sport).byGps || !gpsEnabled()) return false
        location.start {
            synchronized(this) {
                _state.update { it.copy(place = if (looking) Place(failed = true) else null) }
                looking = false
                show()
            }
        }
        return location.on
    }

    private fun letLocationGo() {
        if (record == null && _state.value.starting == null && !looking) location.stop()
    }

    // --- looking after it ---

    /**
     * Looks every second for what is due. No timer runs while the phone sleeps, but each message wakes it, and then looks too.
     * The seconds count from the last thing said to the band, so that each answer gets the same time.
     */
    private fun watchOver() {
        timer?.cancel()
        timer = scope.launch {
            do {
                delay(LOOK_MS)
                val more = synchronized(this@PhoneWorkout) { isActive && tick(clock()) }
            } while (more)
        }
    }

    private fun tick(now: Long): Boolean {
        val first = waiting.firstOrNull()
        when {
            asking && now - askedAt >= ASK_MS -> unanswered()
            first != null && now - first.at >= ORDER_MS -> overdue()
        }
        record?.let { lookAfter(it, now) }
        return record != null || asking || waiting.isNotEmpty()
    }

    /** Whether the band obeyed comes out when it is asked. */
    private fun overdue() {
        waiting.clear()
        ask()
    }

    private fun unanswered() {
        asking = false
        val r = record
        when {
            r != null -> if (lostAt != null) order(WorkoutOrder.START, r.sport)
            waiting.isEmpty() -> failed(News.NO_ANSWER)
        }
    }

    private fun lookAfter(r: PhoneRecord, now: Long) {
        if (tooLong(r, now)) {
            cut()
            return endThere(r.sport)
        }
        val idle = !asking && waiting.isEmpty() && connection.isReady
        val resting = r.pausedAt
        when {
            lostAt != null -> if (idle && now - askedAt >= RETRY_MS) ask()
            resting != null -> if (now - resting >= LONG_REST_MS) pulses.letGo() else pulses.look(now)
            else -> {
                if (idle && now - maxOf(countedAt, askedAt) >= QUIET_MS) ask()
                // A band that doesn't count aloud shows nothing by itself either.
                if (now - countedAt > SILENT_MS) tellWrist(r, now)
                pulses.look(now)
            }
        }
        keep()
        show()
    }

    /** A pause that was forgotten, or out of reach for so long that nobody can tell whether it still goes on. */
    private fun tooLong(r: PhoneRecord, now: Long) = r.pausedAt?.let { now - it >= PAUSE_MS } ?: (lostAt != null && now - r.seen >= LOST_MS)

    // --- telling the band ---

    private fun order(what: WorkoutOrder, sport: Int) {
        val label = "workout ${what.name.lowercase()} (sport $sport)"
        if (what == WorkoutOrder.START) beginSaidAt = clock()
        if (connection.send(LiveWorkout.order(what, sport, ZonedDateTime.now()), label)) waiting += Order(what, clock())
        watchOver()
    }

    private fun ask() {
        asking = connection.send(LiveWorkout.ask(), "what workout is going on?")
        askedAt = clock()
        watchOver()
    }

    private fun tellWrist(r: PhoneRecord, now: Long) {
        connection.send(LiveWorkout.numbers(r.numbers(now)), "workout numbers", quiet = true)
    }

    // --- keeping it ---

    /** Over without a word: it ended where it was last seen, or where it was paused before that. */
    private fun cut() {
        val r = record ?: return
        end(minOf(r.seen, r.pausedAt ?: r.seen), News.CUT)
    }

    private fun end(at: Long, news: News) {
        val r = record ?: return
        keep(now = true)
        record = null
        over = clock() to r.sport
        val totals = r.totals(at).takeIf { r.worthKeeping(at) }
        // Before the pulse is let go of, so that it goes on without a break.
        if (totals != null && news == News.SAVED) onOver()
        pulses.letGo()
        letLocationGo()
        show()
        val told = Told(if (totals != null) news else News.TOO_SHORT, r.sport, r.start.takeIf { totals != null })
        LogBook.i("Workout: the phone's own is over (${told.news.name})")
        outcome(told)
        scope.launch(writer) {
            store.whenRoom {
                if (totals != null) putPhoneWorkout(workout(r, totals)) else dropPhoneWorkout(r.start)
                // By now another one may be going on.
                KeptRecord.forget(context, r.start)
                _state.update { if (it.live == null) it.copy(told = told) else it }
            }
        }
    }

    private fun workout(r: PhoneRecord, t: PhoneRecord.Totals) = HealthStore.Workout(
        start = r.start,
        end = t.end,
        tz = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochSecond(r.start)).totalSeconds,
        sport = r.sport,
        fileSubtype = Sports.subtype(r.sport, store.route(r.start).isNotEmpty()),
        durationS = t.seconds,
        distanceM = t.distanceM?.takeIf { it > 0 },
        kcal = t.calories?.takeIf { it > 0 },
        avgHr = t.averageHeartRate,
        maxHr = t.maxHeartRate,
        minHr = t.minHeartRate,
        steps = t.steps?.takeIf { it > 0 },
        avgPaceS = t.paceSeconds,
        avgCadence = t.cadence?.takeIf { it > 0 },
        // The heights of a phone's GPS go up and down by more than most roads do.
        ascentM = null,
        descentM = null,
        load = null,
        effect = null,
    )

    /** Writes it down for [takeUp] to find: [now] when something changed, otherwise every half minute. */
    private fun keep(now: Boolean = false) {
        val r = record ?: return
        val clock = clock()
        if (!now && clock - keptAt < KEEP_MS) return
        keptAt = clock
        keepReport()
        val samples = r.readings().map { HealthStore.Sample(it.time, it.heartRate, it.speed, it.cadence) }
        val points = route.toList()
        route.clear()
        val record = r.save()
        val lost = lostAt
        scope.launch(writer) {
            store.whenRoom {
                if (samples.isNotEmpty()) putSamples(r.start, samples)
                if (points.isNotEmpty()) putRoute(r.start, points, source = 1)
            }
            KeptRecord.write(context, record, lost)
        }
    }

    // --- telling the person ---

    private fun failed(news: News) {
        val told = Told(news, _state.value.starting ?: return)
        _state.update { it.copy(starting = null, told = told) }
        letLocationGo()
        outcome(told)
    }

    private fun show() {
        val r = record
        val now = clock()
        val beat = pulse?.takeIf { lostAt == null && now - it.first <= WorkoutPulse.OLD_MS }
        val live = r?.let {
            val numbers = it.totals(now)
            PhoneGps.State(
                active = location.on, running = true, startedAt = it.startedAt, pausedAt = it.pausedAt, sport = it.sport, fixes = fixes,
                heartRate = beat?.second, pulseAt = pulse?.first, kcal = numbers.calories, distanceM = numbers.distanceM,
                session = it.snapshot(), lostAt = lostAt, byPhone = true,
            )
        }
        _state.update { it.copy(live = live) }
    }

    // --- the report ---

    private fun newReport(sport: Int) {
        earlier = kept().take(REPORTS - 1)
        tally.clear()
        outcome = "sport $sport: going on"
    }

    private fun count(what: String) {
        tally[what] = (tally[what] ?: 0) + 1
    }

    private fun outcome(told: Told) {
        outcome = "sport ${told.sport}: ${told.news.name}"
        keepReport()
    }

    /** Written down, since a report is asked for later, and Android may have closed the app by then. */
    private fun keepReport() {
        val line = "$outcome; ${tally.entries.joinToString { (what, times) -> "$what: $times" }}"
        reports.edit().putString("lines", (listOf(line) + earlier).joinToString("\n")).apply()
    }

    private fun kept() = reports.getString("lines", null)?.lines().orEmpty()

    /** What the band did in the last few, newest first, and how often: nobody has seen a real one do it. Never a value. */
    @Synchronized
    fun report(): List<String> {
        if (outcome.isNotEmpty()) keepReport()
        return kept().map { "Workout begun on the phone, $it" }.ifEmpty { listOf("Workouts begun on the phone: none") }
    }

    private fun measures(sport: Int) = PhoneRecord.Measures(onFoot = SportCodes.byCode(sport)?.pace == true, byGps = Sports.measuredByGps(sport))

    private fun clock() = SystemClock.elapsedRealtime()

    private companion object {
        const val LOOK_MS = 1_000L

        /** How long the band has to answer an order, as in Mi Fitness, and a question. */
        const val ORDER_MS = 15_000L
        const val ASK_MS = 5_000L
        const val MAX_REPEATS = 3
        const val REPORTS = 5

        /** By its program the band repeats no start of ours. If it did, it would be this soon. */
        const val ECHO_MS = 10_000L

        /** A band that counts aloud every second is taken as silent after this long, and asked what it is doing after a minute. */
        const val SILENT_MS = 3_000L
        const val QUIET_MS = 60_000L
        const val RETRY_MS = 30_000L
        const val KEEP_MS = 30_000L

        /** Without any sign of it for this long it is over: what comes after is another workout. */
        const val LOST_MS = 10 * 60_000L

        /** This far into a pause nobody watches the pulse any more, and then nobody means to go on. */
        const val LONG_REST_MS = 10 * 60_000L
        const val PAUSE_MS = 2 * 3_600_000L
    }
}
