package club.touchtech.openmemeband.ui

import android.content.Context
import androidx.core.content.edit
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.breathing
import club.touchtech.openmemeband.health.markParsed
import club.touchtech.openmemeband.health.motion
import club.touchtech.openmemeband.health.nightFile
import club.touchtech.openmemeband.health.putRaw
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.sleeps
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Test

/** The first start after an update: the files of past nights are still there, and nobody has to ask for what the new version reads in them. */
class FirstStartTest : RealUse() {
    private val store get() = app.features.health.store

    @Test
    fun `past nights get what earlier versions left out of their files`() {
        open()
        val start = System.currentTimeMillis() / 1000 - 30 * 3600
        val file = nightFile(start, moves = listOf(3_600, 9_000)) { 14.0 }
        store.putRaw(file)
        store.markParsed(file.id, ok = true, note = null)
        store.putSleep(HealthStore.Sleep(start, start + 14_400, 0, 0, 240, 0, 0, null, null, null, nap = false, source = 8), emptyList(), file.id.key())
        // Those versions took no note of having done it.
        app.getSharedPreferences("activity_sync", Context.MODE_PRIVATE).edit(commit = true) {
            remove("summary_fields_backfill")
            remove("sleep_motion_backfill")
            remove("breathing_from_beats")
        }
        closedByAndroid()
        open()
        fun told(what: Any, there: Boolean) = assertTrue("$what", there)
        val inBed = await { store.sleeps(0, Long.MAX_VALUE).single().inBed == start }
        told(store.sleeps(0, Long.MAX_VALUE), inBed)
        val moved = await { store.motion(0, Long.MAX_VALUE).singleOrNull()?.night?.moves == 2 }
        told(store.motion(0, Long.MAX_VALUE), moved)
        val breathed = await { store.breathing(0, Long.MAX_VALUE).singleOrNull()?.let { abs(it.rate - 14.0) < 0.3 } == true }
        told(store.breathing(0, Long.MAX_VALUE), breathed)
    }

    @Test
    fun `what only earlier versions kept leaves the phone`() {
        open()
        val old = listOf("files/todos.json", "shared_prefs/star_nudge.xml").map { File(app.dataDir, it) }
        closedByAndroid { old.forEach { it.apply { parentFile!!.mkdirs() }.writeText("<map />") } }
        open()
        val gone = await { old.none { it.exists() } }
        assertTrue("${old.filter { it.exists() }}", gone)
    }
}
