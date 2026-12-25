package club.touchtech.openmemeband.health

import androidx.annotation.StringRes
import androidx.health.connect.client.records.ExerciseSessionRecord as E
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.Sports.Category

/**
 * Every sport code the band knows (summary field 65, and the file subtypes 1–25), with an
 * English name and our grouping. The table was written from the facts in
 * docs/protocol/sport-types-and-hr-zones.md.
 */
internal object SportCodes {
    private val OUTDOOR = Category.OUTDOOR_DISTANCE
    private val CARDIO = Category.INDOOR_CARDIO
    private val STRENGTH = Category.STRENGTH
    private val BALL = Category.BALL
    private val WATER = Category.WATER
    private val MIND = Category.MIND_BODY
    private val WINTER = Category.WINTER
    private val OTHER = Category.OTHER

    private class Builder {
        val map = LinkedHashMap<Int, Sports.Sport>()

        fun s(
            code: Int,
            name: String,
            @StringRes nameRes: Int,
            category: Category,
            hc: Int = E.EXERCISE_TYPE_OTHER_WORKOUT,
            gpx: String = "workout",
            tcx: String = "Other",
            outdoor: Boolean = category == Category.OUTDOOR_DISTANCE,
            distance: Boolean = category == Category.OUTDOOR_DISTANCE,
            pace: Boolean = false,
            bike: Boolean = false,
            level: Boolean = false,
        ) {
            map[code] = Sports.Sport(name, hc, gpx, tcx, outdoor, code, category, distance, pace, nameRes, bike, level)
        }

        fun run(code: Int, name: String, @StringRes nameRes: Int, hc: Int = E.EXERCISE_TYPE_RUNNING, category: Category = OUTDOOR, level: Boolean = true) =
            s(code, name, nameRes, category, hc, "running", "Running", distance = true, pace = true, level = level)

        fun walk(code: Int, name: String, @StringRes nameRes: Int, hc: Int = E.EXERCISE_TYPE_WALKING, gpx: String = "walking", category: Category = OUTDOOR) =
            s(code, name, nameRes, category, hc, gpx, "Other", distance = true, pace = true)

        fun bike(code: Int, name: String, @StringRes nameRes: Int, hc: Int = E.EXERCISE_TYPE_BIKING, category: Category = OUTDOOR) =
            s(code, name, nameRes, category, hc, "cycling", "Biking", distance = true, bike = true)
    }

    private val TABLE: Map<Int, Sports.Sport> = Builder().apply {
        // Common sports, and the file subtypes (layout families) that double as codes.
        run(1, "Outdoor run", R.string.sport_1)
        walk(2, "Outdoor walk", R.string.sport_2)
        run(3, "Treadmill", R.string.sport_3, E.EXERCISE_TYPE_RUNNING_TREADMILL, CARDIO)
        walk(4, "Trekking", R.string.sport_4, E.EXERCISE_TYPE_HIKING, "hiking")
        run(5, "Trail run", R.string.sport_5, level = false)
        bike(6, "Outdoor cycling", R.string.sport_6)
        bike(7, "Indoor cycling", R.string.sport_7, E.EXERCISE_TYPE_BIKING_STATIONARY, CARDIO)
        s(8, "Freestyle", R.string.sport_8, OTHER)
        s(9, "Pool swim", R.string.sport_9, WATER, E.EXERCISE_TYPE_SWIMMING_POOL, "swimming", distance = true)
        s(10, "Open water swim", R.string.sport_10, WATER, E.EXERCISE_TYPE_SWIMMING_OPEN_WATER, "swimming", outdoor = true, distance = true)
        s(11, "Elliptical", R.string.sport_11, CARDIO, E.EXERCISE_TYPE_ELLIPTICAL)
        s(12, "Yoga", R.string.sport_12, MIND, E.EXERCISE_TYPE_YOGA)
        s(13, "Rowing machine", R.string.sport_13, CARDIO, E.EXERCISE_TYPE_ROWING_MACHINE)
        s(14, "Jump rope", R.string.sport_14, CARDIO)
        walk(15, "Hiking", R.string.sport_15, E.EXERCISE_TYPE_HIKING, "hiking")
        s(16, "HIIT", R.string.sport_16, CARDIO, E.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING)
        s(17, "Triathlon", R.string.sport_17, OUTDOOR)
        s(18, "Ball sport", R.string.sport_18, BALL)
        s(19, "Basketball", R.string.sport_19, BALL, E.EXERCISE_TYPE_BASKETBALL)
        s(20, "Golf", R.string.sport_20, BALL, E.EXERCISE_TYPE_GOLF, outdoor = true)
        s(21, "Skiing", R.string.sport_21, WINTER, E.EXERCISE_TYPE_SKIING, outdoor = true, distance = true)
        s(22, "Outdoor workout", R.string.sport_22, OUTDOOR, E.EXERCISE_TYPE_WALKING, "walking")
        s(23, "Outdoor workout", R.string.sport_23, OUTDOOR, E.EXERCISE_TYPE_BIKING, "cycling", "Biking")
        s(24, "Rock climbing", R.string.sport_24, OUTDOOR, E.EXERCISE_TYPE_ROCK_CLIMBING, distance = false)
        s(25, "Underwater diving", R.string.sport_25, WATER, E.EXERCISE_TYPE_SCUBA_DIVING, outdoor = true)

        // Water
        s(100, "Sailing", R.string.sport_100, WATER, E.EXERCISE_TYPE_SAILING, outdoor = true, distance = true)
        s(101, "Paddleboarding", R.string.sport_101, WATER, E.EXERCISE_TYPE_PADDLING, outdoor = true, distance = true)
        s(102, "Water polo", R.string.sport_102, WATER, E.EXERCISE_TYPE_WATER_POLO)
        s(103, "Water sports", R.string.sport_103, WATER)
        s(104, "Water skiing", R.string.sport_104, WATER, E.EXERCISE_TYPE_SURFING, outdoor = true)
        s(105, "Kayaking", R.string.sport_105, WATER, E.EXERCISE_TYPE_PADDLING, outdoor = true, distance = true)
        s(106, "Rafting", R.string.sport_106, WATER, E.EXERCISE_TYPE_PADDLING, outdoor = true, distance = true)
        s(107, "Rowing", R.string.sport_107, WATER, E.EXERCISE_TYPE_ROWING, outdoor = true, distance = true)
        s(108, "Powerboating", R.string.sport_108, WATER, outdoor = true, distance = true)
        s(109, "Finswimming", R.string.sport_109, WATER, E.EXERCISE_TYPE_SWIMMING_POOL, "swimming", distance = true)
        s(110, "Diving", R.string.sport_110, WATER, E.EXERCISE_TYPE_SCUBA_DIVING)
        s(111, "Artistic swimming", R.string.sport_111, WATER, E.EXERCISE_TYPE_SWIMMING_POOL, "swimming")
        s(112, "Snorkeling", R.string.sport_112, WATER, E.EXERCISE_TYPE_SCUBA_DIVING, outdoor = true)
        s(113, "Kitesurfing", R.string.sport_113, WATER, E.EXERCISE_TYPE_SURFING, outdoor = true)
        s(114, "Flowriding", R.string.sport_114, WATER, E.EXERCISE_TYPE_SURFING)
        s(115, "Dragon boat", R.string.sport_115, WATER, E.EXERCISE_TYPE_ROWING, outdoor = true, distance = true)
        s(116, "Free diving", R.string.sport_116, WATER, E.EXERCISE_TYPE_SCUBA_DIVING)
        s(117, "Scuba diving", R.string.sport_117, WATER, E.EXERCISE_TYPE_SCUBA_DIVING)
        s(118, "Gauge diving", R.string.sport_118, WATER, E.EXERCISE_TYPE_SCUBA_DIVING)

        // Outdoor
        s(200, "Rock climbing", R.string.sport_200, OUTDOOR, E.EXERCISE_TYPE_ROCK_CLIMBING, distance = false)
        s(201, "Skateboarding", R.string.sport_201, OUTDOOR, E.EXERCISE_TYPE_SKATING)
        s(202, "Roller skating", R.string.sport_202, OUTDOOR, E.EXERCISE_TYPE_SKATING)
        s(203, "Parkour", R.string.sport_203, OUTDOOR, distance = false)
        s(204, "ATV", R.string.sport_204, OUTDOOR)
        s(205, "Paragliding", R.string.sport_205, OUTDOOR, E.EXERCISE_TYPE_PARAGLIDING)
        bike(206, "BMX", R.string.sport_206)
        walk(207, "Race walk", R.string.sport_207)

        // Fitness: indoor cardio
        s(300, "Stair climber", R.string.sport_300, CARDIO, E.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE)
        s(301, "Stair climbing", R.string.sport_301, CARDIO, E.EXERCISE_TYPE_STAIR_CLIMBING)
        s(302, "Stepper", R.string.sport_302, CARDIO, E.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE)
        bike(324, "Spinning", R.string.sport_324, E.EXERCISE_TYPE_BIKING_STATIONARY, CARDIO)
        s(325, "Air walker", R.string.sport_325, CARDIO, E.EXERCISE_TYPE_ELLIPTICAL)
        s(326, "Step aerobics", R.string.sport_326, CARDIO, E.EXERCISE_TYPE_EXERCISE_CLASS)
        s(310, "Aerobics", R.string.sport_310, CARDIO, E.EXERCISE_TYPE_EXERCISE_CLASS)
        s(330, "Cardio combat", R.string.sport_330, CARDIO, E.EXERCISE_TYPE_EXERCISE_CLASS)
        s(332, "Aerobic combo", R.string.sport_332, CARDIO, E.EXERCISE_TYPE_EXERCISE_CLASS)
        walk(333, "Indoor walking", R.string.sport_333, category = CARDIO)
        s(399, "Indoor fitness", R.string.sport_399, CARDIO)

        // Fitness: strength
        s(303, "Core training", R.string.sport_303, STRENGTH, E.EXERCISE_TYPE_CALISTHENICS)
        s(306, "Gymnastics", R.string.sport_306, STRENGTH, E.EXERCISE_TYPE_GYMNASTICS)
        s(308, "Strength training", R.string.sport_308, STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)
        s(309, "Cross training", R.string.sport_309, STRENGTH, E.EXERCISE_TYPE_BOOT_CAMP)
        s(311, "Physical training", R.string.sport_311, STRENGTH, E.EXERCISE_TYPE_CALISTHENICS)
        s(312, "Wall ball", R.string.sport_312, STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)
        s(313, "Dumbbell", R.string.sport_313, STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)
        s(314, "Barbell", R.string.sport_314, STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)
        s(315, "Weightlifting", R.string.sport_315, STRENGTH, E.EXERCISE_TYPE_WEIGHTLIFTING)
        s(316, "Deadlift", R.string.sport_316, STRENGTH, E.EXERCISE_TYPE_WEIGHTLIFTING)
        s(317, "Burpee", R.string.sport_317, STRENGTH, E.EXERCISE_TYPE_CALISTHENICS)
        s(318, "Sit-ups", R.string.sport_318, STRENGTH, E.EXERCISE_TYPE_CALISTHENICS)
        s(319, "Functional training", R.string.sport_319, STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)
        s(320, "Upper body", R.string.sport_320, STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)
        s(321, "Lower body", R.string.sport_321, STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)
        s(322, "Abs", R.string.sport_322, STRENGTH, E.EXERCISE_TYPE_CALISTHENICS)
        s(323, "Back", R.string.sport_323, STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)
        s(327, "Horizontal bar", R.string.sport_327, STRENGTH, E.EXERCISE_TYPE_GYMNASTICS)
        s(328, "Parallel bars", R.string.sport_328, STRENGTH, E.EXERCISE_TYPE_GYMNASTICS)
        s(331, "Battle rope", R.string.sport_331, STRENGTH, E.EXERCISE_TYPE_STRENGTH_TRAINING)

        // Fitness: mind and body
        s(304, "Flexibility", R.string.sport_304, MIND, E.EXERCISE_TYPE_STRETCHING)
        s(305, "Pilates", R.string.sport_305, MIND, E.EXERCISE_TYPE_PILATES)
        s(307, "Stretching", R.string.sport_307, MIND, E.EXERCISE_TYPE_STRETCHING)
        s(329, "Mass gymnastics", R.string.sport_329, MIND, E.EXERCISE_TYPE_EXERCISE_CLASS)

        // Dance
        s(400, "Square dancing", R.string.sport_400, MIND, E.EXERCISE_TYPE_DANCING)
        s(401, "Belly dance", R.string.sport_401, MIND, E.EXERCISE_TYPE_DANCING)
        s(402, "Ballet", R.string.sport_402, MIND, E.EXERCISE_TYPE_DANCING)
        s(403, "Street dance", R.string.sport_403, MIND, E.EXERCISE_TYPE_DANCING)
        s(404, "Zumba", R.string.sport_404, MIND, E.EXERCISE_TYPE_DANCING)
        s(405, "Folk dance", R.string.sport_405, MIND, E.EXERCISE_TYPE_DANCING)
        s(406, "Jazz dance", R.string.sport_406, MIND, E.EXERCISE_TYPE_DANCING)
        s(407, "Latin dance", R.string.sport_407, MIND, E.EXERCISE_TYPE_DANCING)
        s(408, "Hip hop", R.string.sport_408, MIND, E.EXERCISE_TYPE_DANCING)
        s(409, "Pole dance", R.string.sport_409, MIND, E.EXERCISE_TYPE_DANCING)
        s(410, "Breaking", R.string.sport_410, MIND, E.EXERCISE_TYPE_DANCING)
        s(411, "Ballroom dance", R.string.sport_411, MIND, E.EXERCISE_TYPE_DANCING)
        s(412, "Modern dance", R.string.sport_412, MIND, E.EXERCISE_TYPE_DANCING)
        s(499, "Dance", R.string.sport_499, MIND, E.EXERCISE_TYPE_DANCING)

        // Combat
        s(500, "Boxing", R.string.sport_500, OTHER, E.EXERCISE_TYPE_BOXING)
        s(501, "Wrestling", R.string.sport_501, OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(502, "Martial arts", R.string.sport_502, OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(503, "Tai chi", R.string.sport_503, MIND, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(504, "Muay Thai", R.string.sport_504, OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(505, "Judo", R.string.sport_505, OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(506, "Taekwondo", R.string.sport_506, OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(507, "Karate", R.string.sport_507, OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(508, "Kickboxing", R.string.sport_508, OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(509, "Kendo", R.string.sport_509, OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)
        s(510, "Fencing", R.string.sport_510, OTHER, E.EXERCISE_TYPE_FENCING)
        s(511, "Jujitsu", R.string.sport_511, OTHER, E.EXERCISE_TYPE_MARTIAL_ARTS)

        // Ball
        s(600, "Soccer", R.string.sport_600, BALL, E.EXERCISE_TYPE_SOCCER, outdoor = true)
        s(601, "Basketball", R.string.sport_601, BALL, E.EXERCISE_TYPE_BASKETBALL)
        s(602, "Volleyball", R.string.sport_602, BALL, E.EXERCISE_TYPE_VOLLEYBALL)
        s(603, "Baseball", R.string.sport_603, BALL, E.EXERCISE_TYPE_BASEBALL, outdoor = true)
        s(604, "Softball", R.string.sport_604, BALL, E.EXERCISE_TYPE_SOFTBALL, outdoor = true)
        s(605, "American football", R.string.sport_605, BALL, E.EXERCISE_TYPE_FOOTBALL_AMERICAN, outdoor = true)
        s(606, "Hockey", R.string.sport_606, BALL)
        s(607, "Table tennis", R.string.sport_607, BALL, E.EXERCISE_TYPE_TABLE_TENNIS)
        s(608, "Badminton", R.string.sport_608, BALL, E.EXERCISE_TYPE_BADMINTON)
        s(609, "Tennis", R.string.sport_609, BALL, E.EXERCISE_TYPE_TENNIS)
        s(610, "Cricket", R.string.sport_610, BALL, E.EXERCISE_TYPE_CRICKET, outdoor = true)
        s(611, "Handball", R.string.sport_611, BALL, E.EXERCISE_TYPE_HANDBALL)
        s(612, "Bowling", R.string.sport_612, BALL)
        s(613, "Squash", R.string.sport_613, BALL, E.EXERCISE_TYPE_SQUASH)
        s(614, "Billiards", R.string.sport_614, BALL)
        s(615, "Shuttlecock", R.string.sport_615, BALL)
        s(616, "Beach soccer", R.string.sport_616, BALL, E.EXERCISE_TYPE_SOCCER, outdoor = true)
        s(617, "Beach volleyball", R.string.sport_617, BALL, E.EXERCISE_TYPE_VOLLEYBALL, outdoor = true)
        s(618, "Sepak takraw", R.string.sport_618, BALL)
        s(619, "Golf", R.string.sport_619, BALL, E.EXERCISE_TYPE_GOLF, outdoor = true)
        s(620, "Table football", R.string.sport_620, BALL)
        s(621, "Futsal", R.string.sport_621, BALL, E.EXERCISE_TYPE_SOCCER)
        s(622, "Hacky sack", R.string.sport_622, BALL)
        s(623, "Bocce", R.string.sport_623, BALL)
        s(624, "Jai alai", R.string.sport_624, BALL)
        s(625, "Gateball", R.string.sport_625, BALL)
        s(626, "Dodgeball", R.string.sport_626, BALL)
        s(627, "Shuffleboard", R.string.sport_627, BALL)

        // Winter
        s(700, "Ice skating", R.string.sport_700, WINTER, E.EXERCISE_TYPE_ICE_SKATING, outdoor = true, distance = true)
        s(701, "Curling", R.string.sport_701, WINTER)
        s(702, "Other winter sports", R.string.sport_702, WINTER, outdoor = true)
        s(703, "Snowmobile", R.string.sport_703, WINTER, outdoor = true)
        s(704, "Ice hockey", R.string.sport_704, WINTER, E.EXERCISE_TYPE_ICE_HOCKEY)
        s(705, "Bobsleigh", R.string.sport_705, WINTER, outdoor = true)
        s(706, "Sledding", R.string.sport_706, WINTER, outdoor = true)
        s(707, "Indoor ice skating", R.string.sport_707, WINTER, E.EXERCISE_TYPE_ICE_SKATING)
        s(708, "Snowboarding", R.string.sport_708, WINTER, E.EXERCISE_TYPE_SNOWBOARDING, outdoor = true, distance = true)
        s(709, "Skiing", R.string.sport_709, WINTER, E.EXERCISE_TYPE_SKIING, outdoor = true, distance = true)
        s(710, "Cross-country skiing", R.string.sport_710, WINTER, E.EXERCISE_TYPE_SKIING, outdoor = true, distance = true)

        // Leisure
        s(800, "Archery", R.string.sport_800, OTHER)
        s(801, "Darts", R.string.sport_801, OTHER)
        s(802, "Horse riding", R.string.sport_802, OTHER, outdoor = true)
        s(803, "Tug of war", R.string.sport_803, OTHER)
        s(804, "Hula hoop", R.string.sport_804, CARDIO)
        s(805, "Kite flying", R.string.sport_805, OTHER, outdoor = true)
        s(806, "Fishing", R.string.sport_806, OTHER, outdoor = true)
        s(807, "Frisbee", R.string.sport_807, BALL, E.EXERCISE_TYPE_FRISBEE_DISC, outdoor = true)
        s(808, "Shuttlecock kicking", R.string.sport_808, BALL)
        s(809, "Swinging", R.string.sport_809, OTHER)
        s(810, "Motion-sensing game", R.string.sport_810, OTHER)
        s(811, "Esports", R.string.sport_811, OTHER)
        s(812, "Just Dance", R.string.sport_812, MIND, E.EXERCISE_TYPE_DANCING)

        // Mind sports
        s(900, "Chess", R.string.sport_900, OTHER)
        s(901, "Checkers", R.string.sport_901, OTHER)
        s(902, "Go", R.string.sport_902, OTHER)
        s(903, "Bridge", R.string.sport_903, OTHER)
        s(904, "Board game", R.string.sport_904, OTHER)

        // Climbing and others outside the ranges
        s(1000, "Indoor rock climbing", R.string.sport_1000, STRENGTH, E.EXERCISE_TYPE_ROCK_CLIMBING)
        s(1001, "Outdoor rock climbing", R.string.sport_1001, OUTDOOR, E.EXERCISE_TYPE_ROCK_CLIMBING, distance = false)
        s(10000, "Equestrian", R.string.sport_10000, OUTDOOR)
        s(10001, "Athletics", R.string.sport_10001, OUTDOOR, E.EXERCISE_TYPE_RUNNING, "running", "Running")
        s(10002, "Auto racing", R.string.sport_10002, OTHER, outdoor = true)
    }.map

    /** Unknown codes inside a known range get the range's group. */
    private val RANGES: List<Pair<IntRange, Sports.Sport>> = listOf(
        100..199 to Sports.Sport("Water sport", E.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other", category = WATER, nameRes = R.string.sport_group_100),
        200..299 to Sports.Sport("Outdoor sport", E.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other", outdoor = true, category = OUTDOOR, nameRes = R.string.sport_group_200),
        300..399 to Sports.Sport("Fitness", E.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other", category = STRENGTH, nameRes = R.string.sport_group_300),
        400..499 to Sports.Sport("Dance", E.EXERCISE_TYPE_DANCING, "workout", "Other", category = MIND, nameRes = R.string.sport_group_400),
        500..599 to Sports.Sport("Martial arts", E.EXERCISE_TYPE_MARTIAL_ARTS, "workout", "Other", category = OTHER, nameRes = R.string.sport_group_500),
        600..699 to Sports.Sport("Ball sport", E.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other", category = BALL, nameRes = R.string.sport_group_600),
        700..799 to Sports.Sport("Winter sport", E.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other", category = WINTER, nameRes = R.string.sport_group_700),
        800..899 to Sports.Sport("Leisure sport", E.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other", category = OTHER, nameRes = R.string.sport_group_800),
        900..999 to Sports.Sport("Mind sport", E.EXERCISE_TYPE_OTHER_WORKOUT, "workout", "Other", category = OTHER, nameRes = R.string.sport_group_900),
    )

    /** Codes that stand for their whole Health Connect type; the others that share it are narrower. */
    private val GENERAL = setOf(1, 2, 3, 6, 7, 9, 10, 11, 12, 13, 15, 16, 19, 20, 21, 24, 308, 315)

    /** The sport another app's workout is, from Health Connect's type. Null when that says too little to name it. */
    fun byHealthConnect(type: Int): Sports.Sport? {
        if (type == E.EXERCISE_TYPE_OTHER_WORKOUT) return null
        val all = TABLE.values.filter { it.healthConnect == type }
        return all.firstOrNull { it.code in GENERAL } ?: all.singleOrNull()
    }

    /** Every sport with a line of its own, in the table's order. */
    val all: Collection<Sports.Sport> get() = TABLE.values

    fun byCode(code: Int): Sports.Sport? =
        TABLE[code] ?: RANGES.firstOrNull { code in it.first }?.let { (_, s) -> s.copy(code = code) }
}
