package club.touchtech.openmemeband.ui.overview

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.ExternalKinds
import club.touchtech.openmemeband.protocol.discovery.Reading
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.protocol.overview.HealthNumbers
import club.touchtech.openmemeband.protocol.overview.Known
import club.touchtech.openmemeband.protocol.overview.Newest
import club.touchtech.openmemeband.protocol.overview.NumberKind
import club.touchtech.openmemeband.protocol.overview.NumberView
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.pressure.PRESSURE
import club.touchtech.openmemeband.ui.today.Period
import java.time.LocalDate

// ---------------------------------------------------------------- The page that has all of a number

/** The page of [day] or, without one, of the last month: where a tap on the card of this number leads. Null for one that has no page. */
internal fun NumberView.page(day: LocalDate? = null): Route? = pageOf(kind, source, typed(newest, days), day)

/** The same of the day it was last measured. */
internal fun Known.page(): Route? = pageOf(kind, source, typed(newest, days), newest?.let { LocalDate.ofEpochDay(it.day) })

/** Whether the only value there is was written by the person: nothing was weighed. */
private fun typed(newest: Newest?, days: List<Reading>) = newest?.app == null && days.all { it.day == newest?.day }

private fun pageOf(kind: NumberKind, source: String?, typed: Boolean, day: LocalDate?): Route? {
    fun metric(of: Metric) = if (day != null) Route.MetricDetail(of, day) else Route.MetricDetail(of, period = Period.MONTH)
    if (source != null) return ofOthers(kind)
    return when (kind.key) {
        "sleep", "deep", "rem", "awake", "bedtime", "bedtime_off", "rating", "energy", "sleep_score", "until_asleep", "moves", "hrv", "breathing" ->
            if (day != null) Route.Sleep(day) else Route.Sleep(period = Period.MONTH)
        "evening_light", "night_light", "bright_light", "movement" -> Route.LightMovement(day)
        "resting_hr", "night_low", "heart_rate", "alerts" -> metric(Metric.HEART_RATE)
        "spo2", "spo2_alerts" -> metric(Metric.SPO2)
        "stress", "stress_alerts" -> metric(Metric.STRESS)
        "steps", "distance", "standing" -> metric(Metric.STEPS)
        "active_kcal" -> metric(Metric.CALORIES)
        "active" -> Route.ActiveMinutes(day)
        // A night goes by the evening it began, and a number by the day it ended.
        "cpap_use", "cpap_events" -> if (day != null) Route.CpapNight(day.minusDays(1)) else Route.Cpap
        // Worked out, not told by an app: the card that shows the two parts is on the page of the weight.
        "lean_mass" -> ofOthers(HealthNumbers.WEIGHT)
        "weight" -> if (typed) Route.SettingsSub(SettingsPage.PROFILE) else ofOthers(kind)
        "height" -> Route.SettingsSub(SettingsPage.PROFILE)
        "body_fat", "systolic", "diastolic" -> ofOthers(kind)
        "bmr" -> Route.Omron(OmronModel.SCALE)
        "vo2" -> Route.Vo2Max
        "walk6" -> Route.WalkTest
        "balance_open", "balance_closed" -> Route.BalanceTest
        "chair5" -> Route.ChairTest
        "stand_rise" -> Route.StandTest
        "exercise" -> Route.TrainingWeeks()
        "mood" -> Route.TraxkBand
        "symptoms" -> Route.Symptoms
        "mindfulness" -> Route.Breathing
        else -> null
    }
}

/** Of what comes from other apps each kind has a page, also one that this file never heard of. */
private fun ofOthers(kind: NumberKind): Route? = KIND_OF[kind.key]?.let { Route.OtherAppMetric(it) }

/** The kind of Health Connect that brings each number: a meal brings its protein too. */
private val KIND_OF: Map<String, String> = ExternalKinds.ALL.flatMap { of -> of.numbers.map { (number, _) -> number.key to of.key } }.toMap()

// ---------------------------------------------------------------- What else there is on a part of the health

internal class Link(val route: Route, @param:StringRes val title: Int, @param:DrawableRes val icon: Int)

/** The pages on [area] that none of its numbers [opened]. */
internal fun linksOf(area: HealthArea, opened: Set<Route>): List<Link> = when (area) {
    HealthArea.SLEEP -> listOf(
        Link(Route.Sleep(period = Period.MONTH), R.string.h_sleep, R.drawable.ic_bedtime),
        Link(Route.NightRecordings, R.string.rec_title, R.drawable.ic_waves),
        DISCOVERIES,
        Link(Route.SettingsSub(SettingsPage.DIARY_REMINDER), R.string.diary_ask_title, R.drawable.ic_event_note),
    )
    HealthArea.HEART -> listOf(
        Link(Route.MetricDetail(Metric.HEART_RATE, period = Period.MONTH), R.string.h_heart_rate, R.drawable.ic_monitor_heart),
        Link(Route.HeartMovers, R.string.movers_title, R.drawable.ic_favorite),
        DISCOVERIES,
    )
    HealthArea.PRESSURE -> listOf(
        Link(Route.OtherAppMetric(PRESSURE), R.string.hcx_k_pressure, R.drawable.ic_monitor_heart),
        Link(Route.Omron(OmronModel.PRESSURE), R.string.omron_monitor, R.drawable.ic_monitor_heart),
    )
    HealthArea.BREATHING -> listOf(
        Link(Route.Cpap, R.string.cpap_title, R.drawable.ic_air),
        Link(Route.MetricDetail(Metric.SPO2, period = Period.MONTH), R.string.today_blood_oxygen, R.drawable.ic_water_drop),
        Link(Route.NightRecordings, R.string.rec_title, R.drawable.ic_waves),
    )
    HealthArea.MOVEMENT -> listOf(
        Link(Route.MetricDetail(Metric.STEPS, period = Period.MONTH), R.string.h_steps, R.drawable.ic_directions_walk),
        Link(Route.ActiveMinutes(), R.string.active_title, R.drawable.ic_directions_run),
        Link(Route.LightMovement(), R.string.light_title, R.drawable.ic_light_mode),
    )
    HealthArea.FITNESS -> listOf(
        Link(Route.Vo2Max, R.string.trends_vo2, R.drawable.ic_monitor_heart),
        Link(Route.TrainingWeeks(), R.string.weeks_title, R.drawable.ic_nav_trends),
        Link(Route.Records, R.string.records_title, R.drawable.ic_trophy),
        Link(Route.StrengthLog, R.string.traxk_strength_title, R.drawable.ic_fitness_center),
        Link(Route.TrainingCalendar, R.string.traxk_plan_title, R.drawable.ic_calendar_today),
    )
    HealthArea.BODY -> listOf(
        Link(Route.OtherAppMetric("weight"), R.string.hcx_k_weight, R.drawable.ic_monitor_weight),
        Link(Route.Omron(OmronModel.SCALE), R.string.omron_scale, R.drawable.ic_monitor_weight),
        Link(Route.SettingsSub(SettingsPage.PROFILE), R.string.settings_profile, R.drawable.ic_accessibility),
    )
    HealthArea.RECOVERY -> listOf(
        Link(Route.MetricDetail(Metric.STRESS, period = Period.MONTH), R.string.explore_stress, R.drawable.ic_self_improvement),
        Link(Route.Breathing, R.string.traxk_breath_title, R.drawable.ic_air),
    )
    HealthArea.METABOLISM, HealthArea.FOOD -> listOf(
        Link(Route.SettingsSub(SettingsPage.OTHER_APPS), R.string.hcx_others_title, R.drawable.ic_apps),
        Link(Route.SettingsSub(SettingsPage.HEALTH_CONNECT), R.string.h_hc_title, R.drawable.ic_sync),
    )
    HealthArea.MIND -> listOf(
        Link(Route.Symptoms, R.string.traxk_symptom_title, R.drawable.ic_event_note),
        Link(Route.Breathing, R.string.traxk_breath_title, R.drawable.ic_air),
        Link(Route.TraxkBand, R.string.traxk_band_title, R.drawable.ic_watch),
        Link(Route.SettingsSub(SettingsPage.DIARY_REMINDER), R.string.diary_ask_title, R.drawable.ic_event_note),
    )
}.filter { it.route !in opened }

private val DISCOVERIES = Link(Route.Discoveries, R.string.disc_title, R.drawable.ic_search)
