package club.touchtech.openmemeband.ui.overview

import club.touchtech.openmemeband.health.ExternalKinds
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.discovery.Estimate
import club.touchtech.openmemeband.protocol.discovery.Habits.Answer
import club.touchtech.openmemeband.protocol.discovery.Reading
import club.touchtech.openmemeband.protocol.overview.AreaView
import club.touchtech.openmemeband.protocol.overview.Change
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.protocol.overview.HealthNumbers
import club.touchtech.openmemeband.protocol.overview.Known
import club.touchtech.openmemeband.protocol.overview.Newest
import club.touchtech.openmemeband.protocol.overview.NumberKind
import club.touchtech.openmemeband.protocol.overview.Overview
import club.touchtech.openmemeband.protocol.overview.Place
import club.touchtech.openmemeband.protocol.overview.Standing
import club.touchtech.openmemeband.protocol.overview.Urgent
import java.time.LocalDate
import java.time.LocalTime

// What the tests of the general health make up: numbers and answers with no store behind them.

internal val today: LocalDate = LocalDate.now()

internal fun kind(key: String): NumberKind = HealthNumbers[key]!!

/** All there are: those the app knows of and one for each kind of Health Connect. */
internal val kinds = (HealthNumbers.ALL + ExternalKinds.ALL.flatMap { of -> of.numbers.map { it.first } }).distinctBy { it.key }

/** What is worth a word follows what one had before where it is a part of that: 40 here. */
internal fun change(key: String, by: Double, low: Double, high: Double, answer: Answer = if (by > 0) Answer.HIGHER else Answer.LOWER, days: Int = 28, forLength: Boolean = false) =
    Change(kind(key), null, answer, Estimate(by, low, high, days), noticeable = kind(key).noticeable?.from(40.0) ?: 1.0, forLength)

/** [kind] measured on each of the last [days] days, today left out. */
internal fun known(key: String, value: Double, days: Int, source: String? = null, app: String? = source, before: Long = 1) = Known(
    kind(key), source, List(days) { Reading(today.toEpochDay() - before - it, value) },
    newest = Newest((today.toEpochDay() - before) * 86_400 + 43_200, today.toEpochDay() - before, value, app),
)

/** All areas, with what is [known] of them. */
internal fun joined(vararg known: Known, given: List<Change> = emptyList(), standings: List<Standing> = emptyList(), urgent: List<Urgent> = emptyList()): Overview =
    Overview.of(today.toEpochDay(), known.toList(), given, standings, urgent)

internal fun area(area: HealthArea, vararg known: Known, given: List<Change> = emptyList(), standings: List<Standing> = emptyList(), urgent: List<Urgent> = emptyList()): AreaView =
    joined(*known, given = given, standings = standings, urgent = urgent).areas.single { it.area == area }

/** [days] days of three readings in the morning and three in the evening, each [systolic] over [diastolic]. */
internal fun readings(days: Int, systolic: Double, diastolic: Double) = List(days) { back ->
    listOf("07:00", "07:01", "07:02", "19:00", "19:01", "19:02").map { HomePressure.Reading(today.minusDays(1L + back).atTime(LocalTime.parse(it)), systolic, diastolic) }
}.flatten()

internal fun pressure(place: Place, readings: List<HomePressure.Reading>) = Standing.Pressure(HomePressure.period(readings, today.minusDays(1)), null, place)
