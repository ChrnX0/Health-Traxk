package club.touchtech.openmemeband.features

import android.app.Application
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.ui.band.findCities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant

/** World clock cities in the phone's language, and forecasts with holes in them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PlacesTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private fun names(query: String) = findCities(WorldCities.all(context), query).map { it.name }

    @Test
    @Config(qualifiers = "pt-rBR")
    fun `a city is found by its Portuguese and its English name`() {
        assertTrue("Lisboa" in names("lisboa"))
        assertTrue("Lisboa" in names("Lisbon"))
        assertTrue("Londres" in names("londres"))
        assertTrue("Nova York" in names("New York"))
        assertTrue("Cidade do México" in names("mexico"))
    }

    @Test
    @Config(qualifiers = "en-rUS")
    fun `in English the names stay as they are`() {
        assertTrue("Lisbon" in names("lisbon"))
        assertTrue("London" in names("london"))
    }

    @Test
    fun `a forecast with holes keeps what came before them`() {
        val hour = Instant.now().epochSecond / 3600 * 3600
        val json = JSONObject(
            """{"utc_offset_seconds":0,
            "current":{"weather_code":0,"temperature_2m":21.4,"relative_humidity_2m":null},
            "daily":{"weather_code":[0,3,null],"temperature_2m_max":[25.0,26.0,null],"temperature_2m_min":[15.0,16.0,null]},
            "hourly":{"time":[$hour,${hour + 3600},${hour + 7200}],"weather_code":[0,1,null],"temperature_2m":[21.0,22.0,null]}}""",
        )
        val feed = WeatherFeed(context, FakeBandLink(), CoroutineScope(Dispatchers.Unconfined), { FeatureState() }, {})
        val got = feed.parse(WeatherPlace("Lisboa", 38.7, -9.1), json, aqi = null)
        assertEquals(21, got.current.temperatureC)
        assertNull("no reading isn't zero", got.current.humidityPercent)
        assertEquals(2, got.daily.size)
        assertEquals(2, got.hourly.size)
    }
}
