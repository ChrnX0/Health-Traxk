package club.touchtech.openmemeband.health

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import java.util.UUID
import kotlinx.coroutines.CancellationException

/** The way in to Health Connect. Tests put a made-up client in its place. */
open class HealthConnectAccess(private val context: Context) {
    open fun client(): HealthConnectClient = HealthConnectClient.getOrCreate(context)

    /** The same for what can take many calls: one that comes too soon for Android waits. */
    fun clientInTurn(): HealthConnectClient = HealthConnectInTurn(client())

    open fun availability(): HealthConnectExport.Availability = when (HealthConnectClient.getSdkStatus(context)) {
        HealthConnectClient.SDK_AVAILABLE -> HealthConnectExport.Availability.AVAILABLE
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> HealthConnectExport.Availability.NEEDS_UPDATE
        else -> HealthConnectExport.Availability.UNAVAILABLE
    }

    /** Whether this phone's Health Connect knows [feature]; types without one exist everywhere. */
    open fun has(feature: Int?): Boolean = feature == null || (
        availability() == HealthConnectExport.Availability.AVAILABLE &&
            client().features.getFeatureStatus(feature) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
        )

    /** What the user allowed, or null when Health Connect can't say right now, which isn't the same as nothing. */
    suspend fun grantedOrNull(): Set<String>? {
        if (availability() != HealthConnectExport.Availability.AVAILABLE) return null
        return try {
            client().permissionController.getGrantedPermissions()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    /**
     * A random name for this installation, kept out of backups. What was read from or sent to Health Connect
     * is only true for the phone it happened on; a database restored on another one starts over.
     */
    open val installation: String by lazy {
        val prefs = context.getSharedPreferences("health_connect_install", Context.MODE_PRIVATE)
        prefs.getString("id", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("id", it).commit() }
    }

    companion object {
        /** A made-up Health Connect for the tests that open the whole app. */
        @VisibleForTesting
        internal var replacement: ((Context) -> HealthConnectAccess)? = null

        internal fun of(context: Context): HealthConnectAccess = replacement?.invoke(context) ?: HealthConnectAccess(context)
    }
}
