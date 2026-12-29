package club.touchtech.openmemeband.tv

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import club.touchtech.openmemeband.backup.PhoneMove
import club.touchtech.openmemeband.diagnostics.LogBook
import java.net.Inet4Address
import kotlin.coroutines.resume
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** Android's own search for what the devices of the house announce to each other. */
internal class NsdTvSearch(private val context: Context) : TvSearch {
    override fun around(): Flow<List<FoundTv>> = callbackFlow {
        // Without the permission Android 17 would open a window of its own, over whatever the person is doing.
        if (PhoneMove.needsPermission(context)) {
            close()
            return@callbackFlow
        }
        val android = context.getSystemService(NsdManager::class.java)
        val found = LinkedHashMap<String, FoundTv>()
        fun change(by: () -> Unit) = synchronized(found) {
            by()
            trySend(found.values.toList())
        }
        val announced = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onServiceFound(service: NsdServiceInfo) { announced.trySend(service) }
            override fun onServiceLost(service: NsdServiceInfo) { change { found.remove(service.serviceName) } }
            override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
            override fun onStartDiscoveryFailed(type: String, code: Int) {
                LogBook.w("TV search: not started ($code)")
                close()
            }
        }
        val hearing = letThePhoneHear()
        runCatching { android.discoverServices(SERVICE, NsdManager.PROTOCOL_DNS_SD, listener) }.onFailure {
            LogBook.w("TV search: not started (${it.javaClass.simpleName})")
            close()
        }
        launch {
            // One at a time: older versions refuse a question while another is open.
            for (service in announced) {
                val tv = android.addressOf(service)
                if (tv != null) change { found[service.serviceName] = tv } else launch { delay(AGAIN_MS); announced.trySend(service) }
            }
        }
        awaitClose {
            runCatching { android.stopServiceDiscovery(listener) }
            hearing?.release()
        }
    }.conflate()

    /** Older versions leave it to the app to keep the Wi-Fi from dropping what isn't meant for this phone alone. */
    private fun letThePhoneHear(): WifiManager.MulticastLock? =
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.TIRAMISU) null
        else runCatching { context.getSystemService(WifiManager::class.java).createMulticastLock("HealthTraxk:tv").apply { acquire() } }.getOrNull()

    private suspend fun NsdManager.addressOf(service: NsdServiceInfo): FoundTv? = withTimeoutOrNull(ANSWER_MS) {
        suspendCancellableCoroutine { answer ->
            val listener = object : NsdManager.ResolveListener {
                override fun onServiceResolved(service: NsdServiceInfo) = answer.resume(service.tv())
                override fun onResolveFailed(service: NsdServiceInfo, code: Int) = answer.resume(null)
            }
            if (Build.VERSION.SDK_INT >= 34) answer.invokeOnCancellation { runCatching { stopServiceResolution(listener) } }
            @Suppress("DEPRECATION") // What replaced it isn't on every version, and an address that changes is looked for again.
            runCatching { resolveService(service, listener) }.onFailure { answer.resume(null) }
        }
    }

    private fun NsdServiceInfo.tv(): FoundTv? {
        @Suppress("DEPRECATION")
        val all = if (Build.VERSION.SDK_INT >= 34) hostAddresses else listOfNotNull(host)
        val host = (all.firstOrNull { it is Inet4Address } ?: all.firstOrNull())?.hostAddress ?: return null
        return FoundTv(serviceName, host, attributes["bt"]?.decodeToString()?.trim()?.uppercase()?.ifEmpty { null })
    }

    private companion object {
        /** What Google TV and Android TV announce for remote controls. */
        const val SERVICE = "_androidtvremote2._tcp"
        const val ANSWER_MS = 4_000L
        const val AGAIN_MS = 1_000L
    }
}
