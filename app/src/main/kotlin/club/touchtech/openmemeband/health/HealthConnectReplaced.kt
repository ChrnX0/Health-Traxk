package club.touchtech.openmemeband.health

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.Record
import club.touchtech.openmemeband.protocol.activity.SleepOverlap
import club.touchtech.openmemeband.protocol.data.Span
import kotlin.reflect.KClass

/**
 * Finds the app's own records in Health Connect that a newer record of the same night or workout took the place of.
 * Records are named after the start of what they describe, so one the band sends again with another start gets
 * another name, and the first copy would stay next to it.
 */
internal class HealthConnectReplaced(private val client: HealthConnectClient, private val own: String) {
    /**
     * The starts in the names of this app's [type] records, named [kind], around [from]..[to] that are not in [stored]
     * and are the [same] as one that is. What nothing stored covers is left alone: after a reinstall Health Connect
     * can be the only place that still has it. [end] is where what the record describes ended.
     */
    suspend fun <T : Record> starts(
        type: KClass<T>,
        kind: String,
        from: Long,
        to: Long,
        stored: List<Span>,
        same: (Span, Span) -> Boolean,
        end: (T) -> Long,
    ): List<Long> {
        if (stored.isEmpty()) return emptyList()
        val known = stored.mapTo(HashSet()) { it.start }
        return HealthConnectSources.readAll(client, type, from - DAY, to + DAY, own).mapNotNull { record ->
            val start = start(record, kind)?.takeIf { it !in known } ?: return@mapNotNull null
            start.takeIf { stored.any { same(Span(start, end(record)), it) } }
        }
    }

    companion object {
        private const val DAY = 86_400L

        /** The start in the name of a record of ours, or null if it is of another [kind]. */
        fun start(record: Record, kind: String): Long? =
            record.metadata.clientRecordId?.takeIf { it.startsWith("health-traxk-$kind-") }?.removePrefix("health-traxk-$kind-")?.toLongOrNull()

        fun sameSleep(a: Span, b: Span) = SleepOverlap.clash(a.asSleep(), b.asSleep())

        private fun Span.asSleep() = SleepOverlap.Session(start, end, rank = 0, staged = true)
    }
}
