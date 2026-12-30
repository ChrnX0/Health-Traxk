package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.Evenings
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the app saw of the evenings (`files/evenings.json`, in backups): the next alarm of the phone and of the band, and whether the bedtime
 * reminder was on. Nothing keeps either for the past, so the comparisons of nights go by what was written here.
 */
internal object EveningsStore {
    private const val ALARMS = "alarms"
    private const val REMINDER = "reminder"

    /** A little more than two years, which is as far back as two months are held against each other. */
    private const val KEPT = 800 * 86_400L
    private val file = JsonFile("evenings.json")
    val changes: StateFlow<Long> = file.changes

    fun alarms(context: Context): List<Evenings.Alarm> =
        file.read(context).objects(ALARMS) { Evenings.Alarm(it.getLong("at"), it.getLong("phone"), it.getLong("band")) }

    fun reminders(context: Context): List<Evenings.Reminder> =
        file.read(context).objects(REMINDER) { Evenings.Reminder(it.getLong("at"), it.getBoolean("on")) }

    @Synchronized
    fun look(context: Context, look: Evenings.Alarm) {
        if (!Evenings.worthKeeping(alarms(context).lastOrNull(), look)) return
        add(context, ALARMS, look.at, JSONObject().put("at", look.at).put("phone", look.phone).put("band", look.band))
    }

    /** Only a change is written: the reminder stays as it was until the next one. */
    @Synchronized
    fun reminder(context: Context, on: Boolean, at: Long) {
        if (reminders(context).lastOrNull()?.on == on) return
        add(context, REMINDER, at, JSONObject().put("at", at).put("on", on))
    }

    private fun add(context: Context, list: String, at: Long, entry: JSONObject) = file.edit(context) { root ->
        val kept = root.objects(list) { it }.filter { it.optLong("at") >= at - KEPT }
        root.put(list, JSONArray(kept.filterNot { it.optLong("at") == entry.getLong("at") } + entry))
    }
}
