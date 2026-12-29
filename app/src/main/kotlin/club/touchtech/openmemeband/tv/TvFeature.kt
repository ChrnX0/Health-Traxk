package club.touchtech.openmemeband.tv

import android.content.Context
import android.os.PowerManager
import androidx.annotation.VisibleForTesting
import club.touchtech.openmemeband.features.BandAppLink
import kotlinx.coroutines.CoroutineScope

/** All that commands a TV: the paired ones, how one is paired, the hand on the remote, and the wrist that uses it (docs/controle-da-tv.md). */
class TvFeature internal constructor(
    private val context: Context,
    link: BandAppLink,
    scope: CoroutineScope,
    /** A key from the wrist reached a TV. */
    proved: () -> Unit,
) {
    private val real = PhoneHouse(context)

    /** Asked for each time, for a test to change it once the app is there. */
    internal val house: House get() = replacement ?: real
    val tvs = TvStore(context)

    private val wakeLock by lazy {
        context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HealthTraxk:tv").apply { setReferenceCounted(false) }
    }

    val remote = TvRemote({ tvs.read().current }, scope, LanDoor(tvs, { house.around() }) { house.dial(it) }, { house.barred() }, ::stayAwake)

    /** A TV just paired is opened at once: the key it shows where it takes the remote's keys is learned while the person is still in front of it. */
    val pairer = TvPairer(tvs, scope, { house.barred() }, onPaired = { remote.use() }) { house.dial(it) }
    val wrist = TvBandApp(context, link, scope, remote, tvs, proved)

    /** A sleeping phone would answer a touch only when it woke up for something else. */
    private fun stayAwake(ms: Long) = synchronized(wakeLock) {
        if (ms > 0) wakeLock.acquire(ms) else if (wakeLock.isHeld) wakeLock.release()
    }

    fun report(): List<String> = wrist.report()

    companion object {
        /** Told from the wrist, a TV obeyed: in the records of what this app has seen work. */
        const val PROOF = "tv_remote"

        /** In the place of the phone's own network: no test has a TV on it. */
        @VisibleForTesting
        internal var replacement: House? = null
    }
}
