package club.touchtech.openmemeband.ui.today

import android.content.Context
import android.content.Intent
import android.os.storage.StorageManager
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.Unsaved
import club.touchtech.openmemeband.ui.components.NudgeCard
import club.touchtech.openmemeband.ui.settings.openSafely

/** What changed and isn't written yet. There is nothing to close: it goes by itself once all of it is. */
@Composable
internal fun UnsavedCard(state: Unsaved.State, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    NudgeCard(
        icon = R.drawable.ic_sd_storage,
        title = stringResource(if (state.noRoom) R.string.unsaved_full else R.string.unsaved_refused),
        subtitle = stringResource(if (state.noRoom) R.string.unsaved_full_text else R.string.unsaved_refused_text),
        action = if (state.noRoom) stringResource(R.string.unsaved_free) else null,
        onAction = context::openStorage,
        closeLabel = null,
        onClose = {},
        modifier = modifier,
    )
}

/** Where Android shows what takes room, and lets the user delete it. */
internal fun Context.openStorage() = openSafely(Intent(StorageManager.ACTION_MANAGE_STORAGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
