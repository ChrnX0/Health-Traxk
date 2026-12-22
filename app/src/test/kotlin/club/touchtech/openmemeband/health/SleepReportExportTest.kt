package club.touchtech.openmemeband.health

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.json.JSONArray
import org.json.JSONObject

class SleepReportExportTest {
    @Test
    fun `withoutDates removes civil timestamps and preserves relative offsets`() {
        val raw = JSONObject()
            .put("schema", "health-traxk/sleep/v1")
            .put("start", "2026-12-18T23:00:00-03:00")
            .put("end", "2026-12-19T07:00:00-03:00")
            .put(
                "stages",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("start", "2026-12-18T23:00:00-03:00")
                            .put("end", "2026-12-19T00:30:00-03:00")
                            .put("stage", "light"),
                    )
                    .put(
                        JSONObject()
                            .put("start", "2026-12-19T00:30:00-03:00")
                            .put("end", "2026-12-19T02:00:00-03:00")
                            .put("stage", "deep"),
                    ),
            )
            .toString()

        val anonymized = JSONObject(SleepReportExport.withoutDates(raw))
        assertEquals("health-traxk/sleep-relative/v1", anonymized.getString("schema"))
        assertFalse(anonymized.has("start"))
        assertFalse(anonymized.has("end"))
        assertEquals(0L, anonymized.getLong("start_offset_seconds"))
        assertEquals(8 * 3600L, anonymized.getLong("end_offset_seconds"))

        val stages = anonymized.getJSONArray("stages")
        assertEquals(0L, stages.getJSONObject(0).getLong("start_offset_seconds"))
        assertEquals(5400L, stages.getJSONObject(0).getLong("end_offset_seconds"))
        assertEquals(5400L, stages.getJSONObject(1).getLong("start_offset_seconds"))
        assertEquals(10800L, stages.getJSONObject(1).getLong("end_offset_seconds"))
    }

    @Test
    fun `stripMetadata removes source fields and keeps measurements`() {
        val raw = JSONObject()
            .put("schema", "health-traxk/sleep/v1")
            .put("source", "band_sync")
            .put("band_file_subtype", 3)
            .put("score_source", "health_traxk_estimate")
            .put("deep_minutes", 90)
            .toString()

        val stripped = JSONObject(SleepReportExport.stripMetadata(raw))
        assertFalse(stripped.has("source"))
        assertFalse(stripped.has("band_file_subtype"))
        assertFalse(stripped.has("score_source"))
        assertEquals(90, stripped.getInt("deep_minutes"))
    }

    @Test
    fun `without drops only the chosen fields`() {
        val raw = JSONObject().put("mean_heart_rate_bpm", 52).put("score", 80).put("score_source", "band")
            .put("deep_minutes", 90).put("stages", JSONArray()).toString()

        val left = JSONObject(SleepReportExport.without(raw, setOf(SleepReportExport.Category.SCORE, SleepReportExport.Category.STAGES)))
        assertEquals(setOf("mean_heart_rate_bpm"), left.keys().asSequence().toSet())
        assertEquals(raw, SleepReportExport.without(raw, emptySet()))
    }
}
