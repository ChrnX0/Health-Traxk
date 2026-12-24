package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.features.Weather
import club.touchtech.openmemeband.ui.bandsettings.conditionName
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** What is read out for the drawing of the sky, from each code that the weather service may give (https://open-meteo.com/en/docs). */
class WeatherSkyTest {
    @Test
    fun `each sky is called what it is, and fog isn't taken for clouds`() {
        val skies = mapOf(
            R.string.weather_sky_clear to listOf(0),
            R.string.weather_sky_clouds to listOf(1, 2, 3),
            R.string.weather_sky_fog to listOf(45, 48),
            R.string.weather_sky_rain to listOf(51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82),
            R.string.weather_sky_snow to listOf(71, 73, 75, 77, 85, 86),
            R.string.weather_sky_thunder to listOf(95, 96, 99),
        )
        for ((name, codes) in skies) for (code in codes) assertEquals(name, conditionName(Weather.conditionFromWmo(code)), "code $code")
    }
}
