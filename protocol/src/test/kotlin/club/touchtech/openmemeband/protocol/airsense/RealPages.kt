package club.touchtech.openmemeband.protocol.airsense

/** A real page, of the bench AirSense 11 of HMS Homelab (MIT, see NOTICE). */
internal fun realPage(name: String): ByteArray = checkNotNull(PretendPages.javaClass.getResourceAsStream("/airsense/$name.bin")) { "No page $name" }.readBytes()
