package club.touchtech.openmemeband.ui.overview

import androidx.annotation.StringRes
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.discovery.DayLinks
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.overview.HealthNumbers
import club.touchtech.openmemeband.protocol.overview.NumberKind
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb

/** What went along with what between the parts of the health: each with both sides in numbers, and what each number is. */
@Composable
internal fun LinksScreen(model: LinksViewModel = viewModel()) {
    val navigator = nav
    val state by model.state.collectAsStateWithLifecycle()
    PushedScreen(stringResource(R.string.links_title), onBack = { navigator.back() }) {
        val links = state
        if (links == null) {
            item(key = "reading") { Reading() }
            return@PushedScreen
        }
        val told = links.filter { it.answer == Habits.Answer.HIGHER || it.answer == Habits.Answer.LOWER }
        val alike = links.filter { it.answer == Habits.Answer.ALIKE }
        val unsure = links.size - told.size - alike.size
        item(key = "answer") {
            when {
                links.isEmpty() -> EmptyCard(stringResource(R.string.links_none_yet), stringResource(R.string.links_need))
                told.isEmpty() -> EmptyCard(stringResource(R.string.links_none_told), counted(R.plurals.links_compared, links.size))
                else -> EmptyCard(counted(R.plurals.links_told, told.size), counted(R.plurals.links_compared, links.size))
            }
        }
        told.forEach { link -> item(key = "told-${link.cause}-${link.effect}") { LinkCard(link) } }
        if (alike.isNotEmpty()) {
            item(key = "alike-title") { SectionTitle(stringResource(R.string.links_alike)) }
            alike.forEach { link -> item(key = "alike-${link.cause}-${link.effect}") { LinkCard(link) } }
        }
        if (unsure > 0) item(key = "unsure") { SettingsCard(null) { BodyNote(counted(R.plurals.links_unsure, unsure)) } }
        item(key = "habits") {
            RowGroup { row { NavRow(stringResource(R.string.disc_title), stringResource(R.string.links_habits), R.drawable.ic_search) { navigator.push(Route.Discoveries) } } }
        }
        item(key = "how") { Explain(stringResource(R.string.links_how), stringResource(R.string.links_how_sure), stringResource(R.string.links_how_cause), modifier = Modifier.onPage()) }
    }
}

/** The words of one number as a cause: what its days with much of it and with little are called. */
private class Cause(@StringRes val much: Int, @StringRes val little: Int)

private fun causeOf(key: String): Cause = when (key) {
    "sleep" -> Cause(R.string.links_sleep_much, R.string.links_sleep_little)
    "active" -> Cause(R.string.links_active_much, R.string.links_active_little)
    "bright_light" -> Cause(R.string.links_bright_much, R.string.links_bright_little)
    "evening_light" -> Cause(R.string.links_evening_much, R.string.links_evening_little)
    else -> Cause(R.string.links_mood_much, R.string.links_mood_little)
}

/** What a number is, for somebody who never heard of it. */
@StringRes
private fun meaning(key: String): Int = when (key) {
    "sleep" -> R.string.links_what_sleep
    "stress" -> R.string.links_what_stress
    "steps" -> R.string.links_what_steps
    "active" -> R.string.links_what_active
    "mood" -> R.string.links_what_mood
    "heart_rate" -> R.string.links_what_heart_rate
    "bright_light" -> R.string.links_what_bright
    "evening_light" -> R.string.links_what_evening
    "until_asleep" -> R.string.links_what_until_asleep
    else -> R.string.links_what_bedtime
}

/** What a link says, in two sentences: the card shows them, and they are what goes to the AI. */
@Composable
internal fun linkSentences(link: DayLinks.Link): Pair<String, String> {
    val cause = HealthNumbers[link.cause]
    val effect = HealthNumbers[link.effect]
    val words = causeOf(link.cause)
    val name = numberName(effect)
    val title = stringResource(
        R.string.links_said, stringResource(words.much),
        when (link.answer) {
            Habits.Answer.ALIKE -> stringResource(R.string.links_same, name)
            else -> stringResource(higherOrLower(effect, link.answer), name, amountText(effect, link.by.value))
        },
    )
    val sides = stringResource(
        R.string.links_sides, numberText(effect, link.with), stringResource(words.little), numberText(effect, link.without),
        counted(R.plurals.count_days, link.by.nights),
    )
    return title to sides
}

/** One link: what was found in a sentence, both sides in numbers, and behind a tap what the two numbers are. */
@Composable
internal fun LinkCard(link: DayLinks.Link) {
    val cause = HealthNumbers[link.cause]
    val (title, sides) = linkSentences(link)
    SettingsCard(null) {
        Text(title, style = Omb.text.rowTitle, color = Omb.colors.text)
        BodyNote(sides)
        Explain(stringResource(meaning(link.effect)), stringResource(meaning(cause.key)), label = stringResource(R.string.links_what))
    }
}

private fun higherOrLower(effect: NumberKind, answer: Habits.Answer): Int = when {
    effect.ofClock -> if (answer == Habits.Answer.HIGHER) R.string.links_later else R.string.links_earlier
    else -> if (answer == Habits.Answer.HIGHER) R.string.links_higher else R.string.links_lower
}
