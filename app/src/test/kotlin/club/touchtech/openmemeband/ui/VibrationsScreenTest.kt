package club.touchtech.openmemeband.ui

import android.content.res.Configuration
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.Answers
import club.touchtech.openmemeband.data.BandVibrations.Stored
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import java.util.Locale

/** The vibrations of the band: made on the phone, felt on the wrist, given to an alert, renamed, deleted and brought back. */
class VibrationsScreenTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }
    private val onBand get() = band.vibrations.stored.map { "$it" }

    private fun openVibrations(fontScale: Float = 1f) {
        open(fontScale = fontScale)
        band.connect()
        settle(1500)
        go(Route.Vibrations)
        assertSees("Chamada recebida")
    }

    /** A strong stretch of 200 ms, by touch as a screen reader does it. */
    private fun make(name: String) {
        tap("Criar ritmo")
        tap("Forte")
        type("Nome", name)
        tap("Salvar na pulseira")
        assertSees("Ritmo salvo na pulseira")
        assertGone("Testar na pulseira")
    }

    /** When the finger moves next. Not read from the clock of the test, which each frame drawn meanwhile puts forward by another 15 ms. */
    private var next = 0L

    /** Holds a finger on each zone in turn, sliding from one to the next, lifts it, and waits [rest]. All in milliseconds. */
    private fun hold(vararg zones: Pair<String, Long>, rest: Long = 0) {
        val nodes = zones.map { (label, _) -> find(label) { it.config.getOrNull(SemanticsActions.OnLongClick) != null } }
        val view = nodes.first().root as View
        if (next == 0L) next = SystemClock.uptimeMillis()
        val down = next
        fun send(action: Int, zone: Int) = nodes[zone].boundsInRoot.center.let { at ->
            val event = MotionEvent.obtain(down, next, action, at.x, at.y, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
        }
        fun pass(ms: Long) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
            next += ms
        }
        zones.forEachIndexed { i, (_, ms) ->
            send(if (i == 0) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_MOVE, i)
            pass(ms)
        }
        send(MotionEvent.ACTION_UP, zones.lastIndex)
        pass(rest)
    }

    private fun canTap(label: String) =
        find(label) { it.config.getOrNull(SemanticsActions.OnClick) != null }.config.getOrNull(SemanticsProperties.Disabled) == null

    @Test
    fun `a rhythm held with the finger is saved for the alert it was made for`() {
        openVibrations()
        tap("Chamada recebida")
        tap("Criar ritmo")
        hold("Forte" to 300, rest = 200)
        hold("Forte" to 500, "Fraca" to 250)
        type("Nome", "Corrida")
        tap("Salvar na pulseira")
        assertSees("Ritmo salvo na pulseira")
        assertEquals(listOf("1 Corrida +300/0 -200/0 +500/0 +250/2 for 1"), onBand)
        assertEquals(1, band.vibrations.uses[1])
        assertSees("Chamada recebida Corrida")
    }

    @Test
    fun `a rhythm made with taps is felt on the wrist before it is saved`() {
        openVibrations()
        tap("Criar ritmo")
        assertFalse("there is nothing to save", canTap("Salvar na pulseira"))
        assertFalse("there is nothing to feel", canTap("Testar na pulseira"))
        for (step in listOf("Forte", "Pausa", "Média", "Fraca", "Apagar o último")) tap(step)
        tap("Testar na pulseira")
        tap("Parar")
        assertTrue(await { band.vibrations.played.size == 2 })
        assertEquals(listOf("+200/0 -300/0 +200/1", "stop"), band.vibrations.played)
        assertFalse("it has no name", canTap("Salvar na pulseira"))
        type("Nome", "Passos")
        tap("Salvar na pulseira")
        assertSees("Ritmo salvo na pulseira")
        assertEquals(listOf("1 Passos +200/0 -300/0 +200/1 for 4"), onBand)
        assertTrue(band.vibrations.uses.values.all { it == 0 })
        assertSees("Passos Nenhum aviso usa")
    }

    @Test
    fun `two vibrations can't have the same name`() {
        band.vibrations.stored += Stored(4, "Corrida", "+500", 4)
        openVibrations()
        tap("Criar ritmo")
        tap("Forte")
        type("Nome", "corrida")
        assertSees("Já existe uma vibração com esse nome")
        assertFalse(canTap("Salvar na pulseira"))
        type("Nome", "Passos")
        assertGone("Já existe uma vibração com esse nome")
        assertTrue(canTap("Salvar na pulseira"))
    }

    @Test
    fun `starting over leaves nothing of the rhythm`() {
        openVibrations()
        tap("Criar ritmo")
        tap("Forte")
        assertSees("0,2 s de 10 s")
        tap("Recomeçar")
        assertGone("0,2 s de 10 s")
        assertFalse(canTap("Testar na pulseira"))
    }

    @Test
    fun `turning the phone keeps the rhythm and the name`() {
        openVibrations()
        tap("Criar ritmo")
        hold("Média" to 400)
        type("Nome", "Corrida")
        rotate()
        assertSees("Corrida")
        tap("Salvar na pulseira")
        assertSees("Ritmo salvo na pulseira")
        assertEquals(listOf("1 Corrida +400/1 for 4"), onBand)
    }

    @Test
    fun `a rhythm the band refuses stays on the screen to try again`() {
        openVibrations()
        tap("Criar ritmo")
        tap("Forte")
        type("Nome", "Corrida")
        band.writes = Answers.NO
        tap("Salvar na pulseira")
        assertSees("Vibração por tipo de aviso: a pulseira recusou a mudança")
        assertSees("0,2 s de 10 s")
        band.writes = Answers.YES
        tap("Tentar de novo")
        assertSees("Ritmo salvo na pulseira")
        assertEquals(listOf("1 Corrida +200 for 4"), onBand)
        assertGone("0,2 s de 10 s")
    }

    @Test
    fun `an alert goes from one vibration to another and back to the default`() {
        openVibrations()
        make("Corrida")
        tap("Alarme Padrão da pulseira")
        tap("Corrida")
        assertSees("Alarme Corrida")
        assertEquals(1, band.vibrations.uses[3])
        tap("Alarme Corrida")
        assertEquals("the one in use is ticked", listOf("Corrida"), nodes().filter { it.config.getOrNull(SemanticsProperties.Selected) == true }.map(::words))
        tap("Padrão da pulseira")
        assertSees("Alarme Padrão da pulseira")
        assertEquals(0, band.vibrations.uses[3])
    }

    @Test
    fun `an alert offers what the band itself has for it`() {
        openVibrations()
        tap("Alarme")
        assertSees("Bom dia")
        assertFalse("this one is for calls", sees("Latte gelado"))
        tap("Testar Bipe")
        assertTrue(await { band.vibrations.played.isNotEmpty() })
        assertEquals(listOf("3:251"), band.vibrations.played)
        tap("Bipe")
        assertSees("Alarme Bipe")
        assertEquals(251, band.vibrations.uses[3])
        assertTrue("the band's own isn't stored again", onBand.isEmpty())
    }

    @Test
    fun `a vibration gets another name and stays where it was used`() {
        openVibrations()
        make("Corrida")
        tap("Alarme Padrão da pulseira")
        tap("Corrida")
        assertSees("Alarme Corrida")
        tap("Corrida Alarme")
        tap("Renomear")
        assertFalse("it is still the same name", canTap("Salvar na pulseira"))
        type("Nome", "Corrida leve")
        tap("Salvar na pulseira")
        assertSees("Alarme Corrida leve")
        assertEquals(listOf("1 Corrida leve +200 for 4"), onBand)
        // It can still be felt: the phone kept the rhythm under the new name.
        tap("Corrida leve Alarme")
        tap("Testar")
        assertTrue(await { band.vibrations.played.isNotEmpty() })
        assertEquals(listOf("+200"), band.vibrations.played)
    }

    @Test
    fun `a deleted vibration comes back to the alerts that used it`() {
        openVibrations()
        make("Corrida")
        tap("Alarme Padrão da pulseira")
        tap("Corrida")
        assertSees("Alarme Corrida")
        tap("Corrida Alarme")
        tap("Excluir")
        assertSees("Voltam ao padrão da pulseira: Alarme")
        tap("Cancelar")
        assertEquals(1, onBand.size)
        tap("Excluir")
        tap("Excluir")
        assertSees("Vibração excluída")
        assertTrue(onBand.isEmpty())
        assertEquals(0, band.vibrations.uses[3])
        tap("Desfazer")
        assertSees("Alarme Corrida")
        assertEquals(listOf("1 Corrida +200 for 3"), onBand)
        assertEquals(1, band.vibrations.uses[3])
    }

    @Test
    fun `deleting one made elsewhere warns that it can't come back`() {
        band.vibrations.stored += Stored(4, "vibrate4", "+500", 4)
        openVibrations()
        tap("Vibração 4")
        tap("Excluir")
        assertSees("não dá para trazer de volta")
        tap("Excluir")
        assertSees("Vibração excluída")
        assertTrue(onBand.isEmpty())
        assertFalse(sees("Desfazer"))
    }

    @Test
    fun `a rhythm only the phone has goes to the band, or away`() {
        openVibrations()
        make("Corrida")
        make("Passos")
        back()
        // Another band, or this one after it was erased.
        band.vibrations.stored.clear()
        go(Route.Vibrations)
        assertSees("Passos Só no celular")
        tap("Corrida Só no celular")
        tap("Salvar na pulseira")
        assertSees("Corrida Nenhum aviso usa")
        assertEquals(listOf("1 Corrida +200 for 4"), onBand)
        tap("Passos Só no celular")
        tap("Excluir")
        tap("Excluir")
        assertGone("Passos Só no celular")
        tap("Desfazer")
        assertSees("Passos Só no celular")
    }

    @Test
    fun `a full band says so before anyone makes a rhythm`() {
        band.vibrations.room = 1
        band.vibrations.stored += Stored(4, "Corrida", "+500", 4)
        openVibrations()
        assertSees("1 de 1 na pulseira")
        tap("Criar ritmo")
        assertSees("A pulseira não tem espaço para outra vibração")
        assertFalse(sees("Testar na pulseira"))
    }

    @Test
    fun `the test seal goes once the band keeps a vibration`() {
        open()
        band.connect()
        settle(1500)
        tap("Controle")
        assertSees("Vibração por tipo de aviso em teste")
        tap("Vibração por tipo de aviso")
        make("Corrida")
        back()
        assertSees("Vibração por tipo de aviso")
        assertGone("Vibração por tipo de aviso em teste")
    }

    @Test
    fun `nothing is cut and everything has a name`() = lookAtEverything(1f)

    @Test
    fun `nothing is cut with large text either`() = lookAtEverything(1.5f)

    private fun lookAtEverything(fontScale: Float) {
        openVibrations(fontScale)
        fun look(where: String) = assertEquals(where, emptyList<String>(), cutTexts() + unnamed())
        make("Corrida")
        look("the list")
        tap("Alarme Padrão da pulseira")
        look("what an alert can use")
        tap("Corrida")
        assertSees("Alarme Corrida")
        tap("Corrida Alarme")
        look("a vibration")
        tap("Renomear")
        look("its name")
        tap("Cancelar")
        tap("Excluir")
        look("deleting it")
        tap("Cancelar")
        back()
        go(Route.Vibrations)
        tap("Criar ritmo")
        tap("Forte")
        look("the editor")
    }

    @Test
    fun `each of the band's own vibrations has a name`() {
        open()
        for (language in listOf("en", "pt-BR")) {
            val there = Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
            val names = app.createConfigurationContext(there).resources.getStringArray(R.array.vib_built_in)
            assertEquals("ids 255 down to 233, in $language", 23, names.filter { it.isNotBlank() }.toSet().size)
        }
    }
}
