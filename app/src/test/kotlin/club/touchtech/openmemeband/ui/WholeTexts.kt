package club.touchtech.openmemeband.ui

import android.content.ContentValues
import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.health.putAlerts
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.protocol.activity.AlertReading
import club.touchtech.openmemeband.protocol.activity.BandAlert
import club.touchtech.openmemeband.protocol.activity.BandAlertKind
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.After
import org.junit.Assert.assertEquals
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * No word torn in two, no text cut or laid over something else, no number apart from its unit, and none that a screen reader says on its own. As wide as a
 * Galaxy S25+, which is narrower than most, and as it gets with the largest zoom of its screen, at the usual text size and at the largest that Android offers.
 */
abstract class WholeTexts : RealUse() {
    protected val zone get() = ZoneId.systemDefault()
    protected val today get() = LocalDate.now()

    @After
    fun home() {
        band.disconnect()
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
    }

    protected fun at(hour: Int, minute: Int = 0, day: LocalDate = today) = day.atTime(hour, minute).atZone(zone).toEpochSecond()

    protected fun put(table: String, vararg values: Pair<String, Number>) {
        val at = values.first().second.toLong()
        val row = ContentValues().apply {
            put("tz", zone.rules.getOffset(Instant.ofEpochSecond(at)).totalSeconds)
            values.forEach { (name, value) -> put(name, value.toLong()) }
        }
        app.features.health.store.writableDatabase.insertOrThrow(table, null, row)
    }

    /**
     * 22:20 of a day with a night, a pulse and a workout, which can have [more], after three weeks of nights, which tell the usual bedtime. It is a
     * working day, on whatever date this runs: what is usual is told by kind of day.
     */
    protected fun aDay(sport: Int = STRENGTH, vararg more: Pair<String, Number>) {
        atHour(22, 20)
        daysOff(5, 6)
        for (back in 0L..20L) {
            put(
                "sleep", "start" to at(23, 28, today.minusDays(back + 1)), "end_ts" to at(6, 16, today.minusDays(back)),
                "deep_min" to 80, "light_min" to 232, "rem_min" to 90, "awake_min" to 6, "is_nap" to 0,
            )
        }
        put("sleep", "start" to at(14, 30, today.minusDays(3)), "end_ts" to at(15, 10, today.minusDays(3)), "light_min" to 40, "is_nap" to 1)
        for (hour in 0..21) for (minute in 0..50 step 10) {
            put("minutes", "ts" to at(hour, minute), "hr" to 60 + hour + minute / 10, "steps" to if (hour > 6) 70 else 0, "stress" to 40, "energy" to 60)
        }
        put(
            "workouts", "start" to at(18, 10), "end_ts" to at(18, 50), "sport" to sport, "file_subtype" to 8, "duration_s" to 2_400,
            "kcal" to 361, "avg_hr" to 132, "max_hr" to 155, "vo2_max" to 46, *more,
        )
        put("summaries", "ts" to at(0), "steps" to 6_300, "active_kcal" to 252, "resting_hr" to 55, "recovery_hours" to 18, "updated_at" to at(22))
    }

    /**
     * The light and the movement of each minute of the last so many [days], as of a band that is never taken off: asleep as in [aDay], with a
     * lamp on for a while, longer on some nights; an hour or more in the sun, a run, an evening at home. These minutes say nothing else, so the
     * other numbers stay as they are.
     */
    protected fun lit(days: Long = 14) {
        val from = at(0, day = today.minusDays(days - 1))
        val minutes = (from until at(22, 20) step 60).mapIndexed { i, t ->
            val minute = i % 1_440
            val longer = i / 1_440 % 7 * 5
            val asleep = minute < 6 * 60 + 16 || minute >= 23 * 60 + 28
            val light = when {
                minute in 3 * 60 until 3 * 60 + 20 + longer -> 120
                asleep -> 0
                minute in 12 * 60 + 34 until 13 * 60 + 40 + longer -> 22_000
                minute >= 20 * 60 -> 40
                else -> 300
            }
            val movement = if (asleep) (if (minute % 30 == 0) 400 else 0) else if (minute / 60 == 18) 12_480 else 2_000
            MinuteSample(t, light = light, bodyMomentum = movement)
        }
        app.features.health.store.putMinutes(zone.rules.getOffset(Instant.ofEpochSecond(from)).totalSeconds, minutes)
    }

    /** One of each kind the band notices by itself on [day], at the hours that take the most room, and [more] of the first. */
    protected fun noticed(day: LocalDate = today, more: Int = 0) {
        fun kept(kind: BandAlertKind, from: Long, to: Long, limit: Int?, value: Int?) = app.features.health.store.putAlerts(
            listOf(BandAlert(kind, from, to, limit, listOfNotNull(value?.let { AlertReading(from, it) }))), zone.rules.getOffset(Instant.ofEpochSecond(from)).totalSeconds, band = 1,
        )
        kept(BandAlertKind.HIGH_HEART_RATE, at(10, 10, day), at(12, 50, day), 100, 128)
        kept(BandAlertKind.LOW_HEART_RATE, at(10, 25, day), at(12, 55, day), 50, 44)
        kept(BandAlertKind.LOW_SPO2, at(10, 10, day), at(12, 50, day), 90, 84)
        kept(BandAlertKind.HIGH_STRESS, at(10, 10, day), at(12, 50, day), 80, 100)
        kept(BandAlertKind.IRREGULAR_RHYTHM, at(10, 10, day), at(12, 50, day), null, null)
        repeat(more) { kept(BandAlertKind.HIGH_HEART_RATE, at(13 + it, 30, day), at(13 + it, 50, day), 100, 128) }
    }

    protected fun show(
        language: String = "pt-rBR", fontScale: Float = 1f, twelve: Boolean = false, bold: Boolean = false, width: Int = 384, model: String = SimulatedBand.BAND_10,
    ) {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, if (twelve) "12" else "24")
        // Tall enough for the end of each page, which is farther where a line holds less.
        open(language, height = if (width < 384 && fontScale > 1f) 14_000 else 7000, fontScale = fontScale, width = width, bold = bold)
        band.connect(model = model)
        settle(1200)
    }

    /** Ends this screen, for [show] to open the app once more. */
    protected fun another() {
        band.disconnect()
        dropScreen()
    }

    protected class Size(val fontScale: Float, val width: Int = 384, val bold: Boolean = false) {
        override fun toString() = "$fontScale${if (bold) " bold" else ""}, $width dp wide"
    }

    /** The usual text size, a little larger, in bold too, and the largest; then the last two with the phone's largest screen zoom. */
    protected val sizes = listOf(Size(1f), Size(1.15f), Size(1.15f, bold = true), Size(2f), Size(1.15f, width = 320, bold = true), Size(2f, width = 320))

    /** Opens the app at each of [sizes], one after the other, with a band of this [model], for [look]. */
    protected fun atEach(sizes: List<Size>, language: String = "pt-rBR", model: String = SimulatedBand.BAND_10, look: (Size) -> Unit) = sizes.forEach { size ->
        if (size !== sizes.first()) another()
        show(language, size.fontScale, bold = size.bold, width = size.width, model = model)
        look(size)
    }

    protected fun assertWhole(where: String) {
        assertEquals("cut on $where", emptyList<String>(), cutTexts())
        assertEquals("torn on $where", emptyList<String>(), brokenWords())
        assertEquals("covered on $where", emptyList<String>(), unreadTexts())
        assertEquals("a screen reader on $where", emptyList<String>(), scraps())
    }

    /** The lines of [text] end where its words do, with no hyphen. */
    protected fun assertWords(text: String) = assertEquals(text, lines(text).joinToString(" "))

    /** The text [id] in the language of the page, as [assertSees] reads it. */
    protected fun told(id: Int): String = app.createConfigurationContext(activity.resources.configuration).getString(id).replace('\u00a0', ' ')

    /** What is wrong with the texts of this page while no finger is on it. */
    protected fun still(): List<String> = badTexts() + unreadTexts() + scraps()

    /** What is wrong, besides what is [known], with what each chart of this page says while a finger is on it: that lies over the chart, and may hide a part of it. */
    protected fun badTips(known: Collection<String>): List<String> =
        nodes().mapNotNull { n -> n.config.getOrNull(SemanticsActions.CustomActions)?.firstOrNull { it.label == app.getString(R.string.chart_next_value) } }.flatMap {
            it.action()
            settle(240)
            badTexts() - known.toSet()
        }.distinct().map { "with a chart held $it" }

    /** In two languages, at each of the [sizes]: what is wrong after each, as [look] tells it. */
    protected fun atEverySize(look: () -> List<String>) {
        val found = mutableListOf<String>()
        for (language in listOf("pt-rBR", "en-rUS")) {
            if (language != "pt-rBR") another()
            atEach(sizes, language) { size -> look().forEach { found += "$language $size $it" } }
        }
        assertEquals("", found.joinToString("\n"))
    }

    /** This page at each of the [sizes] with each text whole; [also] goes on from there to what is looked at next. */
    protected fun wholeAtEverySize(page: Any, told: String, model: String = SimulatedBand.BAND_10, also: (Size) -> Unit = {}) {
        atEach(sizes.filter { !it.bold || it.width == 320 }, model = model) { size ->
            if (page is Tab) go(page) else go(page as Route)
            assertSees(told)
            assertWhole("$page at $size")
            also(size)
            assertWhole("what comes after $page at $size")
        }
    }

    protected companion object {
        const val WALK = 2
        const val STRENGTH = 308
    }
}
