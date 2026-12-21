package club.touchtech.openmemeband.protocol.fit

/** What each workout file format carries, for the preview before sharing (idea 062). */
public object ExportFields {
    public enum class Format { GPX, TCX, FIT }

    public enum class Field {
        START, SPORT, DURATION, DISTANCE, CALORIES, HEART_RATE_SUMMARY, CLIMB, TIME_ZONE,
        LOCATION, ALTITUDE, HEART_RATE, SPEED, CADENCE,
    }

    /** What the workout has to offer, after the route privacy choices. */
    public data class Content(
        val points: Int,
        val altitude: Boolean = false,
        val heartRate: Boolean = false,
        val speed: Boolean = false,
        val cadence: Boolean = false,
        val distance: Boolean = false,
        val calories: Boolean = false,
        val heartRateSummary: Boolean = false,
        val climb: Boolean = false,
    )

    /** Only the fields that will really be in the file. */
    public fun of(format: Format, content: Content): Set<Field> = buildSet {
        val route = content.points > 0
        add(Field.START)
        add(Field.SPORT)
        if (route) add(Field.LOCATION)
        if (route && content.altitude) add(Field.ALTITUDE)
        // GPX hangs heart rate on the route's points, so without a route it has none.
        if (content.heartRate && (route || format != Format.GPX)) add(Field.HEART_RATE)
        if (format == Format.GPX) return@buildSet
        add(Field.DURATION)
        if (content.distance) add(Field.DISTANCE)
        if (content.calories) add(Field.CALORIES)
        if (content.heartRateSummary) add(Field.HEART_RATE_SUMMARY)
        if (format == Format.TCX) return@buildSet
        add(Field.TIME_ZONE)
        if (content.climb) add(Field.CLIMB)
        if (content.speed) add(Field.SPEED)
        if (content.cadence) add(Field.CADENCE)
    }
}
