package club.touchtech.openmemeband.ui

import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.health.WellbeingStore
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.ui.band.CodeField
import club.touchtech.openmemeband.ui.lists.FilledField
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** What is typed in a field: all of it in sight, over as many lines as it takes, and with no line breaks for whoever reads it after. */
class TypedTextsTest : WholeTexts() {
    private var kept = ""

    private val fields: List<@Composable (String, (String) -> Unit) -> Unit> = listOf(
        { value, onValue -> FilledField(LABEL, value, onValue) },
        { value, onValue -> CodeField(LABEL, value, onValue) },
    )

    /** [field] alone in the window; [kept] is what its owner has of it. */
    private fun alone(start: String, field: @Composable (String, (String) -> Unit) -> Unit) {
        kept = start
        activity.setContent {
            OpenMemeBandTheme(reduceMotion = true) {
                // Or the next one would start with what was typed in this one.
                key(field) {
                    var value by remember { mutableStateOf(start) }
                    Box(Modifier.padding(24.dp)) {
                        field(value) {
                            value = it
                            kept = it
                        }
                    }
                }
            }
        }
        settle(300)
    }

    private fun field(): SemanticsNode = find(LABEL) { it.config.getOrNull(SemanticsActions.SetText) != null }

    /** The field with the cursor in it, in a window that has the keyboard: the view that hears its keys. */
    private fun focused(): View {
        val view = field().root as View
        // Robolectric gives its windows no focus, and without it a field asks for no keyboard.
        ReflectionHelpers.callInstanceMethod<Unit>(view.viewTreeObserver, "dispatchOnWindowFocusChange", ClassParameter.from(Boolean::class.javaPrimitiveType, true))
        settle(100)
        field().config[SemanticsActions.RequestFocus].action?.invoke()
        settle(300)
        return view
    }

    @Test
    fun `a long note is whole in its field`() = atEverySize {
        fields.flatMap {
            alone(NOTE, it)
            assertSees(NOTE)
            still()
        }
    }

    @Test
    fun `a pasted text goes on in one line`() {
        show()
        for (field in fields) {
            alone("", field)
            type(LABEL, "Dor de cabeça\r\nDepois do almoço\nCom muita luz")
            assertEquals("Dor de cabeça Depois do almoço Com muita luz", kept)
        }
    }

    /** Only a real keyboard has it: the one on screen shows its key to finish. */
    @Test
    fun `the Enter key adds nothing`() {
        show()
        for (field in fields) {
            alone("Dor de cabeça", field)
            val view = focused()
            for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) view.dispatchKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_ENTER))
            settle(300)
            assertEquals("Dor de cabeça", kept)
        }
    }

    @Test
    fun `the keyboard on screen shows its key to finish`() {
        show()
        for (field in fields) {
            alone("Dor de cabeça", field)
            val asked = EditorInfo()
            focused().onCreateInputConnection(asked)
            assertEquals(EditorInfo.IME_ACTION_DONE, asked.imeOptions and (EditorInfo.IME_MASK_ACTION or EditorInfo.IME_FLAG_NO_ENTER_ACTION))
        }
    }

    @Test
    fun `the note of a symptom is whole where it is edited`() {
        WellbeingStore.save(app, Wellbeing.Symptom("s1", "Dor de cabeça", at(9), 4, 95, NOTE))
        atEach(sizes) { size ->
            go(Route.Symptoms)
            tap("Dor de cabeça Hoje")
            assertSees("Apagar do diário")
            assertWhole("the symptom at $size")
        }
    }

    /** Each part of a night that can be told in one's own words. */
    @Test
    fun `the tag and the note of a night are whole where they are typed`() {
        aDay()
        atEach(sizes) { size ->
            go(Route.Sleep())
            tap("Adicionar detalhes")
            tap("Adicionar etiqueta no diário")
            type("Nome da etiqueta", "Barulho da rua e calor no quarto e mais")
            assertSees("Barulho da rua e calor no quarto")
            assertWhole("the tag at $size")
            tap("Agora não")
            tap("Diário matinal")
            type("Nota curta", "$NOTE. $NOTE")
            assertWhole("the note at $size")
        }
    }

    @Test
    fun `an answer to a call is whole where it is edited`() = atEach(sizes) { size ->
        go(Route.QuickReplies)
        type("Já te ligo", NOTE)
        assertWhole("the answers at $size")
    }

    /** To refuse all of it would look as if pasting did nothing. */
    @Test
    fun `of a text longer than a field takes, the first part is kept`() {
        aDay()
        show()
        go(Route.Sleep())
        tap("Perguntar sobre esta noite")
        assertKeeps("Pergunta", 2000)
        back()
        go(Route.Sleep())
        tap("Adicionar detalhes")
        tap("Diário matinal")
        assertKeeps("Nota curta", 280)
        back()
        tap("Todas")
        tap("Relatório de saúde em PDF")
        assertKeeps("Contexto", 500)
    }

    private fun assertKeeps(label: String, letters: Int) {
        type(label, "a".repeat(letters + 1))
        assertEquals(label, letters, inField(label).length)
        // It takes two characters, and half of one is a box with a question mark.
        type(label, "a".repeat(letters - 1) + "\uD83C\uDF89")
        assertEquals("half an emoji in $label", "a".repeat(letters - 1), inField(label))
    }

    private fun inField(label: String): String =
        find(label) { it.config.getOrNull(SemanticsActions.SetText) != null }.config[SemanticsProperties.EditableText].text

    /** A name that ends in the middle of a word looks cut. */
    @Test
    fun `what is suggested as the name of a code ends with a whole word`() {
        show()
        go(Route.QrCodes)
        tap("Adicionar código")
        type("Endereço da web", "restaurante-do-porto.example.com/cardapio")
        assertEquals("restaurante-do-porto", inField("Nome na pulseira"))
        tap("Wi-Fi")
        type("Nome da rede", "Visitantes do restaurante Porto")
        assertEquals("Visitantes do", inField("Nome na pulseira"))
        tap("Texto")
        type("Texto", "Reunião de condomínio na quinta-feira às 19h no salão de festas do bloco B")
        assertEquals("Reunião de condomínio na", inField("Nome na pulseira"))
        tap("Salvar")
        assertSees("Reunião de condomínio na")
        assertSees("Reunião de condomínio na quinta-feira às 19h no salão de…")
    }

    /** With no spaces it may go on in the next line anywhere, as long as all of it is in sight. */
    @Test
    fun `an address and the name of a model are in sight where they are typed`() {
        aDay()
        atEach(sizes) { size ->
            go(Route.QrCodes)
            tap("Adicionar código")
            type("Endereço da web", "restaurante-do-porto.example.com/cardapio/almoco-executivo?mesa=12&dia=quinta")
            assertInSight("the address at $size")
            back()
            go(Route.Sleep())
            tap("Perguntar sobre esta noite")
            type("Modelo do", "modelos/assistente-de-saude-e-de-sono-2026-12-24-experimental")
            assertInSight("the model at $size")
        }
    }

    @Test
    fun `the words of a rule are whole as they are typed and after`() {
        app.features.update { it.copy(notificationsOn = true, allowedApps = setOf(CHAT)) }
        atEach(sizes) { size ->
            go(Route.AppRules(CHAT))
            type("Adicione palavras", "o portão da garagem ficou aberto de novo hoje à noite")
            assertWhole("a word at $size")
            type("Adicione palavras", "o portão da garagem ficou aberto de novo hoje à noite,")
            assertSees("Remover")
            assertWhole("the words at $size")
        }
    }

    /** A hyphen of ours at the end of a line would look typed. */
    @Test
    fun `no field adds a hyphen to what is typed`() {
        show()
        for (field in fields) {
            alone("Otorrinolaringologista ".repeat(4), field)
            val laid = mutableListOf<TextLayoutResult>()
            field().config[SemanticsActions.GetTextLayoutResult].action?.invoke(laid)
            assertEquals(Hyphens.None, laid.single().layoutInput.style.hyphens)
        }
    }

    private fun assertInSight(where: String) {
        assertEquals("cut on $where", emptyList<String>(), cutTexts())
        // Compose's field ends where its text does, so the tip of a bar that leans out of a full line is lost.
        assertEquals("covered on $where", emptyList<String>(), unreadTexts().filterNot { it.endsWith("/'") })
    }

    private companion object {
        const val CHAT = "com.example.chat"
        const val LABEL = "Nota"
        const val NOTE = "Depois do almoço, com muita luz na sala. Passou com água, silêncio e uns quarenta minutos deitado no quarto escuro"
    }
}
