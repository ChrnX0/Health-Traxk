package club.touchtech.openmemeband.protocol.fit

import java.io.StringReader
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.Locale
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

/** Reads the activities in a GPX or TCX file. Files that declare a document type are refused: neither kind needs one. */
internal object TrackXml {
    private val ON_FOOT = setOf(TrackSport.RUN, TrackSport.TREADMILL, TrackSport.TRAIL_RUN, TrackSport.WALK, TrackSport.HIKE)

    fun read(bytes: ByteArray): List<TrackActivity> {
        val text = decode(bytes)
        val opening = text.take(4096)
        if (!opening.trimStart('\uFEFF', ' ', '\n', '\r', '\t').startsWith("<")) throw TrackFileException(TrackFileException.Reason.UNKNOWN_FORMAT)
        if (text.contains("<!DOCTYPE", ignoreCase = true) || text.contains("<!ENTITY", ignoreCase = true)) {
            throw TrackFileException(TrackFileException.Reason.UNKNOWN_FORMAT)
        }
        val handler = Handler()
        try {
            SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser()
                .parse(InputSource(StringReader(text.trimStart('\uFEFF', ' ', '\n', '\r', '\t'))), handler)
        } catch (e: SAXException) {
            throw TrackFileException(if (handler.known) TrackFileException.Reason.DAMAGED else TrackFileException.Reason.UNKNOWN_FORMAT)
        }
        if (!handler.known) throw TrackFileException(TrackFileException.Reason.UNKNOWN_FORMAT)
        if (handler.found.isEmpty() && handler.untimed) throw TrackFileException(TrackFileException.Reason.NO_TIMES)
        return handler.found
    }

    private fun decode(b: ByteArray): String = when {
        b.size > 1 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() -> String(b, Charsets.UTF_16LE)
        b.size > 1 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() -> String(b, Charsets.UTF_16BE)
        else -> String(b, Charsets.UTF_8)
    }

    private fun sport(name: String?): TrackSport {
        val n = name.orEmpty().lowercase(Locale.ROOT)
        fun has(vararg words: String) = words.any { it in n }
        return when {
            has("treadmill") -> TrackSport.TREADMILL
            has("trail") && has("run") -> TrackSport.TRAIL_RUN
            // Strava numbers its GPX kinds: 9 is a run, 1 a ride, 10 a walk, 4 a hike.
            n == "9" || has("run", "jog") -> TrackSport.RUN
            has("indoor", "virtual", "spinning", "stationary") && has("cycl", "bik", "rid", "spinning") -> TrackSport.INDOOR_RIDE
            n == "1" || has("cycl", "bik", "ride") -> TrackSport.RIDE
            n == "4" || has("hik", "trek") -> TrackSport.HIKE
            n == "10" || has("walk") -> TrackSport.WALK
            has("open") && has("swim") -> TrackSport.OPEN_WATER_SWIM
            has("swim") -> TrackSport.POOL_SWIM
            has("ellip") -> TrackSport.ELLIPTICAL
            has("yoga") -> TrackSport.YOGA
            has("strength", "weight") -> TrackSport.STRENGTH
            has("hiit") -> TrackSport.HIIT
            else -> TrackSport.OTHER
        }
    }

    private class Handler : DefaultHandler() {
        val found = ArrayList<TrackActivity>()
        var known = false
        var untimed = false

        private val path = ArrayList<String>()
        private val text = StringBuilder()

        private var sport: String? = null
        private var points = ArrayList<FitActivity.Point>()

        /** When each GPX segment starts: the way from the end of the one before wasn't recorded. */
        private val breaks = HashSet<Long>()
        private var newSegment = false
        private var lapStart: Long? = null
        private var firstLap: Long? = null
        private var lapsEnd: Long? = null
        private var seconds = 0.0
        private var metres = 0.0
        private var kcal = 0
        private var beats = 0.0
        private var beatSeconds = 0.0
        private var lapSeconds = 0.0
        private var maxHr: Int? = null

        private var time: Long? = null
        private var lat: Double? = null
        private var lon: Double? = null
        private var alt: Double? = null
        private var hr: Int? = null
        private var cadence: Int? = null
        private var distance: Double? = null

        // External files are never fetched.
        override fun resolveEntity(publicId: String?, systemId: String?): InputSource = InputSource(StringReader(""))

        override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
            val name = localName.ifEmpty { qName.substringAfter(':') }
            if (path.isEmpty()) {
                known = name == "gpx" || name == "TrainingCenterDatabase"
                if (!known) throw SAXException("not a track file")
            }
            path += name
            text.setLength(0)
            when (name) {
                "trk" -> reset()
                "trkseg" -> newSegment = true
                "Activity" -> {
                    reset()
                    sport = attributes.getValue("Sport")
                }
                "Lap" -> {
                    lapStart = instant(attributes.getValue("StartTime"))
                    if (firstLap == null) firstLap = lapStart
                    lapSeconds = 0.0
                }
                "trkpt", "Trackpoint" -> {
                    time = null
                    lat = attributes.getValue("lat")?.toDoubleOrNull()
                    lon = attributes.getValue("lon")?.toDoubleOrNull()
                    alt = null
                    hr = null
                    cadence = null
                    distance = null
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            text.appendRange(ch, start, start + length)
        }

        override fun endElement(uri: String?, localName: String, qName: String) {
            val name = path.removeAt(path.lastIndex)
            val value = text.toString().trim()
            text.setLength(0)
            val parent = path.lastOrNull()
            val inPoint = "trkpt" in path || "Trackpoint" in path
            if (inPoint) {
                when (name) {
                    "time", "Time" -> time = instant(value)
                    "ele", "AltitudeMeters" -> alt = value.toDoubleOrNull()
                    "LatitudeDegrees" -> lat = value.toDoubleOrNull()
                    "LongitudeDegrees" -> lon = value.toDoubleOrNull()
                    "hr", "heartrate" -> hr = whole(value)
                    "Value" -> if (parent == "HeartRateBpm") hr = whole(value)
                    "cad", "cadence", "Cadence", "RunCadence" -> cadence = whole(value)
                    "DistanceMeters" -> distance = value.toDoubleOrNull()
                }
                return
            }
            when (name) {
                "trkpt", "Trackpoint" -> {
                    val at = time
                    if (at == null) {
                        untimed = true
                    } else {
                        if (newSegment) breaks += at
                        newSegment = false
                        points += FitActivity.Point(at, lat, lon, alt, hr, distance, null, cadence)
                    }
                }
                "type" -> if (parent == "trk") sport = value
                "TotalTimeSeconds" -> if (parent == "Lap") {
                    lapSeconds = value.toDoubleOrNull() ?: 0.0
                    seconds += lapSeconds
                    lapStart?.let { lapsEnd = maxOf(lapsEnd ?: 0L, it + Math.round(lapSeconds)) }
                }
                "DistanceMeters" -> if (parent == "Lap") metres += value.toDoubleOrNull() ?: 0.0
                "Calories" -> if (parent == "Lap") kcal += whole(value) ?: 0
                "Value" -> when (parent) {
                    "AverageHeartRateBpm" -> whole(value)?.let { beats += it * lapSeconds; beatSeconds += lapSeconds }
                    "MaximumHeartRateBpm" -> whole(value)?.let { maxHr = maxOf(maxHr ?: 0, it) }
                }
                "trk", "Activity" -> finish()
            }
        }

        private fun reset() {
            sport = null
            points = ArrayList()
            breaks.clear()
            newSegment = false
            lapStart = null
            firstLap = null
            lapsEnd = null
            seconds = 0.0
            metres = 0.0
            kcal = 0
            beats = 0.0
            beatSeconds = 0.0
            maxHr = null
        }

        private fun finish() {
            val times = points.map { it.time } + listOfNotNull(firstLap, lapsEnd)
            if (times.isEmpty()) return
            val sport = sport(sport)
            // The band counts steps a minute; these formats count one foot, though some apps write steps there all the same.
            val strides = sport in ON_FOOT && points.all { (it.cadence ?: 0) <= FitReader.MAX_STRIDES }
            found += TrackFiles.finish(
                TrackActivity(
                    sport = sport,
                    start = times.min(),
                    end = times.max(),
                    movingSeconds = Math.round(seconds).toInt().takeIf { it > 0 },
                    distanceM = Math.round(metres).toInt().takeIf { it > 0 },
                    kcal = kcal.takeIf { it > 0 },
                    avgHr = if (beatSeconds > 0) Math.round(beats / beatSeconds).toInt() else null,
                    maxHr = maxHr,
                    points = if (strides) points.map { p -> p.copy(cadence = p.cadence?.times(2)) } else points,
                ),
                breaks,
            )
        }

        private fun whole(value: String): Int? = value.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { Math.round(it).toInt() }

        private fun instant(value: String?): Long? = try {
            value?.let { OffsetDateTime.parse(it.trim()).toEpochSecond() }
        } catch (e: DateTimeParseException) {
            null
        }
    }
}
