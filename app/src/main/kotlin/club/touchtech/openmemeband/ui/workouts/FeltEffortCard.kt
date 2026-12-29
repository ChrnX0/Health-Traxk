package club.touchtech.openmemeband.ui.workouts

import android.icu.text.ListFormatter
import androidx.annotation.PluralsRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.health.seconds
import club.touchtech.openmemeband.protocol.activity.FeltEffort
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.Columns
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.NudgeCard
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.WayOut
import club.touchtech.openmemeband.ui.components.Ways
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.labelWidth
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.components.standingOut
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.trends.hm
import club.touchtech.openmemeband.ui.trends.uiLocale
import java.time.ZoneId
import kotlinx.coroutines.flow.emptyFlow

/** The number that the user gave to a workout, held [against] those of the ones of its sport before it. With none, whether it is recent enough for [asking]. */
internal data class Felt(val rating: Int?, val against: FeltEffort.Against?, val asking: Boolean)

/** Null until it is read. */
@Composable
internal fun WorkoutsViewModel.rememberFelt(w: HealthStore.Workout, workouts: List<HealthStore.Workout>?): Felt? {
    val felt = remember(this, w, workouts) { workouts?.let { felt(w, it) } ?: emptyFlow() }
    return felt.collectAsStateWithLifecycle(null).value
}

/** Null until it is read, and when there is none to ask about. */
@Composable
internal fun WorkoutsViewModel.rememberQuestion(workouts: List<HealthStore.Workout>?): FeltEffort.Question? {
    val question = remember(this, workouts) { workouts?.let(::question) ?: emptyFlow() }
    return question.collectAsStateWithLifecycle(null).value
}

/** Asks about [w] where the workouts are listed, for whoever doesn't open its page. */
@Composable
internal fun FeltEffortQuestion(w: HealthStore.Workout, onRate: () -> Unit, onLater: () -> Unit) = NudgeCard(
    R.drawable.ic_mood, stringResource(R.string.felt_ask), named(w), stringResource(R.string.felt_give), onRate, stringResource(R.string.perm_not_now), onLater,
)

/** How hard the workout begun at [start], of so many [seconds], was to the user, or the question. */
@Composable
internal fun FeltEffortCard(felt: Felt, start: Long, seconds: Int, zone: ZoneId, onOpen: (Long) -> Unit, onRate: () -> Unit) = Card {
    val rating = felt.rating
    if (rating == null) {
        CardHead(stringResource(R.string.felt_ask), null, R.drawable.ic_mood, Omb.colors.move)
        PillButton(stringResource(R.string.felt_give), onRate, style = PillStyle.TONAL)
        return@Card
    }
    GivenEffort(rating)
    felt.against?.let { against ->
        Note(standing(against))
        if (against.before.size > 1) Bars(against.before + FeltEffort.Rated(start, rating), zone, onOpen)
    }
    if (seconds >= 60) {
        Note(stringResource(R.string.felt_points, counted(R.plurals.effort_points, FeltEffort.points(rating, seconds)), rating, counted(R.plurals.count_minutes, seconds / 60)))
    }
    PillButton(stringResource(R.string.felt_change), onRate, style = PillStyle.TONAL)
    Explain(
        stringResource(R.string.felt_how_scale), stringResource(R.string.felt_how_points), stringResource(R.string.felt_how_when), stringResource(R.string.felt_how_limits),
    )
}

/** The top of a card with the number that the user gave: what it is, and in a word. */
@Composable
internal fun GivenEffort(rating: Int) = Column(Modifier.fillMaxWidth().saidAsOne()) {
    CardHead(stringResource(R.string.felt_title), null, R.drawable.ic_mood, Omb.colors.move)
    Text(ofTen(rating), Modifier.padding(top = 6.dp), style = Omb.text.figureL, color = Omb.colors.text)
    Text(stringResource(word(rating)), style = Omb.text.rowTitle, color = Omb.colors.textSecondary)
}

/** One bar for each workout, this one the last. */
@Composable
private fun Bars(each: List<FeltEffort.Rated>, zone: ZoneId, onOpen: (Long) -> Unit) {
    val move = Omb.colors.move
    ChartScrub(
        slots = each.size,
        name = stringResource(R.string.felt_chart),
        tip = { i ->
            each.getOrNull(i)?.let { w ->
                val says = stringResource(R.string.workouts_value_level, dayName(w.start, zone), ofTen(w.rating))
                if (i == each.lastIndex) says else "$says ›"
            }
        },
        modifier = Modifier.fillMaxWidth(),
        mirrorInRtl = true,
        onOpen = { i -> each.getOrNull(i)?.takeIf { i != each.lastIndex }?.let { onOpen(it.start) } },
    ) { picked ->
        Columns(each.size, 72.dp, 2.dp) { i -> listOf(each[i].rating / FeltEffort.SCALE.last.toFloat() to move.standingOut(i == each.lastIndex, i == picked, picked != null)) }
    }
    LabelsAlong(listOf(dayName(each.first().start, zone), stringResource(R.string.wfall_this)), Omb.text.meta, Omb.colors.textSecondary)
}

/**
 * The scale, to pick a number from; [onPick] with none takes the one it has back. Away from the page of the workout it says which one it is [about]. The
 * [question] and the [note] under it are other ones for what is no workout.
 */
@Composable
internal fun FeltEffortSheet(
    rating: Int?, onDismiss: () -> Unit, about: String? = null, question: String = stringResource(R.string.felt_ask), note: String = stringResource(R.string.felt_whole),
    onPick: (Int?) -> Unit,
) = OmbSheet(onDismiss) {
    SheetHead(question, note, about = about)
    val wide = labelWidth(FeltEffort.SCALE.map(::count), Omb.text.figureS)
    RowGroup { FeltEffort.SCALE.forEach { n -> row { Choice(n, wide, chosen = n == rating) { onPick(n) } } } }
    if (rating != null) Ways { WayOut(stringResource(R.string.felt_remove), erases = true) { onPick(null) } }
}

/** Lower than a row of a list, for the whole scale to be seen at once on most phones. */
@Composable
private fun Choice(n: Int, wide: Dp, chosen: Boolean, onPick: () -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(selected = chosen, role = Role.RadioButton, onClick = onPick).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(14.dp),
) {
    Text(count(n), Modifier.width(wide), style = Omb.text.figureS, color = Omb.colors.text, textAlign = TextAlign.End)
    Text(stringResource(word(n)), Modifier.weight(1f), style = Omb.text.rowTitle, color = Omb.colors.text)
    if (chosen) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), tint = Omb.colors.primary)
}

// ---------------------------------------------------------------- Words

/** "Strength training · yesterday · 45 min" */
@Composable
internal fun named(w: HealthStore.Workout): String = listOf(stringResource(Sports.of(w).nameRes), dayName(w.start, inside = true), hm(w.seconds() / 60)).joinToString("\u00A0· ")

@Composable
private fun ofTen(rating: Int): String = stringResource(R.string.felt_of_ten, rating)

/** The scale has no words for 6, 8 and 9: the app says between which they are. */
private fun word(rating: Int): Int = when (rating) {
    0 -> R.string.felt_rest
    1 -> R.string.felt_very_very_easy
    2 -> R.string.felt_easy
    3 -> R.string.felt_moderate
    4 -> R.string.felt_somewhat_hard
    5 -> R.string.felt_hard
    6 -> R.string.felt_past_hard
    7 -> R.string.felt_very_hard
    8, 9 -> R.string.felt_past_very_hard
    else -> R.string.felt_maximal
}

/** How many of the workouts before were given a lower number, the same or a higher one. */
@Composable
private fun standing(against: FeltEffort.Against): String {
    val n = against.before.size

    @Composable
    fun part(@PluralsRes noun: Int, some: Int): String? = if (some == 0) null else counted(noun, some)
    return when (n) {
        1 -> stringResource(R.string.felt_only, ofTen(against.before.single().rating))
        against.lower -> counted(R.plurals.felt_more, n)
        against.higher -> counted(R.plurals.felt_less, n)
        against.same -> counted(R.plurals.felt_all_same, n)
        else -> {
            val parts = listOfNotNull(part(R.plurals.felt_lower, against.lower), part(R.plurals.felt_equal, against.same), part(R.plurals.felt_higher, against.higher))
            counted(R.plurals.felt_mixed, n, ListFormatter.getInstance(uiLocale()).format(parts))
        }
    }
}
