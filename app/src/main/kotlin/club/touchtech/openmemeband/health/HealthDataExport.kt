package club.touchtech.openmemeband.health

import android.content.Context
import android.database.Cursor
import android.util.JsonWriter
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.WorkoutField
import java.io.File
import java.io.FileOutputStream
import java.io.Writer
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Shares the derived health tables as CSV or JSON. Raw band files and credentials are excluded.
 */
object HealthDataExport {
    /**
     * Table, sort order, the column holding the row's time, the column holding its zone offset, and an
     * optional column whose stored number gets a readable name in an extra "<column>_name" column.
     */
    private data class Table(val name: String, val order: String, val time: String, val zone: String?, val named: Pair<String, (Int) -> String>? = null)

    private val TABLES = listOf(
        Table("summaries", "ts", "ts", "tz"),
        Table("minutes", "ts", "ts", "tz"),
        Table("manual", "ts", "ts", null, "kind" to { k: Int -> ManualKind.entries.getOrNull(k)?.name?.lowercase() ?: "" }),
        Table("sleep", "start", "start", "tz"),
        Table("sleep_stages", "session, start", "start", null, "stage" to { k: Int -> SleepStage.entries.getOrNull(k)?.name?.lowercase() ?: "" }),
        Table("workouts", "start", "start", "tz"),
        Table("workout_fields", "workout, field", "workout", null, "field" to { k: Int -> WorkoutField.of(k)?.key ?: "" }),
        Table("workout_samples", "workout, ts", "ts", null),
        Table("route", "workout, ts", "ts", null),
        Table("vo2max", "ts", "ts", null),
        Table("hrv", "start", "start", "tz"),
        Table("breathing", "start", "start", "tz"),
        Table("sleep_motion", "start", "start", "tz"),
    )

    private val iso = DateTimeFormatter.ISO_OFFSET_DATE_TIME

    suspend fun shareCsv(context: Context, store: HealthStore) {
        val file = withContext(Dispatchers.IO) {
            File(RouteExport.sharedDir(context), "health-traxk-health-csv.zip").also { writeCsv(store, it) }
        }
        RouteExport.shareFile(context, file, "application/zip")
    }

    /** One CSV file for each table, all in [zip]. */
    internal fun writeCsv(store: HealthStore, zip: File) {
        val localZone = ZoneId.systemDefault()
        ZipOutputStream(FileOutputStream(zip)).use { out ->
            TABLES.forEach { t ->
                out.putNextEntry(ZipEntry("${t.name}.csv"))
                val w = out.writer(Charsets.UTF_8)
                store.dump(
                    t.name,
                    t.order,
                    header = { columns -> w.line(listOf("local_time") + columns.toList() + listOfNotNull(t.named?.let { "${it.first}_name" })) },
                ) { c ->
                    val name = t.named?.let { (column, label) -> label(c.getInt(c.getColumnIndexOrThrow(column))) }
                    w.line(listOf(t.localTime(c, localZone)) + (0 until c.columnCount).map { c.cell(it) } + listOfNotNull(name))
                }
                w.flush()
                out.closeEntry()
            }
        }
    }

    suspend fun shareJson(context: Context, store: HealthStore) {
        val file = withContext(Dispatchers.IO) {
            val exportContext = currentCoroutineContext()
            val localZone = ZoneId.systemDefault()
            val directory = File(context.cacheDir, "shared").apply { mkdirs() }
            val file = File.createTempFile("health-traxk-", ".json", directory)
            var completed = false
            try {
                JsonWriter(file.bufferedWriter(Charsets.UTF_8)).use { json ->
                    json.beginObject()
                    json.name("schema_version").value(1L)
                    json.name("exported_at").value(Instant.now().toString())
                    json.name("fallback_zone").value(localZone.id)
                    json.name("tables").beginObject()
                    TABLES.forEach { table ->
                        json.name(table.name).beginArray()
                        store.dump(table.name, table.order, header = {}) { cursor ->
                            exportContext.ensureActive()
                            json.beginObject()
                            json.name("local_time").value(table.localTime(cursor, localZone))
                            for (i in 0 until cursor.columnCount) {
                                json.name(cursor.getColumnName(i))
                                when (cursor.getType(i)) {
                                    Cursor.FIELD_TYPE_INTEGER -> json.value(cursor.getLong(i))
                                    Cursor.FIELD_TYPE_FLOAT -> {
                                        val value = cursor.getDouble(i)
                                        if (value.isFinite()) json.value(value) else json.nullValue()
                                    }
                                    Cursor.FIELD_TYPE_STRING -> json.value(cursor.getString(i))
                                    else -> json.nullValue()
                                }
                            }
                            table.named?.let { (column, label) ->
                                val index = cursor.getColumnIndexOrThrow(column)
                                json.name("${column}_name")
                                if (cursor.isNull(index)) json.nullValue() else json.value(label(cursor.getInt(index)))
                            }
                            json.endObject()
                        }
                        json.endArray()
                    }
                    json.endObject()
                    json.endObject()
                }
                completed = true
                file
            } finally {
                if (!completed) file.delete()
            }
        }
        RouteExport.shareFile(context, file, "application/json")
    }

    private fun Table.localTime(cursor: Cursor, localZone: ZoneId): String {
        val at = Instant.ofEpochSecond(cursor.getLong(cursor.getColumnIndexOrThrow(time)))
        val offset = zone?.let { cursor.getColumnIndexOrThrow(it) }
            ?.takeUnless { cursor.isNull(it) }
            ?.let { cursor.getInt(it) }
        val local = if (offset != null) at.atOffset(ZoneOffset.ofTotalSeconds(offset))
        else at.atZone(localZone).toOffsetDateTime()
        return iso.format(local)
    }

    private fun Cursor.cell(i: Int): String = when (getType(i)) {
        Cursor.FIELD_TYPE_NULL -> ""
        Cursor.FIELD_TYPE_INTEGER -> getLong(i).toString()
        Cursor.FIELD_TYPE_FLOAT -> getDouble(i).toString()
        Cursor.FIELD_TYPE_BLOB -> ""
        else -> getString(i)
    }

    private fun Writer.line(cells: List<String>) {
        write(cells.joinToString(",") { if (it.any { ch -> ch == ',' || ch == '"' || ch == '\n' }) "\"" + it.replace("\"", "\"\"") + "\"" else it })
        write("\r\n")
    }
}
