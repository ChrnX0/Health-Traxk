package club.touchtech.openmemeband.health

import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import club.touchtech.openmemeband.data.KeyVault
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/** Optional automation events. The payload has an event name and time, without health measurements. */
internal class SyncIntegrations(private val context: Context) {
    data class Status(
        val tasker: Boolean,
        val host: String?,
        val lastDelivery: Long?,
        val failure: Boolean,
    )

    private val prefs = context.getSharedPreferences("sync_integrations", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(read())
    val status = state.asStateFlow()

    @Synchronized
    fun setTasker(enabled: Boolean) {
        prefs.edit().putBoolean("tasker", enabled).apply()
        state.value = read()
    }

    @Synchronized
    fun setWebhook(url: String) {
        val target = url.trim().toHttpUrlOrNull()?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() && it.fragment == null }
            ?: throw IllegalArgumentException("HTTPS endpoint required")
        val protectedUrl = KeyVault.seal(target.toString())
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
        prefs.edit().putString("webhook", protectedUrl).putString("host", target.host)
            .remove("pending").remove("last_delivery").remove("failed").apply()
        state.value = read()
    }

    @Synchronized
    fun clearWebhook() {
        prefs.edit().remove("webhook").remove("host").remove("pending").remove("last_delivery").remove("failed").apply()
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
        state.value = read()
    }

    @Synchronized
    fun afterBandSync(at: Long) {
        if (status.value.tasker) {
            context.sendBroadcast(Intent(ACTION).setPackage(TASKER).putExtra("sync_completed_at_ms", at))
        }
        if (status.value.host != null) {
            prefs.edit().putLong("pending", at).apply()
            schedule()
        }
    }

    fun schedule() {
        if (prefs.getLong("pending", 0L) <= 0L) return
        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK,
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<SyncWebhookWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build(),
        )
    }

    /** Returns false for temporary failures only. The event ID is stable if a delivery is retried. */
    fun deliver(): Boolean {
        val sealed = prefs.getString("webhook", null) ?: return true
        val pending = prefs.getLong("pending", 0L)
        if (pending <= 0L) return true
        val url = KeyVault.open(sealed)?.toHttpUrlOrNull()?.takeIf { it.isHttps }
        if (url == null) return finish(sealed, pending, statusCode = 400)
        val payload = JSONObject()
            .put("event", "band_sync_completed")
            .put("id", "band-sync-$pending")
            .put("completed_at", Instant.ofEpochMilli(pending).toString())
        val request = Request.Builder().url(url).post(payload.toString().toRequestBody(JSON)).build()
        val statusCode = try {
            client.newCall(request).execute().use { it.code }
        } catch (_: java.io.IOException) {
            503
        }
        return finish(sealed, pending, statusCode)
    }

    @Synchronized
    private fun finish(sealed: String, pending: Long, statusCode: Int): Boolean {
        if (prefs.getString("webhook", null) != sealed) return true
        val success = statusCode in 200..299
        val retryable = statusCode == 408 || statusCode == 429 || statusCode in 500..599
        prefs.edit().putBoolean("failed", !success).apply()
        if (success) prefs.edit().putLong("last_delivery", pending).apply()
        if (!retryable && prefs.getLong("pending", 0L) == pending) prefs.edit().remove("pending").apply()
        state.value = read()
        return !retryable && prefs.getLong("pending", 0L) == 0L
    }

    private fun read() = Status(
        prefs.getBoolean("tasker", false),
        prefs.getString("host", null),
        prefs.getLong("last_delivery", 0L).takeIf { it > 0 },
        prefs.getBoolean("failed", false),
    )

    companion object {
        const val ACTION = "com.healthtraxk.app.BAND_SYNCED"
        private const val TASKER = "net.dinglisch.android.taskerm"
        private const val WORK = "health-traxk-sync-webhook"
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .callTimeout(25, TimeUnit.SECONDS).build()

        @Volatile
        private var instance: SyncIntegrations? = null

        fun get(context: Context): SyncIntegrations = instance ?: synchronized(this) {
            instance ?: SyncIntegrations(context.applicationContext).also { instance = it }
        }
    }
}

class SyncWebhookWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (SyncIntegrations.get(applicationContext).deliver() || runAttemptCount >= 4) Result.success()
        else Result.retry()
    }
}
