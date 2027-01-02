package club.touchtech.openmemeband.protocol.mifitness

import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/** Teste de prova da caça a erros #5 (sem alterar código do app). */
class CacaBugsMiFitnessExportTest {
    private fun read(table: MiFitnessExport.Table, csv: String): List<ExportRecord> {
        val out = ArrayList<ExportRecord>()
        MiFitnessExport.read(table, csv.trimIndent().byteInputStream(), 1_767_400_000L, MiFitnessExport.Stats()) { out += it }
        return out
    }

    @Test
    fun erro5_miFitnessExportAceitaSpo2EFrequenciaCardiacaImpossiveisEmResumoETreino() {
        val fitness = read(
            MiFitnessExport.Table.FITNESS_DATA,
            """
            Uid,Sid,Key,Time,Value,UpdateTime
            100,200,resting_heart_rate,1767225600,"{""date_time"":1767225600,""bpm"":400}",1767258000
            100,200,spo2,1767254700,"{""time"":1767254700,""spo2"":255}",1767258000
            """,
        )
        assertTrue(fitness.isEmpty())

        val daily = read(
            MiFitnessExport.Table.DAILY,
            """
            Uid,Sid,Tag,Key,Time,Value,UpdateTime
            100,200,daily_report,heart_rate,1767222000,"{""avg_hr"":5,""min_hr"":5,""max_hr"":400,""avg_rhr"":300}",1767308400
            100,200,daily_report,spo2,1767222000,"{""avg_spo2"":255,""min_spo2"":10,""max_spo2"":150}",1767308400
            """,
        )
        val workouts = read(
            MiFitnessExport.Table.WORKOUTS,
            """
            Uid,Sid,Key,Time,Category,Value,UpdateTime
            100,200,outdoor_running,1767276000,running,"{""time"":1767276000,""start_time"":1767276000,""end_time"":1767278100,""duration"":2100,""distance"":5000,""calories"":300,""avg_hrm"":350,""max_hrm"":500,""min_hrm"":5}",1767278500
            """,
        )
        val dailyHr = daily.filterIsInstance<ExportRecord.Daily>().firstOrNull { it.restingHr != null || it.maxHr != null }
        val dailySpo2 = daily.filterIsInstance<ExportRecord.Daily>().firstOrNull { it.avgSpo2 != null }
        val workout = workouts.filterIsInstance<ExportRecord.Workout>().firstOrNull()
        if (dailyHr?.restingHr == 300 || dailySpo2?.avgSpo2 == 255 || workout?.avgHr == 350) {
            fail(
                "MiFitnessExport rejeita bpm=400 e spo2=255 em FITNESS_DATA, mas aceitou valores impossiveis em DAILY (restingHr=${dailyHr?.restingHr}, maxHr=${dailyHr?.maxHr}, avgSpo2=${dailySpo2?.avgSpo2}, maxSpo2=${dailySpo2?.maxSpo2}) e WORKOUTS (avgHr=${workout?.avgHr}, maxHr=${workout?.maxHr}, minHr=${workout?.minHr})",
            )
        }
    }
}
