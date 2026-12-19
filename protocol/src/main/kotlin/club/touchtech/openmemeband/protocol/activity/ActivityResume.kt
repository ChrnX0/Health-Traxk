package club.touchtech.openmemeband.protocol.activity

/** Validates a short-lived list of files from a previously interrupted transfer. */
public object ActivityResume {
    public fun valid(savedAt: Long, now: Long, windowMillis: Long, savedAddress: String?, address: String): Boolean =
        savedAt > 0 && windowMillis > 0 && now >= savedAt && now - savedAt < windowMillis && savedAddress == address

    public fun parseKeys(keys: Set<String>): Set<ActivityFileId> = keys.mapNotNull { key ->
        runCatching {
            require(key.length == ActivityFileId.SIZE * 2)
            require(key.all { it in '0'..'9' || it in 'a'..'f' })
            ActivityFileId.parse(ByteArray(ActivityFileId.SIZE) { key.substring(it * 2, it * 2 + 2).toInt(16).toByte() })
        }.getOrNull()
    }.toSet()
}
