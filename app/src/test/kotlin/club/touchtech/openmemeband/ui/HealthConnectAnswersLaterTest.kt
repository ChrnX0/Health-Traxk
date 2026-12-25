package club.touchtech.openmemeband.ui

import android.Manifest
import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.testing.FakeHealthConnectClient
import club.touchtech.openmemeband.health.HealthConnectAccess
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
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

        override suspend fun getGrantedPermissions() = answer.await()
        override suspend fun revokeAllPermissions() = Unit
    }

    private class Access(context: Context) : HealthConnectAccess(context) {
        private val client = FakeHealthConnectClient(context.packageName, permissionController = Later)

        override fun client() = client
        override fun availability() = HealthConnectExport.Availability.AVAILABLE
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
