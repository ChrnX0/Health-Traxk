package club.touchtech.openmemeband.ui

import android.Manifest
import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.testing.FakeHealthConnectClient
import club.touchtech.openmemeband.health.HealthConnectAccess
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.health.OmronOwner
import club.touchtech.openmemeband.health.putOmron
import club.touchtech.openmemeband.protocol.omron.BodyReading
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.robolectric.Shadows.shadowOf

private val PAGE = Route.SettingsSub(SettingsPage.HEALTH_CONNECT)

/**
 * What the user allowed in Health Connect is known a moment after a page opens. Until then the page says neither that it is off nor what is
 * missing, and doesn't ask for what was allowed long ago. And no answer isn't said to be nothing allowed.
 */
class HealthConnectAnswersLaterTest : RealUse() {
    private object Later : PermissionController {
        var answer = CompletableDeferred<Set<String>>()
        var missing = false

        override suspend fun getGrantedPermissions() = answer.await()
        override suspend fun revokeAllPermissions() = Unit
    }

    private class Access(context: Context) : HealthConnectAccess(context) {
        private val client = FakeHealthConnectClient(context.packageName, permissionController = Later)

        override fun client() = client
        override fun availability() = if (Later.missing) HealthConnectExport.Availability.UNAVAILABLE else HealthConnectExport.Availability.AVAILABLE
        override fun has(feature: Int?) = true
    }

    @Before
    fun notYet() {
        Later.answer = CompletableDeferred()
        TourHealthConnect.turnOn(app)
    }

    @After
    fun nothingWaits() {
        Later.answer.complete(emptySet())
        Later.missing = false
    }

    private fun answers() = Later.answer.complete(HealthConnectExport.PERMISSIONS)

    @Test
    fun `its page says nothing of what is allowed before it knows`() {
        open(width = 384)
        go(PAGE)
        settle(500)
        for (early in listOf("Nada sai nem entra", "Permitir o que falta", "0 de", "Permissão desligada")) assertFalse(early, sees(early))
        answers()
        assertSees("Sincronizar agora")
        assertFalse(sees("Nada sai nem entra"))
        assertFalse(sees("Permitir o que falta"))
    }

    @Test
    fun `its row in Controle doesn't ask to be set up before it knows`() {
        open(width = 384)
        go(Tab.BAND)
        tap("Conexão e dados")
        assertSees("Conexão Saúde")
        settle(500)
        assertFalse(sees("toque para configurar"))
        answers()
        assertSees("Ativado · Nenhum envio ainda")
    }

    @Test
    fun `the page of an own device doesn't say that it can't send before it knows`() {
        val weighing = BodyReading(LocalDate.now().minusDays(1).atTime(7, 5), 80.4, fat = null, muscle = null, visceral = null, bmr = null, bmi = null, number = 1)
        app.features.health.store.putOmron(listOf(OmronRecord(0, byteArrayOf(0), weighing)), OmronOwner("5f1c09aa", 0), ZoneId.systemDefault())
        open(width = 384, height = 6_000)
        go(Route.Omron(OmronModel.SCALE))
        assertSees("Ao longo do tempo")
        settle(500)
        assertFalse(sees("Enviar à Conexão Saúde"))
        Later.answer.complete(HealthConnectExport.PERMISSIONS.filterNotTo(HashSet()) { it == HealthPermission.getWritePermission(WeightRecord::class) })
        assertSees("Falta permitir: Peso")
    }

    /** One of them said it in a card with the sign of what isn't offered, the other in grey words on the bare page. */
    @Test
    fun `both pages that need it say in one way that this phone doesn't have it`() {
        Later.missing = true
        open(width = 384)
        val said = listOf(PAGE, Route.SettingsSub(SettingsPage.COMPARE_SOURCES)).map { page ->
            go(page)
            assertExactly("A Conexão Saúde não está disponível neste celular")
            val text = parts().single { words(it) == "A Conexão Saúde não está disponível neste celular" && inWindow(it) }
            text.boundsInRoot.left to laid(words(text)).layoutInput.style.fontSize
        }
        assertEquals(said.first(), said.last())
    }

    @Test
    fun `comparing two sources doesn't ask for what was allowed`() {
        open(width = 384)
        go(Route.SettingsSub(SettingsPage.COMPARE_SOURCES))
        settle(500)
        assertFalse(sees("Escolha os tipos"))
        answers()
        assertSees("Dia")
        assertFalse(sees("Escolha os tipos"))
        assertFalse("it is Health Connect that is read, not the band", sees("Consultando a pulseira"))
    }

    @Test
    fun `the end of the setup doesn't ask again for what was allowed`() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        open(setup = true, width = 384)
        band.connect()
        settle(1500)
        type("Chave de autenticação", "00112233445566778899aabbccddeeff")
        tap("Salvar e conectar")
        band.connect()
        assertSees("Recursos opcionais")
        assertFalse("a finger quicker than the answer", nodes().any { "Conexão Saúde" in words(it) && SemanticsActions.OnClick in it.config })
        answers()
        assertSees("Envio ativo")
    }

    @Test
    fun `with no answer it says so, and asks again`() {
        Later.answer.completeExceptionally(IllegalStateException("its process died"))
        open(width = 384)
        go(PAGE)
        assertSees("A Conexão Saúde não respondeu")
        assertFalse(sees("Nada sai nem entra"))
        assertFalse(sees("Permitir o que falta"))
        Later.answer = CompletableDeferred(HealthConnectExport.PERMISSIONS)
        tap("Tentar de novo")
        assertSees("Sincronizar agora")
        assertFalse(sees("A Conexão Saúde não respondeu"))
    }

    companion object {
        @BeforeClass
        @JvmStatic
        fun answersLater() {
            HealthConnectAccess.replacement = { Access(it) }
        }
    }
}
