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
}
