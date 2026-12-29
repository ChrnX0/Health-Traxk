package club.touchtech.openmemeband.health

import android.content.Context
import android.location.Location
import android.os.PowerManager
import android.os.SystemClock
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.hometest.SixMinuteWalk
import club.touchtech.openmemeband.protocol.hometest.SixMinuteWalk.Cue
import club.touchtech.openmemeband.protocol.hometest.WalkDone
import club.touchtech.openmemeband.protocol.hometest.WalkFix
import club.touchtech.openmemeband.protocol.hometest.WalkRun
import club.touchtech.openmemeband.protocol.hometest.WalkRun.Stage
import club.touchtech.openmemeband.service.HomeWalkService
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * One walk of six minutes at a time, from the page's first look for the phone's place to the pulse of a minute after the end. It belongs to the app and not to
 * the page: the phone goes into a pocket with its screen off, and the walk goes on, for which it has [HomeWalkService]. What has to be said meanwhile is said
 * by the [guide], and what comes of it is in [HomeTestStore] a few seconds after the end.
 */
internal class HomeWalk(
    private val context: Context,
    private val scope: CoroutineScope,
    private val guide: WalkGuide,
    io: CoroutineDispatcher = Dispatchers.IO,
    /** The time of day, in seconds since 1970. */
    private val now: () -> Long = { System.currentTimeMillis() / 1000 },
    /** True: the band's general live stream is needed. Said again while it stays silent. False: no longer. */
    private val onPulseNeeded: (Boolean) -> Unit,
) {
    /** It changes only when something does that is seen: the page and the notification count by themselves [until] then. */
    data class State(
        /** Of the measured course, or null when the satellites measure. */
        val lengthM: Double?,
        val stage: Stage = Stage.LOOKING,
        /**
         * When the next stage comes by itself, on the clock of [SystemClock.elapsedRealtime]. Null too in a [recovery][Stage.RECOVERY] for which nobody stands
         * still: only the last places are waited for, a few seconds.
         */
        val until: Long? = null,
        val mayBegin: Boolean = false,
        /** How far off the phone's place may be. Null while it has none. */
        val accuracyM: Int? = null,
        /** The phone was asked for its place and refused. */
        val failed: Boolean = false,
        val metres: Int? = null,
        val lengths: Int? = null,
        val resting: Boolean = false,
        val pulse: Int? = null,
        /** What came of it, a few seconds after the end. */
        val end: End? = null,
        /** The length that took as long as two, until somebody says whether it was, see [settle]. */
        val doubtful: Int? = null,
    )

    sealed interface End {
        /** In [HomeTestStore], as the walk begun [at] this second. */
        data class Kept(val at: Long) : End

        /** The satellites, or the taps, didn't tell how far it was. */
        data object Unmeasured : End
    }

    private class Going(began: Long) {
        val run = WalkRun()
        val lengthM: Double? get() = run.lengthM

        /** When the walking starts, on the same clock as [until][State.until], and as a Unix second once it did. */
        var start: Long? = null
        var at: Long? = null
        var tickedAt = began
        var heardAt = began
        var askedAt = began
        var pulse: Pair<Long, Int>? = null
        var failed = false
        var skipped = false
        var done: WalkDone? = null
        var end: End? = null
        var over = false
        val told = Told()
    }

    /** How closely the phone and the band were heard, for the diagnostics. Never where, how far or how fast. */
    private class Told {
        var places = 0
        var placeAt: Long? = null
        var placesApart = 0L
        var pulses = 0
        var asked = 1
    }

    private val _state = MutableStateFlow<State?>(null)
    val state: StateFlow<State?> = _state.asStateFlow()

    /** Whether there is no voice for it, see [WalkGuide.voiceless]. */
    val voiceless: StateFlow<Boolean> get() = guide.voiceless

    /** Its own users: it is no workout, and the app's service must not speak of one. */
    private val satellites = WorkoutGps(context, scope, users = MutableStateFlow(emptySet()), onFix = ::found)
    private val power = context.getSystemService(PowerManager::class.java)
    private val awake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HealthTraxk:homewalk").apply { setReferenceCounted(false) }

    /** Turns the screen off while the cloth of a pocket is right before it, where a leg would press its buttons, and on again when it is taken out. */
    private val pocket by lazy {
        power.takeIf { it.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK) }
            ?.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "HealthTraxk:pocket")?.apply { setReferenceCounted(false) }
    }

    /** Whether the screen turns itself off in the pocket of whoever walks. Not every phone knows when something is before it. */
    val darkInPocket: Boolean get() = pocket != null

    /** One write after the other, in the order in which they were asked for. */
    private val writer = io.limitedParallelism(1)
    private val prefs = context.getSharedPreferences("home_walk", Context.MODE_PRIVATE)
    private var going: Going? = null
    private var clock: Job? = null

    /**
     * Somebody has the page open and may walk soon, by the satellites or up and down a course of [lengthM]: until they do, it may be said again and otherwise. A
     * walk under way, or over and not yet [closed][close], stays as it is.
     */
    @Synchronized
    fun look(lengthM: Double?) {
        val before = going
        if (before?.start != null) return
        val ms = SystemClock.elapsedRealtime()
        val going = before ?: Going(ms).also { this.going = it }
        going.run.measure(lengthM)
        going.failed = false
        // Asked again each time, for the phone may have been allowed to tell its place only now.
        if (lengthM == null) satellites.start { refused(going) } else satellites.stop()
        if (before == null) {
            guide.ready()
            onPulseNeeded(true)
            count(going)
        }
        publish(going, ms)
    }

    @Synchronized
    private fun refused(going: Going) {
        if (going !== this.going || going.lengthM != null || going.start != null) return
        going.failed = true
        publish(going, SystemClock.elapsedRealtime())
    }

    /** The page is no longer seen. Only a walk that has begun goes on without it. */
    @Synchronized
    fun leave() {
        if (going?.start == null) drop()
    }

    @Synchronized
    fun begin() {
        val going = going ?: return
        val ms = SystemClock.elapsedRealtime()
        if (!going.run.begin(ms)) return
        going.start = ms + going.run.at(ms).leftMs!!
        awake.acquire(LONGEST_MS)
        publish(going, ms)
        // On a measured course the phone is in the hand, and its screen stays on.
        if (going.lengthM == null) {
            HomeWalkService.start(context, state)
            pocket?.acquire(LONGEST_MS)
        }
        guide.say(if (going.lengthM == null) WalkWord.SOON else WalkWord.SOON_ON_COURSE)
        count(going)
    }

    /** An end of the measured course was reached. Returns whether it counts. */
    @Synchronized
    fun turn(): Boolean {
        val going = going ?: return false
        val ms = SystemClock.elapsedRealtime()
        return going.run.turn(ms).also { publish(going, ms) }
    }

    @Synchronized
    fun takeBack() {
        val going = going?.takeIf { it.done == null } ?: return
        going.run.takeBack()
        publish(going, SystemClock.elapsedRealtime())
    }

    /** Whether a tap was [missed] in the [doubtful][State.doubtful] length, or somebody rested there. */
    @Synchronized
    fun settle(missed: Boolean) {
        val going = going ?: return
        val done = going.done ?: return
        if (missed) going.run.putIn() else going.run.leaveIt()
        val ms = SystemClock.elapsedRealtime()
        going.run.result(ms)?.let { result ->
            val walked = result.walked ?: return
            rewrite(going, done.copy(walked = walked, course = done.course?.copy(lengths = result.lengths ?: return)))
        }
        publish(going, ms)
    }

    /** Doesn't stand still for the pulse of a minute after. */
    @Synchronized
    fun skip() {
        val going = going?.takeIf { !it.over } ?: return
        val start = going.start ?: return
        val ms = SystemClock.elapsedRealtime()
        if (!going.passed(ms)) return
        going.skipped = true
        // Once the last places are in there is nothing more to wait for.
        follow(going, start, ms)
        publish(going, ms)
    }

    /** Gives the walk up. One that is past its six minutes has a result already, and only its end is brought forward. */
    @Synchronized
    fun stop() {
        val going = going ?: return
        if (going.passed(SystemClock.elapsedRealtime())) return skip()
        tell(going)
        drop()
    }

    /** What came of it was seen. */
    @Synchronized
    fun close() {
        if (going?.over != true) return
        going = null
        _state.value = null
    }

    /** One 8/47 update. */
    @Synchronized
    fun onPulse(stats: RealtimeStats) {
        val going = going?.takeIf { !it.over } ?: return
        val ms = SystemClock.elapsedRealtime()
        val bpm = stats.heartRate?.takeIf { it in WorkoutPulse.POSSIBLE }
        going.heardAt = ms
        if (bpm != null) {
            going.pulse = ms to bpm
            going.told.pulses++
        }
        going.run.told(ms, stats.copy(heartRate = bpm))
        overslept(going, ms)
    }

    @Synchronized
    private fun found(place: Location) {
        val going = going?.takeIf { it.lengthM == null && !it.over } ?: return
        val at = place.elapsedRealtimeNanos / 1_000_000
        going.run.place(WalkFix(at, place.toFix()))
        val start = going.start
        if (start != null && at in start..start + SixMinuteWalk.DURATION_MS) {
            going.told.places++
            going.told.placesApart = maxOf(going.told.placesApart, at - (going.told.placeAt ?: start))
            going.told.placeAt = at
        }
        overslept(going, SystemClock.elapsedRealtime())
    }

    /** Should the phone sleep after all, no timer runs, and only what comes in looks at the clock. */
    private fun overslept(going: Going, ms: Long) {
        if (ms - going.tickedAt >= OVERSLEPT_MS) tick(going)
    }

    /** Looks at the clock with every whole second from now on. The words of the walk are due on them. */
    private fun count(going: Going) {
        val from = SystemClock.elapsedRealtime()
        clock?.cancel()
        clock = scope.launch {
            do delay(SECOND_MS - (SystemClock.elapsedRealtime() - from).mod(SECOND_MS)) while (tick(going))
        }
    }

    /** Returns whether there is more to come of it. */
    @Synchronized
    private fun tick(going: Going): Boolean {
        if (going !== this.going || going.over) return false
        val ms = SystemClock.elapsedRealtime()
        going.tickedAt = ms
        if (ms - maxOf(going.heardAt, going.askedAt) >= QUIET_MS) {
            going.askedAt = ms
            going.told.asked++
            onPulseNeeded(true)
        }
        going.start?.let { follow(going, it, ms) }
        publish(going, ms)
        return !going.over
    }

    private fun follow(going: Going, start: Long, ms: Long) {
        if (ms < start) {
            if (start - ms <= COUNTED_MS) guide.say(WalkWord.COUNT)
            return
        }
        val cue = going.run.cue(ms)
        if (cue != null) guide.say(word(cue, going, ms)) else if (going.at == null) guide.say(WalkWord.GO)
        if (going.at == null) going.at = now() - (ms - start) / 1000
        if (ms < start + SixMinuteWalk.DURATION_MS + SETTLED_MS) return
        if (going.done == null && going.end == null) take(going, ms)
        if (going.skipped) going.run.skip(ms)
        if (going.run.at(ms).stage == Stage.OVER) finish(going, ms)
    }

    private fun word(cue: Cue, going: Going, ms: Long): WalkWord = when (cue) {
        Cue.FIVE_LEFT -> WalkWord.FIVE_LEFT
        Cue.FOUR_LEFT -> WalkWord.FOUR_LEFT
        Cue.HALFWAY -> WalkWord.HALFWAY
        Cue.TWO_LEFT -> WalkWord.TWO_LEFT
        Cue.ONE_LEFT -> WalkWord.ONE_LEFT
        Cue.GO_ON -> WalkWord.GO_ON
        // Without a pulse to follow there is no use in standing still.
        Cue.STOP -> if (going.pulse(ms) == null) WalkWord.STOP.also { going.skipped = true } else WalkWord.STOP_AND_STAND
    }

    /** The last places are in: this is how far it was. */
    private fun take(going: Going, ms: Long) {
        satellites.stop()
        val result = going.run.result(ms)
        val walked = result?.walked?.takeIf { it.quality.usable }
        if (walked == null) {
            going.end = End.Unmeasured
            going.skipped = true
            return
        }
        val done = WalkDone(going.at!!, walked, result.body, going.lengthM?.let { WalkDone.Course(it, result.lengths ?: 0) })
        going.done = done
        scope.launch(writer) {
            HomeTestStore.save(context, done)
            synchronized(this@HomeWalk) {
                going.end = End.Kept(done.at)
                if (going === this@HomeWalk.going) publish(going, SystemClock.elapsedRealtime())
            }
        }
    }

    private fun finish(going: Going, ms: Long) {
        going.over = true
        val done = going.done
        if (done == null) {
            guide.say(if (going.lengthM == null) WalkWord.UNMEASURED else WalkWord.UNTAPPED)
        } else {
            guide.say(WalkWord.DONE, done.walked.metres.roundToInt())
            going.run.result(ms)?.body?.takeIf { it != done.body }?.let { rewrite(going, done.copy(body = it)) }
        }
        guide.close()
        onPulseNeeded(false)
        // The voice has only just begun to speak.
        if (awake.isHeld) awake.release()
        awake.acquire(LAST_WORD_MS)
        light()
        tell(going)
    }

    /** More is known of a walk that was kept. How hard it was may have been said meanwhile, and stays. */
    private fun rewrite(going: Going, done: WalkDone) {
        going.done = done
        scope.launch(writer) { HomeTestStore.change(context, done.at) { done.copy(effort = it.effort) } }
    }

    private fun drop() {
        val going = going ?: return
        this.going = null
        satellites.stop()
        guide.close()
        onPulseNeeded(false)
        if (going.start != null && awake.isHeld) awake.release()
        light()
        _state.value = null
    }

    /** The screen is as on any other page again, but in a pocket not before it is taken out. */
    private fun light() = pocket?.let { if (it.isHeld) it.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY) }

    private fun publish(going: Going, ms: Long) {
        val now = going.run.at(ms)
        val done = going.done
        _state.value = State(
            lengthM = going.lengthM,
            stage = if (going.over) Stage.OVER else now.stage,
            until = now.leftMs?.plus(ms).takeIf { !going.over && !(going.skipped && now.stage == Stage.RECOVERY) },
            mayBegin = now.mayBegin,
            accuracyM = now.accuracyM?.let { ceil(it).toInt() },
            failed = going.failed,
            metres = (if (done != null) done.walked.metres else now.metres)?.roundToInt(),
            lengths = now.lengths,
            resting = now.resting,
            pulse = going.pulse(ms),
            end = going.end,
            doubtful = if (done != null) going.run.doubtful else null,
        )
    }

    private fun Going.passed(ms: Long) = start?.let { ms >= it + SixMinuteWalk.DURATION_MS } == true

    private fun Going.pulse(ms: Long): Int? = pulse?.takeIf { ms - it.first <= WorkoutPulse.OLD_MS }?.second

    private fun tell(going: Going) {
        val start = going.start ?: return
        val lasted = ((SystemClock.elapsedRealtime() - start) / 1000).coerceAtLeast(0)
        val by = if (going.lengthM == null) "${going.told.places} places, at most ${going.told.placesApart / 1000} s apart" else "a measured course"
        prefs.edit().putString("last", "$lasted s, $by, ${going.told.pulses} pulses, asked for ${going.told.asked} times, ${if (voiceless.value) "no voice" else "a voice"}").apply()
    }

    fun report(): String = "Last walk of six minutes: ${prefs.getString("last", null) ?: "none"}"

    private companion object {
        const val SECOND_MS = 1_000L

        /** The last three seconds of the countdown are told one by one. */
        const val COUNTED_MS = 3_000L

        /** After the end, until the last places are in. */
        const val SETTLED_MS = 3_000L
        const val OVERSLEPT_MS = 1_500L

        /** The countdown, the walk, the minute after it and some room. */
        const val LONGEST_MS = 8 * 60_000L
        const val LAST_WORD_MS = 10_000L

        /** As in [AfterWorkout]. */
        const val QUIET_MS = 6_000L
    }
}
