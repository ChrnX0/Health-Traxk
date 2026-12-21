package club.touchtech.openmemeband.ui.workouts

import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.SportCodes
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.theme.Omb

/** Everyday sports offered besides the ones the user already did. */
private val COMMON = listOf(1, 2, 3, 6, 7, 9, 308, 16, 12, 305, 11, 13, 14, 15, 600, 609, 8)

/** The sport's name in the app's language, or a plain "Workout" for a code the table doesn't know. */
@Composable
internal fun sportName(code: Int): String = stringResource(SportCodes.byCode(code)?.nameRes ?: R.string.workouts_live_workout)

/** Picks one sport: the [recent] ones first, then the common ones. */
@Composable
internal fun SportPickerSheet(recent: List<Int>, selected: Int?, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val codes = (recent.filter { SportCodes.byCode(it) != null } + COMMON).distinct()
    OmbSheet(onDismiss) {
        Text(stringResource(R.string.traxk_sport_pick), style = Omb.text.sheetTitle, color = Omb.colors.text)
        RowGroup {
            codes.forEach { code ->
                row {
                    ListRow(
                        title = sportName(code),
                        onClick = { onPick(code) },
                        leading = SportCodes.byCode(code)?.let { { IconTile(sportIcon(it)) } },
                        trailing = if (code == selected) {
                            { Icon(painterResource(R.drawable.ic_check), null, tint = Omb.colors.primary) }
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }
}
