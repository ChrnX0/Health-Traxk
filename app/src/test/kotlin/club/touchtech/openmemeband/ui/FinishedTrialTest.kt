package club.touchtech.openmemeband.ui

import android.content.ContentValues
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.DiscoveryStore
import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.SelfTrial
import club.touchtech.openmemeband.ui.nav.Route
import java.time.LocalDate
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a trial on oneself says: while it goes on, what tonight is to be, and at the end what it did, how sure that is and which nights went another way. */
class FinishedTrialTest : WholeTexts() {
    /** Twelve nights, the last of which ended [ago] days before this morning: one with and one without, six times. */
    private fun plan(ago: Long = 0, metric: NightMetric = NightMetric.HRV) = SelfTrial.plan(metric, today.toEpochDay() - ago - 11, blocks = 6, run = 1, seed = 7)

    private fun keep(plan: SelfTrial.Plan, factor: String = "caffeine", vararg notFollowed: Long) =
        DiscoveryStore.save(app, DiscoveryStore.Trial("t", factor, plan, notFollowed.toSet()))

    /** The night that ended on [day], with a variability of [ms] in it. */
    private fun night(day: Long, ms: Int) {
        val end = at(7, 0, LocalDate.ofEpochDay(day))
        val start = end - 28_800
        put("sleep", "start" to start, "end_ts" to end, "light_min" to 470, "is_nap" to 0)
        val row = ContentValues().apply {
            for ((name, value) in listOf("start" to start, "end_ts" to end, "tz" to -10_800L, "windows" to 60L, "used" to 60L, "account" to NightlyHrv.ACCOUNT.toLong())) put(name, value)
            put("rmssd", ms.toDouble())
        }
        app.features.health.store.writableDatabase.insertOrThrow("hrv", null, row)
    }

    /** Nights of about [with] and [without] milliseconds, as the lot had it. */
    private fun nights(plan: SelfTrial.Plan, with: Int, without: Int) =
        plan.nights.forEachIndexed { i, night -> night(night.day, (if (night.withFactor) with else without) + i % 3) }

    private fun discoveries() {
        show()
        go(Route.Discoveries)
    }

    private fun assertSaid(pattern: String) {
        val said = await { texts().any { Regex(pattern).containsMatchIn(it) } }
        assertTrue("nothing says '$pattern': ${texts()}", said)
    }

    @Test
    fun `what a thing raised is told of the nights with it`() {
        atHour(22, 20)
        plan().let { keep(it); nights(it, with = 60, without = 40) }
        discoveries()
        assertSees("Cafeína tarde e VFC noturna")
        assertSaid("""^Aumenta: \+\d+(,\d)? ms nas noites com cafeína tarde \(margem de \+\d+(,\d)? a \+\d+(,\d)? ms, em 12 noites\)\.$""")
    }

    @Test
    fun `what a thing lowered is told of the nights with it, in the words of who wrote it`() {
        atHour(22, 20)
        plan().let { keep(it, "Chá de camomila"); nights(it, with = 40, without = 60) }
        discoveries()
        assertSees("Chá de camomila e VFC noturna")
        assertSaid("""^Diminui: −\d+(,\d)? ms nas noites com Chá de camomila \(margem de −\d+(,\d)? a −\d+(,\d)? ms, em 12 noites\)\.$""")
    }

    @Test
    fun `what may be nothing or something is said to be that`() {
        atHour(22, 20)
        val plan = plan().also { keep(it) }
        // With or without, one block goes up and the next one down.
        plan.nights.forEach { night(it.day, 50 + (if (it.withFactor == (it.block % 2 == 0)) 9 else 0)) }
        discoveries()
        assertSaid("""^Não sei: mediu [+−]\d+(,\d)? ms em 12 noites, mas a margem vai de −\d+(,\d)? a \+\d+(,\d)? ms: pode ser nada ou algo que importa\. Neste teste, importa a partir de 5(,\d)? ms\.$""")
    }

    /** For the HRV it is a tenth of one's own, which nobody can know who isn't told. */
    @Test
    fun `no difference that matters says from how much on one would`() {
        atHour(22, 20)
        plan().let { keep(it); nights(it, with = 60, without = 60) }
        discoveries()
        assertSaid("""^Sem diferença que importe: [+−]\d+(,\d)? ms \(margem de [+−]\d+(,\d)? a [+−]\d+(,\d)? ms, em 12 noites\)\. Neste teste, importa a partir de 6(,\d)? ms\.$""")
    }

    @Test
    fun `nights off the plan are counted in a sentence`() {
        atHour(22, 20)
        val plan = plan()
        nights(plan, with = 60, without = 40)
        keep(plan, "caffeine", plan.nights[3].day)
        discoveries()
        assertSees("1 noite ficou fora do plano. Ela conta mesmo assim, porque tirá-la estragaria o sorteio.")
        keep(plan, "caffeine", plan.nights[3].day, plan.nights[7].day)
        assertSees("2 noites ficaram fora do plano. Elas contam mesmo assim, porque tirá-las estragaria o sorteio.")
    }

    @Test
    fun `with too few nights it says how many blocks there are`() {
        atHour(22, 20)
        val plan = plan().also { keep(it) }
        plan.nights.takeLast(2).forEach { night(it.day, 50) }
        discoveries()
        assertSees("Não sei: são precisos 6 blocos com leitura dos dois lados, e este teste tem 1.")
    }

    @Test
    fun `while it goes on, tonight and each night past name the thing as part of the sentence`() {
        atHour(22, 20)
        val plan = plan(ago = -5, metric = NightMetric.SLEEP_MINUTES).also { keep(it) }
        night(today.toEpochDay(), 50)
        discoveries()
        val tonight = plan.nights.first { it.day == today.toEpochDay() + 1 }
        assertSees("Hoje à noite: ${if (tonight.withFactor) "COM" else "SEM"} cafeína tarde")
        assertSees("Medido por: sono.")
        assertSaid("""\d \p{L}{3}\.: (COM|SEM) cafeína tarde""")
    }

    @Test
    fun `the end of a trial is whole at every size`() {
        atHour(22, 20)
        val plan = plan()
        nights(plan, with = 60, without = 40)
        keep(plan, "shift_work", plan.nights[3].day, plan.nights[7].day)
        atEverySize {
            go(Route.Discoveries)
            assertSees(app.resources.getString(R.string.disc_trial_delete))
            still()
        }
    }
}
