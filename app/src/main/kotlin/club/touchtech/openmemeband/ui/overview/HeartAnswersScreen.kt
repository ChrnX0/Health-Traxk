package club.touchtech.openmemeband.ui.overview

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.overview.HeartScore
import club.touchtech.openmemeband.ui.components.ChoiceRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.TickRow
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote

private val DIET = listOf(
    R.string.le8_diet_0, R.string.le8_diet_1, R.string.le8_diet_2, R.string.le8_diet_3, R.string.le8_diet_4, R.string.le8_diet_5, R.string.le8_diet_6,
    R.string.le8_diet_7, R.string.le8_diet_8, R.string.le8_diet_9, R.string.le8_diet_10, R.string.le8_diet_11, R.string.le8_diet_12, R.string.le8_diet_13,
    R.string.le8_diet_14,
)

/** What only the person can tell. The food is saved by its button, for half an answer would count as a poor diet; the rest is saved at once. */
@Composable
internal fun HeartAnswersScreen(model: HeartScoreViewModel = viewModel()) {
    val navigator = nav
    val state by model.state.collectAsStateWithLifecycle()
    // What is ticked and not yet saved; null until something is.
    var ticked by rememberSaveable { mutableStateOf<ArrayList<Int>?>(null) }
    PushedScreen(stringResource(R.string.le8_answers), onBack = { navigator.back() }) {
        val s = state
        if (s == null) {
            item(key = "reading") { Reading() }
            return@PushedScreen
        }
        val answers = s.answers
        val chosen: Set<Int> = ticked?.toSet() ?: answers.diet.orEmpty()
        val foods = DIET + if (s.male) R.string.le8_alcohol_men else R.string.le8_alcohol_women
        item(key = "diet-title") { SectionTitle(stringResource(R.string.le8_diet_title)) }
        item(key = "diet") {
            RowGroup {
                foods.forEachIndexed { i, food ->
                    row { TickRow(stringResource(food), i in chosen) { on -> ticked = ArrayList(if (on) chosen + i else chosen - i) } }
                }
            }
        }
        item(key = "diet-note") { BodyNote(stringResource(R.string.le8_alcohol_note), Modifier.onPage()) }
        item(key = "diet-save") {
            PillButton(stringResource(R.string.le8_diet_save), { model.save(answers.copy(diet = chosen)) }, Modifier.fillMaxWidth(), large = true)
        }
        answers.diet?.let { saved -> item(key = "diet-saved") { BodyNote(stringResource(R.string.le8_diet_saved, saved.size), Modifier.onPage()) } }
        item(key = "nicotine-title") { SectionTitle(stringResource(R.string.le8_nicotine_title)) }
        item(key = "nicotine") {
            RowGroup {
                HeartScore.Nicotine.entries.forEach { use ->
                    row { ChoiceRow(stringResource(nicotineName(use)), answers.nicotine == use) { model.save(answers.copy(nicotine = use)) } }
                }
                row { SwitchListRow(stringResource(R.string.le8_smoker_home), checked = answers.smokerAtHome) { model.save(answers.copy(smokerAtHome = it)) } }
            }
        }
        item(key = "health-title") { SectionTitle(stringResource(R.string.le8_health_title)) }
        item(key = "health") {
            RowGroup {
                row { SwitchListRow(stringResource(R.string.le8_diabetes), checked = answers.diabetes) { model.save(answers.copy(diabetes = it)) } }
                row {
                    SwitchListRow(stringResource(R.string.le8_pressure_medicine), checked = answers.pressureMedicine) { model.save(answers.copy(pressureMedicine = it)) }
                }
                row {
                    SwitchListRow(stringResource(R.string.le8_cholesterol_medicine), checked = answers.cholesterolMedicine) {
                        model.save(answers.copy(cholesterolMedicine = it))
                    }
                }
            }
        }
        item(key = "kept") { BodyNote(stringResource(R.string.le8_kept), Modifier.onPage()) }
    }
}
