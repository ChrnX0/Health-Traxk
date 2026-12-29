package club.touchtech.openmemeband.data

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresPermission
import androidx.annotation.StringRes
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.WorkoutMessage
import club.touchtech.openmemeband.protocol.auth.AuthKey
import club.touchtech.openmemeband.protocol.features.BandCapabilities
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.messages.BatteryStatus
import club.touchtech.openmemeband.protocol.messages.DeviceInfo
import club.touchtech.openmemeband.protocol.messages.PhoneInfo
import club.touchtech.openmemeband.protocol.session.BandEvent
import club.touchtech.openmemeband.protocol.session.BandSession
import club.touchtech.openmemeband.protocol.session.Failure
import club.touchtech.openmemeband.protocol.session.LinkLiveness
import club.touchtech.openmemeband.protocol.session.Stage
import club.touchtech.openmemeband.protocol.wire.ProtoDump
import java.io.IOException
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

sealed interface LinkState {
    data object Idle : LinkState
    data object Connecting : LinkState
    data class LoggingIn(val stage: Stage) : LinkState

    /** [login] counts the logins: whoever looks late sees only the last state, and by it still knows a link that was lost and is back. */
    data class Connected(val info: DeviceInfo? = null, val battery: BatteryStatus? = null, val login: Int = 0) : LinkState

    /** Between attempts. [lastError] is why the previous attempt ended; null for a clean start. */
    data class Waiting(val lastError: LinkError?, val retryAtMillis: Long?) : LinkState

    /** Stopped for good until the user acts: wrong key, unpaired band, missing permission. */
    data class Failed(val error: LinkError) : LinkState
}

/** The phone is reaching the band, or the two are making themselves known: nothing for the user to do. */
val LinkState.isOnTheWay: Boolean get() = this == LinkState.Connecting || this is LinkState.LoggingIn

/** Why something didn't go to the band, for whoever asked for it. */
@get:StringRes
val LinkState.whyNotSent: Int get() = if (isOnTheWay) R.string.band_still_connecting else R.string.band_not_connected

enum class LinkError {
    /** The socket didn't open: band out of range, asleep, or held by another app. */
    CANT_REACH,
    TIMEOUT,
    WRONG_KEY,
    NOT_BOUND,
    UNSUPPORTED,
    REJECTED,
    PROTOCOL,
    DISCONNECTED,
    BLUETOOTH_OFF,
    NO_PERMISSION,
    ;

    /** Retrying won't help; the user has to fix something first. */
    val isFatal: Boolean get() = this in setOf(WRONG_KEY, NOT_BOUND, UNSUPPORTED, REJECTED, NO_PERMISSION)
}

/** A command from the band we don't handle yet, decoded generically for the inspector. */
data class RawCommand(val time: String, val type: Int, val subtype: Int, val dump: String, val redactedDump: String)

/** How one connection attempt ended. */
data class Outcome(
    val error: LinkError,
    val reachedReady: Boolean,
    val socketOpened: Boolean = reachedReady,
    val readyMillis: Long? = null,
)

/**
 * Bluetooth serial connection to the band. [runOnce] opens the socket, logs in, and keeps the
 * link until it drops or the caller is cancelled. [BandManager] runs it in a reconnect loop.
 */
class BandConnection(private val context: Context, private val is24Hour: () -> Boolean) : BandLink {
    private val _state = MutableStateFlow<LinkState>(LinkState.Idle)
    override val state: StateFlow<LinkState> = _state.asStateFlow()
    private val logins = AtomicInteger()

    private val _inbox = MutableStateFlow<List<RawCommand>>(emptyList())

    /** Newest first. */
    val inbox: StateFlow<List<RawCommand>> = _inbox.asStateFlow()

    @Volatile
    private var session: BandSession? = null
    @Volatile
    private var addressInUse: String? = null

    private val _incoming = MutableSharedFlow<Incoming>(extraBufferCapacity = 64)

    /** Decoded band-initiated commands for the feature handlers. Hot; nothing is replayed. */
    val incoming: SharedFlow<Incoming> = _incoming.asSharedFlow()

    private val _activity = MutableSharedFlow<BandEvent>(extraBufferCapacity = 256)

    override val activity: SharedFlow<BandEvent> = _activity.asSharedFlow()

    private val _studies = MutableSharedFlow<BandEvent>(extraBufferCapacity = 256)

    override val studies: SharedFlow<BandEvent> = _studies.asSharedFlow()

    private val _bulk = MutableSharedFlow<ByteArray>(extraBufferCapacity = 1024)

    override val bulk: SharedFlow<ByteArray> = _bulk.asSharedFlow()

    /** Whether the login tells the band that this phone takes its screenshots. */
    @Volatile
    var takesScreenshots: Boolean = false

    private val _ready = MutableSharedFlow<Unit>(extraBufferCapacity = 4)

    /** Fires each time a login completes, after the clock sync, so features can push their state. */
    val ready: SharedFlow<Unit> = _ready.asSharedFlow()

    private val _batteryReadAt = MutableStateFlow<Long?>(null)

    /** When the band last told its battery, also when it told the same level again, which leaves [state] as it was. */
    val batteryReadAt: StateFlow<Long?> = _batteryReadAt.asStateFlow()

    override val isReady: Boolean get() = session?.stage == Stage.READY
    override val readyAddress: String? get() = addressInUse?.takeIf { isReady }

    @Volatile
    override var heardAt: Long? = null
        private set

    private val _capabilities = MutableStateFlow<BandCapabilities?>(null)

    /** The capability word from this login, or null before login or when the band left it out. */
    val capabilities: StateFlow<BandCapabilities?> = _capabilities.asStateFlow()

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    suspend fun runOnce(address: String, key: AuthKey): Outcome = withContext(Dispatchers.IO) {
        _state.value = LinkState.Connecting
        _capabilities.value = null
        val device = context.getSystemService(BluetoothManager::class.java)?.adapter?.getRemoteDevice(address)
            ?: return@withContext Outcome(LinkError.CANT_REACH, false).also { note("No Bluetooth adapter") }
        val sock = try {
            device.createRfcommSocketToServiceRecord(SPP_UUID)
        } catch (e: IOException) {
            note("Couldn't create socket: ${e.message}")
            return@withContext Outcome(LinkError.CANT_REACH, false)
        }

        val ending = AtomicReference<LinkError?>(null)
        var socketOpened = false
        var readyAt: Long? = null

        coroutineScope {
            // Blocking socket calls ignore cancellation; closing the socket is what unblocks them.
            launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    runCatching { sock.close() }
                }
            }
            try {
                note("Opening serial link to ${device.name ?: address}")
                val connecting = AtomicBoolean(true)
                val connectWatchdog = launch {
                    delay(CONNECT_TIMEOUT_MS)
                    if (connecting.compareAndSet(true, false)) {
                        note("Bluetooth socket did not open within ${CONNECT_TIMEOUT_MS / 1000} s")
                        runCatching { sock.close() }
                    }
                }
                try {
                    sock.connect()
                    if (!connecting.compareAndSet(true, false)) {
                        ending.set(LinkError.TIMEOUT)
                        return@coroutineScope
                    }
                } catch (e: IOException) {
                    note("Couldn't open the link: ${e.message}")
                    ending.set(if (connecting.getAndSet(false)) LinkError.CANT_REACH else LinkError.TIMEOUT)
                    return@coroutineScope
                } finally {
                    connectWatchdog.cancel()
                }
                note("Link open, logging in")
                socketOpened = true
                _state.value = LinkState.LoggingIn(Stage.IDLE)

                val output = sock.outputStream
                val lastRead = AtomicLong(SystemClock.uptimeMillis())
                val newSession = BandSession(
                    authKey = key,
                    phone = phoneInfo(),
                    send = { bytes ->
                        synchronized(output) {
                            try {
                                output.write(bytes)
                                output.flush()
                            } catch (error: IOException) {
                                if (ending.compareAndSet(null, LinkError.DISCONNECTED)) {
                                    note("Bluetooth write failed: ${error.message}")
                                }
                                runCatching { sock.close() }
                                throw error
                            }
                        }
                    },
                    onEvent = { event ->
                        when (event) {
                            is BandEvent.StageChanged -> {
                                note("Stage: ${event.stage.name.lowercase()}")
                                when (event.stage) {
                                    Stage.READY -> {
                                        readyAt = SystemClock.elapsedRealtime()
                                        _state.value = LinkState.Connected(login = logins.incrementAndGet())
                                        // The reader must finish acknowledging the login frame before
                                        // normal feature traffic can start on the writer.
                                        val readySession = session
                                        writer.execute {
                                            if (readySession != null && session === readySession) afterLogin(readySession)
                                        }
                                    }
                                    Stage.FAILED, Stage.IDLE -> Unit
                                    else -> _state.value = LinkState.LoggingIn(event.stage)
                                }
                            }
                            is BandEvent.Failed -> {
                                ending.compareAndSet(null, event.failure.toLinkError())
                                note("Login failed: ${event.failure}")
                                runCatching { sock.close() }
                            }
                            else -> onEvent(event)
                        }
                    },
                )
                addressInUse = address
                session = newSession

                launch {
                    delay(HANDSHAKE_TIMEOUT_MS)
                    if (newSession.stage != Stage.READY) {
                        ending.compareAndSet(null, LinkError.TIMEOUT)
                        note("No answer during ${newSession.stage.name.lowercase()}")
                        runCatching { sock.close() }
                    }
                }
                launch {
                    // The socket can stay open after the peer stops responding. Probe idle links
                    // without blocking this watchdog on the same socket we're checking.
                    val liveness = LinkLiveness(IDLE_PROBE_MS, PROBE_TIMEOUT_MS)
                    // The level ages while the phone sleeps, so its age is counted on the clock that doesn't stop then.
                    // The link's silence is not: a phone that was asleep heard nothing because it wasn't listening.
                    var batteryAt = SystemClock.elapsedRealtime()
                    while (true) {
                        delay(LINK_CHECK_MS)
                        val battery = (_state.value as? LinkState.Connected ?: continue).battery
                        val now = SystemClock.uptimeMillis()
                        val action = liveness.check(now, lastRead.get())
                        if (action == LinkLiveness.Action.RECONNECT) {
                            ending.compareAndSet(null, LinkError.TIMEOUT)
                            note("Bluetooth link went silent after a keep-alive request")
                            runCatching { sock.close() }
                            break
                        }
                        val age = SystemClock.elapsedRealtime() - batteryAt
                        if (action == LinkLiveness.Action.PROBE || age >= if (battery?.charging == true) BATTERY_CHARGING_MS else BATTERY_REFRESH_MS) {
                            batteryAt = SystemClock.elapsedRealtime()
                            writer.execute {
                                if (session === newSession) runCatching { newSession.requestBattery() }
                            }
                        }
                    }
                }

                newSession.start()
                val input = sock.inputStream
                val buffer = ByteArray(4096)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (n == 0) continue
                    lastRead.set(SystemClock.uptimeMillis())
                    heardAt = SystemClock.elapsedRealtime()
                    newSession.onBytes(buffer.copyOf(n))
                }
                if (ending.get() == null) note("Band closed the link")
            } catch (e: IOException) {
                if (ending.get() == null) note("Link lost: ${e.message}")
            } finally {
                val ended = session
                session = null
                addressInUse = null
                // After whatever is being written now, which fails on the closed socket and counts too.
                if (ended != null) writer.execute { ended.lost().forEach { it() } }
                // Stops the closer, the login watchdog and the battery ticker so the scope can finish.
                coroutineContext.cancelChildren()
            }
        }
        Outcome(
            ending.get() ?: LinkError.DISCONNECTED,
            reachedReady = readyAt != null,
            socketOpened = socketOpened,
            readyMillis = readyAt?.let { SystemClock.elapsedRealtime() - it },
        )
    }

    /** Re-sends the phone's time and zone, e.g. after the user changes them. */
    fun syncClock() {
        val s = session?.takeIf { it.stage == Stage.READY } ?: return
        // Called on the main thread by a broadcast: a socket write there can freeze the app.
        writer.execute {
            if (!isCurrent(s)) return@execute
            runCatching { s.setClock(ZonedDateTime.now(), is24Hour()) }
                .onSuccess { note("Clock synced") }
                .onFailure { note("Clock sync failed: ${it.message}") }
        }
    }

    override fun send(bytes: ByteArray, label: String, quiet: Boolean, onLost: (() -> Unit)?): Boolean {
        val s = session?.takeIf { it.stage == Stage.READY } ?: return false.also { note("Not connected, dropped $label") }
        // Socket writes can block when the link degrades; never do them on the caller's (often main) thread.
        writer.execute {
            if (!isCurrent(s)) {
                note("Link went down, dropped $label")
                onLost?.invoke()
                return@execute
            }
            runCatching { s.sendEncoded(bytes, onLost) }
                .onSuccess { if (!quiet) note("Sent $label") }
                .onFailure {
                    note("Sending $label failed: ${it.message}")
                    // What fails on the socket was already counted by the session, which tells it when the link ends.
                    if (it !is IOException) onLost?.invoke()
                }
        }
        return true
    }

    /** Returns once everything handed to [send] so far is out, or in 5 seconds from a link that hangs. */
    suspend fun awaitSent() {
        val out = CompletableDeferred<Unit>()
        writer.execute { out.complete(Unit) }
        withTimeoutOrNull(5_000) { out.await() }
    }

    /** Tells a connected band about a change in [takesScreenshots]. */
    fun sendCapabilities() {
        val s = session?.takeIf { it.stage == Stage.READY } ?: return
        writer.execute {
            if (!isCurrent(s)) return@execute
            runCatching { s.sendCapabilities(takesScreenshots) }
                .onSuccess { note("Sent phone capabilities") }
                .onFailure { note("Sending phone capabilities failed: ${it.message}") }
        }
    }

    /** Sends upload parts on the bulk channel, in order, after the band accepted the upload. */
    fun sendBulk(parts: List<ByteArray>, label: String): Boolean {
        val s = session?.takeIf { it.stage == Stage.READY } ?: return false.also { note("Not connected, dropped $label") }
        writer.execute {
            if (!isCurrent(s)) return@execute note("Link went down, dropped $label")
            runCatching { parts.forEach { if (isCurrent(s)) s.sendBulk(it) } }
                .onSuccess { note("Sent $label (${parts.size} parts, ${parts.sumOf { it.size }} bytes)") }
                .onFailure { note("Sending $label failed: ${it.message}") }
        }
        return true
    }

    /**
     * Sends a large upload (a watch face or band app) on its own thread so commands keep flowing,
     * keeping at most [UPLOAD_WINDOW] frames unacknowledged so the band isn't flooded. [onProgress]
     * gets parts sent and the total; [onDone] gets null on success or a short reason.
     */
    fun sendBulkPaced(
        parts: List<ByteArray>,
        label: String,
        cancelled: () -> Boolean,
        onProgress: (Int, Int) -> Unit,
        onDone: (String?) -> Unit,
    ): Boolean {
        val s = session?.takeIf { it.stage == Stage.READY } ?: return false.also { note("Not connected, dropped $label") }
        uploader.execute {
            val error = runCatching {
                parts.forEachIndexed { i, part ->
                    check(!cancelled()) { "the band cancelled the upload" }
                    var waited = 0L
                    while (s.inFlight() >= UPLOAD_WINDOW) {
                        check(isCurrent(s)) { "the link went down" }
                        check(waited < UPLOAD_STALL_MS) { "the band stopped acknowledging" }
                        Thread.sleep(5)
                        waited += 5
                    }
                    check(isCurrent(s)) { "the link went down" }
                    s.sendBulk(part)
                    onProgress(i + 1, parts.size)
                }
            }.exceptionOrNull()
            if (error == null) note("Sent $label (${parts.size} parts, ${parts.sumOf { it.size }} bytes)")
            else note("Sending $label failed: ${error.message}")
            onDone(error?.let { it.message ?: it.javaClass.simpleName })
        }
        return true
    }

    private val uploader = Executors.newSingleThreadExecutor { Thread(it, "band-upload").apply { isDaemon = true } }

    /** One thread for all feature writes, so they stay in order. */
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "band-writer").apply { isDaemon = true } }

    /** Sends a bare `Command{type, subtype}`; replies show up in [inbox] unless we already decode them. */
    fun request(type: Int, subtype: Int): Boolean {
        val s = session?.takeIf { it.stage == Stage.READY } ?: return false
        writer.execute {
            if (!isCurrent(s)) return@execute note("Link went down, dropped request $type/$subtype")
            runCatching { s.request(type, subtype) }
                .onSuccess { note("Sent request $type/$subtype") }
                .onFailure { note("Request $type/$subtype failed: ${it.message}") }
        }
        return true
    }

    fun clearInbox() {
        _inbox.value = emptyList()
    }

    override fun refreshBattery() {
        val s = session?.takeIf { it.stage == Stage.READY } ?: return
        writer.execute {
            if (!isCurrent(s)) return@execute
            runCatching { s.requestBattery() }.onFailure { note("Battery request failed: ${it.message}") }
        }
    }

    fun showWaiting(lastError: LinkError?, retryAtMillis: Long?) {
        _state.value = LinkState.Waiting(lastError, retryAtMillis)
    }

    fun showFailed(error: LinkError) {
        _state.value = LinkState.Failed(error)
    }

    /** Back to idle, unless we're showing a failure the user still needs to see. */
    fun showStopped() {
        _state.update { if (it is LinkState.Failed) it else LinkState.Idle }
    }

    fun note(line: String) = LogBook.i(line)

    private fun isCurrent(s: BandSession): Boolean = session === s && s.stage == Stage.READY

    private fun afterLogin(s: BandSession) {
        runCatching {
            s.setClock(ZonedDateTime.now(), is24Hour())
            note("Clock synced")
            s.requestDeviceInfo()
            s.requestBattery()
        }.onFailure { note("Post-login requests failed: ${it.message}") }
        if (isCurrent(s)) _ready.tryEmit(Unit)
    }

    /** A reader that fell a whole buffer behind misses the message, and the log is the only place that can tell. */
    private fun deliver(message: Incoming) {
        if (!_incoming.tryEmit(message)) note("Band message dropped: ${message.javaClass.simpleName}")
    }

    private var batteryNoted: String? = null

    private fun onEvent(event: BandEvent) {
        when (event) {
            is BandEvent.Info -> {
                note("Device: ${event.info.model}, firmware ${event.info.firmware}")
                updateConnected { it.copy(info = event.info) }
            }
            is BandEvent.Battery -> {
                // Asked for every minute or so: only a change is worth a line in the log.
                val line = "Battery: ${event.status.levelPercent}%${if (event.status.charging == true) ", charging" else ""}"
                if (line != batteryNoted) note(line)
                batteryNoted = line
                updateConnected { it.copy(battery = event.status) }
                _batteryReadAt.value = System.currentTimeMillis()
            }
            is BandEvent.Unhandled -> {
                val decoded = Incoming.parse(event.type, event.subtype, event.command)
                // Streams of a workout, the question for the location among them: delivered, not logged.
                if (decoded is Incoming.Realtime || decoded is Incoming.Workout && (decoded.message is WorkoutMessage.Stats || decoded.message is WorkoutMessage.Open)) {
                    deliver(decoded)
                    return
                }
                if (decoded != null) {
                    // Class name only: the decoded value can hold message text or phone numbers.
                    note("Band: ${event.type}/${event.subtype} ${decoded.javaClass.simpleName}")
                    deliver(decoded)
                    return
                }
                note("Unhandled command ${event.type}/${event.subtype}")
                val entry = RawCommand(
                    time = TIME.format(LocalTime.now()),
                    type = event.type,
                    subtype = event.subtype,
                    dump = ProtoDump.describe(event.command),
                    redactedDump = ProtoDump.describe(event.command, redact = true),
                )
                _inbox.update { (listOf(entry) + it).take(MAX_INBOX) }
            }
            is BandEvent.ActivityFileReceived, is BandEvent.ActivityChunk, is BandEvent.ActivityFileError -> {
                if (!_activity.tryEmit(event)) note("Activity event dropped: $event")
            }
            is BandEvent.StudyFileReceived, is BandEvent.StudyChunk, is BandEvent.StudyFileError -> {
                if (!_studies.tryEmit(event)) note("Study event dropped: $event")
            }
            is BandEvent.Dropped -> note("Skipped something from the band we couldn't read: ${event.reason}")
            is BandEvent.Bulk -> if (!_bulk.tryEmit(event.segment)) note("Bulk segment dropped")
            is BandEvent.Capabilities -> {
                note("Band capabilities: ${event.device?.let { "0x" + it.toString(16) } ?: "none"}, v2 ${event.v2?.let { "0x" + it.toString(16) } ?: "none"}")
                _capabilities.value = event.device?.let(::BandCapabilities)
            }
            is BandEvent.StageChanged, is BandEvent.Failed -> Unit
        }
    }

    private fun updateConnected(change: (LinkState.Connected) -> LinkState.Connected) =
        _state.update { if (it is LinkState.Connected) change(it) else it }

    private fun Failure.toLinkError() = when (this) {
        Failure.WrongKey -> LinkError.WRONG_KEY
        Failure.NotBound -> LinkError.NOT_BOUND
        is Failure.UnsupportedTransport -> LinkError.UNSUPPORTED
        is Failure.Rejected -> LinkError.REJECTED
        is Failure.Protocol -> LinkError.PROTOCOL
    }

    private fun phoneInfo() = PhoneInfo(
        apiLevel = Build.VERSION.SDK_INT,
        model = Build.MODEL,
        region = Locale.getDefault().language.take(2).uppercase(Locale.ROOT).ifEmpty { "EN" },
        takesScreenshots = takesScreenshots,
    )

    private companion object {
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        const val CONNECT_TIMEOUT_MS = 20_000L
        const val HANDSHAKE_TIMEOUT_MS = 20_000L
        const val UPLOAD_WINDOW = 16
        const val UPLOAD_STALL_MS = 40_000L
        const val BATTERY_REFRESH_MS = 15 * 60_000L

        /** On the charger the level goes up by a percent or two a minute. */
        const val BATTERY_CHARGING_MS = 60_000L
        const val LINK_CHECK_MS = 5_000L
        const val IDLE_PROBE_MS = 60_000L
        const val PROBE_TIMEOUT_MS = 30_000L
        const val MAX_INBOX = 30
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)
    }
}
