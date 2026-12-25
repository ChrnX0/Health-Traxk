package club.touchtech.openmemeband.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.hardware.biometrics.BiometricManager
import android.net.Uri
import androidx.compose.material3.SnackbarDuration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.SharedToApp
import club.touchtech.openmemeband.data.Answers
import club.touchtech.openmemeband.data.SensitiveLock
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features.CodeImages
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.protocol.features.BandCodes
import club.touchtech.openmemeband.ui.band.AlarmsViewModel
import club.touchtech.openmemeband.ui.band.BandMessage
import club.touchtech.openmemeband.ui.band.FacesAppsViewModel
import club.touchtech.openmemeband.ui.band.TasksViewModel
import club.touchtech.openmemeband.ui.band.undoable
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBiometricManager
import org.robolectric.shadows.ShadowSystemClock

/**
 * What the app says is seen. An open sheet covers the bottom of the app, where messages show: behind it their time would run out with nobody
 * having read them. And what a page asked for may end after the person left it.
 */
class MessagesAreSeenTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }

    private fun openConnected(model: String = SimulatedBand.BAND_10) {
        open()
        band.connect(model = model)
        settle(1500)
    }

    /** Read without closing anything first. */
    private fun assertInFront(text: String) {
        val there = await { inFront().any { text in words(it) } }
        assertTrue("'$text' isn't in front: ${inFront().map(::words).filter { it.isNotEmpty() }.distinct()}", there)
    }

    private fun button(label: String): SemanticsNode = find(label, ::inFront) { it.config.getOrNull(SemanticsActions.OnClick) != null }

    /** The app says something of its own accord, such as how an export ended. */
    private fun tell(message: String) = ViewModelProvider(activity)[HealthViewModel::class.java].tell(message)

    /** Longer than a message stays, by the clock that its time goes by. */
    private fun aWhile() {
        settle(600)
        pass(Duration.ofSeconds(5))
    }

    /** The message whose turn it is. */
    private fun said() = ViewModelProvider(activity)[AppMessages::class.java].host.currentSnackbarData

    private fun closeSheet() = tap("Alça do painel")

    private fun codeWithTooMuch() {
        go(Route.QrCodes)
        tap("Adicionar código")
        tap("Texto")
        type("Texto", "a".repeat(600))
    }

    @Test
    fun `a code with too much in it says so on the sheet, clear of its buttons`() {
        open()
        codeWithTooMuch()
        val button = button("Salvar").boundsInRoot
        tap("Salvar")
        assertInFront("Este código tem conteúdo demais")
        assertTrue("the message is over the button", button("Fechar").boundsInRoot.bottom <= button.top)
        tap("Fechar")
        assertGone("Este código tem conteúdo demais")
        assertInFront("Novo código")
    }

    /** On a phone this sheet fills the window: what came in above the rest would push it down. */
    @Test
    fun `a message moves nothing on the sheet it shows on`() {
        open(height = 640, width = 384)
        codeWithTooMuch()
        val before = button("Salvar").positionInRoot
        tap("Salvar")
        assertInFront("Este código tem conteúdo demais")
        assertEquals(before, button("Salvar").positionInRoot)
    }

    @Test
    fun `a code found in a picture says on its sheet that there is no more room`() {
        repeat(BandCodes.MAX_CODES) { app.features.qrCodes.add("Código $it", "Texto do código $it", "QR_CODE") }
        open()
        SharedToApp.take(Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, ticket("um ingresso")))
        assertInFront("Código encontrado")
        tap("Salvar")
        assertInFront("A pulseira comporta até 30")
    }

    /** What the band answers comes when it comes: by then the person may be on another page, with a sheet over it. */
    @Test
    fun `a change the band refuses is told on the sheet open by then, and goes on below when it closes`() {
        openConnected(model = SimulatedBand.ANOTHER) // a Band 10 doesn't answer to the language
        go(Route.DisplayLock)
        band.writes = Answers.NO
        band.answerMs = 3_000
        tap("Idioma da pulseira")
        back()
        tap("Todas")
        assertInFront("Idioma da pulseira: a pulseira recusou")
        closeSheet()
        assertInFront("Idioma da pulseira: a pulseira recusou")
    }

    @Test
    fun `with a sheet over another, the one in front says it`() {
        open()
        go(Route.TrainingCalendar)
        tap("Planejar treino")
        tap("Esporte")
        assertInFront("Qual esporte?")
        tell("Exportação pronta")
        assertInFront("Exportação pronta")
        assertEquals("times it is said", 1, texts().count { "Exportação pronta" in it })
        closeSheet()
        assertInFront("Anotação")
        assertInFront("Exportação pronta")
        assertEquals("times it is said", 1, texts().count { "Exportação pronta" in it })
    }

    @Test
    fun `what was being said when a sheet opens is still there to be answered`() {
        open()
        go(Route.TrainingCalendar)
        tell("Exportação pronta")
        assertInFront("Exportação pronta")
        tap("Planejar treino")
        assertInFront("Exportação pronta")
    }

    /** An import and an export can both end while the person is in another app. */
    @Test
    fun `messages told while the app is away are all read, in turn`() {
        open()
        leave()
        tell("Importação pronta")
        tell("Exportação pronta")
        tell("Cópia pronta")
        aWhile()
        comeBack()
        assertInFront("Importação pronta")
        assertInFront("Exportação pronta")
        assertGone("Importação pronta")
        assertInFront("Cópia pronta")
    }

    /** Coming back to a locked app, it takes a while to put a finger on the reader. */
    @Test
    fun `what is told behind the lock is there after it`() {
        open()
        app.getSharedPreferences("sensitive_lock", Context.MODE_PRIVATE).edit().putBoolean("enabled", true).commit()
        Shadow.extract<ShadowBiometricManager>(app.getSystemService(BiometricManager::class.java)).setCanAuthenticate(true)
        try {
            SensitiveLock.onStop()
            ShadowSystemClock.advanceBy(Duration.ofMinutes(30))
            SensitiveLock.onStart(app)
            assertInFront("Dados de saúde bloqueados")
            tell("Importação pronta")
            aWhile()
        } finally {
            SensitiveLock.setEnabled(activity, false)
        }
        assertInFront("Importação pronta")
    }

    /** An alarm and a task, one after the other, and the phone goes into the pocket before the band has answered. */
    @Test
    fun `what two pages had to say while the app was away is read, all of it`() {
        openConnected()
        go(Route.Tasks)
        assertSees("Pagar a conta de luz")
        go(Route.Alarms)
        assertSees("06:30")
        leave()
        val alarms = ViewModelProvider(activity)[AlarmsViewModel::class.java]
        alarms.save(alarms.book.value!!.alarms.first())
        val tasks = ViewModelProvider(activity)[TasksViewModel::class.java]
        tasks.delete(tasks.book.value!!.tasks.first())
        assertTrue(await { band.tasks.isEmpty() })
        settle(1_000)
        comeBack()
        assertInFront("Alarme salvo na pulseira")
        assertInFront("Tarefa excluída")
        tap("Desfazer")
        assertTrue(await { band.tasks.size == 1 })
    }

    /** Waiting its turn, an "Undo" would come seconds after what it undoes. */
    @Test
    fun `what a page says takes the place of the message up, unless that one has a button or nobody saw it`() {
        open()
        fun upAfter(first: BandMessage, seen: Boolean): String? {
            val messages = AppMessages()
            messages.show(first, activity.resources)
            if (seen) messages.drawn = messages.host.currentSnackbarData
            messages.show(undoable(R.string.band_task_deleted) {}, activity.resources)
            settle(100)
            return messages.host.currentSnackbarData?.visuals?.message
        }
        assertEquals("Tarefa excluída", upAfter(BandMessage(R.string.band_alarm_saved), seen = true))
        assertEquals("Alarme salvo na pulseira", upAfter(BandMessage(R.string.band_alarm_saved), seen = false))
        assertEquals("Despertador mudado na pulseira", upAfter(undoable(R.string.day_alarm_moved) {}, seen = true))
    }

    /** Four seconds do for a couple of words, not for two sentences. */
    @Test
    fun `a message stays for as long as it takes to read`() {
        open()
        tell("Ajustes salvos")
        assertInFront("Ajustes salvos")
        assertEquals(SnackbarDuration.Short, said()?.visuals?.duration)
        tap("Fechar")
        tell(app.getString(R.string.band_dupes_failed))
        assertInFront(app.getString(R.string.band_dupes_failed))
        assertEquals(SnackbarDuration.Long, said()?.visuals?.duration)
    }

    /** Asks for the file of [row], and leaves the page while it is being written to a place that takes its time and in the end [answers]. */
    private fun leaveWhileSaving(row: String, answers: () -> OutputStream) {
        open()
        go(Route.SettingsSub(SettingsPage.DATA_BACKUPS))
        val file = Uri.parse("content://files/1")
        val gone = CountDownLatch(1)
        shadowOf(app.contentResolver).registerOutputStreamSupplier(file) {
            gone.await(30, TimeUnit.SECONDS)
            answers()
        }
        tap(row)
        shadowOf(activity).receiveResult(shadowOf(activity).nextStartedActivityForResult.intent, Activity.RESULT_OK, Intent().setData(file))
        settle(300)
        back()
        settle(300)
        gone.countDown()
    }

    /** A backup that was never made is the worst thing to keep quiet about. */
    @Test
    fun `a backup that fails says so also after its page was left`() {
        leaveWhileSaving("Criar backup") { throw IOException("no room left") }
        assertInFront("Não foi possível salvar o backup.")
    }

    @Test
    fun `settings saved to a file say so also after their page was left`() {
        leaveWhileSaving("Exportar só os ajustes") { ByteArrayOutputStream() }
        assertInFront("Ajustes salvos")
    }

    /** Its page closes as soon as the key is kept, before anybody could read what it had to say. */
    @Test
    fun `a band key says that it was kept on the page it goes back to`() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        openConnected()
        go(Route.Setup)
        type("Chave", "00112233445566778899aabbccddeeff")
        tap("Salvar e conectar")
        assertGone("Conectar à pulseira")
        settle(600)
        assertInFront("Chave salva. Conectando…")
    }

    /** An alarm that the person takes for off, and that the band kept on, rings at half past six. */
    @Test
    fun `an alarm the band refuses says so also after its page was left, and can be tried again there`() {
        openConnected()
        tap("Controle")
        go(Route.Alarms)
        assertSees("06:30")
        band.writes = Answers.NO
        band.answerMs = 2_000
        flip(0)
        back()
        assertGone("Todos os dias")
        assertInFront("Alarmes: a pulseira recusou a mudança")
        band.writes = Answers.YES
        band.answerMs = 40
        tap("Tentar de novo")
        assertTrue("the alarm is off", await { !band.alarmOn(1) })
    }

    /** A finger on the switch, and the phone into the pocket. */
    @Test
    fun `an alarm the band refuses while the app is away says so to who comes back`() {
        openConnected()
        go(Route.Alarms)
        assertSees("06:30")
        band.writes = Answers.NO
        band.answerMs = 1_500
        flip(0)
        leave()
        assertNull("it was told while the app was still in front", said())
        assertTrue(await { said() != null })
        aWhile()
        comeBack()
        assertInFront("Alarmes: a pulseira recusou a mudança")
    }

    private fun deleteTheTask() {
        openConnected()
        go(Route.Tasks)
        tap("Pagar a conta de luz")
        tap("Excluir")
        tap("Excluir")
        assertInFront("Tarefa excluída")
        assertEquals(0, band.tasks.size)
    }

    @Test
    fun `a deleted task can be brought back after its page was left`() {
        deleteTheTask()
        back()
        settle(600)
        tap("Desfazer")
        assertTrue(await { band.tasks.size == 1 })
    }

    @Test
    fun `a deleted task can be brought back after the phone was turned`() {
        deleteTheTask()
        rotate()
        tap("Desfazer")
        assertTrue(await { band.tasks.size == 1 })
    }

    // ---------------------------------------------------------------- What a face or an app of the band comes to

    private fun files() = ViewModelProvider(activity)[FacesAppsViewModel::class.java]

    private fun ended() = await { files().job.value is FileJob.Finished }

    /** Asks for the face in blue to be deleted. */
    private fun deleteTheFace() {
        go(Route.FacesApps)
        assertSees("Montanha azul")
        tap("Excluir")
        tap("Excluir")
    }

    /** A file that is no face, from a place that gives it only after [meanwhile]: sending a whole one to the band takes minutes. */
    private fun installSlowly(from: Route, meanwhile: () -> Unit) {
        val file = Uri.parse("content://files/2")
        val gone = CountDownLatch(1)
        shadowOf(app.contentResolver).registerInputStreamSupplier(file) {
            gone.await(30, TimeUnit.SECONDS)
            "not a face".byteInputStream()
        }
        files().installFace(file, from)
        settle(300)
        meanwhile()
        gone.countDown()
    }

    @Test
    fun `an install that fails says so also after its page was left`() {
        openConnected()
        go(Route.FacesApps)
        installSlowly(Route.FacesApps) { back() }
        assertInFront("Não foi possível instalar: ")
    }

    @Test
    fun `an install that fails says so on the sheet open by then`() {
        openConnected()
        go(Route.QrCodes)
        installSlowly(Route.QrCodes) { tap("Adicionar código") }
        assertInFront("Não foi possível instalar: ")
        closeSheet()
        go(Route.FacesApps)
        assertSees("Montanha azul")
    }

    @Test
    fun `a face that was deleted is told after its page was left`() {
        openConnected()
        band.answerMs = 2_000
        deleteTheFace()
        back()
        assertInFront("Mostrador excluído")
        go(Route.FacesApps)
        assertSees("Clássico")
        val over = await { said() == null }
        assertTrue("the message stays for good", over)
        assertFalse("told once more", sees("Mostrador excluído"))
    }

    /** The card that tells it is the first on the page, and the last face is far below. */
    @Test
    fun `a face the band won't delete says so to who is at the end of the page`() {
        repeat(12) { band.faces.add(0, SimulatedBand.Face("91$it", "Mostrador $it", current = false, removable = false)) }
        open(height = 640, width = 384)
        band.connect()
        settle(1500)
        go(Route.FacesApps)
        assertSees("Montanha azul")
        val page = nodes().single { SemanticsProperties.VerticalScrollAxisRange in it.config && SemanticsActions.ScrollBy in it.config }
        page.config[SemanticsActions.ScrollBy].action?.invoke(0f, 10_000f)
        settle(300)
        band.writes = Answers.NO
        tap("Excluir")
        tap("Excluir")
        assertInFront("Mostradores e apps: a pulseira não excluiu o mostrador")
    }

    /** What is left of the card in sight isn't what tells it. */
    @Test
    fun `a face the band won't delete says so to who sees only half of its card`() {
        open(height = 640, width = 384)
        // With only a few faces the page fits whole in the window, and doesn't scroll.
        repeat(12) { band.faces += SimulatedBand.Face("91$it", "Mostrador $it", current = false, removable = false) }
        band.connect()
        settle(1500)
        band.writes = Answers.NO
        band.answerMs = 4_000
        deleteTheFace()
        assertInFront("Excluindo o mostrador")
        val page = nodes().single { SemanticsProperties.VerticalScrollAxisRange in it.config && SemanticsActions.ScrollBy in it.config }
        val title = find("Excluindo o mostrador") { true }.boundsInRoot
        page.config[SemanticsActions.ScrollBy].action?.invoke(0f, title.center.y - page.boundsInRoot.top)
        settle(300)
        val left = find("Excluindo o mostrador") { true }.boundsInRoot
        assertTrue("its title isn't cut: $title, $left", left.height > 0 && left.height < title.height)
        assertInFront("Mostradores e apps: a pulseira não excluiu o mostrador")
    }

    /** Sent, and off to another app while it goes: what it came to is there on the way back, however long that takes. */
    @Test
    fun `a face the band won't delete says so to who comes back to the app later`() {
        openConnected()
        go(Route.FacesApps)
        assertSees("Montanha azul")
        band.writes = Answers.NO
        band.answerMs = 4_000
        deleteTheFace()
        leave()
        assertFalse("it ended while the app was still in front", files().job.value is FileJob.Finished)
        assertTrue(ended())
        aWhile()
        comeBack()
        assertInFront("a pulseira não excluiu o mostrador")
    }

    @Test
    fun `what the page tells by itself isn't said twice`() {
        openConnected()
        deleteTheFace()
        assertInFront("Mostrador excluído")
        settle(1_000)
        assertEquals("times it is said", 1, texts().count { "Mostrador excluído" in it })
        assertNull("it is the page that tells", said())
    }

    /** It is over before the page has drawn the card that tells it. */
    @Test
    fun `a file that is no face is told once, by the page`() {
        openConnected()
        go(Route.FacesApps)
        assertSees("Montanha azul")
        val file = Uri.parse("content://files/3")
        shadowOf(app.contentResolver).registerInputStream(file, "not a face".byteInputStream())
        files().installFace(file, Route.FacesApps)
        assertInFront("Não foi possível instalar")
        settle(1_000)
        assertNull("it is the page that tells", said())
    }

    /** A file in the cloud with no internet, or one erased meanwhile: the phone gives its reason in English, for programmers. */
    @Test
    fun `a file that the phone can't open is said in words of the app`() {
        openConnected()
        go(Route.FacesApps)
        assertSees("Montanha azul")
        val file = Uri.parse("content://files/4")
        shadowOf(app.contentResolver).registerInputStreamSupplier(file) { throw FileNotFoundException("open failed: ENOENT") }
        files().installFace(file, Route.FacesApps)
        assertInFront("Não foi possível instalar")
        assertInFront("Não foi possível abrir o arquivo")
        assertEquals("the phone's own words", emptyList<String>(), texts().filter { "ENOENT" in it || "Exception" in it })
    }

    /** A picture of [text] as a code, as a screenshot of a ticket has it. */
    private fun ticket(text: String): Uri {
        val code = CodeImages.encode(text, "QR_CODE").getOrThrow()
        val bits = BandCodes.bits(code.width, code.height, code.hex)
        val image = Bitmap.createBitmap(code.width * 10, code.height * 10, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image).apply { drawColor(Color.WHITE) }
        val black = Paint().apply { color = Color.BLACK }
        for (y in 0 until code.height) for (x in 0 until code.width) if (bits[x, y]) canvas.drawRect(x * 10f, y * 10f, x * 10f + 10, y * 10f + 10, black)
        val file = File(app.cacheDir, "ticket.png")
        file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return Uri.fromFile(file)
    }
}
