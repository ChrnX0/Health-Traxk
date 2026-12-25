package club.touchtech.openmemeband.ui.workouts

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.HealthStore.Vo2
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.health.WeeklyExerciseStore
import club.touchtech.openmemeband.protocol.activity.RestingVo2
import club.touchtech.openmemeband.protocol.activity.RestingVo2.Exercise
import club.touchtech.openmemeband.protocol.activity.Training.Vo2Rating
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.ui.alerts.HintRow
import club.touchtech.openmemeband.ui.components.BothEnds
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.FoldGroup
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.weightText
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.DetailCard
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.ui.today.insideText
import club.touchtech.openmemeband.ui.today.rangeText
import club.touchtech.openmemeband.ui.trends.FigureUnit
import club.touchtech.openmemeband.ui.trends.TileTitle
import club.touchtech.openmemeband.ui.trends.label
import club.touchtech.openmemeband.ui.workouts.Vo2Page.Missing

/** So many values are listed before "Show more", and at each press of it. */
private const val VALUES = 30

/** From the middle of the chart to its edge, at least. */
private const val LEAST_REACH = 3f

private const val RUNG_ALPHA = 0.18f

/** How much oxygen the body can use: the latest value, how it stands for the person's age and sex, the ones before it, and the estimate at rest. */
@Composable
fun Vo2Screen(health: HealthViewModel = viewModel(), vm: WorkoutsViewModel = viewModel()) {
    val n = nav
    val context = LocalContext.current
    val today = currentDate()
    val zone = currentZone()
    val pages = remember(vm, today, zone) { vm.vo2(today, zone) }
    val page by pages.collectAsStateWithLifecycle(null)
    val workouts by health.workouts.collectAsStateWithLifecycle()
    val byStart = remember(workouts) { workouts.orEmpty().associateBy { it.start } }
    var asking by rememberSaveable { mutableStateOf(false) }
    var unfolded by rememberSaveable { mutableStateOf(false) }
    var shown by rememberSaveable { mutableIntStateOf(VALUES) }
    val toProfile = { n.push(Route.SettingsSub(SettingsPage.PROFILE)) }
    val ask = { asking = true }
    val open = { workout: Long -> n.push(Route.Workout(workout)) }
    PushedScreen(stringResource(R.string.trends_vo2), onBack = { n.back() }) {
        val p = page?.takeIf { workouts != null } ?: return@PushedScreen
        val latest = p.latest
        val estimate = p.estimate
        val missing = p.missing
        item(key = "latest") {
            when {
                latest != null -> LatestVo2(latest, dayName(p.day(latest)), source(latest, byStart), p.rating(latest), open)
                missing != null -> NoVo2(missing, toProfile, ask)
                estimate != null -> EstimatedVo2(estimate, p.classes?.here.orEmpty())
            }
        }
        val classes = p.classes
        if (classes != null) {
            item(key = "classes") { ClassesCard(classes, man = p.profile?.sex != WOMAN, measured = latest != null) }
        } else if (latest != null) {
            item(key = "no-profile") { RowGroup { row { HintRow(stringResource(R.string.vo2_table_profile), stringResource(R.string.effort_open_profile), toProfile) } } }
        }
        if (p.months.sumOf { it.values.size } > 1) item(key = "months") { MonthsCard(p.months) }
        val profile = p.profile?.takeIf { missing != Missing.AGE }
        if (profile != null && latest != null) {
            item(key = "estimate") {
                val says = if (missing != null) lacks(missing) else estimate?.let { amount(it) }
                FoldGroup(stringResource(R.string.vo2_rest), says, R.drawable.ic_bedtime, unfolded, { unfolded = !unfolded }) {
                    if (estimate != null) Footnote(stringResource(R.string.vo2_rest_share))
                    Parts(p, profile, toProfile, ask)
                }
            }
        } else if (profile != null && p.answer != null) {
            item(key = "parts-title") { SectionTitle(stringResource(R.string.vo2_parts)) }
            item(key = "parts") { Parts(p, profile, toProfile, ask) }
        }
        if (p.others) item(key = "others") {
            RowGroup { row { NavRow(stringResource(R.string.vo2_others), stringResource(R.string.vo2_others_sub), R.drawable.ic_apps) { n.push(Route.OtherAppMetric("vo2")) } } }
        }
        item(key = "how") {
            Explain(
                *listOf(
                    R.string.vo2_how_what, R.string.vo2_how_band, R.string.vo2_how_classes, R.string.vo2_how_vary, R.string.vo2_how_rest, R.string.vo2_how_night,
                    R.string.vo2_how_change, R.string.vo2_how_limits,
                ).map { stringResource(it) }.toTypedArray(),
                modifier = Modifier.onPage(),
            )
        }
        // Last, for it may be long.
        if (p.values.size > 1) {
            item(key = "values-title") {
                SectionTitle(stringResource(R.string.vo2_all)) { Text(stringResource(R.string.trends_vo2_unit), style = Omb.text.meta, color = Omb.colors.textSecondary) }
            }
            item(key = "values") {
                RowGroup {
                    p.values.take(shown).forEach { v ->
                        row { FigureRow(source(v, byStart), dayName(p.day(v)), v.value.toString(), onClick = v.workout?.let { { open(it) } }) }
                    }
                }
            }
            if (p.values.size > shown) item(key = "more") { PillButton(stringResource(R.string.hcx_more), { shown += VALUES }, Modifier.fillMaxWidth(), PillStyle.TONAL) }
        }
    }
    if (asking) ExerciseSheet(page?.answer?.exercise, onDismiss = { asking = false }) { said ->
        asking = false
        WeeklyExerciseStore.say(context, said, today)
    }
}

/** As the profile and the studies tell the sexes apart: 1 is a man. */
private const val WOMAN = 2

/** What [value] came from: a workout, or Mi Fitness. The line keeps its place until a workout that has just come is among the others. */
@Composable
private fun source(value: Vo2, byStart: Map<Long, HealthStore.Workout>): String =
    if (value.workout == null) stringResource(R.string.traxk_readings_source_import) else byStart[value.workout]?.let { stringResource(Sports.of(it).nameRes) } ?: " "

@Composable
private fun LatestVo2(value: Vo2, day: String, from: String, rating: Vo2Rating?, onOpen: (Long) -> Unit) = Column(
    Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer)
        .then(if (value.workout != null) Modifier.clickable { onOpen(value.workout) } else Modifier.saidAsOne()).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
) {
    CardHead(stringResource(R.string.vo2_latest), day, R.drawable.ic_monitor_heart, Omb.colors.heart)
    Text(from, style = Omb.text.body, color = Omb.colors.textSecondary)
    Amount(value.value.toString())
    if (rating != null) Text(ratings(setOf(rating)), style = Omb.text.body, color = Omb.colors.text)
}

/** The estimate where nothing was measured: where the number is expected to be, and never one number. */
@Composable
private fun EstimatedVo2(range: RestingVo2.Range, here: Set<Vo2Rating>) = Card {
    Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        CardHead(stringResource(R.string.vo2_rest), null, R.drawable.ic_monitor_heart, Omb.colors.heart)
        Amount(rangeText("${range.least}", "${range.most}"))
        if (here.isNotEmpty()) Text(ratings(here), style = Omb.text.body, color = Omb.colors.text)
        Note(stringResource(R.string.vo2_rest_share))
    }
}

/** What may bring a value, and what the estimate waits for. */
@Composable
private fun NoVo2(missing: Missing, onProfile: () -> Unit, onAsk: () -> Unit) = Card {
    CardHead(stringResource(R.string.vo2_none), null, R.drawable.ic_monitor_heart, Omb.colors.heart)
    Text(stringResource(R.string.vo2_none_body), style = Omb.text.body, color = Omb.colors.textSecondary)
    WholeText(stringResource(R.string.vo2_rest_too, lacks(missing)), style = Omb.text.body, color = Omb.colors.textSecondary)
    when (missing) {
        Missing.PROFILE -> PillButton(stringResource(R.string.effort_open_profile), onProfile, style = PillStyle.TONAL)
        Missing.EXERCISE -> PillButton(stringResource(R.string.vo2_answer), onAsk, style = PillStyle.TONAL)
        Missing.AGE, Missing.RESTING, Missing.NUMBERS -> Unit
    }
}

/** [figure] with its unit, which goes under it where there is no room beside. */
@Composable
private fun Amount(figure: String) = FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    WholeText(figure, style = Omb.text.figureL, color = Omb.colors.text, modifier = Modifier.alignByBaseline())
    FigureUnit(stringResource(R.string.trends_vo2_unit), Modifier.alignByBaseline())
}

/** The ratings as rungs, the best on top, each with the numbers that get it. Those where the person stands are marked, by what was [measured] or by the estimate. */
@Composable
private fun ClassesCard(classes: Vo2Classes, man: Boolean, measured: Boolean) = Card {
    val c = Omb.colors
    val people = stringResource(if (man) R.string.vo2_men else R.string.vo2_women, rangeText("${classes.ages.first}", "${classes.ages.last}"))
    CardHead(people, stringResource(R.string.trends_vo2_unit))
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        classes.all.forEach { rung ->
            val here = rung.rating in classes.here
            val color = if (here) c.heart else c.heart.copy(alpha = RUNG_ALPHA)
            BothEnds(
                Modifier.fillMaxWidth().saidAsOne().drawBehind {
                    val wide = 6.dp.toPx()
                    drawRoundRect(color, Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - wide else 0f, 0f), Size(wide, size.height), CornerRadius(wide / 2))
                }.padding(start = 18.dp, top = 8.dp, bottom = 8.dp),
                start = {
                    Column {
                        WholeText(stringResource(rung.rating.label()), style = Omb.text.rowTitle, color = c.text)
                        if (here) Text(stringResource(if (measured) R.string.vo2_here else R.string.vo2_within), style = Omb.text.meta, color = c.textSecondary)
                    }
                },
                end = { Text(span(rung), style = Omb.text.figureS, color = c.text) },
            )
        }
    }
    if (!classes.own) Note(stringResource(R.string.vo2_table_ages))
}

/** "53 ou mais", "43 a 46", "Até 38" */
@Composable
private fun span(rung: Vo2Class): String = when {
    rung.most == null -> stringResource(R.string.vo2_or_more, rung.least ?: 0)
    rung.least == null -> stringResource(R.string.vo2_up_to, rung.most)
    else -> rangeText("${rung.least}", "${rung.most}")
}

/** Every value of twelve months. Whether they went up or down is left to the eye: two of the same person differ by themselves. */
@Composable
private fun MonthsCard(months: List<MonthDots>) = DetailCard {
    val c = Omb.colors
    val all = months.flatMap { it.values }
    Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TileTitle(R.drawable.ic_monitor_heart, stringResource(R.string.vo2_year), c.heart, c.text)
        WholeText(rangeText(amount(all.min()), amount(all.max())), style = Omb.text.figureS, color = c.text)
    }
    DotsByMonth(months, stringResource(R.string.vo2_by_month), LEAST_REACH, stringResource(R.string.vo2_each)) { month ->
        when (month.values.size) {
            0 -> stringResource(R.string.vo2_tip_none)
            1 -> amount(month.values.single())
            else -> counted(R.plurals.vo2_tip_mean, month.values.size, amount(month.mean ?: 0))
        }
    }
}

/** What the estimate is made of, and the way to put each of them right. */
@Composable
private fun Parts(p: Vo2Page, profile: UserProfile, onProfile: () -> Unit, onAsk: () -> Unit) = RowGroup {
    val answer = p.answer
    val resting = p.resting
    row {
        val person = if (profile.sex == WOMAN) R.string.vo2_woman else R.string.vo2_man
        NavRow(
            stringResource(R.string.settings_profile),
            stringResource(person, p.age ?: 0, profile.heightCm, weightText(profile.weightKg)),
            R.drawable.ic_accessibility, onClick = onProfile,
        )
    }
    row {
        val name = stringResource(R.string.trends_resting_hr)
        val icon = @Composable { IconTile(R.drawable.ic_favorite) }
        if (resting == null) {
            ListRow(name, stringResource(R.string.vo2_from_night), leading = icon)
        } else {
            FigureRow(name, null, stringResource(R.string.workouts_value_bpm, resting), leading = icon)
        }
    }
    row {
        NavRow(
            stringResource(R.string.vo2_exercise),
            if (answer == null) stringResource(R.string.vo2_tap_to_answer)
            else stringResource(R.string.vo2_answered, stringResource(answer.exercise.word()), dayName(answer.day, inside = true)),
            R.drawable.ic_directions_run, onClick = onAsk,
        )
    }
}

/** Asks how much exercise there is in a week. What is tapped holds from then on. */
@Composable
private fun ExerciseSheet(said: Exercise?, onDismiss: () -> Unit, onSay: (Exercise) -> Unit) = OmbSheet(onDismiss) {
    WholeText(stringResource(R.string.vo2_ask), style = Omb.text.sheetTitle, color = Omb.colors.text, modifier = Modifier.semantics { heading() })
    RowGroup {
        Exercise.entries.forEach { one ->
            row {
                ListRow(
                    stringResource(one.word()), stringResource(one.about()),
                    Modifier.semantics {
                        role = Role.RadioButton
                        selected = one == said
                    },
                    onClick = { onSay(one) },
                    trailing = if (one == said) ({ Icon(painterResource(R.drawable.ic_check), null, tint = Omb.colors.primary) }) else null,
                )
            }
        }
    }
}

/** The way to the page, with the [latest] value in a list of one, or what the page is for. The line keeps its place until that is known. */
@Composable
internal fun Vo2Row(latest: List<Vo2>?, onOpen: () -> Unit) = NavRow(
    stringResource(R.string.trends_vo2),
    latest?.firstOrNull()?.let { stringResource(R.string.today_sub, amount(it.value), dayName(it.time, inside = true)) } ?: if (latest == null) " " else stringResource(R.string.vo2_door),
    R.drawable.ic_monitor_heart, onClick = onOpen,
)

// ---------------------------------------------------------------- Words

@Composable
private fun amount(value: Int): String = stringResource(R.string.workouts_value_vo2, value)

@Composable
private fun amount(range: RestingVo2.Range): String = rangeText(amount(range.least), amount(range.most))

/** "Bom para sua idade", or from the lowest to the highest of them. */
@Composable
private fun ratings(all: Set<Vo2Rating>): String {
    val low = stringResource(all.min().label())
    return if (all.size == 1) stringResource(R.string.trends_vo2_rating, low)
    else stringResource(R.string.vo2_rating_span, low.insideText(), stringResource(all.max().label()).insideText())
}

/** Why there is no estimate. */
@Composable
private fun lacks(missing: Missing): String = when (missing) {
    Missing.PROFILE -> stringResource(R.string.vo2_lacks_profile)
    Missing.AGE -> stringResource(R.string.vo2_lacks_age, RestingVo2.AGES.first, RestingVo2.AGES.last)
    Missing.EXERCISE -> stringResource(R.string.vo2_lacks_exercise)
    Missing.RESTING -> stringResource(R.string.vo2_lacks_resting)
    Missing.NUMBERS -> stringResource(R.string.vo2_lacks_numbers)
}

@StringRes
private fun Exercise.word(): Int = when (this) {
    Exercise.NONE -> R.string.vo2_little
    Exercise.LIGHT -> R.string.vo2_light
    Exercise.UP_TO_AN_HOUR -> R.string.vo2_hour
    Exercise.TO_THREE_HOURS -> R.string.vo2_hours
    Exercise.OVER_THREE_HOURS -> R.string.vo2_more
}

@StringRes
private fun Exercise.about(): Int = when (this) {
    Exercise.NONE -> R.string.vo2_little_sub
    Exercise.LIGHT -> R.string.vo2_light_sub
    Exercise.UP_TO_AN_HOUR -> R.string.vo2_hour_sub
    Exercise.TO_THREE_HOURS, Exercise.OVER_THREE_HOURS -> R.string.vo2_same_sub
}
