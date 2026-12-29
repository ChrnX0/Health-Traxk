package club.touchtech.openmemeband.ui

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.READ_CALENDAR
import android.Manifest.permission.READ_CALL_LOG
import android.Manifest.permission.READ_CONTACTS
import club.touchtech.openmemeband.OpenMemeBandApp
import club.touchtech.openmemeband.data.PhoneCalendar
import club.touchtech.openmemeband.data.PhoneCalendar.Event
import club.touchtech.openmemeband.data.PhoneCalendar.Guest
import club.touchtech.openmemeband.data.PhoneCallLog
import club.touchtech.openmemeband.data.PhoneContacts
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.FeatureSettings
import club.touchtech.openmemeband.features.MomentSource
import club.touchtech.openmemeband.health.DaysOffStore
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.MomentLog
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Call
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Message
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Played
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Used
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Random
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import org.robolectric.Shadows.shadowOf

/**
 * The last [days] of somebody's life until yesterday, as the band and the phone know them: work in an office, meetings, messages, calls, music, apps and places.
 * What each of them does to the pulse is put in on purpose, for what a page says of it to be held against that. All of it is made up.
 */
internal class LivedDays(private val app: OpenMemeBandApp, private val days: Int = 42) {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private val store get() = app.features.health.store
    private val log get() = MomentLog.get(app)
    val calendar = PhoneCalendar.setUp()
    val calls = PhoneCallLog.setUp()
    val contacts = PhoneContacts.setUp()

    /** How many days ago each was, the newest first. */
    private val all = (1..days).toList()
    private val work = DaysOffStore.calendar(app).let { week -> all.filter { week.works(today.minusDays(it.toLong())) } }
    private val off = all - work.toSet()

    /** Every third of these days, for the others to tell how such an hour is without what happened on it. */
    private fun List<Int>.third(from: Int) = filterIndexed { i, _ -> i % 3 == from }

    fun at(time: String, back: Int): Long = today.minusDays(back.toLong()).atTime(LocalTime.parse(time)).atZone(zone).toEpochSecond()

    private fun span(back: Int, from: String, until: String) = Span(at(from, back), at(until, back))

    private fun offset(at: Long) = zone.rules.getOffset(Instant.ofEpochSecond(at)).totalSeconds

    /** Nights from eleven to seven, and between them about 70 beats a minute, read [every] so many minutes. No two days and no two readings are alike. */
    fun pulse(every: Int = 1) {
        val chance = Random(42)
        for (day in all.asReversed()) {
            val (from, until) = at("23:00", day + 1) to at("07:00", day)
            store.putSleep(
                HealthStore.Sleep(from, until, offset(from), 0, 8 * 60, 0, 0, null, 52, 96, false), listOf(HealthStore.Stage(from, until, SleepStage.LIGHT)), "lived$day",
            )
            val usual = 70 + 2 * chance.nextGaussian()
            val readings = (at("07:00", day) until at("23:00", day) step every * 60L).map { MinuteSample(it, heartRate = (usual + 3 * chance.nextGaussian()).roundToInt()) }
            store.putMinutes(offset(until), readings)
        }
        store.notifyChanged()
    }

    /** The pulse was so many [beats] higher in [span], or lower. */
    private fun felt(span: Span, beats: Int) =
        store.writableDatabase.execSQL("UPDATE minutes SET hr = hr + ? WHERE hr > 0 AND ts >= ? AND ts < ?", arrayOf<Any>(beats, span.start, span.end))

    private fun met(span: Span, title: String, beats: Int = 0, vararg guests: Pair<String, String>) {
        calendar.events += Event(title, span.start, span.end, guests = guests.map { (address, name) -> Guest(address, name) })
        if (beats != 0) felt(span, beats)
    }

    /** A message changes the pulse for as long as it counts. */
    private fun wrote(at: Long, who: String, beats: Int = 0, crowd: Boolean = false) {
        log.message(CHAT, Message(at, who, crowd))
        if (beats != 0) felt(Span(at, at + 20 * 60), beats)
    }

    /** And a call for five minutes more. */
    private fun called(at: Long, seconds: Long, number: String, beats: Int) {
        calls.calls += PhoneCallLog.Call(at, seconds, number)
        felt(Span(at, at + seconds + 5 * 60), beats)
    }

    private fun used(span: Span, name: String, beats: Int = 0) {
        log.used(listOf(Used(span, name)), span.end)
        if (beats != 0) felt(span, beats)
    }

    private fun stayed(span: Span, place: Int, beats: Int = 0) {
        log.writableDatabase.execSQL("INSERT INTO visits VALUES (?, ?, ?)", arrayOf<Any>(span.start, span.end, place))
        if (beats != 0) felt(span, beats)
    }

    private fun place(id: Int, north: Double, name: String?) {
        log.writableDatabase.execSQL("INSERT INTO places VALUES (?, ?, ?)", arrayOf<Any?>(id, -23.56 + north, -46.65))
        log.namePlace(id.toLong(), name)
    }

    /** What happened on these days, with all of it allowed by Android and compared by the app. The pulse of the days has to be there before. */
    fun moments() {
        allowed()
        runBlocking { FeatureSettings(app).update { it.copy(moments = MomentSource.entries.toSet()) } }
        app.putApp(BANK, "Banco")
        app.putApp(SOCIAL, "Rede social")
        contacts.starred += "Mãe" to MOTHER
        val db = log.writableDatabase
        db.beginTransaction()
        place(OFFICE, 0.0, "Escritório")
        place(HOME, 0.03, null)
        place(UNNAMED, 0.01, null)
        place(HERS, 0.05, "Casa da mãe")
        for (day in all) stayed(Span(at("20:00", day + 1), at("08:00", day)), HOME)
        for (day in work) {
            stayed(span(day, "08:30", "18:00"), OFFICE)
            met(span(day, "12:00", "13:00"), "Almoço")
        }
        for (day in work.third(0)) {
            met(span(day, "10:00", "11:00"), BOARD, 9, "carlos@example.com" to CARLOS, "fernanda@example.com" to "Fernanda")
            used(span(day, "17:00", "17:40"), BANK, 6)
        }
        for (day in work.third(1)) {
            wrote(at("11:30", day), RAFAEL, 7)
            met(span(day, "14:00", "15:00"), LONG, 5)
            stayed(span(day, "18:30", "19:30"), UNNAMED, 5)
        }
        for (day in work.third(2)) called(at("16:00", day), 240, NOBODY, 11)
        for (day in all.third(0)) {
            wrote(at("15:10", day), "Família", crowd = true)
            log.played(PLAYER, Played(span(day, "20:00", "20:40"), MARISA))
            felt(span(day, "20:00", "20:40"), -6)
        }
        for (day in all.third(1)) used(span(day, "21:00", "21:40"), SOCIAL)
        for (day in all.third(2)) {
            wrote(at("13:30", day), "Ana")
            called(at("19:15", day), 900, MOTHER, -5)
        }
        for (day in off.filterIndexed { i, _ -> i % 2 == 0 }) stayed(span(day, "13:00", "17:00"), HERS, -4)
        // Now this way and now the other: nobody can tell.
        all.filter { it % 5 == 0 }.forEachIndexed { i, day -> wrote(at("09:00", day), "Bia", if (i % 2 == 0) 9 else -9) }
        for (day in work.take(2)) met(span(day, "09:20", "09:50"), "Dentista")
        db.setTransactionSuccessful()
        db.endTransaction()
        // Last, for it is not in the list of what happened, but how a call by an app gets there.
        log.call(CHAT, Call(span(work.first(), "18:05", "18:15"), "Ana"))
        store.notifyChanged()
    }

    /** All that Android is asked for. */
    fun allowed() {
        shadowOf(app).grantPermissions(READ_CALENDAR, READ_CALL_LOG, READ_CONTACTS, ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION, ACCESS_BACKGROUND_LOCATION)
        app.letReadNotifications()
    }

    companion object {
        const val CHAT = "com.example.chat"
        const val PLAYER = "com.example.player"
        const val BANK = "com.example.bank"
        const val SOCIAL = "com.example.social"
        const val OFFICE = 1
        const val HOME = 2
        const val UNNAMED = 3
        const val HERS = 4
        const val MOTHER = "+551133334444"
        const val NOBODY = "+5511987654321"
        const val BOARD = "Diretoria"
        const val LONG = "Planejamento trimestral do orçamento das filiais com a equipe comercial e o jurídico"
        const val CARLOS = "Carlos Eduardo Albuquerque de Vasconcelos"
        const val RAFAEL = "Rafael (obra do apartamento)"
        const val MARISA = "Marisa Monte"
    }
}
