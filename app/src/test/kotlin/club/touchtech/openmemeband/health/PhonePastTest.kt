package club.touchtech.openmemeband.health

import android.Manifest.permission.READ_CALENDAR
import android.Manifest.permission.READ_CALL_LOG
import android.Manifest.permission.READ_CONTACTS
import android.app.Application
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CallLog.Calls
import android.provider.ContactsContract
import club.touchtech.openmemeband.data.PhoneCalendar
import club.touchtech.openmemeband.data.PhoneCalendar.Calendar
import club.touchtech.openmemeband.data.PhoneCalendar.Event
import club.touchtech.openmemeband.data.PhoneCalendar.Guest
import club.touchtech.openmemeband.data.PhoneCallLog
import club.touchtech.openmemeband.data.PhoneCallLog.Call
import club.touchtech.openmemeband.data.PhoneContacts
import club.touchtech.openmemeband.protocol.data.Span
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What the phone's own calendar and list of calls tell of the past. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class PhonePastTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private lateinit var calendar: PhoneCalendar
    private lateinit var contacts: PhoneContacts
    private lateinit var log: PhoneCallLog

    @Before
    fun setUp() {
        calendar = PhoneCalendar.setUp()
        contacts = PhoneContacts.setUp()
        log = PhoneCallLog.setUp()
        shadowOf(app).grantPermissions(READ_CALENDAR, READ_CALL_LOG, READ_CONTACTS)
    }

    private fun meetings(from: Long = DAY, to: Long = 2 * DAY) = PhonePast(app).meetings(from, to)

    private fun titles() = meetings().map { it.title }

    /** How whoever was in [event] is called. */
    private fun people(event: Event): List<String> {
        calendar.events.setAll(listOf(event))
        return meetings().single().people
    }

    private fun <T> MutableList<T>.setAll(all: List<T>) {
        clear()
        addAll(all)
    }

    private fun calls(from: Long = DAY, to: Long = 2 * DAY) = PhonePast(app).calls(from, to)

    private fun whoOf(call: Call): String? {
        log.calls.setAll(listOf(call))
        return calls().single().who
    }

    // ------------------------------------------------------------------ The calendar

    @Test
    fun `only what the person was busy with, and at an hour`() {
        val at = DAY + 9 * HOUR
        calendar.events += listOf(
            Event("Reunião", at, at + 1_800),
            Event("Aniversário da Ana", DAY, 2 * DAY, allDay = true),
            Event("Recusada", at, answer = Attendees.ATTENDEE_STATUS_DECLINED),
            Event("Sem resposta", at, answer = Attendees.ATTENDEE_STATUS_INVITED),
            Event("Cancelada", at, cancelled = true),
            Event("De um calendário escondido", at, hidden = true),
            Event("Só para lembrar", at, free = true),
        )
        assertEquals(listOf("Reunião", "Sem resposta"), titles())
        assertEquals(Span(at, at + 1_800), meetings().first().span)
    }

    @Test
    fun `what begins from the first second asked for until right before the last`() {
        calendar.events += listOf(DAY - 1, DAY, 2 * DAY - 1, 2 * DAY).map { Event("$it", it) }
        assertEquals(listOf("$DAY", "${2 * DAY - 1}"), titles())
        calendar.asked.clear()
        assertEquals(emptyList<Any>(), meetings(DAY, DAY))
        assertEquals("nothing begins in no time", emptyList<Any>(), calendar.asked)
    }

    @Test
    fun `the calendars of others aren't the person's days`() {
        calendar.calendars.setAll(
            listOf(
                Calendar("Me@example.com", "me@example.com"),
                // Google calls one that several people share, or a second one of the same person, by an address of its own.
                Calendar("me@example.com", "c_1f@group.calendar.google.com", access = Calendars.CAL_ACCESS_EDITOR),
                Calendar("me@example.com", "boss@example.com", access = Calendars.CAL_ACCESS_EDITOR),
                Calendar("me@example.com", "en.brazilian#holiday@group.v.calendar.google.com", access = Calendars.CAL_ACCESS_READ),
                // Whose an account of Exchange or of the phone itself is, Android tells in other ways.
                Calendar("Work", "me@work.example", type = "com.android.exchange"),
                Calendar("My calendar", "My calendar", type = "LOCAL"),
                Calendar("me@example.com", ""),
            ),
        )
        calendar.events += calendar.calendars.indices.map { Event("$it", DAY + HOUR, calendar = it) } + Event("of a calendar that is gone", DAY + HOUR, calendar = 99)
        assertEquals(listOf("0", "1", "4", "5", "6"), titles())
    }

    @Test
    fun `who it was with goes by the name among the contacts`() {
        contacts.addresses += "Ana Lima" to "Ana.Lima@Example.com "
        calendar.calendars += listOf(Calendar("Work", "me@work.example", type = "com.android.exchange"), Calendar(PhoneCalendar.ME, "boss@example.com", access = Calendars.CAL_ACCESS_EDITOR))
        val meeting = Event(
            "Reunião", DAY + HOUR,
            guests = listOf(
                Guest("ana.lima@example.com", "Ana L."), Guest("bia@example.com", " Bia "), Guest("caio@example.com"), Guest(null, "Davi"), Guest(null, " "),
                Guest(PhoneCalendar.ME, "Me"), Guest("ME@work.example", "Me at work"), Guest("boss@example.com", "Gil"),
                Guest("eva@example.com", "Eva", answer = Attendees.ATTENDEE_STATUS_DECLINED), Guest("fabio@example.com", "Fábio", answer = Attendees.ATTENDEE_STATUS_INVITED),
                Guest("room@example.com", "Sala 3", type = Attendees.TYPE_RESOURCE), Guest("r1@resource.calendar.google.com", "Sala 4"),
                // Invited by both addresses.
                Guest("ANA.LIMA@example.com"),
            ),
        )
        assertEquals(listOf("Ana Lima", "Bia", "caio@example.com", "Davi", "Gil", "Fábio"), people(meeting))
        shadowOf(app).denyPermissions(READ_CONTACTS)
        assertEquals("as the calendar calls them", listOf("Ana L.", "Bia", "caio@example.com", "Davi", "Gil", "Fábio", "ana.lima@example.com"), people(meeting))
    }

    /** SQLite takes a statement of a million letters at most, and a year has some thousand events. */
    @Test
    fun `a year of events has its guests, asked for some at a time`() {
        calendar.events += List(450) { Event("Reunião $it", DAY + it * 60L, guests = listOf(Guest("p$it@example.com"))) }
        assertEquals(List(450) { listOf("p$it@example.com") }, meetings().map { it.people })
        assertEquals(3, calendar.asked.count { it.pathSegments.first() == "attendees" })
        calendar.asked.clear()
        assertEquals(emptyList<Any>(), meetings(5 * DAY, 6 * DAY))
        assertEquals("nobody was invited to nothing", 0, calendar.asked.count { it.pathSegments.first() == "attendees" })
    }

    @Test
    fun `without the permission the calendar isn't asked for`() {
        calendar.events += Event("Reunião", DAY + HOUR)
        shadowOf(app).denyPermissions(READ_CALENDAR)
        assertEquals(emptyList<Any>(), meetings())
        assertEquals(emptyList<Any>(), calendar.asked)
    }

    // ------------------------------------------------------------------ The calls

    @Test
    fun `only the calls that somebody answered`() {
        log.calls += listOf(
            Call(DAY + HOUR, 60, "1", Calls.INCOMING_TYPE), Call(DAY + 2 * HOUR, 90, "2", Calls.OUTGOING_TYPE), Call(DAY + 3 * HOUR, 0, "3", Calls.OUTGOING_TYPE),
            Call(DAY + 4 * HOUR, 60, "4", Calls.MISSED_TYPE), Call(DAY + 5 * HOUR, 60, "5", Calls.VOICEMAIL_TYPE), Call(DAY + 6 * HOUR, 60, "6", Calls.ANSWERED_EXTERNALLY_TYPE),
            Call(DAY - 1, 60, "7"), Call(DAY, 60, "8"), Call(2 * DAY - 1, 60, "9"), Call(2 * DAY, 60, "10"),
        )
        assertEquals(setOf("8", "1", "2", "9"), calls().map { it.who }.toSet())
        assertEquals(Span(DAY + 2 * HOUR, DAY + 2 * HOUR + 90), calls().single { it.who == "2" }.span)
        assertEquals(emptyList<Any>(), calls(DAY, DAY))
    }

    @Test
    fun `whoever is among the contacts goes by that name, also for calls of before`() {
        contacts.starred += "Ana Lima" to "+5511987654321"
        assertEquals("Ana Lima", whoOf(Call(DAY, 60, "+5511987654321", name = "Ana do trabalho")))
        assertEquals("no longer among them", "Bia", whoOf(Call(DAY, 60, "+5511912345678", name = " Bia ")))
        shadowOf(app).denyPermissions(READ_CONTACTS)
        assertEquals("Ana do trabalho", whoOf(Call(DAY, 60, "+5511987654321", name = "Ana do trabalho")))
    }

    @Test
    fun `a number without a name is the same however it was dialled`() {
        val one = whoOf(Call(DAY, 60, "+5511987654321"))
        assertEquals(one, whoOf(Call(DAY, 60, "11987654321")))
        assertEquals(one, whoOf(Call(DAY, 60, "(11) 98765-4321", name = " ")))
        assertEquals("+55 11 98765-4321", one)
        assertEquals("190", whoOf(Call(DAY, 60, "190")))
        assertEquals("nobody knows of which country", "11987654321", whoOf(Call(DAY, 60, "11987654321", country = null)))
    }

    @Test
    fun `who doesn't show their number is nobody`() {
        contacts.starred += "Ana Lima" to "+5511987654321"
        assertEquals(null, whoOf(Call(DAY, 60, "+5511987654321", shown = Calls.PRESENTATION_RESTRICTED)))
        assertEquals(null, whoOf(Call(DAY, 60, "", shown = Calls.PRESENTATION_UNKNOWN)))
        assertEquals(null, whoOf(Call(DAY, 60, "")))
        assertEquals(null, whoOf(Call(DAY, 60, null)))
    }

    @Test
    fun `each number is looked up once, also when nobody has it`() {
        log.calls += List(5) { Call(DAY + it * HOUR, 60, "+551191234567${it % 2}") }
        assertEquals(5, calls().size)
        assertEquals(2, contacts.asked.count { it.toString().startsWith(ContactsContract.PhoneLookup.CONTENT_FILTER_URI.toString()) })
    }

    @Test
    fun `the calls of other apps are there from Android 17 on, by the name that these give`() {
        log.calls += listOf(Call(DAY + HOUR, 60, "+5511987654321"), Call(DAY + 2 * HOUR, 60, "5511912345678@app", name = "Bia", ofAnApp = true))
        assertEquals(listOf("+55 11 98765-4321"), calls().map { it.who })
    }

    @Test
    @Config(sdk = [37])
    fun `the calls of other apps on Android 17`() {
        log.calls += listOf(Call(DAY + HOUR, 60, "+5511987654321"), Call(DAY + 2 * HOUR, 60, "5511912345678@app", name = "Bia", ofAnApp = true), Call(DAY + 3 * HOUR, 60, "user77@app", ofAnApp = true))
        assertEquals(setOf("+55 11 98765-4321", "Bia", null), calls().map { it.who }.toSet())
    }

    @Test
    fun `without the permission the calls aren't asked for`() {
        log.calls += Call(DAY + HOUR, 60, "+5511987654321")
        shadowOf(app).denyPermissions(READ_CALL_LOG)
        assertEquals(emptyList<Any>(), calls())
        assertEquals(emptyList<Any>(), log.asked)
    }

    private companion object {
        const val HOUR = 3_600L
        const val DAY = 86_400L
    }
}
