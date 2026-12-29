package club.touchtech.openmemeband.airsense

import club.touchtech.openmemeband.health.CpapRead
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.cpapReadTo
import club.touchtech.openmemeband.health.cpapSettings
import club.touchtech.openmemeband.health.deletedCpap
import club.touchtech.openmemeband.health.putCpapRead
import club.touchtech.openmemeband.health.putCpapSettings
import club.touchtech.openmemeband.protocol.airsense.AirSenseDay
import club.touchtech.openmemeband.protocol.airsense.AirSenseName
import club.touchtech.openmemeband.protocol.airsense.AirSensePages
import club.touchtech.openmemeband.protocol.airsense.AirSenseSettings
import club.touchtech.openmemeband.protocol.airsense.AirSenseSignal
import club.touchtech.openmemeband.protocol.airsense.AirSenseSummary
import club.touchtech.openmemeband.protocol.airsense.SignalPage
import club.touchtech.openmemeband.protocol.airsense.SignalRun
import club.touchtech.openmemeband.protocol.airsense.StoredEvent
import club.touchtech.openmemeband.protocol.airsense.byMinute
import club.touchtech.openmemeband.protocol.airsense.doubtful
import club.touchtech.openmemeband.protocol.airsense.night
import club.touchtech.openmemeband.protocol.airsense.off
import club.touchtech.openmemeband.protocol.airsense.wants
import club.touchtech.openmemeband.protocol.cpap.CpapMinute
import club.touchtech.openmemeband.protocol.cpap.MachineEvent
import java.time.Instant
import kotlin.math.abs
import kotlin.math.roundToInt

/** Where a visit writes down what it brings. */
internal interface AirSenseNotes {
    val memory: AirSenseMemory

    /** Does all of [write], and nothing of it if the reading was stopped meanwhile. [change] is of what is remembered. */
    fun keep(change: (AirSenseMemory) -> AirSenseMemory, write: () -> Unit = {})

    /** The number under the machine, which it only says once it is open. */
    fun isNumbered(serial: String)

    fun told(step: AirSenseStep)
}

/**
 * Reads what is new on a machine, over a [session] that is open. First what it added up of each day by itself, which is little and makes all the nights
 * known. Then the logs of the nights that are new or that grew, the last one first: they are most of the way, and the link may fall on it.
 */
internal class AirSenseVisit(private val session: AirSenseSession, private val store: HealthStore, private val notes: AirSenseNotes, private val now: () -> Instant) {
    /** By how many seconds its clock is ahead of the phone's. */
    private var ahead: Int? = null
    private val doubts = sortedSetOf<String>()

    /** What the two logs that are read for many nights at once had. */
    private var events = emptyList<StoredEvent>()
    private var moments = emptyList<MachineEvent>()

    /** Returns how many nights were new or had grown. [onProven] is told when what one of them had adds up to what the machine says of it. */
    suspend fun read(onProven: () -> Unit): Int {
        val state = session.state()
        state.serial?.let(notes::isNumbered)
        if (state.treating) throw treating()
        val about = answered { session.about() }
        ahead = answered { session.clockAhead() }?.let { (it.toMillis() / 1000.0).roundToInt() }
        notes.keep({ before ->
            // Something else may give what the one before didn't.
            val same = about?.version == null || about.version == before.version
            before.copy(
                product = AirSenseName.readable(about?.product) ?: before.product, version = about?.version ?: before.version, clockAhead = ahead ?: before.clockAhead,
                logs = if (same) before.logs else before.logs.filterValues { it },
            )
        })
        // Hours off only moves the hours. Beyond the time zones that there are, nobody knows of which day anything is.
        if (abs(ahead ?: 0) > MOST_OFF_S) throw AirSenseError(AirSenseTrouble.CLOCK, "its clock is $ahead s off")
        notes.told(AirSenseStep.Reading(0, 0))
        val days = days()
        settings()
        val nights = waiting(days)
        val after = days.maxOfOrNull { it.start }?.let { it / 1000 - AGAIN_S }
        notes.keep({ memory ->
            val oldest = days.minOfOrNull { it.evening.toEpochDay() }
            memory.copy(
                from = nights.lastOrNull()?.let { it.start / 1000 } ?: after, left = nights.size, first = listOfNotNull(memory.first, oldest).minOrNull(),
                newest = days.filter { it.minutes > 0 }.maxOfOrNull { it.evening.toEpochDay() } ?: memory.newest,
            )
        }) { store.putCpapRead(nights.mapNotNull { told(it, readTo = null) }) }
        var done = 0
        var proven = false
        for ((nth, stretch) in stretches(nights).withIndex()) {
            notes.told(AirSenseStep.Reading(done, nights.size))
            // Whoever put the mask on again meanwhile is left alone.
            if (nth > 0 && session.state().treating) throw treating()
            val read = logs(nth, stretch, nights)
            done += stretch.size
            notes.keep({ it.copy(left = nights.size - done) }) { store.putCpapRead(read) }
            if (!proven && read.any { !it.night.breathing.isNullOrEmpty() }) {
                proven = true
                onProven()
            }
        }
        notes.keep({ it.copy(from = after ?: it.from, left = 0, doubts = doubts.joinToString().ifEmpty { null }) })
        return nights.size
    }

    private fun treating() = AirSenseError(AirSenseTrouble.TREATING, "it is treating somebody")

    /** What is nice to know, and no reason to leave without the nights. */
    private suspend fun <T> answered(ask: suspend () -> T): T? = try {
        ask()
    } catch (e: AirSenseError) {
        if (e.trouble != AirSenseTrouble.SILENT) throw e
        null
    }

    // --- the days and the settings ---

    private suspend fun days(): List<AirSenseDay> {
        val days = LinkedHashMap<Long, AirSenseDay>()
        val given = session.read(AirSenseSummary.LOG, notes.memory.from?.let(Instant::ofEpochSecond) ?: FIRST) { page ->
            AirSenseSummary.days(page).forEach { days[it.start] = it }
            true
        }
        if (!given) throw AirSenseError(AirSenseTrouble.SILENT, "it doesn't give its days")
        return days.values.toList()
    }

    private suspend fun settings() {
        // Whoever reads all the days again may have lost older changes too.
        val before = store.cpapSettings().lastOrNull()?.applied?.takeIf { notes.memory.from != null }
        val changes = ArrayList<AirSenseSettings>()
        given(AirSenseSettings.LOG, before?.let(Instant::ofEpochSecond) ?: FIRST) { page -> changes += AirSenseSettings.changes(page); true }
        if (changes.isNotEmpty()) notes.keep({ it }) { store.putCpapSettings(changes) }
    }

    // --- the nights ---

    /** Those of the [days] that have something that isn't here yet, the last one first. */
    private fun waiting(days: List<AirSenseDay>): List<AirSenseDay> {
        val readTo = store.cpapReadTo()
        val deleted = store.deletedCpap()
        return days.filter { it.minutes > 0 && it.evening !in deleted && readTo[it.evening] != it.over }.sortedByDescending { it.start }
    }

    /** When the mask last came off, Unix seconds by the machine's clock. */
    private val AirSenseDay.over: Long get() = (off ?: updated ?: (start + DAY_MS)) / 1000

    private fun stretches(nights: List<AirSenseDay>): List<List<AirSenseDay>> {
        val before = nights.drop(1)
        return listOfNotNull(nights.take(1).ifEmpty { null }) + before.groupBy { (before.first().start - it.start) / (STRETCH_DAYS * DAY_MS) }.values
    }

    /** What the logs have of the nights of the [nth] [stretch] of all the [nights]. */
    private suspend fun logs(nth: Int, stretch: List<AirSenseDay>, nights: List<AirSenseDay>): List<CpapRead> {
        val from = Instant.ofEpochMilli(stretch.last().start)
        val to = stretch.first().over * 1000
        // These two are short. One round has more nights than a stretch, and would bring the same ones again and again.
        if (nth < 2) {
            val first = if (nth == 0) from else Instant.ofEpochMilli(nights.last().start)
            events = events(first, to)
            moments = moments(first, to)
        }
        val minutes = runs(AirSensePages.MINUTES, from, to, AirSensePages::minutes)
        if (minutes.isNotEmpty()) stretch.flatMap { it.doubtful(minutes) }.forEach { doubts += "doubtful ${it.name.lowercase()}" }
        val finer = ArrayList<SignalRun<AirSenseSignal>>()
        // They are ten times as long, and nobody knows how far back a machine has them.
        if (nth < FINER_STRETCHES) stretch.flatMap { it.wants(minutes) }.distinct().forEach { finer += runs(it.log, from, to, AirSensePages::signals) }
        return stretch.mapNotNull { told(it, it.over, it.byMinute(minutes, finer).ifEmpty { null }) }
    }

    private fun told(day: AirSenseDay, readTo: Long?, minutes: List<CpapMinute>? = null): CpapRead? {
        val night = day.night(events, moments) ?: return null
        // Nobody knows what its clock was like before.
        val known = ahead?.takeIf { day.over > now().epochSecond - AGAIN_S }
        return CpapRead(night, day.detail ?: return null, readTo, minutes, known)
    }

    private suspend fun events(from: Instant, to: Long): List<StoredEvent> {
        val all = ArrayList<StoredEvent>()
        val given = session.read(AirSensePages.EVENTS, from) { page ->
            all += AirSensePages.events(page)
            (all.lastOrNull()?.end ?: 0) < to
        }
        if (!given) doubts += "no events"
        return all
    }

    private suspend fun moments(from: Instant, to: Long): List<MachineEvent> {
        val all = ArrayList<MachineEvent>()
        given(AirSensePages.MACHINE, from) { page ->
            all += AirSensePages.machine(page)
            (all.lastOrNull()?.time ?: 0) * 1000 < to
        }
        return all
    }

    /** The stretches that a log of signals has [from] a moment on, until one that reaches [to]. */
    private suspend fun <S> runs(log: String, from: Instant, to: Long, read: (ByteArray) -> SignalPage<S>): List<SignalRun<S>> {
        val all = LinkedHashMap<Pair<S, Long>, SignalRun<S>>()
        given(log, from) { page ->
            val found = read(page)
            // Two pages may both have the one where they meet.
            found.runs.forEach { all.putIfAbsent(it.signal to it.start, it) }
            if (found.skipped > 0) doubts += "$log: ${found.reason}"
            (found.runs.maxOfOrNull { it.end } ?: 0) < to - LAST_MS
        }
        return all.values.toList()
    }

    /**
     * Reads a [log] that a machine may not have, or not give to a phone. Which it doesn't is remembered: it says nothing to the question, and waiting
     * for that takes longer than the rest of the visit.
     */
    private suspend fun given(log: String, from: Instant, each: (page: ByteArray) -> Boolean) {
        val before = notes.memory.logs[log]
        if (before == false) return
        var came = false
        val given = try {
            session.read(log, from) { page ->
                came = true
                each(page)
            }
        } catch (e: AirSenseError) {
            // One that it gave before, or that began to come, is only late.
            if (e.trouble != AirSenseTrouble.SILENT || came || before == true) throw e
            // Whoever answers something else is there, and doesn't give this.
            session.state()
            false
        }
        if (given != before) notes.keep({ it.copy(logs = it.logs + (log to given)) })
    }

    companion object {
        /** The furthest that its clock may be off, in seconds. Time zones go from 12 hours behind to 14 ahead. */
        const val MOST_OFF_S = 15 * 3_600

        /** From before the first of these machines was made. */
        private val FIRST: Instant = Instant.parse("2000-01-01T00:00:00Z")
        private const val DAY_MS = 86_400_000L

        /** The last days are read again each time: one can still grow until its last noon. */
        private const val AGAIN_S = 2 * 86_400L

        /** A month of the log of each minute comes in one round. */
        private const val STRETCH_DAYS = 30L
        private const val FINER_STRETCHES = 3

        /** A log of numbers ends up to a few minutes before the mask comes off. */
        private const val LAST_MS = 5 * 60_000L
    }
}
