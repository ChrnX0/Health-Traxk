package club.touchtech.openmemeband.health

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.testing.FakeHealthConnectClient
import androidx.health.connect.client.testing.FakePermissionController
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Instant
import org.robolectric.RuntimeEnvironment

/** Health Connect made up: Google's fake client, every type available, and other apps that write to it. */
internal class FakeHealthConnect(override var installation: String = "phone") : HealthConnectAccess(RuntimeEnvironment.getApplication()) {
    val permissions = FakePermissionController(grantAll = false).apply { replaceGrantedPermissions(HealthConnectExport.PERMISSIONS) }
    private val own = RuntimeEnvironment.getApplication().packageName
    val fake = FakeHealthConnectClient(own, permissionController = permissions)

    /** Features this phone's Health Connect lacks. */
    var missing: Set<Int> = emptySet()

    /** The most places of routes that came back in one answer, which the app had to have room for at once. */
    var mostPlaces = 0

    /** The places of routes that came back in all. */
    var places = 0

    private fun note(records: List<Record>) {
        val came = records.sumOf { ((it as? ExerciseSessionRecord)?.exerciseRouteResult as? ExerciseRouteResult.Data)?.exerciseRoute?.route?.size ?: 0 }
        mostPlaces = maxOf(mostPlaces, came)
        places += came
    }

    private val answers = object : HealthConnectClient by fake {
        override suspend fun <T : Record> readRecords(request: ReadRecordsRequest<T>) = fake.readRecords(request).also { note(it.records) }
        override suspend fun getChanges(changesToken: String) = getChanges(changesToken, fake.pageSizeGetChanges)
        override suspend fun getChanges(changesToken: String, pageSize: Int) = fake.getChanges(changesToken, minOf(pageSize, fake.pageSizeGetChanges))
            .also { answer -> note(answer.changes.mapNotNull { (it as? UpsertionChange)?.record }) }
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

    fun allow(vararg types: kotlin.reflect.KClass<out Record>, more: Set<String> = emptySet()) =
        permissions.replaceGrantedPermissions(types.mapTo(HashSet()) { HealthPermission.getReadPermission(it) } + more)

    /** [app] takes back all it wrote of a type. Told a time range instead, the fake client would take back everybody's, which Android doesn't. */
    suspend inline fun <reified T : Record> takenBackBy(app: String) {
        val ids = there<T>(app).map { it.metadata.id }
        from(app) { deleteRecords(T::class, ids, emptyList()) }
    }

    suspend inline fun <reified T : Record> there(app: String = RuntimeEnvironment.getApplication().packageName): List<T> =
        fake.readRecords(ReadRecordsRequest(T::class, TimeRangeFilter.after(Instant.EPOCH))).records.filter { it.metadata.dataOrigin.packageName == app }
}
