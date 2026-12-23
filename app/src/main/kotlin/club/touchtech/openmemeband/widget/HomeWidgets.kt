package club.touchtech.openmemeband.widget

import android.content.res.Configuration
import android.content.ComponentCallbacks
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.text.format.DateUtils
import android.widget.RemoteViews
import club.touchtech.openmemeband.MainActivity
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.SensitiveLock
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.byDay
import club.touchtech.openmemeband.health.last
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.health.sleptMinutes
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.protocol.activity.SleepDays
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Formatter
import java.util.TimeZone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Battery of the band, on the home screen. */
class BatteryWidget : HomeWidget()

/** Last night's sleep, on the home screen; the values stay hidden until the user shows them. */
class SleepWidget : HomeWidget()

abstract class HomeWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        // The sleep one reads the database: off the main thread, within the broadcast's time.
        val pending: PendingResult? = goAsync() // null when this isn't a broadcast
        // Inside launch, `javaClass` would be the coroutine's.
        val kind = javaClass
        HomeWidgets.scope.launch {
            try {
                HomeWidgets.draw(context.applicationContext, kind, ids)
            } finally {
                pending?.finish()
            }
        }
    }
}

/**
 * Optional home-screen widgets (idea 080). Sleep is health data on a public surface, so its values show
 * only after the user turns them on, never while the app's own lock (085) is on and never on the lock
 * screen. The choice lives in `shared_prefs/home_widgets.xml`, which is not in backups: a restored
 * phone starts hidden.
 */
internal object HomeWidgets {
    private const val PREFS = "home_widgets"
    private const val KEY_SHOW_SLEEP = "show_sleep"
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun showsSleep(context: Context): Boolean = prefs(context).getBoolean(KEY_SHOW_SLEEP, false)

    fun setShowsSleep(context: Context, show: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHOW_SLEEP, show).apply()
        refresh(context, SleepWidget::class.java)
    }

    /** Redraws the widgets as battery and nights arrive. Called once, from the Application. */
    @OptIn(FlowPreview::class)
    fun start(context: Context) {
        context.registerComponentCallbacks(object : ComponentCallbacks {
            private var language = context.resources.configuration.locales

            override fun onConfigurationChanged(newConfig: Configuration) {
                if (newConfig.locales == language) return
                language = newConfig.locales
                refresh(context, BatteryWidget::class.java)
                refresh(context, SleepWidget::class.java)
            }

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = Unit
        })
        scope.launch {
            // The reading's time changes with every link event: half an hour is close enough here.
            context.lastSeen.value.map { Triple(it.battery, it.charging, it.batteryAt?.div(30 * 60_000L)) }
                .distinctUntilChanged().debounce(1_000).collect { refresh(context, BatteryWidget::class.java) }
        }
        scope.launch {
            // A sync writes many files in a row.
            context.features.health.store.changes.debounce(5_000).collect { refresh(context, SleepWidget::class.java) }
        }
    }

    fun refresh(context: Context, kind: Class<out HomeWidget>) {
        val app = context.applicationContext
        scope.launch { draw(app, kind, null) }
    }

    fun draw(context: Context, kind: Class<out HomeWidget>, only: IntArray?) {
        // Null on phones without home-screen widgets.
        val manager = AppWidgetManager.getInstance(context) ?: return
        val ids = only ?: manager.getAppWidgetIds(ComponentName(context, kind))
        if (ids.isEmpty()) return
        try {
            for (id in ids) manager.updateAppWidget(id, if (kind == SleepWidget::class.java) sleep(context, onLockScreen(manager, id)) else battery(context))
        } catch (e: Exception) {
            // The kind of error only: never a measurement in the log.
            LogBook.w("Widget not updated (${e.javaClass.simpleName})")
        }
    }

    private fun onLockScreen(manager: AppWidgetManager, id: Int): Boolean =
        manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, -1) == AppWidgetProviderInfo.WIDGET_CATEGORY_KEYGUARD

    private fun battery(context: Context): RemoteViews {
        val seen = context.lastSeen.value.value
        val level = seen.battery
        val detail = listOfNotNull(
            if (seen.charging == true) context.getString(R.string.traxk_widget_charging) else null,
            seen.batteryAt?.let { context.getString(R.string.traxk_widget_read_at, whenText(context, it)) },
        ).joinToString(" · ")
        return views(
            context,
            icon = R.drawable.ic_watch,
            title = R.string.traxk_widget_battery,
            value = if (level == null) context.getString(R.string.traxk_widget_none) else context.getString(R.string.traxk_widget_percent, level),
            detail = detail,
        )
    }

    private fun sleep(context: Context, lockScreen: Boolean): RemoteViews {
        val hidden = !showsSleep(context) || SensitiveLock.isEnabled(context) || lockScreen
        if (hidden) {
            return views(context, R.drawable.ic_bedtime, R.string.traxk_widget_sleep, context.getString(R.string.traxk_widget_hidden), context.getString(R.string.traxk_widget_hidden_sub))
        }
        val night = lastNight(context.features.health.store)
        val minutes = night?.sleptMinutes
        return views(
            context,
            icon = R.drawable.ic_bedtime,
            title = R.string.traxk_widget_sleep,
            value = if (minutes == null) context.getString(R.string.traxk_widget_none) else context.getString(R.string.trends_dur_hm, minutes / 60, minutes % 60),
            // The date is always there, so an old night can't pass for the last one.
            detail = night?.let { context.getString(R.string.traxk_widget_woke, whenText(context, it.last.end * 1000, it.last.tz)) }.orEmpty(),
        )
    }

    /** The newest main night of the last two weeks; naps don't count. */
    private fun lastNight(store: HealthStore): SleepDays.Day<HealthStore.Sleep>? {
        val now = System.currentTimeMillis() / 1000
        return store.sleeps(now - 14 * 86_400L, now + 86_400L).byDay(ZoneId.systemDefault()).filter { !it.main.nap }.maxByOrNull { it.main.start }
    }

    /** In the time of the place it happened when [offsetSeconds] is known, as the Sleep screen has it, else in the phone's. */
    private fun whenText(context: Context, millis: Long, offsetSeconds: Int? = null): String {
        val flags = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL or DateUtils.FORMAT_NO_YEAR
        val zone = offsetSeconds?.takeIf { it in -64_800..64_800 }?.let { TimeZone.getTimeZone(ZoneOffset.ofTotalSeconds(it)).id } ?: ZoneId.systemDefault().id
        return DateUtils.formatDateRange(context, Formatter(StringBuilder(), context.resources.configuration.locales[0]), millis, millis, flags, zone).toString()
    }

    private fun views(context: Context, icon: Int, title: Int, value: String, detail: String) =
        RemoteViews(context.packageName, R.layout.home_widget).apply {
            setImageViewResource(R.id.widget_icon, icon)
            setTextViewText(R.id.widget_title, context.getString(title))
            setTextViewText(R.id.widget_value, value)
            setTextViewText(R.id.widget_detail, detail)
            val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
}
