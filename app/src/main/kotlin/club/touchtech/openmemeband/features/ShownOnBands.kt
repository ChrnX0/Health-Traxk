package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.data.BandLink

/**
 * Which bands show something the phone put there, by address, in the preferences called [name]. A band can't be asked, and
 * switching the thing off has to take back what is ours, on each of them, and nothing that another app put there.
 */
internal class ShownOnBands(context: Context, name: String) {
    private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val bands: Set<String> get() = prefs.getStringSet(BANDS, null).orEmpty()

    fun shownOn(band: String?) {
        if (band != null) mark(band, true)
    }

    /** Sends [empty], which leaves nothing of it on the band in reach. Lost on the way, it goes again once the band is back. */
    fun takeBack(connection: BandLink, empty: ByteArray, label: String) {
        val band = connection.readyAddress ?: return
        if (band !in bands && !prefs.getBoolean(SOME_BAND, false)) return
        // Before it is sent: a band that was carried away may lose it at once.
        mark(band, false)
        if (!connection.send(empty, label, onLost = { mark(band, true) })) mark(band, true)
    }

    private fun mark(band: String, shows: Boolean) = synchronized(this) {
        prefs.edit().putStringSet(BANDS, if (shows) bands + band else bands - band).remove(SOME_BAND).apply()
    }

    private companion object {
        const val BANDS = "held_by"

        /** Until December 2026 only this was kept: that some band shows it, and not which. */
        const val SOME_BAND = "sent"
    }
}
