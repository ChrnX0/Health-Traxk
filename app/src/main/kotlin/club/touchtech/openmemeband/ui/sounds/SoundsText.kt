package club.touchtech.openmemeband.ui.sounds

import android.content.res.Resources
import androidx.annotation.StringRes
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.sound.NightSound
import club.touchtech.openmemeband.protocol.sound.NoiseSource
import club.touchtech.openmemeband.protocol.sound.SoundKind
import club.touchtech.openmemeband.ui.today.formatMinutes
import kotlin.math.roundToInt

/** How long somebody snored, in words. Null when it was none. */
internal fun Resources.snoringLength(seconds: Int): String? = when {
    seconds <= 0 -> null
    seconds < 60 -> getString(R.string.bed_under_a_minute)
    else -> formatMinutes((seconds / 60.0).roundToInt())
}

@get:StringRes
internal val SoundKind.label: Int
    get() = when (this) {
        SoundKind.SNORE -> R.string.sounds_kind_snore
        SoundKind.COUGH -> R.string.sounds_kind_cough
        SoundKind.VOICE -> R.string.sounds_kind_voice
        SoundKind.NOISE -> R.string.sounds_kind_noise
    }

@get:StringRes
internal val NoiseSource.label: Int
    get() = when (this) {
        NoiseSource.DOG -> R.string.sounds_dog
        NoiseSource.CAT -> R.string.sounds_cat
        NoiseSource.TRAFFIC -> R.string.sounds_traffic
        NoiseSource.ROOSTER -> R.string.sounds_rooster
        NoiseSource.SIREN -> R.string.sounds_siren
        NoiseSource.RING -> R.string.sounds_ring
        NoiseSource.BOOM -> R.string.sounds_boom
        NoiseSource.RAIN -> R.string.sounds_rain
        NoiseSource.CRY -> R.string.sounds_cry
        NoiseSource.WATER -> R.string.sounds_water
        NoiseSource.KNOCK -> R.string.sounds_knock
        NoiseSource.MUSIC -> R.string.sounds_music
        NoiseSource.LAUGH -> R.string.sounds_laugh
    }

/** What a sound is called: what made it, when that is known, else its kind. */
@get:StringRes
internal val NightSound.label: Int get() = source?.label ?: kind.label
