package club.touchtech.openmemeband.health

import androidx.health.connect.client.permission.HealthPermission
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

    override fun client() = fake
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

    suspend inline fun <reified T : Record> there(app: String = RuntimeEnvironment.getApplication().packageName): List<T> =
        fake.readRecords(ReadRecordsRequest(T::class, TimeRangeFilter.after(Instant.EPOCH))).records.filter { it.metadata.dataOrigin.packageName == app }
}
