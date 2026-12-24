package club.touchtech.openmemeband.ui.cpap

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.RetainObserver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.MyAirEntry
import club.touchtech.openmemeband.health.MyAirTrouble
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.NoSpaces
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.components.typed
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch

/**
 * A sign-in to myAir as it goes: what was typed, what myAir is being asked and what came of it. The page keeps it while the phone turns, and nothing
 * of it is ever written down. Closing the sheet lets go of all of it, the question that is out included.
 */
internal class MyAirSignIn(private val vm: CpapViewModel) : RetainObserver {
    /** What the sheet asks the person for. */
    enum class Step { ACCOUNT, CODE }

    /** What myAir is being asked for. */
    enum class Asking { ENTRY, CODE, CONFIRMATION }

    /** Null while the sheet is closed. */
    var step by mutableStateOf<Step?>(null)
        private set
    var asking by mutableStateOf<Asking?>(null)
        private set

    /** What stood in the way of the last question. */
    var no by mutableStateOf<MyAirEntry.No?>(null)
        private set

    /** The code that went to the person's email, once it did. */
    var mailed by mutableStateOf<MyAirEntry.Code?>(null)
        private set

    // New ones each time: a field also remembers what was taken back from it.
    var email by mutableStateOf(TextFieldState())
        private set
    var password by mutableStateOf(TextFieldState())
        private set
    var code by mutableStateOf(TextFieldState())
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** With the email already there for somebody who was signed in. */
    fun open(known: String? = null) {
        email = TextFieldState(known.orEmpty())
        step = Step.ACCOUNT
    }

    /** For an account that is here already, and of which myAir wants to know a code. */
    fun openForCode() {
        step = Step.CODE
        mail()
    }

    fun enter() = ask(Asking.ENTRY) { vm.signIn(email.text.toString(), password.text.toString()) }

    /** Has a code sent, the first one or another. */
    fun mail() = ask(Asking.CODE) { mailed?.let { vm.another(it) } ?: vm.signInAgain() }

    fun confirm() {
        val waiting = mailed ?: return
        ask(Asking.CONFIRMATION) { vm.confirm(waiting, code.text.toString()) }
    }

    private fun ask(what: Asking, question: suspend () -> MyAirEntry) {
        if (asking != null) return
        asking = what
        no = null
        scope.launch {
            val answer = question()
            asking = null
            when (answer) {
                MyAirEntry.In -> close()
                is MyAirEntry.Code -> {
                    mailed = answer
                    code = TextFieldState()
                    step = Step.CODE
                }
                is MyAirEntry.No -> {
                    no = answer
                    if (step == Step.CODE && answer.trouble in WANTS_THE_ACCOUNT) {
                        if (email.text.isEmpty()) email = TextFieldState(vm.state.value.email.orEmpty())
                        step = Step.ACCOUNT
                    }
                }
            }
        }
    }

    fun close() {
        scope.coroutineContext.cancelChildren()
        listOf(email, password, code).forEach { it.clearText() }
        email = TextFieldState()
        password = TextFieldState()
        code = TextFieldState()
        step = null
        asking = null
        no = null
        mailed = null
    }

    override fun onRetained() = Unit
    override fun onEnteredComposition() = Unit
    override fun onExitedComposition() = Unit
    override fun onRetired() = end()
    override fun onUnused() = end()

    private fun end() {
        close()
        scope.cancel()
    }

    private companion object {
        /** No code gets past these: they take the email and the password again. */
        val WANTS_THE_ACCOUNT = setOf(MyAirTrouble.REFUSED, MyAirTrouble.LOCKED, MyAirTrouble.NEW_PASSWORD, MyAirTrouble.NOT_KEPT)
    }
}

@Composable
internal fun MyAirSheet(signIn: MyAirSignIn) = OmbSheet(onDismiss = { signIn.close() }) {
    when (signIn.step) {
        MyAirSignIn.Step.ACCOUNT -> AccountStep(signIn)
        MyAirSignIn.Step.CODE -> CodeStep(signIn)
        null -> Unit
    }
}

@Composable
private fun AccountStep(signIn: MyAirSignIn) {
    val busy = signIn.asking != null
    val ready = !busy && signIn.email.text.isNotBlank() && signIn.password.text.isNotEmpty()
    Head(stringResource(R.string.cpap_enter), stringResource(R.string.cpap_enter_sub))
    OutlinedTextField(
        state = signIn.email,
        enabled = !busy,
        label = { Text(stringResource(R.string.qrc_type_email)) },
        textStyle = LocalTextStyle.current.typed(),
        inputTransformation = NoSpaces,
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
        shape = OmbShapes.small,
        modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Username + ContentType.EmailAddress },
    )
    // Hidden again once the phone turns.
    var shown by remember { mutableStateOf(false) }
    OutlinedSecureTextField(
        state = signIn.password,
        enabled = !busy,
        label = { Text(stringResource(R.string.h_import_password)) },
        trailingIcon = { Eye(shown) { shown = !shown } },
        textObfuscationMode = if (shown) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
        onKeyboardAction = { if (ready) signIn.enter() },
        shape = OmbShapes.small,
        modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Password },
    )
    Outcome(signIn.no) {
        PillButton(stringResource(if (busy) R.string.cpap_entering else R.string.cpap_enter_do), { signIn.enter() }, Modifier.fillMaxWidth(), large = true, enabled = ready)
    }
}

@Composable
private fun CodeStep(signIn: MyAirSignIn) {
    val busy = signIn.asking != null
    if (signIn.mailed == null) {
        // Nothing to type yet: it is being asked for, or didn't go out.
        Head(stringResource(R.string.cpap_wants_code), stringResource(R.string.cpap_wants_code_sub))
        Outcome(signIn.no) {
            PillButton(stringResource(if (busy) R.string.cpap_code_coming else R.string.band_retry), { signIn.mail() }, Modifier.fillMaxWidth(), large = true, enabled = !busy)
        }
        return
    }
    val ready = !busy && signIn.code.text.isNotBlank()
    Head(stringResource(R.string.cpap_code), stringResource(R.string.cpap_code_sub))
    OutlinedTextField(
        state = signIn.code,
        enabled = !busy,
        label = { Text(stringResource(R.string.traxk_move_code)) },
        textStyle = LocalTextStyle.current.typed(),
        inputTransformation = NoSpaces,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
        onKeyboardAction = { if (ready) signIn.confirm() },
        shape = OmbShapes.small,
        modifier = Modifier.fillMaxWidth(),
    )
    Outcome(signIn.no) {
        val confirming = signIn.asking == MyAirSignIn.Asking.CONFIRMATION
        PillButton(stringResource(if (confirming) R.string.cpap_confirming else R.string.cpap_confirm), { signIn.confirm() }, Modifier.fillMaxWidth(), large = true, enabled = ready)
        val mailing = signIn.asking == MyAirSignIn.Asking.CODE
        PillButton(
            stringResource(if (mailing) R.string.cpap_code_coming else R.string.cpap_code_another), { signIn.mail() }, Modifier.fillMaxWidth(), PillStyle.TEXT, large = true, enabled = !busy,
        )
    }
}

@Composable
private fun Head(title: String, note: String) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(title, Modifier.semantics { heading() }, style = Omb.text.sheetTitle, color = Omb.colors.text)
    Text(note, style = Omb.text.body, color = Omb.colors.textSecondary)
}

/** What stood in the way, right above the [buttons] that try again. A screen reader says it when it comes, as it does what the buttons are waiting for. */
@Composable
private fun Outcome(no: MyAirEntry.No?, buttons: @Composable () -> Unit) =
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (no != null) StatusBanner(Tone.WARN, Indicator.DOT, stringResource(no.trouble.title), no.trouble.why(no.until), null, {})
        buttons()
    }

@Composable
private fun Eye(open: Boolean, onClick: () -> Unit) =
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(
            painterResource(if (open) R.drawable.ic_visibility else R.drawable.ic_visibility_off),
            stringResource(if (open) R.string.cpap_hide_password else R.string.cpap_show_password), Modifier.size(20.dp), tint = Omb.colors.textSecondary,
        )
    }
