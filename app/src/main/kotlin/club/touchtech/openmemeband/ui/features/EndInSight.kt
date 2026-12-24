package club.touchtech.openmemeband.ui.features

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned

/**
 * For the line or card that tells how what was asked under [key] ended (null: it tells nothing of the kind). While it is in sight the app's short
 * message stays away: it would say the same again, over what is being tried. [seen] is false while something keeps the person from seeing it.
 */
@Composable
internal fun Modifier.tellsEndOf(key: String?, features: FeaturesViewModel, seen: Boolean = true): Modifier {
    var whole by remember { mutableStateOf(false) }
    if (whole && seen && key != null) {
        DisposableEffect(features, key) {
            features.answerInSight(key, true)
            onDispose { features.answerInSight(key, false) }
        }
    }
    // boundsInWindow leaves out what is scrolled away, so a line half out of the screen doesn't count.
    return onGloballyPositioned { whole = it.boundsInWindow().height >= it.size.height - 1 }
}
