package club.touchtech.openmemeband.sounds

import android.app.AlarmManager
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.os.Process
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features.nextPhoneAlarm
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.ListeningEnd
import club.touchtech.openmemeband.health.endListening
import club.touchtech.openmemeband.health.putHeard
import club.touchtech.openmemeband.health.whenRoom
import club.touchtech.openmemeband.protocol.sound.HeardMinute
import club.touchtech.openmemeband.protocol.sound.MorningWatch
import club.touchtech.openmemeband.protocol.sound.NightEar
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** What was heard of the night so far, while the app listens. */
internal data class Hearing(
    /** When it began, in Unix seconds. The night is kept under it. */
    val start: Long,
    /** What was told already, the oldest first. */
    val minutes: List<HeardMinute> = emptyList(),
    /** Nothing comes in: another app has the microphone, or it is switched off for all of them. */
    val deaf: Boolean = false,
    /** Asked to stop, and telling what it still had. */
    val ending: Boolean = false,
)

/** What was heard of a night that is over, and why it is. */
internal data class HeardNight(val start: Long, val minutes: List<HeardMinute>, val why: ListeningEnd)

/**
 * Listens to the night by the phone's microphone. One thread only reads, so that nothing is lost, and another tells the sounds of each minute, on
 * whatever the processor has that spends least. The sound itself is in memory alone, and each minute is written over the one before the last: it goes to
 * no file and leaves the phone in no way.
 */
internal class NightListening(
    private val context: Context,
    private val store: HealthStore,
    /** Whether the wearer sleeps, by what the band says now. Null when it says nothing. */
    private val asleep: () -> Boolean?,
    /** Reads the microphone, and hands over what just came. A test puts another in its place. */
    private val reader: ((FloatArray, Int, Int) -> Unit) -> MinuteReader = { onHeard -> MinuteReader({ PhoneMicrophone.open(context) }, onHeard = onHeard) },
    /** The time of day, in Unix milliseconds. */
    private val wall: () -> Long = System::currentTimeMillis,
) {
    private val _now = MutableStateFlow<Hearing?>(null)

    /** The night that it listens to, null while it doesn't. */
    val now: StateFlow<Hearing?> = _now.asStateFlow()

    private val _loudness = MutableStateFlow<List<Float?>>(emptyList())

    /** How loud each of the last quarters of a second was, in dB below the loudest there is, null where nothing was heard. Only worked out while a page shows it. */
    val loudness: StateFlow<List<Float?>> = _loudness.asStateFlow()

    private var night: Night? = null

    /** Begins to listen, unless it already does. [onEnd] is called once, on another thread, when it is over. */
    @Synchronized
    fun start(onEnd: (HeardNight) -> Unit) {
        if (night == null) night = Night(onEnd).also { it.begin() }
    }

    /** Stops, once what was heard of the minute that goes on is told. */
    @Synchronized
    fun stop(why: ListeningEnd) {
        night?.stop(why)
    }

    @Synchronized
    private fun over() {
        night = null
        _now.value = null
        _loudness.value = emptyList()
    }

    private inner class Night(private val onEnd: (HeardNight) -> Unit) {
        private val reading = reader(::came)
        private val power = context.getSystemService(PowerManager::class.java)
        private val keyguard = context.getSystemService(KeyguardManager::class.java)
        private val alarms = context.getSystemService(AlarmManager::class.java)

        /** Asleep, the processor would tell nothing of what the microphone goes on taking in. */
        private val awake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HealthTraxk:nightsounds").apply { setReferenceCounted(false) }

        /** One minute is told while the next is read. */
        private val free = ArrayBlockingQueue<FloatArray>(2).apply { repeat(2) { add(FloatArray(NightEar.POINTS)) } }
        private val teller = Executors.newSingleThreadExecutor { work ->
            thread(start = false, name = "night-ear") {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                work.run()
            }
        }
        private val morning = MorningWatch()
        private val tz = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochSecond(reading.start)).totalSeconds

        private val told = mutableListOf<HeardMinute>()

        /** Not in the store yet. With a full phone they wait here, and go in with a later one. */
        private val waiting = mutableListOf<HeardMinute>()

        @Volatile private var why: ListeningEnd? = null

        /** How many times in a row nothing came. */
        private var silent = 0

        fun begin() {
            awake.acquire(LONGEST_MIN * 60_000L + SLACK_MS)
            _now.value = Hearing(reading.start)
            LogBook.i("Night sounds: listening")
            thread(name = "night-microphone") {
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
                val given = runCatching {
                    reading.read(free = { free.poll(BEHIND_MS, TimeUnit.MILLISECONDS) }) { at, sound -> teller.execute { tell(at, sound) } }
                }.onFailure { LogBook.w("Night sounds: the reading broke off", it) }.getOrDefault(false)
                if (!given) stop(ListeningEnd.MICROPHONE)
                teller.execute(::end)
                teller.shutdown()
            }
        }

        fun stop(reason: ListeningEnd) {
            synchronized(this) { if (why == null) why = reason }
            _now.update { it?.copy(ending = true) }
            reading.stop()
        }

        private fun came(sound: FloatArray, from: Int, count: Int) {
            val levels = (from until from + count step QUARTER).map { NightEar.loudness(sound, it, minOf(it + QUARTER, from + count)) }
            silent = if (levels.all { it == null }) silent + 1 else 0
            _now.update { if (it == null || it.deaf == silent >= DEAF) it else it.copy(deaf = silent >= DEAF) }
            if (_loudness.subscriptionCount.value > 0) _loudness.update { (it + levels).takeLast(SHOWN) }
        }

        private fun tell(at: Long, sound: FloatArray?) {
            val minute = runCatching { sound?.let { NightEar.hear(at, it) } }.onFailure { LogBook.w("Night sounds: a minute wasn't told", it) }.getOrNull()
                ?: HeardMinute(at, null, 0, emptyList())
            sound?.let(free::add)
            waiting += minute
            keep()
            told += minute
            if (why == null) reasonToStop()?.let(::stop)
            _now.update { it?.copy(minutes = told.toList()) }
        }

        private fun keep() {
            runCatching {
                store.putHeard(reading.start, tz, NightEar.VERSION, waiting)
                waiting.clear()
            }.onFailure { LogBook.w("Night sounds: ${waiting.size} minutes wait to be kept", it) }
        }

        private fun reasonToStop(): ListeningEnd? {
            val inUse = power.isInteractive && !keyguard.isKeyguardLocked
            val up = morning.up(wall() / 1000, inUse, asleep(), alarms.nextPhoneAlarm()?.let { it / 1000 })
            return when {
                told.size >= LONGEST_MIN -> ListeningEnd.LONG
                batteryLow() -> ListeningEnd.BATTERY
                up -> ListeningEnd.UP
                else -> null
            }
        }

        /** What the battery has left is for the alarm and the day that begins. */
        private fun batteryLow(): Boolean {
            val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
            val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val full = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            return level in 0..full * LOW_PERCENT / 100 && battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) == 0
        }

        private fun end() {
            val heard = HeardNight(reading.start, told, why ?: ListeningEnd.CUT)
            // What still waits goes on waiting after the listening is over, on a full phone for as long as it takes: see whenRoom.
            val rest = waiting.toList()
            runCatching {
                store.whenRoom {
                    if (rest.isNotEmpty()) putHeard(reading.start, tz, NightEar.VERSION, rest)
                    endListening(reading.start, heard.why)
                }
            }.onFailure { LogBook.w("Night sounds: the end of the night wasn't kept", it) }
            LogBook.i("Night sounds: ${heard.minutes.size} minutes heard, stopped as ${heard.why.name.lowercase()}")
            over()
            if (awake.isHeld) awake.release()
            onEnd(heard)
        }
    }

    companion object {
        /** Nobody sleeps for longer than this, but many forget the phone. */
        const val LONGEST_MIN = 12 * 60
        const val LOW_PERCENT = 15

        /** How many quarters of a second a page shows: ten seconds. */
        const val SHOWN = 40
        private const val QUARTER = NightEar.RATE / 4

        /** Two seconds of nothing at all. A room is never as quiet as that. */
        private const val DEAF = 4

        /** So long the reading waits for the telling. The microphone itself holds four seconds. */
        private const val BEHIND_MS = 3_000L
        private const val SLACK_MS = 10 * 60_000L
    }
}
