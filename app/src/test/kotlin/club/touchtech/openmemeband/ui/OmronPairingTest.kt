package club.touchtech.openmemeband.ui

import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.health.bodyReadings
import club.touchtech.openmemeband.health.pressureReadings
import club.touchtech.openmemeband.omron.Mishap
import club.touchtech.openmemeband.omron.OmronInReach
import club.touchtech.openmemeband.omron.OmronTrouble
import club.touchtech.openmemeband.omron.PretendOmron
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.omron.OmronTroubleBanner
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import java.time.Duration
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** Pairing a scale and a blood pressure monitor from their pages, and saying whose the measurements are. */
class OmronPairingTest : RealOmron() {
    private fun page(of: PretendOmron) {
        open(height = 7_000)
        go(Route.Omron(of.model))
    }

    /** The person asks for the search, and holds the button of the device. */
    private fun search(device: PretendOmron) {
        tap("Parear com este celular")
        tap("Procurar")
        hold(device)
    }

    private fun kilos() = app.features.health.store.bodyReadings(0, Long.MAX_VALUE).map { it.reading.kg }

    private fun pressures() = app.features.health.store.pressureReadings(0, Long.MAX_VALUE).map { it.reading.systolic to it.reading.diastolic }

    @Test
    fun `pairing the scale brings the weight of whoever the person says that they are, and of nobody else`() {
        scale.weigh(0, today("00:01"), 83.0, bmi = 26.0)
        scale.weigh(0, today("00:02"), 82.4, bmi = 26.0)
        scale.weigh(1, today("00:01"), 61.3, bmi = 23.9)
        page(scale)
        tap("Parear com este celular")
        assertOnSheet("Parear a balança")
        assertOnSheet("até o “P” piscar no visor")
        tap("Procurar")
        assertOnSheet("Procurando a balança")
        assertEquals("nothing was held yet", emptyList<String>(), scale.asked)
        hold(scale)
        assertOnSheet("Qual deles é você?")
        val rows = inFront().map(::words).filter { it.startsWith("Usuário ") }.distinct()
        assertEquals(4, rows.size)
        assertTrue("$rows", "82,4 kg" in rows[0] && "Hoje, 00:02" in rows[0] && "178 cm" in rows[0])
        assertTrue("$rows", "61,3 kg" in rows[1] && "160 cm" in rows[1])
        assertTrue("$rows", rows.drop(2).all { "Nenhuma medida ainda" in it })
        assertEquals("kept before anybody said whose they are", emptyList<Double>(), kilos())
        tap("Usuário 1")
        assertClosed()
        assertSees("82,4 kg")
        assertFalse("somebody else's weight is on the page", sees("61,3"))
        assertEquals(listOf(82.4, 83.0), kilos())
        assertFalse("it was read before pairing", sees("O OMRON connect deixa de ler este aparelho") || sees("Parear com este celular"))
        assertEquals("OK", scale.shows)
    }

    @Test
    fun `pairing the monitor brings the pressures of whoever the person says that they are`() {
        monitor.press(0, today("00:01"), 141, 90, 71)
        monitor.press(1, today("00:02"), 118, 76, 64)
        page(monitor)
        search(monitor)
        assertOnSheet("Qual deles é você?")
        val rows = inFront().map(::words).filter { it.startsWith("Usuário ") }.distinct()
        assertTrue("$rows", rows.size == 2 && "141/90 mmHg" in rows[0] && "118/76 mmHg" in rows[1])
        tap("Usuário 2")
        assertClosed()
        assertSees("118/76")
        assertEquals(listOf(118 to 76), pressures())
    }

    @Test
    fun `somebody who hasn't measured anything yet can already say who they are`() {
        page(monitor)
        search(monitor)
        assertOnSheet("Qual deles é você?")
        tap("Usuário 1")
        assertClosed()
        assertSees("Ainda não há medidas suas na memória do aparelho.")
        assertTrue(reader(monitor).state.value.on)
    }

    @Test
    fun `whatever stands in the way is told on the sheet, and the same sheet tries again`() {
        page(monitor)
        tap("Parear com este celular")
        val reach = inReach(monitor)
        val ways = listOf<Triple<String, String, (Boolean) -> Unit>>(
            Triple("O aparelho não respondeu", "Procurar") { },
            Triple("O aparelho está por perto, mas não está pareando", "Tentar de novo") { if (it) press(monitor) },
            Triple("O Android não pareou com o aparelho", "Tentar de novo") { reach.person = !it; if (it) hold(monitor) },
            Triple("O app não entendeu o aparelho", "Tentar de novo") { on -> monitor.mishap = { word -> Mishap.SILENCE.takeIf { on && word == "begin" } }; if (on) hold(monitor) },
            Triple("A ligação caiu no meio", "Tentar de novo") { on -> monitor.mishap = { word -> Mishap.GONE.takeIf { on && word.startsWith("read") } }; if (on) hold(monitor) },
            Triple("O celular não conseguiu guardar a chave do aparelho", "Tentar de novo") { SoftwareKeyStore.broken = it; if (it) hold(monitor) },
            Triple("Este é outro modelo", "Tentar de novo") { monitor.name = if (it) "HEM-7155T" else "HEM-6232T_LA"; if (it) hold(monitor) },
        )
        for ((says, button, happens) in ways) {
            happens(true)
            tap(button)
            // The first two wait the whole minute that the person has to press the button.
            if (happens === ways[0].third || happens === ways[1].third) pass(Duration.ofSeconds(62))
            assertOnSheet(says)
            if (happens === ways[0].third) assertOnSheet("com o “P” piscando")
            assertFalse("'$says' is told while it still searches", inFront().any { "Procurando" in words(it) })
            assertFalse("on with '$says'", reader(monitor).state.value.on)
            happens(false)
        }
        assertOnSheet("HEM-7155T")
        monitor.press(0, today("00:01"), 128, 82, 66)
        tap("Tentar de novo")
        hold(monitor)
        tap("Usuário 1")
        assertClosed()
        assertSees("128/82")
    }

    /** Only the person can take away what Android keeps, and only in Android's own settings. */
    @Test
    fun `an old pairing that Android keeps is told with the way to its settings`() {
        inReach(monitor).bond = BluetoothDevice.BOND_BONDED
        page(monitor)
        search(monitor)
        assertOnSheet("O Android guarda um pareamento antigo")
        // Android 17 asks by itself, and then nobody has to look for anything in its settings.
        assertOnSheet("Pareie de novo aqui e aceite quando o Android perguntar.")
        forgetWhatWasOpened()
        tap("Abrir os ajustes de Bluetooth")
        assertEquals(Settings.ACTION_BLUETOOTH_SETTINGS, shadowOf(activity).nextStartedActivity?.action)
    }

    @Test
    fun `closing the sheet in the middle gives up, and nothing is paired behind the person's back`() {
        page(scale)
        tap("Parear com este celular")
        tap("Procurar")
        assertOnSheet("Procurando a balança")
        tap("Alça do painel")
        assertClosed()
        assertNoSearch("the phone still searches")
        hold(scale)
        settle(2_000)
        assertEquals("the scale was paired with the sheet closed", emptyList<String>(), scale.asked)
        assertFalse(reader(scale).state.value.paired)
        assertSees("Parear com este celular")
    }

    @Test
    fun `leaving the page ends the search too`() {
        page(scale)
        tap("Parear com este celular")
        tap("Procurar")
        assertOnSheet("Procurando a balança")
        assertFalse(OmronInReach.searches().isEmpty())
        // As a tap on a notification does it, with the sheet still open.
        ViewModelProvider(activity)[Navigator::class.java].back()
        assertNoSearch("the phone searches for a page that is gone")
    }

    /** The question may be only a notification, and it waits half a minute. */
    @Test
    fun `while Android asks whether to pair, the sheet says where the question is`() {
        inReach(scale).thinks = 25_000
        page(scale)
        search(scale)
        assertOnSheet("Aceite o pareamento no Android")
        assertOnSheet("puxe a barra de notificações")
        assertTrue("there is no way out of it", inFront().any { words(it) == "Cancelar" })
        assertOnSheet("Qual deles é você?")
        assertFalse(inFront().any { "Aceite o pareamento no Android" in words(it) })
    }

    @Test
    fun `what went wrong last time isn't told when the sheet opens again`() {
        inReach(monitor).person = false
        page(monitor)
        search(monitor)
        assertOnSheet("O Android não pareou com o aparelho")
        tap("Alça do painel")
        assertClosed()
        tap("Parear com este celular")
        assertOnSheet("Parear o medidor")
        assertFalse("it says what went wrong before", inFront().any { "O Android não pareou" in words(it) })
        assertTrue("the button is the one of a second try", inFront().any { words(it) == "Procurar" })
    }

    @Test
    fun `the search can be left without leaving the sheet`() {
        page(scale)
        tap("Parear com este celular")
        tap("Procurar")
        assertOnSheet("Procurando a balança")
        tap("Cancelar")
        assertOnSheet("Parear a balança")
        assertNoSearch("the phone still searches")
        val button = await { inFront().any { words(it) == "Procurar" && SemanticsProperties.Disabled !in it.config } }
        assertTrue("it can't be tried again: ${inFront().map(::words)}", button)
    }

    @Test
    fun `turning the phone in the middle loses nothing`() {
        scale.weigh(0, today("00:02"), 82.4)
        page(scale)
        tap("Parear com este celular")
        rotate()
        assertOnSheet("Parear a balança")
        tap("Procurar")
        assertOnSheet("Procurando a balança")
        rotate()
        assertOnSheet("Procurando a balança")
        hold(scale)
        assertOnSheet("Qual deles é você?")
        assertFalse("somebody's weight is in what Android keeps of the screen", "82.4" in savedState())
        rotate()
        assertOnSheet("Qual deles é você?")
        tap("Usuário 1")
        assertClosed()
        assertSees("82,4 kg")
        assertEquals("the scale was asked for its key more than once", 1, scale.asked.count { it == "new key" })
    }

    @Test
    fun `whoever closes the sheet before saying who they are is asked again on the page`() {
        monitor.press(0, today("00:01"), 141, 90, 71)
        monitor.press(1, today("00:02"), 118, 76, 64)
        page(monitor)
        search(monitor)
        assertOnSheet("Qual deles é você?")
        tap("Alça do painel")
        assertClosed()
        assertSees("Falta dizer quem é você")
        assertEquals(emptyList<Pair<Int, Int>>(), pressures())
        val key = monitor.key
        assertFalse("there is nothing of the person's to read yet", sees("Ler agora"))
        tap("Escolher")
        assertOnSheet("Escolher quem é você")
        assertOnSheet("Aperte o botão de Bluetooth dele uma vez")
        assertFalse("it asks for what was done already", inFront().any { "Parear o medidor" in words(it) || "piscar" in words(it) || "Se o Android perguntar" in words(it) })
        tap("Procurar")
        press(monitor)
        assertOnSheet("Qual deles é você?")
        tap("Usuário 2")
        assertClosed()
        assertGone("Falta dizer quem é você")
        assertSees("118/76")
        assertArrayEquals("it was paired once more", key, monitor.key)
    }

    @Test
    fun `picking another person says what goes, and only then does it`() {
        scale.weigh(0, today("00:01"), 82.4)
        scale.weigh(0, today("00:02"), 82.6)
        scale.weigh(1, today("00:03"), 61.3)
        paired(scale)
        page(scale)
        assertSees("82,6 kg")
        tap("Quem é você no aparelho")
        tap("Procurar")
        press(scale)
        assertOnSheet("Qual deles é você?")
        assertTrue("the newest weight isn't the one shown", inFront().map(::words).any { it.startsWith("Usuário 1") && "82,6 kg" in it })
        tap("Usuário 2")
        assertOnSheet("As 2 medidas que já vieram são de outro usuário do aparelho")
        tap("Cancelar")
        assertOnSheet("Qual deles é você?")
        assertEquals(listOf(82.6, 82.4), kilos())
        tap("Usuário 2")
        tap("Trocar")
        assertClosed()
        assertSees("61,3 kg")
        assertGone("82,6")
        assertEquals(listOf(61.3), kilos())
    }

    @Test
    fun `picking the same person again changes nothing and asks nothing`() {
        scale.weigh(0, today("00:01"), 82.4)
        paired(scale)
        page(scale)
        tap("Quem é você no aparelho")
        tap("Procurar")
        press(scale)
        assertOnSheet("Qual deles é você?")
        val mine = inFront().map(::words).first { it.startsWith("Usuário 1") }
        assertTrue("it doesn't say which one the person is now: $mine", "É você" in mine)
        tap("Usuário 1")
        assertClosed()
        assertEquals(listOf(82.4), kilos())
    }

    @Test
    fun `a change that can't be written down is told on the sheet, and changes nothing`() {
        scale.weigh(0, today("00:01"), 82.4)
        scale.weigh(1, today("00:03"), 61.3)
        paired(scale)
        page(scale)
        tap("Quem é você no aparelho")
        tap("Procurar")
        press(scale)
        assertOnSheet("Qual deles é você?")
        val db = store.writableDatabase
        listOf("INSERT", "DELETE").forEach { db.execSQL("CREATE TRIGGER full_$it BEFORE $it ON body_readings BEGIN SELECT RAISE(ABORT, 'full'); END") }
        try {
            tap("Usuário 2")
            tap("Trocar")
            assertOnSheet("Não foi possível guardar as medidas")
            assertOnSheet("Qual deles é você?")
            assertFalse("the question is still there", inFront().any { words(it) == "Trocar" })
            assertEquals(listOf(82.4), kilos())
            assertEquals(0, reader(scale).state.value.person)
        } finally {
            listOf("INSERT", "DELETE").forEach { db.execSQL("DROP TRIGGER full_$it") }
        }
        tap("Usuário 2")
        tap("Trocar")
        assertClosed()
        assertEquals(listOf(61.3), kilos())
    }

    @Test
    fun `of two people touched at once the first one counts`() {
        monitor.press(0, today("00:01"), 141, 90, 71)
        monitor.press(1, today("00:02"), 118, 76, 64)
        page(monitor)
        search(monitor)
        assertOnSheet("Qual deles é você?")
        val touches = listOf("Usuário 1", "Usuário 2").map { user ->
            inFront().first { words(it).startsWith(user) && it.config.getOrNull(SemanticsActions.OnClick) != null }.config[SemanticsActions.OnClick].action!!
        }
        touches.forEach { it() }
        assertClosed()
        assertSees("141/90")
        assertEquals(listOf(141 to 90), pressures())
        assertEquals(0, reader(monitor).state.value.person)
    }

    @Test
    fun `a device that turns out to be another app's now has to be paired, and the sheet says how`() {
        paired(monitor)
        page(monitor)
        tap("Quem é você no aparelho")
        assertOnSheet("Aperte o botão de Bluetooth dele uma vez")
        monitor.key = ByteArray(16) { 0x55 }
        tap("Procurar")
        press(monitor)
        assertOnSheet("O aparelho está pareado com outro app")
        assertOnSheet("Parear o medidor")
        assertOnSheet("Segure o botão de Bluetooth dele até o “P” piscar no visor.")
        tap("Tentar de novo")
        hold(monitor)
        assertClosed()
        assertGone("O aparelho está pareado com outro app")
    }

    /** It took the key, and then something went wrong: from then on the button is only pressed. */
    @Test
    fun `leaving after the device took the key asks for less the next time`() {
        monitor.press(0, today("00:01"), 141, 90, 71)
        monitor.mishap = { word -> Mishap.SILENCE.takeIf { word == "begin" } }
        page(monitor)
        search(monitor)
        assertTrue("it never got that far: ${monitor.asked}", await { "begin" in monitor.asked })
        tap("Cancelar")
        assertOnSheet("Aperte o botão de Bluetooth dele uma vez")
        monitor.mishap = { null }
        tap("Procurar")
        press(monitor)
        tap("Usuário 1")
        assertClosed()
        assertSees("141/90")
    }

    // --- what the phone needs ---

    /** The person answers Android's question about a permission, [after] this many milliseconds. */
    private fun answer(yes: Boolean, after: Long = 2_000) {
        val asked = shadowOf(activity).lastRequestedPermission
        assertEquals("the question", "android.content.pm.action.REQUEST_PERMISSIONS", shadowOf(activity).nextStartedActivity?.action)
        ShadowSystemClock.advanceBy(Duration.ofMillis(after))
        if (yes) shadowOf(app).grantPermissions(*asked.requestedPermissions)
        val said = Intent().putExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES", asked.requestedPermissions).putExtra(
            "android.content.pm.extra.REQUEST_PERMISSIONS_RESULTS",
            IntArray(asked.requestedPermissions.size) { if (yes) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED },
        )
        ReflectionHelpers.callInstanceMethod<Unit>(
            Activity::class.java, activity, "dispatchRequestPermissionsResult",
            ClassParameter.from(Int::class.javaPrimitiveType!!, asked.requestCode), ClassParameter.from(Intent::class.java, said),
        )
        settle(600)
    }

    /** Android's windows that opened before this don't count. */
    private fun forgetWhatWasOpened() {
        generateSequence { shadowOf(activity).nextStartedActivity }.count()
        generateSequence { shadowOf(activity).nextStartedActivityForResult }.count()
    }

    private fun notAllowed() {
        shadowOf(app).denyPermissions(android.Manifest.permission.BLUETOOTH_SCAN, android.Manifest.permission.BLUETOOTH_CONNECT)
        forgetWhatWasOpened()
    }

    @Test
    fun `the search waits for the person to let the app use Bluetooth, and then goes on by itself`() {
        scale.weigh(0, today("00:02"), 82.4)
        page(scale)
        notAllowed()
        tap("Parear com este celular")
        assertNull("asked before anything needs it", shadowOf(activity).lastRequestedPermission)
        tap("Procurar")
        answer(yes = true)
        assertOnSheet("Procurando a balança")
        hold(scale)
        assertOnSheet("Qual deles é você?")
    }

    @Test
    fun `a second touch while Android asks opens nothing else`() {
        page(scale)
        notAllowed()
        tap("Parear com este celular")
        tap("Procurar")
        assertEquals("android.content.pm.action.REQUEST_PERMISSIONS", shadowOf(activity).nextStartedActivity?.action)
        // The question comes up a moment after the touch, and until then the button is there.
        tap("Procurar")
        assertNull("a second question", shadowOf(activity).nextStartedActivity)
        assertFalse("a no that nobody said", inFront().any { "O app não pode usar o Bluetooth" in words(it) })
    }

    @Test
    fun `a phone with the location off is told, with the way to turn it on`() {
        open(height = 2_000)
        activity.setContent { OpenMemeBandTheme(reduceMotion = true) { OmronTroubleBanner(OmronTrouble.LOCATION_OFF, "Este Android só procura aparelhos com a localização ligada.") } }
        assertSees("A localização do celular está desligada")
        forgetWhatWasOpened()
        tap("Abrir os ajustes de localização")
        assertEquals(Settings.ACTION_LOCATION_SOURCE_SETTINGS, shadowOf(activity).nextStartedActivity?.action)
    }

    @Test
    fun `a no to that is told on the sheet, and a no for good leads to the settings`() {
        page(scale)
        notAllowed()
        tap("Parear com este celular")
        tap("Procurar")
        answer(yes = false)
        assertOnSheet("O app não pode usar o Bluetooth")
        assertNull("the person read the question and said no", shadowOf(activity).nextStartedActivity)
        // The second no is for good: from then on Android answers by itself, at once.
        find("Tentar de novo", ::inFront) { it.config.getOrNull(SemanticsActions.OnClick) != null }.config[SemanticsActions.OnClick].action?.invoke()
        answer(yes = false, after = 20)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(activity).nextStartedActivity?.action)
        assertOnSheet("O app não pode usar o Bluetooth")
    }

    @Test
    fun `with Bluetooth off Android asks to turn it on, and the search goes on after the yes`() {
        page(scale)
        shadowOf(adapter).setEnabled(false)
        forgetWhatWasOpened()
        tap("Parear com este celular")
        tap("Procurar")
        val asked = shadowOf(activity).nextStartedActivityForResult
        assertEquals(BluetoothAdapter.ACTION_REQUEST_ENABLE, asked?.intent?.action)
        shadowOf(activity).receiveResult(asked.intent, Activity.RESULT_CANCELED, null)
        assertOnSheet("Bluetooth desligado")
        tap("Tentar de novo")
        val again = shadowOf(activity).nextStartedActivityForResult
        shadowOf(adapter).setEnabled(true)
        shadowOf(activity).receiveResult(again.intent, Activity.RESULT_OK, null)
        assertOnSheet("Procurando a balança")
    }

    @Test
    fun `the screen stays on while the device is being looked for, and only then`() {
        fun kept() = inFront().any { (it.root as android.view.View).keepScreenOn } || activity.window.decorView.let { root ->
            generateSequence(listOf(root)) { all -> all.filterIsInstance<android.view.ViewGroup>().flatMap { g -> (0 until g.childCount).map(g::getChildAt) }.ifEmpty { null } }.flatten().any { it.keepScreenOn }
        }
        page(scale)
        tap("Parear com este celular")
        assertFalse(kept())
        tap("Procurar")
        assertTrue("the screen goes off, and with it the search", await { kept() })
        tap("Cancelar")
        assertTrue("it stays on for nothing", await { !kept() })
    }

    @Test
    fun `a screen reader hears how it goes`() {
        page(scale)
        tap("Parear com este celular")
        tap("Procurar")
        assertOnSheet("Procurando a balança")
        val told = inFront().filter { it.config.getOrNull(SemanticsProperties.LiveRegion) != null }
        assertTrue("nothing is said when it changes: ${told.map(::words)}", told.any { n -> all(n).any { "Procurando a balança" in words(it) } })
        assertTrue(inFront().none { it.config.getOrNull(SemanticsActions.OnClick) != null && words(it).isBlank() })
    }
}
