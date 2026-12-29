package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.data.BandMinute
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.LaidOut
import org.junit.Assert.assertTrue
import org.junit.Test

/** A page of the history is damaged on a phone in use. JUnit 4, for Robolectric. */
class DamagedInUseTest : RealUse() {
    private val store get() = app.features.health.store

    private fun minutes() = store.readableDatabase.rawQuery("SELECT count(*) FROM minutes", null).use { it.moveToFirst(); it.getLong(0) }

    @Test
    fun `a page of the history is damaged while the app is open`() {
        val now = System.currentTimeMillis() / 60_000 * 60
        for (at in now - 2 * 86_400..now step 60) band.memory.minutes[at] = BandMinute(steps = 12, heartRate = 71)
        useAtRest()
        assertTrue(await { minutes() > 2_000 })
        settle(3_000)
        println("ANTES ${minutes()} ${texts().joinToString(" | ").take(900)}")
        store.close()
        val laid = LaidOut(app.getDatabasePath("health.db"))
        val rows = laid.rows("minutes")
        println("PAGINAS ${laid.pages} $rows")
        laid.damage(rows.filterValues { it > 10 }.keys.last())
        store.notifyChanged()
        settle(6_000)
        println("DEPOIS ${runCatching { minutes() }} ${texts().joinToString(" | ").take(900)}")
        settle(6_000)
        println("MAIS ${runCatching { minutes() }} ${texts().joinToString(" | ").take(900)}")
        println("LOG ${LogBook.tail.value.takeLast(25).joinToString("\n")}")
    }
}
