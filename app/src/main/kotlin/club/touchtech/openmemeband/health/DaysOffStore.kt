package club.touchtech.openmemeband.health

import android.content.Context
import android.content.res.Resources
import club.touchtech.openmemeband.protocol.activity.BrazilHoliday
import club.touchtech.openmemeband.protocol.activity.MarkedDays
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import java.time.LocalDate
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * The days off that the week of [WorkWeekStore] doesn't tell: holidays, and dates the user marked (`files/days_off.json`, in backups).
 * The band's alarms for working days and for days off go by them.
 */
internal object DaysOffStore {
    /** Dates the user marked, off or worked. [name] may be empty. */
    data class Own(val id: String, val name: String, val days: MarkedDays)

    private const val HOLIDAYS = "holidays"
    private const val OWN = "own"
    private const val ON_BAND = "onBand"
    private val file = JsonFile("days_off.json")
    val changes: StateFlow<Long> = file.changes

    /** In Brazil the national ones until the user says otherwise; elsewhere, and for the optional ones, only what was chosen. */
    fun holidays(context: Context): Set<BrazilHoliday> {
        val chosen = file.read(context).optJSONObject(HOLIDAYS) ?: JSONObject()
        // The system's own languages: the one picked for this app says nothing about where the phone is used.
        val brazil = Resources.getSystem().configuration.locales[0].country == "BR"
        return BrazilHoliday.entries.filter { chosen.optBoolean(it.name, it.national && brazil) }.toSet()
    }

    fun setHoliday(context: Context, holiday: BrazilHoliday, off: Boolean) = file.edit(context) { root ->
        root.put(HOLIDAYS, (root.optJSONObject(HOLIDAYS) ?: JSONObject()).put(holiday.name, off))
    }

    /** By their first date. */
    fun own(context: Context): List<Own> = file.read(context).objects(OWN) { o ->
        val days = MarkedDays(LocalDate.ofEpochDay(o.getLong("from")), LocalDate.ofEpochDay(o.getLong("to")), o.getBoolean("works"), o.getBoolean("yearly"))
        Own(o.getString("id"), o.optString("name"), days)
    }.sortedBy { it.days.from }

    fun save(context: Context, own: Own) = file.edit(context) { root ->
        val entry = JSONObject().put("id", own.id).put("name", own.name).put("from", own.days.from.toEpochDay()).put("to", own.days.to.toEpochDay())
            .put("works", own.days.works).put("yearly", own.days.everyYear)
        root.put(OWN, JSONArray(root.others(own.id) + entry))
    }

    fun delete(context: Context, id: String) = file.edit(context) { root -> root.put(OWN, JSONArray(root.others(id))) }

    private fun JSONObject.others(id: String) = objects(OWN) { it }.filter { it.optString("id") != id }

    fun calendar(context: Context): WorkCalendar = WorkCalendar(WorkWeekStore.free(context), holidays(context), own(context).map { it.days })

    /** Whether the band is told. Until it is, its week is Monday to Friday, holidays included. */
    fun onBand(context: Context): Boolean = file.read(context).optBoolean(ON_BAND)

    fun setOnBand(context: Context, on: Boolean) = file.edit(context) { it.put(ON_BAND, on) }

    /** The user turned that off themselves. */
    fun declined(context: Context): Boolean = file.read(context).has(ON_BAND) && !onBand(context)

    /** The user made an alarm that goes by these days: the band is told, unless [declined]. */
    fun wanted(context: Context) {
        if (!declined(context)) setOnBand(context, true)
    }
}
