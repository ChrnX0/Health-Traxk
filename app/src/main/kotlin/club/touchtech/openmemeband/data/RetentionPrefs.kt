package club.touchtech.openmemeband.data

import android.content.Context
import club.touchtech.openmemeband.diagnostics.ConnectionHistoryStore
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.AssistantHistoryStore
import club.touchtech.openmemeband.health.DailySummaryStore
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.countSpentRawFiles
import club.touchtech.openmemeband.health.deleteSpentRawFiles
import club.touchtech.openmemeband.protocol.data.Retention
import java.io.File
import java.time.Instant
import java.time.ZoneId

/**
 * How long this phone keeps logs, the record of AI requests, exported copies and the band's raw minute
 * files (083). Everything is kept until the user picks a period. Not in backups: restoring one must not
 * start deleting.
 */
internal object RetentionPrefs {
    private const val DAY_MS = 86_400_000L

    private fun prefs(context: Context) = context.getSharedPreferences("retention", Context.MODE_PRIVATE)

    fun days(context: Context, kind: Retention.Kind): Int = Retention.days(kind, prefs(context).getInt(kind.name, 0))

    fun setDays(context: Context, kind: Retention.Kind, days: Int) {
        prefs(context).edit().putInt(kind.name, Retention.days(kind, days)).apply()
    }

    /** At most once a day, off the main thread; [force] right after the user changed a period. */
    @Synchronized
    fun apply(context: Context, force: Boolean = false) {
        val now = System.currentTimeMillis()
        val p = prefs(context)
        if (Retention.Kind.entries.all { days(context, it) == 0 }) return
        if (!force && now - p.getLong("last_run", 0L) in 0 until DAY_MS) return
        Retention.Kind.entries.forEach { kind ->
            val oldest = Retention.cutoff(days(context, kind), now) ?: return@forEach
            runCatching { apply(context, kind, oldest) }.onFailure { LogBook.w("Retention: ${kind.name} failed", it) }
        }
        p.edit().putLong("last_run", now).apply()
    }

    /** How many items of [kind] are older than [oldest], so the question can say what goes. */
    fun count(context: Context, kind: Retention.Kind, oldest: Long): Int = when (kind) {
        Retention.Kind.DIAGNOSTICS -> {
            val log = LogBook.fileContents()
            val kept = Retention.pruneLog(log, Instant.ofEpochMilli(oldest).atZone(ZoneId.systemDefault()).toLocalDate())
            log.lines().size - kept.lines().size +
                ConnectionHistoryStore.list(context).count { it.timestampMillis < oldest } +
                PermissionHistory.countOlder(context, oldest) +
                SharedAccess.reads(context).count { it.at * 1000 < oldest }
        }
        Retention.Kind.ASSISTANT -> AssistantHistoryStore.list(context).count { it.timestampMillis < oldest }
        Retention.Kind.EXPORTS -> oldExports(context, oldest).count()
        Retention.Kind.RAW_FILES -> HealthStore.get(context).countSpentRawFiles(oldest / 1000)
    }

    private fun oldExports(context: Context, oldest: Long) =
        File(context.cacheDir, "shared").walkBottomUp().filter { it.isFile && it.lastModified() < oldest }

    private fun apply(context: Context, kind: Retention.Kind, oldest: Long) {
        when (kind) {
            Retention.Kind.DIAGNOSTICS -> {
                LogBook.prune(Instant.ofEpochMilli(oldest).atZone(ZoneId.systemDefault()).toLocalDate())
                ConnectionHistoryStore.prune(context, oldest)
                PermissionHistory.prune(context, oldest)
                SharedAccess.prune(context, oldest)
            }
            Retention.Kind.ASSISTANT -> {
                AssistantHistoryStore.prune(context, oldest)
                DailySummaryStore.prune(context, oldest)
            }
            Retention.Kind.EXPORTS -> oldExports(context, oldest).forEach { it.delete() }
            Retention.Kind.RAW_FILES -> {
                val count = HealthStore.get(context).deleteSpentRawFiles(oldest / 1000)
                if (count > 0) LogBook.i("Retention: $count raw minute files dropped")
            }
        }
    }
}
