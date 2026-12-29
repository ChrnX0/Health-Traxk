package club.touchtech.openmemeband.ui.hometest

import club.touchtech.openmemeband.protocol.features.UserProfile
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId

/** By how much a result is above the one of the day [since]. Unless it is [sure], chance alone may have made the difference. */
internal data class Change(val by: Double, val since: LocalDate, val sure: Boolean)

/** So many results are drawn in a chart, up to the latest. */
internal const val CHARTED = 12

/** The day of a Unix second. */
internal fun ZoneId.dayOf(at: Long): LocalDate = Instant.ofEpochSecond(at).atZone(this).toLocalDate()

/** In whole years, on that [day]. */
internal fun UserProfile.ageOn(day: LocalDate): Int = Period.between(birthday, day).years
