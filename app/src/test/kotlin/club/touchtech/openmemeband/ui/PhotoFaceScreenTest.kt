package club.touchtech.openmemeband.ui

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.data.halves
import club.touchtech.openmemeband.data.inGallery
import club.touchtech.openmemeband.data.noRoomFor
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandListKeys
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.features.PhotoFaces
import club.touchtech.openmemeband.protocol.features.FaceClock
import club.touchtech.openmemeband.protocol.features.FaceExtra
import club.touchtech.openmemeband.protocol.features.FacePlace
import club.touchtech.openmemeband.protocol.features.PhotoTurns
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import java.io.File
import java.time.Duration
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** The page that makes a watch face of the person's own photos. */
class PhotoFaceScreenTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }
    private val made get() = app.features.photoFaces
    private val draft get() = made.draft.value!!

    @After
    fun forget() {
        band.disconnect()
        listOf("photo-face", "face-previews").forEach { File(app.filesDir, it).deleteRecursively() }
    }

    /** A photo in the gallery, with its left half in one colour and the right half in another. */
    private fun photo(left: Int, right: Int = left, width: Int = 1200, height: Int = 900) = inGallery(halves(left, right, width, height))

    /** Takes [chosen] in the phone's own list of photos, which [button] opens. Returns what the phone was asked for. */
    private fun choose(button: String, vararg chosen: Uri): Intent {
        tap(button)
        val asked = shadowOf(activity).nextStartedActivityForResult
        val answer = Intent().apply { clipData = ClipData.newRawUri("", chosen[0]).apply { chosen.drop(1).forEach { addItem(ClipData.Item(it)) } } }
        shadowOf(activity).receiveResult(asked.intent, Activity.RESULT_OK, answer)
        settle(600)
        return asked.intent
    }

    /** The page with photos that were chosen before. */
    private fun show(vararg chosen: Uri, connected: Boolean = false, height: Int = 1600) {
        open(height = height)
        if (connected) {
            band.connect()
            settle(1500)
        }
        runBlocking { assertEquals(0, made.add(chosen.asList()).pictures) }
        go(Route.PhotoFace)
        assertSees("Prévia da foto 1 de ${chosen.size}")
    }

    private fun preview() = nodes().last { words(it).startsWith("Prévia d") }

    /** The colour of the face at a place of the screen, from 0 to 1. */
    private fun colourAt(x: Double, y: Double): Int = picture(words(preview())).let { it.getPixel((it.width * x).toInt(), (it.height * y).toInt()) }

    private fun assertColour(expected: Int, x: Double = 0.5, y: Double = 0.3) {
        fun away() = colourAt(x, y).let { got -> listOf(16, 8, 0).maxOf { abs((expected shr it and 0xFF) - (got shr it and 0xFF)) } }
        assertTrue("%08x and not %08x".format(expected, colourAt(x, y)), await { away() <= 24 })
    }

    /** Fingers on the face, each from one place to another. */
    private fun fingers(vararg paths: Pair<Pair<Double, Double>, Pair<Double, Double>>) {
        val node = preview()
        val at = node.boundsInRoot
        val down = SystemClock.uptimeMillis()
        val ids = Array(paths.size) { MotionEvent.PointerProperties().apply { id = it; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        fun send(action: Int, count: Int, part: Double) {
            val coords = Array(count) { i ->
                val (from, to) = paths[i]
                MotionEvent.PointerCoords().apply {
                    x = (at.left + at.width * (from.first + (to.first - from.first) * part)).toFloat()
                    y = (at.top + at.height * (from.second + (to.second - from.second) * part)).toFloat()
                    pressure = 1f
                    size = 1f
                }
            }
            MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, count, ids, coords, 0, 0, 1f, 1f, 0, 0, 0, 0).let {
                (node.root as View).dispatchTouchEvent(it)
                it.recycle()
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        }
        fun pointer(action: Int, i: Int) = action or (i shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        send(MotionEvent.ACTION_DOWN, 1, 0.0)
        for (i in 1 until paths.size) send(pointer(MotionEvent.ACTION_POINTER_DOWN, i), i + 1, 0.0)
        for (step in 1..8) send(MotionEvent.ACTION_MOVE, paths.size, step / 8.0)
        for (i in paths.size - 1 downTo 1) send(pointer(MotionEvent.ACTION_POINTER_UP, i), i + 1, 1.0)
        send(MotionEvent.ACTION_UP, 1, 1.0)
        settle(400)
    }

    private fun job() = app.features.files.job.value

    private val ours get() = band.faces.singleOrNull { it.id == PhotoFaces.ID }

    private fun install() {
        tap("Pôr na pulseira")
        if (sees("Instalar")) tap("Instalar")
        assertTrue("${job()}", await { job() is FileJob.Done })
        settle(600)
    }

    // ---------------------------------------------------------------- The photos

    @Test
    fun `the photos come from the phone's own list and show on the face`() {
        open()
        go(Route.PhotoFace)
        assertSees("Prévia do mostrador, ainda sem foto")
        val asked = choose("Escolher fotos", photo(Color.RED), photo(Color.BLUE))
        assertEquals(MediaStore.ACTION_PICK_IMAGES, asked.action)
        assertEquals(10, asked.getIntExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 0))
        assertSees("2 de 10")
        assertSees("Prévia da foto 1 de 2")
        assertColour(Color.RED)
        tap("Foto 2 de 2")
        assertSees("Prévia da foto 2 de 2")
        assertColour(Color.BLUE)
        // Only as many more as there is room for, and the first of them is the one that shows.
        assertEquals(8, choose("Adicionar fotos", photo(Color.GREEN)).getIntExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 0))
        assertSees("Prévia da foto 3 de 3")
        assertColour(Color.GREEN)
    }

    /** It was as large as a button that stands on the page by itself. */
    @Test
    fun `the way to the first photos is a button like the others of a card`() {
        open()
        go(Route.PhotoFace)
        assertSees("Escolher fotos")
        val button = nodes().first { words(it) == "Escolher fotos" }
        assertEquals(36f, button.size.height / button.layoutInfo.density.density, 0.5f)
    }

    @Test
    fun `with one place left one photo is asked for, and with none left no more`() {
        show(*Array(9) { photo(Color.RED, width = 212, height = 520) })
        val asked = choose("Adicionar fotos", photo(Color.BLUE))
        assertFalse("more than one", asked.hasExtra(MediaStore.EXTRA_PICK_IMAGES_MAX))
        assertSees("10 de 10")
        assertGone("Adicionar fotos")
    }

    @Test
    fun `what can't be read is told, and the others come in`() {
        open()
        go(Route.PhotoFace)
        choose("Escolher fotos", photo(Color.RED), inGallery("no photo".toByteArray()), inGallery(ByteArray(0)))
        assertSees("2 fotos ficaram de fora")
        assertSees("1 de 10")
    }

    @Test
    fun `a photo that finds no room is told so, with the way to make some`() {
        open()
        go(Route.PhotoFace)
        noRoomFor(File(app.filesDir, "photo-face/next.tmp"))
        choose("Escolher fotos", photo(Color.RED))
        assertSees("Sem espaço no celular. 1 foto ficou de fora.")
        assertSees("Liberar espaço")
        assertSees("Escolher fotos")
    }

    @Test
    fun `photos change places and leave`() {
        show(photo(Color.RED), photo(Color.GREEN), photo(Color.BLUE))
        val (red, green, blue) = draft.photos
        tap("Passar para depois")
        assertEquals(listOf(green, red, blue), draft.photos)
        assertSees("Prévia da foto 2 de 3")
        assertColour(Color.RED)
        tap("Passar para antes")
        assertEquals(listOf(red, green, blue), draft.photos)
        assertTrue("the first can't go further", SemanticsProperties.Disabled in find("Passar para antes") { it.config.getOrNull(SemanticsActions.OnClick) != null }.config)
        tap("Tirar esta foto")
        assertEquals(listOf(green, blue), draft.photos)
        assertSees("Prévia da foto 1 de 2")
        assertColour(Color.GREEN)
        tap("Tirar esta foto")
        tap("Tirar esta foto")
        assertSees("Escolher fotos")
    }

    // ---------------------------------------------------------------- What is seen of a photo

    @Test
    fun `a finger frames the photo`() {
        show(photo(Color.RED, Color.BLUE))
        assertColour(Color.RED, x = 0.2)
        assertColour(Color.BLUE, x = 0.8)
        fingers((0.2 to 0.3) to (0.95 to 0.3))
        assertColour(Color.RED, x = 0.8)
        assertTrue("${draft.photos.single().crop}", draft.photos.single().crop.x < 0.45)
    }

    /** All of its height is seen already, so the finger is there for the page. */
    @Test
    fun `a finger that goes up over a photo with no more to show moves the page`() {
        show(photo(Color.RED, Color.BLUE), height = 640)
        val before = preview().boundsInRoot.center.y
        fingers((0.5 to 0.8) to (0.5 to 0.3))
        assertEquals(0.5, draft.photos.single().crop.y, 0.001)
        assertTrue("$before", nodes().none { words(it).startsWith("Prévia d") } || preview().boundsInRoot.center.y < before - 40)
    }

    @Test
    fun `two fingers bring it closer, and so do the buttons`() {
        show(photo(Color.RED, Color.BLUE))
        fun zoom() = draft.photos.single().crop.zoom
        fingers((0.4 to 0.5) to (0.25 to 0.4), (0.6 to 0.5) to (0.75 to 0.6))
        val pinched = zoom()
        assertTrue("$pinched", pinched > 1.5)
        tap("Aproximar")
        assertTrue("${zoom()}", zoom() > pinched)
        repeat(12) { if (zoom() > 1) tap("Afastar") }
        assertEquals(1.0, zoom(), 0.0)
        assertTrue("it is all there", SemanticsProperties.Disabled in find("Afastar") { it.config.getOrNull(SemanticsActions.OnClick) != null }.config)
    }

    /** Who uses a screen reader has no finger to drag with. */
    @Test
    fun `the photo can be framed without dragging`() {
        show(photo(Color.RED, Color.BLUE))
        val actions = preview().config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        actions.first { it.label == "Ver mais à esquerda" }.action()
        settle(400)
        assertTrue("${draft.photos.single().crop}", draft.photos.single().crop.x < 0.5)
        assertFalse("nothing more above", preview().config.getOrNull(SemanticsActions.CustomActions).orEmpty().any { it.label == "Ver mais acima" })
    }

    // ---------------------------------------------------------------- What goes on it

    @Test
    fun `the clock has a look, a place and a colour`() {
        show(photo(Color.BLACK))
        for (size in listOf("Médio", "Pequeno", "Grande")) tap(size)
        tap("No alto")
        tap("Amarelo")
        assertEquals(Triple(FaceClock.BIG, FacePlace.TOP, 0xFFFFE082.toInt()), draft.look.let { Triple(it.clock, it.place, it.colour) })
        assertTrue(draft.look.asleep)
        flip(0)
        assertFalse(draft.look.asleep)
    }

    @Test
    fun `the data are chosen one by one`() {
        show(photo(Color.BLACK))
        tap("Dados")
        tap("Bateria")
        tap("Frequência cardíaca")
        assertEquals(setOf(FaceExtra.DATE, FaceExtra.BATTERY, FaceExtra.HEART_RATE), draft.look.extras)
        tap("Data")
        assertEquals(setOf(FaceExtra.BATTERY, FaceExtra.HEART_RATE), draft.look.extras)
    }

    @Test
    fun `only more than one photo can take turns`() {
        show(photo(Color.RED))
        tap("Troca")
        assertSees("Com duas fotos ou mais")
        assertGone("Uma por dia")
        choose("Adicionar fotos", photo(Color.BLUE))
        tap("Uma por dia")
        assertEquals(PhotoTurns.DAILY, draft.look.turns)
        tap("Só quando eu trocar")
        assertEquals(PhotoTurns.BY_HAND, draft.look.turns)
    }

    // ---------------------------------------------------------------- To the band

    @Test
    fun `before the first one it says what can go wrong, and after it asks whether it is right`() {
        show(photo(Color.RED), connected = true)
        assertSees("em teste")
        tap("Pôr na pulseira")
        assertSees("escolha reiniciar")
        assertFalse("4/4" in band.commands)
        tap("Cancelar")
        assertEquals(FileJob.Idle, job())
        install()
        assertTrue(ours!!.current)
        assertSees("Mostrador instalado: Minhas fotos")
        assertSees("O mostrador apareceu certo na pulseira?")
        tap("Sim")
        assertGone("O mostrador apareceu certo na pulseira?")
        assertGone("em teste")
        assertTrue(BandListKeys.PHOTO_FACE in app.features.settingMemory.records.value.proven)
        // The next ones go without the warning.
        app.features.files.clearResult()
        tap("Pôr na pulseira")
        assertTrue("${job()}", await { job() is FileJob.Done })
    }

    @Test
    fun `one that isn't right gives its place back to the face from before`() {
        show(photo(Color.RED), connected = true)
        install()
        tap("Não, voltar ao anterior")
        assertTrue(await { band.faces.first { it.id == "101" }.current })
        assertGone("O mostrador apareceu certo na pulseira?")
        assertTrue(BandListKeys.PHOTO_FACE !in app.features.settingMemory.records.value.proven)
        assertSees("em teste")
    }

    @Test
    fun `the face from before is one tap away`() {
        show(photo(Color.RED), connected = true)
        app.features.settingMemory.proved(BandListKeys.PHOTO_FACE)
        assertGone("Voltar ao mostrador")
        install()
        tap("Voltar ao mostrador “Clássico”")
        assertTrue(await { band.faces.first { it.id == "101" }.current })
        assertGone("Voltar ao mostrador")
    }

    @Test
    fun `without the band the face is made all the same`() {
        show(photo(Color.RED), connected = true)
        band.disconnect()
        settle(500)
        tap("Grande")
        assertEquals(FaceClock.BIG, draft.look.clock)
        assertSees("O que você montou fica guardado")
        tap("Pôr na pulseira")
        assertEquals(FileJob.Idle, job())
        assertGone("escolha reiniciar")
    }

    // ---------------------------------------------------------------- The ways in

    @Test
    fun `the page of the faces leads there, also with the band away`() {
        open()
        go(Route.FacesApps)
        tap("Criar com minhas fotos")
        assertSees("Escolher fotos")
        back()
        band.connect()
        settle(1500)
        assertSees("Montanha azul")
        tap("Criar com minhas fotos")
        assertSees("Escolher fotos")
    }

    @Test
    fun `the search of Controle finds it`() {
        open()
        go(Tab.BAND)
        tap("Controle")
        type("Buscar qualquer ajuste", "papel de parede")
        assertSees("Mostrador com suas fotos")
        tap("Mostrador com suas fotos")
        assertSees("Escolher fotos")
    }
}
