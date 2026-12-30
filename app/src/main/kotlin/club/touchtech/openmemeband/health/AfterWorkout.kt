package club.touchtech.openmemeband.health

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import java.util.TreeMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Goes on hearing the heart rate for [FOLLOW_S] after a workout ends. The band is back to one reading a minute by then, without saying
 * when in it, and how far the heart rate falls in its first minute is told apart by seconds. So the general live stream (8/47) is kept for
 * that long, and what it brings is stored with the second it came in, see [heartRatesAfter].
 *
 * Only an end that the phone heard as it happened counts: of one that was missed nobody knows the moment.
 */
internal class AfterWorkout(
    context: Context,
    private val scope: CoroutineScope,
    private val store: HealthStore,
    /** Whether a workout is going on. The next one ends this. */
    running: Flow<Boolean>,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** The time of day, in seconds since 1970. */
    private val now: () -> Long = { System.currentTimeMillis() / 1000 },
    /** True: the general stream is needed. Said again while it stays silent. False: no longer. */
    private val onNeeded: (Boolean) -> Unit,
) {
    /** One workout that ended at [end], which was [began] on the clock that goes on while the phone sleeps. */
    private class Follow(val end: Long, val began: Long) {
        /** The heart rate in each second after the end that brought one. */
        val heard = TreeMap<Int, Int>()
        var heardAt = began
        var askedAt = began
        var asked = 1
    }

    /** Asleep, the phone would not notice that the band went quiet. */
    private val awake = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HealthTraxk:afterworkout").apply { setReferenceCounted(false) }
    private val prefs = context.getSharedPreferences("after_workout", Context.MODE_PRIVATE)
    private var follow: Follow? = null

    /** How many followings are over and not yet in the history, as on a phone without room. */
    private var unwritten = 0

    /** Whether something of the heart rate after a workout is only in memory: what closes the app would lose it. */
    val busy: Boolean @Synchronized get() = follow != null || unwritten > 0

    init {
        scope.launch { running.collect { if (it) finish() } }
    }

    /** A workout ended this very moment. */
    @Synchronized
    fun begin() {
        finish()
        val f = Follow(now(), SystemClock.elapsedRealtime())
        follow = f
        awake.acquire(FOLLOW_MS + SLACK_MS)
        onNeeded(true)
        scope.launch {
            do delay(LOOK_MS) while (look(f))
        }
    }

    /** One 8/47 update. Should the phone sleep after all, nothing but this looks at the clock. */
    @Synchronized
    fun onPulse(stats: RealtimeStats) {
        val f = follow ?: return
        f.heardAt = SystemClock.elapsedRealtime()
        val second = ((f.heardAt - f.began + 500) / 1000).toInt()
        stats.heartRate?.takeIf { it in WorkoutPulse.POSSIBLE && second in 1..FOLLOW_S }?.let { f.heard[second] = it }
        look(f)
    }

    /** Returns whether there is more to come of [f]. */
    @Synchronized
    private fun look(f: Follow): Boolean {
        if (f !== follow) return false
        val at = SystemClock.elapsedRealtime()
        if (at - f.began >= FOLLOW_MS) {
            finish()
            return false
        }
        if (at - maxOf(f.heardAt, f.askedAt) >= QUIET_MS) {
            f.askedAt = at
            f.asked++
            onNeeded(true)
        }
        return true
    }

    @Synchronized
    private fun finish() {
        val f = follow ?: return
        follow = null
        if (awake.isHeld) awake.release()
        onNeeded(false)
        prefs.edit().putString("last", told(f)).apply()
        if (f.heard.isEmpty()) return
        val samples = f.heard.map { (second, bpm) -> HealthStore.Sample(f.end + second, bpm, null, null) }
        unwritten++
        // Told once, though a change that fails half-way is made again from its beginning.
        var told = false
        scope.launch(io) {
            store.whenRoom {
                putSamples(0, samples)
                notifyChanged()
                if (!told) {
                    told = true
                    synchronized(this@AfterWorkout) { unwritten-- }
                }
            }
        }
    }

    /** How closely the band was heard. Never the values. */
    private fun told(f: Follow): String {
        val lasted = ((SystemClock.elapsedRealtime() - f.began) / 1000).toInt()
        val gap = (listOf(0) + f.heard.keys + lasted).zipWithNext { a, b -> b - a }.max()
        val closely = if (f.heard.isEmpty()) ""
        else ", first after ${f.heard.firstKey()} s, at most $gap s apart, the same number for ${stood(f.heard)} s at most"
        return "${f.heard.size} in $lasted s$closely, asked for ${f.asked} times"
    }

    /** The longest that one number was said for, in seconds. Near a minute, the band measures once a minute and says the number again until the next. */
    private fun stood(heard: Map<Int, Int>): Int {
        var longest = 0
        var from = 0
        var bpm = 0
        heard.forEach { (second, said) ->
            if (said != bpm) from = second
            bpm = said
            longest = maxOf(longest, second - from)
        }
        return longest
    }

    fun report(): String = "Heart rate after the last workout: ${prefs.getString("last", null) ?: "none"}"

    companion object {
        /** Two minutes, and room for a workout that was paused for a moment before it was ended: the minutes count from its last reading. */
        const val FOLLOW_S = 150
        private const val FOLLOW_MS = FOLLOW_S * 1_000L
        private const val SLACK_MS = 10_000L
        private const val LOOK_MS = 1_000L

        /** Nobody has timed whether the band speaks every second or only when a number changes. Asked again this soon, no moment is far from a reading. */
        private const val QUIET_MS = 6_000L
    }
}
