package club.touchtech.openmemeband.backup

import android.accounts.Account
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.KeyVault
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.protocol.backup.DailyCopy
import com.google.android.gms.auth.api.identity.AuthorizationClient
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import java.io.File
import java.io.IOException
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class DriveBackup(private val context: Context) {
    /** Why the last copy didn't go, in [text]. One that is [forUser] keeps every other from going until they do something about it. */
    enum class Issue(@StringRes val text: Int, val forUser: Boolean) {
        AUTHORIZATION(R.string.traxk_drive_issue_auth, forUser = true),
        PASSWORD(R.string.traxk_drive_issue_password, forUser = true),
        CONNECTION(R.string.traxk_drive_issue_connection, forUser = false),
        EMPTY_HISTORY(R.string.traxk_drive_issue_empty, forUser = false),
        STORAGE_FULL(R.string.traxk_drive_issue_full, forUser = true),
    }

    /** What makes a copy go. It says how long the copy may wait. */
    enum class Cause {
        /** The user asked for it: now, over any network. */
        ASKED,

        /** New data came in: one copy a day, over Wi-Fi. */
        NEW_DATA,

        /** The look that Android has the app take each day: once two days went by with no Wi-Fi, any network will do. */
        DAILY;

        /** Tells the worker. */
        val data: Data get() = workDataOf(KEY to name)

        companion object {
            private const val KEY = "cause"

            /** What an earlier version left waiting says nothing, and the daily work of one goes on for years. */
            fun of(data: Data): Cause = entries.firstOrNull { it.name == data.getString(KEY) } ?: DAILY
        }
    }

    data class Status(
        val email: String?,
        val automatic: Boolean,
        val lastUpload: Long?,
        val issue: Issue?,
        val busy: Boolean = false,
    ) {
        /** Why no copy goes any more. */
        val stopped: Issue? get() = issue?.takeIf { it.forUser }
    }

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

    /** Nobody opens the page of the copies to see whether they still go, so the phone's notifications tell when they stop. */
    private var current: Status
        get() = state.value
        set(value) {
            val before = state.value.stopped
            state.value = value
            if (value.stopped != before) DriveBackupNotice.tell(context, value.stopped)
        }

    /** The user asked for a copy, or chose a new password, and none has gone since. */
    private val owed get() = prefs.getBoolean("owed", false)

    /** When the last copy went. While one is owed, those before it count as none. */
    private val copied get() = current.lastUpload.takeUnless { owed }

    /** Whether the copy asked for still waits for a network, or for its next try. */
    fun waiting(): Flow<Boolean> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(RUN_NOW).map { works -> works.any { it.state == WorkInfo.State.ENQUEUED } }

    suspend fun authorize(email: String? = null): AuthorizationResult {
        val builder = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(SCOPE)))
            .setOptOutIncludingGrantedScopes(true)
        if (email == null) builder.setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT)
        else builder.setAccount(Account(email, "com.google"))
        return google(context).authorize(builder.build()).result()
    }

    fun authorizationResult(data: Intent?): AuthorizationResult =
        google(context).getAuthorizationResultFromIntent(data)

    suspend fun connect(result: AuthorizationResult) = operation.withLock {
        val token = result.accessToken?.takeIf { SCOPE in result.grantedScopes } ?: throw AuthorizationRequired()
        val email = withContext(Dispatchers.IO) { DriveBackupApi.account(token) }
        if (current.email == email) {
            updateIssue(null)
            // What the lack of an authorization held back.
            if (owed) enqueueNow() else onNewData()
        } else {
            cancelWork()
            prefs.edit().clear().putString("email", email).apply()
            current = Status(email, automatic = false, lastUpload = null, issue = null)
        }
    }

    suspend fun enable(password: String) = operation.withLock {
        check(current.email != null)
        require(password.trim().length >= MIN_PASSWORD)
        val sealed = withContext(Dispatchers.IO) { KeyVault.seal(password) }
        prefs.edit().putString("password", sealed).putBoolean("automatic", true).apply()
        current = current.copy(automatic = true)
        updateIssue(null)
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<DriveBackupWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(1, TimeUnit.DAYS)
                .setConstraints(over(NetworkType.NOT_ROAMING))
                .build(),
        )
        enqueueNow()
    }

    suspend fun disable() = operation.withLock {
        cancelWork()
        prefs.edit().remove("password").putBoolean("automatic", false).apply()
        current = current.copy(automatic = false)
        updateIssue(null)
    }

    suspend fun disconnect() = operation.withLock {
        cancelWork()
        prefs.edit().clear().apply()
        current = Status(null, automatic = false, lastUpload = null, issue = null)
    }

    /** The user wants one now, and not when one that failed would have its next try. */
    fun enqueueNow() {
        if (!current.automatic) return
        prefs.edit().putBoolean("owed", true).apply()
        enqueue(RUN_NOW, Cause.ASKED, NetworkType.CONNECTED, ExistingWorkPolicy.REPLACE)
    }

    /** New data came in, as it does all day long. The copy of the day waits for Wi-Fi, and has what comes in until then as well. */
    fun onNewData() {
        if (!current.automatic) return
        val tried = prefs.getLong("last_try", 0L).takeIf { it > 0 }
        if (DailyCopy.due(copied, tried, System.currentTimeMillis(), ZoneId.systemDefault())) {
            enqueue(RUN_DAILY, Cause.NEW_DATA, NetworkType.UNMETERED, ExistingWorkPolicy.KEEP)
        }
    }

    private fun enqueue(name: String, cause: Cause, network: NetworkType, already: ExistingWorkPolicy) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            name, already,
            OneTimeWorkRequestBuilder<DriveBackupWorker>().setInputData(cause.data).setConstraints(over(network)).build(),
        )
    }

    private fun over(network: NetworkType) = Constraints.Builder().setRequiredNetworkType(network).build()

    /** Returns false on a temporary error to let WorkManager retry. */
    suspend fun upload(cause: Cause): Boolean = operation.withLock {
        val email = current.email ?: return@withLock true
        if (!current.automatic) return@withLock true
        val started = System.currentTimeMillis()
        // It may have waited long for its network, and another one gone in the meantime.
        val last = copied
        val wanted = when (cause) {
            Cause.ASKED -> last == null || started - last !in 0 until MIN_UPLOAD_GAP
            Cause.NEW_DATA -> DailyCopy.due(last, tried = null, started, ZoneId.systemDefault())
            Cause.DAILY -> DailyCopy.late(last, started)
        }
        if (!wanted) return@withLock true
        current = current.copy(busy = true)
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
                    prefs.edit().putLong("last_try", started).apply()
                    AppBackup.backupEncrypted(context, file, password)
                    val copy = DriveBackupApi.upload(token, file, prefs.getString("copy", null))
                    val now = System.currentTimeMillis()
                    prefs.edit().putLong("last_upload", now).putString("copy", copy).remove("last_try").remove("owed").apply()
                    current = current.copy(lastUpload = now)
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
            current = current.copy(busy = false)
        }
    }

    /** The copies in the account, newest first, for the user to choose which one to bring back. */
    suspend fun copies(): List<DriveBackupApi.Copy> = operation.withLock {
        val email = current.email ?: throw AuthorizationRequired()
        withContext(Dispatchers.IO) { signedIn { DriveBackupApi.copies(accessToken(email)) } }.also(::lookForOurs)
    }

    /** The user can delete in Drive what the app keeps there. Then nothing was sent, as far as anyone can tell, and another copy goes. */
    private fun lookForOurs(found: List<DriveBackupApi.Copy>) {
        val ours = prefs.getString("copy", null)
        if (found.any { ours == null || it.id == ours }) return
        prefs.edit().remove("copy").remove("last_upload").apply()
        current = current.copy(lastUpload = null)
        onNewData()
    }

    suspend fun restore(copy: DriveBackupApi.Copy, password: String): AppBackup.RestoreResult = operation.withLock {
        val email = current.email ?: throw AuthorizationRequired()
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
            cancelUniqueWork(RUN_DAILY)
        }
    }

    private fun updateIssue(issue: Issue?) {
        prefs.edit().putString("issue", issue?.name).apply()
        current = current.copy(issue = issue)
    }

    internal class AuthorizationRequired : IOException("Google authorization required")

    companion object {
        const val MIN_PASSWORD = 16
        private const val SCOPE = "https://www.googleapis.com/auth/drive.appdata"
        private const val PERIODIC = "drive-backup-daily"
        // Not "drive-backup-now": one that an earlier version left waiting would keep the user's out.
        private const val RUN_NOW = "drive-backup-asked"
        private const val RUN_DAILY = "drive-backup-new-data"
        private const val MIN_UPLOAD_GAP = 60_000L

        /** Tests put a pretend Google account here. */
        internal var google: (Context) -> AuthorizationClient = { Identity.getAuthorizationClient(it) }

        @Volatile
        private var instance: DriveBackup? = null

        fun get(context: Context): DriveBackup = instance ?: synchronized(this) {
            instance ?: DriveBackup(context.applicationContext).also { instance = it }
        }

        /**
         * A restored backup is in the place of the history that this phone's copy holds. The next copy gets a file of its own, or the days
         * that came after that backup would be gone for good. Call it at startup, before anything asks for the copies.
         */
        fun historyReplaced(context: Context) {
            context.getSharedPreferences("drive_backup", Context.MODE_PRIVATE).edit().remove("copy").commit()
        }
    }
}

class DriveBackupWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result =
        if (DriveBackup.get(applicationContext).upload(DriveBackup.Cause.of(inputData)) || runAttemptCount >= 4) Result.success()
        else Result.retry()
}

private suspend fun <T> Task<T>.result(): T = suspendCancellableCoroutine { control ->
    addOnCompleteListener { task ->
        if (!control.isActive) return@addOnCompleteListener
        if (task.isSuccessful) control.resume(task.result)
        else control.resumeWithException(task.exception ?: IOException("Google authorization did not complete"))
    }
}
