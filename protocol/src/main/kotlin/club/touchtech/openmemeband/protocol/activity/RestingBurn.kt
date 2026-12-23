package club.touchtech.openmemeband.protocol.activity

/**
 * What the body burned at rest, out of the band's total for the day.
 *
 * Some bands send a total that hardly goes above the active calories: it counts activity again, not the
 * resting burn. No adult burns under about 800 kcal lying down all day, so less than that is no rest at all.
 */
public object RestingBurn {
    private const val MIN_KCAL_PER_HOUR = 33

    /** The resting part of [total] over the [hours] that have passed, or null when the total doesn't hold it. */
    public fun of(total: Int, active: Int, hours: Int): Int? =
        (total - active).takeIf { it > 0 && it >= MIN_KCAL_PER_HOUR * hours }
}
