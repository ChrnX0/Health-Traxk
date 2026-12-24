package club.touchtech.openmemeband.protocol.discovery

/** A usual made for a test: [nights] nights around [middle], [spread] apart on the scale the signal is compared on. */
internal fun usual(metric: NightMetric, middle: Double, spread: Double, nights: Int = 42): PersonalRange {
    val centre = metric.scaled(middle)
    val low = metric.unscaled(centre - 1.645 * spread)
    val high = metric.unscaled(centre + 1.645 * spread)
    return PersonalRange(metric, Estimate(middle, middle, middle, nights), low, high, centre, spread)
}
