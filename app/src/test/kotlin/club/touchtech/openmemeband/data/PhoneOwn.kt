package club.touchtech.openmemeband.data

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract
import android.provider.CalendarContract.Instances
import android.provider.CalendarContract.Reminders
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.PhoneLookup
import java.util.concurrent.CopyOnWriteArrayList
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** Something of the phone that other apps read. Whoever watches it hears of each [changed]. */
abstract class PhoneOwn(private val watched: Uri) : ContentProvider() {
    /** The rows that [uri] asks for. Each says what it has in a column. */
    protected abstract fun rows(uri: Uri): List<(column: String) -> Any?>

    private val resolver get() = checkNotNull(context).contentResolver

    fun changed() = resolver.notifyChange(watched, null)

    /** The app that watched it is gone. */
    fun forgetWatchers() = shadowOf(resolver).getContentObservers(watched).toList().forEach(resolver::unregisterContentObserver)

    override fun onCreate() = true

    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, order: String?): Cursor {
        val asked = checkNotNull(columns)
        return MatrixCursor(asked).apply { rows(uri).forEach { row -> addRow(asked.map(row)) } }
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
}

/** The phone's calendar. Times are Unix seconds. */
class PhoneCalendar : PhoneOwn(CalendarContract.Events.CONTENT_URI) {
    data class Event(val title: String, val start: Long, val end: Long = start + 3_600, val allDay: Boolean = false, val remindBefore: Int? = null, val place: String = "")

    val events = CopyOnWriteArrayList<Event>()

    override fun rows(uri: Uri): List<(String) -> Any?> = when (uri.pathSegments.first()) {
        "instances" -> {
            val (from, to) = uri.pathSegments.takeLast(2).map { it.toLong() / 1000 }
            events.withIndex().filter { it.value.end >= from && it.value.start <= to }.sortedBy { it.value.start }.map { (id, e) ->
                { column: String ->
                    when (column) {
                        Instances.EVENT_ID -> id.toLong()
                        Instances.TITLE -> e.title
                        Instances.EVENT_LOCATION -> e.place
                        Instances.BEGIN -> e.start * 1000
                        Instances.END -> e.end * 1000
                        Instances.ALL_DAY -> if (e.allDay) 1 else 0
                        Instances.VISIBLE -> 1
                        Instances.STATUS -> Instances.STATUS_CONFIRMED
                        Instances.SELF_ATTENDEE_STATUS -> CalendarContract.Attendees.ATTENDEE_STATUS_ACCEPTED
                        Instances.AVAILABILITY -> Instances.AVAILABILITY_BUSY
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
        else -> error("nobody was expected to ask for $uri")
    }

    companion object {
        fun setUp(): PhoneCalendar = Robolectric.setupContentProvider(PhoneCalendar::class.java, CalendarContract.AUTHORITY)
    }
}

/** The phone's contacts, all of them starred. */
class PhoneContacts : PhoneOwn(ContactsContract.Contacts.CONTENT_URI) {
    /** Name and number. */
    val starred = CopyOnWriteArrayList<Pair<String, String>>()

    override fun rows(uri: Uri): List<(String) -> Any?> = when {
        uri == Phone.CONTENT_URI -> starred.sortedBy { it.first }
        uri.toString().startsWith(PhoneLookup.CONTENT_FILTER_URI.toString()) -> starred.filter { it.second == uri.lastPathSegment }
        else -> emptyList()
    }.map { (name, number) ->
        { column: String ->
            when (column) {
                Phone.CONTACT_ID -> name.hashCode().toLong()
                Phone.DISPLAY_NAME -> name
                Phone.NUMBER -> number
                else -> null
            }
        }
    }

    companion object {
        fun setUp(): PhoneContacts = Robolectric.setupContentProvider(PhoneContacts::class.java, ContactsContract.AUTHORITY)
    }
}
