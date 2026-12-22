package club.touchtech.openmemeband.protocol.features

/** At most [max] characters, without cutting an emoji in half: half of one reaches the band as "?". */
public fun String.clip(max: Int): String = when {
    length <= max -> this
    max > 0 && this[max - 1].isHighSurrogate() -> take(max - 1)
    else -> take(max)
}
