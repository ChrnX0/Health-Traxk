package club.touchtech.openmemeband.ui

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.OpenMeteo
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandListKeys
import club.touchtech.openmemeband.features.ThemeMode
import club.touchtech.openmemeband.features.WeatherPlace
import club.touchtech.openmemeband.features.withCity
import club.touchtech.openmemeband.features.withMainCity
import club.touchtech.openmemeband.ui.nav.Route
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.shadows.ShadowSystemClock

/** The weather on the wrist, in Controle and on its page: of the place chosen and of now, while the internet and the band come and go. */
class WeatherInUseTest : RealUse() {
    private val sky = OpenMeteo()
    private val wrist get() = band.weather
    private val here = WeatherPlace("São Paulo", -23.55, -46.63)
    private val there = WeatherPlace("Curitiba", -25.43, -49.27)
    private val beach = WeatherPlace("Recife", -8.05, -34.9)

    @Before
    fun askNobodyElse() {
        sky.answers(app.features.weather)
        sky[here] = 28
        sky[there] = 14
        sky[beach] = 31
    }

    private fun choose(place: WeatherPlace) = app.features.update { it.copy(weatherOn = true, weatherPlace = place) }

    /** Its place first in the list, and the degrees it shows there. */
    private fun assertWrist(place: String?, degrees: Int?) {
        fun has() = wrist.first?.name to wrist.first?.degrees
        await { has() == place to degrees }
        assertEquals("on the wrist. The app says ${app.bandManager.log.value.takeLast(20)}", place to degrees, has())
    }

    /** Every city it lists, in its order, and the degrees each shows. */
    private fun assertCities(vararg cities: Pair<String, Int>) {
        fun has() = wrist.cards.map { it.name to it.degrees }
        await { has() == cities.toList() }
        assertEquals("on the wrist. The app says ${app.bandManager.log.value.takeLast(20)}", cities.toList(), has())
    }

    private fun outOfReach() = assertTrue("the phone never noticed", await { app.bandManager.link.value !is LinkState.Connected })

    private fun openControle() {
        tap("Controle")
        if (row(ROW).isEmpty()) tap("O que ela leva")
    }

    @Test
    fun `the city left behind is gone from everywhere, with no internet to ask for the new one`() {
        use()
        choose(here)
        assertWrist("São Paulo", 28)
        openControle()
        assertRow(ROW, "São Paulo 28°")
        sky.down = true
        choose(there)
        assertWrist("Curitiba", null)
        assertRow(ROW, "Curitiba")
        assertFalse("degrees of another city: ${row(ROW)}", "28" in row(ROW))
        go(Route.WeatherMusic)
        assertSees("Curitiba Buscando o clima…")
    }

    @Test
    fun `the weather reaches the wrist soon after the internet is back`() {
        sky.down = true
        useAtRest()
        choose(here)
        assertTrue("never asked", await { here in app.features.weather.failedFor.value })
        sky.down = false
        settle(3_000)
        assertWrist("São Paulo", null)
        ShadowSystemClock.simulateDeepSleep(Duration.ofMinutes(6))
        assertWrist("São Paulo", 28)
    }

    @Test
    fun `weather sent as the band goes away is sent again as soon as it is back`() {
        use()
        choose(here)
        assertWrist("São Paulo", 28)
        go(Route.WeatherMusic)
        sky[here] = 31
        asItLeaves("weather now") { tap("Enviar agora") }
        assertWrist("São Paulo", 31)
    }

    /** "The band is disconnected" left out what comes next: it goes there by itself. */
    @Test
    fun `weather fetched with the band away is said to go to it later, and goes`() {
        use()
        choose(here)
        assertWrist("São Paulo", 28)
        go(Route.WeatherMusic)
        band.carryAway()
        outOfReach()
        sky[here] = 31
        tap("Enviar agora")
        assertSees("Clima atualizado aqui. Vai para a pulseira quando ela conectar.")
        assertWrist("São Paulo", 28)
        band.turnOn()
        assertWrist("São Paulo", 31)
    }

    @Test
    fun `weather that was switched off is gone from the wrist`() {
        use()
        choose(here)
        assertWrist("São Paulo", 28)
        app.features.update { it.copy(weatherOn = false) }
        assertWrist(null, null)
        choose(here)
        assertWrist("São Paulo", 28)
        band.carryAway()
        outOfReach()
        app.features.update { it.copy(weatherOn = false) }
        band.turnOn()
        connected()
        assertWrist(null, null)
    }

    @Test
    fun `the other cities follow the main one on the wrist, each with its own weather, as they come, change places and go`() {
        use()
        choose(here)
        assertWrist("São Paulo", 28)
        app.features.update { it.withCity(there).withCity(beach) }
        assertCities("São Paulo" to 28, "Curitiba" to 14, "Recife" to 31)
        app.features.update { it.copy(weatherCities = listOf(beach, there)) }
        assertCities("São Paulo" to 28, "Recife" to 31, "Curitiba" to 14)
        app.features.update { it.withMainCity(there) }
        assertCities("Curitiba" to 14, "Recife" to 31, "São Paulo" to 28)
        app.features.update { it.copy(weatherCities = it.weatherCities - beach) }
        assertCities("Curitiba" to 14, "São Paulo" to 28)
        app.features.update { it.copy(weatherOn = false) }
        assertCities()
    }

    @Test
    fun `it is proved to work once the band is seen with two cities, and not before`() {
        fun proven() = BandListKeys.CITIES in app.features.settingMemory.records.value.proven
        use()
        choose(here)
        assertWrist("São Paulo", 28)
        assertFalse(proven())
        app.features.update { it.withCity(there) }
        assertCities("São Paulo" to 28, "Curitiba" to 14)
        assertTrue(await { proven() })
    }

    @Test
    fun `degrees of hours ago aren't those of now`() {
        use()
        choose(here)
        assertWrist("São Paulo", 28)
        band.carryAway()
        outOfReach()
        leave()
        asleep(10)
        sky.down = true
        comeBack()
        openControle()
        assertRow(ROW, "São Paulo")
        assertFalse("of ten hours ago: ${row(ROW)}", "28" in row(ROW))
        go(Route.WeatherMusic)
        assertSees("São Paulo Buscando o clima…")
        assertGone("28°")
        // Nobody has to press anything, or bring the band back, for the page to have the weather again.
        sky[here] = 19
        sky.down = false
        leave()
        comeBack()
        assertSees("19°")
    }

    @Test
    fun `the hour that yesterday's weather came at has its day`() {
        use()
        choose(here)
        assertWrist("São Paulo", 28)
        go(Route.WeatherMusic)
        val of = "São Paulo · atualizado "
        fun came() = texts().firstOrNull { of in it }?.substringAfter(of).orEmpty()
        assertTrue("today's needs none: ${came()}", await { Regex("\\d\\d:\\d\\d.*").matches(came()) })
        sky.down = true
        leave()
        asleep(24)
        comeBack()
        assertTrue("it would pass for today's: '${came()}'", await { Regex("ontem, \\d\\d:\\d\\d.*").matches(came()) })
    }

    @Test
    fun `nothing is said to be sent with the weather off`() {
        use()
        choose(here)
        app.features.update { it.copy(weatherOn = false) }
        // Both are saved: seen between the two, the button is rightly on.
        assertTrue("never off", await { app.features.state.value.let { it.weatherPlace == here && !it.weatherOn } })
        go(Route.WeatherMusic)
        val send = find("Enviar agora") { it.config.getOrNull(SemanticsActions.OnClick) != null }
        assertTrue("it can be pressed, and would send nothing", send.config.getOrNull(SemanticsProperties.Disabled) != null)
        assertGone("Buscando o clima")
    }

    @Test
    fun `a failure is told of the city it happened with, and of no other`() {
        use()
        choose(here)
        assertWrist("São Paulo", 28)
        go(Route.WeatherMusic)
        sky.down = true
        choose(there)
        assertSees(FAILED)
        choose(here)
        assertSees("28°")
        assertGone(FAILED)
        choose(there)
        assertSees(FAILED)
        app.features.update { it.copy(weatherOn = false) }
        assertSees("Clima desativado")
        assertGone(FAILED)
    }

    /** The sun had the colour of a ground: cream on the green of the light theme, and brown on the mint of the dark one. */
    @Test
    fun `the picture of the weather has the ink of the figure beside it`() {
        use()
        choose(here)
        assertWrist("São Paulo", 28)
        for (theme in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
            app.features.update { it.copy(themeMode = theme) }
            go(Route.WeatherMusic)
            assertSees("28°")
            settle(600)
            val picture = parts().first { node -> node.config.getOrNull(SemanticsProperties.ContentDescription) != null && node.size.width == node.size.height && node.boundsInRoot.height > 50 * node.layoutInfo.density.density }
            val (drawn, ink) = screen() to colour("28°").toArgb()
            val box = picture.boundsInRoot
            val dots = (box.top.toInt() until box.bottom.toInt()).sumOf { y -> (box.left.toInt() until box.right.toInt()).count { x -> near(drawn.getPixel(x, y), ink) } }
            assertTrue("${words(picture)}, $theme: $dots of ${picture.size.width * picture.size.height} dots have the ink of the figure", dots > 100)
        }
    }

    private companion object {
        /** The row of Controle. */
        const val ROW = "Clima e música"
        const val FAILED = "A última atualização falhou"
    }
}
