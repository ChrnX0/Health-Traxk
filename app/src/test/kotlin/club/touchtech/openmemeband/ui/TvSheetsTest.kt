package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.backup.PhoneMove
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.protocol.tv.SimulatedTv
import club.touchtech.openmemeband.tv.PretendHouse
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The steps of pairing a TV begin and end as every other sheet does. */
class TvSheetsTest : Sheets() {
    private val house = PretendHouse { PhoneMove.needsPermission(app) }

    @get:Rule
    internal val livesIn = LivesIn(house)

    @Before
    fun getTheKeys() {
        SoftwareKeyStore.install()
        SoftwareKeyStore.broken = false
    }

    @After
    fun moveOut() {
        leave()
        app.features.tv.pairer.stop()
        house.close()
    }

    @Test
    fun `the steps of pairing a TV are alike`() {
        house.put(SimulatedTv("Chromecast", "AA:BB:CC:DD:EE:20"), "192.168.0.20", "Sala de estar")
        used()
        sheet(Route.TvRemote, "Parear uma TV", once = "Sala de estar")
        sheet(Route.TvRemote, "Parear uma TV", "Digitar o endereço", foot = listOf("Continuar", "Procurar na rede", "Cancelar"))
        sheet(Route.TvRemote, "Parear uma TV", "Sala de estar", once = "Digite o código da TV")
        assertAlike()
    }
}
