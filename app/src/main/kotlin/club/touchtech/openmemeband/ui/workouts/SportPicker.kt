package club.touchtech.openmemeband.ui.workouts

import androidx.annotation.StringRes
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.SportCodes
import club.touchtech.openmemeband.health.Sports.Category
import club.touchtech.openmemeband.health.Sports.Sport
import club.touchtech.openmemeband.protocol.activity.LiveWorkout
import club.touchtech.openmemeband.ui.components.FoldGroup
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SearchField
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.control.ControlSearch
import club.touchtech.openmemeband.ui.control.SearchText
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.trends.uiLocale
import java.text.Collator

/** Everyday sports offered besides the ones the user already did. */
private val COMMON = listOf(1, 2, 3, 6, 7, 9, 308, 16, 12, 305, 11, 13, 14, 15, 600, 609, 8)

/** Other words people search a sport by. */
private val WORDS: Map<Int, Int> = buildMap {
    fun words(@StringRes words: Int, vararg codes: Int) = codes.forEach { put(it, words) }
    words(R.string.sport_words_run, 1, 5)
    words(R.string.sport_words_treadmill, 3)
    words(R.string.sport_words_walk, 2, 333, 325)
    words(R.string.sport_words_hike, 4, 15)
    words(R.string.sport_words_ride, 6, 206)
    words(R.string.sport_words_ride_indoor, 7, 324)
    words(R.string.sport_words_free, 8)
    words(R.string.sport_words_strength, 308, 311, 313, 314, 315, 319, 320, 321)
    words(R.string.sport_words_hiit, 16)
    words(R.string.sport_words_football, 600, 621)
}

/** The sport's name in the app's language, or a plain "Workout" for a code the table doesn't know. */
@Composable
internal fun sportName(code: Int): String = stringResource(SportCodes.byCode(code)?.nameRes ?: R.string.workouts_live_workout)

/**
 * Picks one sport: the [recent] ones first, then the common ones, then every other by its kind; or by its name. With [offered]
 * only those, and [note] says what became of the rest.
 */
@Composable
internal fun SportPickerSheet(
    recent: List<Int>,
    selected: Int?,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
    offered: Set<Int>? = null,
    note: String? = null,
) {
    val resources = LocalResources.current
    val locale = uiLocale()
    var search by rememberSaveable { mutableStateOf("") }
    var open by rememberSaveable { mutableStateOf<Category?>(null) }
    // The band's files name some sports by either of two codes; the one its list of sports has is the one offered.
    val every = remember(resources, locale, offered) {
        SportCodes.all.filter { offered == null || it.code in offered }.sortedBy { it.code !in LiveWorkout.SPORTS }
            .map { it to resources.getString(it.nameRes) }.distinctBy { it.second }.sortedWith(compareBy(Collator.getInstance(locale)) { it.second })
    }
    val sports: @Composable (List<Sport>) -> Unit = { some ->
        RowGroup {
            some.forEach { sport ->
                row {
                    ListRow(
                        title = stringResource(sport.nameRes),
                        onClick = { onPick(sport.code) },
                        leading = { IconTile(sportIcon(sport)) },
                        trailing = if (sport.code == selected) {
                            { Icon(painterResource(R.drawable.ic_check), null, tint = Omb.colors.primary) }
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }
    OmbSheet(onDismiss) {
        Text(stringResource(R.string.traxk_sport_pick), style = Omb.text.sheetTitle, color = Omb.colors.text)
        SearchField(search, { search = it }, stringResource(R.string.sport_search))
        if (search.isNotBlank()) {
            val found = ControlSearch.find(search, every) { (sport, name) ->
                SearchText(name, resources.getString(categoryName(sport.category)) + " " + WORDS[sport.code]?.let { resources.getString(it) }.orEmpty())
            }
            if (found.isEmpty()) Footnote(stringResource(R.string.sport_none)) else sports(found.map { it.first })
        } else {
            sports((recent + COMMON).distinct().filter { offered == null || it in offered }.mapNotNull(SportCodes::byCode))
            SectionTitle(stringResource(R.string.sport_all))
            Category.entries.forEach { category ->
                val some = every.map { it.first }.filter { it.category == category }.ifEmpty { return@forEach }
                FoldGroup(
                    stringResource(categoryName(category)), counted(R.plurals.sport_count, some.size), categoryIcon(category),
                    open == category, { open = category.takeIf { it != open } },
                ) { sports(some) }
            }
        }
        if (note != null) Footnote(note)
    }
}
