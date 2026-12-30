package club.touchtech.openmemeband.update

import club.touchtech.openmemeband.features.FeatureHub
import club.touchtech.openmemeband.protocol.hometest.WalkRun.Stage

/**
 * What an update would cut short: it closes the app for some seconds, and the band is out of reach until the new version connects. Whatever else
 * comes to run until the person ends it goes in here too.
 */
enum class UpdateHold { WORKOUT, WALK, LISTENING, SENDING, AFTER_WORKOUT }

private val WALKING = setOf(Stage.COUNTDOWN, Stage.WALKING, Stage.RECOVERY)

internal fun FeatureHub.holdsUpdate(): UpdateHold? {
    val begunHere = health.phone.state.value
    return when {
        health.gps.state.value.running || begunHere.live != null || begunHere.starting != null -> UpdateHold.WORKOUT
        // From the countdown to the minute of standing still after it: the walk is kept only at the end of that.
        health.walk.state.value?.stage in WALKING -> UpdateHold.WALK
        // Closing the app would end the listening, and Android lets nothing but a tap begin it again.
        nightSounds.now.value != null -> UpdateHold.LISTENING
        files.busy || icons.busy -> UpdateHold.SENDING
        health.hearingAfter -> UpdateHold.AFTER_WORKOUT
        else -> null
    }
}
