package club.touchtech.openmemeband.health

import androidx.annotation.StringRes
import androidx.health.connect.client.records.ExerciseSessionRecord
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.PhoneFix
import club.touchtech.openmemeband.protocol.activity.RouteWay
import club.touchtech.openmemeband.protocol.activity.StrengthLog

/**
 * Names, groups and export types for the band's workout kinds. The exact sport code (summary
 * field 65) is looked up in [SportCodes]; files without one fall back to their subtype.
 * See docs/protocol/sport-types-and-hr-zones.md.
 */
object Sports {
    /** How the Workouts tab groups sports, and which stats make sense for them. */
    enum class Category { OUTDOOR_DISTANCE, INDOOR_CARDIO, STRENGTH, BALL, WATER, MIND_BODY, WINTER, OTHER }

    data class Sport(
        val name: String,
        val healthConnect: Int,
        val gpxType: String,
        val tcxSport: String,
        val outdoor: Boolean = false,
        /** The band's sport code, 0 when only the file subtype was known. */
        val code: Int = 0,
        val category: Category = Category.OTHER,
        /** Distance is a meaningful figure for this sport (it may still be missing). */
        val distance: Boolean = false,
        /** Pace per km is a meaningful figure (foot sports). */
        val pace: Boolean = false,
        @StringRes val nameRes: Int = R.string.workouts_live_workout,
        val bike: Boolean = false,
        /** Run over even ground, or nearly: its pace tells what heart rate to expect. */
        val level: Boolean = false,
    ) {
        /** Whether the best time over a usual distance says something: a way gone on foot or on a bike. */
        val timed: Boolean get() = category == Category.OUTDOOR_DISTANCE && (pace || bike)

        /** Whether it is done in sets, which can be written down. */
        val inSets: Boolean get() = code in IN_SETS
    }

    private val OTHER = Sport("Workout", ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other")

    /**
     * File subtypes ("proto types") we treat as GPS sports: only these get the phone's
     * location during the workout, and only these show a route afterwards.
     */
    private val GPS_SUBTYPES = setOf(1, 2, 4, 5, 6, 10, 15, 17, 21, 22, 23, 24, 25)

    /** On foot and on a bike, by file subtype and by code. Swimming is counted in shorter ways. */
    private val KEPT_FROM_100_M = setOf(1, 2, 3, 4, 5, 6, 15, 17)
    private val KEPT_FROM_10_M = setOf(9, 10)

    /** The strength sports but gymnastics, battle ropes and indoor climbing, which are of the same [Category]: nobody counts sets in those. */
    private val IN_SETS = setOf(303, 308, 309, 327, 328) + (311..323)

    /** Outdoor rock climbing records a route whatever its file subtype. */
    private const val OUTDOOR_ROCK_CLIMBING = 1001

    private const val LAST_SUBTYPE = 25
    const val FREESTYLE = 8
    const val OUTDOOR_WORKOUT = 22

    fun of(w: HealthStore.Workout): Sport = SportCodes.byCode(w.sport) ?: SportCodes.byCode(w.fileSubtype) ?: OTHER

    /** Whether the distance of a workout begun on the phone is measured by its GPS. */
    fun measuredByGps(sport: Int): Boolean = SportCodes.byCode(sport)?.let { it.outdoor && it.distance } == true

    /** Whether the band's 8/30 for [sport] (a file subtype or sport code) needs the phone's location. */
    fun wantsGps(sport: Int): Boolean = sport in GPS_SUBTYPES || sport == OUTDOOR_ROCK_CLIMBING

    /** The metres under which the band throws a workout of [sport] away; null where only its time counts. Read in the program of 3.2.7. */
    fun leastMetres(sport: Int): Int? = when (sport) {
        in KEPT_FROM_100_M -> 100
        in KEPT_FROM_10_M -> 10
        else -> null
    }

    /**
     * Whether this workout can have a route. A strength or indoor workout never has one, even if
     * location points were recorded while it ran.
     */
    fun hasRoute(w: HealthStore.Workout): Boolean = hasRoute(w.fileSubtype, w.sport)

    fun hasRoute(fileSubtype: Int, sport: Int): Boolean = fileSubtype in GPS_SUBTYPES || sport == OUTDOOR_ROCK_CLIMBING

    /**
     * The file subtype of a workout the band made no file of. With a [route], a sport that never shows one still counts as
     * an outdoor workout.
     */
    fun subtype(sport: Int, route: Boolean): Int = when {
        sport <= LAST_SUBTYPE && (!route || hasRoute(sport, sport)) -> sport
        route -> OUTDOOR_WORKOUT
        else -> FREESTYLE
    }
}

/**
 * The workout's distance, only for sports where distance means something (not strength): on its page, and in every file it leaves in.
 */
internal fun HealthStore.Workout.shownDistance(): Int? = distanceM?.takeIf { it > 0 && Sports.of(this).distance }

/**
 * How far along its [route] the workout was at each moment, as long as the distance that its page tells. Its kilometres there and in Health Connect
 * and its best times all come from this, so that no kilometre is ever faster than the fastest.
 */
internal fun HealthStore.Workout.way(route: List<HealthStore.Point>): RouteWay? = RouteWay.of(
    route.map { PhoneFix(it.time, it.lat, it.lon, it.alt, accuracyM = it.accuracy?.toFloat()) }, shownDistance(), start, end, onFoot = Sports.of(this).pace,
)

/** How long the workout took: as the band tells it, or from its start to its end. */
internal fun HealthStore.Workout.seconds(): Int = durationS ?: (end - start).toInt()

/** The workout as the strength log looks at it: when it went on, and whether there are sets to write down. */
internal fun HealthStore.Workout.recorded() = StrengthLog.Recorded(start, end, Sports.of(this).inSets)
