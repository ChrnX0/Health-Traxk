package club.touchtech.openmemeband.ui

import android.Manifest
import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.protocol.tv.SimulatedTv
import club.touchtech.openmemeband.tv.FoundTv
import club.touchtech.openmemeband.tv.Pairing
import club.touchtech.openmemeband.tv.RemoteState
import club.touchtech.openmemeband.tv.TvBandApp
import club.touchtech.openmemeband.tv.TvFeature
import club.touchtech.openmemeband.tv.TvTrouble
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The page of the TVs: pairing one, which of them the band commands, and what to do when it can't. */
class TvRemoteScreenTest : RealTv() {
    private val feature get() = app.features.tv
    private val saved get() = feature.tvs.read()

    private fun page() {
        open(height = 7_000)
        go(Route.TvRemote)
    }

    /** The page with [tvs] paired long ago, each at its address. The last one is in use. */
    private fun pageWith(vararg tvs: Pair<String, SimulatedTv>) {
        open(height = 7_000)
        tvs.forEachIndexed { i, (name, tv) -> paired(tv, name, "192.168.0.${20 + i}") }
        go(Route.TvRemote)
    }

    private fun sala() = tv("Sala de estar", "192.168.0.20")

    /** Six letters whose first two don't fit the others. */
    private fun wrong(code: String) = "%02X".format((code.take(2).toInt(16) + 1) and 0xFF) + code.drop(2)

    private fun isOff(button: String) = SemanticsProperties.Disabled in find(button, ::inFront) { SemanticsActions.OnClick in it.config }.config

    private fun askForItsCode(name: String, tv: SimulatedTv): String {
        tap("Parear")
        tap(name)
        assertOnSheet("Digite o código da TV")
        assertTrue(await { tv.code != null })
        return tv.code!!
    }

    @Test
    fun `before the first TV the page says what it is for, and leaves the network alone until asked`() {
        sala()
        page()
        assertSees("Nenhuma TV pareada")
        assertSees("A pulseira vira o controle da TV")
        assertFalse(sees("Parear outra TV"))
        assertEquals("it looked for a TV before anybody asked", 0, house.searches)
        assertEquals(0, house.dials)
        tap("Parear uma TV")
        assertOnSheet("Qual é a TV?")
        assertOnSheet("Procurando TVs")
        assertOnSheet("Sala de estar")
        assertEquals(1, house.searches)
        assertEquals("only what is chosen is spoken to", 0, house.dials)
    }

    @Test
    fun `the TV that is chosen shows a code, and typing it is all there is to do`() {
        val sala = sala()
        val other = tv("Google TV", "192.168.0.21")
        page()
        tap("Parear uma TV")
        assertOnSheet("Google TV")
        tap("Sala de estar")
        assertOnSheet("Digite o código da TV")
        assertOnSheet("São 6 letras e números, na tela dela")
        assertTrue("it still looks for others", await { house.searches == 0 })
        assertTrue(await { sala.code != null })
        type("Código", sala.code!!.lowercase())
        assertClosed()
        assertUnder("Sala de estar", "Ligada")
        assertSees("Parear outra TV")
        assertFalse("the page still speaks as before the first one", sees("A pulseira vira o controle da TV"))
        assertEquals(listOf("Sala de estar"), saved.list.map { it.name })
        assertEquals("somebody else's TV was asked", emptyList<String>(), other.callers)
    }

    @Test
    fun `a wrong code is told on the field while it stands there, and the right one still counts`() {
        val sala = sala()
        page()
        val code = askForItsCode("Sala de estar", sala)
        type("Código", wrong(code))
        assertOnSheet("Não é esse o código na tela da TV")
        assertEquals("the TV gave its code up", code, sala.code)
        type("Código", code.take(4))
        assertOffSheet("Não é esse o código na tela da TV")
        settle(600)
        assertEquals("it was tried before its last letter", Pairing.Code(FoundTv("Sala de estar", "192.168.0.20", sala.mac), wrong = true), feature.pairer.state.value)
        type("Código", code)
        assertClosed()
        assertUnder("Sala de estar", "Ligada")
        assertEquals("the TV was asked for a second code", 1, sala.callers.size)
    }

    @Test
    fun `every way out of the sheet takes the code off the TV`() {
        val sala = sala()
        page()
        val ways = listOf<Pair<String, () -> Unit>>(
            "to cancel" to { tap("Cancelar") },
            "the handle" to { tap("Alça do painel") },
            "another TV" to { tap("Escolher outra TV") },
            "the page going away" to { ViewModelProvider(activity)[Navigator::class.java].back() },
        )
        for ((way, out) in ways) {
            askForItsCode("Sala de estar", sala)
            out()
            assertTrue("$way leaves the code on the TV", await { sala.code == null })
            assertTrue("$way: ${feature.pairer.state.value}", await { feature.pairer.state.value == Pairing.None })
            if (way != "another TV") {
                assertClosed()
                assertTrue("$way leaves the app looking for TVs", await { house.searches == 0 })
            } else {
                assertOnSheet("Qual é a TV?")
                tap("Cancelar")
            }
        }
    }

    @Test
    fun `turning the phone loses nothing that was typed, and none of it goes to its disk`() {
        val sala = sala()
        page()
        val code = askForItsCode("Sala de estar", sala)
        type("Código", code.take(5))
        assertFalse(code.take(5) in savedState())
        rotate()
        assertOnSheet("Digite o código da TV")
        assertEquals(code.take(5), typed("Código"))
        assertEquals(code, sala.code)
        type("Código", code)
        assertClosed()
        assertUnder("Sala de estar", "Ligada")
    }

    @Test
    fun `what keeps a TV from being paired is told where it was chosen, and choosing it again tries again`() {
        house.announce(FoundTv("Quarto", "192.168.0.30", null))
        house.putOther("192.168.0.9")
        house.announce(FoundTv("Impressora", "192.168.0.9", null))
        page()
        tap("Parear uma TV")
        tap("Quarto")
        assertOnSheet("A TV não respondeu")
        assertOnSheet("Veja se ela está ligada, e toque nela de novo")
        assertOnSheet("Procurando TVs")
        tap("Impressora")
        assertOnSheet("Este aparelho não aceitou o pareamento")
        assertOffSheet("A TV não respondeu")

        val quarto = tv("Quarto", "192.168.0.30")
        SoftwareKeyStore.broken = true
        tap("Quarto")
        assertOnSheet("O celular não conseguiu guardar a chave da TV")
        assertEquals("a TV showed a code that would be of no use", emptyList<String>(), quarto.callers)
        SoftwareKeyStore.broken = false

        tap("Quarto")
        assertOnSheet("Digite o código da TV")
        assertTrue(await { quarto.code != null })
        val old = quarto.code!!
        quarto.hangUp()
        type("Código", old)
        assertOnSheet("O código saiu da tela da TV")
        assertOnSheet("Para pedir outro, toque nela de novo")
        tap("Quarto")
        assertOnSheet("Digite o código da TV")
        assertEquals("the code of before is still in the field", "", typed("Código"))
        assertTrue(await { quarto.code != null })
        type("Código", quarto.code!!)
        assertClosed()
        assertUnder("Quarto", "Ligada")
    }

    /** Some routers keep the phone from hearing the TVs, which answer all the same. */
    @Test
    fun `a TV that doesn't show up is paired by its address`() {
        page()
        tap("Parear uma TV")
        assertOnSheet("Nenhuma TV apareceu ainda")
        // Only now, as with a TV in the house the seconds of the app are those of the clock on the wall.
        val sala = tv(null, "192.168.0.20")
        tap("Digitar o endereço")
        assertOnSheet("Digite o endereço da TV")
        assertTrue(isOff("Continuar"))
        for (part in listOf("192.168.0", "192.168.0.", "192.168.0.256", "192.168.0.20.1", "casa")) {
            type("Endereço IP", part)
            assertTrue("$part passes for an address", isOff("Continuar"))
        }
        // The keyboard for numbers has a comma where the phone writes decimals with one.
        type("Endereço IP", "192,168,0,21")
        assertEquals("192.168.0.21", typed("Endereço IP"))
        tap("Continuar")
        assertOnSheet("A TV não respondeu")
        assertOnSheet("Confira o endereço, e se ela está ligada e na mesma rede que o celular")
        assertEquals("192.168.0.21", typed("Endereço IP"))
        tap("Procurar na rede")
        assertOnSheet("Qual é a TV?")
        assertOffSheet("A TV não respondeu")
        tap("Digitar o endereço")
        type("Endereço IP", "192.168.0.20")
        tap("Continuar")
        assertOnSheet("Digite o código da TV")
        assertTrue(await { sala.code != null })
        type("Código", sala.code!!)
        assertClosed()
        // Nobody on the network told its name, but it has one of its own.
        assertUnder("Chromecast", "Ligada")
        assertEquals("192.168.0.20", saved.current?.host)
    }

    @Test
    fun `without Wi-Fi both the page and the sheet say so, and go on by themselves once it is back`() {
        pageWith("Sala de estar" to sala())
        assertUnder("Sala de estar", "Ligada")
        house.barred = TvTrouble.NO_NETWORK
        feature.remote.rest()
        assertSees("O celular está fora do Wi-Fi")
        assertFalse("the state of a TV that nobody can ask", sees("Ligada") || sees("Conectando…"))
        forgetWhatWasOpened()
        tap("Abrir os ajustes de Wi-Fi")
        assertEquals(Settings.ACTION_WIFI_SETTINGS, shadowOf(activity).nextStartedActivity?.action)
        tap("Parear outra TV")
        assertOnSheet("O celular está fora do Wi-Fi")
        assertFalse("there is nothing to look for yet", onSheet("Procurando TVs") || onSheet("Digitar o endereço"))
        assertEquals(0, house.searches)
        house.barred = null
        assertOnSheet("Já pareada")
        assertOffSheet("O celular está fora do Wi-Fi")
        tap("Cancelar")
        assertClosed()
        assertUnder("Sala de estar", "Ligada")
        assertGone("O celular está fora do Wi-Fi")
    }

    /** Android 17 has a permission for it, which comes along with the one for the band, but not to an app that never asked. */
    @Test
    @Config(sdk = [37])
    fun `the permission for the network is asked for by the first button, and again by the one that says it is missing`() {
        sala()
        page()
        tap("Parear uma TV")
        answer(false)
        assertOnSheet("Falta uma permissão")
        assertFalse(onSheet("Procurando TVs") || onSheet("Digitar o endereço"))
        assertEquals("a search without it makes Android open a window of its own", 0, house.searches)
        tap("Permitir")
        answer(true)
        assertOnSheet("Sala de estar")
        assertOffSheet("Falta uma permissão")
    }

    @Test
    @Config(sdk = [37])
    fun `once Android no longer asks for the permission, the button leads to where it is given`() {
        pageWith()
        tap("Parear uma TV")
        answer(false)
        tap("Cancelar")
        assertClosed()
        forgetWhatWasOpened()
        find("Parear uma TV", ::inFront) { SemanticsActions.OnClick in it.config }.config[SemanticsActions.OnClick].action?.invoke()
        answer(false, after = 20)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(activity).nextStartedActivity?.action)
        assertOnSheet("Falta uma permissão")
        // Given there, and back in the app.
        shadowOf(app).grantPermissions("android.permission.ACCESS_LOCAL_NETWORK")
        assertOffSheet("Falta uma permissão")
        assertOnSheet("Procurando TVs")
    }

    @Test
    fun `of two TVs one is in use, and either can be removed`() {
        val sala = sala()
        val quarto = tv("Quarto", "192.168.0.21")
        pageWith("Sala de estar" to sala, "Quarto" to quarto)
        assertUnder("Quarto", "Ligada")
        val before = sala.visits
        tap("Sala de estar")
        assertUnder("Sala de estar", "Ligada")
        assertEquals("Sala de estar", saved.current?.name)
        assertTrue(sala.visits > before)

        tap("Remover Sala de estar")
        assertSees("Remover “Sala de estar”?")
        tap("Cancelar")
        assertEquals(2, saved.list.size)
        tap("Remover Sala de estar")
        tap("Remover")
        assertGone("Sala de estar")
        assertUnder("Quarto", "Ligada")
        assertEquals(listOf("Quarto"), saved.list.map { it.name })

        tap("Remover Quarto")
        tap("Remover")
        assertSees("Parear uma TV")
        assertSees("A pulseira vira o controle da TV")
        assertTrue("it still holds a TV that isn't there", await { feature.remote.state.value == RemoteState.Resting })
    }

    @Test
    fun `the TV turned on and off by its own remote is told at once`() {
        val sala = sala()
        pageWith("Sala de estar" to sala)
        assertUnder("Sala de estar", "Ligada")
        sala.turn(false)
        assertUnder("Sala de estar", "Desligada")
        sala.turn(true)
        assertUnder("Sala de estar", "Ligada")
    }

    @Test
    fun `a TV that doesn't answer is told, and tried again when asked`() {
        val sala = sala()
        pageWith("Sala de estar" to sala)
        assertUnder("Sala de estar", "Ligada")
        back()
        feature.remote.rest()
        sala.unplug()
        go(Route.TvRemote)
        assertUnder("Sala de estar", "Não responde")
        assertSees("A TV não responde")
        assertSees("Veja se ela está na tomada e na mesma rede que o celular")
        sala.plug()
        tap("Tentar de novo")
        assertUnder("Sala de estar", "Ligada")
        assertGone("A TV não responde")
    }

    @Test
    fun `nothing is asked of the TV with the app in the background, and at once on coming back`() {
        val sala = sala()
        pageWith("Sala de estar" to sala)
        sala.unplug()
        feature.remote.rest()
        tap("Parear outra TV")
        tap("Cancelar")
        leave()
        comeBack()
        assertUnder("Sala de estar", "Não responde")
        leave()
        val dials = house.dials
        val looks = house.looks
        pass(Duration.ofMinutes(2))
        assertEquals(dials, house.dials)
        assertEquals("it went on looking at the network", looks, house.looks)
        sala.plug()
        comeBack()
        assertUnder("Sala de estar", "Ligada")
    }

    @Test
    fun `a TV that no longer knows the phone is paired again, straight from its code`() {
        val sala = sala()
        open(height = 7_000)
        paired(sala, "Sala de estar", "192.168.0.20")
        sala.forgetPhones()
        go(Route.TvRemote)
        assertUnder("Sala de estar", "Recusou este celular")
        assertSees("A TV recusou este celular")
        tap("Parear de novo")
        assertOnSheet("Digite o código da TV")
        assertTrue(await { sala.code != null })
        type("Código", sala.code!!)
        assertClosed()
        assertUnder("Sala de estar", "Ligada")
        assertGone("A TV recusou este celular")
        assertEquals("it is the same one", 1, saved.list.size)
    }

    @Test
    fun `the band without the app is offered it, and the one that has it opens it`() {
        use()
        go(Route.TvRemote)
        assertSees("Coloque o app TV na pulseira")
        assertFalse(sees("Abrir na pulseira"))
        back()
        band.apps += SimulatedBand.QuickApp(TvBandApp.APP, "TV")
        app.features.files.refresh()
        go(Route.TvRemote)
        assertGone("Coloque o app TV na pulseira")
        tap("Abrir na pulseira")
        assertTrue(await { band.miniApps.running(TvBandApp.APP) != null })
        assertSees("Remover da pulseira")
        tap("Remover da pulseira")
        assertSees("Remover o app TV da pulseira?")
        tap("Remover")
        assertSees("Coloque o app TV na pulseira")
    }

    /** The whole way, from the first look at the page to an arrow that moves on the TV. */
    @Test
    fun `paired on the phone, the TV obeys the wrist, and the page no longer says that this is being tested`() {
        val sala = sala()
        band.apps += SimulatedBand.QuickApp(TvBandApp.APP, "TV")
        use()
        go(Route.TvRemote)
        assertSees("em teste")
        type("Código", askForItsCode("Sala de estar", sala))
        assertClosed()
        assertUnder("Sala de estar", "Ligada")
        tap("Abrir na pulseira")
        val wrist = { band.miniApps.running(TvBandApp.APP) }
        assertTrue("the wrist heard ${wrist()?.heard}", await { wrist()?.heard?.any { it.optString("s") == "on" } == true })
        assertEquals("Sala de estar", wrist()!!.heard.last { it.has("a") }.getJSONArray("a").getString(0))
        wrist()!!.says("""{"t":"key","k":"up","n":1}""")
        assertTrue("${sala.keys}", await { sala.keys.toList() == listOf(19 to 3) })
        assertGone("em teste")
        assertTrue(TvFeature.PROOF in app.features.settingMemory.records.value.proven)
    }

    @Test
    fun `the page is among the things that the band carries, and among its apps`() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        band.apps += SimulatedBand.QuickApp(TvBandApp.APP, "TV")
        use()
        go(Route.FacesApps)
        tap("TV pelo pulso Suas TVs · Gerenciar")
        assertSees("Parear uma TV")
        assertSees("Abrir na pulseira")
    }

    @Test
    fun `Controle has it among what the band carries, and the search finds it by what people call it`() {
        fun row() = texts().firstOrNull { it.startsWith("TV pelo pulso ") }.orEmpty()
        use()
        go(Tab.BAND)
        tap("O que ela leva")
        assertTrue("${texts()}", await { "Setas, OK, volume e ligar, na pulseira" in row() })
        assertTrue("it doesn't say that nobody has seen it work: ${row()}", await { "em teste" in row() })
        for (word in listOf("televisão", "controle remoto", "chromecast", "google tv", "ligar a tv", "volume da televisão")) {
            type("Buscar qualquer ajuste", word)
            assertTrue("'$word' finds ${texts()}", await { "Setas, OK, volume e ligar, na pulseira" in row() })
            tap("Limpar")
        }
        tap("TV pelo pulso")
        assertSees("Parear uma TV")
    }
}
