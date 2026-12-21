package club.touchtech.openmemeband.protocol.backup

/** Version 2 introduced checksums; version 3 adds the two scheduling preference files. */
public object BackupFormat {
    public const val OLDEST: Int = 1
    public const val CURRENT: Int = 3
    public const val CHECKSUMS_SINCE: Int = 2

    public fun supports(version: Int): Boolean = version in OLDEST..CURRENT
    public fun requiresChecksums(version: Int): Boolean = version >= CHECKSUMS_SINCE
}
