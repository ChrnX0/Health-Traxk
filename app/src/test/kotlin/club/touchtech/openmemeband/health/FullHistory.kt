package club.touchtech.openmemeband.health

/** Lets the history take up more than the phone has left, and SQLite itself says so. `FullPlans` does the same to what is planned. */
internal class FullHistory(private val store: HealthStore) {
    private val db get() = store.writableDatabase

    /** From now on no change finds room. The triggers belong to the connection, and nothing of them is in the file. */
    fun fill() {
        db.execSQL("CREATE TABLE much (bytes BLOB)")
        for (table in tables()) for (change in CHANGES)
            db.execSQL("CREATE TEMP TRIGGER full_${table}_$change BEFORE $change ON main.$table BEGIN INSERT INTO much VALUES (zeroblob(9000000)); END")
        // Fewer pages than there are: it grows no more.
        pages(1)
    }

    /** From now on Android lets nobody write in it, as when the phone's storage turned read-only. */
    fun refuse() = db.execSQL("PRAGMA query_only = 1")

    fun makeRoom() {
        db.execSQL("PRAGMA query_only = 0")
        pages(1_073_741_823)
        for (table in tables()) for (change in CHANGES) db.execSQL("DROP TRIGGER IF EXISTS full_${table}_$change")
        db.execSQL("DROP TABLE IF EXISTS much")
    }

    private fun pages(most: Int) = db.rawQuery("PRAGMA max_page_count = $most", null).use { it.moveToFirst() }

    private fun tables(): List<String> =
        db.rawQuery("SELECT name FROM main.sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT IN ('android_metadata', 'much')", null)
            .use { c -> List(c.count) { c.moveToNext(); c.getString(0) } }

    private companion object {
        val CHANGES = listOf("INSERT", "UPDATE", "DELETE")
    }
}
