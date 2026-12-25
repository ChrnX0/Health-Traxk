package club.touchtech.openmemeband.health

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import club.touchtech.openmemeband.diagnostics.LogBook
import kotlin.reflect.KClass
import kotlinx.coroutines.delay

/**
 * Health Connect for work that asks a lot of it. Android takes 1,000 writes of an app in a quarter of an hour, and as many reads while the app isn't in
 * front. Then it gives back about one a second and refuses what comes sooner, which would end the sending of many years halfway, each time at the same
 * place. Here what is refused for that waits for its turn.
 */
internal class HealthConnectInTurn(private val client: HealthConnectClient) : HealthConnectClient by client {
    override suspend fun insertRecords(records: List<Record>) = inTurn { client.insertRecords(records) }

    override suspend fun deleteRecords(recordType: KClass<out Record>, recordIdsList: List<String>, clientRecordIdsList: List<String>) =
        inTurn { client.deleteRecords(recordType, recordIdsList, clientRecordIdsList) }

    override suspend fun deleteRecords(recordType: KClass<out Record>, timeRangeFilter: TimeRangeFilter) = inTurn { client.deleteRecords(recordType, timeRangeFilter) }

    override suspend fun <T : Record> readRecords(request: ReadRecordsRequest<T>) = inTurn { client.readRecords(request) }

    override suspend fun getChangesToken(request: ChangesTokenRequest) = inTurn { client.getChangesToken(request) }

    override suspend fun getChanges(changesToken: String, pageSize: Int) = inTurn { client.getChanges(changesToken, pageSize) }

    private suspend fun <T> inTurn(call: suspend () -> T): T {
        repeat(TRIES) {
            try {
                return call()
            } catch (refused: IllegalStateException) {
                if (!cameTooSoon(refused)) throw refused
            }
            LogBook.i("Health Connect: too many calls for now, this one waits")
            delay(PAUSE_MS)
        }
        return call()
    }

    private companion object {
        /** Enough for some ten calls. */
        const val PAUSE_MS = 10_000L

        /** Two minutes in all: what 4 MB sent from the background may take. */
        const val TRIES = 12

        /** The text tells it apart: a record too large is refused with the same code, and will never fit. */
        fun cameTooSoon(refused: IllegalStateException) = "quota" in refused.cause?.message.orEmpty()
    }
}
