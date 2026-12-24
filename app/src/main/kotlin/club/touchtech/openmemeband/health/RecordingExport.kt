package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.KeptRecording
import club.touchtech.openmemeband.protocol.activity.NightRecording
import club.touchtech.openmemeband.protocol.activity.StudyFile
import club.touchtech.openmemeband.protocol.activity.StudyFileId
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Takes the night recordings out of the app: each file as the band sent it, for whoever reads more in it than we do, and what the app reads
 * in it as tables. Health data, so only on the user's request. docs/protocol/spec-night-recording.md says what each column is.
 */
internal object RecordingExport {
    private const val MS_A_READING = 1000 / NightRecording.READINGS_A_SECOND

    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)
    private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSxxx", Locale.ROOT)

    /** Hands [nights] in one ZIP to the app the user picks. Only one is in memory at a time: there may be years of them. */
    suspend fun share(context: Context, nights: List<KeptRecording>) {
        val zip = withContext(Dispatchers.IO) {
            File(RouteExport.sharedDir(context), "health-traxk-nights.zip").also { zip ->
                write(nights.asSequence().onEach { ensureActive() }.mapNotNull { RecordingStore.file(context, it.key) }, zip)
            }
        }
        RouteExport.shareFile(context, zip, "application/zip")
    }

    /** A folder for each of [files] in [zip], named after when the recording began, by the clock of where the person was. */
    fun write(files: Sequence<StudyFile>, zip: File) {
        ZipOutputStream(FileOutputStream(zip)).use { out ->
            val folders = HashSet<String>()
            files.forEach { file ->
                val zone = file.id.zone()
                val name = STAMP.withZone(zone).format(Instant.ofEpochSecond(file.id.timestamp)) + if (file.band == 1) "" else "-band${file.band}"
                val folder = if (folders.add(name)) name else "$name-${file.key}"
                out.putNextEntry(ZipEntry("$folder/recording.bin"))
                out.write(file.raw)
                out.closeEntry()
                NightRecording.parse(file)?.let { out.tables(folder, it, TIME.withZone(zone)) }
            }
        }
    }

    /** The phone's zone when the band says one that no place has. */
    private fun StudyFileId.zone(): ZoneId =
        if (zoneOffsetSeconds in ZoneOffset.MIN.totalSeconds..ZoneOffset.MAX.totalSeconds) ZoneOffset.ofTotalSeconds(zoneOffsetSeconds) else ZoneId.systemDefault()

    private fun ZipOutputStream.tables(folder: String, night: NightRecording, time: DateTimeFormatter) {
        fun at(ms: Long?) = ms?.let { time.format(Instant.ofEpochMilli(it)) }

        // Numbers, times and words of ours: nothing in a cell needs quotes.
        fun table(name: String, columns: String, rows: Sequence<List<Any?>>) {
            putNextEntry(ZipEntry("$folder/$name.csv"))
            val text = writer(Charsets.UTF_8)
            text.write("$columns\r\n")
            rows.forEach { row -> text.write(row.joinToString(",", postfix = "\r\n") { it?.toString().orEmpty() }) }
            text.flush()
            closeEntry()
        }

        table(
            "night", "name,value",
            sequenceOf(
                listOf("finished", night.head.finished),
                listOf("whole", night.whole),
                listOf("asleep", at(night.head.asleep?.let { it * 1000 })),
                listOf("awake", at(night.head.awake?.let { it * 1000 })),
                listOf("seconds_asleep", night.secondsAsleep),
                listOf("readings", night.readings),
                listOf("readings_a_second", NightRecording.READINGS_A_SECOND),
            ),
        )
        table(
            "beats", "light,time,reading,interval_ms,height,rise_ms,swing,level",
            sequenceOf("green" to night.green, "red" to night.red, "infrared" to night.infrared).flatMap { (light, beats) ->
                beats.asSequence().map { b ->
                    listOf(light, at(night.timeOf(b.reading)), b.reading, b.interval * MS_A_READING, b.height, b.rise?.let { it * MS_A_READING }, b.swing, b.level)
                }
            },
        )
        table("wrist", "time,reading,angle_deg,movement", night.wrist.asSequence().map { listOf(at(night.timeOf(it.reading)), it.reading, it.angle, it.movement) })
        table("marks", "time,mark", night.marks.asSequence().map { listOf(at(it.atMs), it.kind.name.lowercase()) })
        table("heart_rate", "time,bpm", night.heartRate?.samples.orEmpty().asSequence().map { listOf(at(it.time * 1000), it.value) })
    }
}
