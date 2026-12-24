package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.data.BandFiles
import club.touchtech.openmemeband.data.BandSleep
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import club.touchtech.openmemeband.protocol.activity.SourcedSleepReadings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Where the pulse of a night comes from: the sleep files around it, however many years of others are stored. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class SleepReadingLookupTest {
    private lateinit var store: HealthStore
    private val bed = 1_795_212_600L
    private val day = 86_400L

    @Before
    fun open() {
        RuntimeEnvironment.getApplication().deleteDatabase("health.db")
        store = HealthStore(RuntimeEnvironment.getApplication())
    }

    @After
    fun close() = store.close()

    private fun night(start: Long) = HealthStore.Sleep(start, start + 8 * 3_600, -10_800, null, 480, null, null, null, null, null, nap = false, source = 8)

    private fun file(start: Long, pulse: Int) = BandFiles.sleep(listOf(BandSleep(start, listOf(1 to 480))), pulse)

    /** [file] under the name of another time, as a damaged one has. */
    private fun named(ts: Long, file: ActivityFile) =
        ActivityFile.parse(file.id.copy(timestamp = ts).toBytes() + file.raw.copyOfRange(ActivityFileId.SIZE, file.raw.size))

    private fun damaged(ts: Long) = store.writableDatabase.execSQL(
        "INSERT INTO raw_files (key, ts, tz, version, type, subtype, detail, bytes, received_at, parsed) VALUES (?, ?, 0, 5, 0, 8, 1, X'00', 0, 1)",
        arrayOf<Any>("damaged$ts", ts),
    )

    private fun pulses(sources: List<SourcedSleepReadings>) =
        sources.map { s -> s.heartRate?.series?.samples?.map { it.value }?.distinct()?.single() }

    @Test
    fun `a sleep file of another month is not looked at for a night`() {
        store.putRaw(file(bed, 54))
        damaged(bed - 40 * day)
        damaged(bed + 40 * day)
        assertEquals(listOf(54), pulses(listOf(store.sleepReadingSources(night(bed)))))
    }

    @Test
    fun `each night has the pulse of its own file`() {
        val nights = (0L..39L).map { bed + it * day }
        nights.forEachIndexed { i, start -> store.putRaw(file(start, 40 + i)) }
        assertEquals(List(40) { 40 + it }, pulses(store.sleepReadingSources(nights.map(::night))))
        assertEquals(List(40) { 40 + it }, nights.flatMap { pulses(listOf(store.sleepReadingSources(night(it)))) })
    }

    @Test
    fun `a file named up to three days before a night or after it can hold it, as for the sleep itself`() {
        for ((name, found) in listOf(bed - 3 * day to 54, bed + 3 * day to 54, bed - 3 * day - 1 to null, bed + 8 * 3_600 + 3 * day + 1 to null)) {
            store.writableDatabase.delete("raw_files", null, null)
            store.putRaw(named(name, file(bed, 54)))
            assertEquals("named ${name - bed} s after it", listOf(found), pulses(listOf(store.sleepReadingSources(night(bed)))))
        }
    }

    @Test
    fun `an imported night has no file to look in`() {
        store.putRaw(file(bed, 54))
        val imported = night(bed).copy(imported = true)
        assertNull(store.sleepReadingSources(imported).heartRate)
    }
}
