package club.touchtech.openmemeband.ui

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.BandFaces
import club.touchtech.openmemeband.data.FaceFiles
import club.touchtech.openmemeband.data.FaceFiles.Look
import club.touchtech.openmemeband.data.Fields
import club.touchtech.openmemeband.data.OpenMeteo
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features.BandNotificationListener
import club.touchtech.openmemeband.features.BundledApp
import club.touchtech.openmemeband.features.BundledApps
import club.touchtech.openmemeband.features.FileJob
import club.touchtech.openmemeband.features.TraxkBandApp
import club.touchtech.openmemeband.features.WeatherPlace
import club.touchtech.openmemeband.features.mediaApp
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.OmronOwner
import club.touchtech.openmemeband.health.WristQuestionStore
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.health.putOmron
import club.touchtech.openmemeband.protocol.activity.WristQuestions
import club.touchtech.openmemeband.protocol.features.AppFile
import club.touchtech.openmemeband.protocol.features.BandCodes
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import club.touchtech.openmemeband.protocol.omron.PressureReading
import club.touchtech.openmemeband.protocol.rules.Action
import club.touchtech.openmemeband.protocol.rules.AppRule
import club.touchtech.openmemeband.protocol.rules.Audience
import club.touchtech.openmemeband.protocol.rules.AutomationRule
import club.touchtech.openmemeband.protocol.rules.Trigger
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.theme.code
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.fakes.RoboCursor

/** The names that somebody gave: of apps, tasks, codes, faces, cities and places. */
class WholeNamesTest : WholeTexts() {
    @After
    fun forgetWhatIsCarried() {
        carried.remove(BundledApps.TRAXK_ASSET)
    }

    @Test
    fun `what another app measured is whole beside its name`() {
        val days = (1L..20L).map { at(7, 10, today.minusDays(it)) }
        app.features.health.store.putExternal(days.map { ExternalRow("p$it", "pressure", it, it, null, 121.0, 78.0, app = "com.omron.example") }, 1)
        atEach(sizes) { size ->
            go(Route.SettingsSub(SettingsPage.OTHER_APPS))
            assertWords("Pressão arterial")
            assertSees("121/78 mmHg")
            assertWhole("the list of other apps' measures at $size")
            go(Route.OtherAppMetric("pressure"))
            assertSees("Maior")
            assertWhole("the pressure at $size")
        }
    }

    @Test
    fun `what the own monitor and another app measured is whole, together and each by itself`() {
        val official = "jp.co.omron.healthcare.omron_connect"
        fun morning(back: Long) = today.minusDays(back).atTime(7, 10)
        val pressed = (1L..5L).map { PressureReading(morning(it), 159, 114, 118, moved = true, irregular = true, cuffWell = false, wristWell = false) }
        app.features.health.store.apply {
            putOmron(pressed.mapIndexed { place, it -> OmronRecord(place, byteArrayOf(place.toByte()), it) }, OmronOwner("5f1c09aa", 0))
            putExternal((4L..20L).map { back -> at(7, 10, today.minusDays(back)).let { ExternalRow("p$back", "pressure", it, it, null, 159.0, 114.0, app = official) } }, 1)
        }
        atEverySize {
            val (together, monitor) = listOf(R.string.omron_together, R.string.omron_monitor).map(::told)
            go(Route.OtherAppMetric("pressure"))
            assertSees(together)
            still().map { "together: $it" } + listOf(monitor, official).flatMap { who ->
                tap(who)
                still().map { "$who: $it" }
            }
        }
    }

    /** The phone has an app called [name]. */
    private fun install(packageName: String, name: String) {
        val own = ApplicationInfo().also {
            it.packageName = packageName
            it.nonLocalizedLabel = name
        }
        val main = ActivityInfo().also {
            it.packageName = packageName
            it.name = "$packageName.Main"
            it.applicationInfo = own
        }
        val phone = shadowOf(app.packageManager)
        phone.installPackage(PackageInfo().also { it.packageName = packageName; it.applicationInfo = own })
        phone.addOrUpdateActivity(main)
        phone.addIntentFilterForActivity(ComponentName(packageName, main.name), IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
    }

    @Test
    fun `an app has its name whole where its notifications are chosen`() {
        install(CHAT, "WhatsApp Business")
        app.features.update { it.copy(notificationsOn = true, allowedApps = setOf(CHAT), appRules = mapOf(CHAT to AppRule(titleOnly = true))) }
        atEach(sizes + Size(1.5f)) { size ->
            for (route in listOf(Route.AppPicker, Route.AppRulesList, Route.AppRules(CHAT))) {
                go(route)
                assertSees("WhatsApp Business")
                assertWhole("$route at $size")
                back()
            }
        }
    }

    @Test
    fun `the apps chosen are counted whole beside their icons`() {
        app.features.update { it.copy(notificationsOn = true, allowedApps = (1..6).map { n -> "com.example.app$n" }.toSet()) }
        atEach(sizes) { size ->
            go(Route.Alerts)
            assertSees("6 apps")
            assertWhole("Alertas at $size")
        }
    }

    @Test
    fun `the profile has each name whole with large text`() {
        atEach(sizes + Size(1.5f)) {
            go(Route.SettingsSub(SettingsPage.PROFILE))
            assertWords("Data de nascimento")
            assertWords("Você")
        }
    }

    /** Copies of a task that repeats on the longest list of days, and names as long as the band takes them. */
    @Test
    fun `a task has its title and its days whole, also where copies of it are removed`() {
        band.tasks.clear()
        repeat(2) { band.tasks += 1 + it to SimulatedBand.task("Tomar o remédio e medir a dor", days = 0b1101011) }
        repeat(2) { band.tasks += 3 + it to SimulatedBand.task("") }
        wholeAtEverySize(Route.Tasks, "Tomar o remédio e medir a dor") {
            tap("Remover")
            assertSees("Remover 2 tarefas")
        }
    }

    /** One that wakes in light sleep and goes by days off, of which this band has no list, and one that repeats as another app chose. */
    @Test
    fun `an alarm has its notes whole`() {
        fun alarm(repeat: Int, smart: Int) = Fields().message(2, SimulatedBand.time(7, 0)).int(3, repeat).bool(5, true).int(7, smart).encode()
        band.alarms += 3 to alarm(repeat = 2, smart = 1)
        band.alarms += 4 to alarm(repeat = 9, smart = 2)
        wholeAtEverySize(Route.Alarms, "Toca em feriado")
    }

    /** All that another band can tell of it: two people, and what the app only shows. */
    @Test
    fun `who another band calls in an emergency is whole, with the window that adds one`() {
        fun contact(name: String, number: String) = Fields().text(1, name).text(2, number)
        band.sos = Fields().bool(1, true).message(2, contact("Maria Aparecida do Nascimento", "+55 11 98888-7777")).message(4, contact("João", "11 97777-6666"))
            .int(5, 1).bool(6, true).int(7, 1).encode()
        wholeAtEverySize(Route.SosContacts, "Maria Aparecida do Nascimento", model = SimulatedBand.ANOTHER) {
            tap("Digitar um número")
            assertSees("Adicionar contato")
        }
    }

    /** The band apps in this APK, by file. That of the tests may have none: they are built apart. */
    @Suppress("UNCHECKED_CAST")
    private val carried get() = BundledApps::class.java.getDeclaredField("loaded").apply { isAccessible = true }.get(BundledApps) as MutableMap<String, Any>

    /** The face in use has as long a name as its file can hold, and one of our own apps has a newer version in this APK. */
    @Test
    fun `what is installed on the band has its name whole, also on Controle`() {
        carried[BundledApps.TRAXK_ASSET] = Result.success(BundledApp(BundledApps.TRAXK_ASSET, AppFile(TraxkBandApp.APP, "Traxk", "1.10.0", 110)))
        band.apps += SimulatedBand.QuickApp(TraxkBandApp.APP, "Traxk")
        band.apps += SimulatedBand.QuickApp("com.example.calculator", "Calculadora científica", removable = false)
        band.faces.forEach { it.current = false }
        band.faces += SimulatedBand.Face("904", "Ponteiros com as estações do ano", current = false, removable = true)
        band.faces += SimulatedBand.Face("905", "Ponteiros com as estações do ano e as batidas do coração", current = true, removable = true)
        wholeAtEverySize(Route.FacesApps, "Atualização disponível: 1.10.0") {
            go(Tab.BAND)
            assertSees("as batidas do coração")
        }
    }

    /** Chooses a file called [name] in the phone's own list of files, which is open. */
    private fun choose(name: String, bytes: ByteArray) {
        val file = Uri.parse("content://files/1")
        val row = RoboCursor().apply {
            setColumnNames(listOf(OpenableColumns.DISPLAY_NAME))
            setResults(arrayOf(arrayOf<Any>(name)))
        }
        shadowOf(app.contentResolver).setCursor(file, row)
        shadowOf(app.contentResolver).registerInputStreamSupplier(file) { bytes.inputStream() }
        val asked = shadowOf(activity).nextStartedActivityForResult
        shadowOf(activity).receiveResult(asked.intent, Activity.RESULT_OK, Intent().setData(file))
        settle(600)
    }

    /** The band is asked first whether it takes the face; meanwhile the card tells which file it is. */
    @Test
    fun `a face being installed has the name of its file whole`() {
        val face = ByteArray(0x80)
        byteArrayOf(0x5A, 0xA5.toByte()).copyInto(face)
        "365001234".toByteArray().copyInto(face, 0x28)
        val name = "mostrador_ponteiros_azuis_2026-12-24_final.bin"
        band.deafTo += "4/4"
        wholeAtEverySize(Route.FacesApps, "Mostrador (.bin)") {
            // The band never answers: the last one is still waiting for it.
            await { app.features.files.job.value !is FileJob.Working }
            tap("Mostrador (.bin)")
            choose(name, face)
            assertSees("Instalando $name")
        }
    }

    /** One of them has as long a name as its file can hold. The other face came with the band, which only numbers its styles. */
    @Test
    fun `the styles of a face have their names whole, and so has the way back`() {
        val long = "Ponteiros com as estações do ano e as batidas do coração"
        val hands = SimulatedBand.Face("365001234", "Ponteiros", current = true, removable = true, styles = listOf("Dourado", long))
        val etched = SimulatedBand.Face("120917355543", "Gravado", current = false, removable = true, styles = List(8) { "样式${it + 1}" }, builtIn = true)
        band.faces.clear()
        band.faces += listOf(hands, etched)
        app.features.files.previews.saveFace(hands.id, FaceFiles.make(hands.id, hands.name, Look("Dourado", 0xFFC0A020.toInt()), Look(long, null)))
        wholeAtEverySize(Route.FacesApps, "De fábrica · 8 estilos") {
            tap(if (hands.style == 0) long else "Dourado")
            assertSees(if (hands.style == 0) "Voltar ao estilo Ponteiros com" else "Voltar ao estilo Dourado")
            assertWhole("the styles, with the way back")
            tap("Usar")
            assertSees("Estilo 1 de 8")
            assertWhole("numbered styles")
            tap("Usar")
            assertSees("Dourado")
            tap("Excluir")
            assertSees("não consegue trazê-lo de volta")
        }
        app.features.files.previews.deleteFace(hands.id)
    }

    /** Under the names that this app gives them, in both languages: on the list, out of it, and what is said on the way there and back. */
    @Test
    fun `the faces that came with the band are whole, and so is how one of them leaves and comes back`() {
        fun word(id: Int, vararg args: Any) = app.resources.getString(id, *args)
        atEverySize {
            val found = mutableListOf<String>()
            fun look(where: String) = still().forEach { found += "$where $it" }
            fun list(faces: List<SimulatedBand.Face>) {
                band.faces.clear()
                band.faces += faces
                app.features.files.refresh()
            }
            band.refuses -= "4/2"
            app.features.files.clearResult()
            val all = BandFaces.ofFirmware327().onEach { it.hidden = false }
            all.first().current = true
            list(all)
            go(Route.FacesApps)
            assertSees(word(R.string.own_face_sparkle))
            assertGone(word(R.string.own_faces_hidden))
            look("the list")
            tap(word(R.string.alarms_delete))
            assertSees(word(R.string.own_face_delete_unproven, word(R.string.own_face_mirrored_data)))
            look("before one leaves")
            tap(word(R.string.cancel))
            // The first of the hidden ones has another version on this band, which then keeps the clock that was sent for it.
            list(listOf(all.first()) + BandFaces.own(all[1].id, "", 3, version = 0x10002).also { it.hidden = true } + all.drop(2).onEach { it.hidden = true })
            tap(word(R.string.own_faces_hidden))
            tap(word(R.string.ux_how_it_works))
            assertSees(word(R.string.own_face_edition))
            assertSees(word(R.string.own_faces_how))
            look("out of the list")
            tap(word(R.string.own_face_bring_back))
            assertSees(word(R.string.photo_face_first_risk))
            look("before the first comes back")
            band.refuses += "4/2"
            tap(word(R.string.band_install))
            assertSees(word(R.string.own_face_plain_stays))
            look("why it didn't")
            found
        }
        File(app.filesDir, "face-previews").deleteRecursively()
    }

    @Test
    fun `how to choose a style that the app doesn't know is told whole`() {
        band.faces.clear()
        band.faces += SimulatedBand.Face("365001234", "Ponteiros", current = true, removable = true, styles = listOf("Dourado", "Azul"))
        wholeAtEverySize(Route.FacesApps, "na própria pulseira")
    }

    @Test
    fun `a city has its name and its zone whole, beside its clock and in the list to choose from`() {
        band.clocks.clear()
        band.clocks += listOf(INDIANAPOLIS, WASHINGTON)
        wholeAtEverySize(Route.WorldClocks, "Washington, D.C.") {
            tap("Adicionar cidade")
            type("Buscar", "argentina")
            assertSees("America/Argentina/Buenos_Aires")
        }
        another()
        show("en-rUS", 2f, twelve = true)
        go(Route.WorldClocks)
        assertSees("Washington, D.C.")
        assertWhole("the clocks in AM and PM")
    }

    /** Opened again, the page has the clocks before the cities; and the band may have a city that isn't in the app's list. */
    @Test
    fun `a clock is told by its code while its city isn't known`() {
        band.clocks += UNKNOWN_CITY
        show()
        repeat(2) {
            go(Route.WorldClocks)
            assertSees("Lisboa")
            assertSees(UNKNOWN_CITY)
            assertWhole("the clocks")
            back()
        }
    }

    @Test
    fun `the sport chosen has its name whole over the list of workouts`() {
        aDay(OUTDOOR_CLIMBING)
        put("workouts", "start" to at(8, 10), "end_ts" to at(8, 50), "sport" to WALK, "file_subtype" to 8, "duration_s" to 2_400)
        wholeAtEverySize(Tab.WORKOUTS, "Todos os tipos") {
            tap("Todos os tipos")
            tap("Escalada em rocha ao ar livre")
            await { !sees("Todos os tipos") }
        }
    }

    @Test
    fun `an app has a long name whole over its rules`() {
        install(CHAT, "Assistente de Configuração do Samsung Galaxy Watch Active")
        app.features.update { it.copy(notificationsOn = true, allowedApps = setOf(CHAT)) }
        wholeAtEverySize(Route.AppRules(CHAT), "Regras de Assistente de Configuração do Samsung Galaxy Watch Active")
    }

    /** One of each kind, with the one a Band 10 can't serve, which tells what does the same there. */
    @Test
    fun `every rule is whole, and why one never acts`() {
        val rules = listOf(Trigger.TookOff, Trigger.FellAsleep, Trigger.WorkoutStarted, Trigger.BeforeMeeting(10), Trigger.HeartHigh(110, 5))
            .mapIndexed { i, trigger -> AutomationRule("$i", trigger, Action.LetThrough(Audience.PEOPLE), listOf("Mariana do Consultório", "Francisco")) }
        await { app.features.automations.view.value != null }
        app.features.automations.edit { rules }
        wholeAtEverySize(Route.Automations, "não avisa o app quando sai do pulso") { assertSees("com “Só com a pulseira no corpo” ligado") }
    }

    @Test
    fun `a saved code has its name and its number whole`() {
        app.features.qrCodes.add("Cartão de embarque", "M1SOUZA/ANA E ABC123 GRUBSBJJ 1234 100Y001A0001 100", "AZTEC")
        app.features.qrCodes.add("Clube de compras", "7891234567895", "EAN_13")
        wholeAtEverySize(Route.QrCodes, "7891234567895") {
            tap("Cartão de embarque")
            assertSees("Mostrar na pulseira")
        }
    }

    /** With no room for another code the button turns grey, and it still lies over the list: two texts on top of each other can't be read. */
    @Test
    fun `the button over a full list hides what is under it`() {
        repeat(BandCodes.MAX_CODES) { app.features.qrCodes.add("Código $it", "Texto do código $it", "QR_CODE") }
        open(height = 800, width = 384)
        go(Route.QrCodes)
        fun row() = nodes().first { words(it).startsWith("Código 1 ") }.boundsInRoot.top
        fun button() = picture("Adicionar código").let { Bitmap.createBitmap(it, 40, 0, it.width - 80, it.height) }
        val (top, before) = row() to button()
        nodes().last { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null }.config[SemanticsActions.ScrollBy].action?.invoke(0f, 40f)
        settle(900)
        assertEquals("the list moved under the button", top - 40, row(), 1f)
        assertTrue("the list shows through the button", before.sameAs(button()))
    }

    @Test
    fun `the city of the weather and the song playing are whole`() {
        val city = WeatherPlace("São José do Rio Preto", -20.82, -49.38)
        OpenMeteo().let {
            it.answers(app.features.weather)
            it[city] = 31
        }
        app.features.update { it.copy(weatherOn = true, weatherPlace = city, musicOn = true) }
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", ComponentName(app, BandNotificationListener::class.java).flattenToString())
        val player = mediaApp(app, "com.example.music")
        shadowOf(app.getSystemService(MediaSessionManager::class.java)).addController(player)
        shadowOf(player).setMetadata(
            MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "Águas de Março").putString(MediaMetadata.METADATA_KEY_ARTIST, "Elis Regina e Tom Jobim").build(),
        )
        shadowOf(player).setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0, 1f).build())
        wholeAtEverySize(Route.WeatherMusic, "Águas de Março") {
            val state = lines("Elis Regina e Tom Jobim · tocando · vol. 0%")
            assertTrue("the volume stays beside its number: $state", state.none { it.endsWith("vol.") })
        }
    }

    @Test
    fun `why an alert can't ring is whole, with the button that makes it`() {
        band.heartRate.value = Fields().bool(1, false).int(2, 30).bool(3, true).int(4, 150).message(8, Fields().bool(1, true).int(2, 50)).encode()
        band.spo2.value = Fields().bool(1, true).int(2, 0).int(3, 0).message(4, Fields().bool(1, true).int(2, 90)).encode()
        wholeAtEverySize(Route.SettingsSub(SettingsPage.HEART_RATE), "Medir a cada 10 min") {
            go(Route.SettingsSub(SettingsPage.BLOOD_OXYGEN))
            assertSees("Só funciona com a medição ligada")
        }
    }

    @Test
    fun `the hour of a question on the wrist is whole`() {
        WristQuestionStore.save(app, WristQuestions.Question("q1", "Tomou café depois das 14:00?", 22 * 60))
        wholeAtEverySize(Route.WristQuestions, "Todo dia às 22:00") { size ->
            // The largest text has no room for it on one line of the narrowest screen.
            if (size.width == 384 || size.fontScale < 2f) assertEquals(listOf("Todo dia às 22:00"), lines("Todo dia às 22:00"))
        }
        another()
        show("en-rUS", 2f, twelve = true)
        go(Route.WristQuestions)
        assertSees("Every day at 10:00 PM")
        assertWhole("the questions in AM and PM")
    }

    private companion object {
        const val OUTDOOR_CLIMBING = 1001
        const val CHAT = "com.whatsapp.w4b"
        const val INDIANAPOLIS = "C56"
        const val WASHINGTON = "C230"
        const val UNKNOWN_CITY = "C9999"
    }
}
