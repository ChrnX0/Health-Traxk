package club.touchtech.openmemeband.ui

import android.app.Notification
import android.app.NotificationManager
import android.bluetooth.BluetoothDevice
import android.content.Context
import club.touchtech.openmemeband.omron.OmronNotice
import club.touchtech.openmemeband.omron.OmronTrouble
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

private const val PAIR = "Pareie de novo na página do aparelho para o app voltar a ler sozinho."
private const val THEIRS = "Ele está pareado com outro app, e só abre para um por vez."

/**
 * What the phone tells of a scale or a monitor that the app can no longer read by itself, until the person does something about it. The app is closed,
 * and without this nobody would know that what was measured since then is still on the device.
 */
class OmronNoticeTest : RealOmron() {
    private val notices get() = app.getSystemService(NotificationManager::class.java)

    @Before
    fun inPortuguese() = RuntimeEnvironment.setQualifiers("+pt-rBR")

    /** The title of each one that the phone shows, with its whole text. */
    private fun shown(): Map<String, String> = notices.activeNotifications.map { it.notification.extras }
        .associate { "${it.getCharSequence(Notification.EXTRA_TITLE)}" to "${it.getCharSequence(Notification.EXTRA_BIG_TEXT)}".replace('\u00a0', ' ') }

    private fun tell(why: OmronTrouble?, model: OmronModel = OmronModel.SCALE) = OmronNotice.tell(app, model, why)

    /** Somebody paired both with another app, and then measured. */
    private fun goToAnotherApp() {
        alone(scale, monitor)
        listOf(scale, monitor).forEach {
            it.key = ByteArray(16) { 7 }
            press(it)
        }
        assertComes(mapOf("Balança sem leitura" to "$PAIR $THEIRS", "Medidor sem leitura" to "$PAIR $THEIRS"), ::shown)
    }

    @Test
    fun `each device that opens to another app by now is told of, and a tap opens the page to pair it again`() {
        goToAnotherApp()
        val taps = notices.activeNotifications.sortedBy { it.id }.map { shadowOf(it.notification.contentIntent).savedIntent }
        open(height = 9_000)
        for ((tap, model) in taps zip listOf(OmronModel.SCALE, OmronModel.PRESSURE)) {
            openFrom(tap)
            assertEquals(Route.Omron(model), pages().last())
            assertSees("Parear de novo")
        }
        assertEquals(2, taps.size)
    }

    @Test
    fun `the one that is paired again is told of no longer`() {
        goToAnotherApp()
        hold(monitor)
        ended { reader(monitor).pair {} }
        assertComes(setOf("Balança sem leitura")) { shown().keys }
        assertListens(monitor)
    }

    @Test
    fun `nothing is told of a device that is read by itself no longer, or that the app forgot`() {
        goToAnotherApp()
        reader(scale).readAlone(false)
        assertComes(setOf("Medidor sem leitura")) { shown().keys }
        ended { reader(monitor).forget() }
        assertComes(emptySet()) { shown().keys }
    }

    @Test
    fun `what Android has to ask the person is told, and once it was read by hand it goes on by itself`() {
        alone(monitor)
        inReach(monitor).bond = BluetoothDevice.BOND_NONE
        press(monitor)
        val asks = "Toque em “Ler agora” na página do aparelho e aceite quando o Android perguntar. " +
            "O celular perdeu o pareamento com ele, e com o app fechado ninguém veria a pergunta."
        assertComes(mapOf("Medidor sem leitura" to asks), ::shown)
        monitor.press(0, today("07:15"), 121, 78, 62)
        assertNull(read(monitor))
        assertComes(emptyMap(), ::shown)
        assertListens(monitor)
    }

    /** Of some of them the app finds out again every half hour, and also after Android closed it. */
    @Test
    fun `who has swiped it away isn't told the same thing again`() {
        tell(OmronTrouble.NOT_KEPT)
        assertEquals(setOf("Balança sem leitura"), shown().keys)
        notices.cancelAll()
        tell(OmronTrouble.NOT_KEPT)
        assertEquals(emptySet<String>(), shown().keys)
        assertTrue("an app that begins anew would tell it again", app.getSharedPreferences("omron_notice", Context.MODE_PRIVATE).all.isNotEmpty())
        tell(OmronTrouble.NOT_KEPT, OmronModel.PRESSURE)
        assertEquals("the other device is another matter", setOf("Medidor sem leitura"), shown().keys)
        tell(OmronTrouble.ASKS)
        assertEquals("something else is to be done now", setOf("Balança sem leitura", "Medidor sem leitura"), shown().keys)
        tell(null)
        tell(OmronTrouble.ASKS)
        assertEquals("it went on in between", setOf("Balança sem leitura", "Medidor sem leitura"), shown().keys)
    }

    @Test
    fun `only what waits for the person is told, each with a reason of its own`() {
        val told = OmronTrouble.entries.associateWith {
            tell(null)
            tell(it)
            shown().values.singleOrNull()
        }.filterValues { it != null }
        assertEquals(OmronTrouble.entries.filter { it.waitsForPerson }.toSet(), told.keys)
        assertEquals("$told", told.size, told.values.toSet().size)
    }

    @Test
    fun `an app that may show no notifications tells it once it may`() {
        shadowOf(notices).setNotificationsEnabled(false)
        tell(OmronTrouble.NOT_KEPT)
        assertEquals(emptySet<String>(), shown().keys)
        shadowOf(notices).setNotificationsEnabled(true)
        tell(OmronTrouble.NOT_KEPT)
        assertEquals(setOf("Balança sem leitura"), shown().keys)
    }
}
