package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.Answers
import club.touchtech.openmemeband.data.BandPreferences
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandPins
import club.touchtech.openmemeband.features.BandSupport
import club.touchtech.openmemeband.features.SettingMemory
import club.touchtech.openmemeband.features.SettingOutcome
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import java.io.File
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The PIN of the band made, changed and taken away on the phone, in front of one that does with it what firmware 3.2.7 does. */
class BandPinInUseTest : RealUse() {
    private val memory get() = app.features.settingMemory
    private fun change() = memory.records.value.lastChange(BandPins.KEY)
    private fun messages() = band.commands.count { it == "2/21" }

    /** The page of a band that has this [pin], or none. */
    private fun openPage(pin: String? = null) {
        if (pin != null) band.lock.value = BandPreferences.withPin(pin)
        useAtRest()
        go(Route.DisplayLock)
        assertSees(if (pin == null) NONE else HAS)
    }

    private fun fill(pin: String, again: String = pin) {
        type(FIRST, pin)
        type(AGAIN, again)
    }

    /** Makes a PIN or changes it, as [button] says, in the window that this opens. */
    private fun give(button: String, pin: String) {
        tap(button)
        fill(pin)
        tap(button)
    }

    private fun asks() = inFront().any { FIRST in words(it) }

    private fun assertDone(says: String) {
        assertTrue("the window is still open: ${inFront().map(::words)}", await { !asks() })
        assertTrue("not confirmed: ${change()}", await { change()?.outcome == SettingOutcome.CONFIRMED })
        assertSees(says)
        assertSees("Confirmado pela pulseira")
    }

    private fun button(name: String): SemanticsNode = find(name, ::inFront) { it.config.getOrNull(SemanticsActions.OnClick) != null }

    private fun canPress(name: String) = SemanticsProperties.Disabled !in button(name).config

    /** Closes the window that is open. */
    private fun shut() {
        tap(app.getString(R.string.sheet_handle))
        assertTrue("the window is still open: ${inFront().map(::words)}", await { !asks() })
    }

    /** The band goes out of reach, and comes back with [near]. */
    private fun away() {
        band.carryAway()
        assertTrue("the phone never noticed", await { !app.bandManager.connection.isReady })
    }

    private fun near() {
        band.turnOn()
        connected()
    }

    @Test
    fun `made on the phone, it locks the band off the wrist, and opens it`() {
        openPage()
        assertSees("em teste")
        assertFalse(sees(TRY))
        give("Criar PIN", "731904")
        assertDone(HAS)
        assertEquals("731904", band.pin)
        assertEquals("what isn't proven looks proven", listOf("em teste", TRY), listOf("em teste", TRY).filter(::sees))
        band.wear(false)
        assertSees(LOCKED)
        band.wear(true)
        settle(5_000)
        assertTrue("back on the wrist it opened by itself", sees(LOCKED))
        assertTrue(band.type("731904"))
        assertSees(HAS)
        assertGone("em teste")
        assertGone(TRY)
    }

    @Test
    fun `changed, only the new one opens it`() {
        openPage("112233")
        assertFalse("there is one already", sees("Criar PIN"))
        give("Trocar PIN", "904731")
        assertDone(HAS)
        band.wear(false)
        assertFalse(band.type("112233"))
        assertTrue(band.type("904731"))
    }

    @Test
    fun `taken away only after a yes, and then the band doesn't lock any more`() {
        openPage("112233")
        tap("Remover PIN")
        assertSees("Remover o PIN? A pulseira deixa de ficar bloqueada quando sai do pulso.")
        tap("Cancelar")
        assertEquals(0, messages())
        tap("Remover PIN")
        tap("Remover")
        assertTrue("not confirmed: ${change()}", await { change()?.outcome == SettingOutcome.CONFIRMED })
        assertNull(band.pin)
        assertSees(NONE)
        assertSees("Confirmado pela pulseira")
        assertFalse("nothing is left to try", sees(TRY))
        assertFalse(sees("Remover PIN"))
        assertSees("Criar PIN")
    }

    /** For whoever forgot it. It is said first, for the band may be in somebody else's hands. */
    @Test
    fun `taken away from a band that is locked, it opens it`() {
        openPage("112233")
        band.wear(false)
        assertSees(LOCKED)
        tap("Remover PIN")
        assertSees("Remover o PIN? A pulseira abre agora e deixa de ficar bloqueada quando sai do pulso.")
        tap("Remover")
        assertSees(NONE)
        assertNull(band.pin)
    }

    @Test
    fun `a PIN has the six digits that the band's keypad takes, and is typed twice`() {
        openPage()
        tap("Criar PIN")
        assertFalse("with nothing typed", canPress("Criar PIN"))
        fill("73190")
        assertFalse("with five digits", canPress("Criar PIN"))
        assertFalse("nobody has finished typing", sees(DIFFER))
        type(FIRST, "7319 04a8")
        assertEquals("a letter, a space or a seventh digit went in", 6, typed(FIRST).length)
        assertFalse("with the second unfinished", canPress("Criar PIN"))
        assertFalse(sees(DIFFER))
        type(AGAIN, "731905")
        assertSees(DIFFER)
        assertFalse("with two that differ", canPress("Criar PIN"))
        type(AGAIN, "731904")
        assertGone(DIFFER)
        tap("Criar PIN")
        assertDone(HAS)
        assertEquals("731904", band.pin)
    }

    @Test
    fun `a no is told where the PIN was typed, and it can be sent again`() {
        band.refuses += "2/21"
        openPage()
        give("Criar PIN", "731904")
        assertTrue("${inFront().map(::words)}", await { inFront().any { "A pulseira recusou" in words(it) && "Nada mudou nela" in words(it) } })
        assertEquals("what was typed is gone", 6, typed(FIRST).length)
        assertNull(band.pin)
        band.refuses -= "2/21"
        tap("Criar PIN")
        assertDone(HAS)
        assertEquals("731904", band.pin)
    }

    @Test
    fun `while the band says nothing it is only said to be sent, and no second one goes out`() {
        band.answerMs = 3_000
        openPage()
        tap("Criar PIN")
        fill("731904")
        val button = button("Criar PIN").config[SemanticsActions.OnClick]
        repeat(2) { button.action?.invoke() }
        settle(500)
        assertTrue("${inFront().map(::words)}", await { inFront().any { "Enviado, esperando a pulseira" in words(it) } })
        assertFalse(canPress("Criar PIN"))
        assertFalse("told that the band is away", sees("Pulseira desconectada"))
        assertDone(HAS)
        assertEquals(1, messages())
    }

    /** Of one that was made, the next reading tells. Of one changed for another nobody but the wrist can. */
    @Test
    fun `without an answer to a change nobody knows which PIN it has, and that is said`() {
        openPage("112233")
        band.deafTo += "2/21"
        give("Trocar PIN", "904731")
        assertTrue("${inFront().map(::words)}", await { inFront().any { UNKNOWN in words(it) } })
        shut()
        assertSees(UNKNOWN)
        band.deafTo -= "2/21"
        give("Trocar PIN", "904731")
        assertDone(HAS)
        assertGone(UNKNOWN)
        assertEquals("904731", band.pin)
    }

    /** The page reads the band every few seconds, and each time it would have been as if nothing had been sent. */
    @Test
    fun `without an answer to a new one that is said as long as the band has none`() {
        openPage()
        band.deafTo += "2/21"
        give("Criar PIN", "731904")
        assertTrue("${inFront().map(::words)}", await { inFront().any { "sem resposta" in words(it) } })
        shut()
        settle(10_000)
        assertSees("sem resposta")
        assertSees(NONE)
        band.deafTo -= "2/21"
        give("Criar PIN", "731904")
        assertDone(HAS)
        assertGone("sem resposta")
    }

    @Test
    fun `a yes that nothing came of isn't taken for done`() {
        openPage()
        band.writes = Answers.YES_BUT_KEEPS
        give("Criar PIN", "731904")
        assertTrue("${inFront().map(::words)}", await { inFront().any { "A pulseira continua sem PIN" in words(it) } })
        band.writes = Answers.YES
        tap("Criar PIN")
        assertDone(HAS)
        band.writes = Answers.YES_BUT_KEEPS
        tap("Remover PIN")
        tap("Remover")
        assertSees("A pulseira continua com o PIN")
    }

    @Test
    fun `with the band out of reach the window waits for it, with what was typed`() {
        openPage()
        tap("Criar PIN")
        fill("731904")
        away()
        assertTrue("${inFront().map(::words)}", await { inFront().any { "Pulseira desconectada" in words(it) } })
        assertFalse(canPress("Criar PIN"))
        near()
        tap("Criar PIN")
        assertDone(HAS)
        assertEquals("731904", band.pin)
    }

    @Test
    fun `turning the phone keeps what was typed, and an app closed by Android asks for it again`() {
        openPage()
        tap("Criar PIN")
        fill("731904")
        rotate()
        assertTrue("the window is gone", await { asks() })
        assertEquals(6 to 6, typed(FIRST).length to typed(AGAIN).length)
        assertFalse("written out with the page", "731904" in savedState())
        openAgainFrom(activity.intent)
        assertTrue("the window is gone", await { asks() })
        assertEquals("it was kept somewhere", "" to "", typed(FIRST) to typed(AGAIN))
    }

    @Test
    fun `closed and opened again the window has nothing of the PIN typed before`() {
        openPage()
        tap("Criar PIN")
        fill("731904")
        shut()
        tap("Criar PIN")
        assertEquals("" to "", typed(FIRST) to typed(AGAIN))
        assertEquals(0, messages())
    }

    /** The window was closed and the page left before the answer came. */
    @Test
    fun `a no that comes with the page gone is told wherever one is`() {
        band.refuses += "2/21"
        openPage()
        band.answerMs = 4_000
        give("Criar PIN", "731904")
        shut()
        go(Tab.TODAY)
        assertSees("PIN da pulseira: a pulseira recusou e manteve o valor anterior.")
    }

    @Test
    fun `made or taken away on the wrist, the page shows it by itself`() {
        openPage()
        band.lock.value = BandPreferences.withPin("112233")
        assertSees(HAS)
        assertFalse("nobody here knows that PIN", sees(TRY))
        band.lock.value = BandPreferences.LOCK
        assertSees(NONE)
    }

    @Test
    fun `the PIN is nowhere once it was sent`() {
        val pin = BandPreferences.PIN
        openPage()
        give("Criar PIN", pin)
        assertDone(HAS)
        band.wear(false)
        band.wear(true)
        assertSees(LOCKED)
        band.type(pin)
        assertSees(HAS)
        give("Trocar PIN", pin)
        assertDone(HAS)
        go(Route.ControlHistory)
        settle(1_000)
        fun has(text: String) = pin in text || text.contains(pin.toByteArray().toHexString(), ignoreCase = true)
        assertFalse("on the screen", (nodes() + parts()).any { has(it.config.toString()) })
        assertFalse("in what is kept of the screen", has(savedState()))
        assertFalse("in the log", LogBook.tail.value.any { has(it.toString()) })
        assertFalse("in the diagnostic", runBlocking { app.bandManager.featureReport() }.any(::has))
        // The preferences are written a moment later, and all at once.
        app.getSharedPreferences(SettingMemory.PREFS, 0).edit().commit()
        val files = File(app.applicationInfo.dataDir).walk().filter { it.isFile }.map { it.name to it.readBytes().toString(Charsets.ISO_8859_1) }.toList()
        assertTrue("the history isn't among them", files.any { BandPins.KEY in it.second })
        assertEquals("in a file", emptyList<String>(), files.filter { has(it.second) }.map { it.first })
    }

    @Test
    fun `the history has what was done, and no way back`() {
        openPage()
        memory.clearChanges()
        give("Criar PIN", "731904")
        assertDone(HAS)
        // Changes made one right after the other become one.
        pass(Duration.ofSeconds(10))
        give("Trocar PIN", "904731")
        assertDone(HAS)
        pass(Duration.ofSeconds(10))
        tap("Remover PIN")
        tap("Remover")
        assertSees(NONE)
        go(Route.ControlHistory)
        assertEquals("${texts()}", listOf("Removido", "Trocado", "Criado"), texts().mapNotNull { text -> listOf("Removido", "Trocado", "Criado").firstOrNull { it in text } }.distinct())
        assertSees("PIN da pulseira")
        assertFalse("a PIN that nobody has can't come back", sees("Desfazer"))
    }

    /** The app of before had a switch, whose "off" threw the PIN away. Put back, its "off" would do that again. */
    @Test
    fun `what the switch of before did can't be undone`() {
        openPage("112233")
        val key = BandSupport.setting(SettingKind.OFF_WRIST_LOCK)
        for ((before, after) in listOf(OFF to ON, ON to OFF)) {
            memory.clearChanges()
            memory.sent(key, before, after)
            memory.read(key, after)
            band.lock.value = if (after == ON) BandPreferences.withPin("112233") else BandPreferences.LOCK
            go(Route.DisplayLock)
            assertSees(if (after == ON) HAS else NONE)
            go(Route.ControlHistory)
            assertSees("Bloquear ao tirar do pulso")
            assertFalse("$before to $after", sees("Desfazer"))
        }
        assertEquals(0, messages())
        away()
        settle(1_000)
        assertFalse("with the band back it couldn't be undone either", sees("para desfazer"))
    }

    @Test
    fun `Controle says whether it locks, has no switch for it, and leads to the page`() {
        band.lock.value = BandPreferences.withPin("112233")
        useAtRest()
        go(Tab.BAND)
        tap("Tela e aparência")
        assertRow(NAME, "Ativado")
        assertRow(NAME, "em teste")
        assertRow(NAME, "Na pulseira")
        assertFalse("a switch", nodes().any { SemanticsProperties.ToggleableState in it.config && NAME in words(it) })
        band.lock.value = BandPreferences.LOCK
        app.features.readAgain()
        assertRow(NAME, "Desativado")
        tap(NAME)
        assertEquals(listOf<Route>(Route.DisplayLock), ViewModelProvider(activity)[Navigator::class.java].stack.toList())
        give("Criar PIN", "731904")
        assertDone(HAS)
        go(Tab.BAND)
        assertRow(NAME, "Confirmado pela pulseira")
        band.wear(false)
        band.type("731904")
        for (typed in listOf("criar pin", "trocar senha", "esqueci o pin", "remover pin")) {
            type("Buscar qualquer ajuste", typed)
            settle(600)
            assertSees(NAME)
            tap("Limpar")
        }
    }

    @Test
    fun `how it works says what a forgotten PIN costs`() {
        openPage("112233")
        tap("Como funciona")
        assertSees("O app não guarda nem mostra")
        assertSees("ela não pede o antigo")
        assertSees("A partir do quinto erro")
    }

    /** What was read is the program of a Band 10. Another has a switch, and a PIN of its own to ask for. */
    @Test
    fun `a band of another model keeps its switch`() {
        band.model = SimulatedBand.ANOTHER
        band.lock.value = BandPreferences.LOCK
        useAtRest()
        go(Route.DisplayLock)
        assertSees("Defina o PIN na pulseira.")
        assertFalse(sees("Criar PIN"))
        go(Tab.BAND)
        tap("Tela e aparência")
        assertTrue("no switch", await { nodes().any { SemanticsProperties.ToggleableState in it.config && NAME in words(it) } })
    }

    private companion object {
        const val NAME = "Bloquear ao tirar do pulso"
        const val NONE = "Sem PIN, quem pegar a pulseira vê o que há nela."
        const val HAS = "A pulseira fica bloqueada quando sai do pulso e só abre com o PIN."
        const val LOCKED = "A pulseira está bloqueada agora e só abre com o PIN."
        const val TRY = "tire a pulseira, coloque de novo e digite o PIN nela"
        const val FIRST = "PIN de 6 números"
        const val AGAIN = "Repita o PIN"
        const val DIFFER = "Os dois PINs são diferentes"
        const val UNKNOWN = "Ela pode estar com o PIN de antes ou com o novo"

        /** The switch of before, as the history has it. */
        const val OFF = "08011800"
        const val ON = "08021800"
    }
}
