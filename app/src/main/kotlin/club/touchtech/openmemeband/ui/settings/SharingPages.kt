package club.touchtech.openmemeband.ui.settings

import club.touchtech.openmemeband.ui.components.OmbField
import club.touchtech.openmemeband.ui.components.Chevron
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import android.app.Application
import android.content.ClipData
import android.content.Context
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import club.touchtech.openmemeband.ui.components.ticked
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.backup.AppBackup
import club.touchtech.openmemeband.backup.PhoneMove
import club.touchtech.openmemeband.data.SharedAccess
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.backup.PhoneTransfer
import club.touchtech.openmemeband.protocol.backup.TransferCode
import club.touchtech.openmemeband.protocol.data.AccessGrant
import club.touchtech.openmemeband.protocol.data.AccessGrants
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.rememberSensitiveExport
import club.touchtech.openmemeband.ui.components.retainScope
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.code
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ------------------------------------------------------------------ To another phone (070)

/** One side of a move at a time; leaving the page ends it. */
class PhoneMoveViewModel(application: Application) : AndroidViewModel(application) {
    sealed interface State {
        data object Idle : State
        data object Packing : State
        data class Waiting(val code: String, val sent: Float) : State
        data class Receiving(val got: Float) : State
        data class Received(val summary: AppBackup.Summary) : State
        data class Ended(val message: Int, val ok: Boolean = false) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile
    private var open: PhoneMove.Prepared? = null

    @Volatile
    private var closed = false

    fun send() = work(State.Packing) {
        val prepared = PhoneMove.prepare(getApplication()) ?: return@work State.Ended(R.string.traxk_move_no_wifi)
        open = prepared
        // Left the page while it was being packed.
        if (closed) prepared.close()
        _state.value = State.Waiting(prepared.code, 0f)
        val sent = try {
            prepared.serve { _state.value = State.Waiting(prepared.code, it) }
        } finally {
            open = null
        }
        when (sent) {
            PhoneTransfer.Sent.DELIVERED -> State.Ended(R.string.traxk_move_sent, ok = true)
            PhoneTransfer.Sent.TIMED_OUT -> State.Ended(R.string.traxk_move_timed_out)
            PhoneTransfer.Sent.TOO_MANY_WRONG_CODES -> State.Ended(R.string.traxk_move_wrong_codes)
            PhoneTransfer.Sent.CLOSED -> State.Idle
        }
    }

    fun receive(code: TransferCode) = work(State.Receiving(0f)) {
        try {
            when (val result = PhoneMove.receive(getApplication(), code) { _state.value = State.Receiving(it) }) {
                is AppBackup.RestoreResult.Staged -> State.Received(result.summary)
                AppBackup.RestoreResult.NotABackup -> State.Ended(R.string.traxk_move_damaged)
                AppBackup.RestoreResult.TooNew -> State.Ended(R.string.restore_too_new)
            }
        } catch (e: IOException) {
            LogBook.w("Phone move: not received (${e.javaClass.simpleName})")
            State.Ended(R.string.traxk_move_unreachable)
        }
    }

    fun stop() {
        open?.close()
    }

    fun reset() {
        AppBackup.cancelStaged(getApplication())
        _state.value = State.Idle
    }

    override fun onCleared() {
        closed = true
        open?.close()
    }

    private fun work(first: State, block: () -> State) {
        if (_state.value !is State.Idle && _state.value !is State.Ended) return
        _state.value = first
        viewModelScope.launch(Dispatchers.IO) {
            _state.value = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogBook.w("Phone move failed (${e.javaClass.simpleName})")
                State.Ended(R.string.traxk_move_failed)
            }
        }
    }
}

@Composable
internal fun MovePhonePage(vm: PhoneMoveViewModel = viewModel()) {
    val navigator = nav
    val context = LocalContext.current
    val view = LocalView.current
    val state by vm.state.collectAsStateWithLifecycle()
    val guardExport = rememberSensitiveExport()
    var typed by rememberSaveable { mutableStateOf("") }
    var denied by rememberSaveable { mutableStateOf(false) }
    var after by retain { mutableStateOf<(() -> Unit)?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied = !granted
        if (granted) after?.invoke()
        after = null
    }
    fun nearby(action: () -> Unit) {
        if (PhoneMove.needsPermission(context)) {
            after = action
            permission.launch(PhoneMove.LOCAL_NETWORK)
        } else {
            action()
        }
    }
    val busy = state !is PhoneMoveViewModel.State.Idle && state !is PhoneMoveViewModel.State.Ended
    DisposableEffect(busy) {
        view.keepScreenOn = busy
        onDispose { view.keepScreenOn = false }
    }

    PushedScreen(stringResource(R.string.traxk_move_title), onBack = { navigator.back() }) {
        item { Footnote(stringResource(R.string.traxk_move_intro)) }
        (state as? PhoneMoveViewModel.State.Ended)?.let { end ->
            item(key = "end") {
                Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) { BodyNote(stringResource(end.message), error = !end.ok) }
            }
        }
        if (denied) item(key = "denied") { BodyNote(stringResource(R.string.traxk_move_denied), error = true) }
        if (state !is PhoneMoveViewModel.State.Receiving) {
            item(key = "send") {
                SettingsCard(stringResource(R.string.traxk_move_send)) {
                    when (val s = state) {
                        PhoneMoveViewModel.State.Packing -> {
                            BodyNote(stringResource(R.string.traxk_move_packing))
                            LinearProgressIndicator(Modifier.fillMaxWidth(), color = Omb.colors.primary, trackColor = Omb.colors.surface)
                        }
                        is PhoneMoveViewModel.State.Waiting -> {
                            BodyNote(stringResource(if (s.sent > 0f) R.string.traxk_move_sending else R.string.traxk_move_type_code))
                            SelectionContainer {
                                Text(s.code, style = Omb.text.sheetTitle.code(), color = Omb.colors.text)
                            }
                            if (s.sent > 0f) {
                                LinearProgressIndicator({ s.sent }, Modifier.fillMaxWidth(), color = Omb.colors.primary, trackColor = Omb.colors.surface)
                            }
                            PillButton(stringResource(R.string.cancel), vm::stop, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
                        }
                        else -> {
                            BodyNote(stringResource(R.string.traxk_move_send_body))
                            PillButton(
                                stringResource(R.string.traxk_move_send_button),
                                { guardExport { nearby(vm::send) } },
                                Modifier.fillMaxWidth(),
                                large = true,
                            )
                        }
                    }
                }
            }
        }
        if (!busy || state is PhoneMoveViewModel.State.Receiving) {
            item(key = "receive") {
                SettingsCard(stringResource(R.string.traxk_move_receive)) {
                    val s = state
                    if (s is PhoneMoveViewModel.State.Receiving) {
                        BodyNote(stringResource(R.string.traxk_move_receiving))
                        LinearProgressIndicator({ s.got }, Modifier.fillMaxWidth(), color = Omb.colors.primary, trackColor = Omb.colors.surface)
                    } else {
                        val code = remember(typed) { TransferCode.read(typed) }
                        val whole = typed.count { it.isLetterOrDigit() } >= TransferCode.LETTERS
                        BodyNote(stringResource(R.string.traxk_move_receive_body))
                        OmbField(
                            stringResource(R.string.traxk_move_code), typed, { typed = it }, max = 60, capitalization = KeyboardCapitalization.Characters,
                            error = if (whole && code == null) stringResource(R.string.traxk_move_bad_code) else null,
                        )
                        PillButton(
                            stringResource(R.string.traxk_move_receive_button),
                            { code?.let { c -> nearby { vm.receive(c) } } },
                            Modifier.fillMaxWidth(),
                            style = PillStyle.TONAL,
                            enabled = code != null,
                            large = true,
                        )
                    }
                }
            }
        }
        item { Footnote(stringResource(R.string.traxk_move_note)) }
    }
    (state as? PhoneMoveViewModel.State.Received)?.let { RestoreConfirmSheet(it.summary, vm::reset) }
}

// ------------------------------------------------------------------ Access for another app (051, 086)

@Composable
internal fun SharedAccessPage() {
    val navigator = nav
    val context = LocalContext.current
    // An access whose key nobody saw would be of no use to anyone, and stand in the list.
    val scope = retainScope()
    val guardExport = rememberSensitiveExport()
    val tick = rememberSettingsResumeTick()
    val changes by SharedAccess.changes.collectAsStateWithLifecycle()
    val shown by produceState<Pair<List<AccessGrant>, List<AccessGrants.Read>>?>(null, changes, tick) {
        value = withContext(Dispatchers.IO) {
            SharedAccess.refresh(context)
            SharedAccess.grants(context) to SharedAccess.reads(context)
        }
    }
    var making by rememberSaveable { mutableStateOf(false) }
    // Shown once: turning the phone keeps it, and it never goes to the saved state on disk.
    var key by retain { mutableStateOf<String?>(null) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var revoking by retain { mutableStateOf<AccessGrant?>(null) }
    val now = System.currentTimeMillis() / 1000

    PushedScreen(stringResource(R.string.traxk_share_title), onBack = { navigator.back() }) {
        item { Footnote(stringResource(R.string.traxk_share_intro)) }
        val (grants, reads) = shown ?: return@PushedScreen
        if (grants.isNotEmpty()) {
            settingsSection(R.string.traxk_share_given) {
                grants.forEach { g ->
                    row {
                        val state = when (g.state(now)) {
                            AccessGrant.State.ACTIVE -> stringResource(R.string.traxk_share_until, dateTime(context, g.until * 1000))
                            AccessGrant.State.EXPIRED -> stringResource(R.string.traxk_share_expired)
                            AccessGrant.State.REVOKED -> stringResource(R.string.traxk_share_revoked)
                        }
                        ListRow(g.label, "$state\u00A0· ${scopeNames(g.scopes)}", onClick = { open = g.id }, trailing = { Chevron() })
                    }
                }
            }
        }
        item(key = "new") {
            PillButton(stringResource(R.string.traxk_share_new), { making = true }, Modifier.fillMaxWidth(), large = true)
        }
        if (reads.isNotEmpty()) {
            settingsSection(R.string.traxk_share_log) {
                reads.take(60).forEach { r ->
                    row {
                        val what = r.scope?.let { stringResource(scopeName(it)) } ?: stringResource(R.string.traxk_share_nothing_named)
                        val outcome = if (r.outcome == AccessGrants.Outcome.ALLOWED) {
                            counted(R.plurals.traxk_share_rows, r.rows)
                        } else {
                            stringResource(outcomeName(r.outcome))
                        }
                        ListRow(r.app, "$what\u00A0· $outcome\u00A0· ${dateTime(context, r.at * 1000)}")
                    }
                }
            }
        }
        item { Footnote(stringResource(R.string.traxk_share_note, SharedAccess.authority(context))) }
    }

    if (making) {
        NewGrantSheet({ making = false }) { label, scopes, valid, past ->
            making = false
            guardExport { scope.launch { key = withContext(Dispatchers.IO) { SharedAccess.create(context, label, scopes, valid, past) } } }
        }
    }
    key?.let { k -> KeySheet(k) { key = null } }
    shown?.first?.firstOrNull { it.id == open }?.let { g ->
        val active = g.state(now) == AccessGrant.State.ACTIVE
        OmbSheet(onDismiss = { open = null }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(g.label, style = Omb.text.sheetTitle, color = Omb.colors.text)
                BodyNote(stringResource(R.string.traxk_share_detail, scopeNames(g.scopes), dateTime(context, g.oldest * 1000), dateTime(context, g.until * 1000)))
                PillButton(
                    stringResource(if (active) R.string.traxk_share_revoke else R.string.traxk_share_forget),
                    {
                        open = null
                        if (active) revoking = g else scope.launch(Dispatchers.IO) { SharedAccess.forget(context, g.id) }
                    },
                    Modifier.fillMaxWidth(),
                    large = true,
                )
                PillButton(stringResource(R.string.truth_close), { open = null }, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
            }
        }
    }
    revoking?.let { g ->
        ConfirmDialog(
            question = stringResource(R.string.traxk_share_revoke_q, g.label),
            confirm = stringResource(R.string.traxk_share_revoke),
            onConfirm = {
                revoking = null
                scope.launch(Dispatchers.IO) { SharedAccess.revoke(context, g.id) }
            },
            onDismiss = { revoking = null },
        )
    }
}

@Composable
private fun scopeNames(scopes: Set<AccessGrant.Scope>): String = scopes.map { stringResource(scopeName(it)) }.joinToString(", ")

private fun scopeName(scope: AccessGrant.Scope): Int = when (scope) {
    AccessGrant.Scope.STEPS -> R.string.traxk_share_steps
    AccessGrant.Scope.HEART_RATE -> R.string.traxk_share_hr
    AccessGrant.Scope.SLEEP -> R.string.traxk_share_scope_sleep
    AccessGrant.Scope.WORKOUTS -> R.string.traxk_share_workouts
}

private fun outcomeName(outcome: AccessGrants.Outcome): Int = when (outcome) {
    AccessGrants.Outcome.ALLOWED -> R.string.traxk_share_allowed
    AccessGrants.Outcome.UNKNOWN_KEY -> R.string.traxk_share_unknown_key
    AccessGrants.Outcome.EXPIRED -> R.string.traxk_share_expired
    AccessGrants.Outcome.REVOKED -> R.string.traxk_share_revoked
    AccessGrants.Outcome.OUT_OF_SCOPE -> R.string.traxk_share_out_of_scope
}

@Composable
private fun NewGrantSheet(onDismiss: () -> Unit, onCreate: (String, Set<AccessGrant.Scope>, Int, Int) -> Unit) {
    var label by rememberSaveable { mutableStateOf("") }
    var scopes by rememberSaveable { mutableStateOf(emptySet<AccessGrant.Scope>()) }
    var valid by rememberSaveable { mutableStateOf(1) }
    var past by rememberSaveable { mutableStateOf(1) }
    OmbSheet(onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.traxk_share_new), style = Omb.text.sheetTitle, color = Omb.colors.text)
            OmbField(stringResource(R.string.traxk_share_who), label, { label = it }, max = 40)
            RowGroup {
                AccessGrant.Scope.entries.forEach { s ->
                    row {
                        ListRow(
                            stringResource(scopeName(s)),
                            null,
                            Modifier.ticked(s in scopes),
                            onClick = { scopes = if (s in scopes) scopes - s else scopes + s },
                            trailing = { Checkbox(checked = s in scopes, onCheckedChange = null) },
                        )
                    }
                }
            }
            BodyNote(stringResource(R.string.traxk_share_valid))
            ChoicePills(listOf(1, 7, 30, 90).map { it to pluralStringResource(R.plurals.traxk_share_days, it, it) }, valid) { valid = it }
            BodyNote(stringResource(R.string.traxk_share_past))
            ChoicePills(listOf(1, 7, 30, 365).map { it to pluralStringResource(R.plurals.traxk_share_days, it, it) }, past) { past = it }
            PillButton(
                stringResource(R.string.traxk_share_create),
                { onCreate(label.trim(), scopes, valid, past) },
                Modifier.fillMaxWidth(),
                enabled = label.isNotBlank() && scopes.isNotEmpty(),
                large = true,
            )
        }
    }
}

@Composable
private fun KeySheet(key: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    OmbSheet(onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.traxk_share_key), style = Omb.text.sheetTitle, color = Omb.colors.text)
            BodyNote(stringResource(R.string.traxk_share_key_body))
            SelectionContainer { Text(key, style = Omb.text.body.code(), color = Omb.colors.text) }
            SelectionContainer { BodyNote(howToRead(context)) }
            PillButton(
                stringResource(if (copied) R.string.traxk_share_copied else R.string.traxk_share_copy),
                {
                    val clip = ClipData.newPlainText("", key)
                    // Keeps the key out of the clipboard preview.
                    clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
                    scope.launch {
                        clipboard.setClipEntry(clip.toClipEntry())
                        copied = true
                    }
                },
                Modifier.fillMaxWidth(),
                large = true,
                icon = R.drawable.ic_content_copy,
            )
            PillButton(stringResource(R.string.traxk_share_key_done), onDismiss, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
        }
    }
}

/** An address for the other app's settings; names, not prose, so it isn't translated. */
private fun howToRead(context: Context) = "content://${SharedAccess.authority(context)}/steps | heart_rate | sleep | workouts"
