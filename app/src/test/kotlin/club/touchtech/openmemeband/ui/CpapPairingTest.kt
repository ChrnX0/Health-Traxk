package club.touchtech.openmemeband.ui

import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.airsense.AirSenseInReach
import club.touchtech.openmemeband.airsense.Mishap
import club.touchtech.openmemeband.airsense.PretendAirSense
import club.touchtech.openmemeband.data.DelayClock
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.cpapSummaries
import club.touchtech.openmemeband.omron.OmronInReach
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock

/** Pairing an AirSense 11 from the page of the CPAP, by the numbers that it shows on its screen. */
class CpapPairingTest : RealCpap() {
    /** With the machine beside the bed from the beginning, and nobody has spoken to it. */
    private fun page() {
        assertEquals(emptyList<String>(), bed.machine.asked)
        open(height = 7_000)
        go(Route.Cpap)
    }

    /** With the machine calling, up to where it shows its code. */
    private fun untilTheCode() {
        page()
        tap("Parear com este celular")
        tap("Procurar")
        assertCodeAsked()
    }

    private fun assertPaired() {
        assertClosed()
        assertGone("Parear com este celular")
        assertTrue("${bed.reader.state.value}", bed.reader.state.value.paired)
    }

    /** The app searches no longer, and long before the minute that a search lasts if nobody ends it. */
    private fun assertNoSearch(why: String) {
        val from = DelayClock.now()
        assertTrue(why, await { OmronInReach.searches().isEmpty() } && DelayClock.now() - from < Duration.ofSeconds(20).toNanos())
    }

    private fun onSheet(text: String) = inFront().any { text in words(it) }

    private fun keptOn() = inFront().any { (it.root as View).keepScreenOn }

    // --- before anything is on ---

    @Test
    fun `both ways to the nights are offered with what each one costs, and neither begins by itself`() {
        bed.slept(ago = 1)
        page()
        assertSees("Parear com este celular")
        assertSees("O app myAir deixa de se conectar ao CPAP")
        assertSees("Entrar no myAir")
        assertSees("O caminho não é oficial")
        assertSees("em teste")
        settle(2_000)
        assertEquals("it looked for a machine that nobody spoke of", emptyList<String>(), bed.machine.asked)
        assertTrue(OmronInReach.searches().isEmpty())
        assertFalse(sees("Esquecer o aparelho") || sees("Ler agora"))
    }

    // --- from the button to the nights ---

    @Test
    fun `the numbers on the machine's screen bring its nights`() {
        bed.slept(ago = 1)
        bed.slept(ago = 2, "22:30" to 400)
        page()
        tap("Parear com este celular")
        assertOnSheet("Parear o CPAP")
        assertOnSheet("Aplicativo myAir")
        assertEquals("nobody asked for the search yet", emptyList<String>(), bed.machine.asked)
        tap("Procurar")
        assertCodeAsked()
        assertEquals(listOf("pair"), bed.machine.asked)
        send()
        assertPaired()
        // The newest is on top too.
        val came = await { nightNames().size == 3 }
        assertTrue("${nightNames()}", came)
        assertEquals(listOf("Tempo de uso 7h 30m", "Eventos por hora 0,9"), under(nightNames().first(), 2))
        assertSees("AirSense 11 AutoSet")
        assertTrue("${app.features.health.store.cpapSummaries()}", await { app.features.health.store.cpapSummaries().map { it.evening } == listOf(evening(1), evening(2)) })
    }

    /** Whoever has the machine in front of them has less than a minute, and one tap less to do. */
    @Test
    fun `the field for the code has the keyboard from the beginning, and takes four numbers and nothing else`() {
        untilTheCode()
        assertTrue("the field waits for a tap", await { field("Código").getOrNull(SemanticsProperties.Focused) == true })
        assertTrue("it can be sent empty", SemanticsProperties.Disabled in button("Parear"))
        type("Código", "4 0-7")
        assertEquals("407", held("Código"))
        assertTrue("it can be sent before it is whole", SemanticsProperties.Disabled in button("Parear"))
        field("Código")[SemanticsActions.OnImeAction].action?.invoke()
        settle(500)
        assertEquals("the keyboard sent it before it was whole", listOf("pair"), bed.machine.asked)
        type("Código", "40719")
        assertEquals("4071", held("Código"))
        assertFalse(SemanticsProperties.Disabled in button("Parear"))
    }

    @Test
    fun `the keyboard sends the code too`() {
        bed.slept(ago = 1)
        untilTheCode()
        type("Código", bed.machine.shows!!)
        field("Código")[SemanticsActions.OnImeAction].action?.invoke()
        assertPaired()
        assertSees("7h 30m")
    }

    // --- the code ---

    @Test
    fun `a code that the machine turns down gives way to the next one`() {
        bed.slept(ago = 1)
        untilTheCode()
        send("1234")
        assertOnSheet("O CPAP não aceitou o código")
        assertFalse("there is nothing to type yet", inFront().any { it.config.getOrNull(SemanticsActions.SetText) != null })
        assertFalse(bed.reader.state.value.paired)
        tap("Pedir outro código")
        assertCodeAsked()
        assertEquals("", held("Código"))
        // With a zero in front, which is part of it.
        assertEquals("0382", bed.machine.shows)
        send()
        assertPaired()
        assertSees("7h 30m")
    }

    @Test
    fun `the seconds that are left are counted, and a code that ran out can't be typed any more`() {
        bed.slept(ago = 1)
        untilTheCode()
        val first = left()
        val since = SystemClock.elapsedRealtime()
        assertTrue("$first", first in 40..45)
        // The machine goes on counting while the phone sleeps, and nothing of the app runs.
        ShadowSystemClock.advanceBy(Duration.ofSeconds(15))
        pass(Duration.ofSeconds(3))
        val gone = (SystemClock.elapsedRealtime() - since).toInt() / 1_000
        assertTrue("${left()} s, $gone after $first", gone > 15 && first!! - left()!! in gone..gone + 1)
        type("Código", "40")
        pass(Duration.ofSeconds(45))
        assertOnSheet("O código venceu")
        assertFalse("it can still be typed", inFront().any { it.config.getOrNull(SemanticsActions.SetText) != null })
        assertTrue("the screen stays on for whoever left", await { !keptOn() })
        tap("Pedir outro código")
        assertCodeAsked()
        assertEquals("what was typed of the one before is still there", "", held("Código"))
        assertTrue("${left()}", left() in 40..45)
        send()
        assertPaired()
    }

    /** From the code on the machine opens to this phone and to no other, so there is nothing to give up any more. */
    @Test
    fun `whoever leaves with the code already sent finds the machine paired on the page`() {
        bed.slept(ago = 1)
        untilTheCode()
        bed.machine.takes = 3_000
        send()
        assertOnSheet("Pareando…")
        assertFalse("what was sent can still be changed", inFront().any { it.config.getOrNull(SemanticsActions.SetText) != null })
        tap("Cancelar")
        bed.machine.takes = 40
        assertPaired()
        assertSees("7h 30m")
    }

    @Test
    fun `whoever didn't see the code asks for another one at once`() {
        untilTheCode()
        type("Código", "40")
        bed.machine.takes = 3_000
        tap("Pedir outro código")
        assertOnSheet("Pedindo outro código…")
        assertEquals("what was typed stays until the next one comes", "", held("Código"))
        bed.machine.takes = 40
        assertTrue("the machine still shows ${bed.machine.shows}", await { bed.machine.shows == "0382" })
        assertCodeAsked()
        assertEquals("what was typed of the one before is still there", "", held("Código"))
        send()
        assertPaired()
    }

    @Test
    fun `a link that falls in the middle is told, and the way on is the same`() {
        untilTheCode()
        bed.machine.mishap = { word -> Mishap.GONE.takeIf { word == "prove" } }
        send()
        assertOnSheet("A ligação caiu no meio")
        bed.machine.mishap = { null }
        tap("Tentar de novo")
        assertCodeAsked()
        send()
        assertPaired()
    }

    // --- which one ---

    @Test
    fun `with two machines near, the person says which one is theirs`() {
        bed.slept(ago = 1)
        val other = PretendAirSense(bed.reach.scope, "23221112233", "C0:DE:52:11:22:33")
        AirSenseInReach(other, bed.reach.scope).appear().callOut()
        page()
        tap("Parear com este celular")
        tap("Procurar")
        assertOnSheet("Qual destes é o seu CPAP?")
        assertOnSheet("ResMed 112233")
        assertEquals("one was asked before anybody said that it is theirs", emptyList<String>(), bed.machine.asked + other.asked)
        tap("ResMed 535441")
        assertCodeAsked()
        assertEquals(emptyList<String>(), other.asked)
        send()
        assertPaired()
        assertSees("7h 30m")
    }

    // --- what stands in the way ---

    @Test
    fun `whatever stands in the way is told on the sheet, and the same sheet tries again`() {
        bed.slept(ago = 1)
        page()
        tap("Parear com este celular")
        val ways = listOf<Triple<String, String, (Boolean) -> Unit>>(
            Triple("O CPAP não respondeu", "Procurar") { bed.reach.away = it },
            Triple("Este não é um AirSense 11", "Tentar de novo") { bed.reach.shows = { _ -> if (it) emptyList() else bed.reach.services() } },
            Triple("O app não entendeu o CPAP", "Tentar de novo") { on -> bed.machine.mishap = { word -> Mishap.SILENCE.takeIf { on && word == "pair" } } },
            Triple("O celular não conseguiu guardar a chave do CPAP", "Tentar de novo") { SoftwareKeyStore.broken = it },
        )
        for ((says, button, happens) in ways) {
            happens(true)
            tap(button)
            // The first one waits the whole minute that a machine has to call.
            if (happens === ways[0].third) pass(Duration.ofSeconds(62))
            assertOnSheet(says)
            assertFalse("'$says' is told while it still searches", onSheet("Procurando o CPAP"))
            assertFalse("paired with '$says'", bed.reader.state.value.paired)
            happens(false)
        }
        tap("Tentar de novo")
        assertCodeAsked()
        send()
        assertPaired()
    }

    /** The machine calls nobody while the app of ResMed has it. That app may be in no window and still have it. */
    @Test
    fun `a machine that the myAir app of this phone has is told with the way to stop that app`() {
        bed.heldByMyAir()
        page()
        tap("Parear com este celular")
        tap("Procurar")
        pass(Duration.ofSeconds(62))
        assertOnSheet("Outro app deste celular está com o CPAP")
        forgetWhatWasOpened()
        tap("Abrir os ajustes do myAir")
        val opened = shadowOf(activity).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, opened?.action)
        assertEquals("package:com.resmed.myair", opened?.dataString)
    }

    /** Android may not say that the app here has it, and it may be the one of another phone. */
    @Test
    fun `a machine that isn't found may be with the myAir app, and the way to stop it is there`() {
        bed.withMyAir()
        bed.reach.away = true
        page()
        tap("Parear com este celular")
        tap("Procurar")
        pass(Duration.ofSeconds(62))
        assertOnSheet("O CPAP não respondeu")
        assertOnSheet("O app myAir aberto em qualquer celular também o prende.")
        assertOnSheet("Abrir os ajustes do myAir")
    }

    @Test
    fun `with Bluetooth off Android asks to turn it on, and the search goes on after the yes`() {
        shadowOf(AirSenseInReach.adapter).setEnabled(true)
        bed.slept(ago = 1)
        page()
        shadowOf(AirSenseInReach.adapter).setEnabled(false)
        forgetWhatWasOpened()
        tap("Parear com este celular")
        tap("Procurar")
        val asked = shadowOf(activity).nextStartedActivityForResult
        assertEquals(BluetoothAdapter.ACTION_REQUEST_ENABLE, asked?.intent?.action)
        shadowOf(activity).receiveResult(asked.intent, Activity.RESULT_CANCELED, null)
        assertOnSheet("Bluetooth desligado")
        tap("Tentar de novo")
        val again = shadowOf(activity).nextStartedActivityForResult
        shadowOf(AirSenseInReach.adapter).setEnabled(true)
        shadowOf(activity).receiveResult(again.intent, Activity.RESULT_OK, null)
        assertCodeAsked()
    }

    // --- giving up ---

    @Test
    fun `closing the sheet in the middle gives up, and nothing is paired behind the person's back`() {
        bed.reach.away = true
        page()
        tap("Parear com este celular")
        tap("Procurar")
        assertOnSheet("Procurando o CPAP")
        tap("Alça do painel")
        assertClosed()
        assertNoSearch("the phone still searches")
        bed.reach.away = false
        settle(2_000)
        assertEquals("the machine was asked with the sheet closed", emptyList<String>(), bed.machine.asked)
        assertSees("Parear com este celular")
    }

    @Test
    fun `whoever leaves at the code leaves the machine too`() {
        untilTheCode()
        assertTrue(bed.reach.links.any { it.on })
        type("Código", "40")
        tap("Cancelar")
        assertOnSheet("Parear o CPAP")
        assertTrue("the phone keeps the machine from everybody else", await { bed.reach.links.none { it.on } })
        val button = await { inFront().any { words(it) == "Procurar" && SemanticsProperties.Disabled !in it.config } }
        assertTrue("it can't be tried again: ${inFront().map(::words)}", button)
        assertFalse(bed.reader.state.value.paired)
        tap("Procurar")
        assertCodeAsked()
        assertEquals("what is left of the last code is no part of this one", "", held("Código"))
        send()
        assertPaired()
    }

    @Test
    fun `the search can be left without leaving the sheet`() {
        bed.reach.away = true
        page()
        tap("Parear com este celular")
        tap("Procurar")
        assertOnSheet("Procurando o CPAP")
        tap("Cancelar")
        assertOnSheet("Parear o CPAP")
        assertNoSearch("the phone still searches")
        assertFalse(onSheet("Procurando o CPAP"))
    }

    @Test
    fun `leaving the page ends the search too`() {
        bed.reach.away = true
        page()
        tap("Parear com este celular")
        tap("Procurar")
        assertOnSheet("Procurando o CPAP")
        assertFalse(OmronInReach.searches().isEmpty())
        // As a tap on a notification does it, with the sheet still open.
        ViewModelProvider(activity)[Navigator::class.java].back()
        assertNoSearch("the phone searches for a page that is gone")
    }

    @Test
    fun `what went wrong last time isn't told when the sheet opens again`() {
        bed.reach.shows = { emptyList() }
        page()
        tap("Parear com este celular")
        tap("Procurar")
        assertOnSheet("Este não é um AirSense 11")
        tap("Alça do painel")
        assertClosed()
        tap("Parear com este celular")
        assertOnSheet("Parear o CPAP")
        assertFalse("it says what went wrong before", onSheet("Este não é um AirSense 11"))
        assertTrue("the button is the one of a second try", inFront().any { words(it) == "Procurar" })
    }

    // --- the phone and who holds it ---

    @Test
    fun `turning the phone in the middle loses nothing, and the code is written down nowhere`() {
        bed.slept(ago = 1)
        page()
        tap("Parear com este celular")
        rotate()
        assertOnSheet("Parear o CPAP")
        tap("Procurar")
        assertCodeAsked()
        type("Código", "407")
        // As a word of its own: the ids and addresses that Android keeps beside it are random, and now and then have "407" inside.
        assertFalse("the code is in what Android keeps of the screen", Regex("(?<![0-9A-Za-z])407(?![0-9A-Za-z])").containsMatchIn(savedState()))
        rotate()
        assertCodeAsked()
        assertEquals("407", held("Código"))
        assertEquals("another code was asked for", listOf("pair"), bed.machine.asked)
        type("Código", "4071")
        tap("Parear")
        assertPaired()
        assertSees("7h 30m")
    }

    @Test
    fun `the screen stays on while the machine is being paired, and only then`() {
        bed.reach.away = true
        page()
        tap("Parear com este celular")
        assertFalse(keptOn())
        tap("Procurar")
        assertTrue("the screen goes off, and with it the search", await { keptOn() })
        tap("Cancelar")
        assertTrue("it stays on for nothing", await { !keptOn() })
    }

    /** The seconds aren't: one that is told each second never lets a screen reader finish. */
    @Test
    fun `a screen reader hears each thing that is asked for, and what went wrong`() {
        withScreenReader()
        page()
        tap("Parear com este celular")
        tap("Procurar")
        assertCodeAsked()
        send("1234")
        assertOnSheet("O CPAP não aceitou o código")
        assertEquals(listOf("CPAP ResMed", "Parear o CPAP", "Digite o código", "O CPAP não aceitou o código"), spoken())
        tap("Pedir outro código")
        assertCodeAsked()
        val told = inFront().filter { it.config.getOrNull(SemanticsProperties.LiveRegion) != null }
        assertFalse("the seconds are told one by one", told.any { n -> all(n).any { "s para digitar" in words(it) } })
    }
}
