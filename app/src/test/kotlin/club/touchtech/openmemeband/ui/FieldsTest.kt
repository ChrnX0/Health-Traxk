package club.touchtech.openmemeband.ui

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.NumberField
import club.touchtech.openmemeband.ui.components.NumbersOnly
import club.touchtech.openmemeband.ui.components.OmbField
import club.touchtech.openmemeband.ui.components.SecretField
import club.touchtech.openmemeband.ui.lists.PickerField
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The box that one types in, wherever it stands. That no page draws its own is in [OneLookTest], and how it grows with the text in [TypedTextsTest]. */
class FieldsTest : RealApp() {
    override val drawsPages = false
    private var name by mutableStateOf("")
    private var error by mutableStateOf<String?>(null)
    private val key = TextFieldState()

    private fun show(fontScale: Float = 1f, piece: @Composable () -> Unit) {
        open(fontScale = fontScale)
        activity.setContent { OpenMemeBandTheme(reduceMotion = true) { Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) { piece() } } }
        settle(100)
    }

    private fun field(label: String): SemanticsNode = find(label) { SemanticsActions.SetText in it.config }

    private fun focused(label: String) = field(label).config.getOrNull(SemanticsProperties.Focused) == true

    /** The box of a field was wider and higher than what took the finger: on its name, or beside the text, nothing happened. */
    @Test
    fun `a finger anywhere on the box of a field brings the keyboard`() {
        show {
            OmbField("Nome", name, { name = it })
            SecretField("Senha", key)
        }
        for ((label, other) in listOf("Nome" to "Senha", "Senha" to "Nome")) {
            val box = field(label).boundsInRoot
            // On its name, at its edge and under what is typed. The eye of the password stands at the other end.
            for (at in listOf(box.topLeft + Offset(20f, 12f), box.centerLeft + Offset(6f, 0f), box.bottomCenter - Offset(0f, 12f))) {
                field(other).config[SemanticsActions.RequestFocus].action!!.invoke()
                settle(100)
                assertTrue("'$other' has the keyboard", focused(other))
                finger(field(label), 0f, at)
                assertTrue("a finger at ${at - box.topLeft} of the box of '$label', $box", focused(label))
            }
        }
    }

    @Test
    fun `a field is as high as the one beside it that opens a calendar`() {
        for (fontScale in listOf(1f, 2f)) {
            if (fontScale > 1f) dropScreen()
            show(fontScale) {
                OmbField("Nome", "Café", {})
                PickerField("Dia", "Hoje", R.drawable.ic_calendar_today, {}, Modifier.fillMaxWidth())
            }
            val picker = parts().single { SemanticsActions.OnClick in it.config && SemanticsActions.SetText !in it.config }.boundsInRoot
            val field: Rect = field("Nome").boundsInRoot
            assertEquals("at $fontScale", picker.height, field.height, 1f)
            assertEquals("at $fontScale", picker.width, field.width, 1f)
        }
    }

    /** Only what is typed now has an eye: whoever holds the phone could read a key that was saved in the field. */
    @Test
    fun `a password shows only while its eye is open, and a key that was saved never does`() {
        var saved by mutableStateOf(false)
        show { SecretField("Senha", key, showable = !saved) }
        type("Senha", "segredo")
        fun drawn(): String {
            val laid = mutableListOf<TextLayoutResult>()
            field("Senha").config[SemanticsActions.GetTextLayoutResult].action!!.invoke(laid)
            return laid.single().layoutInput.text.text
        }
        assertEquals("•".repeat(7), drawn())
        tap("Mostrar: Senha")
        assertEquals("segredo", drawn())
        saved = true
        settle(100)
        assertEquals("•".repeat(7), drawn())
        assertEquals(emptyList<String>(), heard().filter { "Mostrar" in it || "Ocultar" in it })
        saved = false
        settle(100)
        tap("Ocultar: Senha")
        assertEquals("•".repeat(7), drawn())
    }

    @Test
    fun `a number takes its digits alone, and the mark of its decimals where it has them`() {
        var steps by mutableStateOf("")
        var weight by mutableStateOf("")
        show {
            NumberField("Passos", steps, { steps = it }, max = 5)
            NumberField("Peso", weight, { weight = it }, max = 5, decimal = true)
        }
        for (typed in listOf("8.000 passos", "80001234")) {
            type("Passos", typed)
            assertEquals("80001".take(if ("passos" in typed) 4 else 5), steps)
        }
        type("Peso", "82,5 kg")
        assertEquals("82,5", weight)
        assertEquals("82,5", typed("Peso"))
    }

    /** A PIN of digits is dots all the same, so nobody would see that a letter or a digit too many went in. */
    @Test
    fun `what a secret can't have never gets into it`() {
        show { SecretField("PIN", key, change = NumbersOnly(4)) }
        type("PIN", "12 a345")
        assertEquals("1234", key.text.toString())
        type("PIN", "")
        assertEquals("", key.text.toString())
    }

    /** The line under a field was read after it, by itself: whoever typed heard nothing of what was wrong with it. */
    @Test
    fun `a field tells by itself what is wrong with it`() {
        show { OmbField("Endereço", name, { name = it }, error = error) }
        assertEquals(null, field("Endereço").config.getOrNull(SemanticsProperties.Error))
        error = "Um endereço não tem espaços."
        settle(100)
        assertEquals("Um endereço não tem espaços.", field("Endereço").config.getOrNull(SemanticsProperties.Error))
        assertSees("Um endereço não tem espaços.")
        assertEquals(1, heard().count { "não tem espaços" in it })
    }
}
