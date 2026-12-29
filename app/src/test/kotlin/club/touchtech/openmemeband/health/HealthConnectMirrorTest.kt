package club.touchtech.openmemeband.health

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.MindfulnessSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.testing.stubs.Stub
import androidx.health.connect.client.testing.stubs.stub
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Pressure
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What other apps write, change and delete in Health Connect must end up the same here, and nothing of ours. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HealthConnectMirrorTest {
    private lateinit var store: HealthStore
    private val connect = FakeHealthConnect()
    private var now = System.currentTimeMillis() / 1000
    private val scale = "com.scale"
    private val cuff = "com.cuff"

    @Before
    fun open() {
        RuntimeEnvironment.getApplication().deleteDatabase("health.db")
        store = HealthStore(RuntimeEnvironment.getApplication())
    }

    @After
    fun close() = store.close()

    private fun mirror() = HealthConnectMirror(RuntimeEnvironment.getApplication(), store, connect) { now }

    private fun weight(kilograms: Double, id: String, at: Long = now - 3_600) =
        WeightRecord(Instant.ofEpochSecond(at), ZoneOffset.ofHours(-3), Mass.kilograms(kilograms), Metadata.manualEntry(id, 1))

    private fun rows(kind: String) = store.external(kind, 0, Long.MAX_VALUE)

    @Test
    fun `the first read takes what other apps wrote and leaves our own out`() = runBlocking {
        connect.from(scale) { insertRecords(listOf(weight(80.4, "a"))) }
        connect.from(cuff) {
            insertRecords(listOf(BloodPressureRecord(Instant.ofEpochSecond(now - 60), null, Metadata.manualEntry("p", 1), Pressure.millimetersOfMercury(121.0), Pressure.millimetersOfMercury(79.0))))
        }
        connect.fake.insertRecords(listOf(weight(1.0, "ours")))
        val mirror = mirror()
        mirror.pull()
        val row = rows("weight").single()
        assertEquals(80.4, row.value, 1e-6)
        assertEquals(scale, row.app)
        assertEquals(-10_800, row.tz)
        assertEquals(121.0 to 79.0, rows("pressure").single().let { it.value to it.value2 })
        assertEquals(emptySet<String>(), mirror.state.value.failed)
        assertEquals(1L, mirror.state.value.version)
        assertEquals(now * 1000, mirror.state.value.lastReadMillis)
    }

    @Test
    fun `later reads follow what was added, changed and deleted`() = runBlocking {
        connect.from(scale) { insertRecords(listOf(weight(80.0, "a"), weight(81.0, "b", now - 90_000))) }
        val mirror = mirror()
        mirror.pull()
        connect.from(scale) {
            insertRecords(listOf(weight(79.0, "a"), weight(82.0, "c")))
            deleteRecords(WeightRecord::class, emptyList(), listOf("b"))
        }
        connect.fake.insertRecords(listOf(weight(1.0, "ours")))
        // A full read here would be the wrong path: only the changes may be asked for.
        connect.fake.overrides.readRecords = stub { error("read again") }
        mirror.pull()
        assertEquals(emptySet<String>(), mirror.state.value.failed)
        assertEquals(setOf(79.0, 82.0), rows("weight").map { it.value }.toSet())
        assertEquals(2L, mirror.state.value.version)
        mirror.pull()
        assertEquals("nothing new, nothing to redraw", 2L, mirror.state.value.version)
    }

    /** As apps do that send a night or a weighing again: under its own name it is the same record, and its deletion is told after what is there now. */
    @Test
    fun `a record deleted and written again under its own name is still there`() = runBlocking {
        connect.from(scale) { insertRecords(listOf(weight(80.0, "a"), weight(81.0, "b", now - 90_000))) }
        val mirror = mirror()
        mirror.pull()
        connect.from(scale) {
            deleteRecords(WeightRecord::class, emptyList(), listOf("a", "b"))
            insertRecords(listOf(weight(79.0, "a")))
        }
        mirror.pull()
        assertEquals(listOf(79.0), rows("weight").map { it.value })
    }

    @Test
    fun `a read that stops between two pages tells the screens what the first one brought`() = runBlocking {
        val mirror = mirror()
        mirror.pull()
        connect.fake.pageSizeGetChanges = 2
        connect.from(scale) { insertRecords(listOf(weight(80.0, "a"), weight(81.0, "b"), weight(82.0, "c"))) }
        // The weight is asked for before anything else.
        var calls = 0
        connect.onCall = { if (++calls == 2) throw IllegalStateException("busy") }
        mirror.pull()
        assertEquals(setOf("weight"), mirror.state.value.failed)
        assertEquals("the first page is kept", 2, rows("weight").size)
        assertEquals("the screens must read again", 2L, mirror.state.value.version)
        mirror.pull()
        assertEquals(3, rows("weight").size)
        assertEquals(3L, mirror.state.value.version)
    }

    /** As on most days: the app looks many times before the user stands on the scale again. */
    @Test
    fun `each weighing comes at the next read, however many found nothing before it`() = runBlocking {
        val mirror = mirror()
        repeat(3) { mirror.pull() }
        for (count in 1..3) {
            connect.from(scale) { insertRecords(listOf(weight(80.4, "w$count"))) }
            mirror.pull()
            assertEquals(count, rows("weight").size)
        }
    }

    @Test
    fun `many changes come in pages and none is lost`() = runBlocking {
        val mirror = mirror()
        mirror.pull()
        connect.fake.pageSizeGetChanges = 3
        connect.from(scale) { insertRecords(List(10) { weight(70.0 + it, "w$it", now - 100 - it) }) }
        mirror.pull()
        assertEquals(10, rows("weight").size)
    }

    @Test
    fun `an expired token reads the period again and drops what is gone`() = runBlocking {
        connect.from(scale) { insertRecords(listOf(weight(80.0, "a"), weight(81.0, "b"))) }
        val mirror = mirror()
        mirror.pull()
        val token = store.externalRead("weight")!!.token
        connect.from(scale) {
            deleteRecords(WeightRecord::class, emptyList(), listOf("b"))
            insertRecords(listOf(weight(82.0, "c")))
        }
        connect.fake.expireToken(token)
        mirror.pull()
        assertEquals(emptySet<String>(), mirror.state.value.failed)
        assertEquals(setOf(80.0, 82.0), rows("weight").map { it.value }.toSet())
    }

    @Test
    fun `a kind whose permission was taken away is forgotten, and an unread list of permissions changes nothing`() = runBlocking {
        connect.from(scale) { insertRecords(listOf(weight(80.0, "a"))) }
        val mirror = mirror()
        mirror.pull()
        connect.permissions.overrides.getGrantedPermissions = stub { throw IllegalStateException("busy") }
        mirror.pull()
        assertEquals(1, rows("weight").size)
        connect.permissions.overrides.getGrantedPermissions = null
        connect.allow(BloodPressureRecord::class)
        mirror.pull()
        assertTrue(rows("weight").isEmpty())
        assertNull(store.externalRead("weight"))
    }

    @Test
    fun `the copies can be erased, and the next read takes everything again`() = runBlocking {
        connect.from(scale) { insertRecords(listOf(weight(80.0, "a"), weight(81.0, "b", now - 90_000))) }
        val mirror = mirror()
        mirror.pull()
        assertEquals("records erased", 2, mirror.forget())
        assertEquals(emptyMap<String, Int>(), store.externalCounts())
        assertNull(store.externalRead("weight"))
        assertNull("nothing here was read any more", mirror.state.value.lastReadMillis)
        assertEquals("for the screens to read again", 2L, mirror.state.value.version)
        mirror.pull(minGapSeconds = 600)
        assertEquals(setOf(80.0, 81.0), rows("weight").map { it.value }.toSet())
    }

    /** Worked out once more only after something came or went: the app looks far more often than anybody steps on a scale. */
    @Test
    fun `what was worked out of the copies is kept until they change`() = runBlocking {
        val mirror = mirror()
        var times = 0
        fun heaviest() = store.kept("heaviest") {
            times++
            rows("weight").maxOfOrNull { it.value } ?: 0.0
        }
        assertEquals(0.0, heaviest(), 0.0)
        connect.from(scale) { insertRecords(listOf(weight(80.0, "a"))) }
        mirror.pull()
        assertEquals("the first one came", 80.0, heaviest(), 0.0)
        mirror.pull()
        heaviest()
        assertEquals("nothing new, nothing to work out again", 2, times)
        connect.from(scale) { insertRecords(listOf(weight(82.0, "b"))) }
        mirror.pull()
        assertEquals("another came", 82.0, heaviest(), 0.0)
        connect.from(scale) { deleteRecords(WeightRecord::class, emptyList(), listOf("b")) }
        mirror.pull()
        assertEquals("it was deleted there", 80.0, heaviest(), 0.0)
        mirror.forget()
        assertEquals("the copies were erased", 0.0, heaviest(), 0.0)
        mirror.pull()
        assertEquals("and read again", 80.0, heaviest(), 0.0)
        connect.allow(BloodPressureRecord::class)
        mirror.pull()
        assertEquals("the app may not read it any more", 0.0, heaviest(), 0.0)
    }

    @Test
    fun `a database restored on another phone starts over there`() = runBlocking {
        connect.from(scale) { insertRecords(listOf(weight(80.0, "a"), weight(81.0, "b"))) }
        mirror().pull()
        val other = FakeHealthConnect("new phone")
        other.from(scale) { insertRecords(listOf(weight(80.0, "a"), weight(78.0, "z"))) }
        // Android's token is the number of a row of its own, so the one of the old phone is a good one here too, for changes of something else.
        assertEquals(store.externalRead("weight")!!.token, other.client().getChangesToken(ChangesTokenRequest(setOf(WeightRecord::class))))
        HealthConnectMirror(RuntimeEnvironment.getApplication(), store, other) { now }.pull()
        assertEquals(setOf(80.0, 78.0), rows("weight").map { it.value }.toSet())
        assertEquals("new phone", store.externalRead("weight")!!.install)
    }

    @Test
    fun `one kind that fails doesn't stop the others and is tried again`() = runBlocking {
        connect.from(scale) { insertRecords(listOf(weight(80.0, "a"))) }
        connect.missing = setOf(HealthConnectFeatures.FEATURE_MINDFULNESS_SESSION)
        var broken = true
        connect.fake.overrides.readRecords = Stub { request -> if (broken && request.recordType == WeightRecord::class) throw IllegalStateException("busy") else null }
        val mirror = mirror()
        mirror.pull()
        assertEquals(setOf("weight"), mirror.state.value.failed)
        assertNull("this phone doesn't know the type", store.externalRead("mindfulness"))
        assertEquals(HealthPermission.getReadPermission(MindfulnessSessionRecord::class), ExternalKinds.byKey("mindfulness")!!.permission)
        broken = false
        mirror.pull()
        assertEquals(emptySet<String>(), mirror.state.value.failed)
        assertEquals(1, rows("weight").size)
    }

    @Test
    fun `without access to history only the last month is asked for, and with it everything`() = runBlocking {
        connect.from(scale) { insertRecords(listOf(weight(80.0, "a"), weight(90.0, "old", now - 200 * 86_400L))) }
        connect.allow(WeightRecord::class)
        val mirror = mirror()
        mirror.pull()
        assertEquals(1, rows("weight").size)
        connect.allow(WeightRecord::class, more = setOf(HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY))
        mirror.pull()
        assertEquals(2, rows("weight").size)
    }

    /** An app that wasn't opened for so long that its token died. Android gives all that came since the permission, so it has to be asked for. */
    @Test
    fun `after more than a month without a read all that came since the last one is asked for`() = runBlocking {
        connect.allow(WeightRecord::class)
        now -= 45 * 86_400
        val mirror = mirror()
        mirror.pull()
        now += 5 * 86_400
        connect.from(scale) { insertRecords(listOf(weight(79.0, "a"))) }
        now += 40 * 86_400
        connect.fake.expireToken(store.externalRead("weight")!!.token)
        mirror.pull()
        assertEquals(listOf(79.0), rows("weight").map { it.value })
    }

    /** As after a long time without the app. Android still takes the token, but its log of changes no longer goes back to it. */
    @Test
    fun `what other apps did over a month ago comes in too, once the app is opened again`() = runBlocking {
        now -= 45 * 86_400
        connect.from(scale) { insertRecords(listOf(weight(80.0, "a"), weight(81.0, "b"))) }
        val mirror = mirror()
        mirror.pull()
        now += 86_400
        connect.from(scale) {
            deleteRecords(WeightRecord::class, emptyList(), listOf("b"))
            insertRecords(listOf(weight(79.0, "c")))
        }
        now += 33 * 86_400
        connect.forgetChanges(connect.changes())
        mirror.pull()
        assertEquals(setOf(80.0, 79.0), rows("weight").map { it.value }.toSet())
    }

    /** It took the first page of what came since the last one, and what is behind that page is as old as before. */
    @Test
    fun `a read that stopped halfway doesn't count as the last one`() = runBlocking {
        now -= 45 * 86_400
        val mirror = mirror()
        mirror.pull()
        connect.fake.pageSizeGetChanges = 2
        now += 86_400
        connect.from(scale) { insertRecords(listOf(weight(80.0, "a"), weight(81.0, "b"), weight(82.0, "c"))) }
        now += 20 * 86_400
        var calls = 0
        connect.onCall = { if (++calls == 2) throw IllegalStateException("busy") }
        mirror.pull()
        assertEquals("the first page is kept", 2, rows("weight").size)
        now += 20 * 86_400
        connect.forgetChanges(connect.changes())
        mirror.pull()
        assertEquals(setOf(80.0, 81.0, 82.0), rows("weight").map { it.value }.toSet())
    }

    @Test
    fun `a read that found nothing new counts as the last one`() = runBlocking {
        now -= 10 * 86_400
        val mirror = mirror()
        mirror.pull()
        now += 10 * 86_400
        mirror.pull()
        assertEquals(now * 1000, mirror.state.value.lastReadMillis)
    }

    @Test
    fun `frequent kinds keep ninety days`() = runBlocking {
        fun steps(id: String, at: Long) = StepsRecord(Instant.ofEpochSecond(at), null, Instant.ofEpochSecond(at + 60), null, 50, Metadata.manualEntry(id, 1))
        connect.from(scale) { insertRecords(listOf(steps("old", now - 100 * 86_400L), steps("edge", now - 89 * 86_400L), steps("new", now - 600))) }
        val mirror = mirror()
        mirror.pull()
        assertEquals(2, rows("steps").size)
        now += 2 * 86_400
        mirror.pull()
        assertEquals(1, rows("steps").size)
    }

    @Test
    fun `in the background it reads only when allowed to, and not again too soon`() = runBlocking {
        connect.from(scale) { insertRecords(listOf(weight(80.0, "a"))) }
        connect.allow(WeightRecord::class)
        val mirror = mirror()
        mirror.pull(background = true)
        assertTrue(rows("weight").isEmpty())
        connect.allow(WeightRecord::class, more = setOf(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND))
        mirror.pull(background = true)
        assertEquals(1, rows("weight").size)
        connect.from(scale) { insertRecords(listOf(weight(81.0, "b"))) }
        now += 60
        mirror.pull(minGapSeconds = 300)
        assertEquals(1, rows("weight").size)
        now += 300
        mirror.pull(minGapSeconds = 300)
        assertEquals(2, rows("weight").size)
    }

    @Test
    fun `the newest and the count of each kind`() = runBlocking {
        connect.from(scale) { insertRecords(listOf(weight(80.0, "a", now - 500), weight(81.0, "b", now - 100))) }
        mirror().pull()
        assertEquals(81.0, store.newestExternal(now).getValue("weight").value, 1e-9)
        assertEquals(80.0, store.newestExternal(now - 200).getValue("weight").value, 1e-9)
        assertEquals(mapOf("weight" to 2), store.externalCounts())
    }

}
