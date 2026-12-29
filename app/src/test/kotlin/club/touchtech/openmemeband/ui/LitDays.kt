package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import org.junit.Assert.assertTrue
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import org.junit.After

/** The app after days in which the band measured light and movement. */
abstract class LitDays : RealUse() {
    // Asked each time: atHour() moves the phone to another place.
    protected val zone get() = ZoneId.systemDefault()
    protected val today get() = LocalDate.now()

    /** Over, whatever the hour these tests run at, and so is the day after it. */
    protected val day get() = today.minusDays(2)

    protected fun at(hour: Int, minute: Int = 0, date: LocalDate = day) = date.atTime(hour, minute).atZone(zone).toEpochSecond()
    private fun offset(at: Long) = zone.rules.getOffset(Instant.ofEpochSecond(at)).totalSeconds

    /** The band on the wrist from [from] until [until]. The [light] and the [movement] of a minute are given by how many came before it. */
    protected fun worn(from: Long, until: Long, light: (Int) -> Int, movement: (Int) -> Int = { 2_000 }) = app.features.health.store.putMinutes(
        offset(from), (from until until step 60).mapIndexed { i, t -> MinuteSample(t, heartRate = 70, light = light(i), bodyMomentum = movement(i)) },
    )

    /** Asleep, turning over once an hour, with the band's clock [ahead] of this phone's by so many hours. Without a [light] the band wasn't measuring it. */
    protected fun slept(from: Long, until: Long, light: ((Int) -> Int)? = { 0 }, nap: Boolean = false, ahead: Int = 0) {
        if (light != null) worn(from, until, light) { if (it % 60 == 30) 400 else 0 }
        val sleep = HealthStore.Sleep(from, until, offset(from) + ahead * 3_600, null, null, null, null, null, null, null, nap)
        app.features.health.store.putSleep(sleep, emptyList(), "band")
    }

    /**
     * An evening at home, the night after it, with a lamp on for a while, and a [day] with a window at breakfast, a bright room
     * in the morning, the sun at noon and a walk late in the afternoon. The band's clock was [ahead] of this phone's in that night.
     */
    protected fun aDay(ahead: Int = 0) {
        worn(at(20, date = day.minusDays(1)), at(23, date = day.minusDays(1)), light = { if (it < 130) 40 else 5 })
        slept(at(23, date = day.minusDays(1)), at(7), light = { if (it in 252 until 277) 120 else 0 }, ahead = ahead)
        val light = { minute: Int ->
            when (minute) {
                in 7 * 60 + 40 until 7 * 60 + 50 -> 1_200
                in 9 * 60 until 12 * 60 -> 400
                in 12 * 60 until 12 * 60 + 35 -> 22_000
                in 17 * 60 until 17 * 60 + 50 -> 1_500
                in 22 * 60 until 24 * 60 -> 8
                else -> 120
            }
        }
        worn(at(7), at(0, date = day.plusDays(1)), { light(7 * 60 + it) }, { if (7 * 60 + it in 18 * 60 until 19 * 60) 5_200 else 2_000 })
    }

    /** Two weeks of days all alike: up from seven to eleven at night. */
    protected fun twoWeeks() = (0L until 14).map(day::minusDays).forEach { date ->
        slept(at(23, date = date.minusDays(1)), at(7, date = date))
        worn(at(7, date = date), at(23, date = date), { 300 })
    }.also { slept(at(23), at(0, date = day.plusDays(1))) }

    protected fun says(text: String) = assertExactly(text)

    /** Free once the other one, who has the database for itself, is told to go. */
    private var goes = CountDownLatch(0)
    private var other: Thread? = null

    /** Someone else has the database for so long that nothing can be read, as after an update that changes it. */
    protected fun busyDatabase() {
        val database = app.features.health.store.writableDatabase
        val has = CountDownLatch(1)
        goes = CountDownLatch(1)
        other = thread {
            database.beginTransaction()
            has.countDown()
            goes.await()
            database.endTransaction()
        }
        has.await()
    }

    @After
    fun freeDatabase() {
        goes.countDown()
        other?.join()
    }
}
