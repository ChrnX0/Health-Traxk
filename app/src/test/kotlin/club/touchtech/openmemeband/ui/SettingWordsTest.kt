package club.touchtech.openmemeband.ui

import android.content.Context
import android.hardware.biometrics.BiometricManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.data.LinkError
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.SensitiveLock
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.protocol.features.BandCodes
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBiometricManager
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** Small things the settings said wrong, or did without asking. */
class SettingWordsTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }

    private fun openConnected() {
        open()
        band.connect()
        settle(1500)
    }

    @Test
    fun `the lock covers an open sheet too`() {
        openConnected()
        app.getSharedPreferences("sensitive_lock", Context.MODE_PRIVATE).edit().putBoolean("enabled", true).commit()
        Shadow.extract<ShadowBiometricManager>(app.getSystemService(BiometricManager::class.java)).setCanAuthenticate(true)
        try {
            go(Route.Tasks)
            tap("Pagar a conta de luz")
            assertSees("O que fazer")
            SensitiveLock.onStop()
            ShadowSystemClock.advanceBy(Duration.ofMinutes(30))
            SensitiveLock.onStart(app)
            assertSees("Dados de saúde bloqueados")
            val seen = texts()
            assertTrue("the sheet is in front of the lock", seen.indexOfFirst { "Dados de saúde bloqueados" in it } < seen.indexOfFirst { "O que fazer" in it }.let { if (it < 0) Int.MAX_VALUE else it })
        } finally {
            SensitiveLock.setEnabled(activity, false)
        }
    }

    private fun briefing(on: Boolean) = app.getSharedPreferences("sleep_briefing", Context.MODE_PRIVATE).edit().putBoolean("enabled", on).commit()

    @Test
    fun `a sleep summary that can't arrive isn't shown as on`() {
        open()
        briefing(true)
        go(Route.SettingsSub(SettingsPage.SLEEP_TRACKING))
        assertSees("Permita as notificações do Health-Traxk")
        briefing(false)
    }

    @Test
    fun `a name for the band shows only what fits there`() {
        open()
        go(Route.QrCodes)
        tap("Adicionar código")
        type("Nome na pulseira", "x".repeat(200))
        settle(400)
        val kept = nodes().mapNotNull { it.config.getOrNull(SemanticsProperties.EditableText)?.text }.filter { "xx" in it }
        assertEquals(listOf("x".repeat(BandCodes.NAME_MAX)), kept)
    }

    @Test
    fun `changes to alarms are in the history`() {
        openConnected()
        go(Route.Alarms)
        assertSees("06:30")
        flip(0)
        settle(1_500)
        go(Route.ControlHistory)
        assertSees("Alarmes")
        assertSees("Salvo")
    }

    @Test
    fun `only a shorter period asks before deleting`() {
        open()
        go(Route.SettingsSub(SettingsPage.RETENTION))
        tap("30 dias")
        assertSees("Apagar os itens mais antigos?")
        assertSees("Itens que sairiam agora: 0.")
    }

    @Test
    fun `going back to the first guidance asks and says it is done`() {
        open()
        go(Route.SettingsSub(SettingsPage.GUIDANCE))
        tap("Restaurar temas, frequência e tom")
        assertSees("Restaurar os temas, a frequência e o tom iniciais?")
        tap("Restaurar")
    }

    @Test
    fun `a task needs a title`() {
        openConnected()
        go(Route.Tasks)
        tap("Pagar a conta de luz")
        type("O que fazer", "")
        assertSees("Dê um título à tarefa para salvar")
    }

    @Test
    fun `the reasons that don't apply stay folded`() {
        openConnected()
        band.disconnect(LinkState.Failed(LinkError.NO_PERMISSION))
        settle(600)
        tap("Controle")
        tap("Por quê?")
        assertSees("Outros motivos de falha")
        assertFalse(sees("Chave incorreta"))
    }

    @Test
    fun `how often an app may vibrate is said in words that go together`() {
        openConnected()
        go(Route.AppRules("com.example.chat"))
        assertUnder("Vibrar no máximo uma vez a cada", "Sem limite")
        assertSees("Repetir Nunca")
        tap("Mais, Repetir")
        assertSees("Repetir 1 vez")
        assertSees("A cada 5 min")
    }

    @Test
    fun `the band's language is told without a parenthesis inside another`() {
        openConnected()
        go(Route.DisplayLock)
        assertSees("Igual ao celular: português (Brasil) · muda junto com ele")
    }

    @Test
    fun `with large text the alarm tile keeps its whole word`() {
        band.alarms.clear()
        open(fontScale = 1.29f)
        band.connect()
        settle(1_500)
        tap("Controle")
        assertSees("Desativado")
        assertEquals(emptyList<String>(), cutTexts().filter { "Desativ" in it })
    }
}
