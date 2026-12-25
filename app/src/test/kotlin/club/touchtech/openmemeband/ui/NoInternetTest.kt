package club.touchtech.openmemeband.ui

import java.net.ConnectException
import java.net.URL
import org.junit.Assert.assertThrows
import org.junit.Test

/** What a server answers today is not for a test to depend on: on GitHub the real forecast once came in on a page that was to have none. */
class NoInternetTest : RealApp() {
    @Test
    fun `what the app asks of the internet is refused at once`() {
        assertThrows(ConnectException::class.java) { URL("https://api.open-meteo.com/v1/forecast").readText() }
    }
}
