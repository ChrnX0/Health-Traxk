package club.touchtech.openmemeband.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.changes.DeletionChange
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import club.touchtech.openmemeband.diagnostics.LogBook
import java.time.Instant
import kotlin.reflect.KClass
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

    /** Reads what changed since the last time. In the [background] only with the permission for it. */
    suspend fun pull(background: Boolean = false, minGapSeconds: Long = 0L) = lock.withLock {
        val install = access.installation
        val last = store.lastExternalRead(install)
        if (_state.value.lastReadMillis == null && last != null) _state.value = _state.value.copy(lastReadMillis = last * 1000)
        if (minGapSeconds > 0 && last != null && now() - last in 0 until minGapSeconds) return@withLock
        val granted = access.grantedOrNull() ?: return@withLock
        if (background && HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND !in granted) return@withLock
        _state.value = _state.value.copy(running = true)
        val failed = LinkedHashSet<String>()
        var changed = false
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
                    if (read(kind, install, HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY in granted)) changed = true
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: Exception) {
                    // Only the kind of error: the message could carry a reading.
                    LogBook.w("Health Connect: ${kind.key} wasn't read (${failure.javaClass.simpleName})")
                    failed += kind.key
                }
            }
        } finally {
            _state.value = _state.value.let {
                State(if (changed) it.version + 1 else it.version, false, store.lastExternalRead(install)?.times(1000), failed)
            }
        }
    }

    /** Erases the copies, and returns how many records they were. The next read, if there is one, starts over. */
    suspend fun forget(): Int = lock.withLock {
        store.forgetExternals().also { _state.value = State(version = _state.value.version + 1) }
    }

    /** Whether anything stored changed. */
    private suspend fun read(kind: ExternalKind, install: String, history: Boolean): Boolean {
        val before = store.externalRead(kind.key)
        val client = access.client()
        val here = before?.takeIf { it.install == install }
        // Access to older data, once given, is worth one more full read.
        val changed = if (here == null || (history && !here.history)) null else follow(client, kind, here)
        val trimmed = kind.keepDays?.let { store.trimExternal(kind.key, now() - it * DAY) } ?: 0
        return if (changed == null) {
            readAll(client, kind, install, history, here)
            true
        } else {
            changed || trimmed > 0
        }
    }

    /** Whether something changed, or null when the token is no longer good. */
    private suspend fun follow(client: HealthConnectClient, kind: ExternalKind, from: ExternalRead): Boolean? {
        var token = from.token
        var changed = false
        while (true) {
            val answer = try {
                client.getChanges(token)
            } catch (_: IllegalArgumentException) {
                // A token Health Connect doesn't know, as after its data was cleared.
                return null
            }
            if (answer.changesTokenExpired) return null
            val rows = LinkedHashMap<String, ExternalRow>()
            val gone = LinkedHashSet<String>()
            val oldest = kind.keepDays?.let { now() - it * DAY } ?: Long.MIN_VALUE
            for (change in answer.changes) {
                when (change) {
                    is DeletionChange -> {
                        rows -= change.recordId
                        gone += change.recordId
                    }
                    is UpsertionChange -> {
                        if (change.record.metadata.dataOrigin.packageName == context.packageName) continue
                        val row = kind.row(change.record)
                        // An edit can leave nothing to show, or move a record out of what is kept.
                        if (row == null || row.end < oldest) {
                            rows -= change.record.metadata.id
                            gone += change.record.metadata.id
                        } else {
                            rows[row.uid] = row
                        }
                    }
                }
            }
            store.changeExternal(kind.key, rows.values.toList(), gone.toList(), from.copy(token = answer.nextChangesToken, at = now()))
            if (rows.isNotEmpty() || gone.isNotEmpty()) changed = true
            if (!answer.hasMore) return changed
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
        pages(client, kind.type, from, at + AHEAD_DAYS * DAY) { records ->
            val rows = records.filter { it.metadata.dataOrigin.packageName != context.packageName }.mapNotNull(kind::row)
            store.putExternal(rows, pass)
        }
        store.finishExternal(kind.key, from, pass, ExternalRead(token, install, history, at))
    }

    private suspend fun <T : Record> pages(client: HealthConnectClient, type: KClass<T>, from: Long, until: Long, take: (List<T>) -> Unit) {
        var page: String? = null
        do {
            val answer = client.readRecords(
                ReadRecordsRequest(
                    recordType = type,
                    timeRangeFilter = TimeRangeFilter.between(Instant.ofEpochSecond(from), Instant.ofEpochSecond(until)),
                    pageSize = PAGE,
                    pageToken = page,
                ),
            )
            take(answer.records)
            // Some versions end with an empty text instead of null.
            page = answer.pageToken?.takeIf { it.isNotEmpty() }
        } while (page != null)
    }

    private companion object {
        const val DAY = 86_400L
        const val RECENT_DAYS = 30L
        const val AHEAD_DAYS = 366L
        const val PAGE = 1000
    }
}
