package club.touchtech.openmemeband.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.changes.DeletionChange
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.request.ChangesTokenRequest
import club.touchtech.openmemeband.backup.DriveBackup
import club.touchtech.openmemeband.diagnostics.LogBook
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps a copy of what other apps write to Health Connect, one [ExternalKind] at a time. The first read takes
 * everything it may; after that Health Connect says what changed since the last time ("changes token"), including
 * what was deleted. A token dies after 30 days unused, or when Health Connect is cleared: then the period is read
 * again and what isn't there any more goes. The app's own records are never taken, and nothing here mixes with the
 * band's tables.
 */
class HealthConnectMirror internal constructor(
    private val context: Context,
    private val store: HealthStore,
    private val access: HealthConnectAccess,
    private val now: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    data class State(
        /** Bumps when something stored changed, so screens can reload. */
        val version: Long = 0L,
        val running: Boolean = false,
        val lastReadMillis: Long? = null,
        /** Kinds the last read couldn't take; they are tried again on the next one. */
        val failed: Set<String> = emptySet(),
    )

    private val lock = Mutex()
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Whether the read under way stored anything. One that fails halfway leaves here what it had brought, and the screens must show it. */
    private var changed = false

    /** Says when these copies were read, also where nothing reads any more. */
    suspend fun recall() = lock.withLock { recalled() }

    private fun recalled(): Long? = store.lastExternalRead(access.installation).also { last ->
        if (_state.value.lastReadMillis == null && last != null) _state.value = _state.value.copy(lastReadMillis = last * 1000)
    }

    /** Reads what changed since the last time. In the [background] only with the permission for it. */
    suspend fun pull(background: Boolean = false, minGapSeconds: Long = 0L) = lock.withLock {
        val install = access.installation
        val last = recalled()
        if (minGapSeconds > 0 && last != null && now() - last in 0 until minGapSeconds) return@withLock
        val granted = access.grantedOrNull() ?: return@withLock
        if (background && HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND !in granted) return@withLock
        _state.value = _state.value.copy(running = true)
        val failed = LinkedHashSet<String>()
        changed = false
        try {
            for (kind in ExternalKinds.ALL) {
                if (kind.permission !in granted) {
                    // Taken away on this phone. A backup restored on a new one keeps its copy until it is allowed here.
                    if (store.externalRead(kind.key)?.install == install) {
                        store.forgetExternal(kind.key)
                        changed = true
                    }
                    continue
                }
                if (!access.has(kind.feature)) continue
                try {
                    read(kind, install, HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY in granted)
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: Exception) {
                    // Only the kind of error: the message could carry a reading.
                    LogBook.w("Health Connect: ${kind.key} wasn't read (${failure.javaClass.simpleName})")
                    failed += kind.key
                }
            }
        } finally {
            if (changed) store.notifyCopied()
            _state.value = _state.value.let {
                State(if (changed) it.version + 1 else it.version, false, store.lastExternalRead(install)?.times(1000), failed)
            }
        }
    }

    /** Erases the copies, and returns how many records they were. The next read, if there is one, starts over. */
    suspend fun forget(): Int = lock.withLock {
        store.forgetExternals().also {
            store.notifyCopied()
            _state.value = State(version = _state.value.version + 1)
            DriveBackup.get(context).onErased()
        }
    }

    private suspend fun read(kind: ExternalKind, install: String, history: Boolean) {
        val client = access.clientInTurn()
        val here = store.externalRead(kind.key)?.takeIf { it.install == install }
        val whole = when {
            here == null -> true
            // Access to older data, once given, is worth one more full read.
            history && !here.history -> true
            // Android's log of changes goes back 32 days. It takes an older token all the same, and doesn't say what it leaves out.
            now() - here.at > RECENT_DAYS * DAY -> true
            else -> !follow(client, kind, here)
        }
        if (kind.keepDays != null && store.trimExternal(kind.key, now() - kind.keepDays * DAY) > 0) changed = true
        if (whole) readAll(client, kind, install, history, here)
    }

    /** False when the token is no longer good, and everything has to be read again. */
    private suspend fun follow(client: HealthConnectClient, kind: ExternalKind, from: ExternalRead): Boolean {
        var token = from.token
        while (true) {
            val answer = try {
                client.getChanges(token, HealthConnectSize.page(kind.type))
            } catch (_: IllegalArgumentException) {
                // A token Health Connect doesn't know, as after its data was cleared.
                return false
            }
            if (answer.changesTokenExpired) return false
            val rows = LinkedHashMap<String, ExternalRow>()
            val gone = LinkedHashSet<String>()
            val oldest = kind.keepDays?.let { now() - it * DAY } ?: Long.MIN_VALUE
            // Android tells every deletion after all that was written, also that of a record written again since under its own name. What it gives as
            // written is there.
            answer.changes.filterIsInstance<DeletionChange>().mapTo(gone) { it.recordId }
            for (record in answer.changes.filterIsInstance<UpsertionChange>().map { it.record }) {
                if (record.metadata.dataOrigin.packageName == context.packageName) continue
                val id = record.metadata.id
                val row = kind.row(record)
                // An edit can leave nothing to show, or move a record out of what is kept.
                if (row == null || row.end < oldest) {
                    rows -= id
                    gone += id
                } else {
                    rows[id] = row
                    gone -= id
                }
            }
            // What comes after this page is as old as before, until the last one is here.
            val at = if (answer.hasMore) from.at else now()
            store.changeExternal(kind.key, rows.values.toList(), gone.toList(), from.copy(token = answer.nextChangesToken, at = at))
            if (rows.isNotEmpty() || gone.isNotEmpty()) changed = true
            if (!answer.hasMore) return true
            token = answer.nextChangesToken
        }
    }

    private suspend fun readAll(client: HealthConnectClient, kind: ExternalKind, install: String, history: Boolean, before: ExternalRead?) {
        // Asked for before reading: what is written meanwhile comes with the next changes instead of being missed.
        val token = client.getChangesToken(ChangesTokenRequest(setOf(kind.type)))
        val pass = System.nanoTime()
        val at = now()
        val kept = kind.keepDays?.let { at - it * DAY } ?: 0L
        val from = when {
            history -> kept
            // Without that access an app sees 30 days before the permission and all that came after.
            else -> maxOf(kept, minOf(at - RECENT_DAYS * DAY, (before?.at ?: at) - DAY))
        }
        // Planned workouts are in the future.
        HealthConnectSources.pages(client, kind.type, from, at + AHEAD_DAYS * DAY) { records ->
            val rows = records.filter { it.metadata.dataOrigin.packageName != context.packageName }.mapNotNull(kind::row)
            store.putExternal(rows, pass)
            if (rows.isNotEmpty()) changed = true
        }
        store.finishExternal(kind.key, from, pass, ExternalRead(token, install, history, at))
        changed = true
    }

    private companion object {
        const val DAY = 86_400L
        const val RECENT_DAYS = 30L
        const val AHEAD_DAYS = 366L
    }
}
