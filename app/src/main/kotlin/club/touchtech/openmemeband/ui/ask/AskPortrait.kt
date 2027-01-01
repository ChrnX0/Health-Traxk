package club.touchtech.openmemeband.ui.ask

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.protocol.overview.Overview
import club.touchtech.openmemeband.protocol.overview.Reason
import club.touchtech.openmemeband.protocol.overview.Standing
import club.touchtech.openmemeband.ui.overview.ReadOn
import club.touchtech.openmemeband.ui.overview.changedBy
import club.touchtech.openmemeband.ui.overview.goal
import club.touchtech.openmemeband.ui.overview.hasAny
import club.touchtech.openmemeband.ui.overview.headline
import club.touchtech.openmemeband.ui.overview.knownParts
import club.touchtech.openmemeband.ui.overview.marginText
import club.touchtech.openmemeband.ui.overview.numberName
import club.touchtech.openmemeband.ui.overview.standingName
import club.touchtech.openmemeband.ui.overview.standingNote
import club.touchtech.openmemeband.ui.overview.standingValue
import club.touchtech.openmemeband.ui.overview.title
import club.touchtech.openmemeband.ui.overview.told
import club.touchtech.openmemeband.ui.overview.urgentFact
import club.touchtech.openmemeband.ui.overview.urgentTitle
import club.touchtech.openmemeband.ui.overview.verdict
import club.touchtech.openmemeband.ui.overview.word

/** What is usual of the nights, which the words of an urgent night need. */
internal val LocalUsualNights = compositionLocalOf<NightHistory?> { null }

/** Whether there is anything of the person to say, and so anything worth paying an AI to explain. */
internal val Overview.hasNumbers: Boolean get() = headline != Overview.Headline.NOTHING

/**
 * The four weeks as the tab Saúde has them, in lines: what can't wait, each area, what is recommended and what changed. It is what a broad question about
 * the health is answered with, and so it is also what goes to the AI. Where the dates are left out, a day is told by how long ago it was.
 */
@Composable
internal fun portraitLines(overview: Overview): List<String> {
    if (!overview.hasNumbers) return listOf(stringResource(R.string.ask_health_none))
    val dateless = LocalDateless.current
    val on = if (dateless) ReadOn.AGO else ReadOn.SCREEN
    val nights = LocalUsualNights.current
    val lines = mutableListOf(stringResource(R.string.ask_health_period), headline(overview), knownParts(overview))
    for (view in overview.areas) {
        view.reasons.forEach { reason ->
            val urgent = (reason as? Reason.Now)?.urgent ?: return@forEach
            lines += listOfNotNull(urgentTitle(urgent), nights?.let { urgentFact(urgent, it, on) }).joinToString(": ")
        }
    }
    for (view in overview.areas.filter { it.hasAny && it.foremost !is Reason.Now }) {
        val told = view.told(on = on)
        val area = stringResource(R.string.ask_health_area, stringResource(view.area.title), stringResource(view.state.word))
        lines += "$area: " + listOfNotNull(told.figure, told.line).joinToString(", ")
    }
    for (standing in overview.areas.flatMap { it.reasons }.mapNotNull { (it as? Reason.Limit)?.standing }) {
        // The note of a pressure names the days it was measured on.
        val note = if (dateless && standing is Standing.Pressure) null else standingNote(standing)
        val said = listOfNotNull(standingValue(standing), standing.goal?.let { stringResource(it) }, stringResource(standing.verdict), note)
        lines += standingName(standing) + ": " + said.joinToString(". ") { it.trimEnd('.') } + "."
    }
    for (change in overview.changes.filter { it.told }) {
        lines += numberName(change.kind) + ": " + changedBy(change).trimEnd('.') + ". " + marginText(change)
    }
    val missing = overview.areas.filter { !it.hasAny }.map { stringResource(it.area.title) }
    if (missing.isNotEmpty()) lines += stringResource(R.string.ask_health_missing, missing.joinToString(", "))
    return lines
}
