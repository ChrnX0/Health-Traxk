package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.core.graphics.Insets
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
import club.touchtech.openmemeband.features.PinEdit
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

    /** What the card says of a band without a PIN, in full. Right under it stands how the last change went. */
    private val none get() = app.getString(R.string.pin_none).replace('\u00a0', ' ')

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

    private fun canType(field: String) = inFront().any { field in words(it) && SemanticsActions.SetText in it.config }

    /** What the window that is open says, and not the page behind it. */
    private fun assertInFront(text: String) = assertTrue("no '$text' in front: ${inFront().map(::words)}", await { inFront().any { text in words(it) } })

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
        type(AGAIN, "7319 04a8")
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
        assertInFront("A pulseira recusou")
        assertInFront("Nada mudou nela")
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
        assertInFront("Enviado, esperando a pulseira")
        assertFalse(canPress("Criar PIN"))
        assertEquals("another PIN could be typed over the one that was sent", listOf(false, false), listOf(FIRST, AGAIN).map(::canType))
        assertFalse("told that the band is away", sees("Pulseira desconectada"))
        assertDone(HAS)
        assertEquals(1, messages())
    }

    @Test
    fun `while one is on its way the card says so too, and lets no other go`() {
        band.answerMs = 4_000
        openPage()
        give("Criar PIN", "731904")
        shut()
        assertUnder(none, "Enviado, esperando a pulseira")
        assertFalse(canPress("Criar PIN"))
        assertDone(HAS)
        assertTrue(canPress("Trocar PIN"))
    }

    /** The message at the foot of the app is for whoever can't see the window nor the card. */
    @Test
    fun `how it ended is told once, by the window or by the card`() {
        band.refuses += "2/21"
        openPage()
        tap("Criar PIN")
        // With the keyboard up the window has no room under it for the card.
        cover(Insets.of(0, 24, 0, 24), keyboard = 3_200)
        assertTrue(await { nodes().none { none in words(it) && it.boundsInRoot.height > 0 } })
        fill("731904")
        tap("Criar PIN")
        assertInFront("A pulseira recusou")
        settle(1_000)
        assertFalse("in the window, and in a message", sees(MESSAGE))
        band.answerMs = 4_000
        tap("Criar PIN")
        cover(Insets.of(0, 24, 0, 24))
        shut()
        assertUnder(none, "Enviado, esperando a pulseira")
        assertUnder(none, "A pulseira recusou")
        settle(1_000)
        assertFalse("on the card, and in a message", sees(MESSAGE))
    }

    @Test
    fun `a window opened later doesn't tell how the one before ended`() {
        band.refuses += "2/21"
        openPage()
        tap("Criar PIN")
        assertInFront("O app não guarda este PIN")
        fill("731904")
        tap("Criar PIN")
        assertInFront("A pulseira recusou")
        shut()
        tap("Criar PIN")
        assertInFront("O app não guarda este PIN")
        assertFalse("${inFront().map(::words)}", inFront().any { "A pulseira recusou" in words(it) })
    }

    /** Of one that was made, the next reading tells. Of one changed for another nobody but the wrist can. */
    @Test
    fun `without an answer to a change nobody knows which PIN it has, and that is said`() {
        openPage("112233")
        band.deafTo += "2/21"
        give("Trocar PIN", "904731")
        assertInFront(UNKNOWN)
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
        assertInFront("sem resposta")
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
        assertInFront("A pulseira continua sem PIN")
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
        assertInFront("Pulseira desconectada")
        assertFalse(canPress("Criar PIN"))
        // Whether it has one by now is still to be heard: the message would be another.
        band.deafTo += "2/9"
        near()
        assertInFront("Consultando a pulseira")
        assertFalse(canPress("Criar PIN"))
        band.deafTo -= "2/9"
        tap("Criar PIN")
        assertDone(HAS)
        assertEquals("731904", band.pin)
    }

    @Test
    fun `of a band that is away the card doesn't say whether it has one`() {
        openPage("112233")
        away()
        assertGone(HAS)
        assertEquals(emptyList<String>(), listOf(NONE, LOCKED, "Criar PIN", "Trocar PIN", "Remover PIN").filter(::sees))
        near()
        assertSees(HAS)
    }

    /** It was locked as the link was lost. It may have started again since, and nobody typed the PIN. */
    @Test
    fun `a band that comes back open has proven nothing`() {
        openPage()
        give("Criar PIN", "731904")
        assertDone(HAS)
        band.wear(false)
        assertSees(LOCKED)
        away()
        band.lock.value = BandPreferences.withPin("731904")
        near()
        assertSees(HAS)
        settle(1_000)
        assertEquals(listOf("em teste", TRY), listOf("em teste", TRY).filter(::sees))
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
        give("Criar PIN", "731904")
        assertDone(HAS)
        assertSees(TRY)
        band.lock.value = BandPreferences.LOCK
        assertSees(NONE)
        assertEquals("that PIN is gone", emptyList<String>(), listOf("Confirmado pela pulseira", TRY).filter(::sees))
        assertSees("Lido da pulseira")
    }

    @Test
    fun `the question closes once there is nothing to take away, and with its yes`() {
        fun asks() = inFront().any { "Remover o PIN?" in words(it) }
        openPage("112233")
        tap("Remover PIN")
        assertTrue(asks())
        band.lock.value = BandPreferences.LOCK
        assertTrue("it was taken away on the wrist", await { !asks() })
        assertEquals(0, messages())
        band.lock.value = BandPreferences.withPin("112233")
        assertSees(HAS)
        band.deafTo += "2/21"
        tap("Remover PIN")
        tap("Remover")
        assertFalse("a second one could go out", asks())
        assertSees("sem resposta")
        assertSees(HAS)
    }

    /** The band is asked every time what it has. How the last change went is told for a day. */
    @Test
    fun `made two days ago, it is no news any more`() {
        val then = System.currentTimeMillis() - Duration.ofDays(2).toMillis()
        val made = """{"id":$then,"key":"${BandPins.KEY}","after":"${PinEdit.CREATE}","at":$then,"outcome":"${SettingOutcome.CONFIRMED}","ended":$then}"""
        val kept = """{"values":{},"deliveries":{},"proven":[],"changes":[$made]}"""
        app.getSharedPreferences(SettingMemory.PREFS, 0).edit().putString(SimulatedBand.ADDRESS, kept).commit()
        openPage("731904")
        assertEquals("nothing was made", then, change()?.at)
        assertSees("Lido da pulseira")
        assertFalse(sees("Confirmado pela pulseira"))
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
        val diagnostic = runBlocking { app.bandManager.featureReport() }
        assertFalse("in the diagnostic", diagnostic.any(::has))
        assertTrue("$diagnostic", diagnostic.any { "Band PIN: one; changes 2, refused 0" in it })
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
        assertRow(NAME, "Lido da pulseira")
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
        val key = BandSupport.setting(SettingKind.OFF_WRIST_LOCK)
        memory.clearChanges()
        memory.sent(key, OFF, ON)
        band.lock.value = BandPreferences.withPin()
        assertTrue("${memory.records.value.lastChange(key)}", await { memory.records.value.lastChange(key)?.outcome == SettingOutcome.CONFIRMED })
        go(Route.ControlHistory)
        assertSees("Bloquear ao tirar do pulso")
        assertSees("Desfazer")
        go(Tab.BAND)
        tap("Tela e aparência")
        assertTrue("no switch", await { nodes().any { SemanticsProperties.ToggleableState in it.config && NAME in words(it) } })
        assertEquals("the lock has another row", 1, texts().count { it.startsWith("$NAME ") })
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

        /** What the app says at its foot of a PIN that was turned down, to whoever isn't looking at the page. */
        const val MESSAGE = "PIN da pulseira: a pulseira recusou"

        /** The switch of before, as the history has it. */
        const val OFF = "08011800"
        const val ON = "08021800"
    }
}
