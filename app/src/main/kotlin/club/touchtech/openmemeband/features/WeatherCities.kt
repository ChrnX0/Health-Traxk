package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.protocol.activity.RoutePrivacy
import club.touchtech.openmemeband.protocol.features.Alerts
import club.touchtech.openmemeband.protocol.features.WeatherLocation
import java.util.Locale

/** A city whose weather is on the wrist: where it is, and what the band keeps it under. */
data class WeatherCity(val place: WeatherPlace, val onBand: WeatherLocation)

/** How many cities the band has room for, the main one included. */
const val MAX_WEATHER_CITIES = 10

/** Every code of ours begins like this. */
internal const val OUR_CITIES = "omb:"

/** The band keeps so many bytes of a city's name. */
private const val MAX_NAME_BYTES = 64
private const val SAME_CITY_M = 50_000.0

/**
 * The cities whose weather goes to the band, in its order. The first is the main one: watch faces, widgets and alerts only
 * have the weather of that one. While the phone is in one of the others, or that one is the main city too, it isn't there twice.
 */
fun FeatureState.citiesOnBand(): List<WeatherCity> {
    val main = weatherPlace?.takeIf { weatherOn } ?: return emptyList()
    val places = (listOf(main) + weatherCities.filterNot { it.sameCity(main) }).take(MAX_WEATHER_CITIES)
    return places.zip(shortNames(places)) { place, name -> WeatherCity(place, WeatherLocation(codeFor(place, name), name)) }
}

/** The fewest parts of each name, from its beginning, that tell it from the others: "São Paulo" and not "São Paulo, Brasil". */
private fun shortNames(places: List<WeatherPlace>): List<String> {
    val names = places.map { it.nameParts() }
    fun reads(name: List<String>, parts: Int) = name.take(parts).joinToString(", ")
    return names.mapIndexed { i, mine ->
        val enough = (1..mine.size).firstOrNull { n -> names.withIndex().none { (j, other) -> j != i && reads(other, n).equals(reads(mine, n), ignoreCase = true) } }
        // To the band, a place without a name is an empty one.
        Alerts.clip(reads(mine, enough ?: mine.size), MAX_NAME_BYTES).ifEmpty { "?" }
    }
}

/** The band keeps the first name it was given for a code, so another name needs another code. */
private fun codeFor(place: WeatherPlace, name: String): String =
    OUR_CITIES + Integer.toHexString("%.3f,%.3f,%s".format(Locale.ROOT, place.latitude, place.longitude, name).hashCode())

/** "City, region, country" */
private fun WeatherPlace.nameParts(): List<String> = name.split(',').map(String::trim).filter(String::isNotEmpty)

/** The phone's position and the search give the same city other coordinates, and more or less after its name. */
fun WeatherPlace.sameCity(other: WeatherPlace): Boolean =
    nameParts().firstOrNull().equals(other.nameParts().firstOrNull(), ignoreCase = true) &&
        RoutePrivacy.distanceMeters(latitude, longitude, other.latitude, other.longitude) <= SAME_CITY_M

/** Whether [place] can't be added: it is there. The city the phone is in now can be, for when the phone leaves it. */
fun FeatureState.hasCity(place: WeatherPlace): Boolean =
    weatherCities.any { it.sameCity(place) } || !weatherFollow && weatherPlace?.sameCity(place) == true

/** With [place] among the others, [at] its place there, if there is room for it. */
fun FeatureState.withCity(place: WeatherPlace, at: Int = weatherCities.size): FeatureState =
    if (hasCity(place) || weatherCities.size >= MAX_WEATHER_CITIES - 1) this
    else copy(weatherCities = weatherCities.toMutableList().apply { add(minOf(at, size), place) })

/** The others as they come in [order]. One that isn't there, added meanwhile, goes last. */
fun FeatureState.withOrder(order: List<WeatherPlace>): FeatureState =
    copy(weatherCities = weatherCities.sortedBy { city -> order.indexOf(city).takeIf { it >= 0 } ?: order.size })

/** [place] becomes the main city, and stays put. If it was one of the others, the city that was the main one takes its place there. */
fun FeatureState.withMainCity(place: WeatherPlace): FeatureState {
    val was = weatherPlace?.takeUnless { old -> weatherFollow || weatherCities.any { it.sameCity(old) } }
    val others = weatherCities.mapNotNull { if (it.sameCity(place)) was else it }
    return copy(weatherOn = true, weatherPlace = place, weatherFollow = false, weatherCities = others)
}
