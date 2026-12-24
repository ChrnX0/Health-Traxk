package club.touchtech.openmemeband.ui

import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsActions
import club.touchtech.openmemeband.health.RecordingStore
import club.touchtech.openmemeband.ui.nav.Route
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.shadows.ShadowChoreographer

/** One night as the band recorded it: what its page says, and what can be done with it. */
class NightRecordingScreenTest : RealRecordings() {
    /** What follows [title], until the page has said [count] things. */
    private fun under(title: String, count: Int): List<String> {
        assertSees(title)
        return texts().dropWhile { it != title }.drop(1).take(count)
    }

    @Test
    fun `a tap on a night opens it, and it says how long the recording is`() {
        kept(ago = 1, blocks = 7)
        open()
        go(Route.NightRecordings)
        assertSees("Noites gravadas")
        val name = texts().first { it.startsWith("Noite de ") }
        tap("Noite de ")
        assertEquals(listOf("1h 10m", "23:40 – 07:30 · 84 kB"), under("Tempo gravado", 2))
        assertTrue("another name: ${nightNames()} on a page opened from $name", name.startsWith(nightNames().first()))
        assertFalse("a night with nothing wrong", sees("Pode faltar") || sees("cortada"))
    }

    @Test
    fun `it says for how much of the night each light saw the pulse`() {
        val night = kept(ago = 1, blocks = 2, seen = listOf(600, 450, 300))
        open()
        go(Route.NightRecording(night.key))
        assertEquals(listOf("Verde 100%", "Vermelha 75%", "Infravermelha 50%"), under("Quanto do tempo cada luz viu o pulso", 3))
    }

    @Test
    fun `a night without a single beat says so`() {
        val night = kept(ago = 1, seen = listOf(0, 0, 0))
        open()
        go(Route.NightRecording(night.key))
        assertSees("A pulseira não gravou nenhuma batida nesta noite.")
        assertFalse(sees("Infravermelha"))
    }

    @Test
    fun `a night that the band has not closed says that there may be more to come, until it comes`() {
        val night = kept(ago = 1, finished = false)
        open()
        go(Route.NightRecording(night.key))
        assertSees("Pode faltar o fim da noite")
        assertSees("10 min")
        kept(ago = 1, blocks = 2)
        assertGone("Pode faltar o fim da noite")
        assertSees("20 min")
    }

    @Test
    fun `a night the band never closed promises nothing`() {
        val night = kept(ago = 4, finished = false)
        RecordingStore.keep(app, night, at("07:30", 2, "07:30"))
        open()
        go(Route.NightRecording(night.key))
        assertSees("Pode faltar o fim da noite")
        assertSees("Um dia depois de você acordar, a pulseira ainda não tinha fechado esta gravação.")
        assertFalse(sees("próxima sincronização"))
    }

    @Test
    fun `a night cut before its end says so`() {
        val night = kept(ago = 1, blocks = 2, cut = 24_120)
        open()
        go(Route.NightRecording(night.key))
        assertSees("Gravação cortada antes do fim")
        assertFalse("the band did close it", sees("Pode faltar o fim da noite"))
    }

    @Test
    fun `a night of which only the first bytes came can still be exported and deleted`() {
        val night = kept(ago = 1, cut = 5)
        open()
        go(Route.NightRecording(night.key))
        assertSees("Gravação cortada antes do fim")
        assertSees("Exportar esta noite")
        assertSees("Excluir esta gravação")
    }

    @Test
    fun `it leads to the sleep of that night when there is one`() {
        val night = kept(ago = 2)
        slept(ago = 3)
        open()
        go(Route.NightRecording(night.key))
        assertSees("Tempo gravado")
        assertFalse("the sleep of another night", sees("Ver o sono desta noite"))
        // A sync can bring the sleep after the recording.
        slept(ago = 2)
        tap("Ver o sono desta noite")
        assertGone("Tempo gravado")
        assertTrue(await { nightNames().isNotEmpty() })
        val name = nightNames().first()
        back()
        assertSees("Tempo gravado")
        assertEquals(name, nightNames().first())
    }

    @Test
    fun `one night leaves the app in a file with its name`() {
        val night = kept(ago = 1)
        kept(ago = 2)
        open()
        go(Route.NightRecording(night.key))
        tap("Exportar esta noite")
        val folder = shared().single()
        assertEquals("health-traxk-night-$folder.zip", File(app.cacheDir, "shared").list()!!.single())
    }

    @Test
    fun `a night that can't be read is not exported as an empty file`() {
        val night = kept(ago = 1)
        open()
        go(Route.NightRecording(night.key))
        assertSees("Exportar esta noite")
        File(app.filesDir, "recordings/${night.key}.bin").delete()
        tap("Exportar esta noite")
        assertSees("Não foi possível exportar o arquivo.")
        assertEquals("half a file stays", emptyList<String>(), File(app.cacheDir, "shared").list().orEmpty().toList())
    }

    /** Pages come and go at once in the tests. From here on they slide, as on a phone. */
    private fun slidePages() {
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        app.contentResolver.notifyChange(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), null)
        runBlocking { app.features.update { it.copy(reduceMotion = false) } }
        settle(300)
    }

    @Test
    fun `a night is deleted for good, and only after a yes`() {
        val night = kept(ago = 1)
        val other = kept(ago = 3)
        open()
        slidePages()
        go(Route.NightRecordings)
        go(Route.NightRecording(night.key))
        tap("Excluir esta gravação")
        assertSees("Excluir a gravação desta noite? Ela não volta, nem da pulseira.")
        tap("Cancelar")
        assertEquals(listOf(night.key, other.key), nights())
        tap("Excluir esta gravação")
        find("Excluir", ::inFront) { SemanticsActions.OnClick in it.config }.config[SemanticsActions.OnClick].action?.invoke()
        // Frames come as time goes by. Otherwise one step of the clock runs the whole slide, and only its end can be seen.
        ShadowChoreographer.setPaused(true)
        val onTheWayOut = (1..10).map { texts().also { settle(60) } }
        ShadowChoreographer.setPaused(false)
        assertTrue("the page left at once", onTheWayOut.count { frame -> "Tempo gravado" in frame } > 3)
        assertSees("Gravação excluída.")
        assertSees("Noites gravadas")
        assertFalse("whoever deleted it is told that it is gone", onTheWayOut.flatten().any { "não está mais no celular" in it })
        assertEquals(listOf(other.key), nights())
        assertTrue("the band would bring it back", RecordingStore.isDeleted(app, night.id, night.band))
    }

    @Test
    fun `a night that could not be deleted isn't said to be`() {
        val night = kept(ago = 1)
        open()
        go(Route.NightRecording(night.key))
        tap("Excluir esta gravação")
        File(app.filesDir, "recordings/${night.key}.bin").delete()
        tap("Excluir")
        assertSees("Não foi possível excluir a gravação.")
        assertFalse(sees("Gravação excluída."))
    }

    @Test
    fun `a night that is not on the phone any more says so`() {
        val night = kept(ago = 1)
        open()
        go(Route.NightRecording(night.key))
        assertSees("Tempo gravado")
        RecordingStore.delete(app, listOf(night.key))
        assertSees("Esta gravação não está mais no celular.")
        assertFalse(sees("Exportar") || sees("Excluir") || sees("Tempo gravado"))
    }
}
