package club.touchtech.openmemeband.tv

import android.content.Context
import android.os.PowerManager
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.features.BandAppLink
import club.touchtech.openmemeband.protocol.features.BandApp
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.tv.SimulatedTv
import club.touchtech.openmemeband.protocol.tv.TvDial
import java.io.File
import java.net.ConnectException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The whole way, with only the TV and the band pretended: paired on the phone, commanded from the wrist. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class TvFeatureTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sala = SimulatedTv("TV da sala", "AA:BB:CC:DD:EE:01")
    private val band = FakeBandLink()
    private var barred: TvTrouble? = null
    private var dials = 0
    private var proofs = 0
    private val feature by lazy {
        val link = BandAppLink(band, scope, MutableStateFlow(listOf(BandApp(TvBandApp.APP, "TV", 1, true, byteArrayOf(1, 2)))))
        val nobody = object : TvSearch {
            override fun around(): Flow<List<FoundTv>> = flowOf(emptyList())
        }
        TvFeature(context, link, scope, proved = { proofs++ }, barred = { barred }, search = nobody) { host ->
            TvDial { port ->
                dials++
                if (host == HOST) sala.dial.connect(port) else throw ConnectException("nobody at $host")
            }
        }.also { wrist = { json -> link.onBand(Incoming.AppMessage(TvBandApp.APP, json.toByteArray())) } }
    }
    private lateinit var wrist: (String) -> Unit

    @Before
    fun clean() {
        SoftwareKeyStore.install()
        File(context.filesDir, "tvs.json").delete()
    }

    @After
    fun off() {
        scope.cancel()
        sala.close()
    }

    private fun until(there: () -> Boolean) = runBlocking { withTimeout(10_000) { while (!there()) delay(5) } }

    private fun told(kind: String): List<JSONObject> = band.sent.toList().map { it.decodeToString() }
        .mapNotNull { text -> text.indexOf("{\"t\"").takeIf { it >= 0 }?.let { JSONObject(text.substring(it, text.lastIndexOf('}') + 1)) } }
        .filter { it.getString("t") == kind }

    private fun pair() {
        feature.pairer.begin(FoundTv("Sala de estar", HOST, sala.mac))
        until { feature.pairer.state.value is Pairing.Code }
        feature.pairer.code(sala.code!!)
        until { feature.pairer.state.value is Pairing.Done }
    }

    @Test
    fun `paired on the phone, then commanded from the wrist`() {
        pair()
        until { feature.tvs.read().current?.keys?.size == 2 } // its second key too, with nobody at the wrist yet
        wrist("""{"t":"hello","v":1}""")
        until { told("tv").lastOrNull()?.optString("s") == "on" }
        assertEquals("Sala de estar", told("tv").last().getJSONArray("a").getString(0))
        wrist("""{"t":"key","k":"right","n":1,"a":1000}""")
        wrist("""{"t":"key","k":"ok","n":2,"a":1200}""")
        until { told("did").size == 2 }
        assertEquals(listOf(1 to "", 2 to ""), told("did").map { it.getInt("n") to it.optString("e") })
        until { sala.keys.size == 2 }
        assertEquals("right, then OK", listOf(22 to 3, 23 to 3), sala.keys.toList())
        assertEquals(2, proofs)
        assertTrue(feature.report().joinToString().contains("1 paired"))
    }

    @Test
    fun `a TV that forgot the phone says so on the wrist, and pairing again mends it`() {
        pair()
        sala.forgetPhones()
        wrist("""{"t":"hello","v":1}""")
        until { told("tv").lastOrNull()?.optString("s") == "pair" }
        pair()
        until { told("tv").last().optString("s") == "on" }
        assertEquals("the same TV, once", 1, feature.tvs.read().list.size)
    }

    @Test
    fun `nothing is dialled while something of the phone stands in the way`() {
        pair()
        until { feature.remote.state.value is RemoteState.Ready }
        feature.remote.rest()
        val before = dials
        barred = TvTrouble.PERMISSION
        wrist("""{"t":"key","k":"pow","n":1,"a":1000}""")
        until { told("did").isNotEmpty() }
        assertEquals("perm", told("did").single().getString("e"))
        assertEquals(before, dials)
    }

    @Test
    fun `the phone stays awake only while the remote is in hand`() {
        val lock = { shadowOf(context.getSystemService(PowerManager::class.java)).latestWakeLockHeld() }
        pair()
        wrist("""{"t":"hello","v":1}""")
        until { feature.remote.state.value is RemoteState.Ready }
        assertTrue(lock())
        feature.remote.rest()
        assertFalse(lock())
    }

    private fun org.robolectric.shadows.ShadowPowerManager.latestWakeLockHeld(): Boolean =
        org.robolectric.shadows.ShadowPowerManager.getLatestWakeLock()?.isHeld == true

    private companion object {
        const val HOST = "192.168.0.20"
    }
}
