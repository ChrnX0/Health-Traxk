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
import club.touchtech.openmemeband.protocol.overview.HealthNumbers
import club.touchtech.openmemeband.protocol.overview.HeartScore
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.LineButton
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.ui.workouts.oneDecimal
import java.time.LocalDate
import kotlin.math.roundToInt

/** The score of heart health: the number where all eight parts are known, and under it each part with what it came from and what it lacks. */
@Composable
internal fun HeartScoreScreen(model: HeartScoreViewModel = viewModel()) {
    val navigator = nav
    val state by model.state.collectAsStateWithLifecycle()
    PushedScreen(stringResource(R.string.le8_title), onBack = { navigator.back() }) {
        val s = state
        if (s == null) {
            item(key = "reading") { Reading() }
            return@PushedScreen
        }
        if (s.child) {
            item(key = "child") { SettingsCard(null) { BodyNote(stringResource(R.string.le8_child)) } }
            return@PushedScreen
        }
        item(key = "total") {
            SettingsCard(null) {
                val total = HeartScore.total(s.points)
                if (total == null) {
                    Text(stringResource(R.string.le8_missing, HeartScore.Part.entries.size - s.points.size), style = Omb.text.cardTitle, color = Omb.colors.text)
                    BodyNote(stringResource(R.string.le8_missing_note))
                } else {
                    Text(stringResource(R.string.le8_total, total), style = Omb.text.cardTitle, color = Omb.colors.text)
                    BodyNote(stringResource(if (total >= 80) R.string.le8_high else if (total >= 50) R.string.le8_moderate else R.string.le8_low))
                }
                LineButton(stringResource(R.string.le8_answer), { navigator.push(Route.HealthHeartAnswers) })
            }
        }
        HeartScore.Part.entries.forEach { part -> item(key = part.name) { PartCard(part, s, onLabs = { navigator.push(Route.Labs) }) } }
        item(key = "how") { Explain(stringResource(R.string.le8_how), stringResource(R.string.le8_how_not), modifier = Modifier.onPage()) }
    }
}

private class Words(@StringRes val name: Int, @StringRes val need: Int, @StringRes val what: Int)

private fun wordsOf(part: HeartScore.Part) = when (part) {
    HeartScore.Part.DIET -> Words(R.string.le8_diet, R.string.le8_diet_need, R.string.le8_diet_what)
    HeartScore.Part.ACTIVITY -> Words(R.string.le8_activity, R.string.le8_activity_need, R.string.le8_activity_what)
    HeartScore.Part.NICOTINE -> Words(R.string.le8_nicotine, R.string.le8_nicotine_need, R.string.le8_nicotine_what)
    HeartScore.Part.SLEEP -> Words(R.string.le8_sleep, R.string.le8_sleep_need, R.string.le8_sleep_what)
    HeartScore.Part.BMI -> Words(R.string.le8_bmi, R.string.le8_bmi_need, R.string.le8_bmi_what)
    HeartScore.Part.CHOLESTEROL -> Words(R.string.le8_cholesterol, R.string.le8_cholesterol_need, R.string.le8_cholesterol_what)
    HeartScore.Part.GLUCOSE -> Words(R.string.le8_glucose, R.string.le8_glucose_need, R.string.le8_glucose_what)
    HeartScore.Part.PRESSURE -> Words(R.string.le8_pressure, R.string.le8_pressure_need, R.string.le8_pressure_what)
}

@StringRes
internal fun nicotineName(use: HeartScore.Nicotine): Int = when (use) {
    HeartScore.Nicotine.NEVER -> R.string.le8_never
    HeartScore.Nicotine.QUIT_5_YEARS -> R.string.le8_quit_5
    HeartScore.Nicotine.QUIT_1_YEAR -> R.string.le8_quit_1
    HeartScore.Nicotine.QUIT_LATELY -> R.string.le8_quit_lately
    HeartScore.Nicotine.VAPES -> R.string.le8_vapes
    HeartScore.Nicotine.SMOKES -> R.string.le8_smokes
}

/** One of the eight: its points, what they came from and, behind a tap, what the thing is. */
@Composable
private fun PartCard(part: HeartScore.Part, s: HeartScoreState, onLabs: () -> Unit) {
    val words = wordsOf(part)
    val points = s.points[part]
    SettingsCard(null) {
        Text(stringResource(words.name), style = Omb.text.rowTitle, color = Omb.colors.text)
        if (points != null) BodyNote(stringResource(R.string.le8_points, points)) else BodyNote(stringResource(R.string.le8_none))
        values(part, s).forEach { BodyNote(it) }
        if (part == HeartScore.Part.GLUCOSE && HeartScore.untold(s.inputs)) {
            BodyNote(stringResource(R.string.le8_glucose_untold))
        } else if (points == null) {
            BodyNote(stringResource(words.need))
            if (part == HeartScore.Part.CHOLESTEROL || part == HeartScore.Part.GLUCOSE) LineButton(stringResource(R.string.le8_open_labs), onLabs)
        }
        Explain(stringResource(words.what), label = stringResource(R.string.le8_what))
    }
}

/** What the part was worked out from, in the person's own numbers. */
@Composable
private fun values(part: HeartScore.Part, s: HeartScoreState): List<String> {
    val of = s.inputs
    @Composable
    fun day(epoch: Long) = dayName(LocalDate.ofEpochDay(epoch), inside = true)
    return when (part) {
        HeartScore.Part.DIET -> listOfNotNull(of.diet?.let { stringResource(R.string.le8_diet_value, it) })
        HeartScore.Part.ACTIVITY -> listOfNotNull(of.activity?.let { stringResource(R.string.le8_activity_value, it) })
        HeartScore.Part.NICOTINE -> listOfNotNull(
            of.nicotine?.let { stringResource(nicotineName(it)) }, if (of.smokerAtHome) stringResource(R.string.le8_smoker_home) else null,
        )
        HeartScore.Part.SLEEP -> listOfNotNull(of.sleep?.let { stringResource(R.string.le8_sleep_value, numberText(HealthNumbers.SLEEP, it * 60)) })
        HeartScore.Part.BMI -> listOfNotNull(of.bmi?.let { stringResource(R.string.le8_bmi_value, oneDecimal(it)) })
        HeartScore.Part.CHOLESTEROL -> listOfNotNull(
            of.nonHdl?.let { stringResource(R.string.le8_cholesterol_value, it.roundToInt(), day(s.cholesterolDay ?: 0)) },
            if (of.cholesterolMedicine) stringResource(R.string.le8_cholesterol_medicine) else null,
        )
        HeartScore.Part.GLUCOSE -> listOfNotNull(
            s.glucoseDay?.let { stringResource(R.string.le8_glucose_value, day(it)) },
            of.glucose?.let { stringResource(R.string.le8_glucose_fasting, it.roundToInt()) },
            of.hba1c?.let { stringResource(R.string.le8_glucose_a1c, oneDecimal(it)) },
            if (of.diabetes) stringResource(R.string.le8_diabetes) else null,
        )
        HeartScore.Part.PRESSURE -> {
            val high = of.systolic
            val low = of.diastolic
            listOfNotNull(
                if (high != null && low != null) stringResource(R.string.le8_pressure_value, high.roundToInt(), low.roundToInt()) else null,
                if (of.pressureMedicine) stringResource(R.string.le8_pressure_medicine) else null,
            )
        }
    }
}
