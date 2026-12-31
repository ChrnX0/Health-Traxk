package club.touchtech.openmemeband.ui.overview

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.overview.Weeks
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.LineButton
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.dateRange
import java.time.LocalDate

/** Every number week by week, beside what was usual for the person: first those out of it in the chosen week, each explained. */
@Composable
internal fun WeeksScreen(model: WeeksViewModel = viewModel()) {
    val navigator = nav
    val state by model.state.collectAsStateWithLifecycle()
    // Weeks back from the one that ends today.
    var back by rememberSaveable { mutableIntStateOf(0) }
    PushedScreen(stringResource(R.string.side_title), onBack = { navigator.back() }) {
        val rows = state
        if (rows == null) {
            item(key = "reading") { Reading() }
            return@PushedScreen
        }
        if (rows.isEmpty()) {
            item(key = "empty") { EmptyCard(stringResource(R.string.side_none), stringResource(R.string.side_need)) }
            return@PushedScreen
        }
        val chosen = Weeks.COUNT - 1 - back
        val week = rows.first().weeks[chosen]
        val there = rows.filter { it.weeks[chosen].average != null }
        val out = there.filter { it.weeks[chosen].place.let { p -> p == Weeks.Place.ABOVE || p == Weeks.Place.BELOW } }
        val usual = there.filter { it.weeks[chosen].place == Weeks.Place.USUAL }
        val unplaced = there.filter { it.weeks[chosen].place == null }
        item(key = "week") {
            SettingsCard(null) {
                Text(dateRange(LocalDate.ofEpochDay(week.first), LocalDate.ofEpochDay(week.last)), style = Omb.text.rowTitle, color = Omb.colors.text)
                BodyNote(
                    when {
                        out.isNotEmpty() -> counted(R.plurals.side_out_count, out.size)
                        usual.isNotEmpty() -> stringResource(R.string.side_all_usual)
                        else -> stringResource(R.string.side_need)
                    },
                )
                BodyNote(stringResource(R.string.side_legend))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (back < Weeks.COUNT - 1) LineButton(stringResource(R.string.side_before), { back++ })
                    if (back > 0) LineButton(stringResource(R.string.side_after), { back-- })
                }
            }
        }
        fun group(key: String, title: Int, of: List<Weeks.Row>) {
            if (of.isEmpty()) return
            item(key = "$key-title") { SectionTitle(stringResource(title)) }
            of.forEach { row -> item(key = row.kind.key) { RowCard(row, chosen) } }
        }
        group("out", R.string.side_out, out)
        group("usual", R.string.side_in, usual)
        group("unplaced", R.string.side_unplaced, unplaced)
        item(key = "how") { Explain(stringResource(R.string.side_how), stringResource(R.string.side_how_chance), modifier = Modifier.onPage()) }
    }
}

@Composable
private fun RowCard(row: Weeks.Row, chosen: Int) {
    val week = row.weeks[chosen]
    SettingsCard(null) {
        Text(numberName(row.kind), style = Omb.text.rowTitle, color = Omb.colors.text)
        week.average?.let { BodyNote(stringResource(R.string.side_value, numberText(row.kind, it, row.source))) }
        when (week.place) {
            Weeks.Place.ABOVE -> BodyNote(stringResource(R.string.side_above))
            Weeks.Place.BELOW -> BodyNote(stringResource(R.string.side_below))
            else -> {}
        }
        week.usual?.let { BodyNote(stringResource(R.string.side_usual, numberText(row.kind, it.start, row.source), numberText(row.kind, it.endInclusive, row.source))) }
        Strip(row, chosen)
        about(row.kind.key)?.let { Explain(stringResource(it), label = stringResource(R.string.side_what)) }
    }
}

/** The weeks in a line, the newest on the right: a mark in the middle is usual, raised above it, lowered below. Where nothing is known there is only a dot. */
@Composable
private fun Strip(row: Weeks.Row, chosen: Int) {
    val above = row.weeks.count { it.place == Weeks.Place.ABOVE }
    val below = row.weeks.count { it.place == Weeks.Place.BELOW }
    val said = stringResource(R.string.side_strip, above, below)
    val ink = row.kind.ink()
    val quiet = Omb.colors.textSecondary
    Canvas(Modifier.fillMaxWidth().height(40.dp).semantics { contentDescription = said }) {
        val step = size.width / row.weeks.size
        val mark = Size(step - 6.dp.toPx(), 10.dp.toPx())
        val round = CornerRadius(3.dp.toPx())
        row.weeks.forEachIndexed { i, week ->
            val left = i * step + 3.dp.toPx()
            val middle = size.height / 2 - mark.height / 2
            val top = when (week.place) {
                Weeks.Place.ABOVE -> 3.dp.toPx()
                Weeks.Place.BELOW -> size.height - mark.height - 3.dp.toPx()
                else -> middle
            }
            when {
                week.average == null -> drawCircle(quiet, 1.5.dp.toPx(), Offset(left + mark.width / 2, size.height / 2))
                week.place == null -> drawRoundRect(quiet, Offset(left, middle), mark, round, style = Stroke(1.dp.toPx()))
                else -> drawRoundRect(if (week.place == Weeks.Place.USUAL) quiet else ink, Offset(left, top), mark, round)
            }
            if (i == chosen) drawRoundRect(quiet, Offset(i * step + 1.dp.toPx(), 0f), Size(step - 2.dp.toPx(), size.height), round, style = Stroke(1.dp.toPx()))
        }
    }
}

/** What a number is, for somebody who never heard of it. Null for one of another app that this app has no words for. */
@StringRes
internal fun about(key: String): Int? = when (key) {
    "sleep" -> R.string.links_what_sleep
    "stress" -> R.string.links_what_stress
    "steps" -> R.string.links_what_steps
    "active" -> R.string.links_what_active
    "mood" -> R.string.links_what_mood
    "heart_rate" -> R.string.links_what_heart_rate
    "bright_light" -> R.string.links_what_bright
    "evening_light" -> R.string.links_what_evening
    "until_asleep" -> R.string.links_what_until_asleep
    "bedtime" -> R.string.links_what_bedtime
    "deep" -> R.string.side_what_deep
    "rem" -> R.string.side_what_rem
    "awake" -> R.string.side_what_awake
    "bedtime_off" -> R.string.side_what_bedtime_off
    "rating" -> R.string.side_what_rating
    "sleep_score" -> R.string.side_what_sleep_score
    "moves" -> R.string.side_what_moves
    "night_light" -> R.string.side_what_night_light
    "resting_hr" -> R.string.side_what_resting_hr
    "night_low" -> R.string.side_what_night_low
    "hrv" -> R.string.side_what_hrv
    "systolic" -> R.string.side_what_systolic
    "diastolic" -> R.string.side_what_diastolic
    "spo2" -> R.string.side_what_spo2
    "breathing" -> R.string.side_what_breathing
    "cpap_use" -> R.string.side_what_cpap_use
    "cpap_events" -> R.string.side_what_cpap_events
    "standing" -> R.string.side_what_standing
    "movement" -> R.string.side_what_movement
    "distance" -> R.string.side_what_distance
    "active_kcal" -> R.string.side_what_active_kcal
    "total_kcal" -> R.string.side_what_total_kcal
    "floors" -> R.string.side_what_floors
    "climb" -> R.string.side_what_climb
    "wheelchair" -> R.string.side_what_wheelchair
    "effort" -> R.string.side_what_effort
    "exercise" -> R.string.side_what_exercise
    "speed" -> R.string.side_what_speed
    "cadence" -> R.string.side_what_cadence
    "pedaling" -> R.string.side_what_pedaling
    "power" -> R.string.side_what_power
    "readiness" -> R.string.side_what_readiness
    "glucose" -> R.string.side_what_glucose
    "body_temp" -> R.string.side_what_body_temp
    "skin_temp" -> R.string.side_what_skin_temp
    "basal_temp" -> R.string.side_what_basal_temp
    "water" -> R.string.side_what_water
    "food" -> R.string.side_what_food
    "protein" -> R.string.side_what_protein
    "carbs" -> R.string.side_what_carbs
    "energy" -> R.string.side_what_energy
    "mindfulness" -> R.string.side_what_mindfulness
    "vo2" -> R.string.area_what_vo2
    "body_fat" -> R.string.area_what_body_fat
    "lean_mass" -> R.string.area_what_lean_mass
    "body_water" -> R.string.area_what_body_water
    "bone_mass" -> R.string.area_what_bone_mass
    "bmr" -> R.string.area_what_bmr
    "alerts" -> R.string.area_what_alerts
    "spo2_alerts" -> R.string.area_what_spo2_alerts
    "stress_alerts" -> R.string.area_what_stress_alerts
    else -> null
}
