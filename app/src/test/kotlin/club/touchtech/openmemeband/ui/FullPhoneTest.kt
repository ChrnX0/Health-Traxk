package club.touchtech.openmemeband.ui

import android.os.storage.StorageManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.BandMinute
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.ShadowFullDisk
import club.touchtech.openmemeband.data.SimulatedBand.Counters
import club.touchtech.openmemeband.data.Unsaved
import club.touchtech.openmemeband.data.settingsFile
import club.touchtech.openmemeband.diagnostics.ConnectionHistoryStore
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.FeltEffortStore
import club.touchtech.openmemeband.health.MomentLog
import club.touchtech.openmemeband.health.MorningNotification
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.discovery.LifeThing.Kind
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import java.io.File
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The phone has no room left while the app is in use. JUnit 4, for Robolectric. */
@Config(shadows = [ShadowFullDisk::class])
class FullPhoneTest : RealUse() {
    @After
    fun room() {
        ShadowFullDisk.full = false
        runBlocking { Unsaved.tryAgain() }
    }

    private fun stored() = File(app.filesDir, "felt_effort.json").run { if (isFile) readText() else "" }

    @Test
    fun `an answer that a full phone has no room for stays, the app says so, and it is written once there is room`() {
        val end = System.currentTimeMillis() / 1000 - 600
        val mine = Span(end - 1800, end)
        app.features.health.store.putDone(mine.start, sport = 1, seconds = 1800)
        use()
        go(Tab.WORKOUTS)
        tap("Dar uma nota")
        ShadowFullDisk.full = true
        tap("Entre muito difícil e máximo")
        assertEquals(listOf(mine), FeltEffortStore.given(app).map { it.workout })
        assertEquals("", stored())
        assertTrue("${texts()}", await { texts().any { it.startsWith("Nota guardada") } })
        pass(Duration.ofSeconds(8))
        assertSees("Sem espaço no celular. O que mudou agora ainda não foi guardado.")
        pass(Duration.ofSeconds(20))
        go(Tab.TODAY)
        assertSees("O celular está sem espaço")
        tap("Liberar espaço")
        assertEquals(StorageManager.ACTION_MANAGE_STORAGE, shadowOf(app).nextStartedActivity.action)
        ShadowFullDisk.full = false
        leave()
        comeBack()
        // As the app comes back, not with the look of each minute.
        settle(3_000)
        assertTrue(stored(), "${mine.start}" in stored())
        assertGone("O celular está sem espaço")
    }

    /** What the phone notes by itself is in a database, which can't be changed either while there is no room. */
    @Test
    fun `the name of a place and whom to leave out are kept too where nothing can be noted`() {
        LivedDays(app).run {
            pulse()
            moments()
        }
        open(height = 9_000)
        go(Route.HeartMover(Kind.PLACE, "${LivedDays.UNNAMED}"))
        val noted = MomentLog.get(app).writableDatabase
        ShadowFullDisk.full = true
        noted.execSQL("PRAGMA query_only = true")
        try {
            tap("Dar um nome a este lugar")
            type("Nome do lugar", "Academia da praia")
            tap("Salvar")
            assertExactly("Academia da praia")
            go(Route.HeartMover(Kind.ARTIST, "marisa monte"))
            tap("Deixar de fora")
            tap("Deixar de fora")
            go(Route.HeartMovers)
            assertSees("Deixados de fora Marisa Monte")
            assertGone("Marisa Monte Música")
            go(Tab.TODAY)
            assertSees("O celular está sem espaço")
        } finally {
            noted.execSQL("PRAGMA query_only = false")
        }
        val file = File(app.filesDir, "moment_choices.json")
        assertFalse("Academia" in file.readText())
        ShadowFullDisk.full = false
        leave()
        comeBack()
        settle(3_000)
        assertEquals(listOf(true, true), listOf("Academia da praia", "Marisa Monte").map { it in file.readText() })
    }

    private fun isOn() = app.features.state.value.musicOn

    @Test
    fun `a switch that the phone doesn't let be written stays as it was put, and is written once it does`() {
        use()
        go(Route.WeatherMusic)
        val was = isOn()
        // A folder is where the next copy of the settings goes.
        val inTheWay = File(settingsFile("features").path + ".tmp")
        File(inTheWay, "x").mkdirs()
        try {
            flip(2)
            assertEquals(!was, isOn())
            assertSees("O celular não deixou guardar o que mudou agora.")
            go(Tab.TODAY)
            assertSees("O celular não deixou o app guardar")
            assertGone("Liberar espaço")
        } finally {
            inTheWay.deleteRecursively()
        }
        // It goes back to normal without a word: the app looks again each minute.
        pass(Duration.ofSeconds(61))
        assertGone("O celular não deixou o app guardar")
        assertEquals(!was, isOn())
    }

    /** Something that waits, and is written the next time. */
    private val change = object : Unsaved.Keeper {
        override suspend fun write() = Unsaved.written(this)
    }

    /** The page says "saved" of what the app holds, a moment before or after the phone refuses to write it down. */
    @Test
    fun `the last word on what is not stored yet is that it is not`() {
        open()
        Unsaved.waits(change, noRoom = true)
        pass(Duration.ofMillis(100))
        ViewModelProvider(activity)[AppMessages::class.java].show("Nota guardada")
        pass(Duration.ofSeconds(1))
        assertEquals("the page's word, this one", listOf(true, false), listOf(sees("Nota guardada"), sees("ainda não foi guardado")))
        pass(Duration.ofSeconds(5))
        assertEquals("the page's word, this one", listOf(false, true), listOf(sees("Nota guardada"), sees("ainda não foi guardado")))
    }

    @Test
    fun `nothing is said of what was refused once and written at once afterwards`() {
        open()
        Unsaved.waits(change, noRoom = true)
        pass(Duration.ofMillis(100))
        Unsaved.written(change)
        pass(Duration.ofSeconds(2))
        assertFalse("${texts()}", sees("ainda não foi guardado"))
    }

    @Test
    fun `the older Hoje says it too`() {
        runBlocking { app.features.update { it.copy(todayClassic = true) } }
        open()
        assertFalse(sees("O celular está sem espaço"))
        Unsaved.waits(change, noRoom = true)
        assertSees("O celular está sem espaço")
        Unsaved.written(change)
        assertGone("O celular está sem espaço")
    }

    /** As a full phone leaves what Android keeps for the app: the old file beside its place under another name, and none in it. */
    private fun refused(name: String) = File(app.dataDir, "shared_prefs/$name.xml").also {
        File(it, "x").mkdirs()
        File("$it.bak").writeText("<map />")
    }

    @Test
    fun `a choice that Android keeps for the app is told and written later too`() {
        use()
        go(Tab.BAND)
        tap("O aplicativo")
        val file = refused("morning_notification")
        flip(inFront().filter { SemanticsProperties.ToggleableState in it.config }.indexOfFirst { "Notificação matinal do sono" in words(it) })
        assertTrue("it is on for as long as the app goes on", MorningNotification.isEnabled(app))
        val told = await { texts().any { it == "O celular não deixou guardar o que mudou agora." } }
        go(Tab.TODAY)
        val stays = await { sees("O celular não deixou o app guardar") }
        file.deleteRecursively()
        leave()
        comeBack()
        val written = await { file.isFile && "\"enabled\" value=\"true\"" in file.readText() }
        assertEquals(listOf(true, true, true), listOf(told, stays, written))
        assertGone("O celular não deixou o app guardar")
    }

    /** Nobody but its sheet opens the file that holds it. */
    @Test
    fun `what a page keeps by itself is told and written later too`() {
        band.counters = Counters(heartRate = 88)
        use()
        tap("Medir em repouso")
        val file = refused("resting_session")
        tap("Começar")
        pass(Duration.ofSeconds(62))
        tap("Salvar a medição")
        val told = await { texts().any { it == "O celular não deixou guardar o que mudou agora." } }
        file.deleteRecursively()
        leave()
        comeBack()
        assertEquals("told, written", listOf(true, true), listOf(told, await { file.isFile && "median" in file.readText() }))
    }

    @Test
    fun `a band that comes and goes while nothing can be written still hands over what it has`() {
        val now = System.currentTimeMillis() / 60_000 * 60
        fun measured(from: Long, to: Long) = (from..to step 60).forEach { band.memory.minutes[it] = BandMinute(steps = 12, heartRate = 71) }
        fun minutes() = app.features.health.store.counts("minutes").values.sum()
        // Folders are where the next copies of these go.
        val inTheWay = listOf("connection_history.json.new", "battery_log.json.new").map { File(app.filesDir, it) }
        inTheWay.forEach { File(it, "x").mkdirs() }
        try {
            measured(now - 7_200, now - 3_600)
            use()
            assertTrue("nothing was read after the first connection", await { minutes() > 50 })
            band.carryAway()
            assertTrue(await { app.bandManager.link.value !is LinkState.Connected })
            measured(now - 3_540, now)
            band.turnOn()
            connected()
            assertTrue("nothing was read once it was back", await { minutes() > 110 })
        } finally {
            inTheWay.forEach { it.deleteRecursively() }
        }
        runBlocking { Unsaved.tryAgain() }
        assertEquals("what happened meanwhile is told", listOf(true, false, true), ConnectionHistoryStore.list(app).map { it.connected })
        assertTrue("and written", "\"connected\":false" in File(app.filesDir, "connection_history.json").readText())
    }
}
