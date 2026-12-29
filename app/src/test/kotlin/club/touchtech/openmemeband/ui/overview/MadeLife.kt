package club.touchtech.openmemeband.ui.overview

import android.content.Context
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.LifeModeStore
import club.touchtech.openmemeband.health.OmronOwner
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.WellbeingStore
import club.touchtech.openmemeband.health.putBreaths
import club.touchtech.openmemeband.health.putCpap
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.health.putHrv
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putOmron
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.health.putWorkout
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.protocol.activity.LifeModes
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.protocol.cpap.MachineEvent
import club.touchtech.openmemeband.protocol.omron.BodyReading
import club.touchtech.openmemeband.protocol.omron.OmronReading
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import club.touchtech.openmemeband.protocol.omron.PressureReading
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** Another app that somebody has. */
internal const val WATCH = "com.watch"

/** Puts somebody's days in the [store], as the band, the own devices and other apps would. Each day is told by how many days ago it was. */
internal class MadeLife(private val store: HealthStore) {
    private val zone get() = ZoneId.systemDefault()
    private val today get() = LocalDate.now(zone)

    fun day(back: Long) = today.minusDays(back).toEpochDay()
    fun time(back: Long, time: String): LocalDateTime = today.minusDays(back).atTime(LocalTime.parse(time))
    fun at(back: Long, time: String) = time(back, time).atZone(zone).toEpochSecond()
    fun offset(at: Long) = zone.rules.getOffset(Instant.ofEpochSecond(at)).totalSeconds

    fun other(kind: String, back: Long, value: Double, second: Double? = null, third: Double? = null, app: String = WATCH, time: String = "12:00") = at(back, time).let {
        ExternalRow("$app$kind$it", kind, it, if (kind == "sleep") it + 25_200 else it, null, value, second, third, app = app)
    }

    fun others(rows: List<ExternalRow>) = store.putExternal(rows, 1)

    fun kept(vararg readings: OmronReading) =
        store.putOmron(readings.mapIndexed { i, it -> OmronRecord(i, byteArrayOf(i.toByte()), it) }, OmronOwner("5f1c09aa", 0), zone)

    fun weighed(back: Long, kg: Double, fat: Double? = null) =
        BodyReading(time(back, "07:10"), kg, fat, muscle = null, visceral = null, bmr = 1_700 + back.toInt(), bmi = null, number = 1_000 - back.toInt())

    fun taken(back: Long, time: String, systolic: Int, diastolic: Int) =
        PressureReading(time(back, time), systolic, diastolic, 62, moved = false, irregular = false, cuffWell = true, wristWell = true)

    /** What somebody writes down: three symptoms, the last of them long ago, a night of illness, and a trip. */
    fun noted(context: Context) {
        WellbeingStore.save(context, Wellbeing.Symptom("a", "Enxaqueca", at(3, "15:30"), 4, 95, "Depois do almoço"))
        WellbeingStore.save(context, Wellbeing.Symptom("b", "Azia", at(12, "22:10"), 2, null))
        WellbeingStore.save(context, Wellbeing.Symptom("c", "Tontura", at(40, "09:00"), 3, null))
        SleepDiaryStore.save(context, day(11), SleepDiaryStore.Entry(quality = 2, factors = setOf(SleepDiaryStore.Factor.ILLNESS.key, SleepDiaryStore.Factor.CAFFEINE.key)))
        LifeModeStore.save(context, LifeModes.Period("trip", LifeMode.TRAVEL, day(36), day(33)))
    }

    /** The night that ended [back] days ago at seven, and all that the band tells of it. */
    fun night(back: Long, asleep: Int = 440, resting: Int = 55, hrv: Double = 45.0, breaths: Double = 14.5, spo2: Int = 96) {
        val end = at(back, "07:00")
        val awake = 12
        val start = end - (asleep + awake) * 60
        var next = start
        val stages = listOf(SleepStage.DEEP to 80, SleepStage.LIGHT to asleep - 180, SleepStage.AWAKE to awake, SleepStage.REM to 100)
            .map { (stage, minutes) -> HealthStore.Stage(next, next + minutes * 60, stage).also { next = it.end } }
        store.putSleep(HealthStore.Sleep(start, end, offset(end), 80, asleep - 180, 100, awake, null, 56, spo2, false, inBed = start - 60 * (5 + back % 9)), stages, "night$back")
        store.putHrv(HealthStore.Hrv(start, end, offset(end), hrv, 60, 50), "night$back")
        store.putBreaths(start, end, offset(end), breaths, "night$back")
        store.putMinutes(offset(end), (start until end step 600).map { MinuteSample(it, heartRate = if (it in start + 7_200 until start + 10_800) 48 + (back % 5).toInt() else 60) })
        at(back, "00:00").let { store.putSummary(DailySummary(it, offset(it), restingHr = resting), it + 80_000) }
    }

    /** The band on from eight to ten in the evening, with some of everything it counts in a day, and a walk of so many steps in each ten minutes. */
    fun worn(back: Long, resting: Int = 55, walk: Int = 900) {
        val from = at(back, "08:00")
        store.putMinutes(offset(from), List(14 * 6) { i ->
            val busy = i in 12 until 14 + (back % 4).toInt()
            MinuteSample(from + i * 600, steps = if (busy) walk else 20 + (back % 7).toInt(), distanceM = 60, activeKcal = 4, heartRate = if (busy) 118 else 70, stress = 20 + (back % 6).toInt(), intensity = if (busy) 3 else 7)
        })
        val midnight = at(back, "00:00")
        store.putSummary(
            DailySummary(midnight, offset(midnight), restingHr = resting, avgHr = if (back % 2 == 0L) 72 + (back % 3).toInt() else null, avgStress = if (back % 3 == 0L) 28 else null, standingMask = (1 shl (6 + back % 5).toInt()) - 1),
            midnight + 80_000,
        )
    }

    /**
     * Nine weeks with something to say of each part of the health. In the last four there were more steps, the pulse at rest went down and so did the weight. The pressure is high, the
     * sleep and the nights on the CPAP are as long as they should be, there are only three days of glucose, and the last glass of water was told long ago.
     */
    fun whole() {
        for (back in 62L downTo 0) {
            val resting = (if (back < 28) 52 else 58) + (back % 3).toInt()
            night(back, asleep = 440 + (back * 7 % 40).toInt(), resting = resting, hrv = 44.0 + back % 5, breaths = 14.4 + back % 3 * 0.2)
            if (back > 0) worn(back, resting, walk = if (back <= 28) 1_500 else 900)
        }
        for (back in listOf(40L, 19L, 5L)) at(back, "18:00").let {
            store.putWorkout(HealthStore.Workout(it, it + 1_800, offset(it), 1, 1, 1_800, null, null, null, null, null, null, null, null, null, null, null, null).copy(vo2max = 44), "run$it")
        }
        kept(*(0L..62).map { weighed(it, 78 + it * 0.08, fat = 24.0) }.toTypedArray())
        kept(*(1L..9).flatMap { listOf(taken(it, "07:10", 134, 84), taken(it, "07:12", 136, 86), taken(it, "19:10", 136, 86), taken(it, "19:12", 138, 88)) }.toTypedArray())
        store.putCpap((0L..40).map { CpapNight(today.minusDays(it + 1), 380 + (it * 13 % 60).toInt(), 2.0 + it % 4 * 0.3, maskTimes = 1, machine = listOf(MachineEvent("maskOn", 1))) })
        others(
            (1L..3).map { other("glucose", it, 92.0 + it) } + other("water", 75, 700.0) + (1L..40).map { other("steps", it, 7_000.0 + it * 10) } +
                (1L..12).map { other("mindfulness", it, 6.0 + it % 3) },
        )
        store.notifyChanged()
        store.notifyCopied()
    }
}
