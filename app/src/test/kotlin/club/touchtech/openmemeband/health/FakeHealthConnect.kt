package club.touchtech.openmemeband.health

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.response.ChangesResponse
import androidx.health.connect.client.response.InsertRecordsResponse
import androidx.health.connect.client.response.ReadRecordsResponse
import androidx.health.connect.client.testing.FakeHealthConnectClient
import androidx.health.connect.client.testing.FakePermissionController
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Instant
import kotlin.reflect.KClass
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.robolectric.RuntimeEnvironment

/** Health Connect made up: Google's fake client, every type available, and other apps that write to it. */
internal class FakeHealthConnect(override var installation: String = "phone") : HealthConnectAccess(RuntimeEnvironment.getApplication()) {
    val permissions = FakePermissionController(grantAll = false).apply { replaceGrantedPermissions(HealthConnectExport.PERMISSIONS) }
    private val own = RuntimeEnvironment.getApplication().packageName
    val fake = FakeHealthConnectClient(own, permissionController = permissions)

    /** Features this phone's Health Connect lacks. */
    var missing: Set<Int> = emptySet()

    /** One call of the app: it [writes] or reads, and [sends] or [takesBack] the records with these names. */
    class Call(val writes: Boolean, val takesBack: List<String> = emptyList(), val sends: List<String> = emptyList())

    /** Hears of every call the app makes, before it is answered. What it throws is what the app gets. */
    var onCall: (Call) -> Unit = {}

    /** The app is closed, without a service of its own and the permission for that. Android then answers only who asks for nothing but its own records. */
    var closed = false

    /** It takes every question and answers none, as one that is busy with something else. Whoever asked may still give up. */
    var silent = false

    /** The most places of routes that came back in one answer, which the app had to have room for at once. */
    var mostPlaces = 0

    /** The places of routes that came back in all. */
    var places = 0

    private val handed = HashMap<String?, ExerciseSessionRecord>()

    /** What the changes behind each token are of. */
    private val asked = HashMap<String, ChangesTokenRequest>()

    /** How many of all changes there were are no longer in the log. */
    private var forgotten = 0

    /**
     * The workouts there, with how hard each was and the loads of its sets too. Google's fake client loses both without a word, and so does the
     * Health Connect of a phone without this feature.
     */
    suspend fun workouts(): List<ExerciseSessionRecord> = there<ExerciseSessionRecord>().map { handed[it.metadata.clientRecordId] ?: it }

    suspend fun onlyWorkout(): ExerciseSessionRecord = workouts().single()

    private fun keep(records: List<Record>) = records.filterIsInstance<ExerciseSessionRecord>().forEach {
        val name = it.metadata.clientRecordId
        if (has(HealthConnectFeatures.FEATURE_EXERCISE_SESSION_IMPROVEMENTS)) handed[name] = it else handed -= name
    }

    private fun note(records: List<Record>) {
        val came = records.sumOf { ((it as? ExerciseSessionRecord)?.exerciseRouteResult as? ExerciseRouteResult.Data)?.exerciseRoute?.route?.size ?: 0 }
        mostPlaces = maxOf(mostPlaces, came)
        places += came
    }

    /** As with Android's own: what was asked is done all the same, but whoever gave up meanwhile doesn't hear of it, and stops there. */
    private suspend fun <T> answered(answer: T): T = answer.also { currentCoroutineContext().ensureActive() }

    private val answers = object : HealthConnectClient by fake {
        private suspend fun reads() {
            onCall(Call(writes = false))
            if (silent) awaitCancellation()
        }

        override suspend fun insertRecords(records: List<Record>): InsertRecordsResponse {
            onCall(Call(writes = true, sends = records.mapNotNull { it.metadata.clientRecordId }))
            return answered(fake.insertRecords(records).also { keep(records) })
        }

        override suspend fun deleteRecords(recordType: KClass<out Record>, recordIdsList: List<String>, clientRecordIdsList: List<String>) {
            onCall(Call(writes = true, takesBack = recordIdsList + clientRecordIdsList))
            answered(fake.deleteRecords(recordType, recordIdsList, clientRecordIdsList))
        }

        override suspend fun deleteRecords(recordType: KClass<out Record>, timeRangeFilter: TimeRangeFilter) {
            onCall(Call(writes = true))
            answered(fake.deleteRecords(recordType, mine(recordType, timeRangeFilter), emptyList()))
        }

        /** What this app has there: asked by time, Android takes back no other app's, and the fake client would take back everybody's. */
        private suspend fun <T : Record> mine(type: KClass<T>, times: TimeRangeFilter) =
            fake.readRecords(ReadRecordsRequest(type, times)).records.filter { it.metadata.dataOrigin.packageName == own }.map { it.metadata.id }

        override suspend fun <T : Record> readRecords(request: ReadRecordsRequest<T>): ReadRecordsResponse<T> {
            reads()
            if (closed && request.dataOriginFilter != setOf(DataOrigin(own))) throw SecurityException("from other applications")
            return answered(fake.readRecords(request)).also { note(it.records) }
        }

        override suspend fun getChangesToken(request: ChangesTokenRequest): String {
            reads()
            return answered(fake.getChangesToken(request).also { asked[it] = request })
        }

        override suspend fun getChanges(changesToken: String) = getChanges(changesToken, fake.pageSizeGetChanges)

        override suspend fun getChanges(changesToken: String, pageSize: Int): ChangesResponse {
            reads()
            if (changesToken !in asked) throw IllegalArgumentException("Unknown token")
            // The token of Google's fake client is the number of the next change and what it was asked for.
            val token = if (changesToken.substringBefore('_').toInt() < forgotten) "${forgotten}_${changesToken.substringAfter('_')}" else changesToken
            val answer = fake.getChanges(token, minOf(pageSize, fake.pageSizeGetChanges))
            asked[changesToken]?.let { request ->
                asked[answer.nextChangesToken] = request
                // Google's fake client has just put the next token a whole page further, and what changes from now on would never be told. Asked again for one
                // it gives the same, in its place.
                if (!answer.hasMore && !answer.changesTokenExpired) check(fake.getChangesToken(request) == answer.nextChangesToken)
            }
            return answered(asAndroid(answer)).also { note(it.changes.mapNotNull { change -> (change as? UpsertionChange)?.record }) }
        }

        /** As Android tells it: first what is there now of all that was written, then all that was deleted, also of what was written again since. */
        private fun asAndroid(answer: ChangesResponse): ChangesResponse {
            val (written, deleted) = answer.changes.partition { it is UpsertionChange }
            return ChangesResponse(written + deleted, answer.nextChangesToken, answer.hasMore, answer.changesTokenExpired)
        }
    }

    override fun client(): HealthConnectClient = answers
    override fun availability() = HealthConnectExport.Availability.AVAILABLE
    override fun has(feature: Int?) = feature == null || feature !in missing

    suspend fun <T> from(app: String, block: suspend FakeHealthConnectClient.() -> T): T {
        fake.setPackageName(app)
        return try {
            fake.block()
        } finally {
            fake.setPackageName(own)
        }
    }

    fun allow(vararg types: KClass<out Record>, more: Set<String> = emptySet()) =
        permissions.replaceGrantedPermissions(types.mapTo(HashSet()) { HealthPermission.getReadPermission(it) } + more)

    /** [app] takes back all it wrote of a type. */
    suspend inline fun <reified T : Record> takenBackBy(app: String) {
        val ids = there<T>(app).map { it.metadata.id }
        from(app) { deleteRecords(T::class, ids, emptyList()) }
    }

    suspend inline fun <reified T : Record> there(app: String = RuntimeEnvironment.getApplication().packageName): List<T> = there(T::class, app)

    suspend fun <T : Record> there(type: KClass<T>, app: String): List<T> =
        fake.readRecords(ReadRecordsRequest(type, TimeRangeFilter.after(Instant.EPOCH))).records.filter { it.metadata.dataOrigin.packageName == app }

    /** How many changes there were so far. */
    suspend fun changes(): Int = fake.getChangesToken(ChangesTokenRequest(setOf(StepsRecord::class))).substringBefore('_').toInt()

    /**
     * More than 32 days went by since the first [count] changes. Android's log goes back no further, and who comes with an older token gets what is left:
     * nothing says that something is missing (`ChangeLogsHelper` and `DailyCleanupJob` in its module HealthFitness).
     */
    fun forgetChanges(count: Int) {
        forgotten = count
    }

    /** Its data was cleared in Android's settings: nothing is left, and it knows no token any more. */
    suspend fun clear(vararg types: KClass<out Record>) {
        types.forEach { fake.deleteRecords(it, TimeRangeFilter.after(Instant.EPOCH)) }
        asked.clear()
    }
}

/** The whole history, sent as the app does it: what is new first, and then piece by piece. Returns what the app says of it. */
internal suspend fun HealthConnectExport.exportAll(): String {
    askForHistory()
    exportAutomatically(hasPending = true)
    return if (sendWhatIsLeft()) status.value.lastResult!! else "Failed"
}

/** All there is of one kind, as the button beside it sends it. Whether that went. */
internal suspend fun HealthConnectExport.exportOnly(kind: String): Boolean {
    askForHistory(kind)
    return sendWhatIsLeft()
}

private suspend fun HealthConnectExport.sendWhatIsLeft(): Boolean {
    while (history.value != null) if (!sendHistory()) return false
    return true
}
