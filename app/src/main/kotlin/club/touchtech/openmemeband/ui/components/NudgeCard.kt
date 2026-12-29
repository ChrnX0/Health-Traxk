package club.touchtech.openmemeband.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.theme.Omb

/**
 * A card at the top of a page that asks or suggests something (an update, a star, how hard a workout was): icon disc, title and
 * line, one pill action and a close button. The action stands under the texts, unless both have room for a single line beside it.
 * The card stays until acted on or closed.
 */
@Composable
fun NudgeCard(
    @DrawableRes icon: Int,
    title: String,
    subtitle: String?,
    action: String?,
    onAction: () -> Unit,
    closeLabel: String?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    disc: Color = Omb.colors.primaryContainer,
    mark: Color = Omb.colors.onPrimaryContainer,
    onClick: (() -> Unit)? = null,
) {
    val c = Omb.colors
    Row(
        modifier
            .fillMaxWidth()
            .clip(OmbShapes.group)
            .background(c.surfaceContainer)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(DISC).clip(CircleShape).background(disc), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), null, Modifier.size(22.dp), tint = mark)
        }
        TextWithSide(Modifier.weight(1f), below = 8.dp, oneLine = true, under = Alignment.Start, side = { if (action != null) PillButton(action, onAction) }) {
            // Two lines stand beside the middle of the disc, and more begin with it.
            Column(Modifier.heightIn(min = DISC), verticalArrangement = Arrangement.Center) {
                WholeText(title, style = Omb.text.tileLabel, color = c.text)
                if (subtitle != null) WholeText(subtitle, style = Omb.text.rowSub, color = c.textSecondary)
            }
        }
        if (closeLabel != null) Icon(
            painterResource(R.drawable.ic_close),
            closeLabel,
            Modifier.padding(vertical = (DISC - 32.dp) / 2).size(32.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClose).padding(6.dp),
            tint = c.textSecondary,
        )
    }
}

private val DISC = 44.dp
