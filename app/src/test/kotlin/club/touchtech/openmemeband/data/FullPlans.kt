package club.touchtech.openmemeband.data

import androidx.work.impl.WorkManagerImpl
import java.util.concurrent.CompletableFuture

/** Lets the database of [works] take up more than the phone has left, and SQLite itself says so. */
internal class FullPlans(private val works: WorkManagerImpl) {
    /** Between two things that WorkManager does itself, and in one go, so that all of it goes to the connection that writes. */
    fun sql(vararg lines: String) = CompletableFuture.runAsync({
        val database = works.workDatabase
        database.runInTransaction(Runnable { for (line in lines) database.query(line, null).use { it.moveToFirst() } })
    }, works.workTaskExecutor.serialTaskExecutor).get()

    /** From now on these changes find no room: each a table and what is done to it. */
    fun fill(vararg changes: Pair<String, String> = ALL) = sql(
        "CREATE TABLE IF NOT EXISTS much (bytes BLOB)",
        *changes.map { (table, change) -> "CREATE TRIGGER full_${table}_${change.substringBefore(' ')} BEFORE $change ON $table BEGIN INSERT INTO much VALUES (zeroblob(9000000)); END" }
            .toTypedArray(),
        // Fewer pages than there are: it grows no more.
        "PRAGMA max_page_count = 1",
    )

    fun makeRoom() = sql(*ALL.map { (table, change) -> "DROP TRIGGER IF EXISTS full_${table}_$change" }.toTypedArray(), "PRAGMA max_page_count = 1073741823")

    companion object {
        private val ALL = listOf("WorkSpec", "SystemIdInfo", "Preference").flatMap { table -> listOf("INSERT", "UPDATE", "DELETE").map { table to it } }.toTypedArray()
    }
}
