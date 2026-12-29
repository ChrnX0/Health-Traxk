package club.touchtech.openmemeband.ui.today

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.DamagedHistory
import club.touchtech.openmemeband.health.DamagedHistory.State
import club.touchtech.openmemeband.startOver
import club.touchtech.openmemeband.ui.components.NudgeCard
import club.touchtech.openmemeband.ui.components.fileSize

/** What became of a damaged history. While it isn't back there is nothing to close: the days on the page are empty for that reason. */
@Composable
internal fun HistoryCard(state: State, damaged: DamagedHistory, onBackups: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val again = {
        damaged.tryAgain()
        context.startOver()
    }
    NudgeCard(
        icon = R.drawable.ic_history,
        title = stringResource(
            when (state) {
                State.MENDING -> R.string.history_mending
                State.NO_ROOM -> R.string.history_no_room
                State.NOT_YET -> R.string.history_not_yet
                State.SOME_LOST -> R.string.history_some_lost
                State.ALL_LOST -> R.string.history_all_lost
            },
        ),
        subtitle = when (state) {
            State.MENDING -> stringResource(R.string.history_mending_text)
            State.NO_ROOM -> stringResource(R.string.history_no_room_text, context.fileSize(damaged.room))
            State.NOT_YET -> stringResource(R.string.history_not_yet_text)
            State.SOME_LOST -> stringResource(R.string.history_some_lost_text)
            State.ALL_LOST -> stringResource(R.string.history_all_lost_text)
        },
        action = when (state) {
            State.NO_ROOM, State.NOT_YET -> stringResource(R.string.history_try_again)
            State.ALL_LOST -> stringResource(R.string.history_backups)
            State.MENDING, State.SOME_LOST -> null
        },
        onAction = if (state == State.ALL_LOST) onBackups else again,
        closeLabel = if (state == State.SOME_LOST || state == State.ALL_LOST) stringResource(R.string.history_close) else null,
        onClose = damaged::seen,
        modifier = modifier,
    )
}
