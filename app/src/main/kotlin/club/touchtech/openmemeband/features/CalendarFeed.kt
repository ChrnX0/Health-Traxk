package club.touchtech.openmemeband.features

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.data.delayWithSleep
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.CalendarEntry
import club.touchtech.openmemeband.protocol.features.CalendarSync
import club.touchtech.openmemeband.protocol.rules.AutomationEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Puts the phone's upcoming calendar events on the band (12/1). The whole list is sent each time:
 * after login, when a calendar changes, and every hour so past events drop off. Only counts are
 * logged, never titles.
 */
class CalendarFeed(
    private val context: Context,
    private val connection: BandLink,
    private val scope: CoroutineScope,
    private val state: () -> FeatureState,
    /** The phone's calendar changed. */
    private val onChanged: () -> Unit = {},
) {
    private var lastSent: List<CalendarEntry>? = null

    private val shown = ShownOnBands(context, "calendar_feed")
    private var pending: Job? = null
    private var sends = 0
    private var lastCount = 0

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = schedule()
    }

    /** Whether the app could read the calendar when it last looked. */
    private var allowed = false

    fun start() {
        allowed = canRead()
        if (allowed) registerObserver()
        scope.launch {
            while (true) {
                delayWithSleep(HOURLY_MS)
                if (connection.isReady) sync()
            }
        }
    }

    private var observing = false

    private fun registerObserver() {
        if (observing) return
        runCatching {
            context.contentResolver.registerContentObserver(CalendarContract.Events.CONTENT_URI, true, observer)
            observing = true
        }
    }

    fun canRead() = context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun onReady() {
        lastSent = null
        sync()
    }

    fun onDisconnected() {
        lastSent = null
    }

    /** Settings changed or permission granted: resend now. */
    fun refresh() {
        lastSent = null
        if (connection.isReady) sync()
    }

    /** Android doesn't say when it lets the app read the calendar, so the app looks each time it is opened. */
    fun onAppOpened() {
        if (canRead() == allowed) return
        allowed = !allowed
        refresh()
    }

    /** All-day events begin at midnight where the phone is, and that may be elsewhere now. */
    fun onClockChanged() {
        if (connection.isReady) sync()
    }

    /** Calendar edits come in bursts; wait for them to settle. */
    private fun schedule() {
        pending?.cancel()
        pending = scope.launch {
            delay(SETTLE_MS)
            onChanged()
            if (connection.isReady) sync()
        }
    }

    private fun sync() {
        // Events the app can't read any more would stay on the wrist as they were, with the switch shown as off.
        if (!state().calendarOn || !canRead()) return clear()
        registerObserver()
        val events = runCatching { upcoming() }.getOrElse {
            LogBook.w("Calendar read failed", it)
            return
        }
        if (events == lastSent) return
        if (connection.send(CalendarSync.set(events), "calendar (${events.size} events)")) {
            lastSent = events
            lastCount = events.size
            shown.shownOn(connection.readyAddress)
            sends++
        }
    }

    /** Only what we put there ourselves. */
    private fun clear() {
        lastSent = null
        shown.takeBack(connection, CalendarSync.disable(), "calendar off")
    }

    /**
     * What a rule about meetings goes by: today's and tomorrow's timed events that the user is busy in and
     * hasn't declined. Longer than a working day is a trip or a shift, not a meeting. Null without permission.
     */
    fun meetings(): List<AutomationEngine.Meeting>? {
        if (!canRead()) return null
        registerObserver()
        val now = System.currentTimeMillis()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            android.content.ContentUris.appendId(it, now - LONGEST_MEETING_MS)
            android.content.ContentUris.appendId(it, now + 2 * 86_400_000L)
        }.build()
        val cols = arrayOf(
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.VISIBLE,
            CalendarContract.Instances.STATUS,
            CalendarContract.Instances.SELF_ATTENDEE_STATUS,
            CalendarContract.Instances.AVAILABILITY,
        )
        val out = ArrayList<AutomationEngine.Meeting>()
        context.contentResolver.query(uri, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val begin = c.getLong(0)
                val end = c.getLong(1)
                if (c.getInt(2) == 1 || c.getInt(3) == 0 || end <= begin || end - begin > LONGEST_MEETING_MS) continue
                if (c.getInt(4) == CalendarContract.Instances.STATUS_CANCELED) continue
                if (c.getInt(5) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                if (c.getInt(6) == CalendarContract.Instances.AVAILABILITY_FREE) continue
                out += AutomationEngine.Meeting(begin / 1000, end / 1000)
            }
        }
        return out
    }

    /** A timed event with the name the user gave it. Stays in memory: never logged, stored or sent. */
    data class TimedEvent(val start: Long, val end: Long, val title: String)

    /** Timed events starting between [from] and [to], for Today. Empty without permission. */
    fun timed(from: Long, to: Long): List<TimedEvent> {
        if (!canRead() || to <= from) return emptyList()
        registerObserver()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            android.content.ContentUris.appendId(it, from * 1000)
            android.content.ContentUris.appendId(it, to * 1000)
        }.build()
        val cols = arrayOf(
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.VISIBLE,
            CalendarContract.Instances.STATUS,
            CalendarContract.Instances.SELF_ATTENDEE_STATUS,
        )
        val out = ArrayList<TimedEvent>()
        context.contentResolver.query(uri, cols, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext()) {
                val begin = c.getLong(0) / 1000
                if (begin !in from until to || c.getInt(3) == 1 || c.getInt(4) == 0) continue
                if (c.getInt(5) == CalendarContract.Instances.STATUS_CANCELED) continue
                if (c.getInt(6) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                out += TimedEvent(begin, c.getLong(1) / 1000, c.getString(2).orEmpty().trim())
            }
        }
        return out.distinct()
    }

    /**
     * What goes on the band, with each event's id: visible calendars' instances from now to [DAYS_AHEAD] days
     * on, recurring ones expanded, without the cancelled ones and those the user declined.
     */
    private fun instances(): List<Pair<Long, CalendarEntry>> {
        val now = System.currentTimeMillis()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            android.content.ContentUris.appendId(it, now - 6 * 3600_000L)
            android.content.ContentUris.appendId(it, now + DAYS_AHEAD * 86_400_000L)
        }.build()
        val cols = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.VISIBLE,
            CalendarContract.Instances.STATUS,
            CalendarContract.Instances.SELF_ATTENDEE_STATUS,
        )
        val out = ArrayList<Pair<Long, CalendarEntry>>()
        val wrist = context.wristText
        val names = state().emojiNames
        context.contentResolver.query(uri, cols, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext()) {
                if (c.getInt(6) == 0) continue
                if (c.getInt(7) == CalendarContract.Instances.STATUS_CANCELED) continue
                if (c.getInt(8) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                val allDay = c.getInt(5) == 1
                val begin = c.getLong(3)
                val end = c.getLong(4)
                // All-day events are stored at UTC midnight; move them to local midnight.
                val (start, stop) = if (allDay) localMidnight(begin) to localMidnight(end) else begin / 1000 to end / 1000
                if (stop * 1000 < now) continue
                out += c.getLong(0) to CalendarEntry(
                    title = wrist.note(c.getString(1).orEmpty(), names).ifBlank { context.getString(R.string.calendar_no_title) },
                    start = start,
                    end = stop,
                    allDay = allDay,
                    notifyMinutesBefore = 0,
                    location = wrist.note(c.getString(2).orEmpty(), names),
                )
            }
        }
        return out.take(CalendarSync.MAX_EVENTS)
    }

    private fun upcoming(): List<CalendarEntry> {
        val events = instances()
        val reminders = reminderMinutes(events.map { it.first }.distinct())
        return events.map { (id, e) -> e.copy(notifyMinutesBefore = reminders[id] ?: 0) }
    }

    /** How many events the band gets, for Alerts. 0 without permission. */
    fun count(): Int = if (canRead()) runCatching { instances().size }.getOrDefault(0) else 0

    private fun localMidnight(utcMillis: Long): Long {
        val date = java.time.Instant.ofEpochMilli(utcMillis).atZone(java.time.ZoneOffset.UTC).toLocalDate()
        return date.atStartOfDay(java.time.ZoneId.systemDefault()).toEpochSecond()
    }

    /** The earliest alert reminder per event, in minutes before the start. */
    private fun reminderMinutes(ids: List<Long>): Map<Long, Int> {
        if (ids.isEmpty()) return emptyMap()
        val out = HashMap<Long, Int>()
        ids.chunked(200).forEach { chunk ->
            context.contentResolver.query(
                CalendarContract.Reminders.CONTENT_URI,
                arrayOf(CalendarContract.Reminders.EVENT_ID, CalendarContract.Reminders.MINUTES, CalendarContract.Reminders.METHOD),
                "${CalendarContract.Reminders.EVENT_ID} IN (${chunk.joinToString(",")})",
                null,
                null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val method = c.getInt(2)
                    if (method != CalendarContract.Reminders.METHOD_ALERT && method != CalendarContract.Reminders.METHOD_DEFAULT) continue
                    val minutes = c.getInt(1).takeIf { it >= 0 } ?: continue
                    out.merge(c.getLong(0), minutes, ::maxOf)
                }
            }
        }
        return out
    }

    fun report(): List<String> = listOf(
        "Calendar on: ${state().calendarOn}; permission: ${canRead()}; sends since start: $sends, last count: $lastCount",
    )

    private companion object {
        const val DAYS_AHEAD = 14L
        const val LONGEST_MEETING_MS = 8 * 3_600_000L
        const val SETTLE_MS = 5_000L
        const val HOURLY_MS = 60 * 60_000L
    }
}
