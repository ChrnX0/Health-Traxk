package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.airsense.AirSenseReader

/**
 * What still has to be proven of the CPAP's nights, as keys of [club.touchtech.openmemeband.features.SettingRecords.proven]. They come by two ways,
 * from the machine itself once it is [paired] and from the myAir account that somebody is [signedIn] to, and each one that is in use has its own proof.
 * With neither in use both are as untried as on the first day.
 */
internal fun cpapProofs(paired: Boolean, signedIn: Boolean): List<String> = listOfNotNull(
    AirSenseReader.PROOF.takeIf { paired || !signedIn },
    MyAirSyncer.PROOF.takeIf { signedIn || !paired },
)
