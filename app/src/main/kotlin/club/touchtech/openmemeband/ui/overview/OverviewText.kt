package club.touchtech.openmemeband.ui.overview

import android.content.res.Resources
import android.icu.text.ListFormatter
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.ExternalKind
import club.touchtech.openmemeband.health.ExternalKinds
import club.touchtech.openmemeband.health.words
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.Training.Vo2Rating
import club.touchtech.openmemeband.protocol.discovery.DayNumbers
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.overview.AreaView
import club.touchtech.openmemeband.protocol.overview.Change
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.protocol.overview.HealthNumbers
import club.touchtech.openmemeband.protocol.overview.Known
import club.touchtech.openmemeband.protocol.overview.Newest
import club.touchtech.openmemeband.protocol.overview.NumberKind
import club.touchtech.openmemeband.protocol.overview.NumberView
import club.touchtech.openmemeband.protocol.overview.Overview
import club.touchtech.openmemeband.protocol.overview.Place
import club.touchtech.openmemeband.protocol.overview.Reason
import club.touchtech.openmemeband.protocol.overview.Standing
import club.touchtech.openmemeband.protocol.overview.Urgent
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.countedInTenths
import club.touchtech.openmemeband.ui.health.icon
import club.touchtech.openmemeband.ui.health.title
import club.touchtech.openmemeband.ui.pressure.PRESSURE
import club.touchtech.openmemeband.ui.settings.externalName
import club.touchtech.openmemeband.ui.settings.externalNameRes
import club.touchtech.openmemeband.ui.settings.externalText
import club.touchtech.openmemeband.ui.settings.icon
import club.touchtech.openmemeband.ui.settings.ink
import club.touchtech.openmemeband.ui.settings.number
import club.touchtech.openmemeband.ui.settings.otherAppName
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OmbColors
import club.touchtech.openmemeband.ui.today.asNote
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.dateRange
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.ui.today.fullDate
import club.touchtech.openmemeband.ui.today.insideText
import club.touchtech.openmemeband.ui.today.luxText
import club.touchtech.openmemeband.ui.today.minutesText
import club.touchtech.openmemeband.ui.today.rangeText
import club.touchtech.openmemeband.ui.today.timeFormat
import club.touchtech.openmemeband.ui.trends.hm
import club.touchtech.openmemeband.ui.trends.label
import club.touchtech.openmemeband.ui.trends.lengthOf
import club.touchtech.openmemeband.ui.trends.timesAnHour
import club.touchtech.openmemeband.ui.trends.uiLocale
import club.touchtech.openmemeband.ui.workouts.timeOfDay
import club.touchtech.openmemeband.ui.workouts.whenText
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// ---------------------------------------------------------------- The numbers

/** What a number is called, and the mark and the colour it goes by. */
private class Look(@param:StringRes val name: Int, @param:DrawableRes val icon: Int, val ink: (OmbColors) -> Color)

/** Of what this app's own devices tell, and the person. What only other apps tell looks here as it does on its own pages. */
private val LOOKS: Map<String, Look> = mapOf(
    "sleep" to Look(R.string.traxk_guide_duration, R.drawable.ic_bedtime, OmbColors::sleep),
    "deep" to Look(R.string.day_stage_deep, R.drawable.ic_bedtime, OmbColors::sleep),
    "rem" to Look(R.string.day_stage_rem, R.drawable.ic_bedtime, OmbColors::sleep),
    "awake" to Look(R.string.day_stage_awake, R.drawable.ic_visibility, OmbColors::sleep),
    "bedtime" to Look(R.string.traxk_patterns_bedtime, R.drawable.ic_schedule, OmbColors::sleep),
    "bedtime_off" to Look(R.string.traxk_sleep_cmp_off, R.drawable.ic_schedule, OmbColors::sleep),
    "rating" to Look(R.string.traxk_sleep_rating, R.drawable.ic_star, OmbColors::sleep),
    "sleep_score" to Look(R.string.traxk_table_sleep_score, R.drawable.ic_bedtime, OmbColors::sleep),
    "until_asleep" to Look(R.string.bed_title, R.drawable.ic_schedule, OmbColors::sleep),
    "moves" to Look(R.string.move_title, R.drawable.ic_vibration, OmbColors::sleep),
    "evening_light" to Look(R.string.light_before_sleep, R.drawable.ic_light_mode, OmbColors::energy),
    "night_light" to Look(R.string.light_while_asleep, R.drawable.ic_light_mode, OmbColors::energy),
    "bright_light" to Look(R.string.light_level_bright, R.drawable.ic_light_mode, OmbColors::energy),

    "resting_hr" to Look(NightMetric.RESTING_HR.title, NightMetric.RESTING_HR.icon, OmbColors::heart),
    "night_low" to Look(R.string.low_title, R.drawable.ic_monitor_heart, OmbColors::heart),
    "hrv" to Look(NightMetric.HRV.title, NightMetric.HRV.icon, OmbColors::heart),
    "heart_rate" to Look(R.string.ov_n_heart_rate, R.drawable.ic_monitor_heart, OmbColors::heart),
    "alerts" to Look(R.string.ov_n_alerts, R.drawable.ic_notifications, OmbColors::heart),

    "systolic" to Look(R.string.ov_n_systolic, R.drawable.ic_monitor_heart, OmbColors::heart),
    "diastolic" to Look(R.string.ov_n_diastolic, R.drawable.ic_monitor_heart, OmbColors::heart),

    "spo2" to Look(NightMetric.SPO2.title, NightMetric.SPO2.icon, OmbColors::water),
    "breathing" to Look(NightMetric.BREATHING.title, NightMetric.BREATHING.icon, OmbColors::sleep),
    "cpap_use" to Look(R.string.ov_n_cpap_use, R.drawable.ic_air, OmbColors::water),
    "cpap_events" to Look(R.string.ov_n_cpap_events, R.drawable.ic_air, OmbColors::water),
    "spo2_alerts" to Look(R.string.ov_n_spo2_alerts, R.drawable.ic_notifications, OmbColors::water),

    "steps" to Look(R.string.h_steps, R.drawable.ic_directions_walk, OmbColors::water),
    "active" to Look(R.string.active_title, R.drawable.ic_directions_run, OmbColors::move),
    "standing" to Look(R.string.prof_standing, R.drawable.ic_accessibility, OmbColors::move),
    "movement" to Look(R.string.ov_n_movement, R.drawable.ic_vibration, OmbColors::move),

    "effort" to Look(R.string.effort_title, R.drawable.ic_bolt, OmbColors::move),
    "walk6" to Look(R.string.walk6_title, R.drawable.ic_directions_walk, OmbColors::move),
    "balance_open" to Look(R.string.ov_n_balance_open, R.drawable.ic_one_leg, OmbColors::move),
    "balance_closed" to Look(R.string.ov_n_balance_closed, R.drawable.ic_one_leg, OmbColors::move),
    "chair5" to Look(R.string.ov_n_chair5, R.drawable.ic_chair, OmbColors::move),
    "stand_rise" to Look(R.string.ov_n_stand_rise, R.drawable.ic_bed, OmbColors::move),
    "exercise" to Look(R.string.traxk_plan_goal_week, R.drawable.ic_fitness_center, OmbColors::move),

    "readiness" to Look(R.string.readiness_title, R.drawable.ic_self_improvement, OmbColors::energy),
    "stress" to Look(R.string.explore_stress, R.drawable.ic_self_improvement, OmbColors::energy),
    "stress_alerts" to Look(R.string.ov_n_stress_alerts, R.drawable.ic_notifications, OmbColors::energy),

    "protein" to Look(R.string.ov_n_protein, R.drawable.ic_restaurant, OmbColors::move),
    "carbs" to Look(R.string.ov_n_carbs, R.drawable.ic_restaurant, OmbColors::move),

    "energy" to Look(R.string.traxk_diary_energy, R.drawable.ic_bolt, OmbColors::primary),
    "mood" to Look(R.string.traxk_mood_title, R.drawable.ic_mood, OmbColors::primary),
    "symptoms" to Look(R.string.ov_n_symptoms, R.drawable.ic_event_note, OmbColors::primary),
)

/** The kind of Health Connect that goes by the same key. */
internal val NumberKind.external: ExternalKind? get() = ExternalKinds.byKey(key)

/** The one name a number has on these pages, [inside] a sentence without its capital. */
@Composable
internal fun numberName(kind: NumberKind, inside: Boolean = false): String =
    (LOOKS[kind.key]?.let { stringResource(it.name) } ?: externalName(kind.key)).let { if (inside) it.insideText() else it }

/** The same name outside a screen. */
internal fun NumberKind.nameIn(resources: Resources): String = resources.getString(LOOKS[key]?.name ?: externalNameRes(key))

@get:DrawableRes
internal val NumberKind.icon: Int get() = LOOKS[key]?.icon ?: external?.icon ?: R.drawable.ic_monitor_heart

@Composable
internal fun NumberKind.ink(): Color = ink(Omb.colors)

/** The same of the colours [c], which on paper aren't those of the screen. */
internal fun NumberKind.ink(c: OmbColors): Color = LOOKS[key]?.ink?.invoke(c) ?: external?.ink(c) ?: c.primary

/** [value] as every page writes it. [source] is the other app that tells it, or null for this app's own devices. */
@Composable
internal fun numberText(kind: NumberKind, value: Double, source: String? = null): String {
    val whole = value.roundToInt()
    if (kind.told == NumberKind.Told.DAYS) return counted(R.plurals.count_days, whole)
    return when (kind.key) {
        "bedtime" -> timeFormat().format(LocalTime.MIN.plusMinutes(whole.mod(DAY_MINUTES).toLong()))
        "deep", "rem", "awake", "bedtime_off", "night_light", "bright_light", "cpap_use" -> hm(whole)
        "until_asleep" -> lengthOf(whole)
        "moves" -> timesAnHour(whole)
        "evening_light" -> luxText(whole)
        "rating", "energy", "mood" -> stringResource(R.string.ov_u_of_five, number(value, 1))
        "sleep_score", "readiness", "stress", "movement" -> number(value, 0)
        "night_low" -> stringResource(R.string.sleep_bpm, whole)
        "systolic", "diastolic" -> stringResource(R.string.ov_u_mmhg, number(value, 0))
        "cpap_events" -> number(value, 1)
        "active" -> minutesText(whole)
        "standing" -> stringResource(R.string.trends_hours, whole)
        "effort" -> counted(R.plurals.effort_points, whole)
        "walk6" -> stringResource(R.string.walk6_metres, whole)
        "stand_rise" -> stringResource(R.string.stand_bpm, value.roundToInt())
        "balance_open", "balance_closed", "chair5" -> stringResource(R.string.balance_seconds, number(value, 1))
        "vo2" -> if (source == null) stringResource(R.string.workouts_value_vo2, whole) else externalText(kind.key, value, null)
        "protein", "carbs" -> stringResource(R.string.ov_u_grams, number(value, 0))
        else -> externalText(kind.key, value, null)
    }
}

/** What a difference is rounded to: 2,300 steps are said, and not 2,318. */
private val NumberKind.step: Double
    get() = when (key) {
        "steps", "distance" -> 100.0
        "water" -> 50.0
        "active_kcal", "total_kcal", "food", "wheelchair" -> 10.0
        "rating", "energy", "mood", "weight", "body_fat", "breathing", "cpap_events", "body_temp", "basal_temp", "skin_temp", "speed" -> 0.1
        else -> 1.0
    }

/** How far apart two values of [kind] are, without a sign. */
@Composable
internal fun amountText(kind: NumberKind, amount: Double): String {
    // One that is told of isn't zero, so neither is what is written. Rounded as the page of the sleep rounds it, which has some of them too.
    val told = abs((amount / kind.step).roundToLong()).coerceAtLeast(1) * kind.step
    return when (kind.key) {
        "bedtime", "until_asleep" -> hm(told.roundToInt())
        "rating", "energy", "mood" -> number(told, 1)
        "sleep_score", "readiness", "stress" -> counted(R.plurals.effort_points, told.roundToInt())
        // As the page of the scale has it: "2 pontos percentuais" and "1,3 ponto percentual".
        "body_fat" -> countedInTenths(R.plurals.wt_points, told)
        else -> numberText(kind, told)
    }
}

/** Who measured it, by the name that the person knows. [app] is whoever stands behind the last value, where several are taken as one. */
@Composable
internal fun sourceName(kind: NumberKind, source: String?, app: String?): String = when {
    source != null -> otherAppName(source)
    // One that an app told has its source: without one it was worked out here.
    kind.key == "lean_mass" -> stringResource(R.string.ov_lean_worked_out)
    kind.key in OF_TESTS -> stringResource(R.string.home_tests)
    kind.key in OF_BODY -> if (app == null) stringResource(R.string.traxk_weight_typed) else otherAppName(app)
    kind.key in OF_CPAP -> stringResource(R.string.cpap_title)
    kind.key in OF_DIARY -> stringResource(R.string.ov_from_diary)
    kind.key == "mindfulness" -> stringResource(R.string.ov_from_app)
    else -> stringResource(R.string.today_band_button)
}

/** What the own scale and monitor measure, together with other apps, or the person typed. */
private val OF_BODY = setOf("weight", "height", "body_fat", "bmr", "systolic", "diastolic")
private val OF_CPAP = setOf("cpap_use", "cpap_events")
private val OF_TESTS = setOf("walk6", "balance_open", "balance_closed", "chair5", "stand_rise")
private val OF_DIARY = setOf("rating", "energy", "symptoms")
private const val DAY_MINUTES = 24 * 60

/** [names] as a sentence has them. Where the last one has an "and" of its own, that is the "and" of all: "humor, meditação e respiração". */
@Composable
internal fun listed(names: List<String>): String {
    val list = ListFormatter.getInstance(uiLocale())
    return if (names.size > 1 && list.format("", "") in names.last()) names.joinToString(", ") else list.format(names)
}

/** Days, or nights where the number is one of the night. */
@Composable
internal fun daysOf(kind: NumberKind, count: Int): String =
    counted(if (kind.compared == NumberKind.Compared.NIGHTS || kind.key in OF_NIGHTS) R.plurals.count_nights else R.plurals.count_days, count)

/** Numbers of a night that are compared as days are. */
private val OF_NIGHTS = setOf("sleep_score", "until_asleep", "moves", "evening_light", "night_light", "night_low", "breathing", "cpap_use", "cpap_events", "readiness", "skin_temp")

// ---------------------------------------------------------------- What changed

/** "Passos: 2.300 a mais", of a weight in how many days, and of a stage of the sleep that it is so for the length of the night. */
@Composable
internal fun changeText(change: Change): String {
    val up = change.by.value > 0
    val phrase = when {
        change.kind.ofClock -> if (up) R.string.traxk_patterns_later else R.string.traxk_patterns_earlier
        up -> R.string.traxk_patterns_more
        else -> R.string.traxk_patterns_less
    }
    val said = stringResource(phrase, numberName(change.kind), amountText(change.kind, change.by.value))
    return when {
        change.ofScale -> stringResource(R.string.ov_in, said, counted(R.plurals.count_days, change.by.nights))
        change.forLength -> stringResource(R.string.ov_for_length, said)
        else -> said
    }
}

/** The same where the number has already been named. */
@Composable
internal fun changedBy(change: Change): String {
    val up = change.by.value > 0
    val amount = amountText(change.kind, change.by.value)
    if (change.ofScale) return stringResource(if (up) R.string.ov_more_in else R.string.ov_less_in, amount, counted(R.plurals.count_days, change.by.nights))
    val phrase = when {
        change.kind.ofClock -> if (up) R.string.ov_later_than else R.string.ov_earlier_than
        change.forLength -> if (up) R.string.ov_more_as_long else R.string.ov_less_as_long
        up -> R.string.ov_more_than
        else -> R.string.ov_less_than
    }
    return stringResource(phrase, amount)
}

/** How sure one that is told is: from where to where it should be or, of a weight, what it goes beyond. */
@Composable
internal fun marginText(change: Change): String {
    if (change.ofScale) {
        val beyond = if (change.kind == HealthNumbers.WEIGHT) R.string.wt_more_than_water else R.string.wt_more_than_error
        return stringResource(beyond, amountText(change.kind, change.noticeable))
    }
    val (least, most) = listOf(change.by.low, change.by.high).sortedBy { abs(it) }
    return stringResource(R.string.traxk_exp_margin, rangeText(amountText(change.kind, least), amountText(change.kind, most)))
}

/** What the four weeks before say of a number, in sentences, whether or not it changed. */
@Composable
internal fun changeSentences(change: Change): List<String> = when {
    change.told -> listOf(changedBy(change), marginText(change))
    change.ofScale -> {
        val within = if (change.kind == HealthNumbers.WEIGHT) R.string.wt_may_be_water else R.string.wt_may_be_error
        listOf(stringResource(within, amountText(change.kind, change.noticeable)))
    }
    change.answer == Habits.Answer.ALIKE -> listOf(stringResource(R.string.ov_alike))
    else -> listOf(stringResource(R.string.ov_unknown))
}

/** The weight and the fat have an account of their own, from one weighing to another. */
internal val Change.ofScale: Boolean get() = kind == HealthNumbers.WEIGHT || kind == HealthNumbers.BODY_FAT

// ---------------------------------------------------------------- What is published for every adult

/** What was held against something published. */
@Composable
internal fun standingName(standing: Standing): String = stringResource(
    when (standing) {
        is Standing.Sleep -> R.string.traxk_guide_duration
        is Standing.Activity -> R.string.ov_a_active
        is Standing.Strength -> R.string.ov_a_strength
        is Standing.Pressure -> R.string.ov_a_pressure
        is Standing.Cpap -> R.string.ov_a_cpap
        is Standing.RestingHr -> R.string.ov_a_resting
        is Standing.Oxygen -> R.string.ov_a_oxygen
    },
)

/** What the person has of it. Null for a pressure of which no reading counts. */
@Composable
internal fun standingValue(standing: Standing): String? = when (standing) {
    is Standing.Sleep -> numberText(HealthNumbers.SLEEP, standing.average.value)
    is Standing.Activity -> minutesText(standing.points)
    is Standing.Strength -> countedInTenths(R.plurals.ov_u_days, standing.days)
    is Standing.Pressure -> standing.period.all?.let { pressureText(it) }
    is Standing.Cpap -> stringResource(R.string.ov_u_of, standing.long, standing.nights)
    is Standing.RestingHr -> numberText(HealthNumbers.RESTING_HR, standing.average.value)
    is Standing.Oxygen -> numberText(HealthNumbers.SPO2, standing.average.value)
}

@Composable
private fun pressureText(average: HomePressure.Average): String = externalText(PRESSURE, average.systolic.toDouble(), average.diastolic.toDouble())

/** What is recommended of it. Null for what is only told when it is far from normal. */
@get:StringRes
internal val Standing.goal: Int?
    get() = when (this) {
        is Standing.Sleep -> R.string.ov_goal_sleep
        is Standing.Activity -> R.string.ov_goal_active
        is Standing.Strength -> R.string.ov_goal_strength
        is Standing.Pressure -> R.string.ov_goal_pressure
        is Standing.Cpap -> R.string.ov_goal_cpap
        is Standing.RestingHr, is Standing.Oxygen -> null
    }

/** Where it stands, in a word or two. */
@get:StringRes
internal val Standing.verdict: Int
    get() = when (this) {
        is Standing.RestingHr -> R.string.ov_v_above
        is Standing.Oxygen -> R.string.ov_v_under
        is Standing.Pressure -> when (place) {
            Place.MISSED -> R.string.bp_high
            Place.MET, Place.CLOSE -> R.string.bp_normal
            Place.UNKNOWN -> R.string.ov_v_unknown
        }
        else -> when (place) {
            Place.MET -> R.string.ov_v_met
            Place.CLOSE -> R.string.ov_v_close
            Place.MISSED -> R.string.ov_v_missed
            Place.UNKNOWN -> R.string.ov_v_unknown
        }
    }

/** What its figure, its goal and its verdict don't say yet: what it is an average of, and what to do. Null where they say it all. */
@Composable
internal fun standingNote(standing: Standing): String? {
    val said = when (standing) {
        is Standing.Sleep -> emptyList()
        is Standing.Activity -> listOf(stringResource(R.string.ov_said_active, counted(R.plurals.count_weeks, standing.weeks)))
        is Standing.Strength -> listOf(stringResource(R.string.ov_said_strength, counted(R.plurals.count_weeks, standing.weeks)))
        is Standing.Pressure -> pressureSaid(standing.period, standing.place)
        is Standing.Cpap -> if (standing.untold > 0) listOf(stringResource(R.string.ov_said_cpap_untold, counted(R.plurals.count_nights, standing.untold))) else emptyList()
        is Standing.RestingHr -> listOf(stringResource(R.string.ov_said_resting))
        is Standing.Oxygen -> listOf(stringResource(R.string.ov_said_oxygen))
    }
    val unsure = standing.place == Place.UNKNOWN && standing !is Standing.Pressure
    return (said + listOfNotNull(if (unsure) stringResource(R.string.ov_said_not_sure) else null)).joinToString(" ").ifEmpty { null }
}

/** As the page of the pressure says it. */
@Composable
private fun pressureSaid(period: HomePressure.Period, place: Place): List<String> {
    val all = period.all ?: return listOf(stringResource(R.string.bp_none_counts))
    if (all.readings == 1) return listOf(stringResource(R.string.bp_only_one))
    val says = when (place) {
        Place.MISSED -> R.string.bp_high_sub
        Place.MET, Place.CLOSE -> null
        Place.UNKNOWN -> if (all.high) R.string.bp_so_far_high else R.string.bp_so_far_normal
    }
    return listOfNotNull(stringResource(R.string.ov_said_pressure, measuredIn(period, all), dateRange(period.from, period.to)), says?.let { stringResource(it) })
}

/** "16 medidas em 7 dias". */
@Composable
private fun measuredIn(period: HomePressure.Period, of: HomePressure.Average): String =
    stringResource(R.string.occ_times_in_days, counted(R.plurals.count_measured, of.readings), counted(R.plurals.count_days, period.days))

/** What the dashed line of the days of a number is, which stands at [limit]. */
@Composable
internal fun limitText(kind: NumberKind, limit: Double): String = when (kind.key) {
    "sleep", "cpap_use" -> stringResource(R.string.ov_limit_least, counted(R.plurals.count_hours, (limit / 60).roundToInt()))
    "spo2" -> stringResource(R.string.ov_limit_told, numberText(kind, limit))
    else -> stringResource(R.string.ov_limit_normal, numberText(kind, limit))
}

// ---------------------------------------------------------------- What can't wait

@Composable
internal fun urgentTitle(urgent: Urgent): String = stringResource(
    when (urgent) {
        is Urgent.Night -> if (urgent.alert.nights.size > 1) R.string.sentinel_morning_heading_two else R.string.sentinel_morning_heading
        is Urgent.Pressure -> R.string.bp_alarm
        is Urgent.Fever -> R.string.ov_fever
        is Urgent.Glucose -> if (urgent.low) R.string.ov_glucose_low else R.string.ov_glucose_high
    },
)

/** What was measured and when. [history] has what is usual for the nights. */
@Composable
internal fun urgentFact(urgent: Urgent, history: NightHistory, on: ReadOn = ReadOn.SCREEN): String {
    @Composable
    fun measured(at: Long, value: String) = stringResource(R.string.ov_measured_at, on.moment(at), value)
    return when (urgent) {
        // One line for each signal, as the notice of the morning has it.
        is Urgent.Night -> urgent.alert.worst.words(LocalResources.current, history).joinToString("\n")
        is Urgent.Pressure -> measured(urgent.at, externalText(PRESSURE, urgent.systolic, urgent.diastolic))
        is Urgent.Fever -> measured(urgent.at, externalText("body_temp", urgent.value, null))
        is Urgent.Glucose -> measured(urgent.at, externalText("glucose", urgent.value, null))
    }
}

/** The same, and what to do now, in whole sentences. */
@Composable
internal fun urgentSentences(urgent: Urgent, history: NightHistory): List<String> {
    val fact = urgentFact(urgent, history)
    val now = stringResource(
        when (urgent) {
            is Urgent.Night -> R.string.sentinel_morning_ending
            is Urgent.Pressure -> R.string.bp_alarm_sub
            is Urgent.Fever -> R.string.ov_fever_sub
            is Urgent.Glucose -> if (urgent.low) R.string.ov_glucose_low_sub else R.string.ov_glucose_high_sub
        },
    )
    return if (urgent is Urgent.Night) listOf("$fact\n$now") else listOf(fact, now)
}

// ---------------------------------------------------------------- The parts of the health

@get:StringRes
internal val HealthArea.title: Int
    get() = when (this) {
        HealthArea.SLEEP -> R.string.ov_area_sleep
        HealthArea.HEART -> R.string.ov_area_heart
        HealthArea.PRESSURE -> R.string.ov_area_pressure
        HealthArea.BREATHING -> R.string.ov_area_breathing
        HealthArea.MOVEMENT -> R.string.ov_area_movement
        HealthArea.FITNESS -> R.string.ov_area_fitness
        HealthArea.BODY -> R.string.ov_area_body
        HealthArea.RECOVERY -> R.string.ov_area_recovery
        HealthArea.METABOLISM -> R.string.ov_area_metabolism
        HealthArea.FOOD -> R.string.ov_area_food
        HealthArea.MIND -> R.string.ov_area_mind
    }

@get:DrawableRes
internal val HealthArea.icon: Int
    get() = when (this) {
        HealthArea.SLEEP -> R.drawable.ic_bedtime
        HealthArea.HEART -> R.drawable.ic_favorite
        HealthArea.PRESSURE -> R.drawable.ic_monitor_heart
        HealthArea.BREATHING -> R.drawable.ic_air
        HealthArea.MOVEMENT -> R.drawable.ic_directions_walk
        HealthArea.FITNESS -> R.drawable.ic_fitness_center
        HealthArea.BODY -> R.drawable.ic_monitor_weight
        HealthArea.RECOVERY -> R.drawable.ic_self_improvement
        HealthArea.METABOLISM -> R.drawable.ic_thermostat
        HealthArea.FOOD -> R.drawable.ic_restaurant
        HealthArea.MIND -> R.drawable.ic_mood
    }

/** The app's one hue per subject. */
@Composable
internal fun HealthArea.ink(): Color = when (this) {
    HealthArea.SLEEP -> Omb.colors.sleep
    HealthArea.HEART, HealthArea.PRESSURE -> Omb.colors.heart
    HealthArea.BREATHING -> Omb.colors.water
    HealthArea.MOVEMENT, HealthArea.FITNESS, HealthArea.FOOD -> Omb.colors.move
    HealthArea.RECOVERY -> Omb.colors.energy
    HealthArea.BODY, HealthArea.METABOLISM, HealthArea.MIND -> Omb.colors.primary
}

/** What brings data to a part that has none. */
@get:StringRes
internal val HealthArea.bring: Int
    get() = when (this) {
        HealthArea.SLEEP -> R.string.ov_bring_sleep
        HealthArea.HEART, HealthArea.RECOVERY -> R.string.ov_bring_wear
        HealthArea.PRESSURE -> R.string.ov_bring_pressure
        HealthArea.BREATHING -> R.string.ov_bring_breathing
        HealthArea.MOVEMENT -> R.string.ov_bring_movement
        HealthArea.FITNESS -> R.string.ov_bring_fitness
        HealthArea.BODY -> R.string.ov_bring_body
        HealthArea.METABOLISM, HealthArea.FOOD -> R.string.ov_bring_other
        HealthArea.MIND -> R.string.ov_bring_mind
    }

@get:StringRes
internal val AreaView.State.word: Int
    get() = when (this) {
        AreaView.State.ATTENTION -> R.string.ov_state_attention
        AreaView.State.CHANGED -> R.string.ov_state_changed
        AreaView.State.RECOMMENDED -> R.string.ov_state_recommended
        AreaView.State.STEADY -> R.string.ov_state_steady
        AreaView.State.LEARNING -> R.string.ov_state_learning
        AreaView.State.MISSING -> R.string.ov_state_missing
    }

@get:DrawableRes
internal val AreaView.State.icon: Int
    get() = when (this) {
        AreaView.State.ATTENTION -> R.drawable.ic_exclamation
        AreaView.State.CHANGED -> R.drawable.ic_swap_vert
        AreaView.State.RECOMMENDED -> R.drawable.ic_check
        AreaView.State.STEADY -> R.drawable.ic_remove
        AreaView.State.LEARNING -> R.drawable.ic_schedule
        AreaView.State.MISSING -> R.drawable.ic_add
    }

/** What a part says at first sight: a figure, where one number speaks for it, and a [line] on what that is. */
internal class Told(val figure: String?, val line: String)

/** [vo2] is how that one stands, where it is known. */
@Composable
internal fun AreaView.told(vo2: Vo2Rating? = null, on: ReadOn = ReadOn.SCREEN): Told = when (val first = foremost) {
    is Reason.Now -> told(first.urgent, on)
    is Reason.Limit -> Told(standingValue(first.standing), stringResource(line(first.standing)))
    is Reason.Changed -> Told(numbers.firstOrNull { it.kind == first.change.kind }?.figure(), changeText(first.change))
    null -> plain(vo2, on)
}

/** What the number of an area is, where nothing has to be said of it. */
@Composable
private fun AreaView.plain(vo2: Vo2Rating?, on: ReadOn): Told {
    // Of a pressure with too few readings the average says more than the last one, which swings.
    val open = reasons.firstNotNullOfOrNull { (it as? Reason.Limit)?.standing as? Standing.Pressure }
    if (open != null) return Told(standingValue(open), stringResource(if (open.period.all?.readings == 1) R.string.ov_line_pressure_one else R.string.ov_line_pressure_open))
    val number = lead ?: return old.firstOrNull()?.told(on) ?: Told(null, stringResource(R.string.ov_line_nothing))
    val name = numberName(number.kind)
    if (vo2 != null && number.kind == HealthNumbers.VO2) return Told(number.figure(), stringResource(R.string.control_value, name, ratingText(vo2).insideText()))
    val day = number.day()
    val line = when {
        day != null -> stringResource(R.string.today_sub, name, on.day(day))
        number.kind.told == NumberKind.Told.DAYS -> stringResource(R.string.ov_line_days, name)
        else -> stringResource(R.string.ov_line_average, name, daysOf(number.kind, number.known))
    }
    return Told(number.figure(), line)
}

/** The day that a number is of: the last that was measured or, as one alone is no average, the only one. Null for what is told of several. */
private fun NumberView.day(period: HomePressure.Period? = null): LocalDate? = when (kind.told) {
    NumberKind.Told.LATEST -> newest?.day
    NumberKind.Told.AVERAGE -> if ((period?.all?.readings ?: known) == 1) days.last().day else null
    NumberKind.Told.DAYS -> null
}?.let(LocalDate::ofEpochDay)

/** "Bom para sua idade", as the page of the VO₂ max says it. */
@Composable
internal fun ratingText(vo2: Vo2Rating): String = stringResource(R.string.trends_vo2_rating, stringResource(vo2.label()))

@Composable
internal fun NumberView.figure(): String? = value?.let { numberText(kind, it, source) }

/** The last there is of a number that has no day in the four weeks that counts. */
@Composable
internal fun Known.told(on: ReadOn = ReadOn.SCREEN): Told {
    val last = newest ?: return Told(null, numberName(kind))
    return Told(numberText(kind, last.value, source), since(numberName(kind), LocalDate.ofEpochDay(last.day), on))
}

/** "Peso · 3 de nov.", and of a day that isn't over yet that it is so until now. */
@Composable
private fun since(name: String, day: LocalDate, on: ReadOn): String =
    if (on == ReadOn.SCREEN && day == currentDate()) stringResource(R.string.ov_line_so_far, name) else stringResource(R.string.today_sub, name, on.day(day))

@Composable
private fun told(urgent: Urgent, on: ReadOn): Told {
    @Composable
    fun last(key: String, at: Long) = stringResource(R.string.today_sub, externalName(key), on.moment(at))
    return when (urgent) {
        is Urgent.Night -> Told(null, stringResource(R.string.ov_line_night))
        is Urgent.Pressure -> Told(externalText(PRESSURE, urgent.systolic, urgent.diastolic), last(PRESSURE, urgent.at))
        is Urgent.Fever -> Told(externalText("body_temp", urgent.value, null), last("body_temp", urgent.at))
        is Urgent.Glucose -> Told(externalText("glucose", urgent.value, null), last("glucose", urgent.at))
    }
}

@StringRes
private fun line(standing: Standing): Int = when (standing) {
    is Standing.Sleep -> R.string.ov_line_sleep
    is Standing.Activity -> R.string.ov_line_active
    is Standing.Strength -> R.string.ov_a_strength
    is Standing.Pressure -> if (standing.place == Place.MISSED) R.string.ov_line_pressure_high else R.string.ov_line_pressure_normal
    is Standing.Cpap -> R.string.ov_line_cpap
    is Standing.RestingHr -> R.string.ov_line_resting
    is Standing.Oxygen -> R.string.ov_line_oxygen
}

/** Where a day is read: on a screen it is named beside today, and on paper, which is read some other day, by its date. */
internal enum class ReadOn {
    SCREEN, PAPER,

    /** For what leaves the phone without its dates: a day is how long ago it was. */
    AGO,
}

@Composable
internal fun ReadOn.day(day: LocalDate): String = when (this) {
    ReadOn.SCREEN -> dayName(day, inside = true)
    ReadOn.PAPER -> fullDate(uiLocale()).format(day)
    ReadOn.AGO -> {
        val ago = (currentDate().toEpochDay() - day.toEpochDay()).toInt()
        if (ago == 0) stringResource(R.string.ask_ai_today) else pluralStringResource(R.plurals.ask_ai_days_ago, ago, ago)
    }
}

@Composable
internal fun ReadOn.moment(at: Long): String =
    if (this == ReadOn.SCREEN) whenText(at, inside = true)
    else stringResource(R.string.workouts_day_at, day(Instant.ofEpochSecond(at).atZone(currentZone()).toLocalDate()), timeOfDay(at))

/**
 * Whose name stands under a figure. Where the figure is the last value (a weight), it may come from elsewhere than the days before it, as one typed after the other
 * app's: then it is that last one that is named, and not [source].
 */
private fun namedBy(kind: NumberKind, source: String?, newest: Newest?): String? =
    source.takeUnless { kind.told == NumberKind.Told.LATEST && newest != null && newest.app != source }

/** Under a figure: who measured it and what it is of, "Pulseira · média de 26 noites". [period] are the days that the average of a pressure is of. */
@Composable
internal fun NumberView.origin(period: HomePressure.Period? = null, on: ReadOn = ReadOn.SCREEN): String {
    val name = sourceName(kind, namedBy(kind, source, newest), newest?.app)
    val day = day(period)
    val of = when {
        day != null -> on.day(day)
        kind.told == NumberKind.Told.DAYS -> stringResource(R.string.ov_period).insideText()
        else -> stringResource(R.string.ov_mean_of, period?.all?.let { measuredIn(period, it) } ?: daysOf(kind, known)).insideText()
    }
    return stringResource(R.string.today_sub, name, of)
}

/** The same of one that has no day in the four weeks that counts. */
@Composable
internal fun Known.origin(on: ReadOn = ReadOn.SCREEN): String {
    val name = sourceName(kind, namedBy(kind, source, newest), newest?.app)
    val day = newest?.let { LocalDate.ofEpochDay(it.day) } ?: return name
    return since(name, day, on)
}

/** What a single day has of a number: "7h 12m", or "2 avisos" of one that is told by its days. */
@Composable
internal fun ofDay(kind: NumberKind, value: Double, source: String?): String = when {
    kind.told != NumberKind.Told.DAYS -> numberText(kind, value, source)
    kind.key == "symptoms" -> counted(R.plurals.count_symptoms, value.roundToInt())
    // Planned workouts add up their minutes, as their own page tells them.
    kind.key == "planned" -> hm(value.roundToInt())
    else -> counted(R.plurals.count_warnings, value.roundToInt())
}

// ---------------------------------------------------------------- The whole

/** So many parts are named in the headline. More than these are counted. */
private const val NAMED = 3

/** "Sono e pressão arterial pedem atenção". */
@Composable
internal fun headline(overview: Overview): String {
    if (overview.headline == Overview.Headline.LEARNING) return stringResource(R.string.ov_head_learning)
    val asking = overview.areas.filter { it.state == AreaView.State.ATTENTION }
    if (asking.isEmpty()) return stringResource(R.string.ov_head_calm)
    if (asking.size > NAMED) return pluralStringResource(R.plurals.ov_head_areas, asking.size, asking.size)
    val names = asking.mapIndexed { i, view -> view.asks().let { if (i > 0) it.insideText() else it } }
    return pluralStringResource(R.plurals.ov_head_needs, asking.size, listed(names))
}

/** What of an area needs attention, by a name that can stand beside others in a sentence: those of some areas have an "and" of their own. */
@Composable
private fun AreaView.asks(): String = when ((foremost as? Reason.Now)?.urgent) {
    is Urgent.Night -> stringResource(R.string.readiness_title)
    is Urgent.Fever -> externalName("body_temp")
    is Urgent.Glucose -> externalName("glucose")
    is Urgent.Pressure, null -> stringResource(area.title)
}

/** "9 de 11 áreas com dados · 2 mudaram". */
@Composable
internal fun knownParts(overview: Overview): String {
    val known = stringResource(R.string.ov_head_known, overview.known.size, overview.areas.size)
    val changed = overview.areas.count { view -> view.numbers.any { it.change?.told == true } }
    return if (changed == 0) known else stringResource(R.string.today_sub, known, pluralStringResource(R.plurals.ov_head_changed, changed, changed))
}

/** How many were compared and what became of those that aren't told of. */
@Composable
internal fun compared(changes: List<Change>): String {
    if (changes.isEmpty()) return stringResource(R.string.traxk_sleep_cmp_need_more, counted(R.plurals.count_days, DayNumbers.MIN_DAYS))
    val alike = changes.count { it.answer == Habits.Answer.ALIKE }
    val unknown = changes.count { it.answer == Habits.Answer.UNKNOWN }
    val counts = listOfNotNull(
        pluralStringResource(R.plurals.ov_compared, changes.size, changes.size),
        if (alike > 0) stringResource(R.string.ov_compared_alike, alike) else null,
        if (unknown > 0) stringResource(R.string.ov_compared_unknown, unknown) else null,
    ).reduce { one, next -> stringResource(R.string.today_sub, one, next) }
    return if (changes.any { it.told }) counts else "${stringResource(R.string.ov_changes_none)} $counts"
}
