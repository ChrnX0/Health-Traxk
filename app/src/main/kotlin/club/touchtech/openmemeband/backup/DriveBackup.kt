package club.touchtech.openmemeband.backup

import android.accounts.Account
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import club.touchtech.openmemeband.data.KeyVault
import club.touchtech.openmemeband.health.HealthStore
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class DriveBackup(private val context: Context) {
    enum class Issue { AUTHORIZATION, PASSWORD, CONNECTION, EMPTY_HISTORY, STORAGE_FULL }
    data class Status(
        val email: String?,
        val automatic: Boolean,
        val lastUpload: Long?,
        val issue: Issue?,
        val busy: Boolean = false,
    )

    private val prefs = context.getSharedPreferences("drive_backup", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(
        Status(
            prefs.getString("email", null),
            prefs.getBoolean("automatic", false),
            prefs.getLong("last_upload", 0L).takeIf { it > 0 },
            prefs.getString("issue", null)?.let { stored -> Issue.entries.firstOrNull { it.name == stored } },
        ),
    )
    val status = state.asStateFlow()
    private val operation = Mutex()

    suspend fun authorize(email: String? = null): AuthorizationResult {
        val builder = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(SCOPE)))
            .setOptOutIncludingGrantedScopes(true)
        if (email == null) builder.setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT)
        else builder.setAccount(Account(email, "com.google"))
        return Identity.getAuthorizationClient(context).authorize(builder.build()).result()
    }

    fun authorizationResult(data: Intent?): AuthorizationResult =
        Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)

    suspend fun connect(result: AuthorizationResult) = operation.withLock {
        val token = result.accessToken?.takeIf { SCOPE in result.grantedScopes } ?: throw AuthorizationRequired()
        val email = withContext(Dispatchers.IO) { DriveBackupApi.account(token) }
        if (state.value.email == email) {
            updateIssue(null)
        } else {
            cancelWork()
            prefs.edit().clear().putString("email", email).apply()
            state.value = Status(email, automatic = false, lastUpload = null, issue = null)
        }
    }

    suspend fun enable(password: String) = operation.withLock {
        check(state.value.email != null)
        require(password.trim().length >= MIN_PASSWORD)
        val sealed = withContext(Dispatchers.IO) { KeyVault.seal(password) }
        prefs.edit().putString("password", sealed).putBoolean("automatic", true).apply()
        state.value = state.value.copy(automatic = true)
        updateIssue(null)
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<DriveBackupWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(1, TimeUnit.DAYS)
                .setConstraints(network)
                .build(),
        )
        enqueueNow()
    }

    suspend fun disable() = operation.withLock {
        cancelWork()
        prefs.edit().remove("password").putBoolean("automatic", false).apply()
        state.value = state.value.copy(automatic = false)
        updateIssue(null)
    }

    suspend fun disconnect() = operation.withLock {
        cancelWork()
        prefs.edit().clear().apply()
        state.value = Status(null, automatic = false, lastUpload = null, issue = null)
    }

    fun enqueueNow() {
        if (!state.value.automatic) return
        WorkManager.getInstance(context).enqueueUniqueWork(
            RUN_NOW, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<DriveBackupWorker>().setConstraints(network).build(),
        )
    }

    /** Returns false on a temporary error to let WorkManager retry. */
    suspend fun upload(): Boolean = operation.withLock {
        val current = state.value
        val email = current.email ?: return@withLock true
        if (!current.automatic) return@withLock true
        if (current.lastUpload != null && System.currentTimeMillis() - current.lastUpload in 0 until MIN_UPLOAD_GAP) {
            return@withLock true
        }
        state.value = current.copy(busy = true)
        try {
            withContext(Dispatchers.IO) {
                val password = prefs.getString("password", null)?.let(KeyVault::open)?.toCharArray()
                if (password == null) {
                    updateIssue(Issue.PASSWORD)
                    return@withContext true
                }
                val file = File.createTempFile("drive-backup-", ".zip", context.cacheDir)
                try {
                    if (HealthStore.get(context).earliest() == null) {
                        updateIssue(Issue.EMPTY_HISTORY)
                        return@withContext true
                    }
                    val token = accessToken(email)
                    AppBackup.backupEncrypted(context, file, password)
                    val copy = DriveBackupApi.upload(token, file, prefs.getString("copy", null))
                    val now = System.currentTimeMillis()
                    prefs.edit().putLong("last_upload", now).putString("copy", copy).apply()
                    state.value = state.value.copy(lastUpload = now)
                    updateIssue(null)
                    true
                } finally {
                    file.delete()
                    password.fill('\u0000')
                }
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: AuthorizationRequired) {
            updateIssue(Issue.AUTHORIZATION)
            true
        } catch (failure: DriveBackupApi.HttpFailure) {
            updateIssue(failure.issue)
            failure.issue != Issue.CONNECTION
        } catch (_: Exception) {
            updateIssue(Issue.CONNECTION)
            false
        } finally {
            state.value = state.value.copy(busy = false)
        }
    }

    /** The copies in the account, newest first, for the user to choose which one to bring back. */
    suspend fun copies(): List<DriveBackupApi.Copy> = operation.withLock {
        val email = state.value.email ?: throw AuthorizationRequired()
        withContext(Dispatchers.IO) { signedIn { DriveBackupApi.copies(accessToken(email)) } }
    }

    suspend fun restore(copy: DriveBackupApi.Copy, password: String): AppBackup.RestoreResult = operation.withLock {
        val email = state.value.email ?: throw AuthorizationRequired()
        withContext(Dispatchers.IO) {
            val archive = File.createTempFile("drive-restore-", ".zip", context.cacheDir)
            val secret = password.toCharArray()
            try {
                signedIn { DriveBackupApi.download(accessToken(email), copy.id, archive) }
                AppBackup.stageRestoreEncrypted(context, archive, secret)
            } finally {
                archive.delete()
                secret.fill('\u0000')
            }
        }
    }

    private inline fun <T> signedIn(action: () -> T): T = try {
        action()
    } catch (failure: DriveBackupApi.HttpFailure) {
        if (failure.issue == Issue.AUTHORIZATION) throw AuthorizationRequired()
        throw failure
    }

    private suspend fun accessToken(email: String): String {
        val result = try {
            authorize(email)
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: com.google.android.gms.common.api.ApiException) {
            if (failure.statusCode in listOf(7, 8, 14, 15)) throw IOException("Google authorization unavailable", failure)
            throw AuthorizationRequired()
        }
        val token = result.accessToken?.takeIf { !result.hasResolution() && SCOPE in result.grantedScopes }
            ?: throw AuthorizationRequired()
        // Before sending any health data confirm the access token belongs to the selected account.
        if (!DriveBackupApi.account(token).equals(email, ignoreCase = true)) throw AuthorizationRequired()
        return token
    }

    private fun cancelWork() {
        WorkManager.getInstance(context).apply {
            cancelUniqueWork(PERIODIC)
            cancelUniqueWork(RUN_NOW)
        }
    }

    private fun updateIssue(issue: Issue?) {
        prefs.edit().putString("issue", issue?.name).apply()
        state.value = state.value.copy(issue = issue)
    }

    internal class AuthorizationRequired : IOException("Google authorization required")

    companion object {
        const val MIN_PASSWORD = 16
        private const val SCOPE = "https://www.googleapis.com/auth/drive.appdata"
        private const val PERIODIC = "drive-backup-daily"
        private const val RUN_NOW = "drive-backup-now"
        private const val MIN_UPLOAD_GAP = 60_000L
        private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        @Volatile
        private var instance: DriveBackup? = null

        fun get(context: Context): DriveBackup = instance ?: synchronized(this) {
            instance ?: DriveBackup(context.applicationContext).also { instance = it }
        }
    }
}

class DriveBackupWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result =
        if (DriveBackup.get(applicationContext).upload() || runAttemptCount >= 4) Result.success()
        else Result.retry()
}

private suspend fun <T> Task<T>.result(): T = suspendCancellableCoroutine { control ->
    addOnCompleteListener { task ->
        if (!control.isActive) return@addOnCompleteListener
        if (task.isSuccessful) control.resume(task.result)
        else control.resumeWithException(task.exception ?: IOException("Google authorization did not complete"))
    }
}
