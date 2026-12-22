package club.touchtech.openmemeband.protocol.backup

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest

/**
 * Hands one file to one other phone on the same network. The file is already encrypted with
 * [TransferCode.password]; the token only decides who may download it.
 */
public object PhoneTransfer {
    private const val HELLO = 0x48545831 // "HTX1"
    private const val DONE = 0x2a
    private const val READ_MS = 15_000
    private const val WRONG_LIMIT = 5

    public enum class Sent { DELIVERED, TIMED_OUT, TOO_MANY_WRONG_CODES, CLOSED }

    /** Listens on [address] only. Close it to stop [serve]. */
    public class Sender(address: InetAddress, private val file: File, secret: ByteArray) : AutoCloseable {
        private val server: ServerSocket = listen(address)
        public val code: TransferCode = TransferCode(address.address, server.localPort, secret)

        /** Waits until [deadline] (Unix ms) for the other phone; the file goes out whole once and never again. */
        public fun serve(deadline: Long, progress: (Float) -> Unit = {}): Sent {
            var wrong = 0
            while (true) {
                val left = deadline - System.currentTimeMillis()
                if (left <= 0) return Sent.TIMED_OUT
                val peer = try {
                    server.soTimeout = left.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    server.accept()
                } catch (_: SocketTimeoutException) {
                    return Sent.TIMED_OUT
                } catch (e: IOException) {
                    if (server.isClosed) return Sent.CLOSED
                    throw e
                }
                try {
                    peer.use {
                        it.soTimeout = READ_MS
                        val input = DataInputStream(it.getInputStream())
                        val out = DataOutputStream(it.getOutputStream().buffered())
                        val token = ByteArray(TransferCode.TOKEN)
                        val hello = input.readInt()
                        input.readFully(token)
                        if (hello != HELLO || !MessageDigest.isEqual(token, code.token)) {
                            wrong++
                        } else {
                            out.writeInt(HELLO)
                            out.writeLong(file.length())
                            file.inputStream().use { source -> pass(source::read, file.length(), out::write, progress) }
                            out.flush()
                            // Only the other side knows it arrived whole; without its word the code still works.
                            if (input.read() == DONE) return Sent.DELIVERED
                        }
                    }
                } catch (_: IOException) {
                    // That phone went away, or never spoke this protocol. Keep waiting for the right one.
                    if (server.isClosed) return Sent.CLOSED
                }
                if (wrong >= WRONG_LIMIT) return Sent.TOO_MANY_WRONG_CODES
            }
        }

        override fun close(): Unit = server.close()

        private fun listen(address: InetAddress): ServerSocket {
            for (port in TransferCode.PORTS) {
                val socket = ServerSocket()
                try {
                    socket.bind(InetSocketAddress(address, port), 1)
                    return socket
                } catch (_: IOException) {
                    socket.close()
                }
            }
            throw IOException("no free port")
        }
    }

    /** Downloads the file [code] stands for into [target]. Throws when it can't be reached, refuses or cuts off. */
    public fun receive(code: TransferCode, target: File, limit: Long, progress: (Float) -> Unit = {}) {
        val address = InetAddress.getByAddress(code.address)
        // The code can only name a phone nearby, never a server elsewhere.
        if (!address.isSiteLocalAddress && !address.isLoopbackAddress && !address.isLinkLocalAddress) throw IOException("not a local address")
        Socket().use { socket ->
            socket.connect(InetSocketAddress(address, code.port), READ_MS)
            socket.soTimeout = READ_MS
            val input = DataInputStream(socket.getInputStream().buffered())
            val out = socket.getOutputStream()
            DataOutputStream(out).run {
                writeInt(HELLO)
                write(code.token)
                flush()
            }
            if (input.readInt() != HELLO) throw IOException("unexpected answer")
            val size = input.readLong()
            if (size !in 1..limit) throw IOException("size")
            target.outputStream().use { file -> pass(input::read, size, file::write, progress) }
            // The file is here whole; a lost goodbye doesn't make it less so.
            runCatching {
                out.write(DONE)
                out.flush()
            }
        }
    }

    private fun pass(read: (ByteArray, Int, Int) -> Int, size: Long, write: (ByteArray, Int, Int) -> Unit, progress: (Float) -> Unit) {
        val buffer = ByteArray(64 * 1024)
        var done = 0L
        while (done < size) {
            val n = read(buffer, 0, minOf(buffer.size.toLong(), size - done).toInt())
            if (n < 0) throw IOException("cut off")
            write(buffer, 0, n)
            done += n
            progress(done.toFloat() / size)
        }
    }
}
