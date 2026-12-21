package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.TrainingPlan
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Planned training sessions and weekly goals (`files/training_plan.json`, in backups). */
internal object TrainingPlanStore {
    private val file = JsonFile("training_plan.json")
    val changes: StateFlow<Long> = file.changes

    fun sessions(context: Context): List<TrainingPlan.Session> = file.read(context).objects("sessions", ::session)

    fun goals(context: Context): TrainingPlan.Goals = file.read(context).let { TrainingPlan.Goals(it.intOrNull("weeklyMinutes"), it.intOrNull("restDays")) }

    fun setGoals(context: Context, goals: TrainingPlan.Goals) = file.edit(context) {
        it.put("weeklyMinutes", goals.weeklyMinutes ?: JSONObject.NULL).put("restDays", goals.restDays ?: JSONObject.NULL)
    }

    /** Adds [sessions], replacing those with the same id. */
    fun save(context: Context, sessions: List<TrainingPlan.Session>) = file.edit(context) { root ->
        val ids = sessions.map { it.id }.toSet()
        root.put("sessions", JSONArray(root.others(ids) + sessions.map(::json)))
    }

    fun delete(context: Context, id: String) = file.edit(context) { it.put("sessions", JSONArray(it.others(setOf(id)))) }

    /** The stored entries except [ids], as they are: one this version can't read isn't lost by saving another. */
    private fun JSONObject.others(ids: Set<String>): List<JSONObject> {
        val array = optJSONArray("sessions") ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }.filter { it.optString("id") !in ids }
    }

    private fun session(o: JSONObject) = TrainingPlan.Session(
        id = o.getString("id"),
        day = o.getLong("day"),
        minuteOfDay = o.intOrNull("minuteOfDay"),
        sport = o.getInt("sport"),
        minutes = o.intOrNull("minutes"),
        distanceM = o.intOrNull("distanceM"),
        note = o.optString("note"),
        status = TrainingPlan.Status.valueOf(o.getString("status")),
        workout = o.longOrNull("workout"),
    )

    private fun json(s: TrainingPlan.Session): JSONObject = JSONObject()
        .put("id", s.id)
        .put("day", s.day)
        .putOpt("minuteOfDay", s.minuteOfDay)
        .put("sport", s.sport)
        .putOpt("minutes", s.minutes)
        .putOpt("distanceM", s.distanceM)
        .put("note", s.note)
        .put("status", s.status.name)
        .putOpt("workout", s.workout)
}
