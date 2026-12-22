package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.JsonFile
import club.touchtech.openmemeband.health.objects
import club.touchtech.openmemeband.protocol.cycle.CycleSettings
import club.touchtech.openmemeband.protocol.cycle.Period
import java.io.File
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject

/** Where [CycleData] is kept (`files/cycle.json`). One entry that can't be read never costs the others. */
internal object CycleFile {
    private const val NAME = "cycle.json"
    private val file = JsonFile(NAME)

    fun load(context: Context): CycleData {
        val o = file.read(context)
        return CycleData(
            enabled = o.optBoolean("enabled"),
            periods = o.objects("periods") { p ->
                Period(
                    start = LocalDate.parse(p.getString("start")),
                    end = p.optString("end").takeIf { it.isNotEmpty() }?.let(LocalDate::parse),
                    updated = p.optLong("updated"),
                )
            }.sortedBy { it.start },
            settings = CycleSettings(
                periodDays = o.optInt("periodDays", CycleSettings.DEFAULT_PERIOD_DAYS).coerceIn(CycleSettings.PERIOD_RANGE),
                cycleDays = o.optInt("cycleDays", CycleSettings.DEFAULT_CYCLE_DAYS).coerceIn(CycleSettings.CYCLE_RANGE),
                predictions = o.optBoolean("predictions", true),
            ),
            bandReminders = o.optBoolean("bandReminders"),
            modified = o.optLong("modified"),
        )
    }

    fun save(context: Context, d: CycleData) {
        // Erasing everything leaves nothing behind, not even a copy set aside earlier.
        if (d == CycleData()) {
            listOf(NAME, "$NAME.bak", "$NAME.damaged").forEach { File(context.filesDir, it).delete() }
            return
        }
        val periods = JSONArray()
        d.periods.forEach { p ->
            periods.put(JSONObject().put("start", p.start.toString()).apply { p.end?.let { put("end", it.toString()) } }.put("updated", p.updated))
        }
        runCatching {
            file.edit(context) { root ->
                root.put("enabled", d.enabled)
                    .put("periods", periods)
                    .put("periodDays", d.settings.periodDays)
                    .put("cycleDays", d.settings.cycleDays)
                    .put("predictions", d.settings.predictions)
                    .put("bandReminders", d.bandReminders)
                    .put("modified", d.modified)
            }
        }.onFailure { LogBook.w("Saving cycle data failed (${it.javaClass.simpleName})") }
    }
}
