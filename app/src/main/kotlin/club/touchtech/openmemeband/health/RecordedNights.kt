package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.KeptRecording
import club.touchtech.openmemeband.protocol.activity.RecordingHead
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.data.SessionOverlap
import club.touchtech.openmemeband.protocol.data.Span
import java.time.LocalDate
import java.time.ZoneId

private const val DAY_S = 86_400L

/** When the person fell asleep, Unix seconds; when the band didn't say, when the recording began. */
internal val KeptRecording.began: Long get() = head?.asleep ?: id.timestamp

/**
 * The day whose sleep [night] is the recording of: the one it has most of, when that is two. Null when the band sent no sleep for it.
 * [minutes]: how long the recording is, asked only when the band didn't say when the person woke, since the whole file is read for it.
 */
internal fun HealthStore.dayOf(night: KeptRecording, minutes: () -> Int): LocalDate? {
    val recorded = Span(night.began, night.head?.awake ?: (night.began + minutes() * 60L))
    return sleeps(recorded.start - DAY_S, recorded.end + DAY_S).byDay(ZoneId.systemDefault())
        // By the hours the band gave the sleep: the ones the user corrected say nothing of what was recorded.
        .associate { day -> day.date to (day.extras + day.main).sumOf { SessionOverlap.shared(recorded, Span(it.recordedStart, it.recordedEnd)) } }
        .filterValues { it > 0 }.maxByOrNull { it.value }?.key
}

/** The recordings [context] has of what was slept on [day], the first one first. */
internal fun HealthStore.recordingsOf(day: SleepDays.Day<HealthStore.Sleep>, context: Context): List<KeptRecording> {
    val slept = day.extras + day.main
    val near = slept.minOf { it.recordedStart } - DAY_S..slept.maxOf { it.recordedEnd }
    return RecordingStore.list(context).filter { it.began in near && !RecordingStore.isEmpty(context, it) }
        .filter { night -> dayOf(night) { RecordingStore.read(context, night.key)?.minutes ?: 0 } == day.date }
        .sortedBy { it.began }
}

/**
 * Whether the sleep that [night] is the recording of was deleted here: most of it is of one that was, and nothing else was slept in its hours.
 * What the person deletes has to stay so when the band sends the recording only later.
 */
internal fun HealthStore.isSleepDeleted(night: RecordingHead): Boolean {
    val recorded = Span(night.asleep ?: return false, night.awake ?: return false)
    val deleted = deletedSleeps(readableDatabase).sumOf { SessionOverlap.shared(recorded, Span(it.start, it.end)) }
    return deleted * 2 > recorded.seconds && recordedSleeps(recorded.start, recorded.end).isEmpty()
}
