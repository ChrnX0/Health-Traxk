package club.touchtech.openmemeband.tv

import android.content.Context
import club.touchtech.openmemeband.backup.PhoneMove
import club.touchtech.openmemeband.protocol.tv.TvDial

/** The network of the house, as far as a TV needs it. */
internal interface House : TvSearch {
    /** What of this phone keeps it from any TV. */
    fun barred(): TvTrouble?

    /** The way to what is at [host]. */
    fun dial(host: String): TvDial
}

/** The network this phone is on. */
internal class PhoneHouse(private val context: Context) : House, TvSearch by NsdTvSearch(context) {
    private val lan = LanDial(context)

    override fun barred(): TvTrouble? = when {
        PhoneMove.needsPermission(context) -> TvTrouble.PERMISSION
        PhoneMove.localAddress() == null -> TvTrouble.NO_NETWORK
        else -> null
    }

    override fun dial(host: String): TvDial = lan.to(host)
}
