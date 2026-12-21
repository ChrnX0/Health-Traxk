package club.touchtech.openmemeband.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.AssistantVault
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.health.JsonFile
import club.touchtech.openmemeband.health.SleepAssistantProvider
import club.touchtech.openmemeband.health.objects
import club.touchtech.openmemeband.protocol.data.PermissionLog
import club.touchtech.openmemeband.protocol.data.PermissionLog.Access
import club.touchtech.openmemeband.protocol.data.PermissionLog.Level
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the app was allowed to reach, as seen each time it opens (082). `files/permission_history.json`:
 * about this phone, so not in backups.
 */
internal object PermissionHistory {
    private const val MAX = 200
    private val file = JsonFile("permission_history.json")
    val changes: StateFlow<Long> = file.changes

    fun list(context: Context): List<PermissionLog.Entry> = file.read(context).objects("entries") { o ->
        PermissionLog.Entry(o.getLong("at"), Access.valueOf(o.getString("access")), Level.valueOf(o.getString("level")), o.optBoolean("first"))
    }.sortedByDescending { it.at }

    /** Notes what changed since the last look. */
    suspend fun observe(context: Context) = withContext(Dispatchers.IO) {
        val seen = current(context)
        synchronized(this@PermissionHistory) {
            val log = list(context)
            val added = PermissionLog.changes(log, seen, System.currentTimeMillis())
            if (added.isNotEmpty()) write(context, PermissionLog.trim(log + added, MAX))
        }
    }

    @Synchronized
    fun prune(context: Context, oldest: Long) {
        val log = list(context)
        val kept = PermissionLog.trim(log, MAX, oldest)
        if (kept.size < log.size) write(context, kept)
    }

    private fun write(context: Context, log: List<PermissionLog.Entry>) = file.edit(context) { root ->
        root.put(
            "entries",
            JSONArray(
                log.map {
                    JSONObject().put("at", it.at).put("access", it.access.name).put("level", it.level.name).put("first", it.first)
                },
            ),
        )
    }

    suspend fun current(context: Context): Map<Access, Level> = buildMap {
        fun has(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        fun level(on: Boolean) = if (on) Level.ON else Level.OFF
        put(Access.BLUETOOTH, level(PairedDevices.hasPermission(context)))
        put(
            Access.LOCATION,
            when {
                has(Manifest.permission.ACCESS_FINE_LOCATION) && has(Manifest.permission.ACCESS_BACKGROUND_LOCATION) -> Level.ON
                has(Manifest.permission.ACCESS_FINE_LOCATION) || has(Manifest.permission.ACCESS_COARSE_LOCATION) -> Level.PARTIAL
                else -> Level.OFF
            },
        )
        put(Access.NOTIFICATIONS, level(Build.VERSION.SDK_INT < 33 || has(Manifest.permission.POST_NOTIFICATIONS)))
        // Left out when Health Connect can't be asked, so a passing failure isn't noted as a withdrawal.
        val healthConnect = context.features.health.healthConnect
        if (healthConnect.availability() == HealthConnectExport.Availability.AVAILABLE) {
            val granted = try {
                healthConnect.granted()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (granted != null) {
                val count = HealthConnectExport.PERMISSIONS.count { it in granted }
                put(Access.HEALTH_CONNECT, if (count == 0) Level.OFF else if (count < HealthConnectExport.PERMISSIONS.size) Level.PARTIAL else Level.ON)
            }
        }
        put(Access.EXTERNAL_AI, level(SleepAssistantProvider.entries.any { AssistantVault.hasKey(context, it) }))
    }
}
