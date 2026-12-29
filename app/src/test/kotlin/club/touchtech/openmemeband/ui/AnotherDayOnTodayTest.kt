package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.today.ActiveViewModel
import club.touchtech.openmemeband.ui.today.LightViewModel
import club.touchtech.openmemeband.ui.today.NewTodayViewModel
import club.touchtech.openmemeband.ui.today.Period
import club.touchtech.openmemeband.ui.today.TodayViewModel
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.shadows.ShadowSystemClock

/** Today, when another day is chosen on it: the one takes the other's place, with all there is to say of it. */
class AnotherDayOnTodayTest : LitDays() {
    private val models get() = ViewModelProvider(activity)

    /** The first day of the week of yesterday: the one before it is in another week, whatever day these tests run on. */
    private val first = Period.WEEK.startOf(today.minusDays(1))

    private fun ago(date: LocalDate) = ChronoUnit.DAYS.between(date, today).toInt()

    /** No two of them are alike in anything that Today tells: the longer ago, the more there is of it. */
    @Before
    fun daysOfTheirOwn() = (1..ago(first) + 13).forEach { ago ->
        val date = today.minusDays(ago.toLong())
        val up = at(6, date = date) + ago * 600
        slept(at(23, date = date.minusDays(1)), up, light = null)
        val offset = zone.rules.getOffset(Instant.ofEpochSecond(up)).totalSeconds
        app.features.health.store.putMinutes(offset, (up until at(22, date = date) step 60).mapIndexed { i, t ->
            MinuteSample(t, steps = ago, heartRate = 80 + ago, light = 300 + ago, bodyMomentum = 2_000, intensity = if (i < 10 + ago) 3 else 7)
        })
    }

    /** What only [date] has, of each thing that is read by itself: its night, its pulse, its active minutes and its light. */
    private fun only(date: LocalDate): List<String> = ago(date).let { ago ->
        val slept = 420 + ago * 10
        val inBed = "${slept / 60}h ${"%02d".format(slept % 60)}m na cama"
        listOf(inBed, "Frequência cardíaca ${80 + ago} bpm", "Minutos ativos ${10 + ago} min", "o máximo foi ${300 + ago} lux")
    }

    private fun tells(date: LocalDate) = only(date).all(::sees)

    /** One of them at a time is known already, and nothing else can be read for now. */
    @Test
    fun `whatever is known first of a day, it takes the other's place only as a whole`() {
        open()
        show(first)
        val readers = mapOf<String, (LocalDate) -> Flow<Any>>(
            // Only the first step goes to another week.
            "the week" to { models[ActiveViewModel::class].week(Period.WEEK.startOf(it)) },
            "the story" to models[NewTodayViewModel::class]::page,
            "the effort" to models[NewTodayViewModel::class]::effort,
            "the night" to models[TodayViewModel::class]::extras,
            "the pulse" to models[HealthViewModel::class]::dayData,
            "the light" to models[LightViewModel::class]::day,
        )
        var day = first
        for ((what, read) in readers) {
            // Two days at a time, as from the calendar: of who goes day by day the next one is read ahead.
            val next = day.minusDays(2)
            waitFor { read(next).first() }
            val old = underTheDate()
            busyDatabase()
            models[HealthViewModel::class].showDay(next)
            settle(120)
            assertEquals("$what came by itself", old, underTheDate())
            settle(600)
            val meanwhile = underTheDate()
            freeDatabase()
            assertTrue("$next never came: ${texts()}", await { tells(next) })
            val new = underTheDate()
            assertTrue("it isn't said to be read: $meanwhile", meanwhile.any { READING in it })
            assertEquals("with only $what known", emptyList<String>(), meanwhile.filter { (it in old) != (it in new) || "sem dados" in it })
            day = next
        }
    }

    @Test
    fun `a day that is read at once comes without a word of it being read`() {
        open()
        show(first)
        val old = underTheDate()
        press("Dia anterior")
        settle(60)
        untilRead(first.minusDays(1))
        val pages = List(8) { settle(60).let { underTheDate() } }
        assertTrue("${pages.last()}", tells(first.minusDays(1)))
        assertEquals(emptyList<List<String>>(), pages.filter { it != old && it != pages.last() })
    }

    /** However old, it is read again only after that. */
    @Test
    fun `a day that was open before is there at once`() {
        open()
        show(first)
        show(first.minusDays(1))
        ShadowSystemClock.advanceBy(Duration.ofSeconds(90))
        busyDatabase()
        press("Próximo dia")
        settle(120)
        assertTrue("${texts()}", tells(first))
    }

    @Test
    fun `two presses in a row go two days back, and past the one between them`() {
        open()
        show(first)
        busyDatabase()
        repeat(2) {
            press("Dia anterior")
            settle(60)
        }
        freeDatabase()
        val pages = mutableListOf<List<String>>()
        assertTrue("${texts()}", await {
            pages += underTheDate()
            tells(first.minusDays(2))
        })
        assertEquals(emptyList<List<String>>(), pages.filter { page -> only(first.minusDays(1)).any { own -> page.any { own in it } } })
    }

    @Test
    fun `who goes day by day finds the next one read`() {
        open()
        show(first)
        press("Dia anterior")
        assertTrue("${texts()}", await { tells(first.minusDays(1)) })
        untilRead(first.minusDays(2))
        busyDatabase()
        press("Dia anterior")
        settle(120)
        assertTrue("${texts()}", tells(first.minusDays(2)))
    }

    private fun show(date: LocalDate) {
        models[HealthViewModel::class].showDay(date)
        assertTrue("$date never came: ${texts()}", await { tells(date) })
    }

    /** All but the date itself, which is that of the day asked for from the moment of the press. */
    private fun underTheDate() = texts().filterNot { DATE.matches(it) }

    /** As [tap], without giving the page any time. */
    private fun press(label: String) {
        able(label) { find(label, ::inFront) { it.config.getOrNull(SemanticsActions.OnClick) != null } }.config[SemanticsActions.OnClick].action?.invoke()
    }

    /** Until all of [date] is read, with the screen still. */
    private fun untilRead(date: LocalDate) {
        val limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        fun there() = listOf(
            models[NewTodayViewModel::class].cached(date), models[NewTodayViewModel::class].cachedEffort(date),
            models[TodayViewModel::class].cachedExtras(date),
            models[HealthViewModel::class].cachedDay(date), models[LightViewModel::class].cachedDay(date),
            models[ActiveViewModel::class].cachedWeek(Period.WEEK.startOf(date)),
        ).all { it != null }
        while (!there() && System.nanoTime() < limit) Thread.sleep(5)
        assertTrue("nobody reads all of the day", there())
    }

    private companion object {
        const val READING = "Lendo seu dia"

        /** "Dom. 13 dez." */
        val DATE = Regex("\\p{L}{3}\\.? \\d+ \\p{L}{3}\\.?")
    }
}
