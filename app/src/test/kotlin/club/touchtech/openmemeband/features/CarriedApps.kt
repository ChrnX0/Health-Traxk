package club.touchtech.openmemeband.features

/** The band apps inside this APK, by file. That of the tests may have none, as they are built apart. Whoever puts one here takes it out again. */
@Suppress("UNCHECKED_CAST")
internal val carriedApps: MutableMap<String, Any>
    get() = BundledApps::class.java.getDeclaredField("loaded").apply { isAccessible = true }.get(BundledApps) as MutableMap<String, Any>
