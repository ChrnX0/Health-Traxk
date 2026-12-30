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

    // Grows by the day, and every comparison of nights asks for it.
    private val seenAlarms = file.kept { root -> root.objects(ALARMS) { Evenings.Alarm(it.getLong("at"), it.getLong("phone"), it.getLong("band")) } }
    private val seenReminders = file.kept { root -> root.objects(REMINDER) { Evenings.Reminder(it.getLong("at"), it.getBoolean("on")) } }

    fun alarms(context: Context): List<Evenings.Alarm> = seenAlarms(context)

    fun reminders(context: Context): List<Evenings.Reminder> = seenReminders(context)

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

    /** What was seen in [times] goes, with the sleep of those days. */
    @Synchronized
    fun deleteRange(context: Context, times: LongRange) {
        if (alarms(context).none { it.at in times } && reminders(context).none { it.at in times }) return
        file.edit(context) { root ->
            listOf(ALARMS, REMINDER).forEach { list -> root.put(list, JSONArray(root.objects(list) { it }.filterNot { it.optLong("at") in times })) }
        }
        // A copy set aside before may hold them too.
        file.forgetDamaged(context)
    }

    private fun add(context: Context, list: String, at: Long, entry: JSONObject) = file.edit(context) { root ->
        val all = root.objects(list) { it }.filterNot { it.optLong("at") == entry.getLong("at") }
        val (old, recent) = all.partition { it.optLong("at") < at - KEPT }
        // The reminder is only written when it changes: the last of the old ones says how it was since then.
        val baseline = if (list == REMINDER) listOfNotNull(old.lastOrNull()) else emptyList()
        root.put(list, JSONArray(baseline + recent + entry))
    }
}
