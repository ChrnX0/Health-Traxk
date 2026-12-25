package club.touchtech.openmemeband.ui

import android.app.Activity
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothStatusCodes
import android.companion.CompanionDeviceManager
import android.os.ParcelUuid
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.Settings
import android.view.InputEvent
import android.view.KeyEvent
import android.view.Window
import androidx.compose.ui.semantics.SemanticsProperties
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.BandPreferences
import club.touchtech.openmemeband.data.InputDevices
import club.touchtech.openmemeband.data.InputDevices.Companion.BUTTON
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowViewRootImpl
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/**
 * The Camera of a Band 10 is a Bluetooth remote: a touch on it presses the phone's volume key, and the camera app that is open takes the
 * photo. Nothing of it goes through the app's own connection. Android 17 turns the button away until the phone itself has asked for it
 * once: this page asks, says how to do it by hand where that can't be, and shows the touches that arrive.
 */
@Config(sdk = [37])
class CameraButtonInUseTest : RealUse() {
    private val devices by lazy { InputDevices(app) }
    private val companions by lazy { shadowOf(app.getSystemService(CompanionDeviceManager::class.java)) }
    private val known by lazy { shadowOf(app.getSystemService(BluetoothManager::class.java).adapter.getRemoteDevice(SimulatedBand.ADDRESS)) }

    /** What Android keeps of what the band offers. */
    private fun offers(vararg services: String) = known.setUuids(services.map(ParcelUuid::fromString).toTypedArray())

    /** The band is registered with Android as this app's, which is what lets the app ask for its button. */
    private fun registered() = companions.addAssociation(SimulatedBand.ADDRESS)

    /** Android has taken a button: it is one of the phone's input devices from now on, named after what it is on. */
    private fun taken(name: String = "Xiaomi Smart Band 10", id: Int = BUTTON) {
        devices.taken(name, id)
        settle(100)
    }

    private fun gone() {
        devices.gone()
        settle(100)
    }

    /** A touch on the button: a key goes down and up. Returns what of it was left to the phone, which then changes its volume. */
    private fun press(key: Int = KeyEvent.KEYCODE_VOLUME_DOWN, from: Int = BUTTON, heldFor: Int = 0): List<String> {
        val window = activity.window
        val root = ReflectionHelpers.callInstanceMethod<Any>(window.decorView, "getViewRootImpl")
        Shadow.extract<ShadowViewRootImpl>(root).callWindowFocusChanged(true)
        settle(100)
        val left = mutableListOf<String>()
        val real = window.callback
        window.callback = object : Window.Callback by real {
            override fun dispatchKeyEvent(event: KeyEvent) =
                real.dispatchKeyEvent(event).also { if (!it) left += if (event.action == KeyEvent.ACTION_DOWN) "down" else "up" }
        }
        // Held down, a key repeats its going down.
        val downs = (0..heldFor).map { KeyEvent(1L, 1L, KeyEvent.ACTION_DOWN, key, it, 0, from, 0) }
        for (event in downs + KeyEvent(1L, 2L, KeyEvent.ACTION_UP, key, 0, 0, from, 0)) {
            ReflectionHelpers.callInstanceMethod<Unit>(root, "dispatchInputEvent", ClassParameter.from(InputEvent::class.java, event))
            settle(60)
        }
        window.callback = real
        return left
    }

    private fun page() = go(Route.SettingsSub(SettingsPage.CAMERA_BUTTON))

    private fun opened() = generateSequence { shadowOf(app).nextStartedActivity }.map { it.action }.toList()

    private fun assertAsked(times: Int) = assertTrue("asked ${known.connectCount} times", await { known.connectCount == times })

    @After
    fun forget() = devices.forget()

    // ---------------------------------------------------------------- With the button taken

    @Test
    fun `a touch shows on the page, leaves the volume alone, and proves the button`() {
        use()
        taken()
        page()
        assertSees("Pronto para usar")
        assertSees("Nenhum toque até agora")
        assertSees("em teste")
        assertEquals("the phone's volume changed", emptyList<String>(), press())
        assertSees("1 toque recebido")
        // The band presses the two keys by turns.
        assertEquals("the phone's volume changed", emptyList<String>(), press(KeyEvent.KEYCODE_VOLUME_UP))
        assertSees("2 toques recebidos")
        assertGone("em teste")
        assertTrue(PROOF in app.features.settingMemory.records.value.proven)
        press(heldFor = 3)
        assertSees("3 toques recebidos")
    }

    @Test
    fun `the phone's own keys and another remote do what they always do`() {
        use()
        taken()
        taken("Bastão de selfie", OTHER)
        page()
        assertSees("Nenhum toque até agora")
        assertEquals(listOf("down", "up"), press(from = OTHER))
        assertEquals(listOf("down", "up"), press(from = PHONE))
        assertEquals("not a key of its Camera", listOf("down", "up"), press(KeyEvent.KEYCODE_F1))
        assertSees("Nenhum toque até agora")
        assertSees("em teste")
        assertFalse(PROOF in app.features.settingMemory.records.value.proven)
    }

    @Test
    fun `away from its page the button is left to the phone`() {
        band.appMenu.value = BandPreferences.withCamera()
        use()
        taken()
        page()
        assertSees("Pronto para usar")
        assertSees(WHERE)
        tap(WHERE)
        assertSees("Apps na pulseira")
        assertEquals("under another page", listOf("down", "up"), press())
        back()
        assertSees("Nenhum toque até agora")
        back()
        assertEquals(listOf("down", "up"), press())
        page()
        assertSees("Nenhum toque até agora")
    }

    @Test
    fun `the button of another band isn't this one's`() {
        known.setName("Xiaomi Smart Band 10 A1B2 ")
        use()
        taken("Xiaomi Smart Band 10 C3D4", OTHER)
        page()
        assertSees("O botão não está ligado ao celular")
        // The band's own name may end in a space, and Android may add to it what the button is.
        taken("Xiaomi Smart Band 10 A1B2")
        assertSees("Pronto para usar")
        gone()
        assertSees("O botão não está ligado ao celular")
        taken("Xiaomi Smart Band 10 A1B2 Consumer Control")
        assertSees("Pronto para usar")
        assertEquals(listOf("down", "up"), press(from = OTHER))
        assertSees("Nenhum toque até agora")
        // A band that Android has no name for isn't whatever else is there.
        known.setName(" ")
        gone()
        assertSees("O botão não está ligado ao celular")
    }

    @Test
    fun `the phone's camera opens from here, for the button to have something to press`() {
        use()
        taken()
        page()
        opened()
        tap("Abrir a câmera do celular")
        assertEquals(listOf(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA), opened())
    }

    @Test
    fun `the page follows what comes and goes while it is open`() {
        use()
        taken()
        page()
        assertSees("Pronto para usar")
        gone()
        assertSees("O botão não está ligado ao celular")
        assertFalse(sees("Nenhum toque até agora"))
        assertFalse(sees("Abrir a câmera do celular"))
        taken()
        assertSees("Pronto para usar")
        band.carryAway()
        assertTrue(await { app.bandManager.link.value !is LinkState.Connected })
        assertSees("A pulseira só mostra o botão com o app conectado")
        assertFalse(sees("Pronto para usar"))
        assertFalse(sees("Nenhum toque até agora"))
        band.turnOn()
        connected()
        assertSees("Pronto para usar")
    }

    @Test
    fun `without a band there is one to set up`() {
        open()
        page()
        assertSees("Configurar")
        assertFalse(sees("Ligar o botão"))
        assertFalse(sees("Dispositivo de entrada"))
    }

    // ---------------------------------------------------------------- Asking Android for it

    @Test
    fun `the phone asks for the button once, and the page says when it has it`() {
        offers(SERIAL, REMOTE)
        registered()
        use()
        page()
        assertSees("O botão não está ligado ao celular")
        assertFalse("nobody was asked for a touch yet", sees("Nenhum toque até agora"))
        assertFalse("the setting that other bands have for it", sees("Controle da câmera"))
        assertEquals("asked by itself", 0, known.connectCount)
        tap("Ligar o botão")
        assertAsked(1)
        assertSees("Pedindo ao Android…")
        assertFalse("to be pressed again", sees("Ligar o botão"))
        assertEquals("what the band offers was known", 0, known.fetchUuidsWithSdpCount)
        taken()
        assertSees("Pronto para usar")
        settle(16_000)
        assertSees("Pronto para usar")
        assertEquals(1, known.connectCount)
    }

    /** Whoever doesn't see the page would know neither that the wait is over nor that a touch arrived. */
    @Test
    fun `what changes by itself is said aloud`() {
        // Android tells of a change only at a stop of its own, so what changes has to be all of one.
        fun assertAloud(vararg said: String) {
            fun aloud() = nodes().filter { SemanticsProperties.LiveRegion in it.config }.map(::words)
            assertTrue("${aloud()}", await { aloud() == said.toList() })
        }
        offers(SERIAL, REMOTE)
        registered()
        use()
        page()
        tap("Ligar o botão")
        assertAloud("Pedindo ao Android… Deixe a pulseira por perto")
        taken()
        assertAloud("Pronto para usar O Android aceitou o botão da pulseira", "Nenhum toque até agora")
        press()
        assertAloud("Pronto para usar O Android aceitou o botão da pulseira", "1 toque recebido")
    }

    /** Android keeps what a band offered when it was paired, and connects only to what it knows of. */
    @Test
    fun `a button that Android doesn't know of is looked for first`() {
        offers(SERIAL)
        known.setFetchUuidsWithSdpResult(true)
        registered()
        use()
        page()
        tap("Ligar o botão")
        assertEquals(1, known.fetchUuidsWithSdpCount)
        settle(3_000)
        assertEquals("asked for what it doesn't know of", 0, known.connectCount)
        offers(SERIAL, REMOTE)
        assertAsked(1)
        assertEquals(1, known.fetchUuidsWithSdpCount)
    }

    @Test
    fun `the phone asks all the same when nobody says what the band offers`() {
        known.setFetchUuidsWithSdpResult(true)
        registered()
        use()
        page()
        tap("Ligar o botão")
        settle(8_000)
        assertEquals(0, known.connectCount)
        settle(3_000)
        assertAsked(1)
    }

    @Test
    fun `there is no wait for a search that Android didn't begin`() {
        offers(SERIAL)
        known.setFetchUuidsWithSdpResult(false)
        registered()
        use()
        page()
        val since = SystemClock.uptimeMillis()
        tap("Ligar o botão")
        assertAsked(1)
        assertTrue("it waited all the same", SystemClock.uptimeMillis() - since < 8_000)
    }

    @Test
    fun `a band not registered yet is registered first, if the user wants it`() {
        offers(SERIAL, REMOTE)
        use()
        page()
        tap("Ligar o botão")
        assertSees("Registrar a pulseira no Android")
        rotate()
        assertSees("Registrar a pulseira no Android")
        assertSees("Reconectar automaticamente")
        tap("Agora não")
        assertGone("Registrar a pulseira no Android")
        assertNull(companions.lastAssociationRequest)
        assertSees("O botão não está ligado ao celular")
        tap("Ligar o botão")
        tap("Permitir")
        assertTrue(await { companions.lastAssociationRequest != null })
        settle(1_000)
        assertEquals("asked before Android had it registered", 0, known.connectCount)
        registered()
        companions.lastAssociationCallback.onAssociationCreated(app.getSystemService(CompanionDeviceManager::class.java).myAssociations.first())
        assertAsked(1)
        assertSees("Pedindo ao Android…")
    }

    /** Android's window tells what was said there as it closes, and a yes was told before that too. */
    @Test
    fun `only a yes in Android's own window asks for the button, and once`() {
        offers(SERIAL, REMOTE)
        use()
        page()
        tap("Ligar o botão")
        tap("Permitir")
        assertTrue(await { companions.lastAssociationRequest != null })
        closeRegistration(activity, Activity.RESULT_CANCELED)
        settle(1_000)
        assertEquals("asked though the window was only closed", 0, known.connectCount)
        assertSees("O botão não está ligado ao celular")
        tap("Ligar o botão")
        tap("Permitir")
        registered()
        companions.lastAssociationCallback.onAssociationCreated(app.getSystemService(CompanionDeviceManager::class.java).myAssociations.first())
        closeRegistration(activity, Activity.RESULT_OK)
        assertAsked(1)
        settle(1_000)
        assertEquals("asked once for each time that Android told", 1, known.connectCount)
    }

    @Test
    fun `whoever says no in Android's own window is told, and nothing is asked`() {
        offers(SERIAL, REMOTE)
        use()
        page()
        tap("Ligar o botão")
        tap("Permitir")
        assertTrue(await { companions.lastAssociationRequest != null })
        companions.lastAssociationCallback.onFailure("user_rejected")
        assertSees("O Android não registrou a pulseira")
        assertEquals(0, known.connectCount)
        assertSees("O botão não está ligado ao celular")
    }

    @Test
    @Config(shadows = [TurnsAppsAway::class])
    fun `an Android that doesn't let apps ask leaves it to the user's hand`() {
        registered()
        use()
        page()
        assertFalse(sees("Dispositivo de entrada"))
        tap("Ligar o botão")
        assertSees("O Android não ligou o botão")
        assertSees("Ligue “Dispositivo de entrada”")
        assertSees("Não desfaça o pareamento")
        opened()
        tap("Abrir os ajustes de Bluetooth")
        assertEquals(listOf(Settings.ACTION_BLUETOOTH_SETTINGS), opened())
        taken()
        assertSees("Pronto para usar")
        assertGone("Dispositivo de entrada")
        // It came by hand, and went: that the app couldn't have it is past.
        gone()
        assertSees("O botão não está ligado ao celular")
        assertFalse(sees("O Android não ligou o botão"))
    }

    @Test
    @Config(shadows = [GetsNoAnswer::class])
    fun `a request that Android couldn't make is over at once`() {
        registered()
        use()
        page()
        val since = SystemClock.uptimeMillis()
        tap("Ligar o botão")
        assertSees("O Android não ligou o botão")
        assertTrue("it waited for the button all the same", SystemClock.uptimeMillis() - since < 8_000)
    }

    @Test
    fun `a button that doesn't come is asked for again`() {
        offers(SERIAL, REMOTE)
        registered()
        use()
        page()
        tap("Ligar o botão")
        settle(13_000)
        assertSees("Pedindo ao Android…")
        assertSees("O Android não ligou o botão")
        assertSees("Ligue “Dispositivo de entrada”")
        tap("Tentar de novo")
        assertAsked(2)
        assertSees("Pedindo ao Android…")
        assertFalse("the steps of the time before", sees("Dispositivo de entrada"))
        taken()
        assertSees("Pronto para usar")
    }

    /** Only since Android 17 may an app ask for it. What an older one does with a button nobody asked for wasn't read, so nothing is said about it. */
    @Test
    @Config(sdk = [35])
    fun `on an older Android the steps are there at once`() {
        offers(SERIAL)
        known.setFetchUuidsWithSdpResult(true)
        use()
        page()
        assertSees("O botão não está ligado ao celular")
        assertSees("Ligue “Dispositivo de entrada”")
        assertFalse(sees("Ligar o botão"))
        opened()
        tap("Abrir os ajustes de Bluetooth")
        assertEquals(listOf(Settings.ACTION_BLUETOOTH_SETTINGS), opened())
        assertEquals("Android shows there only what it knows of", 1, known.fetchUuidsWithSdpCount)
        taken()
        assertSees("Pronto para usar")
        press()
        assertSees("1 toque recebido")
    }

    @Test
    fun `turned meanwhile, the phone goes on asking, and the touches stay counted`() {
        offers(SERIAL, REMOTE)
        registered()
        use()
        page()
        tap("Ligar o botão")
        rotate()
        assertSees("Pedindo ao Android…")
        assertEquals(1, known.connectCount)
        taken()
        assertSees("Pronto para usar")
        press()
        assertSees("1 toque recebido")
        rotate()
        assertSees("1 toque recebido")
        press()
        assertSees("2 toques recebidos")
    }

    // ---------------------------------------------------------------- Around it

    @Test
    fun `the page says where the Camera is on the band, and leads to its list of apps`() {
        band.appMenu.value = BandPreferences.withCamera()
        use()
        page()
        assertRow(WHERE, "App Câmera, na lista de apps")
        tap(WHERE)
        assertSees("Apps na pulseira")
        back()
        back()
        band.appMenu.value = BandPreferences.withCamera(rare = true)
        page()
        assertRow(WHERE, "App Câmera, na pasta “Raramente usados”")
        back()
        band.appMenu.value = BandPreferences.withCamera(hidden = true)
        page()
        assertRow(WHERE, "O app Câmera está oculto")
        back()
        band.appMenu.value = BandPreferences.APPS
        page()
        assertGone(WHERE)
    }

    @Test
    fun `Controle has it among what the band carries, and the search finds it by what people call it`() {
        use()
        go(Tab.BAND)
        tap("O que ela leva")
        assertRow(NAME, "Tira a foto no celular com um toque no pulso")
        assertRow(NAME, "em teste")
        for (word in listOf("câmera", "tirar foto", "selfie", "disparador", "controle remoto")) {
            type("Buscar qualquer ajuste", word)
            assertRow(NAME, "Tira a foto no celular com um toque no pulso")
            assertFalse("still denied: ${texts()}", sees("não oferece"))
            tap("Limpar")
        }
        tap(NAME)
        assertSees("O botão não está ligado ao celular")
    }

    @Test
    fun `the page says how it works, and what to do when the camera does something else`() {
        use()
        taken()
        page()
        tap("Como funciona")
        assertSees("aperta a tecla de volume do celular")
        assertSees("“Métodos de disparo”")
        assertSees("Nenhuma foto passa por este app")
        assertSees("ninguém ainda viu")
        press()
        assertGone("ninguém ainda viu")
        assertSees("Nenhuma foto passa por este app")
    }

    @Test
    fun `what the band doesn't answer is its setting, not its button`() {
        useAtRest()
        go(Route.SettingsSub(SettingsPage.FIRMWARE_MAP))
        assertSees("Não perguntado neste modelo")
        assertSees("Ajuste do botão da câmera")
        assertFalse("${texts()}", sees("Controle da câmera"))
        assertEquals(emptyList<String>(), band.commands.filter { it in setOf("2/7", "2/8") })
    }

    @Test
    fun `a band that has a setting for it has it on this page, and no longer among the notices`() {
        band.model = SimulatedBand.ANOTHER
        useAtRest()
        go(Route.Alerts)
        assertSees("Calendário na pulseira")
        assertFalse("${texts()}", sees("Controle da câmera"))
        assertFalse(sees("Abrir a câmera do celular"))
        back()
        page()
        assertSees("Controle da câmera")
        flip(0)
        assertTrue("the band wasn't told", await { Message(band.cameraRemote.value).int(1) == 1 })
        assertSees("O botão não está ligado ao celular")
    }

    @Test
    fun `the setting of another band says what it waits for`() {
        val name = "Controle da câmera"
        band.model = SimulatedBand.ANOTHER
        useAtRest()
        page()
        assertRow(name, "O app Câmera da pulseira tira a foto no app de câmera do celular")
        band.answerMs = 3_000
        flip(0)
        assertRow(name, "Salvando na pulseira…")
        assertRow(name, "O app Câmera da pulseira tira a foto no app de câmera do celular")
        band.answerMs = 40
        band.deafTo += "2/7"
        band.carryAway()
        assertRow(name, "Conecte a pulseira para alterar")
        band.turnOn()
        connected()
        assertRow(name, "Consultando a pulseira…")
        assertRow(name, "A pulseira ainda não respondeu sobre isso")
    }

    @Test
    fun `the diagnosis says how far the button got`() {
        offers(SERIAL)
        use()
        fun told() = runBlocking { app.bandManager.featureReport() }.single { it.startsWith("Camera button") }
        assertEquals("Camera button: not an input device of the phone, which doesn't know that the band offers it", told())
        offers(SERIAL, REMOTE)
        assertEquals("Camera button: not an input device of the phone, which knows that the band offers it", told())
        taken()
        assertEquals("Camera button: an input device of the phone, which knows that the band offers it", told())
    }

    /**
     * Android as it is while the call is only for its own apps. It doesn't extend Robolectric's own stand-in: JUnit looks for tests in every
     * public class, and that one names a class that Android hides, which ends the whole run. So [known] can't be asked under it.
     */
    @Implements(BluetoothDevice::class)
    class TurnsAppsAway {
        @Implementation
        fun connect(): Int = throw SecurityException("Need BLUETOOTH_PRIVILEGED permission")
    }

    /** Android as it is when it can't make the request, as with a band that is out of reach. */
    @Implements(BluetoothDevice::class)
    class GetsNoAnswer {
        @Implementation
        fun connect(): Int = BluetoothStatusCodes.ERROR_UNKNOWN
    }

    private companion object {
        const val NAME = "Botão da câmera"
        const val WHERE = "Onde fica na pulseira"
        const val PROOF = "camera_button"
        const val SERIAL = "00001101-0000-1000-8000-00805f9b34fb"

        /** The service of a Bluetooth keyboard, mouse or remote. */
        const val REMOTE = "00001124-0000-1000-8000-00805f9b34fb"
        const val PHONE = 0
        const val OTHER = 8
    }
}
