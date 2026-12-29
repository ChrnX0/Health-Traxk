package club.touchtech.openmemeband.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import club.touchtech.openmemeband.features.featureStore
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KeptSettingsTest {
    private val folder = File(RuntimeEnvironment.getApplication().filesDir, "kept").apply { mkdirs() }
    private val file = File(folder, "any.preferences_pb")
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val settings = KeptSettings(PreferenceDataStoreFactory.create(scope = scope) { file })
    private val a = intPreferencesKey("a")
    private val b = intPreferencesKey("b")

    private fun full() = noRoomFor(File(file.path + ".tmp"))

    private suspend fun seen() = settings.data.first().let { it[a] to it[b] }

    /** What another start of the app would read. */
    private suspend fun stored(): Pair<Int?, Int?> {
        val copy = file.copyTo(File(folder, "copy${System.nanoTime()}.preferences_pb"))
        val own = Job()
        return PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + own)) { copy }.data.first().let { it[a] to it[b] }.also { own.cancelAndJoin() }
    }

    @After
    fun end() {
        scope.cancel()
        Unsaved.written(settings)
    }

    @Test
    fun `a setting that a full phone has no room for holds, and is written once there is room`() = runBlocking {
        settings.edit { it[a] = 1 }
        full()
        settings.edit { it[b] = 2 }
        assertEquals("it goes back by itself", 1 to 2, seen())
        assertEquals(1 to null, stored())
        assertEquals(Unsaved.State(noRoom = true), Unsaved.state.first())
        Unsaved.tryAgain()
        assertEquals(1 to 2, stored())
        assertEquals(1 to 2, seen())
        assertNull(Unsaved.state.first())
    }

    @Test
    fun `the next change takes along what waited, and those after it go on from there`() = runBlocking {
        full()
        settings.edit { it[a] = 1 }
        full()
        settings.edit { it[a] = it[a]!! + 1 }
        settings.edit { it[b] = 5 }
        assertEquals(2 to 5, stored())
        settings.edit { it[a] = it[a]!! + 1 }
        assertEquals(3 to 5, stored())
        assertEquals(3 to 5, seen())
    }

    @Test
    fun `changes made at the same moment on a full phone all count`() = runBlocking {
        settings.edit { it[a] = 0 }
        // Full for as long as the test lasts: where the next copy goes there is a folder that isn't empty.
        val held = File(file.path + ".tmp/held").apply { mkdirs() }
        List(200) { launch(Dispatchers.Default) { settings.edit { it[a] = it[a]!! + 1 } } }.joinAll()
        assertEquals(200 to null, seen())
        assertEquals(0 to null, stored())
        held.parentFile!!.deleteRecursively()
        Unsaved.tryAgain()
        assertEquals(200 to null, stored())
    }

    @Test
    fun `who looks on never sees it go back`() = runBlocking {
        settings.edit { it[a] = 0 }
        val all = CopyOnWriteArrayList<Int?>()
        val looking = launch(Dispatchers.Default) { settings.data.collect { all += it[a] } }
        withTimeout(20_000) { while (all.isEmpty()) yield() }
        repeat(40) { n ->
            if (n % 3 != 2) full()
            settings.edit { it[a] = n + 1 }
        }
        settings.write()
        withTimeout(20_000) { while (all.last() != 40) yield() }
        looking.cancelAndJoin()
        assertEquals(all.filterNotNull().sorted(), all)
    }

    @Test
    fun `changes asked one right after the other are kept in that order`() = runBlocking {
        full()
        List(30) { n -> launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { settings.edit { it[a] = n } } }.joinAll()
        assertEquals(29, seen().first)
        settings.write()
        assertEquals(29, stored().first)
    }

    @Test
    fun `a change that is wrong in itself still reaches who asked for it`() = runBlocking {
        val refused = runCatching { settings.edit { throw IOException("not the disk") } }
        assertTrue(refused.isFailure)
        assertNull(Unsaved.state.first())
    }

    @Test
    fun `the settings of the phone and of the band are such ones`() {
        val app = RuntimeEnvironment.getApplication()
        assertTrue(app.featureStore is KeptSettings)
        assertTrue(app.featureStore === app.featureStore)
        assertTrue(app.bandDataStore is KeptSettings)
    }
}
