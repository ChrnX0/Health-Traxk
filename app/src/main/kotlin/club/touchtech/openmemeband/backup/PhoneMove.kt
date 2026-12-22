package club.touchtech.openmemeband.backup

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.backup.PhoneTransfer
import club.touchtech.openmemeband.protocol.backup.TransferCode
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom

/**
 * Moves the app's data to another phone over the local network (070). The receiving side ends in the same
 * staged restore as a backup file, so nothing changes there until the user confirms. Nothing changes here at all.
 */
internal object PhoneMove {
    const val WAIT_MS = 10 * 60 * 1000L
    private const val LIMIT = 600L * 1024 * 1024
    private const val PREFIX = "phone-move-"

    /** Android 17 asks before an app may talk to devices nearby; older versions have no such permission. */
    const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

    fun needsPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 37 && context.checkSelfPermission(LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED

    /** This phone's address on a Wi-Fi it joined or on its own hotspot; null when it's on neither. */
    fun localAddress(): Inet4Address? = runCatching {
        NetworkInterface.getNetworkInterfaces().asSequence()
            .filter { it.isUp && !it.isLoopback && !it.isPointToPoint && it.name.isNearby() }
            .sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
            .flatMap { it.inetAddresses.asSequence() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { it.isSiteLocalAddress }
    }.getOrNull()

    /** Leaves out mobile data and VPNs, whose addresses can look local too. */
    private fun String.isNearby() = listOf("wlan", "swlan", "ap", "softap", "eth").any { startsWith(it) }

    /** Packs the data and opens the door for one phone; null when there is no local network. */
    fun prepare(context: Context): Prepared? {
        val address = localAddress() ?: return null
        val secret = ByteArray(TransferCode.SECRET).also { SecureRandom().nextBytes(it) }
        val file = File.createTempFile(PREFIX, ".zip", context.cacheDir)
        try {
            // Listening first fixes the port, and with it the code whose password seals the file.
            val sender = PhoneTransfer.Sender(address, file, secret)
            try {
                val password = sender.code.password
                try {
                    AppBackup.backupEncrypted(context, file, password)
                } finally {
                    password.fill('0')
                }
                return Prepared(sender, file)
            } catch (e: Exception) {
                sender.close()
                throw e
            }
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    }

    class Prepared(private val sender: PhoneTransfer.Sender, private val file: File) : AutoCloseable {
        val code: String = sender.code.written()

        fun serve(progress: (Float) -> Unit): PhoneTransfer.Sent = try {
            sender.serve(System.currentTimeMillis() + WAIT_MS, progress).also { LogBook.i("Phone move: ${it.name}") }
        } finally {
            close()
        }

        override fun close() {
            sender.close()
            file.delete()
        }
    }

    fun receive(context: Context, code: TransferCode, progress: (Float) -> Unit): AppBackup.RestoreResult {
        val file = File.createTempFile(PREFIX, ".zip", context.cacheDir)
        val password = code.password
        try {
            if (localAddress() == null) throw IOException("no local network")
            PhoneTransfer.receive(code, file, LIMIT, progress)
            return AppBackup.stageRestoreEncrypted(context, file, password)
        } finally {
            password.fill('0')
            file.delete()
        }
    }

    /** What a move that was cut short by the system left behind. */
    fun clean(context: Context) {
        context.cacheDir.listFiles { f -> f.name.startsWith(PREFIX) }?.forEach { it.delete() }
    }
}
