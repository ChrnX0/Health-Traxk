package club.touchtech.openmemeband.ui

import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.bodyReadings
import club.touchtech.openmemeband.health.pressureReadings
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.omron.Mishap
import club.touchtech.openmemeband.omron.OmronInReach
import club.touchtech.openmemeband.omron.OmronTrouble
import club.touchtech.openmemeband.omron.PretendOmron
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** The page of a scale or of a blood pressure monitor once it is paired: reading it, what went wrong, what it measured, and leaving it. */
class OmronScreenTest : RealOmron() {
    private fun page(of: PretendOmron) {
        open(height = 9_000)
        go(Route.Omron(of.model))
    }

    private fun kilos() = app.features.health.store.bodyReadings(0, Long.MAX_VALUE).map { it.reading.kg }

    private fun pressures() = app.features.health.store.pressureReadings(0, Long.MAX_VALUE).map { it.reading.systolic }

    /** The rows of the list of measurements, from the newest one. */
    private fun rows(): List<String> = nodes().map(::words).filter { it.startsWith("Hoje, ") || it.startsWith("Ontem, ") || Regex("^\\p{L}{3}\\.?, ").containsMatchIn(it) }
        .filter { "kg" in it || "mmHg" in it }.distinct()

    private fun button(label: String) = inFront().any { words(it) == label && it.config.getOrNull(SemanticsActions.OnClick) != null && SemanticsProperties.Disabled !in it.config }

    // --- reading ---

    @Test
    fun `reading by hand says what to do with the device, and then how much of it was new`() {
        scale.weigh(0, today("00:01"), 82.4)
        paired(scale)
        page(scale)
        scale.weigh(0, today("00:02"), 82.1)
        scale.weigh(0, today("00:03"), 81.9)
        tap("Ler agora")
        assertSees("Procurando a balança")
        assertSees("Aperte o botão de Bluetooth dela uma vez.")
        press(scale)
        assertSees("2 medidas novas")
        assertSees("81,9 kg")
        assertGone("Procurando a balança")
        assertEquals(listOf(81.9, 82.1, 82.4), kilos())
        tap("Ler agora")
        press(scale)
        assertSees("nenhuma medida nova")
        assertSees("Última leitura: ")
    }

    @Test
    fun `a reading can be left, and nothing is told as wrong`() {
        paired(monitor)
        page(monitor)
        tap("Ler agora")
        assertSees("Procurando o medidor")
        assertFalse("it can be asked for twice", button("Ler agora"))
        tap("Cancelar")
        assertGone("Procurando o medidor")
        assertTrue("the phone still searches", await { OmronInReach.searches().isEmpty() })
        assertTrue(button("Ler agora"))
        assertNull(reader(monitor).state.value.trouble)
    }

    @Test
    fun `a reading goes on when the person leaves the page`() {
        paired(monitor)
        page(monitor)
        monitor.press(0, today("00:01"), 128, 82, 66)
        tap("Ler agora")
        assertSees("Procurando o medidor")
        back()
        press(monitor)
        assertTrue("it stopped with the page", await { pressures() == listOf(128) })
        go(Route.Omron(monitor.model))
        assertSees("128/82")
        assertSees("1 medida nova")
    }

    @Test
    fun `a device that doesn't call is told with what to try, and can be read again`() {
        scale.weigh(0, today("00:01"), 82.4)
        paired(scale)
        page(scale)
        tap("Ler agora")
        assertSees("O aparelho não respondeu")
        assertSees("aperte o botão de Bluetooth dele uma vez")
        tap("Ler agora")
        assertGone("O aparelho não respondeu")
        press(scale)
        assertSees("nenhuma medida nova")
        assertFalse("what went wrong before is still told", sees("O aparelho não respondeu"))
    }

    @Test
    fun `with Bluetooth off Android asks to turn it on before anything is searched for`() {
        paired(scale)
        page(scale)
        shadowOf(adapter).setEnabled(false)
        tap("Ler agora")
        val asked = shadowOf(activity).nextStartedActivityForResult
        assertEquals(BluetoothAdapter.ACTION_REQUEST_ENABLE, asked?.intent?.action)
        shadowOf(activity).receiveResult(asked.intent, Activity.RESULT_CANCELED, null)
        assertSees("Bluetooth desligado")
    }

    @Test
    fun `a device that another app took is paired again from here, and asks nothing that the app knows`() {
        scale.weigh(0, today("00:01"), 82.4)
        scale.weigh(1, today("00:01"), 61.3)
        paired(scale)
        scale.key = ByteArray(16) { 7 }
        assertEquals(OmronTrouble.ANOTHER_KEY, read(scale))
        page(scale)
        assertSees("O aparelho está pareado com outro app")
        assertFalse("reading it as it is leads nowhere", sees("Ler agora"))
        assertSees("82,4 kg")
        scale.weigh(0, today("00:02"), 81.9)
        tap("Parear de novo")
        assertOnSheet("Parear a balança")
        tap("Procurar")
        hold(scale)
        assertClosed()
        assertSees("81,9 kg")
        assertGone("O aparelho está pareado com outro app")
        assertTrue(button("Ler agora"))
        assertEquals(listOf(81.9, 82.4), kilos())
    }

    @Test
    fun `a device that forgot this phone is told with the way to Android's settings and with pairing it again`() {
        paired(monitor)
        inReach(monitor).knowsThePhone = false
        assertEquals(OmronTrouble.BOND_LOST, read(monitor))
        page(monitor)
        assertSees("O Android guarda um pareamento antigo")
        generateSequence { shadowOf(activity).nextStartedActivity }.count()
        tap("Abrir os ajustes de Bluetooth")
        assertEquals(Settings.ACTION_BLUETOOTH_SETTINGS, shadowOf(activity).nextStartedActivity?.action)
        inReach(monitor).bond = BluetoothDevice.BOND_NONE
        tap("Parear de novo")
        tap("Procurar")
        hold(monitor)
        assertClosed()
        assertGone("O Android guarda um pareamento antigo")
    }

    @Test
    fun `a screen reader hears how the reading goes`() {
        paired(scale)
        page(scale)
        tap("Ler agora")
        assertSees("Procurando a balança")
        val told = nodes().filter { it.config.getOrNull(SemanticsProperties.LiveRegion) != null }
        assertTrue("nothing is said when it changes: ${told.map(::words)}", told.any { n -> all(n).any { "Procurando a balança" in words(it) } })
    }

    // --- the device ---

    @Test
    fun `the device says its name, its battery and who the person is on it`() {
        scale.battery = 35
        paired(scale, person = 2)
        page(scale)
        val device = nodes().map(::words).first { "HBF-222T_LA" in it }
        assertTrue(device, "Bateria" in device && "35%" in device)
        assertTrue(nodes().map(::words).any { "Quem é você no aparelho" in it && "Usuário 3" in it })
    }

    @Test
    fun `a monitor whose clock is wrong says by how much`() {
        monitor.clock = LocalDateTime.now().minusMinutes(65)
        paired(monitor)
        page(monitor)
        assertSees("O relógio do medidor está errado")
        assertTrue("${texts()}", await { texts().any { Regex("1h 0[45]m atrasado").containsMatchIn(it) } })
        monitor.clock = LocalDateTime.now().plusMinutes(3)
        tap("Ler agora")
        press(monitor)
        assertGone("O relógio do medidor está errado")
    }

    @Test
    fun `a scale whose clock nobody set says that its hours can't be trusted`() {
        scale.clockSet = false
        paired(scale)
        page(scale)
        assertSees("O aparelho está sem a hora certa")
    }

    @Test
    fun `measurements that stayed out are counted, with why`() {
        scale.weigh(0, LocalDateTime.now().plusYears(1), 90.0)
        scale.weigh(0, today("00:01"), 82.4)
        scale.weigh(0, today("00:02"), 82.5)
        // It says no to the third of them.
        scale.mishap = { word -> Mishap.REFUSAL.takeIf { word == "read 0300 32" } }
        paired(scale)
        page(scale)
        assertSees("1 medida com data no futuro ficou de fora")
        assertSees("1 medida não pôde ser lida")
        assertEquals(1, kilos().size)
    }

    @Test
    fun `forgetting the device asks first, and leaves what it measured`() {
        scale.weigh(0, today("00:01"), 82.4)
        paired(scale)
        page(scale)
        tap("Esquecer o aparelho")
        assertOnSheet("Esquecer este aparelho?")
        tap("Cancelar")
        assertTrue(reader(scale).state.value.on)
        tap("Esquecer o aparelho")
        tap("Esquecer")
        assertSees("Parear com este celular")
        assertSees("82,4 kg")
        assertFalse("there is no device to read", sees("Ler agora") || sees("Quem é você no aparelho"))
        assertFalse(reader(scale).state.value.paired)
        assertEquals(listOf(82.4), kilos())
    }

    // --- what it measured ---

    @Test
    fun `a weighing opens with all that the scale measured`() {
        scale.weigh(0, today("00:01"), 82.4, fat = 28.1, muscle = 31.9, visceral = 11, bmr = 1712, bmi = 26.0)
        paired(scale)
        page(scale)
        tap(rows().single())
        for (said in listOf("Peso" to "82,4 kg", "Gordura corporal" to "28,1%", "Músculo esquelético" to "31,9%", "Gordura visceral" to "nível 11", "Metabolismo basal" to "1.712 kcal", "IMC" to "26,0")) {
            assertTrue("$said in ${inFront().map(::words)}", await { inFront().map(::words).any { said.first in it && said.second in it } })
        }
    }

    @Test
    fun `a weighing with only the weight says nothing of the rest`() {
        scale.weigh(0, today("00:01"), 82.4, fat = null, muscle = null, visceral = null, bmr = null, bmi = null)
        paired(scale)
        page(scale)
        tap(rows().single())
        assertOnSheet("82,4 kg")
        assertFalse("a figure that nobody measured", inFront().map(::words).any { "Gordura" in it || "IMC" in it || "—" in it })
    }

    @Test
    fun `a pressure opens with what the monitor noticed while it measured`() {
        monitor.press(0, today("00:01"), 141, 90, 71, moved = true, irregular = true, cuffWell = false, wristWell = false)
        monitor.press(0, today("00:02"), 118, 76, 64)
        paired(monitor)
        page(monitor)
        val (well, badly) = rows()
        assertTrue(badly, "141/90 mmHg" in badly && "71 bpm" in badly && "com aviso do medidor" in badly)
        assertFalse(well, "aviso" in well)
        tap(badly)
        for (said in listOf("batimentos irregulares", "Houve movimento", "braçadeira estava frouxa", "não estava na altura do coração")) assertOnSheet(said)
        tap("Alça do painel")
        tap(well)
        assertOnSheet("118/76 mmHg")
        assertFalse(inFront().map(::words).any { "irregular" in it || "movimento" in it || "braçadeira" in it || "altura" in it })
    }

    @Test
    fun `the last pressure says right on the page what the monitor noticed`() {
        monitor.press(0, today("00:01"), 141, 90, 71, moved = true)
        paired(monitor)
        page(monitor)
        assertSees("Houve movimento durante a medida, e isso muda o resultado.")
        assertGone("batimentos irregulares")
        monitor.press(0, today("00:02"), 118, 76, 64)
        tap("Ler agora")
        press(monitor)
        assertSees("118/76 mmHg")
        assertGone("Houve movimento")
    }

    @Test
    fun `a measurement that isn't the person's is deleted, and the next reading doesn't bring it back`() {
        scale.weigh(0, today("00:01"), 82.4)
        scale.weigh(0, today("00:02"), 61.3)
        paired(scale)
        page(scale)
        tap(rows().first { "61,3" in it })
        tap("Apagar esta medida")
        assertOnSheet("Apagar a medida de 61,3 kg deste celular?")
        tap("Cancelar")
        assertOnSheet("Apagar esta medida")
        tap("Apagar esta medida")
        tap("Apagar")
        assertClosed()
        assertGone("61,3")
        assertEquals(listOf(82.4), kilos())
        tap("Ler agora")
        press(scale)
        assertSees("nenhuma medida nova")
        assertEquals(listOf(82.4), kilos())
    }

    @Test
    fun `measurements of more than a month stand under the name of each`() {
        val day = LocalDate.now().withDayOfMonth(1)
        monitor.press(0, day.minusMonths(1).atTime(7, 10), 141, 90, 71)
        monitor.press(0, day.atTime(0, 1), 118, 76, 64)
        paired(monitor)
        page(monitor)
        assertSees("Medidas")
        val months = listOf(day, day.minusMonths(1)).map { java.time.format.TextStyle.FULL_STANDALONE.let { style -> it.month.getDisplayName(style, java.util.Locale.forLanguageTag("pt-BR")) }.replaceFirstChar(Char::titlecase) }
        val told = nodes().map(::words)
        val order = listOf(months[0], "118/76 mmHg", months[1], "141/90 mmHg").map { part -> told.indexOfLast { part in it } }
        assertTrue("$order in $told", -1 !in order && order == order.sorted())
    }

    // --- without pairing ---

    @Test
    fun `whoever keeps the official app is told how its measurements can come`() {
        page(monitor)
        assertSees("Ou continue com o OMRON connect")
        assertSees("escolha o que mandar")
        assertFalse(sees("Já chegam medidas"))
        tap("Dados de outros apps")
        assertEquals(Route.SettingsSub(SettingsPage.OTHER_APPS), pages().last())
    }

    @Test
    fun `measurements that already come through the official app are told, and lead to where they are`() {
        val yesterday = at("07:10", back = 1)
        app.features.health.store.putExternal(
            listOf(ExternalRow("a", "pressure", yesterday, yesterday, null, 128.0, 82.0, app = "jp.co.omron.healthcare.omron_connect")), 1,
        )
        page(monitor)
        assertSees("Já chegam medidas pelo OMRON connect")
        assertSees("Ontem, 07:10")
        tap("Já chegam medidas pelo OMRON connect")
        assertEquals(Route.OtherAppMetric("pressure"), pages().last())
    }

    @Test
    fun `the page says how it works, and that nobody saw it read a real device until one was read`() {
        page(scale)
        assertSees("em teste")
        tap("Como funciona")
        assertSees("não muda nada no aparelho")
        assertSees("Nenhum aparelho de verdade confirmou ainda")
        scale.weigh(0, today("00:01"), 82.4)
        paired(scale)
        assertGone("Nenhum aparelho de verdade confirmou ainda")
        assertGone("em teste")
        assertSees("não muda nada no aparelho")
    }
}
