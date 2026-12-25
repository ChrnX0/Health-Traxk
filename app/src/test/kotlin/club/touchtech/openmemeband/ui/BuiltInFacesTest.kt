package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.data.BandFaces
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandListKeys
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.ui.nav.Route
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The faces that come with the band: what they are called here, and the way back of one that it hides. What the band does then was read in the
 * program of firmware 3.2.7 (docs/protocol/spec-watchfaces-apps.md §1.4). Nobody has seen a real one do it yet.
 */
class BuiltInFacesTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }

    private val all = BandFaces.ofFirmware327()
    private val porcelain = all.single { it.name == "瓷影" }
    private val leather = all.single { it.name == "皮革" }
    private val edition = all.last()

    private fun show(language: String = "pt-rBR", faces: List<SimulatedBand.Face> = all, fontScale: Float = 1f) {
        porcelain.current = true
        band.faces.clear()
        band.faces += faces
        open(language, fontScale = fontScale)
        band.connect()
        settle(1500)
        go(Route.FacesApps)
        assertTrue("the band's list never came", await { app.features.files.faces.value != null })
        // The seal of the styles would pass for the one that is looked for here.
        app.features.settingMemory.proved(BandListKeys.FACE_STYLE)
        settle(600)
    }

    @After
    fun forget() {
        band.disconnect()
        File(app.filesDir, "face-previews").deleteRecursively()
    }

    private fun job() = app.features.files.job.value

    private fun shown() = band.faces.filter { !it.hidden }.map { it.id }

    /** Opens what is out of the band's list. */
    private fun unfold() = tap("Mostradores escondidos")

    /** Asks for the only one that is hidden, and waits for how that goes. */
    private fun bringBack(): FileJob.Finished {
        unfold()
        tap("Trazer de volta")
        if (sees("Instalar o primeiro?")) tap("Instalar")
        assertTrue("${job()}", await { job() is FileJob.Finished })
        return job() as FileJob.Finished
    }

    // ---------------------------------------------------------------- What they are called

    /** The files of the band have only a Chinese name, or none that the band can tell in these languages. */
    @Test
    fun `each has a name in the language of the app`() {
        show()
        unfold()
        for (name in listOf("Porcelana", "Dados espelhados", "Multifuncional", "Parque dos sonhos", "Entalhe", "Bétula", "Tricô", "Couro", "Brilho")) assertSees(name)
        assertFalse("a Chinese name is left: ${texts().distinct()}", texts().any { text -> text.any { it in '\u4e00'..'\u9fff' } })
    }

    @Test
    fun `also in English`() {
        show("en")
        for (name in listOf("Porcelain", "Mirrored data", "Multifunction", "Dream park", "Engraved", "Birch", "Knit", "Leather")) assertSees(name)
    }

    /** The button then goes under the name, as in the list above, and the note takes the whole row. */
    @Test
    fun `with large text the button squeezes neither the name nor the note`() {
        all.single { it.id == "120917355454" }.hidden = true
        show(fontScale = 1.5f)
        unfold()
        assertEquals(listOf("Parque dos sonhos"), lines("Parque dos sonhos"))
        val note = lines("De uma edição especial da pulseira. Nas outras, ele se esconde de novo quando ela reinicia.")
        assertTrue("$note", note.size <= 4)
    }

    // ---------------------------------------------------------------- Back again

    @Test
    fun `one that was deleted is offered, and comes back`() {
        edition.hidden = false
        show()
        assertFalse("something is hidden already", sees("Mostradores escondidos"))
        tapBin(leather)
        assertSees("Dá para trazê-lo de volta nesta tela, mas nenhuma pulseira de verdade fez isso ainda.")
        tap("Excluir")
        assertTrue(await { leather.hidden })
        assertSees("Mostradores escondidos")
        assertEquals("Mostrador de volta: Couro", (bringBack() as? FileJob.Done)?.message ?: "${job()}")
        assertFalse(leather.hidden)
        assertTrue(leather in band.faces)
        assertTrue(leather.current)
        assertGone("Mostradores escondidos")
    }

    /** What goes to the band is a whole face, and the first one that this app ever made for it. */
    @Test
    fun `the first asks before, and what the band keeps comes over`() {
        leather.hidden = true
        edition.hidden = false
        show()
        val asked = band.commands.size
        unfold()
        assertSees("em teste")
        tap("Trazer de volta")
        assertSees("Nenhuma pulseira de verdade recebeu ainda um mostrador feito por este app.")
        assertFalse("4/4" in band.commands.drop(asked))
        tap("Instalar")
        assertTrue("${job()}", await { job() is FileJob.Done })
        val sent = band.commands.drop(asked)
        assertTrue("$sent", sent.indexOf("8/1") in 0 until sent.indexOf("4/4"))
        assertTrue(await { BandListKeys.FACE_BACK in app.features.settingMemory.records.value.proven })
    }

    @Test
    fun `once one came back nobody asks, and who deletes one hears that it can come back`() {
        leather.hidden = true
        edition.hidden = false
        show()
        app.features.settingMemory.proved(BandListKeys.FACE_BACK)
        unfold()
        assertGone("em teste")
        tap("Trazer de volta")
        assertFalse(sees("Instalar o primeiro?"))
        assertTrue("${job()}", await { job() is FileJob.Done })
        porcelain.current = true
        leather.current = false
        tapBin(leather)
        assertSees("Ele veio de fábrica, e dá para trazê-lo de volta nesta tela.")
    }

    /** Then the band keeps the file, which is only a plain clock. */
    @Test
    fun `a band that has another version of it gets its list back as it was`() {
        val newer = BandFaces.own(leather.id, "皮革", 2, version = 0x10002).also { it.hidden = true }
        edition.hidden = false
        show(faces = all - leather + newer)
        val before = shown()
        assertEquals("A pulseira tem outra versão deste mostrador, e não deu para trazê-lo de volta. A lista ficou como estava.", (bringBack() as FileJob.Failed).message)
        assertEquals(before, shown())
        assertTrue("${band.faces.map { it.id to it.current }}", porcelain.current)
        assertTrue("the plain clock stays", band.faces.all { it.builtIn })
        assertFalse(app.features.files.previews.faces.value.containsKey(leather.id))
        assertFalse(BandListKeys.FACE_BACK in app.features.settingMemory.records.value.proven)
    }

    /** Then the clock is in the list, where it isn't one of the band's own. */
    @Test
    fun `a plain clock that the band won't give up is told of, and goes like any other face`() {
        val newer = BandFaces.own(leather.id, "皮革", 2, version = 0x10002).also { it.hidden = true }
        edition.hidden = false
        show(faces = all - leather + newer)
        band.refuses += "4/2"
        assertEquals("A pulseira tem outra versão deste mostrador e guardou no lugar dele o relógio simples do app. Exclua esse relógio na lista.", (bringBack() as FileJob.Failed).message)
        band.refuses -= "4/2"
        // The page draws the band's last answers a moment after the work is over. Until then the clock is still the face in use.
        val own = { texts().count { it.startsWith("De fábrica") } }
        assertTrue("the clock is told as one of the band's own", await { own() == shown().size - 2 })
        tapBin(band.faces.single { it.name == "Relógio simples" })
        assertSees("Excluir o mostrador “Relógio simples” da pulseira?")
        assertFalse("the clock passes for a face of the band", sees("Ele veio de fábrica"))
        tap("Excluir")
        assertGone("Relógio simples")
        assertSees("Mostradores escondidos")
    }

    @Test
    fun `a band that takes the file and shows nothing is found out`() {
        leather.hidden = true
        edition.hidden = false
        show()
        band.looks.keeps = false
        assertEquals("A pulseira não guardou o mostrador", (bringBack() as FileJob.Failed).message)
        assertFalse(BandListKeys.FACE_BACK in app.features.settingMemory.records.value.proven)
    }

    // ---------------------------------------------------------------- Which are offered

    @Test
    fun `the one of an edition says that the band hides it again`() {
        show()
        unfold()
        assertSees("De uma edição especial da pulseira. Nas outras, ele se esconde de novo quando ela reinicia.")
    }

    /** Another version of its program may have come with others. */
    @Test
    fun `nothing is offered by a band whose faces the app doesn't know`() {
        band.firmware = "3.3.1"
        show()
        assertFalse(sees("Mostradores escondidos"))
        tapBin(leather)
        assertSees("o app ainda não consegue trazê-lo de volta")
    }

    /** Presses the bin of [face]. Each row has one, but that of the face in use. */
    private fun tapBin(face: SimulatedBand.Face) {
        val at = band.faces.filter { !it.hidden && !it.current }.indexOf(face)
        inFront().filter { it.config.getOrNull(SemanticsActions.OnClick) != null && words(it) == "Excluir" }[at].config[SemanticsActions.OnClick].action?.invoke()
        settle(600)
    }
}
