package club.touchtech.openmemeband.health

import androidx.annotation.StringRes
import androidx.health.connect.client.records.ExerciseSessionRecord
import club.touchtech.openmemeband.R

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
    )

    private val OTHER = Sport("Workout", ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other")

    /**
     * File subtypes ("proto types") we treat as GPS sports: only these get the phone's
     * location during the workout, and only these show a route afterwards.
     */
    private val GPS_SUBTYPES = setOf(1, 2, 4, 5, 6, 10, 15, 17, 21, 22, 23, 24, 25)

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

/** How long the workout took: as the band tells it, or from its start to its end. */
internal fun HealthStore.Workout.seconds(): Int = durationS ?: (end - start).toInt()
