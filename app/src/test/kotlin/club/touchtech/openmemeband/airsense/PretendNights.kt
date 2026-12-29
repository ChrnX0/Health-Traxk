package club.touchtech.openmemeband.airsense

import club.touchtech.openmemeband.protocol.airsense.AirSensePages
import club.touchtech.openmemeband.protocol.airsense.AirSenseSettings
import club.touchtech.openmemeband.protocol.airsense.AirSenseSignal
import club.touchtech.openmemeband.protocol.airsense.AirSenseSummary
import club.touchtech.openmemeband.protocol.airsense.PretendPages
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

private const val MINUTE = 60_000L
private const val DAY = 86_400_000L

/**
 * A night in the memory of a pretend machine, in each of its logs: the mask on in each of [times] (from when, for how many minutes), with about one event
 * an hour. In place of what was there of that same day. All the numbers are those of [PretendPages.day]: half of the time at 10.2 cmH₂O and 12 L/min lost,
 * 95 % of it at 11.4 and 26.4. With [doubtful] the log of each minute has twice the leak that the day says.
 */
internal fun PretendAirSense.sleep(evening: LocalDate, vararg times: Pair<LocalTime, Int> = arrayOf(LocalTime.of(23, 0) to 450), doubtful: Boolean = false, zone: ZoneId = ZoneId.of("America/Sao_Paulo")) {
    val noon = evening.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
    val sessions = times.map { (from, minutes) -> evening.plusDays(if (from.hour < 12) 1 else 0).atTime(from).atZone(zone).toInstant().toEpochMilli() to minutes }
    val events = sessions.flatMap { (start, minutes) ->
        List((minutes * 0.9 / 60).roundToInt()) { Triple(listOf(4, 3, 2, 4, 2)[it % 5], start + (it + 1) * 55 * MINUTE + 13_000, 11_000 + it * 1_000) }
    }
    fun keep(log: String, pages: List<Pair<Long, ByteArray>>) {
        logs[log] = (logs[log].orEmpty().filter { it.first !in noon until noon + DAY } + pages).sortedBy { it.first }
    }
    fun counts(low: Int, high: Int, minutes: Int) = List(minutes) { if (it % 10 == 9) high else low }
    keep(AirSenseSummary.LOG, listOf(noon to PretendPages.day(noon, sessions)))
    keep(AirSensePages.EVENTS, events.map { it.second to PretendPages.events(it) })
    keep(AirSensePages.MACHINE, sessions.map { (start, minutes) ->
        val end = start + minutes * MINUTE
        start to PretendPages.status(3 to start + 7_000, 7 to start + 9_000, 8 to end - 4_000, 2 to end - 3_000)
    })
    keep(AirSensePages.MINUTES, sessions.map { (start, minutes) ->
        val times2 = if (doubtful) 2 else 1
        start to PretendPages.minutes(
            start, Triple(1, 4, counts(10 * times2, 22 * times2, minutes)), Triple(2, 4, counts(51, 57, minutes)), Triple(3, 2, counts(36, 43, minutes)),
            Triple(4, 4, counts(58, 77, minutes)), Triple(6, 8, counts(18, 28, minutes)),
        )
    })
    // In steps of 0.2 L/s and of 0.2 cmH₂O.
    keep(AirSenseSignal.LEAK.log, sessions.map { (start, minutes) -> start to PretendPages.stretch(AirSenseSignal.LEAK, start, counts(1, 2, minutes).flatMap { value -> List(30) { value } }) })
    keep(AirSenseSignal.INSPIRATORY_PRESSURE.log, sessions.map { (start, minutes) -> start to PretendPages.stretch(AirSenseSignal.INSPIRATORY_PRESSURE, start, counts(51, 57, minutes).flatMap { value -> List(30) { value } }) })
}

/** AutoSet between 7 and 15 cmH₂O from [day] at noon on. */
internal fun PretendAirSense.set(day: LocalDate, zone: ZoneId = ZoneId.of("America/Sao_Paulo")) {
    val at = day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
    logs[AirSenseSettings.LOG] = logs[AirSenseSettings.LOG].orEmpty() + (at to PretendPages.settings(at, 1, mapOf(PretendPages.AUTOSET)))
}

/** The machines that are [near] a phone, each of which calls while nobody has it. */
internal class PretendAirSenseAir(vararg machines: PretendAirSense) : AirSenseAir {
    val near = CopyOnWriteArrayList(machines.toList())

    /** Why the phone can't listen. */
    @Volatile var trouble: AirSenseTrouble? = null

    /** Another app of the phone has one of them. */
    @Volatile var held = false

    /** The names that somebody listened for, in order. */
    val listened = CopyOnWriteArrayList<String?>()
    val links = CopyOnWriteArrayList<Pair<PretendAirSense, PretendAirSenseLink>>()

    override fun calls(name: String?): Flow<AirSenseNear> = flow {
        listened += name
        while (true) {
            trouble?.let { throw AirSenseError(it, "the test wants it so") }
            for (machine in near) if (links.none { (whose, link) -> whose === machine && link.up }) emit(AirSenseNear(machine.mac, machine.airName))
            delay(250)
        }
    }

    override fun isHeld(): Boolean = held

    override suspend fun connect(address: String): AirSenseLink {
        delay(400)
        val machine = near.firstOrNull { it.mac == address } ?: throw AirSenseError(AirSenseTrouble.LOST, "it went away")
        check(links.none { (whose, link) -> whose === machine && link.up }) { "two links with one machine, which has only one" }
        return PretendAirSenseLink(machine).also { links += machine to it }
    }
}
