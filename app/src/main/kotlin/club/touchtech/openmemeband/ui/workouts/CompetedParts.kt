package club.touchtech.openmemeband.ui.workouts

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.CompetedLifts
import club.touchtech.openmemeband.protocol.activity.CompetedLifts.Lift
import club.touchtech.openmemeband.protocol.activity.CompetedLifts.Place
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.settings.weightText
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.rangeText
import club.touchtech.openmemeband.ui.workouts.Competed.Lacks
import club.touchtech.openmemeband.ui.workouts.Competed.Missing
import club.touchtech.openmemeband.ui.workouts.Competed.Stands

/** Where the person's load stands among the people who compete in the lift, or what is missing to tell. */
@Composable
internal fun CompetedCard(result: Competed.Result, onProfile: () -> Unit) = Card {
    CardHead(stringResource(R.string.comp_title), null, R.drawable.ic_sports, Omb.colors.move)
    when (result) {
        is Stands -> Standing(result)
        is Lacks -> {
            WholeText(told(result), style = Omb.text.body, color = Omb.colors.textSecondary)
            if (result.what == Missing.PROFILE) PillButton(stringResource(R.string.effort_open_profile), onProfile, style = PillStyle.TONAL)
        }
    }
}

/** How many in 100 lift less, what the others lift with the person's own load among them, and that load against the body weight. */
@Composable
private fun Standing(s: Stands) {
    val c = Omb.colors
    Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Amount(told(s.place), stringResource(R.string.comp_of_100))
        WholeText(stringResource(if (s.man) R.string.comp_men else R.string.comp_women, rangeText("${s.ages.first}", "${s.ages.last}")), style = Omb.text.body, color = c.text)
    }
    if (s.place.least < HALF) Note(stringResource(R.string.comp_note))
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        s.rungs.forEach { rung ->
            val load = kilos(rung.kg.toDouble())
            when (rung.share) {
                null -> LadderRung(stringResource(R.string.comp_you), load, c.move, "${stringResource(R.string.lift_one_rep_max)}\u00A0· ${dayName(s.record, inside = true)}")
                HALF -> LadderRung(stringResource(R.string.comp_above_half), load, c.move, null)
                else -> LadderRung(stringResource(R.string.comp_above, rung.share), load, c.move, null)
            }
        }
    }
    val weight = Measure(
        stringResource(R.string.comp_weight), stringResource(R.string.settings_kg, weightText(s.weight.kg)),
        // Of one that was typed, only the day of the typing is known.
        if (s.weight.app != null) dayName(s.weight.at) else null,
    )
    MeasureGrid(listOf(weight, Measure(stringResource(R.string.comp_times), oneDecimal(s.kg / s.weight.kg.toDouble()))), 2, c.textSecondary, c.text, 10.dp)
    Explain(*listOf(R.string.comp_how_who, R.string.comp_how_data, R.string.comp_how_range, R.string.comp_how_rules, R.string.comp_how_goal).map { stringResource(it) }.toTypedArray())
}

private const val HALF = 50

/** The way to say which of the lifts the exercise is, with the one that it is taken for. */
@Composable
internal fun CompetedRow(competed: Competed, onOpen: () -> Unit) = NavRow(
    stringResource(R.string.comp_compare),
    stringResource(if (competed.lift != null) competed.lift.word() else if (competed.said) R.string.comp_not else R.string.comp_which),
    R.drawable.ic_sports, onClick = onOpen,
)

/** Asks which of the lifts the exercise called [name] is. What is tapped holds from then on. */
@Composable
internal fun CompetedSheet(name: String, competed: Competed?, onDismiss: () -> Unit, onSay: (Lift?) -> Unit) = OmbSheet(onDismiss) {
    WholeText(name, style = Omb.text.sheetTitle, color = Omb.colors.text, modifier = Modifier.semantics { heading() })
    Text(stringResource(R.string.comp_ask), style = Omb.text.body, color = Omb.colors.textSecondary)
    RowGroup {
        (Lift.entries + null).forEach { one ->
            row {
                val here = competed != null && competed.lift == one && (one != null || competed.said)
                ListRow(
                    stringResource(one.word()), stringResource(one.about()),
                    Modifier.semantics {
                        role = Role.RadioButton
                        selected = here
                    },
                    onClick = { onSay(one) },
                    trailing = if (here) ({ Icon(painterResource(R.drawable.ic_check), null, tint = Omb.colors.primary) }) else null,
                )
            }
        }
    }
}

// ---------------------------------------------------------------- Words

/** "5 a 13", "17"; and nearer to the ends than the numbers go, "Menos de 5", "Até 13", "88 ou mais" and "Mais de 95". */
@Composable
private fun told(place: Place): String = when {
    place.most == 0 -> stringResource(R.string.comp_under, CompetedLifts.SHARES.first)
    place.least == 100 -> stringResource(R.string.comp_over, CompetedLifts.SHARES.last)
    place.least == 0 -> stringResource(R.string.vo2_up_to, place.most)
    place.most == 100 -> stringResource(R.string.vo2_or_more, place.least)
    place.least == place.most -> "${place.least}"
    else -> rangeText("${place.least}", "${place.most}")
}

/** Why there is no comparison, and what would bring it. */
@Composable
private fun told(lacks: Lacks): String = when (lacks.what) {
    Missing.ESTIMATE -> stringResource(R.string.comp_lacks_estimate)
    Missing.PROFILE -> stringResource(R.string.comp_lacks_profile)
    Missing.AGE -> stringResource(R.string.comp_lacks_age, CompetedLifts.AGES.first, CompetedLifts.AGES.last)
    Missing.WEIGHT -> stringResource(R.string.comp_lacks_weight, lacks.weights?.let { rangeText(kilos(it.first.toDouble()), kilos(it.last.toDouble())) }.orEmpty())
}

@StringRes
private fun Lift?.word(): Int = when (this) {
    Lift.SQUAT -> R.string.comp_squat
    Lift.BENCH_PRESS -> R.string.comp_bench
    Lift.DEADLIFT -> R.string.comp_deadlift
    null -> R.string.comp_none
}

@StringRes
private fun Lift?.about(): Int = when (this) {
    Lift.SQUAT -> R.string.comp_squat_sub
    Lift.BENCH_PRESS -> R.string.comp_bench_sub
    Lift.DEADLIFT -> R.string.comp_deadlift_sub
    null -> R.string.comp_none_sub
}
