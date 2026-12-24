package club.touchtech.openmemeband.features

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Which cities go to the wrist, in what order and under what name. */
class WeatherCitiesTest {
    private val saoPaulo = WeatherPlace("São Paulo, Brasil", -23.5475, -46.6361)
    private val curitiba = WeatherPlace("Curitiba, Paraná, Brasil", -25.4278, -49.2731)
    private val santos = WeatherPlace("Santos, São Paulo, Brasil", -23.9608, -46.3336)
    private val lisboa = WeatherPlace("Lisboa, Portugal", 38.7167, -9.1333)

    private fun phone(vararg others: WeatherPlace, main: WeatherPlace? = saoPaulo, follow: Boolean = false) =
        FeatureState(weatherOn = true, weatherPlace = main, weatherFollow = follow, weatherCities = others.toList())

    private fun FeatureState.names() = citiesOnBand().map { it.onBand.name }

    /** What a made-up city far from every other is called, and where it is. */
    private fun city(n: Int) = WeatherPlace("City $n", n * 5.0, n * 5.0)

    @Test
    fun `the main city comes first, and the others follow in the user's order`() {
        assertEquals(listOf(saoPaulo, lisboa, curitiba, santos), phone(lisboa, curitiba, santos).citiesOnBand().map { it.place })
    }

    @Test
    fun `there is none with the weather off, or before a main city is chosen`() {
        assertEquals(emptyList<WeatherCity>(), phone(curitiba).copy(weatherOn = false).citiesOnBand())
        assertEquals(emptyList<WeatherCity>(), phone(curitiba, main = null).citiesOnBand())
    }

    @Test
    fun `the band has room for ten, the main one included`() {
        val others = (1..12).map(::city)
        assertEquals(listOf(saoPaulo) + others.take(9), phone(*others.toTypedArray()).citiesOnBand().map { it.place })
    }

    @Test
    fun `on the wrist a city goes by the first part of its name`() {
        assertEquals(listOf("São Paulo", "Curitiba", "Lisboa"), phone(curitiba, lisboa).names())
    }

    @Test
    fun `two cities of one name are told apart by what comes next`() {
        val illinois = WeatherPlace("Springfield, Illinois, Estados Unidos", 39.80, -89.64)
        val missouri = WeatherPlace("Springfield, Missouri, Estados Unidos", 37.21, -93.29)
        assertEquals(listOf("Springfield, Illinois", "Lisboa", "Springfield, Missouri"), phone(lisboa, missouri, main = illinois).names())
    }

    @Test
    fun `a name with one part only stays as it is beside a longer one`() {
        assertEquals(listOf("Santos", "Santos, São Paulo"), phone(santos, main = WeatherPlace("Santos", 10.0, 10.0)).names())
    }

    @Test
    fun `cities whose names are the same to the end have the whole of them`() {
        val far = saoPaulo.copy(latitude = 10.0)
        assertEquals(listOf("São Paulo, Brasil", "São Paulo, Brasil"), phone(far).names())
    }

    @Test
    fun `a name differs from another by more than capital letters`() {
        assertEquals(listOf("SANTOS", "Santos, São Paulo"), phone(santos, main = WeatherPlace("SANTOS", 10.0, 10.0)).names())
    }

    @Test
    fun `a name fits in the 64 bytes the band keeps, without a letter cut in half`() {
        val name = phone(main = WeatherPlace("ã".repeat(40), 1.0, 1.0)).names().single()
        assertEquals("ã".repeat(30) + "…", name)
    }

    /** The band takes a city without a name for an empty place in its list. */
    @Test
    fun `no city goes without a name`() {
        assertEquals(listOf("?", "?"), phone(WeatherPlace(" , ", 9.0, 9.0), main = WeatherPlace("", 1.0, 1.0)).names())
    }

    @Test
    fun `the city the phone is in isn't there twice, and is back when the phone leaves it`() {
        val here = WeatherPlace("São Paulo, São Paulo, Brasil", -23.56, -46.72)
        assertEquals(listOf(here, curitiba), phone(saoPaulo, curitiba, main = here, follow = true).citiesOnBand().map { it.place })
        assertEquals(listOf(santos, saoPaulo, curitiba), phone(saoPaulo, curitiba, main = santos, follow = true).citiesOnBand().map { it.place })
    }

    @Test
    fun `the same city is one of the same name nearby`() {
        assertTrue(saoPaulo.sameCity(WeatherPlace("são paulo, São Paulo, Brasil", -23.70, -46.70)))
        assertFalse(saoPaulo.sameCity(WeatherPlace("São Paulo, Minas Gerais, Brasil", -20.0, -44.0)), "far away")
        assertFalse(saoPaulo.sameCity(WeatherPlace("Osasco, São Paulo, Brasil", -23.5325, -46.7917)), "of another name")
    }

    /** Where Android knows the names of no places, all are called the same. Under the same code, one would have the weather of the other. */
    @Test
    fun `two places of the same name have a code each`() {
        val here = WeatherPlace("Localização atual", -23.55, -46.63)
        fun code(place: WeatherPlace) = phone(main = place).citiesOnBand().single().onBand.code
        assertNotEquals(code(here), code(here.copy(latitude = -23.96)))
        assertNotEquals(code(here), code(here.copy(longitude = -46.33)))
    }

    /** It keeps the first name it was given for a code, whatever name comes later. */
    @Test
    fun `a city that changes its name on the wrist changes its code too`() {
        val missouri = WeatherPlace("Springfield, Missouri, Estados Unidos", 37.21, -93.29)
        val alone = phone(main = missouri).citiesOnBand().single().onBand
        val beside = phone(WeatherPlace("Springfield, Illinois, Estados Unidos", 39.80, -89.64), main = missouri).citiesOnBand().first().onBand
        assertNotEquals(alone.name, beside.name)
        assertNotEquals(alone.code, beside.code)
    }

    @Test
    fun `a code is ours, short enough for the band, and stays the same for the same city`() {
        val codes = phone(curitiba, santos, lisboa).citiesOnBand().map { it.onBand.code }
        assertEquals(4, codes.toSet().size)
        codes.forEach { assertTrue(it.startsWith("omb:") && it.length <= 32, it) }
        assertEquals(codes, phone(curitiba, santos, lisboa).citiesOnBand().map { it.onBand.code })
        assertEquals(codes[1], phone(curitiba, main = lisboa).citiesOnBand().last().onBand.code)
    }

    @Test
    fun `a city can be there once`() {
        assertTrue(phone(curitiba).hasCity(curitiba))
        assertTrue(phone(curitiba).hasCity(saoPaulo), "the main one")
        assertFalse(phone(curitiba).hasCity(santos))
        assertFalse(phone(curitiba, follow = true).hasCity(saoPaulo), "the phone may leave the city it is in")
    }

    @Test
    fun `a city goes to the end of the list, once and only if there is room`() {
        assertEquals(listOf(curitiba, santos), phone(curitiba).withCity(santos).weatherCities)
        assertEquals(listOf(curitiba), phone(curitiba).withCity(curitiba).weatherCities)
        val full = phone(*(1..9).map(::city).toTypedArray())
        assertEquals(full, full.withCity(santos))
        assertEquals(9, phone(*(1..8).map(::city).toTypedArray()).withCity(santos).weatherCities.size)
    }

    @Test
    fun `a city taken off by mistake goes back to its place, or to the end of a list that is shorter by then`() {
        assertEquals(listOf(curitiba, santos, lisboa), phone(curitiba, lisboa).withCity(santos, 1).weatherCities)
        assertEquals(listOf(curitiba, santos), phone(curitiba).withCity(santos, 3).weatherCities)
    }

    @Test
    fun `the cities go in the order they are put in, and one that came meanwhile goes last`() {
        assertEquals(listOf(lisboa, curitiba, santos), phone(curitiba, santos, lisboa).withOrder(listOf(lisboa, curitiba, santos)).weatherCities)
        assertEquals(listOf(lisboa, curitiba, santos), phone(curitiba, santos, lisboa).withOrder(listOf(lisboa, curitiba)).weatherCities)
    }

    @Test
    fun `an order doesn't bring back a city that is gone`() {
        assertEquals(listOf(lisboa, curitiba), phone(curitiba, lisboa).withOrder(listOf(lisboa, santos, curitiba)).weatherCities)
    }

    @Test
    fun `another of the cities made the main one changes places with the one that was`() {
        val now = phone(curitiba, santos, lisboa).withMainCity(santos)
        assertEquals(santos, now.weatherPlace)
        assertEquals(listOf(curitiba, saoPaulo, lisboa), now.weatherCities)
    }

    /** The phone's location was saved as the main city, and it is one of the others. */
    @Test
    fun `a main city that is one of the others too isn't there twice once another takes its place`() {
        val now = phone(santos, curitiba, saoPaulo).withMainCity(santos)
        assertEquals(santos, now.weatherPlace)
        assertEquals(listOf(curitiba, saoPaulo), now.weatherCities)
    }

    @Test
    fun `the city the phone was in isn't kept once another is the main one`() {
        val now = phone(curitiba, santos, follow = true).withMainCity(curitiba)
        assertEquals(curitiba, now.weatherPlace)
        assertFalse(now.weatherFollow)
        assertEquals(listOf(santos), now.weatherCities)
    }

    @Test
    fun `a new main city takes the place of the old one, which goes`() {
        val now = phone(curitiba).withMainCity(lisboa)
        assertEquals(lisboa, now.weatherPlace)
        assertEquals(listOf(curitiba), now.weatherCities)
    }

    @Test
    fun `choosing the main city turns the weather on`() {
        assertTrue(FeatureState().withMainCity(lisboa).weatherOn)
    }
}
