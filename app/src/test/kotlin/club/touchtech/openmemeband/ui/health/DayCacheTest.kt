package club.touchtech.openmemeband.ui.health

import java.time.LocalDate
import java.util.TimeZone
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** How often a day is read, for all who show it. */
@RunWith(RobolectricTestRunner::class)
class DayCacheTest {
    private val day = LocalDate.of(2026, 12, 15)
    private val versions = MutableStateFlow(0L)
    private val scope = CoroutineScope(Dispatchers.Default)

    /** One for each reading that began, and one for each that may end. */
    private val began = Semaphore(0)
    private val mayEnd = Semaphore(0)
    private val read = CopyOnWriteArrayList<Pair<LocalDate, Long>>()
    private val cache = DayCache(versions) { date ->
        val version = versions.value
        read += date to version
        began.release()
        mayEnd.acquire()
        version
    }

    /** What each page got, in turn. */
    private fun page(date: LocalDate): List<Long> = CopyOnWriteArrayList<Long>().also { got -> scope.launch { cache.flow(date).collect { got += it } } }

    @After
    fun close() {
        mayEnd.release(1_000)
        scope.cancel()
    }

    @Test
    fun `what is read ahead isn't read again by the page that opens meanwhile`() {
        scope.launch { cache.warm(day) }
        begins()
        val shown = page(day)
        goesOn()
        mayEnd.release(10)
        sees("the page") { shown.toList() == listOf(0L) }
        assertEquals(listOf(day to 0L), read)
        assertEquals(0L, cache.cached(day))
    }

    @Test
    fun `a day that changes while it is being read is read once more, however often it changed`() {
        val shown = page(day)
        begins()
        repeat(5) {
            versions.update { it + 1 }
            goesOn()
        }
        mayEnd.release(10)
        sees("the newest") { shown.lastOrNull() == 5L }
        assertEquals(listOf(day to 0L, day to 5L), read)
    }

    @Test
    fun `the days beside it are read at the same time`() {
        page(day)
        page(day.minusDays(1))
        begins()
        begins()
        assertEquals(setOf(day, day.minusDays(1)), read.map { it.first }.toSet())
    }

    @Test
    fun `a page that is gone doesn't keep the next one waiting for its turn`() {
        val shown = page(day)
        begins()
        val gone = List(3) { scope.launch { cache.warm(day) } }
        goesOn()
        gone.forEach { it.cancel() }
        versions.update { it + 1 }
        goesOn()
        mayEnd.release(10)
        sees("the newest") { shown.lastOrNull() == 1L }
        assertEquals(listOf(day to 0L, day to 1L), read)
    }

    /** It was read with what was still to come of it, and the clock doesn't make it old for a minute. */
    @Test
    fun `a day that has ended meanwhile is read again`() {
        val home = TimeZone.getDefault()
        fun at(zone: String) = TimeZone.setDefault(TimeZone.getTimeZone(zone))
        mayEnd.release(10)
        try {
            // The same time in both, a day apart.
            at("Etc/GMT+11")
            val today = LocalDate.now()
            page(today)
            sees("today") { read.size == 1 }
            at("Etc/GMT-13")
            page(today)
            sees("the day that ended") { read.size == 2 }
        } finally {
            TimeZone.setDefault(home)
        }
    }

    private fun begins() = assertTrue("no reading began", began.tryAcquire(10, TimeUnit.SECONDS))

    /** Time for the others to ask and to begin a reading of their own, if they do. */
    private fun goesOn() = Thread.sleep(50)

    private fun sees(what: String, there: () -> Boolean) {
        val limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!there() && System.nanoTime() < limit) Thread.sleep(5)
        assertTrue("$what never came; read: $read", there())
    }
}
