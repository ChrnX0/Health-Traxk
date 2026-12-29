package club.touchtech.openmemeband.ui.alerts

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.LruCache
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.AppUse
import club.touchtech.openmemeband.features.BandNotificationListener
import club.touchtech.openmemeband.features.NotificationForwarder
import club.touchtech.openmemeband.features.PlaceWatch
import club.touchtech.openmemeband.ui.components.AdaptiveFields
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.OmbTimePickerDialog
import club.touchtech.openmemeband.ui.components.PermissionSheet
import club.touchtech.openmemeband.ui.components.PermissionSheetContent
import club.touchtech.openmemeband.ui.components.PermissionSpec
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.TextWithAction
import club.touchtech.openmemeband.ui.components.TextWithIcon
import club.touchtech.openmemeband.ui.components.switchCalled
import club.touchtech.openmemeband.ui.settings.MultiPermissionItem
import club.touchtech.openmemeband.ui.settings.MultiPermissionSheet
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.timeFormat
import java.time.LocalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ------------------------------------------------------------------ System helpers

/** Counts resumes, so permission checks re-run when the user comes back from Settings. */
@Composable
fun rememberResumeTick(): Int {
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    return tick
}

fun Context.granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

/**
 * Those of these apps that are on this phone and turned on, looked up again when the page comes back. One that was chosen for the band may have been
 * uninstalled, or may never have been here if the choice came with a backup of another phone. The choice itself is kept, for when the app is back.
 */
@Composable
internal fun Set<String>.onThisPhone(): Set<String> {
    val packages = LocalContext.current.packageManager
    val resume = rememberResumeTick()
    return remember(this, resume) { filterTo(mutableSetOf()) { runCatching { packages.getApplicationInfo(it, 0).enabled }.getOrDefault(false) } }
}

/** What Android has to allow before some of the settings do anything, whatever their switch says. */
internal enum class Access(val given: (Context) -> Boolean) {
    /** Reading the notifications of the other apps, which the music and the routes of Maps come from too. */
    NOTIFICATIONS({ NotificationForwarder.hasAccess(it) }),
    CALLS(Manifest.permission.READ_PHONE_STATE),
    CALENDAR(Manifest.permission.READ_CALENDAR),
    CONTACTS(Manifest.permission.READ_CONTACTS),

    /** The calls there were, which Android keeps. */
    CALL_LOG(Manifest.permission.READ_CALL_LOG),

    /** Which app was in front and when, which Android keeps for some days. */
    APPS_USED({ AppUse.allowed(it) }),

    /** Where the phone is, exactly and with the app closed too. */
    PLACES({ PlaceWatch.allowed(it) });

    constructor(permission: String) : this({ it.granted(permission) })
}

/** What Android keeps from the app, read again when the user comes back from its settings or from its question. */
@Composable
internal fun rememberDenied(): Set<Access> {
    val context = LocalContext.current
    val resume = rememberResumeTick()
    return remember(resume) { Access.entries.filterNot { it.given(context) }.toSet() }
}

/** Opens it, or tells that this phone has nothing to open it with. */
fun Context.openSafely(intent: Intent): Boolean = runCatching { startActivity(intent) }.isSuccess

fun Context.openAppInfo() =
    openSafely(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

/** Where Android lets the user choose what the app may notify. */
fun Context.openNotificationSettings() =
    openSafely(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))

/** Whether Android shows a notification of the app ([given]), and [ask], which asks the user for that. */
internal class NoticeAccess(val given: Boolean, val ask: (insist: Boolean) -> Unit)

/**
 * [allowed] says whether Android shows it, and is read again after an answer or a visit to the settings. Asking opens Android's own
 * question; its settings, where the question no longer comes or isn't what is missing, open only for who insists.
 */
@Composable
internal fun rememberNoticeAccess(allowed: (Context) -> Boolean): NoticeAccess {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val resumes = rememberResumeTick()
    var answers by remember { mutableIntStateOf(0) }
    var insisting by rememberSaveable { mutableStateOf(false) }
    val given = remember(resumes, answers) { allowed(context) }
    val question = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { yes ->
        answers++
        // Android stops asking after a second no.
        if (!yes && insisting && activity?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == false) context.openNotificationSettings()
    }
    return NoticeAccess(given) { insist ->
        insisting = insist
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !context.granted(Manifest.permission.POST_NOTIFICATIONS) ->
                question.launch(Manifest.permission.POST_NOTIFICATIONS)
            insist -> context.openNotificationSettings()
        }
    }
}

/** The listener's own settings page where the system has one, else the list of listeners. */
fun Context.openListenerSettings() {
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

/** The app's own switch for seeing what apps are used, where the system opens it, else the list of apps. */
fun Context.openUsageSettings() {
    val own = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.fromParts("package", packageName, null))
    if (runCatching { startActivity(own) }.isFailure) openSafely(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
}

/** A minute of the day in the phone's short time format ("23:00", "11:00 PM"). */
@Composable
fun clockText(minuteOfDay: Int): String =
    LocalTime.of(minuteOfDay / 60 % 24, minuteOfDay % 60).format(timeFormat())

// ------------------------------------------------------------------ App icons

private object AppIconCache {
    private val cache = LruCache<String, ImageBitmap>(96)

    fun get(pkg: String): ImageBitmap? = cache.get(pkg)

    fun load(context: Context, pkg: String): ImageBitmap? = runCatching {
        context.packageManager.getApplicationIcon(pkg).toBitmap(ICON_PX, ICON_PX).asImageBitmap()
    }.getOrNull()?.also { cache.put(pkg, it) }

    const val ICON_PX = 96
}

/** The installed app's real icon, drawn into [shape] on the surface colour. */
@Composable
fun AppIcon(packageName: String, size: Dp, shape: Shape, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    // One for each app: in a list that is being searched a row goes over to another one, and would keep the icon of the one before.
    val bitmap by key(packageName) {
        produceState(AppIconCache.get(packageName)) {
            if (value == null) value = withContext(Dispatchers.IO) { AppIconCache.load(context.applicationContext, packageName) }
        }
    }
    Box(modifier.size(size).clip(shape).background(Omb.colors.surface), contentAlignment = Alignment.Center) {
        bitmap?.let { Image(it, null, Modifier.fillMaxSize()) }
    }
}

// ------------------------------------------------------------------ Layout pieces

/** Status-bar padding and surface background for screens that build their own list. */
@Composable
fun Modifier.screenSurface(surface: androidx.compose.ui.graphics.Color): Modifier =
    fillMaxSize().background(surface).windowInsetsPadding(WindowInsets.statusBars)

/** A row inside a group that explains what's missing, with one small action. */
@Composable
fun HintRow(text: String, action: String, onAction: () -> Unit) {
    TextWithAction(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), action = { PillButton(action, onAction, style = PillStyle.TONAL) }) {
        TextWithIcon(R.drawable.ic_error, Omb.colors.textSecondary, text, Omb.text.rowSub, Omb.colors.textSecondary)
    }
}

/** The 52×32 switch in custom colours, for switches on coloured cards (hero, music). Its [name] is as in [OmbSwitch]. */
@Composable
fun CardSwitch(name: String?, checked: Boolean, onChange: (Boolean) -> Unit, on: androidx.compose.ui.graphics.Color, off: androidx.compose.ui.graphics.Color) {
    androidx.compose.material3.Switch(
        checked = checked,
        onCheckedChange = onChange,
        modifier = Modifier.switchCalled(name),
        colors = androidx.compose.material3.SwitchDefaults.colors(
            checkedThumbColor = off,
            checkedTrackColor = on,
            checkedBorderColor = on,
            uncheckedThumbColor = on,
            uncheckedTrackColor = androidx.compose.ui.graphics.Color.Transparent,
            uncheckedBorderColor = on,
        ),
    )
}

/** The designs' time field: clock icon, small label, big time; tap to pick. */
@Composable
fun TimeField(label: String, time: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val c = Omb.colors
    Row(
        modifier
            .heightIn(min = 60.dp)
            .clip(OmbShapes.inner)
            .background(c.surface)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(painterResource(R.drawable.ic_schedule), null, Modifier.size(20.dp), tint = c.primary)
        Column {
            Text(label, style = Omb.text.meta, color = c.textSecondary)
            Text(time, style = Omb.text.figureM, color = c.text)
        }
    }
}

/** From when until when something works, both in minutes after midnight. */
@Composable
fun TimeFields(start: Int, end: Int, onPick: (start: Boolean) -> Unit) {
    val hours = listOf(clockText(start), clockText(end))
    // Beside the hour, a field holds its icon, the gap after it and 14 dp at each side.
    AdaptiveFields(hours, Omb.text.figureM, gap = 8.dp, inset = 58.dp, { TimeField(stringResource(R.string.set_from), hours[0], it) { onPick(true) } }) {
        TimeField(stringResource(R.string.set_until), hours[1], it) { onPick(false) }
    }
}

/** A Material time picker in a dialog; [minute] is minutes after midnight. */
@Composable
fun TimePickerDialog(minute: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    OmbTimePickerDialog(
        hour = minute / 60 % 24,
        minute = minute % 60,
        onPick = { h, m -> onPick(h * 60 + m) },
        onDismiss = onDismiss,
    )
}

// ------------------------------------------------------------------ Permissions

/** The permissions these screens ask for, each with its own sheet. */
enum class Perm { NOTIFICATION_ACCESS, POST_NOTIFICATIONS, CONTACTS, CALENDAR, DND }

/** Which sheet is open, and what Android was asked; [ask] opens a sheet. Show the sheets with [PermissionSheets]. */
class PermissionFlow internal constructor(showing: Perm? = null, internal var pending: Perm? = null) {
    var showing by mutableStateOf(showing)

    fun ask(perm: Perm) {
        showing = perm
    }

    internal companion object {
        // Android's answer can come to a new screen: the phone was turned with the question open.
        val Saver = listSaver<PermissionFlow, Perm?>({ listOf(it.showing, it.pending) }, { (showing, pending) -> PermissionFlow(showing, pending) })
    }
}

@Composable
fun rememberPermissionFlow(): PermissionFlow = rememberSaveable(saver = PermissionFlow.Saver) { PermissionFlow() }

/**
 * Shows the open permission sheet and, on Allow, the system prompt or settings page.
 * [onResult] gets runtime-permission answers (true when it was granted).
 */
@Composable
fun PermissionSheets(flow: PermissionFlow, onResult: (Perm, Boolean) -> Unit = { _, _ -> }) {
    val context = LocalContext.current
    val result by rememberUpdatedState(onResult)
    val single = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        flow.pending?.let { result(it, ok) }
        flow.pending = null
    }
    val perm = flow.showing ?: return
    val close = { flow.showing = null }
    if (perm == Perm.NOTIFICATION_ACCESS) {
        NotificationAccessSheet(
            onOpen = {
                close()
                context.openListenerSettings()
            },
            onAppInfo = { context.openAppInfo() },
            onDismiss = close,
        )
        return
    }
    PermissionSheet(
        spec = permissionSpec(perm),
        onAllow = {
            close()
            flow.pending = perm
            when (perm) {
                Perm.CONTACTS -> single.launch(Manifest.permission.READ_CONTACTS)
                Perm.CALENDAR -> single.launch(Manifest.permission.READ_CALENDAR)
                Perm.POST_NOTIFICATIONS -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    single.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                Perm.DND -> {
                    flow.pending = null
                    context.openSafely(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                }
                Perm.NOTIFICATION_ACCESS -> Unit
            }
        },
        onDismiss = close,
    )
}

@Composable
private fun permissionSpec(perm: Perm): PermissionSpec {
    val ids = when (perm) {
        Perm.POST_NOTIFICATIONS -> listOf(
            R.string.alerts_perm_pn_eyebrow, R.string.alerts_perm_pn_title, R.string.alerts_perm_pn_body,
            R.string.alerts_perm_pn_why1, R.string.alerts_perm_pn_why2, R.string.alerts_perm_pn_privacy,
        )
        Perm.CONTACTS -> listOf(
            R.string.alerts_perm_contacts_eyebrow, R.string.alerts_perm_contacts_title, R.string.alerts_perm_contacts_body,
            R.string.alerts_perm_contacts_why1, R.string.alerts_perm_contacts_why2, R.string.alerts_perm_contacts_privacy,
        )
        Perm.CALENDAR -> listOf(
            R.string.alerts_perm_cal_eyebrow, R.string.alerts_perm_cal_title, R.string.alerts_perm_cal_body,
            R.string.alerts_perm_cal_why1, R.string.alerts_perm_cal_why2, R.string.alerts_perm_cal_privacy,
        )
        Perm.DND, Perm.NOTIFICATION_ACCESS -> listOf(
            R.string.alerts_perm_dnd_eyebrow, R.string.alerts_perm_dnd_title, R.string.alerts_perm_dnd_body,
            R.string.alerts_perm_dnd_why1, R.string.alerts_perm_dnd_why2, R.string.alerts_perm_dnd_privacy,
        )
    }
    return PermissionSpec(
        icon = R.drawable.ic_shield_check,
        eyebrow = stringResource(ids[0]),
        title = stringResource(ids[1]),
        body = stringResource(ids[2]),
        reasons = listOf(stringResource(ids[3]), stringResource(ids[4])),
        privacy = stringResource(ids[5]),
        allowLabel = stringResource(if (perm == Perm.DND) R.string.alerts_perm_open_settings else R.string.alerts_allow),
        laterLabel = stringResource(R.string.perm_not_now),
    )
}

// ------------------------------------------------------------------ Call permissions together

/** What a [CallPermissionSheet] is for: turning on call alerts, or SMS quick replies. */
enum class CallPerms { CALLS, REPLIES }

/**
 * Calls need several permissions at once, so they're asked in one multi-permission sheet:
 * phone (state, call log, answering), contacts for names, SMS for quick replies. For [CallPerms.REPLIES]
 * SMS is the needed one and the phone line is there because a reply needs the caller's number.
 * [onPhoneAllowed] runs when the phone state permission is granted here.
 */
@Composable
fun CallPermissionSheet(purpose: CallPerms, onPhoneAllowed: () -> Unit, onDone: () -> Unit) {
    val phone = MultiPermissionItem(
        R.drawable.ic_phone,
        stringResource(R.string.settings_perms_phone),
        stringResource(R.string.settings_perms_phone_why),
        listOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.ANSWER_PHONE_CALLS),
        needed = true,
    )
    val sms = MultiPermissionItem(R.drawable.ic_sms, stringResource(R.string.settings_perms_sms), stringResource(R.string.settings_perms_sms_why), listOf(Manifest.permission.SEND_SMS))
    val contacts = MultiPermissionItem(
        R.drawable.ic_contacts,
        stringResource(R.string.settings_perms_contacts),
        stringResource(R.string.settings_perms_contacts_why),
        listOf(Manifest.permission.READ_CONTACTS),
    )
    val calls = purpose == CallPerms.CALLS
    MultiPermissionSheet(
        eyebrow = stringResource(if (calls) R.string.alerts_perm_calls_eyebrow else R.string.alerts_perm_sms_eyebrow),
        title = stringResource(if (calls) R.string.alerts_perms_calls_title else R.string.alerts_perms_replies_title),
        body = stringResource(if (calls) R.string.alerts_perms_calls_body else R.string.alerts_perms_replies_body),
        privacy = stringResource(R.string.alerts_perm_calls_privacy),
        items = if (calls) listOf(phone, contacts, sms) else listOf(sms.copy(needed = true), phone.copy(needed = false)),
        onResult = { result -> if (result[Manifest.permission.READ_PHONE_STATE] == true) onPhoneAllowed() },
        onDone = onDone,
    )
}

/** The notification access sheet: the shared layout plus the [RestrictedNote]. */
@Composable
private fun NotificationAccessSheet(onOpen: () -> Unit, onAppInfo: () -> Unit, onDismiss: () -> Unit) {
    val spec = PermissionSpec(
        icon = R.drawable.ic_shield_check,
        eyebrow = stringResource(R.string.alerts_perm_na_eyebrow),
        title = stringResource(R.string.alerts_perm_na_title),
        body = stringResource(R.string.alerts_perm_na_body),
        reasons = listOf(stringResource(R.string.alerts_perm_na_why1), stringResource(R.string.alerts_perm_na_why3), stringResource(R.string.alerts_perm_na_why2)),
        privacy = stringResource(R.string.alerts_perm_na_privacy),
        allowLabel = stringResource(R.string.alerts_perm_open_settings),
        laterLabel = stringResource(R.string.perm_not_now),
    )
    OmbSheet(onDismiss) {
        PermissionSheetContent(spec, onAllow = onOpen, onLater = onDismiss) { RestrictedNote(onAppInfo) }
    }
}

/** What to do where Android keeps a switch grey: of an app that didn't come from a store, it wants its restricted settings to be allowed first. */
@Composable
internal fun RestrictedNote(onAppInfo: () -> Unit) {
    val c = Omb.colors
    TextWithAction(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.sunContainer).padding(horizontal = 16.dp, vertical = 12.dp),
        action = { PillButton(stringResource(R.string.alerts_perm_app_info), onAppInfo, container = c.onSunContainer, content = c.sunContainer) },
    ) {
        Text(
            stringResource(R.string.alerts_perm_na_restricted),
            style = Omb.text.rowSub.copy(fontWeight = Omb.text.meta.fontWeight, lineHeight = 18.sp),
            color = c.onSunContainer,
        )
    }
}
