package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.protocol.activity.LifeModes
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Days lived sick, travelling or on shifts, and what each changed (`files/life_modes.json`, in backups). */
internal object LifeModeStore {
    private const val PERIODS = "periods"
    private val file = JsonFile("life_modes.json")
    val changes: StateFlow<Long> = file.changes

    /** Oldest first. */
    fun periods(context: Context): List<LifeModes.Period> = file.read(context).objects(PERIODS) { o ->
        val alarms = o.optJSONArray("alarms") ?: JSONArray()
        LifeModes.Period(
            o.getString("id"), LifeMode.valueOf(o.getString("mode")), o.getLong("from"), o.getLong("to"), o.optBoolean("silence"),
            (0 until alarms.length()).map { alarms.getInt(it) }, o.optBoolean("sensors"), o.optBoolean("reminded"),
            o.optString("since").takeIf { it.isNotEmpty() }?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() },
        )
    }

    fun save(context: Context, p: LifeModes.Period) = file.edit(context) { root ->
        val entry = JSONObject().put("id", p.id).put("mode", p.mode.name).put("from", p.from).put("to", p.to).put("silence", p.silence)
            .put("alarms", JSONArray(p.alarms)).put("sensors", p.sensors).put("reminded", p.reminded).put("since", p.since?.toString())
        val all = root.objects(PERIODS) { it }
        val at = all.indexOfFirst { it.optString("id") == p.id }
        root.put(PERIODS, JSONArray(if (at < 0) all + entry else all.toMutableList().apply { set(at, entry) }))
    }

    /** Whether a mode holds app notifications back now. */
    fun silences(context: Context): Boolean = LifeModes.active(periods(context), LocalDate.now().toEpochDay())?.silence == true

    /** Each day's modes as the diary's own words, so the discoveries know those days without the user writing them down. */
    fun factors(context: Context): Map<Long, Set<String>> = LifeModes.days(periods(context), LocalDate.now().toEpochDay())
        .mapValues { (_, modes) -> modes.map { factor(it).key }.toSet() }

    private fun factor(mode: LifeMode) = when (mode) {
        LifeMode.SICK -> SleepDiaryStore.Factor.ILLNESS
        LifeMode.TRAVEL -> SleepDiaryStore.Factor.TRAVEL
        LifeMode.SHIFT -> SleepDiaryStore.Factor.SHIFT_WORK
    }
}
