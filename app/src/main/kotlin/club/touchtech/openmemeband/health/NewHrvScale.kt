package club.touchtech.openmemeband.health

import android.annotation.SuppressLint
import android.content.Context

/**
 * Whether the user is still to be told that the HRV of their nights is on another scale. [fillHrv] works out the stored ones again, and numbers that
 * are smaller from one day to the next would look like something that happened to the heart. Only who knew the others is told, on Hoje, until they
 * close it. Kept with the notes of the sleep page, which the backup has.
 */
internal object NewHrvScale {
    private const val UNTOLD = "hrv_scale_untold"

    private fun notes(context: Context) = context.getSharedPreferences("sleep_notes", Context.MODE_PRIVATE)

    fun isUntold(context: Context): Boolean = notes(context).getBoolean(UNTOLD, false)

    @SuppressLint("ApplySharedPref") // the app may not live to the next line
    fun changes(context: Context) {
        notes(context).edit().putBoolean(UNTOLD, true).commit()
    }

    fun told(context: Context) = notes(context).edit().remove(UNTOLD).apply()
}
