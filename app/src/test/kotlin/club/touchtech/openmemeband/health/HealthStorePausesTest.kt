package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.data.BandFiles
import club.touchtech.openmemeband.data.BandSleep
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.NightPauses
import club.touchtech.openmemeband.protocol.activity.PauseNight
import java.time.ZoneId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Where in a night the beats carry the sign of pauses in the breathing, from the files the band sent. What makes a sign is tested in :protocol, with
 * [NightPauses]. JUnit 4, for Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HealthStorePausesTest {
    private lateinit var store: HealthStore

    @Before
    fun open() {
        RuntimeEnvironment.getApplication().run {
            deleteDatabase("health.db")
            filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
        }
        store = HealthStore(RuntimeEnvironment.getApplication())
    }

    @After
    fun close() = store.close()

    /** 2026-11-20 22:10 in São Paulo. */
    private val evening = 1_795_223_400L
    private val hour = 3_600L
    private val none = PauseNight(emptyList(), due = 0)

    private fun sync(vararg files: ActivityFile) = files.forEach { store.putRaw(it); HealthIngest(store).ingest(it) }

    /** Four hours of sleep from [evening], with a pause each 45 seconds in the second of them. */
    private val paused = nightFile(evening, pauses = { if (it in evening + hour until evening + 2 * hour) 45.0 else 0.0 })

    /** The night of the only day there is. */
    private fun read() = store.pauses(store.sleeps(0, Long.MAX_VALUE).byDay(ZoneId.systemDefault()).single().stretches)

    /** Which five minutes have the sign, counted from [from]. */
    private fun PauseNight.signs(from: Long = evening) = stretches.filter { it.sign }.map { ((it.start - from) / NightPauses.STRETCH_S).toInt() }

    @Test
    fun `the signs of a night are where its beats swing`() {
        sync(paused)
        val night = read()
        assertEquals((12..23).toList(), night.signs())
        assertEquals("all of it was clear", 48 to 48, night.stretches.size to night.due)
    }

    @Test
    fun `only the hours that the user gave the night are read`() {
        sync(paused)
        val start = evening + 4_530
        SleepAdjustmentsStore.save(store.context, evening, evening + 4 * hour, start, evening + 3 * hour)
        fun assertItsHours(night: PauseNight) {
            assertEquals(start, night.stretches.first().start)
            assertEquals((0..8).toList(), night.signs(start))
            assertEquals("the last 270 seconds are less than a stretch", 20 to 20, night.stretches.size to night.due)
        }
        assertItsHours(read())
        store.writableDatabase.delete("sleep_stages", null, null)
        store.notifyChanged()
        assertItsHours(read())
    }

    @Test
    fun `an hour awake in the night isn't read`() {
        // A pause each 45 seconds all night, the hour awake included.
        sync(BandFiles.sleep(listOf(BandSleep(evening, listOf(1 to 60, 0 to 60, 1 to 60))), pauses = { 45.0 }))
        val night = read()
        assertEquals((0..11) + (24..35), night.signs())
        assertEquals(24, night.due)
    }

    @Test
    fun `a night slept in two parts is told as one, by the file of each`() {
        val again = evening + 5 * hour
        val second = nightFile(again, minutes = 120, pauses = { if (it >= again + hour) 60.0 else 0.0 })
        sync(paused, second)
        val night = read()
        assertEquals((12..23) + (72..83), night.signs())
        assertEquals(48 + 24 to 48 + 24, night.stretches.size to night.due)
        assertEquals(night.stretches.sortedBy { it.start }, night.stretches)
    }

    @Test
    fun `a part of the night without beats is sleep that could not be read`() {
        sync(paused, nightFile(evening + 5 * hour, minutes = 120))
        val night = read()
        assertEquals((12..23).toList(), night.signs())
        assertEquals(48 to 48 + 24, night.stretches.size to night.due)
    }

    @Test
    fun `the beats may be in another file than the night itself`() {
        sync(paused)
        store.writableDatabase.execSQL("UPDATE sleep SET file = 'a better one, without beats'")
        assertEquals("found by the heart rate variability, which was worked out from them", (12..23).toList(), read().signs())
    }

    @Test
    fun `a night too short for a heart rate variability has them in its own`() {
        sync(nightFile(evening, minutes = 50, pauses = { 45.0 }))
        assertEquals(0, store.hrv(0, Long.MAX_VALUE).size)
        assertEquals((0..9).toList(), read().signs())
        SleepAdjustmentsStore.save(store.context, evening, evening + 3_000, evening + 600, evening + 3_000)
        store.notifyChanged()
        assertEquals("by its own hours too", (2..9).toList(), read().signs())
    }

    @Test
    fun `a night without beats has nothing to tell`() {
        sync(nightFile(evening))
        assertEquals(none, read())
    }

    @Test
    fun `nor has one whose file is lost`() {
        sync(paused)
        assertEquals(48, read().due)
        for (left in 60 downTo 1) {
            store.writableDatabase.execSQL("UPDATE raw_files SET bytes = substr(bytes, 1, $left)")
            store.notifyChanged()
            assertEquals("a file with only $left bytes left", none, read())
        }
        store.writableDatabase.delete("raw_files", null, null)
        store.notifyChanged()
        assertEquals("a file that is gone", none, read())
    }

    @Test
    fun `a sleep from another app has none, though the band was on the wrist`() {
        sync(paused)
        store.writableDatabase.execSQL("UPDATE sleep SET file = ?", arrayOf(HealthStore.IMPORT_FILE))
        assertEquals(none, read())
    }

    @Test
    fun `nor has a day with only a nap`() {
        // From one in the afternoon.
        val noon = evening - 9 * hour - 600
        sync(BandFiles.sleep(listOf(BandSleep(noon, listOf(1 to 60))), pauses = { 45.0 }))
        assertTrue("a nap", store.sleeps(0, Long.MAX_VALUE).single().nap)
        assertEquals(none, read())
    }

    @Test
    fun `a night is worked out once, until something new is stored`() {
        sync(paused)
        store.notifyChanged()
        val night = read()
        assertSame(night, read())
        assertEquals("another night has its own", none, store.pauses(emptyList()))
        store.notifyChanged()
        assertNotSame(night, read())
        assertEquals(night, read())
    }
}
