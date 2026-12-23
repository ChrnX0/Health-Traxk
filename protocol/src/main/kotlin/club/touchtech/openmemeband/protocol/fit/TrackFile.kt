package club.touchtech.openmemeband.protocol.fit

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** The activity kinds other apps' files name, with the band's own sport code for each. */
public enum class TrackSport(public val bandCode: Int) {
    RUN(1),
    WALK(2),
    TREADMILL(3),
    TRAIL_RUN(5),
    RIDE(6),
    INDOOR_RIDE(7),
    POOL_SWIM(9),
    OPEN_WATER_SWIM(10),
    ELLIPTICAL(11),
    YOGA(12),
    INDOOR_ROW(13),
    HIKE(15),
    HIIT(16),
    STRENGTH(308),

    /** Named as something else, or not named at all. */
    OTHER(8),
}

/** One activity read from a GPX, TCX or FIT file. Times are Unix seconds. */
public data class TrackActivity(
    val sport: TrackSport,
    val start: Long,
    val end: Long,
    /** The place's offset from UTC, when the file says it (only FIT does). */
    val zoneOffsetSeconds: Int? = null,
    val movingSeconds: Int? = null,
    val distanceM: Int? = null,
    val kcal: Int? = null,
    val avgHr: Int? = null,
    val maxHr: Int? = null,
    val ascentM: Int? = null,
    val descentM: Int? = null,
    val points: List<FitActivity.Point> = emptyList(),
) {
    val hasRoute: Boolean get() = points.count { it.lat != null } >= 2

    // Times and places stay out of logs.
    override fun toString(): String = "TrackActivity(${sport.name}, ${points.size} points)"
}

/** A file that isn't one of the supported kinds, or is damaged. */
public class TrackFileException(public val reason: Reason) : Exception(reason.name) {
    public enum class Reason { UNKNOWN_FORMAT, DAMAGED, TOO_LARGE, NO_TIMES }
}

/** Reads activities out of the files other sport apps export. The kind is told from the content, not the name. */
public object TrackFiles {
    public const val MAX_BYTES: Int = 64 * 1024 * 1024
    private const val MAX_SECONDS = 7 * 86_400L
    private const val EARLIEST = 946_684_800L // 2000-01-01

    /** Reads [input] up to [MAX_BYTES], so a huge file is refused instead of filling the memory. */
    public fun read(input: InputStream): List<TrackActivity> = parse(limited(input))

    public fun parse(bytes: ByteArray): List<TrackActivity> {
        val plain = if (bytes.size > 2 && bytes[0] == 0x1F.toByte() && bytes[1] == 0x8B.toByte()) {
            try {
                limited(GZIPInputStream(ByteArrayInputStream(bytes)))
            } catch (e: java.io.IOException) {
                throw TrackFileException(TrackFileException.Reason.DAMAGED)
            }
        } else {
            bytes
        }
        val found = if (FitReader.isFit(plain)) FitReader.read(plain) else TrackXml.read(plain)
        return found.filter { it.start >= EARLIEST && it.end > it.start && it.end - it.start <= MAX_SECONDS }
    }

    private fun limited(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > MAX_BYTES) throw TrackFileException(TrackFileException.Reason.TOO_LARGE)
            out.write(buffer, 0, n)
        }
    }

    /** Drops impossible readings, sorts, keeps one point a second and fills totals the file left out. [breaks]: see TrackXml. */
    internal fun finish(raw: TrackActivity, breaks: Set<Long> = emptySet()): TrackActivity {
        val points = raw.points.map(::clean).sortedBy { it.time }.distinctBy { it.time }
        val hr = points.mapNotNull { it.heartRate }
        val along = points.lastOrNull { it.distanceM != null }?.distanceM ?: points.filter { it.lat != null }.let { fixes ->
            if (fixes.size < 2) null else fixes.zipWithNext { a, b -> if (breaks.any { it in a.time + 1..b.time }) 0.0 else metres(a, b) }.sum()
        }
        return raw.copy(
            points = points,
            distanceM = raw.distanceM?.takeIf { it in DISTANCE } ?: along?.roundToInt()?.takeIf { it in DISTANCE },
            kcal = raw.kcal?.takeIf { it > 0 },
            avgHr = raw.avgHr?.takeIf { it in HEART } ?: hr.takeIf { it.isNotEmpty() }?.average()?.roundToInt(),
            maxHr = raw.maxHr?.takeIf { it in HEART } ?: hr.maxOrNull(),
            movingSeconds = raw.movingSeconds?.takeIf { it > 0 && it <= raw.end - raw.start + 1 },
        )
    }

    private val HEART = 25..250

    /** Up to 5,000 km; more is a damaged file. */
    private val DISTANCE = 1..5_000_000

    private fun clean(p: FitActivity.Point): FitActivity.Point {
        val lat = p.lat
        val lon = p.lon
        val fix = lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)
        return p.copy(
            lat = if (fix) lat else null,
            lon = if (fix) lon else null,
            heartRate = p.heartRate?.takeIf { it in HEART },
            altitudeM = p.altitudeM?.takeIf { it in -500.0..9_500.0 },
            speedMs = p.speedMs?.takeIf { it in 0.0..100.0 },
        )
    }

    internal fun metres(a: FitActivity.Point, b: FitActivity.Point): Double {
        val lat1 = a.lat ?: return 0.0
        val lon1 = a.lon ?: return 0.0
        val lat2 = b.lat ?: return 0.0
        val lon2 = b.lon ?: return 0.0
        val dLat = sin(Math.toRadians(lat2 - lat1) / 2)
        val dLon = sin(Math.toRadians(lon2 - lon1) / 2)
        val h = dLat * dLat + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * dLon * dLon
        return 2 * 6_371_000.0 * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }
}
