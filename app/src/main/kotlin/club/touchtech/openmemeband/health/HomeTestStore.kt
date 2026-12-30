package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.HeartRateRecovery
import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.hometest.ChairTry
import club.touchtech.openmemeband.protocol.hometest.OneLegStand
import club.touchtech.openmemeband.protocol.hometest.OneLegTry
import club.touchtech.openmemeband.protocol.hometest.StandTest
import club.touchtech.openmemeband.protocol.hometest.StandTry
import club.touchtech.openmemeband.protocol.hometest.WalkBody
import club.touchtech.openmemeband.protocol.hometest.WalkDone
import club.touchtech.openmemeband.protocol.hometest.Walked
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** What came out of the tests done at home (`files/home_tests.json`, in backups). Each result is known by the second it was begun. */
internal object HomeTestStore {
    private const val BALANCE = "balance"
    private const val WALKS = "walks"
    private const val TAPPED = "tapped"
    private const val CHAIR = "chair"
    private const val STAND = "stand"
    private const val ID = "id"
    private val file = JsonFile("home_tests.json")
    val changes: StateFlow<Long> = file.changes

    /** The tries on one leg, in the order they were kept. */
    val tries: (Context) -> List<OneLegTry> = file.kept { root -> root.objects(BALANCE) { it.tried() } }

    /** The walks of six minutes, in the order they were kept. */
    val walks: (Context) -> List<WalkDone> = file.kept { root -> root.objects(WALKS) { it.walk() } }

    /** The times of five rises from a chair, in the order they were kept. */
    val chairs: (Context) -> List<ChairTry> = file.kept { root -> root.objects(CHAIR) { ChairTry(it.getLong("at"), it.getDouble("seconds")) } }

    fun save(context: Context, tried: ChairTry) = file.edit(context) {
        it.put(CHAIR, JSONArray(it.others(CHAIR, setOf(tried.at)) + JSONObject().put(ID, tried.at.toString()).put("at", tried.at).put("seconds", tried.seconds)))
    }

    fun deleteChair(context: Context, at: Long) = file.edit(context) { it.put(CHAIR, JSONArray(it.others(CHAIR, setOf(at)))) }

    /** The tests of lying and standing, in the order they were kept. */
    val stands: (Context) -> List<StandTry> = file.kept { root -> root.objects(STAND) { it.stood() } }

    fun save(context: Context, stood: StandTry) = file.edit(context) { it.put(STAND, JSONArray(it.others(STAND, setOf(stood.at)) + stood.entry())) }

    fun deleteStand(context: Context, at: Long) = file.edit(context) { it.put(STAND, JSONArray(it.others(STAND, setOf(at)))) }

    private fun StandTry.entry() = JSONObject().put(ID, at.toString()).put("at", at)
        .putOpt("lyingPulse", pulses.lying).putOpt("onePulse", pulses.one).putOpt("threePulse", pulses.three).put("dizzy", dizzy)
        .putOpt("lying", lying?.text()).putOpt("one", one?.text()).putOpt("three", three?.text())

    private fun JSONObject.stood() = StandTry(
        getLong("at"), StandTest.Pulses(intOrNull("lyingPulse"), intOrNull("onePulse"), intOrNull("threePulse")), optBoolean("dizzy"),
        pressureOrNull("lying"), pressureOrNull("one"), pressureOrNull("three"),
    )

    private fun StandTest.Pressure.text() = "$systolic/$diastolic"

    private fun JSONObject.pressureOrNull(key: String): StandTest.Pressure? =
        if (has(key)) getString(key).split('/').let { StandTest.Pressure(it[0].toInt(), it[1].toInt()) } else null

    /** Whether somebody else taps the time of whoever stands on one leg, as it was chosen last. Null before anybody did. */
    val tapped: (Context) -> Boolean? = file.kept { root -> if (root.has(TAPPED)) root.optBoolean(TAPPED) else null }

    fun setTapped(context: Context, tapped: Boolean) = file.edit(context) { it.put(TAPPED, tapped) }

    fun save(context: Context, tried: OneLegTry) = file.edit(context) { it.put(BALANCE, JSONArray(it.others(BALANCE, setOf(tried.at)) + tried.entry())) }

    fun save(context: Context, walk: WalkDone) = file.edit(context) { it.put(WALKS, JSONArray(it.others(WALKS, setOf(walk.at)) + walk.entry())) }

    /** Makes the walk begun [at] another. One that was deleted meanwhile doesn't come back. */
    fun change(context: Context, at: Long, change: (WalkDone) -> WalkDone) {
        if (walks(context).none { it.at == at }) return
        file.edit(context) { root ->
            val now = root.objects(WALKS) { it.walk() }.firstOrNull { it.at == at } ?: return@edit
            root.put(WALKS, JSONArray(root.others(WALKS, setOf(at)) + change(now).entry()))
        }
    }

    /** Those that were begun at one of these seconds. */
    fun deleteTries(context: Context, begun: Set<Long>) = file.edit(context) { it.put(BALANCE, JSONArray(it.others(BALANCE, begun))) }

    fun deleteWalk(context: Context, at: Long) = file.edit(context) { it.put(WALKS, JSONArray(it.others(WALKS, setOf(at)))) }

    /** Every other entry as it is in the file, also the ones this version can't read. */
    private fun JSONObject.others(key: String, begun: Set<Long>): List<JSONObject> {
        val these = begun.map(Long::toString)
        return objects(key) { o -> o.takeIf { it.optString(ID) !in these } }
    }

    private fun OneLegTry.entry() = JSONObject().put(ID, at.toString()).put("at", at)
        .put("eyes", eyes.name).put("leg", leg.name).put("seconds", seconds).putOpt("sway", sway)

    private fun JSONObject.tried() = OneLegTry(
        getLong("at"), OneLegStand.Eyes.valueOf(getString("eyes")), OneLegStand.Leg.valueOf(getString("leg")), getDouble("seconds"), doubleOrNull("sway"),
    )

    private fun WalkDone.entry() = JSONObject().put(ID, at.toString()).put("at", at)
        .put("metres", walked.metres).put("minutes", JSONArray(walked.minutes)).putOpt("stops", walked.stops).putOpt("stopped", walked.stoppedS).putOpt("hilly", walked.hilly)
        .put("grade", walked.quality.grade.name).put("used", walked.quality.used).put("coverage", walked.quality.coveragePercent)
        .putOpt("before", body.before).putOpt("end", body.end).putOpt("highest", body.highest)
        .putOpt("drop", body.drop?.bpm).putOpt("dropExact", body.drop?.exact).putOpt("steps", body.steps)
        .putOpt("length", course?.lengthM).putOpt("lengths", course?.lengths).putOpt("effort", effort)

    private fun JSONObject.walk() = WalkDone(
        at = getLong("at"),
        walked = Walked(
            metres = getDouble("metres"),
            minutes = getJSONArray("minutes").let { each -> List(each.length(), each::getDouble) },
            stops = intOrNull("stops"),
            stoppedS = intOrNull("stopped"),
            hilly = if (has("hilly")) getBoolean("hilly") else null,
            quality = MetricQuality(MetricQuality.Grade.valueOf(getString("grade")), getInt("used"), getInt("coverage")),
        ),
        body = WalkBody.Told(
            before = intOrNull("before"),
            end = intOrNull("end"),
            highest = intOrNull("highest"),
            drop = intOrNull("drop")?.let { HeartRateRecovery.Drop(it, getBoolean("dropExact")) },
            steps = intOrNull("steps"),
        ),
        course = doubleOrNull("length")?.let { WalkDone.Course(it, getInt("lengths")) },
        effort = intOrNull("effort"),
    )

    private fun JSONObject.doubleOrNull(key: String): Double? = if (has(key)) getDouble(key) else null
}
