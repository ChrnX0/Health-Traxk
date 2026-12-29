package club.touchtech.openmemeband.health

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Instances
import android.provider.CallLog.Calls
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.PhoneLookup
import android.telephony.PhoneNumberUtils
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Call
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Meeting

/**
 * What the phone itself keeps of past days: what was in its calendar, and its calls. It is read each time anew and copied nowhere. Times are Unix seconds.
 * Call off the main thread.
 */
internal class PhonePast(private val context: Context) {
    /**
     * What had a time in the calendars of this person and began in [from, to), if they were busy with it and didn't decline. Who it was with goes by the name
     * among the contacts, as in calls and messages. Empty without permission.
     */
    fun meetings(from: Long, to: Long): List<Meeting> {
        if (to <= from || !context.granted(Manifest.permission.READ_CALENDAR)) return emptyList()
        val calendars = calendars()
        class Booked(val event: Long, val span: Span, val title: String)
        val uri = Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, from * 1000) }.also { ContentUris.appendId(it, to * 1000) }.build()
        val booked = read(
            uri, Instances.EVENT_ID, Instances.CALENDAR_ID, Instances.BEGIN, Instances.END, Instances.TITLE, Instances.ALL_DAY, Instances.VISIBLE, Instances.STATUS,
            Instances.SELF_ATTENDEE_STATUS, Instances.AVAILABILITY,
        ) {
            val span = Span(it.getLong(2) / 1000, it.getLong(3) / 1000)
            val there = it.getInt(5) != 1 && it.getInt(6) != 0 && it.getInt(7) != Instances.STATUS_CANCELED &&
                it.getInt(8) != Attendees.ATTENDEE_STATUS_DECLINED && it.getInt(9) != Instances.AVAILABILITY_FREE
            if (there && span.start in from until to && calendars[it.getLong(1)]?.own == true) Booked(it.getLong(0), span, it.getString(4).orEmpty()) else null
        }
        val guests = guests(booked.mapTo(HashSet()) { it.event }, calendars.values.flatMapTo(HashSet()) { if (it.own) listOf(it.account, it.owner) else listOf(it.account) })
        return booked.map { Meeting(it.span, it.title, guests[it.event].orEmpty()) }
    }

    /** [own] is one that the person writes in and that isn't somebody else's: what is there is what they do themselves. */
    private class Calendar(val account: String, val owner: String, val own: Boolean)

    private fun calendars(): Map<Long, Calendar> =
        read(Calendars.CONTENT_URI, Calendars._ID, Calendars.ACCOUNT_NAME, Calendars.ACCOUNT_TYPE, Calendars.OWNER_ACCOUNT, Calendars.CALENDAR_ACCESS_LEVEL) {
            val account = it.getString(1).orEmpty().lowercase()
            val owner = it.getString(3).orEmpty().lowercase()
            // Google calls a calendar by the address of whoever it belongs to, and one that several people have by an address of its own.
            val another = it.getString(2) == GOOGLE && owner != account && '@' in owner && !owner.endsWith(NOBODYS)
            it.getLong(0) to Calendar(account, owner, it.getInt(4) >= Calendars.CAL_ACCESS_CONTRIBUTOR && !another)
        }.toMap()

    /** The names of those who were invited to each of the [events] and didn't decline, without this person, who has the addresses [mine]. */
    private fun guests(events: Set<Long>, mine: Set<String>): Map<Long, List<String>> {
        class Guest(val event: Long, val address: String, val name: String)
        val guests = events.chunked(MOST_ASKED).flatMap { some ->
            read(
                Attendees.CONTENT_URI, Attendees.EVENT_ID, Attendees.ATTENDEE_EMAIL, Attendees.ATTENDEE_NAME, Attendees.ATTENDEE_STATUS, Attendees.ATTENDEE_TYPE,
                where = "${Attendees.EVENT_ID} IN (${some.joinToString(",")})",
            ) {
                val address = it.getString(1).orEmpty().trim().lowercase()
                val there = it.getInt(3) != Attendees.ATTENDEE_STATUS_DECLINED && it.getInt(4) != Attendees.TYPE_RESOURCE && address !in mine && !address.endsWith(NOBODYS)
                if (there) Guest(it.getLong(0), address, it.getString(2).orEmpty().trim()) else null
            }
        }
        if (guests.isEmpty()) return emptyMap()
        val names = if (!context.granted(Manifest.permission.READ_CONTACTS)) emptyMap() else
            // Its own DISPLAY_NAME is one that the address may have, and not that of the contact.
            read(Email.CONTENT_URI, Email.ADDRESS, Email.DISPLAY_NAME_PRIMARY) { row -> row.getString(1)?.let { row.getString(0).orEmpty().trim().lowercase() to it } }.toMap()
        return guests.groupBy({ it.event }) { names[it.address] ?: it.name.ifEmpty { it.address } }.mapValues { (_, all) -> all.filter { it.isNotEmpty() }.distinct() }
    }

    /**
     * The calls that somebody answered and that began in [from, to). From Android 17 on also those of other apps, where these tell the phone of them. Empty
     * without permission.
     */
    fun calls(from: Long, to: Long): List<Call> {
        if (to <= from || !context.granted(Manifest.permission.READ_CALL_LOG)) return emptyList()
        val uri = if (Build.VERSION.SDK_INT >= 37) Calls.CONTENT_URI_WITH_VOIP_CALLS else Calls.CONTENT_URI
        val names = HashMap<String, String?>()
        return read(
            uri, Calls.DATE, Calls.DURATION, Calls.TYPE, Calls.NUMBER, Calls.NUMBER_PRESENTATION, Calls.CACHED_NAME, Calls.COUNTRY_ISO,
            where = "${Calls.DATE} >= ${from * 1000} AND ${Calls.DATE} < ${to * 1000} AND ${Calls.DURATION} > 0",
        ) {
            val type = it.getInt(2)
            if (type != Calls.INCOMING_TYPE && type != Calls.OUTGOING_TYPE) return@read null
            val start = it.getLong(0) / 1000
            // In other apps it may be anything that they know the person by.
            val number = it.getString(3)?.takeIf { one -> it.getInt(4) == Calls.PRESENTATION_ALLOWED && one.any(Char::isDigit) && one.none(Char::isLetter) }
            if (number != null && number !in names) names[number] = nameOf(number)
            // The name that the phone wrote down back then may have changed since.
            val who = names[number] ?: it.getString(5)?.trim()?.ifEmpty { null } ?: number?.let { one -> legible(one, it.getString(6)) }
            Call(Span(start, start + it.getLong(1)), who)
        }
    }

    private fun nameOf(number: String): String? {
        if (!context.granted(Manifest.permission.READ_CONTACTS)) return null
        return read(Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)), PhoneLookup.DISPLAY_NAME) { it.getString(0) }.firstOrNull()
    }

    /** The same in whichever way it was dialled. */
    private fun legible(number: String, country: String?): String {
        val land = country?.uppercase() ?: return number
        return PhoneNumberUtils.formatNumber(PhoneNumberUtils.formatNumberToE164(number, land) ?: number, land) ?: number
    }

    private fun <T : Any> read(uri: Uri, vararg columns: String, where: String? = null, row: (Cursor) -> T?): List<T> =
        context.contentResolver.query(uri, columns, where, null, null)?.use { c -> buildList { while (c.moveToNext()) row(c)?.let(::add) } }.orEmpty()

    private companion object {
        const val GOOGLE = "com.google"

        /** The end of the addresses that Google gives to calendars and rooms. */
        const val NOBODYS = "calendar.google.com"

        /** How many events are asked for at once. */
        const val MOST_ASKED = 200

        fun Context.granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }
}
