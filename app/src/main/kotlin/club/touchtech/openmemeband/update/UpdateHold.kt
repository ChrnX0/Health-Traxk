package club.touchtech.openmemeband.update

import club.touchtech.openmemeband.features.FeatureHub

/**
 * What an update would cut short: it closes the app for some seconds, and the band is out of reach until the new version connects. Whatever else
 * comes to run until the person ends it goes in here too.
 */
enum class UpdateHold { WORKOUT, SENDING }

internal fun FeatureHub.holdsUpdate(): UpdateHold? {
    val begunHere = health.phone.state.value
    return when {
        health.gps.state.value.running || begunHere.live != null || begunHere.starting != null -> UpdateHold.WORKOUT
        files.busy || icons.busy -> UpdateHold.SENDING
        else -> null
    }
}
