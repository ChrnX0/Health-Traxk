package club.touchtech.openmemeband.ui

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.location.LocationManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import club.touchtech.openmemeband.data.BluetoothSearch
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.omron.Mishap
import club.touchtech.openmemeband.omron.OmronInReach
import club.touchtech.openmemeband.omron.OmronTrouble
import club.touchtech.openmemeband.omron.PretendOmron
import club.touchtech.openmemeband.omron.ShadowPhoneListening
import club.touchtech.openmemeband.omron.proofAlone
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.ui.nav.Route
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The switch on the page of a device that has it read by itself: what it says, what it asks Android for, and what stands in the way. */
class OmronAlonePageTest : RealOmron() {
    private fun switch(): SemanticsNode = find(ALONE) { SemanticsProperties.ToggleableState in it.config }

    private fun isOn() = switch().config[SemanticsProperties.ToggleableState] == ToggleableState.On

    private fun sealed() = SEAL in words(switch())

    /** What stands under its name, without the seal beside that. */
    private fun says() = words(switch()).removePrefix(ALONE).trim().removePrefix(SEAL).trim()

    private fun assertSays(how: String) = assertComes(how, ::says)

    /** Where the letters of [text] begin. */
    private fun left(text: String): Float = parts().first { SemanticsActions.GetTextLayoutResult in it.config && words(it) == text }.boundsInRoot.left

    private fun hour(ms: Long): String = DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

    /** The device is left alone for a while, and the row says until when. */
    private fun assertRests(device: PretendOmron) {
        assertTrue("it isn't left alone", await { watch(device).again != null })
        assertSays("Volta a esperar às ${hour(watch(device).again!!)}")
    }

    /** What the person says to Android's own question about Bluetooth. */
    private fun bluetooth(answer: Int) {
        val asked = shadowOf(activity).nextStartedActivityForResult
        assertEquals(BluetoothAdapter.ACTION_REQUEST_ENABLE, asked?.intent?.action)
        shadowOf(activity).receiveResult(asked.intent, answer, null)
        settle(600)
    }

    // --- on and off ---

    @Test
    fun `it is off until the person turns it on, and what it costs stands there before`() {
        paired(scale)
        page(scale)
        assertSays(OFF)
        assertFalse(isOn())
        assertTrue("nobody has seen a real one do it", sealed())
        assertSees("Deixe o celular por perto quando medir.")
        assertSees("cada leitura usa um pouco das pilhas do aparelho")
        assertFalse("there is nothing to allow for what is off", sees("para o celular ouvir o aparelho"))
        assertEquals("the phone listens for what nobody asked for", emptyList<ShadowPhoneListening.Search>(), searches())
        assertNull(asked())
    }

    @Test
    fun `once it is on, what is measured comes by itself, and the row says when it waits again`() {
        paired(scale)
        paired(monitor)
        page(scale)
        flip(0)
        assertSays(WAITS)
        assertTrue(isOn())
        assertListens(scale)
        assertNull("it asks for what it has", asked())
        scale.weigh(0, today("07:10"), 81.4)
        press(scale)
        assertSees("81,4 kg")
        assertRests(scale)
        rings(scale)
        assertSays(WAITS)
        back()
        go(Route.Omron(monitor.model))
        assertSays(OFF)
        assertFalse("each device has a switch of its own", isOn())
    }

    @Test
    fun `switched off, it is listened for no more, and the other one is as before`() {
        alone(scale, monitor)
        page(scale)
        assertSays(WAITS)
        flip(0)
        assertSays(OFF)
        assertFalse(isOn())
        assertListens(monitor)
        scale.weigh(0, today("07:10"), 81.4)
        press(scale)
        settle(1_200)
        assertEquals(emptyList<Double>(), kilos())
    }

    @Test
    fun `before anybody says who they are there is nothing to read by itself`() {
        paired(scale, person = null)
        page(scale)
        assertSees("Falta dizer quem é você")
        assertFalse(sees(ALONE))
        assertFalse(sees("Deixe o celular por perto quando medir."))
    }

    /** Until then a search with the app closed needs to know where the phone is at all times, and that is too much to ask for. */
    @Config(sdk = [30])
    @Test
    fun `before Android 12 it isn't offered`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(true)
        paired(scale)
        page(scale)
        tap("Como funciona")
        assertSees("O app só lê: não muda nada no aparelho.")
        assertSees("Ler agora")
        for (text in listOf(ALONE, "Deixe o celular por perto quando medir.", "Depois de ler sozinho", UNSEEN)) assertFalse(text, sees(text))
    }

    // --- what the phone needs for it ---

    @Test
    fun `with Bluetooth off Android asks for it first, and after a no the row says what is missing`() {
        paired(scale)
        page(scale)
        OmronInReach.radio(false)
        forgetWhatWasOpened()
        flip(0)
        assertFalse("it is on while Android still asks", isOn())
        bluetooth(Activity.RESULT_CANCELED)
        assertSays("Parado: o Bluetooth está desligado")
        assertTrue(isOn())
        assertSees(TURN_ON)
        tap("Ativar")
        OmronInReach.radio(true)
        bluetooth(Activity.RESULT_OK)
        assertSays(WAITS)
        assertGone(TURN_ON)
        assertListens(scale)
    }

    @Test
    fun `without the permission it is asked for first, and after a no the row has a way to it`() {
        notices(false)
        paired(scale)
        page(scale)
        notAllowed()
        flip(0)
        assertEquals(BluetoothSearch.permissions, asked())
        answer(false)
        assertSays("Parado: o app não pode usar o Bluetooth")
        assertTrue(isOn())
        assertNull("another question right after a no", shadowOf(activity).nextStartedActivity)
        assertSees(ALLOW)
        assertFalse("one thing at a time", sees(TELL))
        tap("Permitir")
        assertEquals(BluetoothSearch.permissions, asked())
        answer(true)
        assertSays(WAITS)
        assertListens(scale)
        assertGone(ALLOW)
        assertSees(TELL)
    }

    @Test
    fun `what was allowed in Android's settings counts as soon as the person comes back`() {
        paired(scale)
        page(scale)
        notAllowed()
        reader(scale).readAlone(true)
        assertSays("Parado: o app não pode usar o Bluetooth")
        leave()
        shadowOf(app).grantPermissions(*BluetoothSearch.permissions.toTypedArray())
        comeBack()
        assertSays(WAITS)
        assertListens(scale)
        assertGone(ALLOW)
    }

    /** It is only by a notification that somebody with the app closed gets to know that it stopped. */
    @Test
    fun `where the app may not show notifications it asks once, and after a no it goes on without them`() {
        notices(false)
        paired(scale)
        page(scale)
        assertFalse("nothing is told of what is off", sees(TELL))
        forgetWhatWasOpened()
        flip(0)
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), asked())
        answer(false)
        assertSays(WAITS)
        assertListens(scale)
        assertUnder(TELL, "Permitir")
        leave()
        notices(true)
        comeBack()
        assertGone(TELL)
        assertSays(WAITS)
    }

    // --- what stands in the way ---

    @Test
    fun `one that another app took stands still until it is paired again, and then goes on`() {
        alone(scale)
        scale.key = ByteArray(16) { 7 }
        press(scale)
        assertTrue(await { reader(scale).state.value.trouble == OmronTrouble.ANOTHER_KEY })
        page(scale)
        assertSays(PAIR_AGAIN)
        assertTrue(isOn())
        tap("Parear de novo")
        assertOnSheet("Parear a balança")
        tap("Procurar")
        hold(scale)
        assertClosed()
        assertSays(WAITS)
        assertListens(scale)
    }

    @Test
    fun `one that Android has to ask about waits for a reading by hand, and then goes on`() {
        alone(monitor)
        inReach(monitor).bond = BluetoothDevice.BOND_NONE
        press(monitor)
        assertTrue(await { reader(monitor).state.value.trouble == OmronTrouble.ASKS })
        page(monitor)
        assertSays("Parado até você tocar em “Ler agora”")
        assertTrue(isOn())
        assertSees("O Android precisa perguntar a você")
        monitor.press(0, today("07:15"), 121, 78, 62)
        tap("Ler agora")
        press(monitor)
        assertSees("121/78")
        assertSays(WAITS)
        assertListens(monitor)
    }

    @Test
    fun `a key that doesn't open is tried again before anybody is asked to pair`() {
        paired(scale)
        page(scale)
        SoftwareKeyStore.broken = true
        reader(scale).readAlone(true)
        assertSays("Parado por enquanto. O app tenta de novo sozinho.")
        assertFalse(sees(NOT_KEPT))
        // After 1, 2, 4, 8 and 16 minutes: half an hour in all.
        repeat(5) { rings(scale) }
        assertSays(PAIR_AGAIN)
        assertSees(NOT_KEPT)
        SoftwareKeyStore.broken = false
        leave()
        comeBack()
        assertSays(WAITS)
        assertGone(NOT_KEPT)
    }

    @Test
    fun `a call that came to nothing is told with its hour, until the device is read`() {
        alone(scale)
        page(scale)
        assertFalse(sees(MISSED))
        scale.mishap = { Mishap.GONE }
        press(scale)
        assertTrue("nothing was missed", await { reader(scale).state.value.missedAt != null })
        assertUnder(MISSED, "Hoje, ${hour(reader(scale).state.value.missedAt!! * 1_000)}. O que o aparelho mediu continua nele")
        assertSays(WAITS)
        assertEquals("its words don't stand under those of the switch", left(ALONE), left(MISSED))
        scale.mishap = { null }
        scale.weigh(0, today("07:10"), 81.4)
        press(scale)
        assertSees("81,4 kg")
        assertGone(MISSED)
    }

    /** The minute of a search by hand is up, and nobody pressed the button. The next weighing comes all the same. */
    @Test
    fun `a reading by hand that found nothing doesn't end the waiting`() {
        alone(scale)
        page(scale)
        tap("Ler agora")
        assertSays("Lendo agora")
        pass(Duration.ofSeconds(62))
        assertSees("O aparelho não respondeu")
        assertSays(WAITS)
        assertListens(scale)
    }

    @Test
    fun `a visit that began by itself shows, and is stopped like any other`() {
        alone(scale)
        page(scale)
        inReach(scale).swallows = { it == "ask" }
        press(scale)
        assertSays("Lendo agora")
        tap("Cancelar")
        assertRests(scale)
        assertNull(reader(scale).state.value.trouble)
        assertTrue(isOn())
    }

    // --- what no real device has shown ---

    @Test
    fun `the seal goes with the first measurement that comes by itself`() {
        scale.weigh(0, today("07:05"), 81.9)
        paired(scale)
        page(scale)
        flip(0)
        assertSays(WAITS)
        assertTrue("what was read by hand proves nothing of this", sealed())
        press(scale)
        assertRests(scale)
        assertTrue("somebody may just have pressed the button", sealed())
        rings(scale)
        scale.weigh(0, today("07:10"), 81.4)
        press(scale)
        assertSees("81,4 kg")
        assertTrue("it is still being tested", await { !sealed() })
    }

    @Test
    fun `how it works says when the device is left alone, and what no real one has shown yet`() {
        paired(scale)
        page(scale)
        tap("Como funciona")
        assertSees("Depois de ler sozinho, o app deixa o aparelho quieto por um minuto")
        assertSees(UNSEEN)
        app.features.settingMemory.provedApart(OmronModel.SCALE.proofAlone)
        assertGone(UNSEEN)
        assertSees("Depois de ler sozinho, o app deixa o aparelho quieto por um minuto")
    }

    private companion object {
        const val ALONE = "Ler sozinho depois de medir"
        const val SEAL = "em teste"
        const val OFF = "As medidas novas entram sem você abrir o app"
        const val WAITS = "Esperando a próxima medida"
        const val PAIR_AGAIN = "Parado até você parear de novo"
        const val TURN_ON = "Ative o Bluetooth para o celular ouvir o aparelho."
        const val ALLOW = "Permita os dispositivos próximos para o celular ouvir o aparelho."
        const val TELL = "Permita notificações para o app avisar se parar de ler sozinho."
        const val MISSED = "A última tentativa não deu certo"
        const val NOT_KEPT = "O celular não conseguiu guardar a chave do aparelho"
        const val UNSEEN = "Nenhum aparelho de verdade confirmou ainda que chama o celular depois de medir"
    }
}
