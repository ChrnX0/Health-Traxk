package club.touchtech.openmemeband.ui

import android.Manifest
import android.content.Intent
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.PhoneCalendar
import club.touchtech.openmemeband.data.PhoneContacts
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.FeatureSettings
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.features.withDailyGoals
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * What the wrist shows and only the phone knows: events, favourite contacts, language and goals. The band can't be asked what it
 * has of these, so nothing in the app would ever notice that it has something else.
 */
class PhoneOnTheWristTest : RealUse() {
    private val calendar by lazy { PhoneCalendar.setUp() }
    private val contacts by lazy { PhoneContacts.setUp() }
    private val wrist get() = band.fromPhone
    private val language = Locale.getDefault()
    private val now get() = System.currentTimeMillis() / 1000

    @After
    fun speakAsBefore() = Locale.setDefault(language)

    private fun allow(vararg permissions: String) = shadowOf(app).grantPermissions(*permissions)

    private fun titles() = wrist.events.map { it.title }

    private fun assertWrist(what: String, wanted: Any?, has: () -> Any?) {
        await { has() == wanted }
        assertEquals("$what. The app says ${app.bandManager.log.value.takeLast(15)}", wanted, has())
    }

    private fun speak(locale: Locale) {
        Locale.setDefault(locale)
        app.sendBroadcast(Intent(Intent.ACTION_LOCALE_CHANGED))
    }

    @Test
    fun `events, contacts, language and goal are on the wrist, and what changes on the phone follows`() {
        allow(Manifest.permission.READ_CALENDAR, Manifest.permission.READ_CONTACTS)
        calendar.events += PhoneCalendar.Event("Dentista", now + 7_200, remindBefore = 30)
        contacts.starred += "Bia" to "+5511911111111"
        speak(Locale.forLanguageTag("pt-BR"))
        band.model = SimulatedBand.ANOTHER // a Band 10 has no favourite contacts
        use()
        app.features.update { it.copy(calendarOn = true, favouritesOn = true) }
        assertWrist("events", listOf("Dentista" to 30)) { wrist.events.map { it.title to it.remindBefore } }
        assertWrist("contacts", listOf("Bia" to "+5511911111111")) { wrist.favourites }
        assertWrist("language", "pt_br") { wrist.language }
        assertWrist("goal", 8_000) { wrist.stepGoal }

        calendar.events += PhoneCalendar.Event("Almoço", now + 3_600)
        calendar.changed()
        assertWrist("events", listOf("Almoço", "Dentista"), ::titles)
        contacts.starred += "Ana" to "+5511922222222"
        contacts.changed()
        assertWrist("contacts", listOf("Ana", "Bia")) { wrist.favourites.map { it.first } }
        speak(Locale.US)
        assertWrist("language", "en_us") { wrist.language }
        app.features.update { it.withDailyGoals(listOf(DailyGoal(GoalKind.STEPS, 11_000))) }
        assertWrist("goal", 11_000) { wrist.stepGoal }
        app.features.update { it.copy(calendarOn = false) }
        assertWrist("events", emptyList<String>(), ::titles)
    }

    @Test
    fun `events are gone from the wrist when the calendar was switched off as the band went away`() {
        allow(Manifest.permission.READ_CALENDAR)
        calendar.events += PhoneCalendar.Event("Dentista", now + 7_200)
        use()
        app.features.update { it.copy(calendarOn = true) }
        assertWrist("events", listOf("Dentista"), ::titles)
        asItLeaves("calendar off") { app.features.update { it.copy(calendarOn = false) } }
        assertWrist("events of a calendar that is off", emptyList<String>(), ::titles)
    }

    @Test
    fun `the band speaks the phone's language when it was changed as the band went away`() {
        speak(Locale.forLanguageTag("pt-BR"))
        use()
        assertWrist("language", "pt_br") { wrist.language }
        asItLeaves("language en_us") { speak(Locale.US) }
        assertWrist("language", "en_us") { wrist.language }
    }

    @Test
    fun `events and contacts reach the wrist once Android lets the app read them`() {
        calendar.events += PhoneCalendar.Event("Dentista", now + 7_200)
        contacts.starred += "Bia" to "+5511911111111"
        // Switched on on another phone, or before Android took the permission of an app left unused.
        runBlocking { FeatureSettings(app).update { it.copy(calendarOn = true, favouritesOn = true) } }
        band.model = SimulatedBand.ANOTHER // a Band 10 has no favourite contacts
        useAtRest()
        leave()
        allow(Manifest.permission.READ_CALENDAR, Manifest.permission.READ_CONTACTS)
        comeBack()
        assertWrist("events", listOf("Dentista"), ::titles)
        assertWrist("contacts", listOf("Bia")) { wrist.favourites.map { it.first } }
        contacts.starred += "Ana" to "+5511922222222"
        contacts.changed()
        assertWrist("contacts", listOf("Ana", "Bia")) { wrist.favourites.map { it.first } }
    }

    @Test
    fun `an event of the whole day begins at midnight where the phone is`() {
        allow(Manifest.permission.READ_CALENDAR)
        val day = LocalDate.now().plusDays(3)
        fun midnight(zone: ZoneId) = day.atStartOfDay(zone).toEpochSecond()
        // Android keeps it from midnight to midnight in UTC.
        calendar.events += PhoneCalendar.Event("Feriado", midnight(ZoneId.of("UTC")), midnight(ZoneId.of("UTC")) + 86_400, allDay = true)
        useAtRest()
        app.features.update { it.copy(calendarOn = true) }
        assertWrist("start", midnight(ZoneId.systemDefault())) { wrist.events.singleOrNull()?.start }
        atHour(Instant.now().atZone(ZoneId.systemDefault()).hour + 5)
        assertWrist("start in the new time zone", midnight(ZoneId.systemDefault())) { wrist.events.singleOrNull()?.start }
    }
}
