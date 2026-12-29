package club.touchtech.openmemeband.tv

import android.content.Context
import android.os.PowerManager
import club.touchtech.openmemeband.backup.PhoneMove
import club.touchtech.openmemeband.features.BandAppLink
import club.touchtech.openmemeband.protocol.tv.TvDial
import kotlinx.coroutines.CoroutineScope

/** All that commands a TV: the paired ones, how one is paired, the hand on the remote, and the wrist that uses it (docs/controle-da-tv.md). */
class TvFeature internal constructor(
    private val context: Context,
    link: BandAppLink,
    scope: CoroutineScope,
    /** A key from the wrist reached a TV. */
    proved: () -> Unit,
    barred: () -> TvTrouble? = { standsInTheWay(context) },
    internal val search: TvSearch = NsdTvSearch(context),
    dial: (host: String) -> TvDial = LanDial(context).let { lan -> { host -> lan.to(host) } },
) {
    val tvs = TvStore(context)

    private val wakeLock by lazy {
        context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HealthTraxk:tv").apply { setReferenceCounted(false) }
    }

    val remote = TvRemote({ tvs.read().current }, scope, LanDoor(tvs, search, dial = dial), barred, ::stayAwake)

    /** A TV just paired is opened at once: the key it shows where it takes the remote's keys is learned while the person is still in front of it. */
    val pairer = TvPairer(tvs, scope, barred, onPaired = { remote.use() }, dial = dial)
    val wrist = TvBandApp(context, link, scope, remote, tvs, proved)

    /** A sleeping phone would answer a touch only when it woke up for something else. */
    private fun stayAwake(ms: Long) = synchronized(wakeLock) {
        if (ms > 0) wakeLock.acquire(ms) else if (wakeLock.isHeld) wakeLock.release()
    }

    fun report(): List<String> = wrist.report()

    companion object {
        /** Told from the wrist, a TV obeyed: in the records of what this app has seen work. */
        const val PROOF = "tv_remote"

        /** What of this phone keeps it from any TV. */
        internal fun standsInTheWay(context: Context): TvTrouble? = when {
            PhoneMove.needsPermission(context) -> TvTrouble.PERMISSION
            PhoneMove.localAddress() == null -> TvTrouble.NO_NETWORK
            else -> null
        }
    }
}
