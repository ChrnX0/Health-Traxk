package club.touchtech.openmemeband.features

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.PowerManager
import androidx.core.content.ContextCompat
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.protocol.features.PhoneUse
import club.touchtech.openmemeband.protocol.features.PhoneUse.Ask
import club.touchtech.openmemeband.protocol.features.PhoneUse.Screen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Tells the band whether the phone is in use while its wearer may be falling asleep, so that reading in bed isn't taken for sleep.
 * The phone is watched only between the band's questions: its screen from [Ask.WATCH] to [Ask.STOP_WATCHING], and its movement for
 * the minute from [Ask.TRACE] to [Ask.FINISH_TRACE]. Nothing of it is kept, and what is on the screen is never looked at.
 */
class PhoneUseAnswers(
    private val context: Context,
    private val connection: BandLink,
    private val scope: CoroutineScope,
    /** The band showed that it understood an answer. */
    private val proved: () -> Unit,
) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val sensors = context.getSystemService(SensorManager::class.java)

    /** Whether the person lets the app answer, and whether the band wants to know. */
    private var on = false
    private var asked = false

    /** What the band was last told; null while the screen isn't watched. */
    private var told: Screen? = null

    /** Null while the movement isn't followed. */
    private var trace: PhoneUse.Trace? = null
    private var limit: Job? = null

    private var asks = 0
    private var states = 0
    private var traces = 0
    private var moved = 0

    private val screens = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onScreen(present = intent.action == Intent.ACTION_USER_PRESENT)
    }

    private val movement = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) = onMoved(event.values)
        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }

    fun start(on: Flow<Boolean>) {
        scope.launch { on.distinctUntilChanged().collect(::turn) }
    }

    @Synchronized
    private fun turn(on: Boolean) {
        this.on = on
        if (on) return watch()
        // The band goes by the last it heard: with the screen off it asks for no more movement.
        if (told != null) tell(Screen.OFF)
        rest()
    }

    @Synchronized
    fun onBand(ask: Ask) {
        when (ask) {
            Ask.WATCH -> {
                asks++
                asked = true
                watch()
            }
            Ask.STOP_WATCHING -> {
                asked = false
                rest()
            }
            Ask.TRACE -> follow()
            Ask.FINISH_TRACE -> finish()
        }
    }

    /** The band forgets all of it, and asks again once it is back. */
    @Synchronized
    fun onDisconnected() {
        asked = false
        rest()
    }

    /** The band starts from a screen that is off, so it is told right away how it is. */
    private fun watch() {
        if (!on || !asked) return
        if (told == null) {
            val changes = IntentFilter(Intent.ACTION_SCREEN_ON).apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            // The unlock is said by the lock screen, an app apart from Android's own process: only an exported receiver hears it. No other app can say any of the three.
            ContextCompat.registerReceiver(context, screens, changes, ContextCompat.RECEIVER_EXPORTED)
        }
        tell(screen(present = false))
    }

    private fun rest() {
        if (told != null) context.unregisterReceiver(screens)
        told = null
        stopFollowing()
    }

    @Synchronized
    private fun onScreen(present: Boolean) {
        // One that was already on its way when the band had heard enough.
        val before = told ?: return
        val now = screen(present)
        if (now != before) tell(now)
    }

    /** With someone [present] the lock is open, even if it still says that it isn't. */
    private fun screen(present: Boolean) = when {
        !power.isInteractive -> Screen.OFF
        present || !keyguard.isKeyguardLocked -> Screen.UNLOCKED
        else -> Screen.LOCKED
    }

    private fun tell(screen: Screen) {
        told = screen
        states++
        say(PhoneUse.state(screen), "how the phone's screen is")
    }

    private fun follow() {
        if (told == null) return
        // The band asks this only of a phone that it was told is unlocked.
        if (traces++ == 0) proved()
        finish()
        trace = PhoneUse.Trace()
        sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sensors.registerListener(movement, it, SensorManager.SENSOR_DELAY_NORMAL) }
        limit = scope.launch {
            delay(LONGEST_TRACE_MS)
            finish()
        }
    }

    @Synchronized
    private fun onMoved(pull: FloatArray) {
        trace?.felt(pull[0], pull[1], pull[2])
    }

    @Synchronized
    private fun finish() {
        val moves = trace?.moves ?: return
        stopFollowing()
        if (moves > 0) moved++
        say(PhoneUse.trace(moves), "how the phone moved")
    }

    private fun stopFollowing() {
        limit?.cancel()
        if (trace != null) sensors.unregisterListener(movement)
        trace = null
    }

    /** With its screen off the phone may go to sleep before the message has left. */
    private fun say(answer: ByteArray, label: String) {
        power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HealthTraxk:phoneuse").acquire(AWAKE_MS)
        connection.send(answer, label)
    }

    @Synchronized
    fun report(): List<String> = listOf("Phone use at bedtime: on: $on, band asked: $asks, screen told: $states, movement asked: $traces, moved: $moved")

    private companion object {
        /** The band wants the answer after one minute. Should it never ask, the sensor doesn't go on all night. */
        const val LONGEST_TRACE_MS = 5 * 60_000L
        const val AWAKE_MS = 3_000L
    }
}
