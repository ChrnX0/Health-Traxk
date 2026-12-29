package club.touchtech.openmemeband.ui.today

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.NudgeCard

/** That the HRV of all nights was worked out in another way: smaller numbers from one day to the next would look like something that happened to the heart. */
@Composable
internal fun NewHrvScaleCard(onExplain: () -> Unit, onClose: () -> Unit) = NudgeCard(
    icon = R.drawable.ic_monitor_heart,
    title = stringResource(R.string.hrv_scale_title),
    subtitle = stringResource(R.string.hrv_scale_text),
    action = stringResource(R.string.ux_explain),
    onAction = onExplain,
    closeLabel = stringResource(R.string.hrv_scale_close),
    onClose = onClose,
)
