package club.touchtech.openmemeband.ui.update

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.NudgeCard
import club.touchtech.openmemeband.ui.components.PermissionSheet
import club.touchtech.openmemeband.ui.components.PermissionSpec
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.fileSize
import club.touchtech.openmemeband.ui.settings.openSafely
import club.touchtech.openmemeband.ui.today.openStorage
import club.touchtech.openmemeband.update.UpdateFailure
import club.touchtech.openmemeband.update.UpdateHold
import club.touchtech.openmemeband.update.UpdateOffer
import club.touchtech.openmemeband.update.UpdateStep
import club.touchtech.openmemeband.updater

/** Stands at the top of the app: opens what Android's installer asks, and lets the updater know whether the app can be seen. */
@Composable
fun UpdateHost() {
    val context = LocalContext.current
    val updater = context.updater
    LifecycleResumeEffect(updater) {
        updater.uncovered(true)
        onPauseOrDispose { updater.uncovered(false) }
    }
    val question by updater.question.collectAsStateWithLifecycle()
    LaunchedEffect(question) {
        val window = question ?: return@LaunchedEffect
        updater.questionShown()
        context.openSafely(window)
    }
}

/** Begins the update, asking first for Android's permission to install apps. Whoever comes back with it needs no second tap. */
@Composable
internal fun rememberUpdate(): () -> Unit {
    val context = LocalContext.current
    val updater = context.updater
    var ask by rememberSaveable { mutableStateOf(false) }
    var waiting by rememberSaveable { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (waiting) {
            waiting = false
            if (context.packageManager.canRequestPackageInstalls()) updater.update()
        }
    }
    if (ask) {
        PermissionSheet(
            spec = PermissionSpec(
                icon = R.drawable.ic_download,
                eyebrow = stringResource(R.string.upd_perm_eyebrow),
                title = stringResource(R.string.upd_perm_title),
                body = stringResource(R.string.upd_perm_body),
                reasons = listOf(stringResource(R.string.upd_perm_why1), stringResource(R.string.upd_perm_why2)),
                privacy = stringResource(R.string.upd_perm_privacy),
                allowLabel = stringResource(R.string.upd_perm_allow),
                laterLabel = stringResource(R.string.perm_not_now),
            ),
            onAllow = {
                ask = false
                waiting = true
                context.openSafely(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", context.packageName, null)))
            },
            onDismiss = { ask = false },
        )
    }
    return { if (context.packageManager.canRequestPackageInstalls()) updater.update() else ask = true }
}

/** Today's card: a newer version, how far it has come, or what stopped it. Shown while the updater's `showsCard` says so. */
@Composable
internal fun UpdateCard(onOpen: () -> Unit) {
    val context = LocalContext.current
    val updater = context.updater
    val offer by updater.offer.collectAsStateWithLifecycle()
    val update = rememberUpdate()
    val known = offer ?: return
    val step = known.step
    val action: Pair<Int, () -> Unit>? = when (step) {
        UpdateStep.Offered -> R.string.upd_update to update
        is UpdateStep.Failed -> when (step.why) {
            UpdateFailure.NO_ROOM -> R.string.unsaved_free to context::openStorage
            UpdateFailure.UNVERIFIED -> R.string.upd_browser to { context.openSafely(known.inBrowser()) }
            else -> R.string.upd_retry to update
        }
        else -> null
    }
    NudgeCard(
        icon = R.drawable.ic_download,
        title = stringResource(
            when (step) {
                is UpdateStep.Downloading -> R.string.upd_downloading
                UpdateStep.Installing -> R.string.upd_installing
                is UpdateStep.Failed -> R.string.upd_failed
                UpdateStep.Offered, is UpdateStep.Held -> R.string.upd_new
            },
        ),
        subtitle = if (step == UpdateStep.Offered) known.inShort() else stepText(known),
        action = action?.let { stringResource(it.first) },
        onAction = { action?.second?.invoke() },
        closeLabel = when (step) {
            is UpdateStep.Downloading -> stringResource(R.string.upd_cancel)
            UpdateStep.Installing -> null
            else -> stringResource(R.string.upd_hide)
        },
        onClose = { if (step is UpdateStep.Downloading) updater.cancel() else updater.dismiss() },
        onClick = onOpen,
    )
}

/** What the newest of its changes is, and how many more there are. */
@Composable
private fun UpdateOffer.inShort(): String {
    val first = info.changes.firstOrNull() ?: return stringResource(R.string.upd_version, info.versionCode)
    val more = info.changes.size - 1
    return if (more == 0) first else "$first\n${counted(R.plurals.upd_more, more)}"
}

/** What there is to say of an update that began, or that couldn't go on. */
@Composable
internal fun stepText(offer: UpdateOffer): String? = when (val step = offer.step) {
    UpdateStep.Offered -> null
    is UpdateStep.Held -> stringResource(
        when (step.by) {
            UpdateHold.WORKOUT -> R.string.upd_held_workout
            UpdateHold.WALK -> R.string.upd_held_walk
            UpdateHold.LISTENING -> R.string.upd_held_listening
            UpdateHold.SENDING -> R.string.upd_held_sending
            UpdateHold.AFTER_WORKOUT -> R.string.upd_held_after
        },
    )
    is UpdateStep.Downloading -> stringResource(R.string.upd_progress, step.percent, LocalContext.current.fileSize(offer.info.size))
    UpdateStep.Installing -> stringResource(R.string.upd_installing_sub)
    is UpdateStep.Failed -> stringResource(
        when (step.why) {
            UpdateFailure.NO_ANSWER -> R.string.upd_no_answer
            UpdateFailure.NO_ROOM -> R.string.upd_no_room
            UpdateFailure.WRONG_FILE -> R.string.upd_wrong_file
            UpdateFailure.REFUSED -> R.string.upd_refused
            UpdateFailure.UNVERIFIED -> R.string.upd_unverified
        },
    )
}

/** The same file for whoever has to install it by hand. */
internal fun UpdateOffer.inBrowser() = Intent(Intent.ACTION_VIEW, Uri.parse(info.url)).addCategory(Intent.CATEGORY_BROWSABLE)

/** What Controle's row says of the updates. */
@Composable
internal fun updateLine(): String {
    val updater = LocalContext.current.updater
    val offer by updater.offer.collectAsStateWithLifecycle()
    val look by updater.look.collectAsStateWithLifecycle()
    val known = offer
    val step = known?.step
    return when {
        step is UpdateStep.Downloading -> stringResource(R.string.upd_row_downloading, step.percent)
        step == UpdateStep.Installing -> stringResource(R.string.upd_installing)
        known != null -> stringResource(R.string.upd_row_available, known.info.versionCode)
        look.running -> stringResource(R.string.upd_looking)
        look.failed -> stringResource(R.string.upd_row_no_answer)
        look.at == null -> stringResource(R.string.upd_never_looked)
        else -> stringResource(R.string.upd_row_newest)
    }
}
