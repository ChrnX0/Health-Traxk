package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.health.TraxkNotes
import club.touchtech.openmemeband.protocol.activity.ExerciseNames
import club.touchtech.openmemeband.protocol.activity.RestTimes
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.activity.StrengthPlan
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A strength session goes on alike on the phone and on the wrist: both go through the cases of traxk-strength.json, the wrist app in
 * bandapp/traxk/test/strength.test.mjs. And the pieces that the plan goes to the wrist in. JUnit 4, for Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class TraxkPlanTest {
    private val now = 60 * 86_400L

    private class Case(
        val name: String,
        val log: List<StrengthLog.Session>,
        val rests: List<RestTimes.Choice>,
        val plan: JSONObject,
        val steps: List<JSONObject>,
        val after: JSONObject?,
    )

    private val cases: List<Case> by lazy {
        val file = JSONObject(TraxkPlanTest::class.java.getResource("/traxk-strength.json")!!.readText())
        file.getJSONArray("cases").objects().map { o ->
            val log = o.getJSONArray("log").let { all -> (0 until all.length()).map { all.getJSONArray(it).strings() } }
            Case(
                name = o.getString("name"),
                log = log.mapIndexed { i, sets -> session(now - (log.size - i) * 2 * 86_400L, sets) },
                rests = o.optJSONArray("rests")?.let { all -> (0 until all.length()).map { all.getJSONArray(it) } }.orEmpty()
                    .map { RestTimes.Choice(it.getString(0), it.getBoolean(1), it.getInt(2)) },
                plan = o.getJSONObject("plan"),
                steps = o.getJSONArray("steps").objects(),
                after = o.optJSONObject("after"),
            )
        }
    }

    private fun JSONArray.objects() = (0 until length()).map(::getJSONObject)

    private fun JSONArray.strings() = (0 until length()).map(::getString)

    /** The exercise and the set that [text] tells, done at [at]. */
    private fun set(text: String, at: Long): Pair<String, StrengthLog.Entry> {
        val (reps, kg) = (text.substringAfterLast(' ').removeSuffix("*") + "x").split("x")
        return text.substringBeforeLast(' ') to StrengthLog.Entry(reps.toInt(), kg.toDoubleOrNull(), at, warmUp = text.endsWith("*"))
    }

    private fun session(start: Long, sets: List<String>): StrengthLog.Session =
        sets.foldIndexed(StrengthLog.Session("$start", start, emptyList())) { i, session, text ->
            set(text, start + i * 60).let { (exercise, set) -> StrengthLog.add(session, exercise, set) }
        }

    private fun StrengthLog.Entry.told() = "$reps" + (kg?.let { "x" + "$it".removeSuffix(".0") } ?: "") + if (warmUp) "*" else ""

    /** What a JSON value says, whatever the order of its fields. */
    private fun said(value: Any): Any = when (value) {
        is JSONObject -> value.keys().asSequence().associateWith { said(value.get(it)) }
        is JSONArray -> (0 until value.length()).map { said(value.get(it)) }
        is Number -> value.toDouble()
        else -> value
    }

    /** The whole plan, put together again as the wrist does. */
    private fun TraxkPlan.whole(): Any {
        val messages = (0 until size).map { said(message(it)!!) as Map<*, *> }
        messages.forEachIndexed { i, m -> assertEquals(listOf("iron", version, i.toDouble()), listOf(m["t"], m["v"], m["k"])) }
        val lists = listOf("q", "x").associateWith { key -> messages.flatMap { it[key] as List<*>? ?: emptyList<Any>() } }.filterValues { it.isNotEmpty() }
        return messages.first().filterKeys { it == "p" || it == "pu" } + lists
    }

    @Test
    fun `the wrist gets the plan that each case tells`() = cases.forEach { case ->
        assertEquals(case.name, said(case.plan), TraxkPlan.of(StrengthPlan.of(case.log, case.rests, now)).whole())
    }

    @Test
    fun `the phone goes through each case set by set as it tells`() = cases.forEach { case ->
        var here = session(now, emptyList())
        var last: String? = null
        case.steps.forEachIndexed { i, step ->
            val told = "${case.name}, step ${i + 1}"
            if (step.has("did")) {
                val (exercise, set) = set(step.getString("did"), now + i * 120)
                here = StrengthLog.add(here, exercise, set)
                last = exercise
                if (step.has("rest")) assertEquals(told, step.getInt("rest"), RestTimes.after(case.rests, exercise, set.warmUp))
            }
            val sessions = case.log + here
            step.optJSONArray("left")?.strings()?.let { assertEquals(told, it, ExerciseNames.own(sessions, here).take(it.size)) }
            val next = ExerciseNames.next(sessions, here)
            assertEquals(told, step.optBoolean("over"), last != null && next == null)
            val exercise = next ?: last
            assertEquals(told, step.has("next"), exercise != null)
            if (exercise != null) {
                // With nothing to go by, a set starts from ten repetitions and the body's own weight.
                fun offered(warmUp: Boolean?) =
                    "$exercise " + (StrengthLog.next(sessions, here, exercise, warmUp) ?: StrengthLog.Entry(10, null, 0, warmUp = warmUp == true)).told()
                assertEquals(told, step.getString("next"), offered(warmUp = null))
                if (step.has("otherwise")) assertEquals(told, step.getString("otherwise"), offered(warmUp = !step.getString("next").endsWith("*")))
            }
        }
        case.after?.let { after ->
            val plan = StrengthPlan.of(case.log + here, case.rests, here.end + StrengthPlan.OVER_S)
            val turns = plan.routines.map { runs -> runs.map { "${StrengthLog.key(plan.exercises[it.exercise].name)} ${it.sets}" } }
            val expected = after.getJSONArray("turns").let { all -> (0 until all.length()).map { i -> all.getJSONArray(i).strings().map(StrengthLog::key) } }
            assertEquals("${case.name}, after", expected, turns)
            after.getJSONObject("sets").let { sets ->
                sets.keys().forEach { name ->
                    val exercise = plan.exercises.single { StrengthLog.key(it.name) == StrengthLog.key(name) }
                    assertEquals("${case.name}, $name after", sets.getJSONArray(name).strings(), (exercise.warmUps + exercise.sets).map { it.told() })
                }
            }
        }
    }

    // --- pieces ---

    @Test
    fun `a long plan goes in messages that surely arrive, each of whole exercises`() {
        val names = (1..30).map { "Desenvolvimento com halteres sentado, unilateral, número $it" }
        val log = names.chunked(6).mapIndexed { i, some -> session(now - (9 - i) * 86_400L, some.flatMap { name -> List(5) { "$name 12x102.25" } }) }
        val plan = TraxkPlan.of(StrengthPlan.of(log, emptyList(), now))
        val sizes = (0 until plan.size).map { plan.message(it).toString().toByteArray().size }
        assertTrue("$sizes", sizes.size > 3 && sizes.all { it <= 600 })
        val whole = plan.whole() as Map<*, *>
        assertEquals(30, (whole["x"] as List<*>).size)
        assertEquals(5, (whole["q"] as List<*>).size)
        assertNull(plan.message(plan.size))
    }

    @Test
    fun `an exercise too long for a message goes in one of its own`() {
        val name = "ス".repeat(TraxkNotes.MAX_NAME)
        val plan = TraxkPlan.of(StrengthPlan.of(listOf(session(now - 86_400, List(20) { "$name 12x102.25" } + "Rosca 8x20")), emptyList(), now))
        assertEquals(listOf(name, "Rosca"), ((plan.whole() as Map<*, *>)["x"] as List<*>).map { (it as Map<*, *>)["n"] })
        assertEquals(3, plan.size)
    }

    @Test
    fun `only another plan has another version`() {
        fun version(vararg sets: String, rests: List<RestTimes.Choice> = emptyList(), days: Long = 2) =
            TraxkPlan.of(StrengthPlan.of(listOf(session(now - days * 86_400, sets.toList())), rests, now)).version
        val before = version("Supino 8x60", "Rosca 10x12")
        assertEquals("the same a day later", before, version("Supino 8x60", "Rosca 10x12", days = 3))
        assertNotEquals(before, version("Supino 8x62.5", "Rosca 10x12"))
        assertNotEquals(before, version("Supino 8x60", "Rosca 10x12", rests = listOf(RestTimes.Choice("Rosca", false, 60))))
    }
}
