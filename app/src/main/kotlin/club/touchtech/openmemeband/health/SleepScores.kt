package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.SleepScore
import club.touchtech.openmemeband.protocol.activity.SleepStage
import java.time.Instant
import java.time.ZoneId

/** A night's sleep score. [estimated] when the app worked it out (the band or Mi Fitness gave none). */
data class NightScore(val value: Int, val estimated: Boolean)

/**
 * Sleep scores for stored nights: the band's or an imported Mi Fitness score when there is one,
 * otherwise [SleepScore]'s estimate. Naps and sleeps under 3 h get none. A night slept in stretches is scored
 * whole ([whole]), never by its longest one.
 */
object SleepScores {
    /**
     * [earlier] are other stored sessions (any order, may include [sleep] itself); the previous
     * night among them sets the regularity points.
     */
    fun of(sleep: HealthStore.Sleep, stages: List<HealthStore.Stage>, earlier: List<HealthStore.Sleep>): NightScore? {
        sleep.score?.let { return NightScore(it, estimated = false) }
        if (sleep.nap) return null
        fun fromStages(stage: SleepStage) = stages.filter { it.stage == stage }.sumOf { (it.end - it.start).toInt() } / 60
        val hasStages = stages.isNotEmpty()
        val deep = sleep.deepMin ?: if (hasStages) fromStages(SleepStage.DEEP) else return null
        val light = sleep.lightMin ?: if (hasStages) fromStages(SleepStage.LIGHT) else return null
        val rem = sleep.remMin ?: if (hasStages) fromStages(SleepStage.REM) else 0
        val awake = sleep.awakeMin ?: fromStages(SleepStage.AWAKE)
        val night = SleepScore.Night(
            deepMin = deep,
            lightMin = light,
            remMin = rem,
            awakeMin = awake,
            wakeCount = if (hasStages) wakeUps(stages) else if (awake > 0) 1 else 0,
            bedtime = sleep.start,
            zoneOffsetSeconds = sleep.tz,
            lastStage = stages.lastOrNull { it.stage != SleepStage.OUT_OF_BED }?.stage,
            previousBedtime = previousBedtime(sleep, earlier),
        )
        return SleepScore.score(night)?.let { NightScore(it, estimated = true) }
    }

    /** The same, reading the night before from [store]. Call off the main thread. */
    fun of(store: HealthStore, sleep: HealthStore.Sleep, stages: List<HealthStore.Stage>): NightScore? =
        if (sleep.score != null || sleep.nap) of(sleep, stages, emptyList()) else of(sleep, stages, store.sleeps(sleep.start - 2 * 86_400L, sleep.start))

    /** Times awake between the first and the last stretch asleep. */
    internal fun wakeUps(stages: List<HealthStore.Stage>): Int {
        fun asleep(s: SleepStage) = s != SleepStage.AWAKE && s != SleepStage.OUT_OF_BED
        val first = stages.indexOfFirst { asleep(it.stage) }
        val last = stages.indexOfLast { asleep(it.stage) }
        if (first < 0 || last <= first) return 0
        var count = 0
        for (i in first + 1..last) if (!asleep(stages[i].stage) && asleep(stages[i - 1].stage)) count++
        return count
    }

    /** When the night before began, if it had 3 h or more. */
    private fun previousBedtime(sleep: HealthStore.Sleep, earlier: List<HealthStore.Sleep>): Long? {
        val zone = ZoneId.systemDefault()
        val dayBefore = Instant.ofEpochSecond(sleep.end).atZone(zone).toLocalDate().minusDays(1)
        return earlier.filter { it.start < sleep.start && it.end > sleep.start - 3 * 86_400L }.byDay(zone)
            .firstOrNull { night -> night.date == dayBefore && night.stretches.sumOf(::asleepMin) >= SleepScore.MIN_ASLEEP_MIN }
            ?.first?.start
    }

    private fun asleepMin(s: HealthStore.Sleep): Int =
        listOfNotNull(s.deepMin, s.lightMin, s.remMin).takeIf { it.isNotEmpty() }?.sum() ?: ((s.end - s.start) / 60).toInt()
}
