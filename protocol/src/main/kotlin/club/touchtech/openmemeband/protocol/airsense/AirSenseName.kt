package club.touchtech.openmemeband.protocol.airsense

/** What a machine calls itself to whoever is near: "ResMed 535441", with the last numbers of the one that is written under it. */
public object AirSenseName {
    private val NAME = Regex("""ResMed (\d{4,})""")

    /** Those numbers. Null for what isn't such a name. */
    public fun numbers(name: String?): String? = name?.let(NAME::matchEntire)?.groupValues?.get(1)

    /** Whether the [name] is of the machine with this [serial] number, and not of a neighbour's. */
    public fun isOf(name: String?, serial: String): Boolean = numbers(name)?.let(serial::endsWith) == true

    /** What the machine with this [serial] number calls itself. */
    public fun of(serial: String): String = "ResMed ${serial.takeLast(6)}"

    /** What it says that it is, with the spaces that some machines leave out: "AirSense 11 AutoSet". Null when it says nothing. */
    public fun readable(product: String?): String? = product?.trim()?.replace(RUN_TOGETHER, " ")?.ifEmpty { null }

    private val RUN_TOGETHER = Regex("(?<=[a-z])(?=[0-9])|(?<=[0-9])(?=[A-Z])")
}
