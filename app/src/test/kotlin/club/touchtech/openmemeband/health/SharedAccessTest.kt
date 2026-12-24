package club.touchtech.openmemeband.health

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import club.touchtech.openmemeband.data.SharedAccess
import club.touchtech.openmemeband.data.SharedDataProvider
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.data.AccessGrant
import club.touchtech.openmemeband.protocol.data.AccessGrants.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** Nothing is readable without a good key, and every try is noted. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class SharedAccessTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun `a key opens only what it names, until it is taken back`() {
        val provider = Robolectric.setupContentProvider(SharedDataProvider::class.java, SharedAccess.authority(context))
        fun read(path: String, key: String?) =
            provider.query(Uri.parse("content://${SharedAccess.authority(context)}/$path"), null, null, key?.let { arrayOf(it) }, null).use { it.count }

        assertThrows(SecurityException::class.java) { read("steps", null) }
        val key = SharedAccess.create(context, "Tasker", setOf(AccessGrant.Scope.STEPS), validDays = 1, pastDays = 7)
        assertEquals(0, read("steps", key))
        assertThrows(SecurityException::class.java) { read("sleep", key) }
        assertThrows(SecurityException::class.java) { read("cycle", key) }

        assertFalse("the key itself is never stored", File(context.filesDir, "shared_access.json").readText().contains(key))
        SharedAccess.revoke(context, SharedAccess.grants(context).single().id)
        assertThrows(SecurityException::class.java) { read("steps", key) }

        val outcomes = SharedAccess.reads(context).map { it.outcome }
        assertEquals(listOf(Outcome.ALLOWED, Outcome.OUT_OF_SCOPE, Outcome.REVOKED, Outcome.UNKNOWN_KEY), outcomes.sortedBy { it.name })
        SharedAccess.forget(context, SharedAccess.grants(context).single().id)
        assertEquals(listOf(Outcome.UNKNOWN_KEY), SharedAccess.reads(context).map { it.outcome })
    }

    @Test
    fun `another app reads the night and the workout that the app shows`() {
        val store = HealthStore.get(context)
        val start = System.currentTimeMillis() / 1000 - 2 * 86_400
        // As the band sends one: with its stages and no score. The app gives it one, and has no distance for lifting weights.
        val night = HealthStore.Sleep(start, start + 8 * 3_600, 0, 100, 280, 90, 10, null, 55, 96, false)
        store.putSleep(night, listOf(HealthStore.Stage(start, start + 28_800, SleepStage.LIGHT)), "shared-night")
        store.writableDatabase.insertOrThrow("workouts", null, ContentValues().apply {
            listOf("start" to start + 36_000, "end_ts" to start + 37_800, "tz" to 0, "sport" to 308, "file_subtype" to 8, "distance_m" to 350, "kcal" to 240)
                .forEach { (column, value) -> put(column, value.toLong()) }
        })
        store.putMinutes(0, List(31) { MinuteSample(start + 36_000 + it * 60, heartRate = 120 + it) })
        val provider = Robolectric.setupContentProvider(SharedDataProvider::class.java, SharedAccess.authority(context))
        val key = SharedAccess.create(context, "Tasker", setOf(AccessGrant.Scope.SLEEP, AccessGrant.Scope.WORKOUTS), validDays = 1, pastDays = 7)
        fun row(path: String) =
            provider.query(Uri.parse("content://${SharedAccess.authority(context)}/$path?from=$start&to=${start + 40_000}"), null, null, arrayOf(key), null).use { c ->
                assertEquals(1, c.count)
                c.moveToFirst()
                c.columnNames.withIndex().associate { (i, name) -> name to c.getString(i) }
            }
        assertEquals(SleepScores.of(store, night, store.stages(night))!!.value.toString(), row("sleep")["score"])
        val workout = row("workouts")
        assertEquals("240", workout["kcal"])
        assertNull(workout["distance_m"])
        assertEquals("that of its minutes, as it came without one", listOf("135", "150"), listOf(workout["avg_hr"], workout["max_hr"]))
    }
}
