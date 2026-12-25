package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import club.touchtech.openmemeband.data.BandPreferences
import club.touchtech.openmemeband.data.DelayClock
import club.touchtech.openmemeband.data.Fields
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import java.io.File
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The band's settings that aren't about its sensors, in front of one that answers as firmware 3.2.7 does, and of one of another model. */
class BandPreferencesTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }

    private fun openConnected(model: String = SimulatedBand.BAND_10) {
        open()
        band.connect(model = model)
        settle(1_500)
    }

    /** A switch of the app, where the band keeps it, and the same switch turned on the wrist. */
    private class Option(val page: Route, val name: String, val onBand: () -> Boolean, val turn: (Boolean) -> Unit)

    private fun pair(on: Boolean, other: Boolean) = Fields().bool(1, on).bool(2, other).encode()

    private fun has(raw: ByteArray, field: Int) = Message(raw).int(field) == 1

    private val options by lazy {
        val profile = Route.SettingsSub(SettingsPage.PROFILE)
        listOf(
            Option(profile, "Vibrar ao atingir uma meta", { has(band.goalAlert.value, 1) }) { band.goalAlert.value = pair(it, false) },
            Option(profile, "Progresso de 7 dias", { has(band.vitality.value, 1) }) { band.vitality.value = pair(it, has(band.vitality.value, 2)) },
            Option(profile, "Progresso do dia", { has(band.vitality.value, 2) }) { band.vitality.value = pair(has(band.vitality.value, 1), it) },
            Option(Route.Alerts, "Acender a tela da pulseira", { band.lightsUp }) { band.lightsUp = it },
            Option(Route.Alerts, "Só com o celular bloqueado", { band.onlyLocked == 1 }) { band.onlyLocked = if (it) 1 else 2 },
            Option(Route.Alerts, "Só com a pulseira no corpo", { band.onlyWorn == 1 }) { band.onlyWorn = if (it) 1 else 2 },
        )
    }

    private val lock by lazy {
        Option(Route.DisplayLock, "Bloquear ao tirar do pulso", { Message(band.lock.value).int(1) == 2 }) { band.lock.value = lockWithPin(it) }
    }

    /** What a band of another model tells of its lock: the PIN too. */
    private fun lockWithPin(on: Boolean) = Fields().int(1, if (on) 2 else 1).text(2, BandPreferences.PIN).int(3, 0).encode()

    /** The switches there are for a band of this [model]. For a Band 10 there is none for the lock, which there is its PIN ([BandPinInUseTest]). */
    private fun switches(model: String) = if (model == SimulatedBand.BAND_10) options else options + lock

    private fun List<Option>.states() = associate { it.name to it.onBand() }

    /** The switch called [name], and not the row around it, which has the same name. */
    private fun switch(name: String) = find(name, ::inFront) { it.config.getOrNull(SemanticsProperties.ToggleableState) != null }

    private fun shows(name: String, on: Boolean) = switch(name).config[SemanticsProperties.ToggleableState] == if (on) ToggleableState.On else ToggleableState.Off

    private fun press(name: String) = able(name) { switch(name) }.config[SemanticsActions.OnClick].action?.invoke()

    @Test
    fun `each switch shows what the band has, and changes only that there`() = showAndChange(SimulatedBand.BAND_10)

    @Test
    fun `each switch shows what another band has, and changes only that there`() = showAndChange(SimulatedBand.ANOTHER)

    private fun showAndChange(model: String) {
        openConnected(model)
        val options = switches(model)
        for ((page, group) in options.groupBy { it.page }) {
            go(page)
            for (option in group) {
                val before = options.states()
                val was = before.getValue(option.name)
                assertTrue("${option.name} doesn't show the band's $was", await { shows(option.name, was) })
                press(option.name)
                val taken = await { option.onBand() != was }
                assertTrue("${option.name} didn't reach the band: ${band.commands.takeLast(6)}", taken)
                settle(1_000)
                assertTrue("${option.name} went back on the screen", shows(option.name, !was))
                assertEquals("something else was changed with ${option.name}", before + (option.name to !was), options.states())
            }
            back()
        }
    }

    @Test
    fun `each switch follows what is chosen on the wrist`() = follow(SimulatedBand.BAND_10)

    @Test
    fun `each switch follows what is chosen on another band`() = follow(SimulatedBand.ANOTHER)

    private fun follow(model: String) {
        openConnected(model)
        for ((page, group) in switches(model).groupBy { it.page }) {
            go(page)
            for (option in group) {
                val was = option.onBand()
                assertTrue("${option.name} doesn't show the band's $was", await { shows(option.name, was) })
                option.turn(!was)
            }
            // Those of a page are asked for again every few seconds, or as the app is seen again.
            leave()
            comeBack()
            for (option in group) assertTrue("${option.name} is still as it was", await { shows(option.name, option.onBand()) })
            back()
        }
    }

    @Test
    fun `a switch that another band refuses goes back, and it is told`() {
        openConnected(model = SimulatedBand.ANOTHER)
        val options = switches(SimulatedBand.ANOTHER).filter { it.page !is Route.SettingsSub }
        band.refuses += setOf("2/21", "7/7", "2/15")
        for ((page, group) in options.groupBy { it.page }) {
            go(page)
            for (option in group) {
                val before = options.states()
                val was = before.getValue(option.name)
                assertTrue("${option.name} doesn't show the band's $was", await { shows(option.name, was) })
                press(option.name)
                val told = await { texts().any { option.name in it && "recusou" in it } }
                assertTrue("nobody says that ${option.name} was refused: ${texts()}", told)
                assertTrue("${option.name} looks changed", await { shows(option.name, was) })
                assertEquals(before, options.states())
            }
            back()
        }
    }

    @Test
    fun `the goal chosen for the band's screen is there, and is told to be`() {
        openConnected()
        go(Route.SettingsSub(SettingsPage.PROFILE))
        assertSees("Meta na tela da pulseira")
        tap("Tempo em pé")
        val taken = await { Message(band.goalsShown.value).all(1).map { Message(it).int(1) } == listOf(1, 2, 4) }
        assertTrue("the band shows ${Message(band.goalsShown.value).all(1).map { Message(it).int(1) }}", taken)
        assertSees("Confirmado pela pulseira")
    }

    /** Another band tells it with its lock. */
    @Test
    fun `the PIN of another band is nowhere in the app`() {
        open()
        band.lock.value = lockWithPin(false)
        band.connect(model = SimulatedBand.ANOTHER)
        settle(1_500)
        go(lock.page)
        assertTrue(await { shows(lock.name, false) })
        press(lock.name)
        assertTrue("not locked", await { lock.onBand() })
        val asked = band.commands.count { it == "2/9" }
        assertTrue("the app didn't ask what it kept", await { band.commands.count { it == "2/9" } > asked })
        assertNull("the PIN went back to the band", Message(band.lock.value).text(2))
        leave()
        settle(500)
        val pin = BandPreferences.PIN
        val asHex = pin.toByteArray().toHexString()
        fun has(text: String) = pin in text || text.contains(asHex, ignoreCase = true)
        assertFalse("on the screen", texts().any(::has))
        assertFalse("in the log", LogBook.tail.value.any { has(it.toString()) })
        val files = File(app.applicationInfo.dataDir).walk().filter { it.isFile }.filter { has(it.readBytes().toString(Charsets.ISO_8859_1)) }.map { it.name }.toList()
        assertEquals("in a file", emptyList<String>(), files)
    }

    /** The tick goes by a command of its own, that the band takes without a word. */
    @Test
    fun `a task ticked on the phone is done on the band, and open again when unticked`() {
        openConnected()
        go(Route.Tasks)
        fun status() = Message(band.tasks.single().second).int(8)
        tap("Concluir")
        assertTrue("${band.commands.takeLast(6)}", await { status() == 2 })
        settle(3_000)
        assertTrue("${texts()}", nodes().any { it.config.getOrNull(SemanticsProperties.StateDescription) == "Concluída" })
        tap("Concluir")
        assertTrue("${band.commands.takeLast(6)}", await { status() == 1 })
        settle(3_000)
        assertTrue("${texts()}", nodes().any { it.config.getOrNull(SemanticsProperties.StateDescription) == "Pendente" })
        assertFalse("the whole task was sent again", "17/17" in band.commands)
    }

    @Test
    fun `a band found on the wrist isn't looked for any more`() {
        openConnected()
        go(Tab.BAND)
        tap("Encontrar pulseira")
        assertTrue("it doesn't vibrate", await { band.sought })
        assertSees("Parar de vibrar")
        val since = DelayClock.now()
        band.found()
        assertGone("Parar de vibrar")
        assertSees("Encontrar pulseira")
        val took = Duration.ofNanos(DelayClock.now() - since)
        assertTrue("only when the app gives up by itself: $took", took < Duration.ofSeconds(20))
    }
}
