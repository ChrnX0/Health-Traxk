package club.touchtech.openmemeband.health

import android.content.Context
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Exports one selected session. The Android share sheet decides the destination. */
internal object SleepReportExport {
    suspend fun share(context: Context, store: HealthStore, sleep: HealthStore.Sleep) {
        val report = report(store, sleep)
        val file = withContext(Dispatchers.IO) {
            File(RouteExport.sharedDir(context), "health-traxk-sleep.json").apply { writeText(report) }
        }
        RouteExport.shareFile(context, file, "application/json")
    }

    suspend fun report(store: HealthStore, sleep: HealthStore.Sleep): String =
        withContext(Dispatchers.IO) {
            val zone = ZoneOffset.ofTotalSeconds(sleep.tz)
            val stages = store.stages(sleep.start)
            val score = SleepScores.of(store, sleep, stages)
            val minutes = listOfNotNull(sleep.deepMin, sleep.lightMin, sleep.remMin)
            JSONObject()
                .put("schema", "health-traxk/sleep/v1")
                .put("source", if (sleep.imported) "mi_fitness_import" else "band_sync")
                .put("band_file_subtype", if (sleep.imported) JSONObject.NULL else sleep.source)
                .put("start", Instant.ofEpochSecond(sleep.start).atOffset(zone).toString())
                .put("end", Instant.ofEpochSecond(sleep.end).atOffset(zone).toString())
                .put("nap", sleep.nap)
                .put("session_minutes", (sleep.end - sleep.start) / 60)
                .put("reported_stage_minutes_sum", minutes.takeIf { it.isNotEmpty() }?.sum() ?: JSONObject.NULL)
                .put("deep_minutes", sleep.deepMin ?: JSONObject.NULL)
                .put("light_minutes", sleep.lightMin ?: JSONObject.NULL)
                .put("rem_minutes", sleep.remMin ?: JSONObject.NULL)
                .put("awake_minutes", sleep.awakeMin ?: JSONObject.NULL)
                .put("mean_heart_rate_bpm", sleep.avgHr ?: JSONObject.NULL)
                .put("mean_spo2_percent", sleep.avgSpo2 ?: JSONObject.NULL)
                .put("hrv_rmssd_ms_from_band_rr", store.hrvFor(sleep.start, sleep.end) ?: JSONObject.NULL)
                .put("score", score?.value ?: JSONObject.NULL)
                .put("score_source", when {
                    score == null -> JSONObject.NULL
                    score.estimated -> "health_traxk_estimate"
                    sleep.imported -> "mi_fitness_import"
                    else -> "band"
                })
                .put("stages", JSONArray(stages.map {
                    JSONObject()
                        .put("start", Instant.ofEpochSecond(it.start).atOffset(zone).toString())
                        .put("end", Instant.ofEpochSecond(it.end).atOffset(zone).toString())
                        .put("stage", it.stage.name.lowercase())
                }))
                .put("interpretation", "Null means unavailable. Stage totals may be partial. Session duration is not necessarily time asleep.")
                .toString(2)
        }

    /** Removes the civil dates and times while preserving each stage's offset and duration. */
    fun withoutDates(report: String): String {
        val payload = JSONObject(report)
        val origin = java.time.OffsetDateTime.parse(payload.getString("start")).toInstant().epochSecond
        fun stripDates(record: JSONObject) {
            for (key in listOf("start", "end")) {
                val at = java.time.OffsetDateTime.parse(record.getString(key)).toInstant().epochSecond
                record.remove(key)
                record.put("${key}_offset_seconds", at - origin)
            }
        }
        stripDates(payload)
        val stages = payload.getJSONArray("stages")
        for (index in 0 until stages.length()) stripDates(stages.getJSONObject(index))
        return payload.put("schema", "health-traxk/sleep-relative/v1").toString(2)
    }

    /** Removes device/import source metadata while preserving measurements and stage timings. */
    fun stripMetadata(report: String): String {
        val payload = JSONObject(report)
        payload.remove("source")
        payload.remove("band_file_subtype")
        payload.remove("score_source")
        return payload.toString(2)
    }

    /** Groups of fields the user can leave out before sending (idea 049). */
    enum class Category(val keys: List<String>) {
        HEART_RATE(listOf("mean_heart_rate_bpm")),
        HRV(listOf("hrv_rmssd_ms_from_band_rr")),
        OXYGEN(listOf("mean_spo2_percent")),
        SCORE(listOf("score", "score_source")),
        STAGES(listOf("reported_stage_minutes_sum", "deep_minutes", "light_minutes", "rem_minutes", "awake_minutes", "stages")),
    }

    /** Drops [categories] from the report. Run it after [withoutDates], which needs the stages. */
    fun without(report: String, categories: Set<Category>): String {
        if (categories.isEmpty()) return report
        val payload = JSONObject(report)
        categories.flatMap { it.keys }.forEach(payload::remove)
        return payload.toString(2)
    }

    suspend fun shareWorkspace(context: Context, report: String) {
        val file = withContext(Dispatchers.IO) {
            File(RouteExport.sharedDir(context), "health-traxk-sono.md").apply {
                writeText(
                    "# Health-Traxk · relatório de sono\n\n" +
                        "Analise as medições e descreva os limites do registro. Preserve lacunas e diferencie estimativas.\n\n" +
                        "```json\n$report\n```\n",
                )
            }
        }
        RouteExport.shareFile(context, file, "text/markdown")
    }
}
