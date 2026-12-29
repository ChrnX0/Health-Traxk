package club.touchtech.openmemeband.data

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Build
import android.provider.CalendarContract
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Instances
import android.provider.CalendarContract.Reminders
import android.provider.CallLog
import android.provider.CallLog.Calls
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.PhoneLookup
import java.util.concurrent.CopyOnWriteArrayList
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** Something of the phone that other apps read. Whoever watches it hears of each [changed]. */
abstract class PhoneOwn(private val watched: Uri) : ContentProvider() {
    /** The rows that [uri] asks for. Each says what it has in a column. */
    protected abstract fun rows(uri: Uri): List<(column: String) -> Any?>

    /** All that was asked for, in order. */
    val asked = CopyOnWriteArrayList<Uri>()

    private val resolver get() = checkNotNull(context).contentResolver

    fun changed() = resolver.notifyChange(watched, null)

    /** The app that watched it is gone. */
    fun forgetWatchers() = shadowOf(resolver).getContentObservers(watched).toList().forEach(resolver::unregisterContentObserver)

    override fun onCreate() = true

    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, order: String?): Cursor {
        asked += uri
        return MatrixCursor(checkNotNull(columns)).apply { rows(uri).that(where, args).forEach { row -> addRow(columns.map(row)) } }
    }

    /** Those that fit the condition, by the same database that Android asks. */
    private fun List<(String) -> Any?>.that(where: String?, args: Array<String>?): List<(String) -> Any?> {
        if (where == null) return this
        val named = Regex("[A-Za-z_]+").findAll(where).map { it.value }.filter { it !in setOf("AND", "OR", "NOT", "IN", "IS", "NULL") }.distinct().toList()
        return SQLiteDatabase.create(null).use { db ->
            db.execSQL("CREATE TABLE rows (nth INTEGER, ${named.joinToString()})")
            forEachIndexed { nth, row -> db.execSQL("INSERT INTO rows VALUES (?${", ?".repeat(named.size)})", (listOf(nth) + named.map(row)).toTypedArray()) }
            db.rawQuery("SELECT nth FROM rows WHERE $where ORDER BY nth", args).use { c -> buildList { while (c.moveToNext()) add(this@that[c.getInt(0)]) } }
        }
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
}

/** The phone's calendars. Times are Unix seconds. */
class PhoneCalendar : PhoneOwn(CalendarContract.Events.CONTENT_URI) {
    data class Event(
        val title: String, val start: Long, val end: Long = start + 3_600, val allDay: Boolean = false, val remindBefore: Int? = null, val place: String = "",
        /** Which of the [calendars] it is in. */
        val calendar: Int = 0,
        val guests: List<Guest> = emptyList(),
        /** What the owner of the phone said to the invitation. */
        val answer: Int = Attendees.ATTENDEE_STATUS_ACCEPTED,
        val free: Boolean = false, val cancelled: Boolean = false, val hidden: Boolean = false,
    )

    data class Guest(val address: String?, val name: String? = null, val answer: Int = Attendees.ATTENDEE_STATUS_ACCEPTED, val type: Int = Attendees.TYPE_REQUIRED)

    /** Whose it is, in which account of the phone, and what the owner of the phone may do there. */
    data class Calendar(val account: String, val owner: String = account, val type: String = "com.google", val access: Int = Calendars.CAL_ACCESS_OWNER)

    val events = CopyOnWriteArrayList<Event>()
    val calendars = CopyOnWriteArrayList(listOf(Calendar(ME)))

    override fun rows(uri: Uri): List<(String) -> Any?> = when (uri.pathSegments.first()) {
        "instances" -> {
            val (from, to) = uri.pathSegments.takeLast(2).map { it.toLong() / 1000 }
            events.withIndex().filter { it.value.end >= from && it.value.start <= to }.sortedBy { it.value.start }.map { (id, e) ->
                { column: String ->
                    when (column) {
                        Instances.EVENT_ID -> id.toLong()
                        Instances.CALENDAR_ID -> e.calendar.toLong()
                        Instances.TITLE -> e.title
                        Instances.EVENT_LOCATION -> e.place
                        Instances.BEGIN -> e.start * 1000
                        Instances.END -> e.end * 1000
                        Instances.ALL_DAY -> if (e.allDay) 1 else 0
                        Instances.VISIBLE -> if (e.hidden) 0 else 1
                        Instances.STATUS -> if (e.cancelled) Instances.STATUS_CANCELED else Instances.STATUS_CONFIRMED
                        Instances.SELF_ATTENDEE_STATUS -> e.answer
                        Instances.AVAILABILITY -> if (e.free) Instances.AVAILABILITY_FREE else Instances.AVAILABILITY_BUSY
                        else -> null
                    }
                }
            }
        }
        "reminders" -> events.withIndex().mapNotNull { (id, e) -> e.remindBefore?.let { id.toLong() to it } }.map { (id, minutes) ->
            { column: String ->
                when (column) {
                    Reminders.EVENT_ID -> id
                    Reminders.MINUTES -> minutes
                    else -> Reminders.METHOD_ALERT
                }
            }
        }
        "calendars" -> calendars.withIndex().map { (id, one) ->
            { column: String ->
                when (column) {
                    Calendars._ID -> id.toLong()
                    Calendars.ACCOUNT_NAME -> one.account
                    Calendars.ACCOUNT_TYPE -> one.type
                    Calendars.OWNER_ACCOUNT -> one.owner
                    Calendars.CALENDAR_ACCESS_LEVEL -> one.access
                    else -> null
                }
            }
        }
        "attendees" -> events.withIndex().flatMap { (id, e) -> e.guests.map { id.toLong() to it } }.map { (id, guest) ->
            { column: String ->
                when (column) {
                    Attendees.EVENT_ID -> id
                    Attendees.ATTENDEE_EMAIL -> guest.address
                    Attendees.ATTENDEE_NAME -> guest.name
                    Attendees.ATTENDEE_STATUS -> guest.answer
                    Attendees.ATTENDEE_TYPE -> guest.type
                    else -> null
                }
            }
        }
        else -> error("nobody was expected to ask for $uri")
    }

    companion object {
        const val ME = "me@example.com"

        fun setUp(): PhoneCalendar = Robolectric.setupContentProvider(PhoneCalendar::class.java, CalendarContract.AUTHORITY)
    }
}

/** The phone's contacts, all of them starred. */
class PhoneContacts : PhoneOwn(ContactsContract.Contacts.CONTENT_URI) {
    /** Name and number. */
    val starred = CopyOnWriteArrayList<Pair<String, String>>()

    /** Name and e-mail. */
    val addresses = CopyOnWriteArrayList<Pair<String, String>>()

    override fun rows(uri: Uri): List<(String) -> Any?> = when {
        uri == Phone.CONTENT_URI -> starred.sortedBy { it.first }
        uri == Email.CONTENT_URI -> addresses
        uri.toString().startsWith(PhoneLookup.CONTENT_FILTER_URI.toString()) -> starred.filter { it.second == uri.lastPathSegment }
        else -> emptyList()
    }.map { (name, reachedBy) ->
        { column: String ->
            when (column) {
                Phone.CONTACT_ID -> name.hashCode().toLong()
                Phone.DISPLAY_NAME -> name
                // The same column has the number of a phone and the address of an e-mail.
                Phone.NUMBER, Email.ADDRESS -> reachedBy
                Phone.STARRED -> 1
                else -> null
            }
        }
    }

    companion object {
        fun setUp(): PhoneContacts = Robolectric.setupContentProvider(PhoneContacts::class.java, ContactsContract.AUTHORITY)
    }
}

/** The phone's own list of calls, from Android 17 on also with those that other apps told it of. Times are Unix seconds. */
class PhoneCallLog : PhoneOwn(CallLog.CONTENT_URI) {
    data class Call(
        val start: Long, val seconds: Long, val number: String?, val type: Int = Calls.INCOMING_TYPE,
        /** What the app of the phone called them when it rang. */
        val name: String? = null,
        val shown: Int = Calls.PRESENTATION_ALLOWED, val country: String? = "BR",
        val ofAnApp: Boolean = false,
    )

    val calls = CopyOnWriteArrayList<Call>()

    override fun rows(uri: Uri): List<(String) -> Any?> {
        val apps = Build.VERSION.SDK_INT >= 37 && uri == Calls.CONTENT_URI_WITH_VOIP_CALLS
        check(apps || uri == Calls.CONTENT_URI) { "nobody was expected to ask for $uri" }
        return calls.filter { apps || !it.ofAnApp }.sortedByDescending { it.start }.map { one ->
            { column: String ->
                when (column) {
                    Calls.DATE -> one.start * 1000
                    Calls.DURATION -> one.seconds
                    Calls.TYPE -> one.type
                    Calls.NUMBER -> one.number
                    Calls.NUMBER_PRESENTATION -> one.shown
                    Calls.CACHED_NAME -> one.name
                    Calls.COUNTRY_ISO -> one.country
                    else -> null
                }
            }
        }
    }

    companion object {
        fun setUp(): PhoneCallLog = Robolectric.setupContentProvider(PhoneCallLog::class.java, CallLog.AUTHORITY)
    }
}
