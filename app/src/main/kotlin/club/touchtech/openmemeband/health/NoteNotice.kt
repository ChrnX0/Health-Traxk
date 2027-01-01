package club.touchtech.openmemeband.health

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.data.plan
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.protocol.overview.DayNotes
import club.touchtech.openmemeband.protocol.overview.Reason
import club.touchtech.openmemeband.says
import club.touchtech.openmemeband.ui.overview.HealthFacts
import club.touchtech.openmemeband.ui.overview.nameIn
import club.touchtech.openmemeband.ui.overview.noteAction
import club.touchtech.openmemeband.ui.overview.title
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Tells one of the day's notes without the app being opened, at an hour when something can still be done about it: what is about sleep in the
 * evening, before the night; the rest in the morning. A day with nothing new to say is silent, and so is a thing already seen or said in the week.
 * Off until the user turns it on. It chooses by the same rules as the page, on the phone, and sends nothing.
 */
internal object NoteNotice {
    /** One notice each: the evening's doesn't take the place of a morning's not yet read. */
    enum class Slot(val time: LocalTime, val work: String, val notice: Int) {
        MORNING(LocalTime.of(9, 30), "note_notice_morning", 41096),
        EVENING(LocalTime.of(20, 0), "note_notice_evening", 41097),
    }

    private const val PREFS = "note_notice"
    private const val KEY_ENABLED = "enabled"
    private const val CHANNEL_ID = "day_notes"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, on).apply()
        schedule(context)
    }

    /** At each start, and after a change of the clock: the hours are those of where the phone is. */
    fun schedule(context: Context, change: DailyWork.Change = DailyWork.Change.KEEP) {
        if (!enabled(context)) {
            Slot.entries.forEach { slot -> context.plan(slot.work) { cancelUniqueWork(it) } }
            return
        }
        Slot.entries.forEach { plan(context, it, change) }
    }

    private fun plan(context: Context, slot: Slot, change: DailyWork.Change) {
        val worker = if (slot == Slot.MORNING) MorningNoteWorker::class.java else EveningNoteWorker::class.java
        DailyWork.schedule(context, slot.work, worker, slot.time, change)
    }

    /** One at a time: a phone that slept through the morning may run both at once, and each would tell without knowing of the other. */
    private val turn = Mutex()

    /** What is about the night is told when the night is still ahead. */
    fun slot(note: DayNotes.Note): Slot = if (noteAction(note)?.label == R.string.notes_do_bedtime) Slot.EVENING else Slot.MORNING

    /** Tells the first note of [slot] that the user hasn't seen today, if there is one. Call off the main thread. */
    suspend fun check(context: Context, slot: Slot): Unit = turn.withLock {
        if (!enabled(context) || !allowed(context)) return
        val hub = (context.applicationContext as Application).features
        val state = hub.store.current()
        val zone = ZoneId.systemDefault()
        val overview = HealthFacts.read(context, hub.health.store, state.weights.now, state.profile?.maxHeartRate, LocalDate.now(zone), zone)
            .overview(System.currentTimeMillis() / 1000)
        val said = DayNoteStore.all(context)
        val seen = said.filter { it.day == overview.today }.mapTo(HashSet()) { it.id }
        val note = DayNotes.pick(overview, said).told.firstOrNull { it.id !in seen && slot(it) == slot } ?: return
        post(context, slot.notice, note)
        // Said, as on the page: it takes one of the day's places and stays quiet for the week.
        DayNoteStore.said(context, overview.today, listOf(note))
    }

    /** Whether Android shows it: the permission, the app's notices and this channel of them. */
    fun allowed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        ensureChannel(context)
        val manager = NotificationManagerCompat.from(context)
        return manager.areNotificationsEnabled() && manager.getNotificationChannelCompat(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun post(context: Context, id: Int, note: DayNotes.Note) {
        val area = context.getString(note.area.title)
        val reason = note.reason
        val body = if (reason is Reason.Changed) {
            context.getString(
                if (reason.change.by.value > 0) R.string.notes_notice_up else R.string.notes_notice_down,
                reason.change.kind.nameIn(context.resources),
            )
        } else {
            context.getString(R.string.notes_notice_short)
        }
        // The lock screen says only that there is a note: what it is about is health.
        val hidden = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(context.getString(R.string.notes_notice_hidden))
            .build()
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(context.getString(R.string.notes_notice_title, area))
            .says(body)
            .setContentIntent(RouteRequest.onTap(context, id, RouteRequest.DAY_NOTES))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(hidden)
            .setAutoCancel(true)
            // The page is of the day: tomorrow the tap would open on other notes.
            .setTimeoutAfter(ZonedDateTime.now().let { Duration.between(it, it.toLocalDate().plusDays(1).atStartOfDay(it.zone)).toMillis() })
            .build()
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (_: SecurityException) {
            // The permission was taken back since [allowed].
        }
    }

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.notes_notice_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
    }

    suspend fun run(context: Context, slot: Slot) = withContext(Dispatchers.IO) {
        runCatching { check(context, slot) }.onFailure { LogBook.w("Day note not told", it) }
        // A late run would push every next one: the hour is said again after each.
        if (enabled(context)) plan(context, slot, DailyWork.Change.MOVE)
    }
}

class MorningNoteWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        NoteNotice.run(applicationContext, NoteNotice.Slot.MORNING)
        return Result.success()
    }
}

class EveningNoteWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        NoteNotice.run(applicationContext, NoteNotice.Slot.EVENING)
        return Result.success()
    }
}
