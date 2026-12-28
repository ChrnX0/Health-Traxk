package club.touchtech.openmemeband.data

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.text.format.DateFormat
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.auth.AuthKey
import club.touchtech.openmemeband.service.BandService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * App-wide owner of the band connection. The UI flips [setKeepConnected]; [BandService] keeps the
 * process alive and runs [runUntilStopped], which connects, and reconnects with backoff when the
 * link drops, until the user turns it off or something only the user can fix goes wrong.
 */
class BandManager(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Each asks for one more try, so many milliseconds after the last one began. */
    private val nudges = Channel<Long>(Channel.CONFLATED)

    /** Someone has the app open. */
    @Volatile
    private var looking = false
    private val connectionOwner = Mutex()
    internal val history = BandLinkHistory(context)

    val settings = BandSettingsRepository(context)
    val connection = BandConnection(context) { DateFormat.is24HourFormat(context) }
    val link: StateFlow<LinkState> = connection.state
    val log: StateFlow<List<String>> = LogBook.tail

    fun setKeepConnected(on: Boolean) {
        scope.launch {
            settings.setKeepConnected(on)
            if (on) {
                connection.note("Background connection on")
                if (PairedDevices.hasPermission(context)) BandService.start(context)
                else connection.showFailed(LinkError.NO_PERMISSION)
            } else {
                connection.note("Background connection off")
            }
        }
    }

    /** Starts the service if the user left the background connection on. Safe to call any time. */
    fun resumeIfEnabled() {
        scope.launch {
            val s = settings.settings.first()
            if (s.keepConnected && s.band != null && s.authKey != null) {
                if (PairedDevices.hasPermission(context)) BandService.start(context)
                else connection.showFailed(LinkError.NO_PERMISSION)
            }
        }
    }

    /** Someone is looking at the app: they shouldn't have to wait for the next try, nor long for the ones after it. */
    fun onAppOpened() {
        looking = true
        resumeIfEnabled()
        lookNow()
    }

    fun onAppLeft() {
        looking = false
    }

    /**
     * The phone's screen went on, or a call rings, which it does for half a minute. After a while apart the tries are minutes away from
     * each other, and the band may be back in reach since the last one. This is one more, and those to come stay where they were.
     */
    fun lookNow() {
        if (link.value is LinkState.Waiting) nudge()
    }

    /** A message waits for the band. The same, but once a minute at most: a chat goes on and on, and each try takes five seconds of radio. */
    fun lookSoon() {
        if (link.value is LinkState.Waiting) nudges.trySend(MESSAGE_MS)
    }

    /**
     * One line per feature or prerequisite, for the shared log. Features add their own lines through
     * [reporters] so this file doesn't need to know about every one of them.
     */
    suspend fun featureReport(): List<String> {
        val s = runCatching { settings.settings.first() }.getOrNull()
        val power = context.getSystemService(android.os.PowerManager::class.java)
        val base = listOfNotNull(
            "Band chosen: ${s?.band != null} (${s?.band?.name ?: "-"})",
            "Key saved: ${s?.authKey != null}",
            "Keep connected: ${s?.keepConnected}",
            "Bluetooth permission: ${PairedDevices.hasPermission(context)}",
            "Bluetooth on: ${runCatching { PairedDevices.isBluetoothOn(context) }.getOrDefault(false)}",
            "Companion association: ${runCatching { s?.band?.address?.let { CompanionLink.isAssociated(context, it) } ?: false }.getOrDefault(false)}",
            "Battery optimisation ignored: ${power?.isIgnoringBatteryOptimizations(context.packageName)}",
            s?.band?.let { CameraButton.report(context, it) },
        )
        return base + reporters.flatMap { runCatching { it() }.getOrElse { e -> listOf("report failed: $e") } }
    }

    private val reporters = mutableListOf<() -> List<String>>()

    fun addReporter(reporter: () -> List<String>) {
        reporters += reporter
    }

    /** Try now, e.g. when the band or Bluetooth comes back, without waiting for the time of the next try. */
    fun nudge() {
        nudges.trySend(0)
    }

    /** Runs until the background connection is turned off or the band/key are removed. */
    suspend fun runUntilStopped() = connectionOwner.withLock {
        try {
            // A new target cancels the attempt in progress; "off" (null) cancels it and ends the loop.
            targets().collectLatest { target -> if (target == null) throw Stop else connectLoop(target) }
        } catch (_: Stop) {
            // Turned off, or band/key removed.
        } finally {
            connection.showStopped()
        }
    }

    private object Stop : Exception() {
        private fun readResolve(): Any = Stop
    }

    private fun targets(): Flow<Target?> = settings.settings
        .map { s -> if (s.keepConnected && s.band != null && s.authKey != null) Target(s.band.address, s.authKey) else null }
        .distinctUntilChanged()

    @SuppressLint("MissingPermission") // checked at the top of each attempt
    private suspend fun connectLoop(target: Target) {
        var failures = 0
        /** The time of the next try, on the clock that goes on while the phone sleeps. One made before it, for a nudge, doesn't change it. */
        var due = 0L
        connection.showWaiting(lastError = null, retryAtMillis = null)
        while (true) {
            if (!PairedDevices.hasPermission(context)) return stopWith(LinkError.NO_PERMISSION)
            if (!PairedDevices.isBluetoothOn(context)) {
                connection.showWaiting(LinkError.BLUETOOTH_OFF, retryAtMillis = null)
                withTimeoutOrNull(BLUETOOTH_POLL_MS) { nudges.receive() }
                continue
            }

            val started = SystemClock.elapsedRealtime()
            val outcome = try {
                connection.runOnce(target.address, target.key)
            } catch (error: SecurityException) {
                if (!PairedDevices.hasPermission(context)) return stopWith(LinkError.NO_PERMISSION)
                connection.note("Android rejected the Bluetooth operation: ${error.javaClass.simpleName}")
                Outcome(LinkError.CANT_REACH, false)
            }
            history.record(outcome, SystemClock.elapsedRealtime() - started)
            if (outcome.error.isFatal) return stopWith(outcome.error)

            val now = SystemClock.elapsedRealtime()
            if (outcome.reachedReady || now >= due) {
                failures = if (outcome.reachedReady) 0 else failures + 1
                due = now + BACKOFF_MS[minOf(failures, BACKOFF_MS.lastIndex)]
            }
            if (looking) due = minOf(due, now + LOOKING_MS)
            connection.note("Retrying in ${(due - now) / 1000} s")
            connection.showWaiting(outcome.error, System.currentTimeMillis() + due - now)
            waitOrNudge(due, started)
        }
    }

    /** Counts the time the phone sleeps as well, like [delayWithSleep], and ends early when a nudge wants it: the last try [began] then. */
    private suspend fun waitOrNudge(due: Long, began: Long) {
        var until = due
        while (true) {
            val left = until - SystemClock.elapsedRealtime()
            if (left <= 0) return
            withTimeoutOrNull(minOf(left, LOOK_MS)) { nudges.receive() }?.let { until = minOf(until, began + it) }
        }
    }

    private suspend fun stopWith(error: LinkError): Nothing {
        connection.note("Stopped: ${error.name.lowercase()}")
        connection.showFailed(error)
        // A permission can be restored in Android settings; keep the user's preference so
        // opening the app can resume the service after access is granted again.
        if (error != LinkError.NO_PERMISSION) settings.setKeepConnected(false)
        throw Stop
    }

    private data class Target(val address: String, val key: AuthKey)

    private companion object {
        /** After a drop from a working link, retry fast; after repeated failures, back off to 5 min. */
        val BACKOFF_MS = longArrayOf(3_000, 10_000, 30_000, 60_000, 120_000, 300_000)
        const val BLUETOOTH_POLL_MS = 30_000L

        /** From one try to the next while messages come. */
        const val MESSAGE_MS = 60_000L

        /** The longest wait while the app is open: the band may be on its way back, and its values stand still until then. */
        const val LOOKING_MS = 30_000L

        /** How soon after waking up the phone notices that a wait is over. */
        const val LOOK_MS = 5_000L
    }
}
