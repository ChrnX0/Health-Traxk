package club.touchtech.openmemeband.health

import android.content.Context
import android.database.Cursor
import android.util.JsonWriter
import club.touchtech.openmemeband.protocol.activity.BandAlertKind
import club.touchtech.openmemeband.protocol.activity.BandUse
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.WorkoutField
import club.touchtech.openmemeband.protocol.sound.HeardMinute
import club.touchtech.openmemeband.protocol.sound.HeardSound
import club.touchtech.openmemeband.protocol.sound.SoundKind
import java.io.File
import java.io.Writer
import java.time.Instant
import java.time.LocalDate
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
 *
 * The tables go out as they were recorded, and a day there is in pieces: a summary that can be hours old, minutes that go past it, a night
 * the user gave other hours. [DAYS] has each day as the app shows it, so that nobody has to put them together to get the number of the screen.
 */
object HealthDataExport {
    /** The sheet with each day as its pages show it ([DayShown]). */
    internal const val DAYS = "days_as_shown"

    /** A column that no table has, worked out for each row. */
    private class Extra(val name: String, val of: (Cursor) -> Any?)

    /**
     * Table, the column holding the row's time, the column holding its zone offset, what each row gets beside its own columns, and the order
     * of the rows where that of the table's key isn't by time. With [day], the time is a whole day, in days since 1970.
     */
    private class Table(
        val name: String,
        val time: String,
        val zone: String?,
        val extras: (HealthStore) -> List<Extra> = { emptyList() },
        val order: List<String>? = null,
        val day: Boolean = false,
    )

    /** The readable name of the number stored in [column], in a "<column>_name" column. */
    private fun named(column: String, label: (Int) -> String?): (HealthStore) -> List<Extra> =
        { listOf(Extra("${column}_name") { c -> c.getColumnIndexOrThrow(column).takeUnless(c::isNull)?.let { label(c.getInt(it)) } }) }

    /** What the user made of a sleep: other hours, a nap that was a night, or nothing at all. The row itself stays as the band sent it. */
    private fun corrections(store: HealthStore): List<Extra> {
        val shown = (store.sleeps(0, Long.MAX_VALUE) + store.hiddenSleeps()).associateBy { it.recordedStart }
        fun extra(name: String, of: (HealthStore.Sleep) -> Any?) = Extra(name) { c -> shown[c.getLong(c.getColumnIndexOrThrow("start"))]?.let(of) }
        return listOf(
            extra("corrected_start") { it.start.takeIf { _ -> it.recorded != null } },
            extra("corrected_end") { it.end.takeIf { _ -> it.recorded != null } },
            extra("corrected_kind") { it.mark?.name?.lowercase() },
        )
    }

    /** The day that a night of the CPAP began on, beside its number. */
    private fun evening(@Suppress("unused") store: HealthStore): List<Extra> =
        listOf(Extra("evening_date") { c -> LocalDate.ofEpochDay(c.getLong(c.getColumnIndexOrThrow("evening"))).toString() })

    /** What was heard in a minute, counted: the way it is kept, only the app reads it. */
    private fun heardSounds(): List<Extra> {
        fun extra(name: String, of: (List<HeardSound>) -> Any?) = Extra(name) { c -> of(HeardMinute.sounds(c.getString(c.getColumnIndexOrThrow("sounds")))) }
        fun count(name: String, kind: SoundKind) = extra(name) { sounds -> sounds.count { it.kind == kind } }
        return listOf(
            count("snores", SoundKind.SNORE), count("coughs", SoundKind.COUGH), count("voices", SoundKind.VOICE), count("noises", SoundKind.NOISE),
            extra("noise_names") { sounds -> sounds.mapNotNull { it.source?.name?.lowercase() }.distinct().joinToString(" ") },
        )
    }

    private val TABLES = listOf(
        Table("summaries", "ts", "tz"),
        Table("minutes", "ts", "tz"),
        Table("manual", "ts", null, named("kind") { ManualKind.entries.getOrNull(it)?.name?.lowercase() }),
        Table("sleep", "start", "tz", ::corrections),
        Table("sleep_stages", "start", null, named("stage") { SleepStage.entries.getOrNull(it)?.name?.lowercase() }),
        Table("workouts", "start", "tz"),
        Table("workout_fields", "workout", null, named("field") { WorkoutField.of(it)?.key }),
        Table("workout_samples", "ts", null),
        Table("route", "ts", null),
        Table("vo2max", "ts", null),
        Table("hrv", "start", "tz"),
        Table("breathing", "start", "tz"),
        Table("sleep_motion", "start", "tz"),
        Table("band_alerts", "start", "tz", named("kind") { BandAlertKind.entries.getOrNull(it)?.name?.lowercase() }, listOf("start", "kind", "band")),
        // Band by band, each by time: to put years of lines in another order, the database would sort them all for each piece it hands over.
        Table("band_usage", "at", null, { listOf(Extra("what") { BandUse.word(it.usageLine()) }) }),
        Table("cpap_nights", "evening", null, day = true),
        Table("cpap_events", "start", null, ::evening),
        Table("cpap_days", "evening", null, day = true),
        Table("cpap_minutes", "ts", null, ::evening),
        Table("cpap_settings", "applied", null),
        Table("body_readings", "at", "tz"),
        Table("pressure_readings", "at", "tz"),
        Table("sound_nights", "start", "tz", named("ended") { ListeningEnd.of(it).name.lowercase() }),
        Table("sound_minutes", "at", null, { heardSounds() }),
    )

    private val iso = DateTimeFormatter.ISO_OFFSET_DATE_TIME

    /** [counted] is what the band has said of today since the last sync, as the screens have it. */
    suspend fun shareCsv(context: Context, store: HealthStore, counted: Map<LocalDate, Counted>) {
        val file = withContext(Dispatchers.IO) {
            RouteExport.sharedFile(context, "health-traxk-health-csv.zip") { writeCsv(store, it, counted) }
        }
        RouteExport.shareFile(context, file, "application/zip")
    }

    /** One CSV file for each table, and one with the days, all in [zip]. */
    internal fun writeCsv(store: HealthStore, zip: File, counted: Map<LocalDate, Counted> = emptyMap()) {
        val localZone = ZoneId.systemDefault()
        ZipOutputStream(zip.outputStream().buffered()).use { out ->
            fun sheet(name: String, write: Writer.() -> Unit) {
                out.putNextEntry(ZipEntry("$name.csv"))
                out.writer(Charsets.UTF_8).apply(write).flush()
                out.closeEntry()
            }
            sheet(DAYS) {
                line(DayShown.COLUMNS.map { it.first })
                store.daysShown(localZone, counted).forEach { day -> line(DayShown.COLUMNS.map { (_, value) -> value(day)?.toString().orEmpty() }) }
            }
            TABLES.forEach { t ->
                val extras = t.extras(store)
                sheet(t.name) {
                    store.dump(t.name, t.order, header = { columns -> line(listOf("local_time") + columns.toList() + extras.map { it.name }) }) { c ->
                        line(listOf(t.localTime(c, localZone).orEmpty()) + (0 until c.columnCount).map { c.cell(it) } + extras.map { it.of(c)?.toString().orEmpty() })
                    }
                }
            }
        }
    }

    suspend fun shareJson(context: Context, store: HealthStore, counted: Map<LocalDate, Counted>) {
        val file = withContext(Dispatchers.IO) {
            val exportContext = currentCoroutineContext()
            val file = File.createTempFile("health-traxk-", ".json.zip", RouteExport.sharedDir(context))
            var completed = false
            try {
                writeJson(store, file, counted) { exportContext.ensureActive() }
                completed = true
                file
            } finally {
                if (!completed) file.delete()
            }
        }
        RouteExport.shareFile(context, file, "application/zip")
    }

    /**
     * The same as [writeCsv] in one JSON file, also in a [zip]: a year is over 200 MB of text, most of it the same names in every minute.
     * [each] runs before every row, to stop a long one.
     */
    internal fun writeJson(store: HealthStore, zip: File, counted: Map<LocalDate, Counted> = emptyMap(), each: () -> Unit = {}) {
        val localZone = ZoneId.systemDefault()
        val out = ZipOutputStream(zip.outputStream().buffered()).apply { putNextEntry(ZipEntry("health-traxk-health.json")) }
        JsonWriter(out.bufferedWriter(Charsets.UTF_8)).use { json ->
            fun put(name: String, value: Any?) {
                json.name(name)
                when (value) {
                    is Double -> if (value.isFinite()) json.value(value) else json.nullValue()
                    is Number -> json.value(value.toLong())
                    is String -> json.value(value)
                    else -> json.nullValue()
                }
            }
            json.beginObject()
            json.name("schema_version").value(1L)
            json.name("exported_at").value(Instant.now().toString())
            json.name("fallback_zone").value(localZone.id)
            json.name("tables").beginObject()
            json.name(DAYS).beginArray()
            store.daysShown(localZone, counted).forEach { day ->
                each()
                json.beginObject()
                DayShown.COLUMNS.forEach { (name, value) -> put(name, value(day)) }
                json.endObject()
            }
            json.endArray()
            TABLES.forEach { table ->
                val extras = table.extras(store)
                json.name(table.name).beginArray()
                store.dump(table.name, table.order, header = {}) { cursor ->
                    each()
                    json.beginObject()
                    put("local_time", table.localTime(cursor, localZone))
                    for (i in 0 until cursor.columnCount) {
                        put(
                            cursor.getColumnName(i),
                            when (cursor.getType(i)) {
                                Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(i)
                                Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(i)
                                Cursor.FIELD_TYPE_STRING -> cursor.getString(i)
                                else -> null
                            },
                        )
                    }
                    extras.forEach { put(it.name, it.of(cursor)) }
                    json.endObject()
                }
                json.endArray()
            }
            json.endObject()
            json.endObject()
        }
    }

    /** Nothing for a row whose time nobody told. */
    private fun Table.localTime(cursor: Cursor, localZone: ZoneId): String? {
        val told = cursor.long(cursor.getColumnIndexOrThrow(time)) ?: return null
        if (day) return LocalDate.ofEpochDay(told).toString()
        val at = Instant.ofEpochSecond(told)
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
