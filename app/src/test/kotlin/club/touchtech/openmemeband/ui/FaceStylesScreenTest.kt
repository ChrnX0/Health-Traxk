package club.touchtech.openmemeband.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.data.Answers
import club.touchtech.openmemeband.data.FaceFiles
import club.touchtech.openmemeband.data.FaceFiles.Look
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.features.Picture
import club.touchtech.openmemeband.ui.band.FaceThumb
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** The look of a face, chosen on the phone. Whether it changed is only known by asking the band again. */
class FaceStylesScreenTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }

    /** Comes with the band, which only numbers its looks. */
    private val classic = face("120917355543", "Classic", List(8) { "样式${it + 1}" }, builtIn = true)

    /** Came in a file, with looks that have a name, a picture and colours to choose from. */
    private val hands = face("365001234", "Hands", listOf("Red", "Blue"))
    private val handsFile = FaceFiles.make("365001234", "Hands", Look("Red", RED, colours = 3), Look("Blue", BLUE, colours = 3))

    private fun face(id: String, name: String, styles: List<String>, builtIn: Boolean = false) = SimulatedBand.Face(
        id, name, current = true, removable = true, styles = styles, version = 3, builtIn = builtIn, slots = mutableMapOf("3" to "17", "4" to "18"), positions = 2,
    )

    private fun show(vararg faces: SimulatedBand.Face) {
        band.faces.clear()
        band.faces += faces
        open()
        band.connect()
        settle(1500)
        go(Route.FacesApps)
        assertSees(faces.first().name)
    }

    @After
    fun forget() {
        band.disconnect()
        pictures().deleteRecursively()
    }

    private fun pictures() = File(app.filesDir, "face-previews")

    /** What the phone keeps of [hands]. */
    private fun kept() = pictures().walk().filter { it.isFile && hands.id in it.name }.toList()

    /** The looks that are marked as the one in use. */
    private fun picked() = nodes().filter { it.config.getOrNull(SemanticsProperties.Selected) == true && it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton }.map(::words)

    private fun assertPicked(name: String) {
        val there = await { picked() == listOf(name) }
        assertTrue("$name isn't the one marked, but ${picked()}: ${texts().distinct().take(60)}", there)
    }

    /** Chooses [bytes] in the phone's own list of files. */
    private fun choose(bytes: ByteArray) {
        tap("Mostrador (.bin)")
        val file = Uri.parse("content://files/1")
        shadowOf(app.contentResolver).registerInputStreamSupplier(file) { bytes.inputStream() }
        val asked = shadowOf(activity).nextStartedActivityForResult
        shadowOf(activity).receiveResult(asked.intent, Activity.RESULT_OK, Intent().setData(file))
        settle(600)
        assertTrue("${job()}", await { job() is FileJob.Finished })
    }

    private fun job() = app.features.files.job.value

    private fun edits() = band.commands.count { it == "4/11" }

    // ---------------------------------------------------------------- Changing it

    @Test
    fun `a style picked on the phone is put on the wrist`() {
        show(classic)
        assertSees("Estilo 1 de 8")
        assertPicked("Estilo 1")
        tap("Estilo 5")
        assertPicked("Estilo 5")
        assertSees("Estilo 5 de 8")
        assertEquals(4, classic.style)
    }

    @Test
    fun `a band that says yes and keeps its style is found out`() {
        show(classic)
        band.writes = Answers.YES_BUT_KEEPS
        tap("Estilo 5")
        assertSees("A pulseira não trocou o estilo")
        assertPicked("Estilo 1")
        assertGone("Voltar ao estilo")
    }

    @Test
    fun `a band that won't change its style says so`() {
        show(classic)
        band.writes = Answers.NO
        tap("Estilo 5")
        assertSees("A pulseira não trocou o estilo")
        assertPicked("Estilo 1")
    }

    @Test
    fun `a band that doesn't answer isn't taken for one that changed`() {
        show(classic)
        band.writes = Answers.SILENCE
        tap("Estilo 5")
        assertSees("A pulseira não respondeu")
        assertPicked("Estilo 1")
    }

    @Test
    fun `the style from before the first try is one tap away`() {
        show(classic)
        classic.style = 2
        assertPicked("Estilo 3")
        tap("Estilo 5")
        assertPicked("Estilo 5")
        tap("Estilo 7")
        assertPicked("Estilo 7")
        tap("Voltar ao estilo 3")
        assertPicked("Estilo 3")
        assertGone("Voltar ao estilo")
        assertEquals(2, classic.style)
    }

    /** On another day nobody remembers what "back" is. */
    @Test
    fun `the way back stays when the phone is turned, and goes when the page is left`() {
        show(classic)
        tap("Estilo 5")
        assertSees("Voltar ao estilo 1")
        rotate()
        assertSees("Voltar ao estilo 1")
        back()
        go(Route.FacesApps)
        assertPicked("Estilo 5")
        assertFalse(sees("Voltar ao estilo"))
    }

    @Test
    fun `the style in use isn't asked for again`() {
        show(classic)
        tap("Estilo 1")
        settle(600)
        assertEquals(0, edits())
    }

    /** An edit that leaves them out would put them back as they came. */
    @Test
    fun `what else was chosen on the wrist stays as it is`() {
        show(hands)
        choose(handsFile)
        hands.slots["4"] = "21"
        hands.position = 1
        hands.colour = 2
        tap("Blue")
        assertPicked("Blue")
        assertEquals(mapOf("3" to "17", "4" to "21"), hands.slots.toMap())
        assertEquals("position", 1, hands.position)
        assertEquals("colour", 2, hands.colour)
    }

    @Test
    fun `a style changed on the wrist shows on the open page`() {
        show(classic)
        assertPicked("Estilo 1")
        classic.style = 6
        assertPicked("Estilo 7")
    }

    /** Nobody has seen a real band change its style when told to: the first time that one does takes the seal away. */
    @Test
    fun `it is being tested until the band shows the style that was asked for`() {
        show(classic)
        assertSees("em teste")
        band.writes = Answers.YES_BUT_KEEPS
        tap("Estilo 5")
        assertSees("A pulseira não trocou o estilo")
        assertSees("em teste")
        band.writes = Answers.YES
        tap("Estilo 5")
        assertPicked("Estilo 5")
        assertGone("em teste")
    }

    // ---------------------------------------------------------------- Which styles there are

    @Test
    fun `a face installed from a file has its styles at hand, by name and with their pictures`() {
        show(classic)
        choose(handsFile)
        assertPicked("Red")
        assertSees("Red · estilo 1 de 2")
        assertTrue("the picture of Blue isn't blue", await { mostly(picture("Blue")) == BLUE })
        tap("Blue")
        assertPicked("Blue")
        assertSees("Voltar ao estilo Red")
    }

    /** The band keeps what came before the link fell, and won't take that file from the start again. */
    @Test
    fun `a face whose sending was cut goes on from there`() {
        show(face("101", "Clássico", emptyList()))
        band.looks.atPart = { if (it == 6) band.disconnect() }
        choose(handsFile)
        assertEquals("O envio parou antes do fim. Tente de novo.", (job() as FileJob.Failed).message)
        val seen = CopyOnWriteArrayList<FileJob>()
        band.looks.atPart = { seen += job() }
        band.connect()
        choose(handsFile)
        assertEquals("Mostrador instalado: Hands", (job() as? FileJob.Done)?.message ?: "${job()}")
        val from = band.looks.starts.last()
        assertEquals(listOf(0, from), band.looks.starts)
        assertTrue("it began again", from > 20_000)
        val first = seen.first() as FileJob.Working
        assertEquals("Continuando de onde parou", first.step)
        assertEquals("the bar shows what is there already", 0.98f * from / handsFile.size, first.progress!!, 0.001f)
        assertTrue("the bar went back", seen.zipWithNext().all { (before, now) -> (now as FileJob.Working).progress!! >= (before as FileJob.Working).progress!! })
    }

    /** The face itself was welcome: this is what the band says when it hears of the file. */
    @Test
    fun `why the band doesn't take a file is told in words`() {
        show(classic)
        val said = listOf(1, 2, 3, 4, 5).associateWith { code ->
            band.looks.against = code
            choose(handsFile)
            (job() as FileJob.Failed).message
        }
        val busy = "A pulseira está ocupada. Tente de novo daqui a pouco."
        assertEquals(
            mapOf(1 to busy, 2 to busy, 3 to "Não há espaço na pulseira. Exclua alguns mostradores e tente de novo.", 4 to "A bateria da pulseira está fraca demais", 5 to "A pulseira recusou o envio (erro 5)"),
            said,
        )
    }

    @Test
    fun `the file of a face that is there already teaches the app its styles`() {
        show(hands, classic.also { it.current = false })
        assertEquals("styles before the file", emptyList<String>(), picked())
        choose(handsFile)
        assertEquals("the file went to the band again", 0, band.commands.count { it == "22/0" })
        assertPicked("Red")
    }

    @Test
    fun `a face whose styles the app doesn't know says how to choose one`() {
        show(hands)
        assertSees("na própria pulseira")
        assertEquals(emptyList<String>(), picked())
        choose(handsFile)
        assertGone("na própria pulseira")
    }

    @Test
    fun `a face that isn't in use only says how many styles it has`() {
        val unnamed = face("120917353510", "", List(6) { "样式${it + 1}" }, builtIn = true)
        show(hands, classic.also { it.current = false }, unnamed.also { it.current = false })
        assertSees("De fábrica · 8 estilos")
        assertSees("De fábrica · 6 estilos")
        assertEquals(emptyList<String>(), picked())
        tap("Usar")
        assertPicked("Estilo 1")
    }

    /** Another version of the band's program may call them something else: a name it doesn't know would put on the first one. */
    @Test
    fun `a face with styles by other names isn't offered the ones the app knows`() {
        show(face(classic.id, "Classic", List(8) { "look${it + 1}" }, builtIn = true))
        assertSees("na própria pulseira")
        assertEquals(emptyList<String>(), picked())
    }

    @Test
    fun `the styles are still known when the app opens again`() {
        show(hands)
        choose(handsFile)
        assertPicked("Red")
        app.features.files.previews.apply { styles.value.forEach { (id, _) -> assertEquals("365001234", id) } }
        val again = club.touchtech.openmemeband.features.FacePreviews(app, app.features.scope)
        assertTrue("${again.styles.value}", await { again.styles.value["365001234"]?.map { it.style.name } == listOf("Red", "Blue") })
        assertEquals("colours", listOf(3, 3), again.styles.value.getValue("365001234").map { it.style.colours.size })
        assertTrue("a picture is gone", again.styles.value.getValue("365001234").all { it.picture!!.file.exists() })
    }

    @Test
    fun `a face that was deleted leaves nothing behind`() {
        show(hands, classic)
        choose(handsFile)
        assertPicked("Red")
        assertTrue(kept().isNotEmpty())
        hands.current = false
        classic.current = true
        assertPicked("Estilo 1")
        tap("Excluir")
        tap("Excluir")
        assertGone("Hands")
        // The band's list comes before the files go.
        assertTrue("${kept()}", await { kept().isEmpty() })
    }

    /** The list may ask for a picture just as its face is deleted. */
    @Test
    fun `a picture that is gone by the time it is read is left out, and no file takes its place`() {
        open()
        pictures().mkdirs()
        val gone = Picture(File(pictures(), "${hands.id}.png"))
        activity.setContent { OpenMemeBandTheme(reduceMotion = true) { FaceThumb(gone, current = false, swatch = Omb.colors.surface, contentDescription = "Hands") } }
        settle(600)
        assertEquals(emptyList<File>(), kept())
    }

    // ---------------------------------------------------------------- What it looks like

    @Test
    fun `the picture of a face is that of the style in use, also on Controle`() {
        show(hands)
        choose(handsFile)
        assertTrue("not red", await { mostly(picture("Prévia de Hands")) == RED })
        hands.style = 1
        assertPicked("Blue")
        assertTrue("not blue", await { mostly(picture("Prévia de Hands")) == BLUE })
        go(Tab.BAND)
        assertSees("Mostradores e apps")
        val tile = nodes().last { "Mostradores e apps" in words(it) && "Hands" in words(it) }.let(::words)
        assertTrue("the tile on Controle has no blue", await { share(picture(tile), BLUE) > 0 })
        assertEquals("red on Controle", 0, share(picture(tile), RED))
    }

    /** A thicker edge in another green is easy to miss. */
    @Test
    fun `the style in use has a tick on it`() {
        show(classic)
        assertPicked("Estilo 1")
        assertTrue("no tick on the one in use", await { ticked("Estilo 1") })
        assertFalse("a tick on another", ticked("Estilo 2"))
        choose(handsFile)
        assertPicked("Red")
        assertTrue("no tick on a picture", await { ticked("Red") })
        assertFalse(ticked("Blue"))
    }

    /** In the lower part of the style's little band, below its number and away from its edges. */
    private fun ticked(style: String): Boolean {
        val all = picture(style)
        return share(Bitmap.createBitmap(all, all.width / 3, all.height * 2 / 3, all.width / 3, all.height / 5), colour("Em uso").toArgb()) > 0
    }

    /** The app can't carry the pictures of the band's own faces. */
    @Test
    fun `a style without a picture is painted in its colours, with its number`() {
        show(classic)
        val second = await { share(picture("Estilo 2"), PLUM) > 0 }
        assertTrue("style 2 isn't purple", second)
        assertTrue("nor orange", share(picture("Estilo 2"), ORANGE) > 0)
        assertEquals("style 1 is purple too", 0, share(picture("Estilo 1"), PLUM))
        assertTrue("no white number on the dark one", share(picture("Estilo 2"), Color.WHITE) > 0)
        assertTrue("no black number on the silver one", share(picture("Estilo 4"), Color.BLACK) > 0)
    }

    @Test
    fun `a face that came with the band looks like the style it has on, also on Controle`() {
        show(hands, classic.also { it.current = false })
        assertEquals("purple before", 0, share(screen(), PLUM))
        classic.style = 1
        assertTrue("its row isn't purple", await { share(screen(), PLUM) > 0 })
        classic.current = true
        hands.current = false
        go(Tab.BAND)
        assertSees("Mostradores e apps")
        assertTrue("the tile on Controle isn't purple", await { share(screen(), PLUM) > 0 })
    }

    private fun pixels(of: Bitmap) = IntArray(of.width * of.height).also { of.getPixels(it, 0, of.width, 0, 0, of.width, of.height) }

    /** The colour that most of [of] has. */
    private fun mostly(of: Bitmap) = pixels(of).groupBy { it }.maxBy { it.value.size }.key

    /** How many points of [of] have [colour]. */
    private fun share(of: Bitmap, colour: Int) = pixels(of).count { it == colour }

    // ---------------------------------------------------------------- Deleting one that came with the band

    /** It is only hidden there, and has no file on the phone to come back from. */
    @Test
    fun `who deletes a face that came with the band is warned that the app can't bring it back`() {
        show(hands, classic.also { it.current = false })
        tap("Excluir")
        assertSees("não consegue trazê-lo de volta")
        tap("Excluir")
        assertGone("Classic")
        assertTrue(classic.hidden)
    }

    @Test
    fun `a face that came in a file goes without that warning`() {
        show(classic, hands.also { it.current = false })
        tap("Excluir")
        assertSees("Excluir o mostrador")
        assertFalse(sees("não consegue trazê-lo de volta"))
    }

    private companion object {
        const val RED = 0xFFC02020.toInt()
        const val BLUE = 0xFF2040C0.toInt()

        /** What the second style of [classic] has most of, and what stands out on it. */
        const val PLUM = 0xFF2B1D2C.toInt()
        const val ORANGE = 0xFFA56655.toInt()
    }
}
