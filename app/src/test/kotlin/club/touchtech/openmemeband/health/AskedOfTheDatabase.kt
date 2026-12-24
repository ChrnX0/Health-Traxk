package club.touchtech.openmemeband.health

// What the app asks of the health database and how the database goes about it. A test can count on these where it can't on a clock.

private fun Any.hidden(name: String): Any? = generateSequence<Class<*>>(javaClass) { it.superclass }
    .firstNotNullOf { c -> c.declaredFields.firstOrNull { it.name == name } }.apply { isAccessible = true }.get(this)

/** Each open connection's own log of what it was given: a count, and the last twenty statements. */
private fun HealthStore.logs(): List<Any> {
    val pool = readableDatabase.hidden("mConnectionPoolLocked")!!
    val connections = listOfNotNull(pool.hidden("mAvailablePrimaryConnection")) + (pool.hidden("mAvailableNonPrimaryConnections") as List<*>).filterNotNull()
    return connections.map { it.hidden("mRecentOperations")!! }
}

/** How many operations the database was given since it was opened: two for a query, which is prepared and then run. */
internal fun HealthStore.operations(): Long = logs().sumOf { (it.hidden("mGeneration") as Int).toLong() }

/** The statements the database was given while [work] ran, each once: up to its last twenty operations. */
internal fun HealthStore.asked(work: () -> Unit): List<String> {
    val before = operations()
    work()
    val log = logs().single()
    val kept = log.hidden("mOperations") as Array<*>
    val last = log.hidden("mIndex") as Int
    val made = (operations() - before).coerceAtMost(kept.size.toLong()).toInt()
    return (made - 1 downTo 0).mapNotNull { kept[(last - it).mod(kept.size)]?.hidden("mSql") as String? }.distinct()
}

/** The steps the database takes to answer [sql]. */
internal fun HealthStore.plan(sql: String): List<String> = readableDatabase.rawQuery("EXPLAIN QUERY PLAN $sql", null).use { c -> c.map { it.getString(3) } }
