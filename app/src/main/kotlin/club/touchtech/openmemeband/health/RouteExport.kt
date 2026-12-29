package club.touchtech.openmemeband.health

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import club.touchtech.openmemeband.data.orNothing
import club.touchtech.openmemeband.data.withFolder
import club.touchtech.openmemeband.protocol.activity.RoutePrivacy
import club.touchtech.openmemeband.protocol.fit.FitActivity
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** GPX, TCX and FIT files for one workout, shared through the share sheet. */
object RouteExport {
    enum class Format(val extension: String, val mime: String) {
        GPX("gpx", "application/gpx+xml"),
        TCX("tcx", "application/vnd.garmin.tcx+xml"),
        FIT("fit", "application/vnd.ant.fit"),
    }

    internal fun applyPrivacy(
        rawRoute: List<HealthStore.Point>,
        trimEndpointsMeters: Double,
        zones: List<RoutePrivacy.Zone>,
    ): List<HealthStore.Point> {
        val trimmed = if (trimEndpointsMeters > 0.0) {
            RoutePrivacy.maskEndpoints(rawRoute, trimEndpointsMeters, lat = { it.lat }, lon = { it.lon })
        } else {
            rawRoute
        }
        return if (zones.isNotEmpty()) {
            RoutePrivacy.maskZones(trimmed, zones, lat = { it.lat }, lon = { it.lon })
        } else {
            trimmed
        }
    }

    suspend fun share(
        context: Context,
        store: HealthStore,
        workoutStart: Long,
        format: Format,
        trimEndpointsMeters: Double = 0.0,
        zones: List<RoutePrivacy.Zone> = emptyList(),
    ) {
        val file = withContext(Dispatchers.IO) {
            val stored = store.workout(workoutStart) ?: return@withContext null
            val readings = store.readings(stored)
            val w = stored.withPulse(readings.pulse)
            // Indoor and strength workouts never carry a route, even if points were recorded.
            val rawRoute = if (Sports.hasRoute(w)) store.route(w.start) else emptyList()
            val route = applyPrivacy(rawRoute, trimEndpointsMeters, zones)
            val bytes = when (format) {
                Format.GPX -> gpx(w, route, readings.samples).toByteArray()
                Format.TCX -> tcx(w, route, readings.samples).toByteArray()
                Format.FIT -> fit(w, route, readings.samples)
            }
            sharedFile(context, "workout-${stamp(w)}.${format.extension}") { it.writeBytes(bytes) }
        } ?: return
        shareFile(context, file, format.mime)
    }

    /** All raw activity files as one zip, for debugging parsers. Health data, so only on the user's request. */
    suspend fun shareRawFiles(context: Context, store: HealthStore) {
        val file = withContext(Dispatchers.IO) {
            sharedFile(context, "health-traxk-activity-files.zip") { zip ->
                ZipOutputStream(FileOutputStream(zip)).use { out ->
                    store.rawFiles().forEach { f ->
                        out.putNextEntry(ZipEntry("${f.id.timestamp}-${f.id.kind.name.lowercase()}-v${f.id.version}-${f.key}.bin"))
                        out.write(f.raw)
                        out.closeEntry()
                    }
                }
            }
        }
        shareFile(context, file, "application/zip")
    }

    private fun stamp(w: HealthStore.Workout) =
        DateTimeFormatter.ofPattern("yyyyMMdd-HHmm", Locale.ROOT).format(Instant.ofEpochSecond(w.start).atOffset(ZoneOffset.ofTotalSeconds(w.tz)))

    /** Where a file waits for the app it is shared with, which can still be reading the one before: only old ones go. */
    internal fun sharedDir(context: Context) = File(context.cacheDir, "shared").apply {
        mkdirs()
        val old = System.currentTimeMillis() - 3_600_000
        listFiles()?.forEach { if (it.isFile && it.lastModified() < old) it.delete() }
    }

    private val oneAtATime = Mutex()

    /**
     * A file to share called [name], filled by [write]. Whoever still reads the last one of that name goes on with it, whole as it was: also when
     * it was asked for twice in a row.
     */
    internal suspend fun sharedFile(context: Context, name: String, write: suspend (File) -> Unit): File = oneAtATime.withLock {
        val file = File(sharedDir(context), name)
        File("$file.tmp").withFolder().orNothing {
            write(it)
            if (!it.renameTo(file)) throw IOException("Unable to name the file to share")
        }
        file
    }

    internal fun shareFile(context: Context, file: File, mime: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(mime)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, file.name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun time(seconds: Long) = DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochSecond(seconds))

    private fun f(value: Double, digits: Int) = String.format(Locale.ROOT, "%.${digits}f", value)

    /** The heart rate at or just before [t], if a sample is within a minute. */
    private fun hrAt(samples: List<HealthStore.Sample>, t: Long): Int? {
        var best: HealthStore.Sample? = null
        for (s in samples) {
            if (s.time > t) break
            if (s.hr != null) best = s
        }
        return best?.takeIf { t - it.time <= 60 }?.hr
    }

    internal fun gpx(w: HealthStore.Workout, route: List<HealthStore.Point>, samples: List<HealthStore.Sample>): String = buildString {
        val sport = Sports.of(w)
        appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        appendLine(
            """<gpx version="1.1" creator="Health-Traxk" xmlns="http://www.topografix.com/GPX/1/1" """ +
                """xmlns:gpxtpx="http://www.garmin.com/xmlschemas/TrackPointExtension/v1">""",
        )
        appendLine("  <metadata><time>${time(w.start)}</time></metadata>")
        appendLine("  <trk>")
        appendLine("    <name>${sport.name}</name>")
        appendLine("    <type>${sport.gpxType}</type>")
        appendLine("    <trkseg>")
        route.forEach { p ->
            append("""      <trkpt lat="${f(p.lat, 7)}" lon="${f(p.lon, 7)}">""")
            p.alt?.let { append("<ele>${f(it, 1)}</ele>") }
            append("<time>${time(p.time)}</time>")
            hrAt(samples, p.time)?.let { append("<extensions><gpxtpx:TrackPointExtension><gpxtpx:hr>$it</gpxtpx:hr></gpxtpx:TrackPointExtension></extensions>") }
            appendLine("</trkpt>")
        }
        appendLine("    </trkseg>")
        appendLine("  </trk>")
        appendLine("</gpx>")
    }

    internal fun tcx(w: HealthStore.Workout, route: List<HealthStore.Point>, samples: List<HealthStore.Sample>): String = buildString {
        val sport = Sports.of(w)
        val seconds = w.seconds()
        appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        appendLine("""<TrainingCenterDatabase xmlns="http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2">""")
        appendLine("  <Activities>")
        appendLine("""    <Activity Sport="${sport.tcxSport}">""")
        appendLine("      <Id>${time(w.start)}</Id>")
        appendLine("""      <Lap StartTime="${time(w.start)}">""")
        appendLine("        <TotalTimeSeconds>$seconds</TotalTimeSeconds>")
        appendLine("        <DistanceMeters>${w.shownDistance() ?: along(route).roundToInt()}</DistanceMeters>")
        appendLine("        <Calories>${w.kcal ?: 0}</Calories>")
        w.avgHr?.let { appendLine("        <AverageHeartRateBpm><Value>$it</Value></AverageHeartRateBpm>") }
        w.maxHr?.let { appendLine("        <MaximumHeartRateBpm><Value>$it</Value></MaximumHeartRateBpm>") }
        appendLine("        <Intensity>Active</Intensity>")
        appendLine("        <TriggerMethod>Manual</TriggerMethod>")
        appendLine("        <Track>")
        // Points from the route, with heart rate filled in; with no route, heart rate alone.
        val times = (route.map { it.time } + samples.filter { it.hr != null }.map { it.time }).distinct().sorted()
        val byTime = route.associateBy { it.time }
        var distance = 0.0
        var previous: HealthStore.Point? = null
        times.forEach { t ->
            val p = byTime[t]
            append("          <Trackpoint><Time>${time(t)}</Time>")
            if (p != null) {
                previous?.let { distance += metres(it, p) }
                previous = p
                append("<Position><LatitudeDegrees>${f(p.lat, 7)}</LatitudeDegrees><LongitudeDegrees>${f(p.lon, 7)}</LongitudeDegrees></Position>")
                p.alt?.let { append("<AltitudeMeters>${f(it, 1)}</AltitudeMeters>") }
                append("<DistanceMeters>${f(distance, 1)}</DistanceMeters>")
            }
            hrAt(samples, t)?.let { append("<HeartRateBpm><Value>$it</Value></HeartRateBpm>") }
            appendLine("</Trackpoint>")
        }
        appendLine("        </Track>")
        appendLine("      </Lap>")
        appendLine("      <Creator xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" xsi:type=\"Device_t\"><Name>Xiaomi Smart Band 10</Name>" +
            "<UnitId>0</UnitId><ProductID>0</ProductID><Version><VersionMajor>0</VersionMajor><VersionMinor>0</VersionMinor></Version></Creator>")
        appendLine("    </Activity>")
        appendLine("  </Activities>")
        appendLine("</TrainingCenterDatabase>")
    }

    /** FIT sport for a workout, from its GPX type. */
    private fun fitSport(sport: Sports.Sport) = when (sport.gpxType) {
        "running" -> 1
        "cycling" -> 2
        "swimming" -> 5
        "walking" -> 11
        "hiking" -> 17
        else -> 0
    }

    /** A FIT activity: route points and heart-rate samples merged by time, distance accumulated along the route. */
    internal fun fit(w: HealthStore.Workout, route: List<HealthStore.Point>, samples: List<HealthStore.Sample>): ByteArray {
        val byTime = route.associateBy { it.time }
        val sampleAt = samples.associateBy { it.time }
        val times = (route.map { it.time } + samples.map { it.time }).distinct().sorted()
        var distance = 0.0
        var previous: HealthStore.Point? = null
        val points = times.map { t ->
            val p = byTime[t]
            if (p != null) {
                previous?.let { distance += metres(it, p) }
                previous = p
            }
            val s = sampleAt[t]
            FitActivity.Point(
                time = t,
                lat = p?.lat,
                lon = p?.lon,
                altitudeM = p?.alt,
                heartRate = s?.hr ?: hrAt(samples, t),
                distanceM = if (route.isNotEmpty()) distance else null,
                speedMs = s?.speed,
                cadence = s?.cadence,
            )
        }
        val summary = FitActivity.Summary(
            start = w.start,
            end = w.end,
            zoneOffsetSeconds = w.tz,
            sport = fitSport(Sports.of(w)),
            timerSeconds = w.durationS,
            distanceM = w.shownDistance()?.toDouble() ?: distance.takeIf { it > 0 },
            kcal = w.kcal,
            avgHr = w.avgHr,
            maxHr = w.maxHr,
            ascentM = w.ascentM,
            descentM = w.descentM,
        )
        return FitActivity.encode(summary, points)
    }

    /** How long [route] is, in metres. */
    private fun along(route: List<HealthStore.Point>): Double = route.zipWithNext(::metres).sum()

    /** Great-circle distance in metres. */
    fun metres(a: HealthStore.Point, b: HealthStore.Point): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val h = Math.sin(dLat / 2).let { it * it } +
            Math.cos(Math.toRadians(a.lat)) * Math.cos(Math.toRadians(b.lat)) * Math.sin(dLon / 2).let { it * it }
        return 2 * r * Math.asin(Math.sqrt(h.coerceIn(0.0, 1.0)))
    }
}
