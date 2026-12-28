package club.touchtech.openmemeband.ui.settings

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.BandNotificationListener
import club.touchtech.openmemeband.features.NotificationForwarder
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PrivacyNote
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SheetFoot
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.SheetLabel
import club.touchtech.openmemeband.ui.components.TickRow
import club.touchtech.openmemeband.ui.components.WayOut
import club.touchtech.openmemeband.ui.theme.Omb

/** One line of a [MultiPermissionSheet]. */
data class MultiPermissionItem(
    @DrawableRes val icon: Int,
    val title: String,
    /** Why the app wants it. */
    val why: String,
    /** Runtime permissions asked together; empty for one turned on in system settings. */
    val permissions: List<String>,
    /** Shows the "Needed" tag. */
    val needed: Boolean = false,
    /** For a system-settings item: whether it is on, and how to get there. */
    val systemGranted: ((Context) -> Boolean)? = null,
    val openSystem: ((Context) -> Unit)? = null,
) {
    fun granted(context: Context): Boolean =
        systemGranted?.invoke(context) ?: permissions.all { context.hasPermission(it) }
}

/**
 * Several permissions in one sheet (the designs' "A few permissions first"): runtime ones are
 * ticked and asked together, in order, on Allow; ones Android won't ask again send the user to
 * App info; system-settings ones open their screen. [onResult] gets the runtime results.
 */
@Composable
fun MultiPermissionSheet(
    eyebrow: String,
    title: String,
    body: String,
    privacy: String?,
    items: List<MultiPermissionItem>,
    onResult: (Map<String, Boolean>) -> Unit = {},
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val c = Omb.colors
    val tick = rememberSettingsResumeTick()
    var refresh by remember { mutableIntStateOf(0) }
    var asked by rememberSaveable { mutableStateOf(emptySet<String>()) }
    val granted = remember(tick, refresh) { items.map { it.granted(context) } }
    val activity = context.findActivity()
    // Asked once and refused with "don't ask again": Android won't show its prompt any more.
    val blocked = remember(tick, refresh, asked) {
        items.map { item ->
            item.systemGranted == null && !item.granted(context) && item.permissions.any { p ->
                p in asked && !context.hasPermission(p) && activity?.shouldShowRequestPermissionRationale(p) == false
            }
        }
    }
    var selected by rememberSaveable { mutableStateOf(items.indices.filter { items[it].systemGranted == null }.toSet()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        asked = asked + result.keys
        refresh++
        onResult(result)
    }
    val toAsk = items.indices.filter { it in selected && !granted[it] && !blocked[it] && items[it].systemGranted == null }

    OmbSheet(onDone) {
        SheetHead(title, body, eyebrow = eyebrow)
        // Progress: one segment per permission, filled when allowed.
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                granted.forEach { on ->
                    Box(Modifier.weight(1f).height(6.dp).clip(CircleShape).background(if (on) c.onMintContainer else c.textSecondary.copy(alpha = 0.2f)))
                }
            }
            Text(stringResource(R.string.settings_perms_progress, granted.count { it }, items.size), style = Omb.text.meta, color = c.textSecondary)
        }
        val runtime = items.indices.filter { items[it].systemGranted == null }
        val system = items.indices.filter { items[it].systemGranted != null }
        if (runtime.isNotEmpty()) {
            Group(stringResource(R.string.settings_perms_in_app), runtime) { i ->
                val item = items[i]
                val mark: (@Composable () -> Unit)? = if (item.needed) ({ NeededTag() }) else null
                when {
                    granted[i] -> ListRow(
                        item.title, item.why, leading = { IconTile(item.icon, c.mintContainer, c.onMintContainer) }, mark = mark,
                        action = { DoneChip(stringResource(R.string.settings_perms_allowed)) },
                    )
                    blocked[i] -> ListRow(
                        item.title, stringResource(R.string.settings_perms_blocked), leading = { IconTile(item.icon, c.roseContainer, c.onRoseContainer) }, mark = mark,
                        action = { PillButton(stringResource(R.string.settings_perms_app_info), { context.openAppDetails() }, style = PillStyle.TONAL) },
                    )
                    else -> TickRow(item.title, i in selected, item.why, leading = { IconTile(item.icon) }, mark = mark) { on -> selected = if (on) selected + i else selected - i }
                }
            }
        }
        if (system.isNotEmpty()) {
            Group(stringResource(R.string.settings_perms_in_system), system) { i ->
                val item = items[i]
                ListRow(
                    item.title, item.why, leading = { if (granted[i]) IconTile(item.icon, c.mintContainer, c.onMintContainer) else IconTile(item.icon, c.sunContainer, c.onSunContainer) },
                    action = {
                        if (granted[i]) {
                            DoneChip(stringResource(R.string.settings_perms_allowed))
                        } else {
                            PillButton(stringResource(R.string.settings_perms_open), { item.openSystem?.invoke(context) }, style = PillStyle.TONAL, icon = R.drawable.ic_open_in_new)
                        }
                    },
                )
            }
        }
        if (privacy != null) PrivacyNote(privacy)
        if (toAsk.isNotEmpty()) {
            SheetFoot(
                stringResource(R.string.settings_perms_allow_n, toAsk.size),
                { launcher.launch(toAsk.flatMap { items[it].permissions }.distinct().toTypedArray()) },
            ) { WayOut(stringResource(R.string.perm_not_now), onClick = onDone) }
        } else {
            SheetFoot(stringResource(R.string.settings_perms_done), onDone)
        }
    }
}

/** The permissions [of] one kind, right under what they have in common. */
@Composable
private fun Group(title: String, of: List<Int>, item: @Composable (Int) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    SheetLabel(title, Omb.colors.textSecondary)
    RowGroup { of.forEach { i -> row { item(i) } } }
}

@Composable
private fun NeededTag() = Text(
    stringResource(R.string.settings_perms_needed),
    style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight),
    color = Omb.colors.onPrimaryContainer,
    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Omb.colors.primaryContainer).padding(horizontal = 6.dp),
)

/** Says that something is allowed or done, at the end of its row. */
@Composable
internal fun DoneChip(text: String) {
    val c = Omb.colors
    Row(
        Modifier.heightIn(min = 28.dp).clip(OmbShapes.label).background(c.mintContainer).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(painterResource(R.drawable.ic_check), null, Modifier.size(14.dp), tint = c.onMintContainer)
        Text(text, style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight), color = c.onMintContainer)
    }
}

// ------------------------------------------------------------------ First run

/**
 * The first-run "call and message alerts" permissions, offered once the key is saved: the
 * runtime ones the alerts use, then notification access in system settings.
 */
@Composable
internal fun firstRunPermissionItems(): List<MultiPermissionItem> = buildList {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        add(MultiPermissionItem(R.drawable.ic_notifications, stringResource(R.string.settings_perms_notifications), stringResource(R.string.settings_perms_notifications_why), listOf(Manifest.permission.POST_NOTIFICATIONS)))
    }
    add(
        MultiPermissionItem(
            R.drawable.ic_phone,
            stringResource(R.string.settings_perms_phone),
            stringResource(R.string.settings_perms_phone_why),
            listOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.ANSWER_PHONE_CALLS),
        ),
    )
    add(MultiPermissionItem(R.drawable.ic_contacts, stringResource(R.string.settings_perms_contacts), stringResource(R.string.settings_perms_contacts_why), listOf(Manifest.permission.READ_CONTACTS)))
    add(MultiPermissionItem(R.drawable.ic_sms, stringResource(R.string.settings_perms_sms), stringResource(R.string.settings_perms_sms_why), listOf(Manifest.permission.SEND_SMS)))
    add(
        MultiPermissionItem(
            R.drawable.ic_notifications_active,
            stringResource(R.string.settings_perms_access),
            stringResource(R.string.settings_perms_access_why),
            permissions = emptyList(),
            systemGranted = { NotificationForwarder.hasAccess(it) },
            openSystem = { it.openListenerSettings() },
        ),
    )
}

private fun Context.openListenerSettings() {
    val component = ComponentName(this, BandNotificationListener::class.java)
    val detail = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString())
    } else {
        null
    }
    if (detail == null || runCatching { startActivity(detail) }.isFailure) {
        openSafely(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }
}
