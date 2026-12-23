package club.touchtech.openmemeband.ui

import android.content.Context
import androidx.core.content.edit
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.breathing
import club.touchtech.openmemeband.health.markParsed
import club.touchtech.openmemeband.health.nightFile
import club.touchtech.openmemeband.health.putOldBreathing
import club.touchtech.openmemeband.health.putRaw
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.sleeps
import org.junit.Assert.assertTrue
import org.junit.Test

/** The first start after an update: the files of past nights are still there, and nobody has to ask for what the new version reads in them. */
class FirstStartTest : RealUse() {
    private val store get() = app.features.health.store

    @Test
    fun `past nights get what earlier versions left out of their files`() {
        open()
        val start = System.currentTimeMillis() / 1000 - 30 * 3600
        val file = nightFile(start, moves = listOf(3_600, 9_000))
        store.putRaw(file)
        store.markParsed(file.id, ok = true, note = null)
        store.putSleep(HealthStore.Sleep(start, start + 14_400, 0, 0, 240, 0, 0, null, null, null, nap = false, source = 8), emptyList(), file.id.key())
        store.putOldBreathing(start, start + 14_400, 15.3, file.id.key())
        // Those versions took no note of having done it.
        app.getSharedPreferences("activity_sync", Context.MODE_PRIVATE).edit(commit = true) {
            remove("summary_fields_backfill")
            remove("sleep_motion_backfill")
        }
        closedByAndroid()
        open()
        assertTrue("${store.sleeps(0, Long.MAX_VALUE)}", await { store.sleeps(0, Long.MAX_VALUE).single().inBed == start })
        assertTrue("${store.breathing(0, Long.MAX_VALUE)}", await { store.breathing(0, Long.MAX_VALUE).map { it.average } == listOf(14.0) })
    }
}
