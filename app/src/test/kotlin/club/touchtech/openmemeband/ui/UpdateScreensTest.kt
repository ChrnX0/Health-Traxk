package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.storage.StorageManager
import android.provider.Settings
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.core.content.edit
import club.touchtech.openmemeband.MainActivity
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.data.FaceFiles
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.ui.components.ScreenClock
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.update.PretendReleases
import club.touchtech.openmemeband.update.ShadowAppInstaller
import club.touchtech.openmemeband.update.looksNow
import club.touchtech.openmemeband.updater
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** A newer version of the app, as who uses it meets it: on Hoje, on its page and after it is installed. JUnit 4, for Robolectric. */
class UpdateScreensTest : RealUse() {
    @get:Rule
    val github = PretendReleases()

    private val installer get() = ShadowAppInstaller.of(app)
    private val changes = arrayOf("A noite chega antes", "Um aviso novo", "Dois defeitos a menos")

    @Before
    fun aNewerVersion() {
        github.install(OURS)
        github.publish(NEWEST, *changes)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        mayInstall(true)
    }

    /** Whether Android lets the app install others, itself among them. */
    private fun mayInstall(on: Boolean) = shadowOf(app.packageManager).setCanRequestPackageInstalls(on)

    /** Opens the app some time after it heard of the newer version. */
    private fun openWithIt() {
        app.updater.looksNow()
        open()
        assertSees("Nova versão do app")
    }

    /** What was asked of GitHub since the last time, but for what the newest version is. */
    private fun downloads() = github.asked.filter { it != "update.json" }.also { github.asked.clear() }

    /** The times that the file was with Android already. */
    private var before = 0

    /** The file is with Android, which hasn't said a word yet, and the app waits for one. */
    private fun assertHandedOver() {
        assertSees("Instalando a nova versão")
        assertTrue("${installer.handed.keys}", await { ShadowAppInstaller.waits > before })
        before = ShadowAppInstaller.waits
        assertArrayEquals(github.files.entries.single { "%07x".format(NEWEST) in it.key }.value, installer.handed.values.single().file)
    }

    private fun says(status: Int, question: Intent? = null, unverified: Int? = null) {
        installer.says(status, question, unverified)
        settle(300)
    }

    /** The window of another app that opened since the last look. */
    private fun opened(): Intent? = shadowOf(activity).nextStartedActivity

    private fun page() = go(Route.SettingsSub(SettingsPage.UPDATES))

    private fun assertOffered() {
        assertSees("Atualizar")
        assertGone("Instalando a nova versão")
        assertGone("Não deu para atualizar")
    }

    // ---------------------------------------------------------------- Hoje

    @Test
    fun `one tap on what Hoje offers brings the new version and hands it to Android`() {
        openWithIt()
        assertSees("A noite chega antes")
        assertSees("E mais 2 mudanças")
        github.stuckAt = 40_000
        tap("Atualizar")
        assertSees("Baixando a nova versão")
        assertSees("40% de 100 kB")
        github.stuckAt = null
        assertHandedOver()
        assertGone("Cancelar o download")
    }

    @Test
    fun `the older Hoje offers it too`() {
        runBlocking { app.features.update { it.copy(todayClassic = true) } }
        openWithIt()
        assertSees("E mais 2 mudanças")
        tap("Atualizar")
        assertHandedOver()
    }

    @Test
    fun `a download can be given up, and goes on from there`() {
        openWithIt()
        github.stuckAt = 40_000
        tap("Atualizar")
        assertSees("40% de 100 kB")
        tap("Cancelar o download")
        assertOffered()
        assertSees("A noite chega antes")
        github.stuckAt = null
        downloads()
        tap("Atualizar")
        assertHandedOver()
        assertEquals(listOf("Health-Traxk-debug.apk from 40000"), downloads())
    }

    @Test
    fun `put away, it is on its page only, until there is another`() {
        openWithIt()
        tap("Ocultar até a próxima versão")
        assertGone("Nova versão do app")
        leave()
        comeBack()
        assertFalse("it came back: ${texts()}", sees("Nova versão do app"))
        page()
        assertSees("Versão 100290")
        assertSees("Atualizar")
        back()
        leave()
        github.publish(NEWEST + 1, "Outra mudança")
        app.updater.looksNow()
        comeBack()
        assertSees("Nova versão do app")
        assertSees("Outra mudança")
    }

    /** Hoje is a long page, and the percent changes a hundred times. */
    @OptIn(InternalComposeTracingApi::class)
    @Test
    fun `a new percent doesn't do the whole page again`() {
        val made = CopyOnWriteArrayList<String>()
        val rest = listOf("NewTodayTab", "Drawn").map { "club.touchtech.openmemeband.ui.today.$it (" }
        fun madeAgain() = rest.filter { name -> made.any { it.startsWith(name) } }
        Composer.setTracer(object : CompositionTracer {
            override fun isTraceInProgress() = true
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) { made += info }
            override fun traceEventEnd() = Unit
        })
        // It is done again at each new minute as well.
        val now = System.currentTimeMillis()
        ScreenClock.millis = { now }
        try {
            openWithIt()
            tap(app.getString(R.string.line_open_day))
            assertTrue("the page and its ribbon go by other names: ${madeAgain()}", await { madeAgain() == rest })
            github.stuckAt = 10_000
            tap("Atualizar")
            assertSees("10% de 100 kB")
            waitForReaders()
            for (percent in listOf(30, 50, 70)) {
                made.clear()
                github.stuckAt = percent * 1_000L
                assertSees("$percent% de 100 kB")
                assertEquals("at $percent%", emptyList<String>(), madeAgain())
            }
        } finally {
            Composer.setTracer(null)
            ScreenClock.millis = System::currentTimeMillis
            github.stuckAt = null
        }
        assertHandedOver()
    }

    // ---------------------------------------------------------------- What Android wants to know

    @Test
    fun `Android's permission is asked for first, and whoever comes back with it needs no second tap`() {
        mayInstall(false)
        openWithIt()
        tap("Atualizar")
        assertSees("Permitir a instalação de atualizações")
        tap("Agora não")
        assertGone("Permitir a instalação de atualizações")
        assertNull(opened())
        tap("Atualizar")
        tap("Abrir configurações")
        val settings = opened()
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, settings?.action)
        assertEquals("package:${app.packageName}", settings?.dataString)
        leave()
        comeBack()
        assertOffered()
        assertEquals("without it nothing is brought", emptyList<String>(), downloads())
        tap("Atualizar")
        tap("Abrir configurações")
        leave()
        mayInstall(true)
        comeBack()
        assertHandedOver()
    }

    /** Some versions of Android close an app whose permissions change. */
    @Test
    fun `it goes on by itself also when Android closed the app meanwhile`() {
        mayInstall(false)
        openWithIt()
        tap("Atualizar")
        tap("Abrir configurações")
        openAgainFrom(RouteRequest.intent(app), away = { mayInstall(true) })
        assertHandedOver()
    }

    @Test
    fun `what Android asks is opened over the app once, and a no leaves the offer there`() {
        openWithIt()
        tap("Atualizar")
        assertHandedOver()
        val question = Intent("android.content.pm.action.CONFIRM_INSTALL")
        says(PackageInstaller.STATUS_PENDING_USER_ACTION, question)
        assertEquals(question.action, opened()?.action)
        leave()
        says(PackageInstaller.STATUS_FAILURE_ABORTED)
        comeBack()
        assertOffered()
        assertNull(opened())
        // And it can be wanted after all.
        tap("Atualizar")
        assertHandedOver()
    }

    // ---------------------------------------------------------------- What can go wrong

    private fun assertFails(why: String) {
        assertSees("Não deu para atualizar")
        assertSees(why)
    }

    @Test
    fun `without internet it says so, and tries again on a tap`() {
        openWithIt()
        github.away = true
        tap("Atualizar")
        assertFails("O GitHub não respondeu. Confira a internet do celular.")
        github.away = false
        tap("Tentar de novo")
        assertHandedOver()
    }

    @Test
    fun `without room it leads to where some is made, and offers the update to who comes back`() {
        openWithIt()
        installer.full = true
        tap("Atualizar")
        assertFails("O celular está sem espaço. Libere um pouco e tente de novo.")
        page()
        assertSees("O celular está sem espaço. Libere um pouco e tente de novo.")
        tap("Liberar espaço")
        assertEquals(StorageManager.ACTION_MANAGE_STORAGE, opened()?.action)
        back()
        tap("Liberar espaço")
        assertEquals(StorageManager.ACTION_MANAGE_STORAGE, opened()?.action)
        leave()
        installer.full = false
        comeBack()
        assertOffered()
        tap("Atualizar")
        assertHandedOver()
    }

    @Test
    fun `another file than the one published isn't installed`() {
        github.publish(NEWEST, *changes, sum = "0f".repeat(32))
        openWithIt()
        tap("Atualizar")
        assertFails("O que chegou não é o arquivo publicado. Ele foi apagado.")
        assertTrue(installer.handed.isEmpty())
        github.publish(NEWEST, *changes)
        tap("Tentar de novo")
        assertHandedOver()
    }

    /** The way it was done until now goes on working, for whoever Android says no to. */
    @Test
    fun `when Android says no, the page has the way by the browser`() {
        openWithIt()
        tap("Atualizar")
        assertHandedOver()
        says(PackageInstaller.STATUS_FAILURE_BLOCKED)
        assertFails("O Android não deixou o app instalar")
        // The card opens its page.
        tap("Não deu para atualizar")
        assertSees("Versão 100290")
        tap("Baixar pelo navegador")
        assertInBrowser()
        tap("Tentar de novo")
        assertHandedOver()
    }

    private fun assertInBrowser() {
        val shown = opened()
        assertEquals(Intent.ACTION_VIEW, shown?.action)
        assertEquals("https://github.com/ChrnX0/Health-Traxk/releases/download/debug-%07x/Health-Traxk-debug.apk".format(NEWEST), shown?.dataString)
    }

    @Test
    fun `when Android can't tell who makes the app, the browser is the way`() {
        openWithIt()
        tap("Atualizar")
        assertHandedOver()
        says(PackageInstaller.STATUS_FAILURE_ABORTED, unverified = PackageInstaller.DEVELOPER_VERIFICATION_FAILED_REASON_UNKNOWN)
        assertFails("O Android não conseguiu confirmar quem faz o app. Tente baixar pelo navegador.")
        tap("Baixar pelo navegador")
        assertInBrowser()
    }

    // ---------------------------------------------------------------- What it would cut short

    @Test
    fun `a workout is let go on to its end`() {
        app.updater.looksNow()
        useAtRest()
        band.startWorkout(STRENGTH, SimulatedBand.Telling.NUMBERS)
        assertTrue("${app.features.health.gps.state.value}", await { app.features.health.gps.state.value.running })
        tap("Atualizar")
        assertSees("Há um treino em andamento. Atualize quando ele terminar.")
        page()
        assertSees("Há um treino em andamento. Atualize quando ele terminar.")
        back()
        assertEquals(emptyList<String>(), downloads())
        band.finishWorkout()
        assertGone("Há um treino em andamento. Atualize quando ele terminar.")
        assertOffered()
        assertEquals("nobody tapped again", emptyList<String>(), downloads())
        tap("Atualizar")
        assertHandedOver()
    }

    @Test
    fun `so is a face on its way to the band`() {
        app.updater.looksNow()
        useAtRest()
        band.looks.installMs = 8_000
        val file = Uri.parse("content://files/hands")
        shadowOf(app.contentResolver).registerInputStream(file, FaceFiles.make("365001234", "Ponteiros", FaceFiles.Look("Dourado", 0xFFC0A020.toInt())).inputStream())
        app.features.files.installFace(file)
        assertTrue(await { app.features.files.busy })
        tap("Atualizar")
        assertSees("Há um arquivo indo para a pulseira. Atualize quando ele chegar.")
        assertTrue("${app.features.files.job.value}", await { !app.features.files.busy })
        assertOffered()
        assertEquals(emptyList<String>(), downloads())
    }

    // ---------------------------------------------------------------- Its page

    @Test
    fun `its page tells which version is installed, looks for a newer one and says what that changes`() {
        github.publish(OURS)
        open()
        page()
        assertSees("Health-Traxk 100283")
        assertSees("Ainda não procurou uma mais nova")
        tap("Procurar")
        assertSees("É a mais nova. Última procura: ")
        github.away = true
        tap("Procurar")
        assertSees("O GitHub não respondeu. Confira a internet do celular.")
        github.away = false
        github.publish(NEWEST, *changes)
        tap("Procurar")
        assertSees("Há uma mais nova. Última procura: ")
        assertSees("Versão 100290")
        assertSees("100 kB para baixar")
        changes.forEach { assertSees(it) }
        github.stuckAt = 60_000
        tap("Atualizar")
        assertSees("60% de 100 kB")
        tap("Cancelar")
        assertOffered()
        back()
        assertSees("Nova versão do app")
        go(Tab.BAND)
        tap("O aplicativo")
        assertRow("Atualizações", "Versão 100290 disponível")
    }

    @Test
    fun `of a hundred changes the newest are listed, and how many more there are`() {
        github.publish(NEWEST, *Array(100) { "Mudança ${it + 1}" })
        openWithIt()
        assertSees("E mais 99 mudanças")
        page()
        assertSees("Mudança 20")
        assertSees("E mais 80 mudanças")
        assertFalse(sees("Mudança 21"))
    }

    /** With more than ten versions a day the list is longer than the screen. */
    @Test
    fun `what there is to press stands over the list of changes`() {
        github.publish(NEWEST, *Array(30) { "Mudança ${it + 1}" })
        app.updater.looksNow()
        open(height = 640)
        page()
        assertSees("Mudança 1")
        assertOnScreen("Atualizar")
        github.stuckAt = 40_000
        tap("Atualizar")
        assertSees("40% de 100 kB")
        assertOnScreen("40% de 100 kB")
        assertOnScreen("Cancelar")
        tap("Cancelar")
        assertOffered()
        github.stuckAt = null
        github.away = true
        tap("Atualizar")
        assertSees("Tentar de novo")
        assertOnScreen("O GitHub não respondeu. Confira a internet do celular.")
        assertOnScreen("Tentar de novo")
    }

    /** The whole of it, without the page being moved first. */
    private fun assertOnScreen(text: String) {
        val it = nodes().last { words(it) == text }
        assertTrue("'$text' at ${it.boundsInWindow}, ${it.size}", it.boundsInWindow.height == it.size.height.toFloat() && it.size.height > 0)
    }

    // ---------------------------------------------------------------- After it

    /**
     * Android closes the app under the eyes of who uses it, puts [version] in its place and starts it to tell it so. The old one hears nothing of
     * that: what its screen notes down here as it ends isn't written on a phone.
     */
    private fun replacedBy(version: Long) {
        val marks = app.getSharedPreferences("updates", Context.MODE_PRIVATE)
        val mark = marks.getLong(SEEN, 0)
        closedByAndroid(away = 5) {
            marks.edit(commit = true) { putLong(SEEN, mark) }
            github.install(version)
        }
        app.sendBroadcast(Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
    }

    private fun update() {
        openWithIt()
        tap("Atualizar")
        assertHandedOver()
        forgetWhatWasOpened()
    }

    @Test
    fun `whoever saw it close has the new version open again, and its page tells what came with it`() {
        update()
        replacedBy(NEWEST)
        var opens: Intent? = null
        assertTrue("it didn't open", await { opens = opens ?: shadowOf(app).nextStartedActivity; opens != null })
        assertEquals(MainActivity::class.java.name, opens?.component?.className)
        open()
        pass(Duration.ofSeconds(3))
        assertEquals(emptyList<String>(), shade())
        assertFalse(sees("Nova versão do app"))
        page()
        assertSees("Health-Traxk 100290")
        assertUnder("O que veio na última atualização", "A noite chega antes")
    }

    /** It says nothing of having refused: the app just doesn't come. */
    @Test
    fun `where Android doesn't let it open, a notice does with a tap, and goes once the app is open`() {
        update()
        replacedBy(NEWEST)
        assertTrue("${shade()}", await { shade() == listOf("App atualizado | Toque para abrir") })
        openedBy("App atualizado")
        assertEquals(emptyList<String>(), shade())
        // The next start of the app has nothing to tell.
        closedByAndroid()
        app.sendBroadcast(Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        pass(Duration.ofSeconds(3))
        assertEquals(emptyList<String>(), shade())
    }

    private fun openedBy(title: String) {
        val notice = shadowOf(app.getSystemService(android.app.NotificationManager::class.java)).allNotifications.single { it.extras.getString("android.title") == title }
        open(by = shadowOf(notice.contentIntent).savedIntent)
    }

    @Test
    fun `nothing opens by itself after an update that nobody was looking at`() {
        update()
        leave()
        replacedBy(NEWEST)
        pass(Duration.ofSeconds(3))
        assertNull(shadowOf(app).nextStartedActivity)
        assertEquals(emptyList<String>(), shade())
        open()
        assertFalse(sees("Nova versão do app"))
    }

    private companion object {
        const val OURS = 100_283L
        const val NEWEST = 100_290L
        const val STRENGTH = 308
        const val SEEN = "seen_closing"
    }
}
