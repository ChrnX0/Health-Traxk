package club.touchtech.openmemeband.ui.alerts

import club.touchtech.openmemeband.features.PhoneSettings
import club.touchtech.openmemeband.ui.band.awayText
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import androidx.annotation.DrawableRes
import android.Manifest
import android.app.NotificationManager
import android.os.Build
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.TextWithIcon
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.control.hexBytes
import club.touchtech.openmemeband.features.MiscSettingsFeed
import club.touchtech.openmemeband.features.BandSupport
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.CallAlerts
import club.touchtech.openmemeband.features.FeatureState
import club.touchtech.openmemeband.features.NotificationForwarder
import club.touchtech.openmemeband.features.QuickReplies
import club.touchtech.openmemeband.protocol.features.MiscSettings
import club.touchtech.openmemeband.protocol.features.ScreenOnSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.READ_SETTING_MS
import club.touchtech.openmemeband.ui.components.ReadWhileOpen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.RowGroupScope
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.lists.ListsEntryViewModel
import club.touchtech.openmemeband.ui.lists.SosAlertsRow
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

/** Notifications, calls, phone controls, calendar and contacts: everything the band is told about. */
@Composable
fun AlertsScreen() {
    val viewModel: FeaturesViewModel = viewModel()
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val replies by viewModel.quickReplies.collectAsStateWithLifecycle()
    val recent by viewModel.recentApps.collectAsStateWithLifecycle()
    val bandSettings by viewModel.bandSettings.collectAsStateWithLifecycle()
    val misc by viewModel.misc.collectAsStateWithLifecycle()
    val records by viewModel.settingRecords.collectAsStateWithLifecycle()
    val capabilities by viewModel.capabilities.collectAsStateWithLifecycle()
    val support by viewModel.bandSupport.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val link by context.bandManager.link.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    ReadWhileOpen(connected, READ_SETTING_MS) { viewModel.readAgain(SettingKind.SCREEN_ON_NOTIFICATIONS) }
    val navigator = nav
    val perms = rememberPermissionFlow()
    val resume = rememberResumeTick()
    var permTick by remember { mutableIntStateOf(0) }

    val hasAccess = remember(resume, permTick) { NotificationForwarder.hasAccess(context) }
    val callsGranted = remember(resume, permTick) { context.granted(Manifest.permission.READ_PHONE_STATE) }
    val numberGranted = remember(resume, permTick) { context.granted(Manifest.permission.READ_CALL_LOG) }
    val calendarGranted = remember(resume, permTick) { context.granted(Manifest.permission.READ_CALENDAR) }
    val contactsGranted = remember(resume, permTick) { context.granted(Manifest.permission.READ_CONTACTS) }
    val notificationsAllowed = remember(resume, permTick) { context.getSystemService(NotificationManager::class.java).areNotificationsEnabled() }
    val dndAccess = remember(resume, permTick) { context.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted }
    val events by produceState<Int?>(null, resume, permTick, s.calendarOn) {
        value = if (s.calendarOn && calendarGranted) viewModel.calendarCount() else null
    }
    val starred by produceState<Int?>(null, resume, permTick, s.favouritesOn) {
        value = if (s.favouritesOn && contactsGranted) viewModel.starredCount() else null
    }
    var picking by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var callPerms by rememberSaveable { mutableStateOf(false) }
    val entries: ListsEntryViewModel = viewModel()
    val sosShown by entries.sosVisible.collectAsStateWithLifecycle()
    val favouritesShown = support[BandSupport.FAVOURITES] != false
    val register = rememberRegisterHint(resume)
    val chosen = s.allowedApps.onThisPhone()
    val ruled = (s.allowedApps + s.appRules.keys).onThisPhone()

    PermissionSheets(perms) { perm, ok ->
        permTick++
        if (ok) {
            when (perm) {
                Perm.CALENDAR -> viewModel.update { it.copy(calendarOn = true) }
                Perm.CONTACTS -> viewModel.update { it.copy(favouritesOn = true) }
                else -> Unit
            }
        }
    }

    PushedScreen(stringResource(R.string.alerts_title), onBack = { navigator.back() }) {
        item {
            Hero(
                s = s,
                chosen = chosen,
                hasAccess = hasAccess,
                recent = recent,
                onSwitch = { on ->
                    if (on && !hasAccess) perms.ask(Perm.NOTIFICATION_ACCESS)
                    viewModel.update { it.copy(notificationsOn = on) }
                },
                onAccess = { perms.ask(Perm.NOTIFICATION_ACCESS) },
                onChoose = { navigator.push(Route.AppPicker) },
            )
        }
        if (register.shown && hasAccess && s.notificationsOn && chosen.isNotEmpty()) item { RegisterHintRow(register) }

        section(R.string.alerts_when_to_buzz) {
            if (!s.notificationsOn || !hasAccess) row { ListRow(stringResource(R.string.alerts_when_off), stringResource(R.string.alerts_when_off_sub), leading = { IconTile(R.drawable.ic_notifications) }) }
            row {
                SwitchListRow(stringResource(R.string.alerts_screen_off), stringResource(R.string.alerts_screen_off_sub), checked = s.skipWhenScreenOn, icon = R.drawable.ic_visibility_off) { on ->
                    viewModel.update { it.copy(skipWhenScreenOn = on) }
                }
            }
            // The band keeps these; each row is there once the band has sent its value, and stays with
            // the last one read, locked, while the band is away. The screen switch can come from either
            // of two commands, and is written with the one that answered.
            fun lastRead(key: String) = records.values[key]?.value.takeIf { !connected }
            val screenRaw = bandSettings[SettingKind.SCREEN_ON_NOTIFICATIONS]
            val screenOn = screenRaw?.let { ScreenOnSettings.read(it).enabled } ?: misc.wakeScreen
                ?: lastRead(BandSupport.setting(SettingKind.SCREEN_ON_NOTIFICATIONS))?.let(::hexBytes)?.let { ScreenOnSettings.read(it).enabled }
                ?: lastRead(MiscSettingsFeed.WAKE_SCREEN)?.toBooleanStrictOrNull()
            if (screenOn != null) {
                row {
                    BandScreenRow(R.string.gaps_screen_on, R.string.gaps_screen_on_sub, screenOn, connected) { on ->
                        if (screenRaw != null) {
                            viewModel.changeSetting(SettingKind.SCREEN_ON_NOTIFICATIONS) { ScreenOnSettings(on).applyTo(it) }
                        } else {
                            viewModel.writeScreenOptions(MiscSettings(wakeScreen = on))
                        }
                    }
                }
            }
            (misc.onlyWhenLocked ?: lastRead(MiscSettingsFeed.ONLY_LOCKED)?.toBooleanStrictOrNull())?.let { locked ->
                row {
                    BandScreenRow(R.string.gaps_only_locked, R.string.gaps_only_locked_sub, locked, connected, R.drawable.ic_lock) { on ->
                        viewModel.writeScreenOptions(MiscSettings(onlyWhenLocked = on))
                    }
                }
            }
            (misc.onlyWhenWorn ?: lastRead(MiscSettingsFeed.ONLY_WORN)?.toBooleanStrictOrNull())?.let { worn ->
                row {
                    BandScreenRow(R.string.gaps_only_worn, R.string.gaps_only_worn_sub, worn, connected) { on ->
                        viewModel.writeScreenOptions(MiscSettings(onlyWhenWorn = on))
                    }
                }
            }
            (misc.whenWristDown ?: lastRead(MiscSettingsFeed.WRIST_DOWN)?.toBooleanStrictOrNull())?.let { shown ->
                row {
                    BandScreenRow(R.string.gaps_wrist_down, R.string.gaps_wrist_down_sub, shown, connected, R.drawable.ic_visibility_off) { on ->
                        viewModel.writeScreenOptions(MiscSettings(whenWristDown = on))
                    }
                }
            }
            row {
                SwitchListRow(
                    stringResource(R.string.alerts_clear_phone),
                    stringResource(R.string.alerts_clear_phone_sub),
                    checked = s.dismissOnPhone,
                    icon = R.drawable.ic_check_circle,
                    iconContainer = Omb.colors.mintContainer,
                    iconContent = Omb.colors.onMintContainer,
                ) { on -> viewModel.update { it.copy(dismissOnPhone = on) } }
            }
            row {
                val q = s.quietHours
                SwitchListRow(
                    stringResource(R.string.alerts_quiet),
                    if (q.enabled) stringResource(R.string.alerts_quiet_sub, clockText(q.startMinute), clockText(q.endMinute)) else stringResource(R.string.alerts_quiet_off_sub),
                    checked = q.enabled,
                    icon = R.drawable.ic_bedtime,
                    iconContainer = Omb.colors.sunContainer,
                    iconContent = Omb.colors.onSunContainer,
                ) { on -> viewModel.update { it.copy(quietHours = it.quietHours.copy(enabled = on)) } }
            }
            if (s.quietHours.enabled) {
                row {
                    Box(Modifier.padding(16.dp)) { TimeFields(s.quietHours.startMinute, s.quietHours.endMinute) { picking = it } }
                }
            }
            row {
                SwitchListRow(stringResource(R.string.alerts_follow_dnd), stringResource(R.string.alerts_follow_dnd_sub), checked = s.followPhoneDnd, icon = R.drawable.ic_notifications) { on ->
                    viewModel.update { it.copy(followPhoneDnd = on) }
                }
            }
            if (capabilities?.vibrationPatterns == true) {
                row {
                    NavRow(stringResource(R.string.vib_title), stringResource(R.string.vib_row_sub), icon = R.drawable.ic_vibration) {
                        navigator.push(Route.Vibrations)
                    }
                }
            }
            if (ruled.isNotEmpty()) {
                row {
                    val customCount = ruled.count { !s.ruleFor(it).isDefault }
                    val apps = pluralStringResource(R.plurals.alerts_apps_count, ruled.size, ruled.size)
                    NavRow(
                        stringResource(R.string.alerts_rules_row_title),
                        if (customCount == 0) stringResource(R.string.alerts_rules_row_default, apps) else stringResource(R.string.today_sub, apps, counted(R.plurals.count_custom, customCount)),
                        icon = R.drawable.ic_tune,
                        iconContainer = Omb.colors.sunContainer,
                        iconContent = Omb.colors.onSunContainer,
                    ) { navigator.push(Route.AppRulesList) }
                }
            }
        }

        section(R.string.alerts_on_screen) {
            row {
                SwitchListRow(
                    stringResource(R.string.alerts_emoji_names),
                    stringResource(if (s.emojiNames) R.string.alerts_emoji_names_sub else R.string.alerts_emoji_names_off_sub),
                    checked = s.emojiNames,
                    icon = R.drawable.ic_mood,
                ) { on -> viewModel.update { it.copy(emojiNames = on) } }
            }
            // Only on a band that has such cards, and with the seal until one of them is seen on a wrist.
            if (support[BandSupport.LIVE_NOTICES] == true) {
                row {
                    SwitchListRow(
                        stringResource(R.string.alerts_live_notices),
                        stringResource(R.string.alerts_live_notices_sub),
                        checked = s.liveNotices && hasAccess,
                        icon = R.drawable.ic_notifications_active,
                        mark = if (PhoneSettings.LIVE_NOTICES in records.proven) null else ({ TestingSeal() }),
                    ) { on ->
                        if (on && !hasAccess) perms.ask(Perm.NOTIFICATION_ACCESS)
                        viewModel.update { it.copy(liveNotices = on) }
                    }
                }
            }
        }

        section(R.string.alerts_calls) {
            row {
                SwitchListRow(
                    stringResource(R.string.alerts_calls_on),
                    stringResource(R.string.alerts_calls_on_sub),
                    checked = s.callsOn && callsGranted,
                    icon = R.drawable.ic_phone,
                    iconContainer = Omb.colors.mintContainer,
                    iconContent = Omb.colors.onMintContainer,
                ) { on -> if (on && !callsGranted) callPerms = true else viewModel.update { it.copy(callsOn = on) } }
            }
            if (s.callsOn && callsGranted && !numberGranted) {
                row { HintRow(stringResource(R.string.alerts_calls_no_log), stringResource(R.string.alerts_allow)) { callPerms = true } }
            }
            row {
                SwitchListRow(
                    stringResource(R.string.alerts_app_calls),
                    stringResource(R.string.alerts_app_calls_sub),
                    checked = s.appCallsOn && hasAccess,
                    enabled = s.callsOn && callsGranted,
                    icon = R.drawable.ic_phone,
                ) { on ->
                    if (on && !hasAccess) perms.ask(Perm.NOTIFICATION_ACCESS)
                    viewModel.update { it.copy(appCallsOn = on) }
                }
            }
            row {
                SwitchListRow(
                    stringResource(R.string.alerts_answer),
                    stringResource(R.string.alerts_answer_sub),
                    checked = s.answerFromBand,
                    enabled = s.callsOn && callsGranted,
                    icon = R.drawable.ic_phone,
                ) { on -> viewModel.setAnswerFromBand(on) }
            }
            if (register.shown && s.callsOn && callsGranted && s.answerFromBand && s.appCallsOn && hasAccess) {
                row { HintRow(stringResource(R.string.alerts_app_calls_answer), stringResource(R.string.alerts_allow), register.ask) }
            }
            row {
                NavRow(
                    stringResource(R.string.alerts_quick_replies),
                    repliesSummary(replies),
                    icon = R.drawable.ic_sms,
                    iconContainer = Omb.colors.sunContainer,
                    iconContent = Omb.colors.onSunContainer,
                ) { navigator.push(Route.QuickReplies) }
            }
        }

        section(R.string.alerts_phone) {
            row {
                SwitchListRow(stringResource(R.string.alerts_find_phone), stringResource(R.string.alerts_find_phone_sub), checked = s.findPhoneOn, icon = R.drawable.ic_vibration) { on ->
                    viewModel.update { it.copy(findPhoneOn = on) }
                }
            }
            if (s.findPhoneOn && !notificationsAllowed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                row { HintRow(stringResource(R.string.alerts_find_phone_hint), stringResource(R.string.alerts_allow)) { perms.ask(Perm.POST_NOTIFICATIONS) } }
            }
            row {
                SwitchListRow(
                    stringResource(R.string.alerts_mute),
                    stringResource(if (dndAccess) R.string.alerts_mute_dnd_ok else R.string.alerts_mute_dnd_missing),
                    checked = s.silentSyncOn,
                    icon = R.drawable.ic_notifications_active,
                    iconContainer = Omb.colors.sunContainer,
                    iconContent = Omb.colors.onSunContainer,
                ) { on -> viewModel.update { it.copy(silentSyncOn = on) } }
            }
            if (s.silentSyncOn && !dndAccess) {
                row { HintRow(stringResource(R.string.alerts_mute_hint), stringResource(R.string.alerts_allow)) { perms.ask(Perm.DND) } }
            }
        }

        section(if (favouritesShown || sosShown) R.string.alerts_calendar_contacts else R.string.alerts_calendar_section) {
            row {
                val n = events
                SwitchListRow(
                    stringResource(R.string.alerts_calendar),
                    if (n != null) pluralStringResource(R.plurals.alerts_calendar_count, n, n) else stringResource(R.string.alerts_calendar_sub),
                    checked = s.calendarOn && calendarGranted,
                    icon = R.drawable.ic_calendar_today,
                    iconContainer = Omb.colors.mintContainer,
                    iconContent = Omb.colors.onMintContainer,
                ) { on ->
                    if (on && !calendarGranted) perms.ask(Perm.CALENDAR) else viewModel.update { it.copy(calendarOn = on) }
                }
            }
            if (favouritesShown) row {
                val n = starred
                NavRow(
                    stringResource(R.string.alerts_favourites),
                    when {
                        !(s.favouritesOn && contactsGranted) -> stringResource(R.string.alerts_favourites_off)
                        n == null -> null
                        n == 0 -> stringResource(R.string.alerts_favourites_none)
                        else -> pluralStringResource(R.plurals.alerts_favourites_sent, n, n)
                    },
                    icon = R.drawable.ic_contacts,
                ) { navigator.push(Route.FavouriteContacts) }
            }
            if (sosShown) row { SosAlertsRow(entries) }
        }
    }

    if (callPerms) {
        CallPermissionSheet(
            CallPerms.CALLS,
            onPhoneAllowed = { viewModel.update { it.copy(callsOn = true) } },
            onDone = {
                callPerms = false
                permTick++
            },
        )
    }

    picking?.let { start ->
        val q = s.quietHours
        TimePickerDialog(
            minute = if (start) q.startMinute else q.endMinute,
            onPick = { m ->
                viewModel.update { it.copy(quietHours = if (start) it.quietHours.copy(startMinute = m) else it.quietHours.copy(endMinute = m)) }
                picking = null
            },
            onDismiss = { picking = null },
        )
    }
}

/** A switch the band itself stores, about alerts on its screen; without the band it shows the last value read. */
@Composable
private fun BandScreenRow(title: Int, subtitle: Int, checked: Boolean, connected: Boolean, @DrawableRes icon: Int = R.drawable.ic_watch, onChange: (Boolean) -> Unit) {
    SwitchListRow(
        stringResource(title),
        if (connected) stringResource(subtitle) else awayText(R.string.today_goals_buzz_connect),
        checked = checked,
        enabled = connected,
        icon = icon,
        iconContainer = Omb.colors.sunContainer,
        iconContent = Omb.colors.onSunContainer,
        onChange = onChange,
    )
}

/** An eyebrow over a rounded group; the eyebrow's own top padding makes the 20 dp gap between sections. */
private fun LazyListScope.section(title: Int, build: RowGroupScope.() -> Unit) {
    item { SectionBlock(stringResource(title), build) }
}

@Composable
internal fun SectionBlock(title: String, build: RowGroupScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(title)
        RowGroup(build = build)
    }
}

@Composable
private fun repliesSummary(replies: QuickReplies?): String = when {
    replies == null -> stringResource(R.string.alerts_replies_not_read)
    !replies.supported -> stringResource(R.string.alerts_replies_unsupported)
    else -> {
        val n = CallAlerts.smsReplies(replies.replies).size
        val count = counted(R.plurals.alerts_replies_count, n)
        if (replies.replies.any(CallAlerts::isAnswer)) stringResource(R.string.alerts_replies_answer_first, count) else count
    }
}

/** The blue card on top: master switch, access state, chosen apps and "Choose apps". */
@Composable
private fun Hero(
    s: FeatureState,
    chosen: Set<String>,
    hasAccess: Boolean,
    recent: List<String>,
    onSwitch: (Boolean) -> Unit,
    onAccess: () -> Unit,
    onChoose: () -> Unit,
) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.hero).background(c.primary).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        TextWithSide(
            Modifier.fillMaxWidth(), beside = Alignment.Top,
            // Without the access nothing is forwarded, so it doesn't look on.
            side = { CardSwitch(stringResource(R.string.alerts_hero_title), s.notificationsOn && hasAccess, onSwitch, on = c.onPrimary, off = c.primary) },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                WholeText(
                    stringResource(R.string.alerts_hero_title),
                    style = Omb.text.barTitle,
                    color = c.onPrimary,
                    // The switch says it.
                    modifier = Modifier.forTheEye(),
                )
                TextWithIcon(
                    if (hasAccess) R.drawable.ic_check_circle else R.drawable.ic_error, c.onPrimary,
                    stringResource(if (hasAccess) R.string.alerts_access_ok else R.string.alerts_access_missing), Omb.text.note, c.onPrimary,
                    if (hasAccess) Modifier else Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onAccess), size = 14.dp,
                )
            }
        }
        val order = recent.withIndex().associate { it.value to it.index }
        val shown = chosen.sortedWith(compareBy({ order[it] ?: Int.MAX_VALUE }, { it })).take(MAX_HERO_ICONS)
        TextWithSide(
            Modifier.fillMaxWidth(), below = 12.dp, leads = true,
            side = {
                Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
                    shown.forEach { pkg ->
                        Box(Modifier.size(36.dp).clip(CircleShape).background(c.primary).padding(2.dp)) {
                            AppIcon(pkg, 32.dp, CircleShape)
                        }
                    }
                }
            },
        ) {
            val n = chosen.size
            TextWithSide(
                side = {
                    PillButton(
                        stringResource(R.string.feat_choose_apps),
                        onChoose,
                        Modifier.heightIn(min = 40.dp),
                        container = if (c.isDark) c.onPrimary else c.sunContainer,
                        content = if (c.isDark) c.primary else c.onSunContainer,
                    )
                },
            ) {
                Text(
                    if (n == 0) stringResource(R.string.alerts_no_apps) else pluralStringResource(R.plurals.alerts_apps_count, n, n),
                    style = Omb.text.note,
                    color = c.onPrimary,
                )
            }
        }
    }
}

private const val MAX_HERO_ICONS = 5
