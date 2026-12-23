package club.touchtech.openmemeband.protocol.activity

/**
 * The fields of a band's workout summary whose meaning is known: this project's notes on the file agree with a
 * second, independent reading of it or with a real Band 10's file. [id] is the band's own number
 * (docs/protocol/spec-activity-sleep-workouts.md §3.2) and [key] its name in exports. A field left out of here is
 * kept all the same ([WorkoutSummary.fields]), but without a name, and nothing should show it.
 */
public enum class WorkoutField(public val id: Int, public val key: String) {
    DURATION(3, "duration_s"),
    DISTANCE(5, "distance_m"),
    ACTIVE_KCAL(6, "active_kcal"),
    TOTAL_KCAL(7, "total_kcal"),

    /** Seconds per kilometre, as every pace here. */
    FASTEST_PACE(8, "fastest_pace_s"),
    SLOWEST_PACE(9, "slowest_pace_s"),
    AVG_PACE(10, "avg_pace_s"),
    AVG_SPEED(11, "avg_speed_kmh"),
    MAX_SPEED(12, "max_speed_kmh"),
    STEPS(13, "steps"),
    MAX_CADENCE(14, "max_cadence"),
    AVG_CADENCE(15, "avg_cadence"),
    AVG_HR(16, "avg_hr"),
    MAX_HR(17, "max_hr"),
    MIN_HR(18, "min_hr"),
    ASCENT(19, "ascent_m"),
    DESCENT(20, "descent_m"),
    AVG_ALTITUDE(21, "avg_altitude_m"),
    MAX_ALTITUDE(22, "max_altitude_m"),
    MIN_ALTITUDE(23, "min_altitude_m"),
    AEROBIC_EFFECT(25, "aerobic_effect"),
    ANAEROBIC_EFFECT(26, "anaerobic_effect"),
    VO2_MAX(27, "vo2_max"),
    RECOVERY(29, "recovery_hours"),
    ZONE_EXTREME(30, "zone_extreme_s"),
    ZONE_ANAEROBIC(31, "zone_anaerobic_s"),
    ZONE_AEROBIC(32, "zone_aerobic_s"),
    ZONE_FAT_BURN(33, "zone_fat_burn_s"),
    ZONE_WARM_UP(34, "zone_warm_up_s"),

    // Swimming.
    STROKES(35, "strokes"),
    SWIM_STYLE(36, "swim_style"),
    MAX_STROKE_RATE(38, "max_stroke_rate"),
    AVG_STROKE_RATE(157, "avg_stroke_rate"),
    LENGTHS(39, "lengths"),
    AVG_SWOLF(40, "avg_swolf"),
    BEST_SWOLF(41, "best_swolf"),
    POOL_LENGTH(42, "pool_length_m"),

    // Rowing machine.
    ROWING_STROKES(43, "rowing_strokes"),
    AVG_ROWING_RATE(44, "avg_rowing_rate"),
    MAX_ROWING_RATE(45, "max_rowing_rate"),

    // Jump rope.
    JUMPS(48, "jumps"),
    AVG_JUMP_RATE(49, "avg_jump_rate"),
    MAX_JUMP_RATE(50, "max_jump_rate"),
    JUMP_INTERRUPTIONS(56, "jump_interruptions"),

    SETS(64, "sets"),
    SPORT(65, "sport"),
    ZONE_METHOD(91, "zone_method"),
    GOAL_DURATION(92, "goal_s"),
    GOAL_KCAL(93, "goal_kcal"),
    GOAL_DISTANCE(94, "goal_m"),
    GOAL_PACE(95, "goal_pace_s"),
    GOAL_CADENCE(96, "goal_cadence"),
    GOAL_LENGTHS(97, "goal_lengths"),
    GOAL_COUNT(98, "goal_count"),
    GOAL_SPEED(99, "goal_speed_kmh"),
    CALIBRATED_DISTANCE(100, "calibrated_distance_m"),
    AEROBIC_LEVEL(107, "aerobic_level"),
    ANAEROBIC_LEVEL(108, "anaerobic_level"),
    VO2_MAX_LEVEL(109, "vo2_max_level"),
    LOAD(110, "load"),
    LOAD_LEVEL(111, "load_level"),
    AVG_CYCLING_CADENCE(115, "avg_cycling_cadence"),
    VITALITY_GAIN(117, "vitality_gain"),

    // Boxing.
    PUNCHES(118, "punches"),
    PERFECT_PUNCHES(119, "perfect_punches"),
    GOOD_PUNCHES(120, "good_punches"),
    MISSED_PUNCHES(121, "missed_punches"),

    // Running form.
    AVG_GROUND_CONTACT(142, "avg_ground_contact_ms"),
    MIN_GROUND_CONTACT(143, "min_ground_contact_ms"),
    STRIDE(148, "stride_cm"),

    // Frisbee throws, by how hard they were.
    LIGHT_THROWS(149, "light_throws"),
    MEDIUM_THROWS(150, "medium_throws"),
    HARD_THROWS(151, "hard_throws"),

    // The band's own forecast of race times.
    PREDICTED_5K(153, "predicted_5km_s"),
    PREDICTED_10K(154, "predicted_10km_s"),
    PREDICTED_MARATHON(155, "predicted_marathon_s"),
    PREDICTED_HALF(156, "predicted_half_marathon_s"),

    ZONE_EXTREME_FROM(158, "zone_extreme_from_hr"),
    ZONE_ANAEROBIC_FROM(159, "zone_anaerobic_from_hr"),
    ZONE_AEROBIC_FROM(160, "zone_aerobic_from_hr"),
    ZONE_FAT_BURN_FROM(161, "zone_fat_burn_from_hr"),
    ZONE_WARM_UP_FROM(162, "zone_warm_up_from_hr"),
    ;

    public companion object {
        private val byId = entries.associateBy { it.id }

        /** The field the band numbers [id], or null when nobody has shown what it means. */
        public fun of(id: Int): WorkoutField? = byId[id]
    }
}
