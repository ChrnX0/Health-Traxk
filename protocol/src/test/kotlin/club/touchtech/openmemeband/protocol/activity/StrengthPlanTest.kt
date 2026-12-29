package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals

class StrengthPlanTest {
    private val now = 40 * 86_400L

    /** A session [days] ago with a set a minute: "Supino 8x60", "Barra fixa 8" with no load, and with a star a warm-up. */
    private fun ago(days: Int, vararg sets: String) = begun(now - days * 86_400L, *sets)

    private fun begun(start: Long, vararg sets: String): StrengthLog.Session {
        val entries = sets.withIndex().groupBy({ it.value.substringBeforeLast(' ') }) { (i, text) ->
            val (reps, kg) = (text.substringAfterLast(' ').removeSuffix("*") + "x").split("x")
            StrengthLog.Entry(reps.toInt(), kg.toDoubleOrNull(), start + i * 60, warmUp = text.endsWith("*"))
        }
        return StrengthLog.Session("$start", start, entries.map { (name, all) -> StrengthLog.Exercise(name, all) })
    }

    private fun plan(vararg sessions: StrengthLog.Session, rests: List<RestTimes.Choice> = emptyList(), now: Long = this.now) =
        StrengthPlan.of(sessions.toList(), rests, now)

    /** The sets as they are written in these tests. */
    private fun List<StrengthLog.Entry>.told() = joinToString(" ") { e -> "${e.reps}" + (e.kg?.let { "x" + "$it".removeSuffix(".0") } ?: "") }

    private fun StrengthPlan.Plan.names() = exercises.map { it.name }

    /** The routines with their exercises by name. */
    private fun StrengthPlan.Plan.turns() = routines.map { runs -> runs.joinToString(" ") { "${it.sets}x" + exercises[it.exercise].name } }

    @Test
    fun `the exercises of the routines come in their turn, and then the others from the last one done`() {
        val plan = plan(
            ago(12, "Prancha 1", "Remada 8x40", "Rosca 8x20"),
            ago(9, "Supino 8x60", "Crucifixo 8x20", "Mergulho 8"),
            ago(7, "Remada 8x40", "Remada 8x40", "Rosca 8x20"),
            ago(5, "Supino 8x60", "Supino 8x60", "Crucifixo 8x20"),
        )
        assertEquals(listOf("Remada", "Rosca", "Supino", "Crucifixo", "Mergulho", "Prancha"), plan.names())
        assertEquals(listOf("2xRemada 1xRosca", "2xSupino 1xCrucifixo"), plan.turns())
    }

    @Test
    fun `two exercises done in turns stay in turns`() {
        val plan = plan(ago(2, "Supino 8x60", "Remada 8x40", "Supino 8x60", "Remada 8x40", "Remada 8x40"))
        assertEquals(listOf("1xSupino 1xRemada 1xSupino 2xRemada"), plan.turns())
    }

    @Test
    fun `each exercise has the sets of the last time, apart from the warm-ups it began with`() {
        val plan = plan(
            ago(9, "Supino 8x50", "Barra fixa 10"),
            ago(2, "Supino 10x20*", "Supino 5x40*", "Supino 8x60", "Supino 3x30*", "Supino 6x62.5", "Rosca 10x10*"),
        )
        val (bench, pullUp, curl) = listOf("Supino", "Barra fixa", "Rosca").map { name -> plan.exercises.single { it.name == name } }
        assertEquals("8x60 6x62.5" to "10x20 5x40", bench.sets.told() to bench.warmUps.told())
        assertEquals("10" to "", pullUp.sets.told() to pullUp.warmUps.told())
        assertEquals("" to "10x10", curl.sets.told() to curl.warmUps.told(), "only warmed up for")
        assertEquals(listOf("1xBarra fixa 1xSupino"), plan(ago(9, "Barra fixa 8", "Supino 8x50"), ago(2, "Rosca 10x10*")).turns())
    }

    @Test
    fun `a session under way isn't in it until two hours have gone by without a set`() {
        val before = ago(3, "Supino 8x60")
        val session = begun(now - 3 * 3600 + 1, *Array(61) { "Remada 8x40" })
        assertEquals(listOf("Supino"), plan(before, session).names(), "two hours less a second")
        assertEquals(listOf("Supino", "Remada"), plan(before, session, now = session.end + 2 * 3600).names())
        assertEquals(listOf("Supino"), plan(before, begun(now + 600, "Remada 8x40")).names(), "noted with a clock ahead")
    }

    @Test
    fun `a session closed by hand is over at once`() {
        val training = begun(now - 3600, "Supino 8x60", "Remada 8x40")
        val closed = StrengthLog.addLater(training, "Rosca", StrengthLog.Entry(8, 20.0, now))
        assertEquals(emptyList(), plan(training).names())
        assertEquals(listOf("Supino", "Remada", "Rosca"), plan(closed).names())
        assertEquals(listOf("Supino", "Remada"), plan(StrengthLog.finish(training, now)).names())
    }

    @Test
    fun `the rest is each exercise's own, or the last one chosen`() {
        val log = arrayOf(ago(3, "Supino 8x60", "Remada 8x40"))
        assertEquals(listOf(90, 90, 90, 90), plan(*log).let { p -> listOf(p.rest, p.warmRest, p.exercises[0].rest, p.exercises[0].warmRest) })
        val rests = listOf(RestTimes.Choice("supino", false, 180), RestTimes.Choice("Rosca", true, 60), RestTimes.Choice("Rosca", false, 120))
        val plan = plan(*log, rests = rests)
        assertEquals(120 to 60, plan.rest to plan.warmRest)
        assertEquals(listOf(180 to 60, 120 to 60), plan.exercises.map { it.rest to it.warmRest })
    }

    @Test
    fun `there is room for thirty exercises, and a routine goes without those that are left out`() {
        val log = (1..6).map { day -> ago(20 - day, *Array(6) { "Dia $day exercício $it 8" }) }
        val plan = plan(*log.toTypedArray())
        assertEquals(30, plan.exercises.size)
        assertEquals((1..5).map { 6 }, plan.routines.map { it.size }, "nothing is left of the sixth")
        assertEquals((0..29).toList(), plan.routines.flatten().map { it.exercise })
    }

    @Test
    fun `an endless exercise has room for twenty sets and five warm-ups`() {
        val plan = plan(ago(2, *Array(8) { "Supino 10x20*" }, *Array(30) { "Supino 8x60" }))
        assertEquals(20 to 5, plan.exercises.single().let { it.sets.size to it.warmUps.size })
    }

    @Test
    fun `with nothing noted there is nothing in it but the rest`() {
        assertEquals(StrengthPlan.Plan(emptyList(), emptyList(), rest = 90, warmRest = 90), plan())
        assertEquals(emptyList(), plan(StrengthLog.Session("1", 1, listOf(StrengthLog.Exercise("Supino", emptyList())))).exercises, "a name with no sets")
    }
}
