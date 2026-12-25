package club.touchtech.openmemeband.ui

import android.Manifest
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.OpenMeteo
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.WeatherPlace
import club.touchtech.openmemeband.features.withCity
import club.touchtech.openmemeband.ui.nav.Route
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** The cities beside the main one: found, put in order and taken off on the weather page, and seen on the wrist as they are there. */
class WeatherCitiesScreenTest : RealUse() {
    private val sky = OpenMeteo()
    private val wrist get() = band.weather
    private val saoPaulo = WeatherPlace("São Paulo, Brasil", -23.55, -46.63)
    private val curitiba = WeatherPlace("Curitiba, Paraná, Brasil", -25.43, -49.27)
    private val recife = WeatherPlace("Recife, Pernambuco, Brasil", -8.05, -34.9)
    private val lisboa = WeatherPlace("Lisboa, Portugal", 38.72, -9.13)

    @Before
    fun askNobodyElse() {
        sky.answers(app.features.weather)
        sky[saoPaulo] = 28
        sky[curitiba] = 14
        sky[recife] = 31
        sky[lisboa] = 17
    }

    /** The page of someone whose main city is São Paulo, once the wrist has it and [others]. */
    private fun openPage(vararg others: WeatherPlace) {
        use()
        app.features.update { it.copy(weatherOn = true, weatherPlace = saoPaulo, weatherCities = others.toList()) }
        go(Route.WeatherMusic)
        assertSees("Outras cidades")
    }

    /** Every city on the wrist, in its order, and the degrees each shows there. */
    private fun assertWrist(vararg cities: Pair<String, Int>) {
        fun has() = wrist.cards.map { it.name to it.degrees }
        await { has() == cities.toList() }
        assertEquals("on the wrist. The app says ${app.bandManager.log.value.takeLast(20)}", cities.toList(), has())
    }

    /** What stands between the title of the cities and the row that adds one, from the top. */
    private fun section() = texts().dropWhile { it != "Outras cidades" }.drop(1).takeWhile { !it.startsWith("Adicionar cidade") }

    private fun assertSection(vararg says: String) {
        await { section() == says.toList() }
        assertEquals(says.toList(), section())
    }

    /** A city's row as it is when all is well, and its button. Every day has a highest of its own, and what the sky is like is read out for who can't see the drawing. */
    private fun row(name: String, degrees: Int): Array<String> {
        val sky = if (degrees < 15) "Chuva" else if (degrees < 25) "Nuvens" else "Céu limpo"
        return arrayOf("$name Máx. ${OpenMeteo.high(LocalDate.now())}° · mín. 5° $degrees° $sky", "Remover $name")
    }

    private fun search(typed: String) {
        type("", typed)
        tap("Buscar")
    }

    private fun button(name: String) = find(name) { it.config.getOrNull(SemanticsActions.OnClick) != null }

    private fun able(n: SemanticsNode) = n.config.getOrNull(SemanticsProperties.Disabled) == null

    /** A city's row, by what a screen reader can do with it. */
    private fun movable(action: String) = find("") { n -> n.config.getOrNull(SemanticsActions.CustomActions).orEmpty().any { it.label == action } }

    private fun move(action: String) {
        movable(action).config[SemanticsActions.CustomActions].first { it.label == action }.action()
        settle(300)
    }

    private fun ordersSent() = band.commands.count { it == "10/6" }

    private fun outOfReach() {
        band.carryAway()
        assertTrue("the phone never noticed", await { app.bandManager.link.value !is LinkState.Connected })
    }

    @Test
    fun `a city is searched for and added, with its weather here and on the wrist, and is proved to work by that`() {
        openPage()
        assertSection("em teste")
        assertTrue(words(button("Adicionar cidade")), "Cabem mais 9 na pulseira" in words(button("Adicionar cidade")))
        tap("Adicionar cidade")
        search("curi")
        tap("Curitiba, Paraná, Brasil")
        assertSection(*row("Curitiba", 14))
        assertWrist("São Paulo" to 28, "Curitiba" to 14)
        assertGone("Fechar painel")
        assertTrue(words(button("Adicionar cidade")), "Cabem mais 8 na pulseira" in words(button("Adicionar cidade")))
    }

    @Test
    fun `a search starts empty, and what isn't found is said`() {
        openPage()
        tap("Adicionar cidade")
        assertFalse(able(button("Buscar")))
        search("Atlântida")
        assertSees("Nenhum lugar encontrado.")
        assertTrue("it isn't read out", SemanticsProperties.LiveRegion in find("Nenhum lugar encontrado.") { true }.config)
        tap("Fechar painel")
        assertGone("Nenhum lugar encontrado.")
        tap("Adicionar cidade")
        assertGone("Nenhum lugar encontrado.")
        assertFalse(able(button("Buscar")))
    }

    @Test
    fun `a city that is there can't be added again, be it the main one or another`() {
        openPage(curitiba)
        tap("Adicionar cidade")
        for (city in listOf(curitiba, saoPaulo)) {
            search(city.name.take(4))
            val found = button(city.name)
            assertFalse(words(found), able(found))
            assertTrue(words(found), "Já está na lista" in words(found))
            tap("Limpar")
        }
    }

    @Test
    fun `a finger on the handle moves a city, and the wrist is told once it lets go`() {
        openPage(curitiba, recife, lisboa)
        assertWrist("São Paulo" to 28, "Curitiba" to 14, "Recife" to 31, "Lisboa" to 17)
        val before = ordersSent()
        // The handle leads the row, 16 dp in.
        val row = movable("Mover Lisboa para cima")
        finger(row, dy = -160f, on = row.boundsInRoot.centerLeft + Offset(36 * activity.resources.displayMetrics.density, 0f))
        assertSection(*row("Lisboa", 17), *row("Curitiba", 14), *row("Recife", 31))
        assertWrist("São Paulo" to 28, "Lisboa" to 17, "Curitiba" to 14, "Recife" to 31)
        assertEquals("orders sent for one move", 1, ordersSent() - before)
        assertEquals(listOf(lisboa, curitiba, recife), app.features.state.value.weatherCities)
    }

    @Test
    fun `a screen reader moves a city too`() {
        openPage(curitiba, recife, lisboa)
        move("Mover Recife para cima")
        move("Mover Curitiba para baixo")
        assertSection(*row("Recife", 31), *row("Lisboa", 17), *row("Curitiba", 14))
        assertWrist("São Paulo" to 28, "Recife" to 31, "Lisboa" to 17, "Curitiba" to 14)
    }

    @Test
    fun `a single city has nothing to be moved past`() {
        openPage(curitiba)
        assertSection(*row("Curitiba", 14))
        fun movable() = nodes().count { it.config.getOrNull(SemanticsActions.CustomActions).orEmpty().isNotEmpty() }
        assertEquals(0, movable())
        app.features.update { it.withCity(recife) }
        assertTrue("${texts()}", await { movable() == 2 })
    }

    @Test
    fun `two cities of the same name are told apart, here as on the wrist`() {
        val piaui = WeatherPlace("Bom Jesus, Piauí, Brasil", -9.07, -44.36).also { sky[it] = 33 }
        val gaucha = WeatherPlace("Bom Jesus, Rio Grande do Sul, Brasil", -28.67, -50.43).also { sky[it] = 9 }
        openPage(piaui, gaucha)
        assertSection(*row("Bom Jesus, Piauí", 33), *row("Bom Jesus, Rio Grande do Sul", 9))
        assertWrist("São Paulo" to 28, "Bom Jesus, Piauí" to 33, "Bom Jesus, Rio Grande do Sul" to 9)
        tap("Remover Bom Jesus, Piauí")
        assertSees("Bom Jesus, Piauí saiu da lista")
        assertSection(*row("Bom Jesus", 9))
        assertWrist("São Paulo" to 28, "Bom Jesus" to 9)
    }

    @Test
    fun `a city taken off by mistake comes back to its place`() {
        openPage(curitiba, recife, lisboa)
        tap("Remover Recife")
        assertSection(*row("Curitiba", 14), *row("Lisboa", 17))
        assertWrist("São Paulo" to 28, "Curitiba" to 14, "Lisboa" to 17)
        assertSees("Recife saiu da lista")
        tap("Desfazer")
        assertSection(*row("Curitiba", 14), *row("Recife", 31), *row("Lisboa", 17))
        assertWrist("São Paulo" to 28, "Curitiba" to 14, "Recife" to 31, "Lisboa" to 17)
    }

    @Test
    fun `a city that the band had no room for says so`() {
        wrist.room = 2
        openPage(curitiba, recife)
        assertSection("em teste", *row("Curitiba", 14), "Recife A pulseira não guardou esta cidade 31° Céu limpo", "Remover Recife")
        assertWrist("São Paulo" to 28, "Curitiba" to 14)
        assertNotEquals("nothing shows that something went wrong", colour("Máx. ${OpenMeteo.high(LocalDate.now())}° · mín. 5°"), colour("A pulseira não guardou esta cidade"))
        assertEquals("room is promised on a band that had none", "Adicionar cidade", words(button("Adicionar cidade")))
        tap("Remover Curitiba")
        assertSection(*row("Recife", 31))
        assertWrist("São Paulo" to 28, "Recife" to 31)
    }

    @Test
    fun `the tenth city is the last that can be added`() {
        val eight = (1..8).map { WeatherPlace("Cidade $it", it * 5.0, it * 5.0) }.onEach { sky[it] = 20 }
        openPage(*eight.toTypedArray())
        assertTrue(words(button("Adicionar cidade")), "Cabe mais 1 na pulseira" in words(button("Adicionar cidade")))
        tap("Adicionar cidade")
        search("reci")
        tap("Recife, Pernambuco, Brasil")
        assertTrue("${texts()}", await { "Cabem 10 na pulseira, contando a principal" in words(button("Adicionar cidade")) })
        assertFalse(able(button("Adicionar cidade")))
        assertWrist("São Paulo" to 28, *eight.map { it.name to 20 }.toTypedArray(), "Recife" to 31)
        tap("Remover Cidade 3")
        assertTrue(able(button("Adicionar cidade")))
    }

    @Test
    fun `one of the others becomes the main city, and changes places with it`() {
        openPage(curitiba, recife)
        tap("Cidade principal")
        assertTrue("the window isn't called what was tapped: ${texts()}", await { "Cidade principal" in texts() })
        tap("Curitiba, Paraná, Brasil")
        assertGone("Ou escolha uma cidade")
        assertSees("Curitiba, Paraná, Brasil · agora")
        assertSection(*row("São Paulo", 28), *row("Recife", 31))
        assertWrist("Curitiba" to 14, "São Paulo" to 28, "Recife" to 31)
    }

    @Test
    fun `a city found for the main one takes its place, even one of the others`() {
        openPage(curitiba, recife)
        tap("Cidade principal")
        search("lis")
        tap("Lisboa, Portugal")
        assertWrist("Lisboa" to 17, "Curitiba" to 14, "Recife" to 31)
        tap("Cidade principal")
        search("reci")
        tap("Recife, Pernambuco, Brasil")
        assertWrist("Recife" to 31, "Curitiba" to 14, "Lisboa" to 17)
    }

    @Test
    fun `the city the phone is in now stays on the list as the main one, and is not on the wrist twice`() {
        openPage(curitiba, recife)
        app.features.update { it.copy(weatherPlace = WeatherPlace("Curitiba, PR, Brasil", -25.44, -49.28).also { here -> sky[here] = 13 }, weatherFollow = true) }
        assertSection("Curitiba É a cidade principal agora", "Remover Curitiba", *row("Recife", 31))
        assertWrist("Curitiba" to 13, "Recife" to 31)
        // The very same place, saved once from where the phone was.
        app.features.update { it.copy(weatherPlace = curitiba) }
        assertWrist("Curitiba" to 14, "Recife" to 31)
        assertSection("Curitiba É a cidade principal agora", "Remover Curitiba", *row("Recife", 31))
    }

    @Test
    fun `while its weather is on the way a city says so, and one with no forecast has the weather of now alone`() {
        openPage()
        assertWrist("São Paulo" to 28)
        val answer = CountDownLatch(1)
        sky.knowsDays = false
        sky.onAsked = { answer.await(60, TimeUnit.SECONDS) }
        app.features.update { it.withCity(curitiba) }
        assertSection("Curitiba Buscando o clima…", "Remover Curitiba")
        answer.countDown()
        assertSection("Curitiba Sem previsão para hoje 14° Chuva", "Remover Curitiba")
    }

    @Test
    fun `with the band away the weather comes at once, and the cities go as it is back`() {
        openPage()
        assertWrist("São Paulo" to 28)
        outOfReach()
        tap("Adicionar cidade")
        search("curi")
        tap("Curitiba, Paraná, Brasil")
        assertSection("em teste", *row("Curitiba", 14))
        assertSees("A lista vai para a pulseira quando ela conectar.")
        band.turnOn()
        connected()
        assertWrist("São Paulo" to 28, "Curitiba" to 14)
        assertGone("A lista vai para a pulseira quando ela conectar.")
    }

    @Test
    fun `a main city chosen with the band away has its weather at once too`() {
        openPage()
        assertWrist("São Paulo" to 28)
        outOfReach()
        tap("Local")
        search("lis")
        tap("Lisboa, Portugal")
        assertSees("Lisboa, Portugal · agora")
        assertSees("17°")
        assertSees("Nuvens")
    }

    @Test
    fun `without internet nothing is found, and a city without weather says why`() {
        openPage(curitiba)
        assertSection(*row("Curitiba", 14))
        sky.down = true
        tap("Adicionar cidade")
        search("reci")
        assertSees("Não foi possível buscar. Verifique a internet e tente de novo.")
        tap("Fechar painel")
        app.features.update { it.withCity(recife) }
        assertSection(*row("Curitiba", 14), "Recife A última atualização falhou", "Remover Recife")
    }

    @Test
    fun `in Fahrenheit every city is, the ones beside the main one too`() {
        openPage(curitiba)
        app.features.update { it.copy(fahrenheit = true) }
        val high = OpenMeteo.high(LocalDate.now()) * 9 / 5.0 + 32
        assertSection("Curitiba Máx. ${Math.round(high)}° · mín. 41° 57° Chuva", "Remover Curitiba")
    }

    @Test
    fun `there are no others before a main city is chosen, or with the weather off`() {
        use()
        go(Route.WeatherMusic)
        assertSees("Clima na pulseira")
        assertGone("Outras cidades")
        app.features.update { it.copy(weatherOn = true, weatherCities = listOf(curitiba)) }
        assertSees("Cidade principal")
        assertGone("Outras cidades")
        app.features.update { it.copy(weatherPlace = saoPaulo) }
        assertSection(*row("Curitiba", 14))
        app.features.update { it.copy(weatherOn = false) }
        assertGone("Outras cidades")
        app.features.update { it.copy(weatherOn = true) }
        assertSection(*row("Curitiba", 14))
    }

    @Test
    fun `they are found in Controle, with their names or what is missing for there to be any`() {
        use()
        tap("Controle")
        type("Buscar qualquer ajuste", "várias cidades")
        fun row() = words(button("Outras cidades"))
        fun assertRow(says: String) {
            await { says in row() }
            assertTrue("not '$says' in ${row()}", says in row())
        }
        assertRow("em teste")
        assertRow("Clima desativado")
        app.features.update { it.copy(weatherOn = true) }
        assertRow("Escolha um lugar para ver o clima na pulseira")
        app.features.update { it.copy(weatherPlace = saoPaulo) }
        assertRow("Só a principal")
        app.features.update { it.copy(weatherCities = listOf(curitiba, recife)) }
        assertRow("Curitiba, Recife")
        tap("Outras cidades")
        assertSees("Adicionar cidade")
    }

    @Test
    fun `where the phone is, saved, changes places with the main city too`() {
        val here = WeatherPlace("Localização atual", -25.44, -49.28)
        sky[here] = 13
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        shadowOf(app.getSystemService(LocationManager::class.java)).setLastKnownLocation(
            LocationManager.NETWORK_PROVIDER,
            Location(LocationManager.NETWORK_PROVIDER).apply {
                latitude = -25.441
                longitude = -49.279
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            },
        )
        openPage(here, recife)
        tap("Cidade principal")
        tap("Usar minha localização")
        assertGone("Ou escolha uma cidade")
        assertSection(*row("São Paulo", 28), *row("Recife", 31))
        assertWrist("Localização atual" to 13, "São Paulo" to 28, "Recife" to 31)
    }

    @Test
    fun `the keyboard is out of the way of what was found`() {
        openPage()
        tap("Adicionar cidade")
        fun field() = find("") { it.config.getOrNull(SemanticsActions.SetText) != null }.config
        field()[SemanticsActions.OnClick].action!!()
        assertTrue("it never had the keyboard", await { field()[SemanticsProperties.Focused] })
        search("curi")
        assertSees("Curitiba, Paraná, Brasil")
        assertFalse(field()[SemanticsProperties.Focused])
    }

    @Test
    fun `every text of it is whole at any size, on a narrow phone, in both languages`() {
        val long = WeatherPlace("São José do Vale do Rio Preto, Rio de Janeiro, Brasil", -22.15, -42.92)
        val main = WeatherPlace("Vila Bela da Santíssima Trindade, Mato Grosso, Brasil", -15.01, -59.95)
        sky[long] = -12
        sky[main] = -11
        wrist.room = 2
        openPage(long, recife)
        app.features.update { it.copy(weatherPlace = main) }
        assertSees("A pulseira não guardou esta cidade")
        for ((language, add, search, close) in listOf(listOf("pt-rBR", "Adicionar cidade", "Buscar", "Fechar painel"), listOf("en", "Add city", "Search", "Close sheet"))) {
            for (fontScale in listOf(1f, 1.15f, 1.5f, 2f)) {
                dropScreen()
                open(language, height = 7000, fontScale = fontScale, width = 384)
                go(Route.WeatherMusic)
                assertSees("-12°")
                assertSees("-11°")
                assertEquals("$language at $fontScale", emptyList<String>(), badTexts() + unreadTexts())
                val ends = parts().map(::words).filter { "Máx." in it || "High" in it }.distinct().flatMap(::lines).map { it.substringAfterLast(' ') }
                assertEquals("a line of $ends ends before its number, $language at $fontScale", emptyList<String>(), ends.filter { it in listOf("Máx.", "mín.", "umidade", "High", "low", "humidity") })
                assertEquals(emptyList<String>(), unnamed())
                tap(add)
                type("", "são")
                tap(search)
                assertSees("São José do Vale do Rio Preto, Rio de Janeiro, Brasil")
                assertEquals("adding, $language at $fontScale", emptyList<String>(), badTexts() + unreadTexts())
                assertEquals(emptyList<String>(), unnamed())
                tap(close)
            }
        }
    }
}
