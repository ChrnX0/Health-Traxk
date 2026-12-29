package club.touchtech.openmemeband.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkError
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.health.WorkoutGps
import club.touchtech.openmemeband.says
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Foreground service that keeps the band connected while the app is in the background.
 * It owns no connection logic itself: it keeps the process alive, runs the manager's reconnect
 * loop, mirrors the link state into its notification, and forwards clock, screen and Bluetooth changes.
 */
class BandService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val manager get() = bandManager

    private val systemEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> manager.connection.syncClock()
                Intent.ACTION_SCREEN_ON -> manager.lookNow()
            }
        }
    }

    /** Turned off counts too: until the next try, which can be minutes away, the app would go on saying that it reconnects by itself. */
    private val bluetoothEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)
            if (state == BluetoothAdapter.STATE_ON || state == BluetoothAdapter.STATE_OFF) manager.nudge()
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        if (!enterForeground(buildNotification(manager.link.value))) {
            stopSelf()
            return
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        val bluetoothFilter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(systemEvents, filter, RECEIVER_NOT_EXPORTED)
            // Bluetooth broadcasts can originate from the separate privileged Bluetooth process.
            registerReceiver(bluetoothEvents, bluetoothFilter, RECEIVER_EXPORTED)
        } else {
            registerReceiver(systemEvents, filter)
            registerReceiver(bluetoothEvents, bluetoothFilter)
        }

        val notifier = scope.launch {
            val notifications = getSystemService(NotificationManager::class.java)
            manager.link.collect { state ->
                // Idle/Failed mean we're about to stop; posting then would leave an orphaned notification.
                // Another one may stand in for this one.
                if (state !is LinkState.Idle && state !is LinkState.Failed && standIn() == null) {
                    notifications.notify(NOTIFICATION_ID, buildNotification(state))
                }
            }
        }
        scope.launch {
            // A workout that uses the phone's GPS needs the location type while it runs.
            WorkoutGps.users.map { it.isNotEmpty() }.distinctUntilChanged().collect { on ->
                locationMode = on && checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                showForeground()
            }
        }
        scope.launch {
            combine(WorkoutNotification.current, HomeWalkService.current) { workout, walk -> (workout != null) to (walk != null) }.distinctUntilChanged().collect { showForeground() }
        }
        scope.launch {
            runUntilNoStartIsWaiting({ manager.runUntilStopped() }, { stopSelfResult(lastStartId) })
            notifier.cancel()
            leaveForeground()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (intent?.action == ACTION_STOP) manager.setKeepConnected(false)
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        runCatching { unregisterReceiver(systemEvents) }
        runCatching { unregisterReceiver(bluetoothEvents) }
        leaveForeground()
        super.onDestroy()
    }

    private fun leaveForeground() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private var locationMode = false
    private var lastStartId = 0

    /** The notification of a workout or of a walk of six minutes, while there is one, and its number. */
    private fun standIn(): Pair<Notification, Int>? = WorkoutNotification.current.value?.let { it to WorkoutNotification.ID }
        ?: HomeWalkService.current.value?.let { it to HomeWalkService.ID }

    /** One lasting notification at a time: the one that stands in for the connection's, or else that. */
    private fun showForeground() {
        val other = standIn()
        if (other == null) {
            enterForeground(buildNotification(manager.link.value))
        } else if (enterForeground(other.first, other.second)) {
            getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        }
    }

    private fun enterForeground(notification: Notification, id: Int = NOTIFICATION_ID): Boolean = try {
        val types = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
            if (locationMode) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        startForeground(id, notification, types)
        true
    } catch (e: Exception) {
        // E.g. Bluetooth permission revoked, or the OS refused a start from the background.
        Log.w(TAG, "Couldn't enter the foreground", e)
        false
    }

    private fun createChannel() {
        val notifications = getSystemService(NotificationManager::class.java)
        // Minimised: no sound, no status-bar icon, folded at the bottom of the shade. Users who don't
        // want it at all can switch the channel off; the service keeps running either way.
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_connection),
            NotificationManager.IMPORTANCE_MIN,
        ).apply {
            description = getString(R.string.notif_channel_connection_desc)
            setShowBadge(false)
        }
        notifications.createNotificationChannel(channel)
        notifications.deleteNotificationChannel(OLD_CHANNEL_ID)
    }

    private fun buildNotification(state: LinkState): Notification {
        if (locationMode) {
            // Lending GPS to a band workout: say so, and only offer to open it.
            val open = RouteRequest.onTap(this, NOTIFICATION_ID, RouteRequest.LIVE_WORKOUT)
            return Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_band)
                .setContentTitle(getString(R.string.notif_workout_gps))
                .says(getString(R.string.workouts_notif_text))
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .addAction(Notification.Action.Builder(null, getString(R.string.workouts_notif_open), open).build())
                .build()
        }
        val hide = PendingIntent.getActivity(
            this,
            2,
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL_ID)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val title = getString(
            when (state) {
                is LinkState.Connected -> R.string.notif_connected
                LinkState.Connecting, is LinkState.LoggingIn, LinkState.Idle -> R.string.notif_connecting
                is LinkState.Waiting -> if (state.lastError == LinkError.BLUETOOTH_OFF) R.string.notif_bluetooth_off else R.string.notif_waiting
                is LinkState.Failed -> R.string.notif_stopped
            },
        )
        val text = when (state) {
            is LinkState.Connected -> state.battery?.let {
                getString(if (it.charging == true) R.string.notif_battery_charging else R.string.notif_battery, it.levelPercent)
            }
            is LinkState.Waiting -> getString(if (state.lastError == LinkError.BLUETOOTH_OFF) R.string.notif_bluetooth_off_text else R.string.notif_waiting_text)
            else -> null
        }
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(title)
            .apply { if (text != null) says(text) }
            .setContentIntent(RouteRequest.onTap(this, NOTIFICATION_ID))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(Notification.Action.Builder(null, getString(R.string.band_notif_hide), hide).build())
            .build()
    }

    companion object {
        private const val TAG = "OpenMemeBand"

        /** Public so the app can open this channel's settings for the user to hide it. */
        const val CHANNEL_ID = "band_link"
        private const val OLD_CHANNEL_ID = "connection"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "club.touchtech.openmemeband.STOP"

        /**
         * Starts (or pokes) the service. Swallows the OS refusing a background start.
         *
         * A plain start comes first: with the app open it is always allowed, and it carries no
         * deadline. `startForegroundService` closes the app if [enterForeground] doesn't run within
         * seconds, which a slow cold start can miss because the first screen is still being drawn.
         */
        fun start(context: Context) {
            val intent = Intent(context, BandService::class.java)
            try {
                try {
                    context.startService(intent)
                } catch (_: IllegalStateException) {
                    // In the background only the foreground kind may start.
                    context.startForegroundService(intent)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't start the connection service", e)
            }
        }
    }
}

/**
 * Runs [run] until [stop] is accepted. Turning the connection off and right back on sends a new start while the old run
 * is ending; the system then refuses to stop ([stop] is false) and the connection has to run again, not be left off.
 */
internal suspend fun runUntilNoStartIsWaiting(run: suspend () -> Unit, stop: () -> Boolean) {
    while (true) {
        run()
        if (stop()) return
        // Lets the start that is on its way arrive.
        delay(100)
    }
}
