package club.touchtech.openmemeband.protocol.tv

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/**
 * A TV on this computer, with real encryption and real sockets. It is written from what the protocol is known to be,
 * and not with the app's own reader and writer: an error in those would otherwise agree with itself.
 */
public class SimulatedTv(public val name: String = "TV da sala", public val mac: String = "AA:BB:CC:DD:EE:01") : AutoCloseable {
    /** How it turns away a phone it doesn't know. */
    public enum class Refusal {
        /** With TLS's own word for it, as the standard says. */
        ALERT,

        /** It drops the connection before a word, as the living room's Chromecast was seen to do. */
        RESET,

        /** It lets the encryption finish, and hangs up. */
        HANG_UP,
    }

    /** What is on its screen while a phone pairs. */
    @Volatile
    public var code: String? = null
        private set

    @Volatile
    public var refusal: Refusal = Refusal.ALERT

    /** How long after the last word it asks whether the remote is still there. */
    @Volatile
    public var pingEveryMs: Long = 5_000

    /** False makes it hold the connections and say nothing more, like one that lost power. */
    @Volatile
    public var alive: Boolean = true

    @Volatile
    public var on: Boolean = true
        private set

    @Volatile
    public var volume: Int = 18
        private set

    @Volatile
    public var muted: Boolean = false
        private set

    /** Every key that arrived: its number, and 1 for held, 2 for let go or 3 for a tap. */
    public val keys: MutableList<Pair<Int, Int>> = CopyOnWriteArrayList()

    /** The names that phones gave while pairing. */
    public val callers: MutableList<String> = CopyOnWriteArrayList()

    /** The texts by which a phone described itself when it connected. */
    public val told: MutableList<String> = CopyOnWriteArrayList()

    /** The bits each remote asked for. */
    public val asked: MutableList<Int> = CopyOnWriteArrayList()

    /** How many times a remote was let in. */
    @Volatile
    public var visits: Int = 0
        private set

    /** How many times each ping was answered. */
    @Volatile
    public var pongs: Int = 0
        private set

    private val phones = CopyOnWriteArrayList<BigInteger>()
    private val open = CopyOnWriteArrayList<Socket>()
    private val remotes = CopyOnWriteArrayList<(ByteArray) -> Unit>()
    private var doors: List<ServerSocket> = emptyList()
    private val certificate: X509Certificate
    private val context: SSLContext

    /** The connection that asked for the code on the screen: another one of the same phone leaves it where it is. */
    @Volatile
    private var asker: SSLSocket? = null

    init {
        // The remote's own kind of certificate serves a TV too. This name is one of the two ways TVs write theirs.
        val identity = parts(TvIdentity.create("atvremote/sim/sim/$name/$mac").encoded())
        val key: PrivateKey = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(identity.getValue(1) as ByteArray))
        certificate = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(identity.getValue(2) as ByteArray)) as X509Certificate
        val store = KeyStore.getInstance("PKCS12").apply {
            load(null)
            setKeyEntry("tv", key, charArrayOf(), arrayOf(certificate))
        }
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, charArrayOf()) }.keyManagers
        // Java's own encryption in plain tests, and Android's in those that simulate a phone, where Java's doesn't even start.
        context = SSLContext.getInstance("TLS").apply { init(managers, arrayOf(Whoever()), SecureRandom()) }
        plug()
    }

    /** Reaches this TV by the ports that a real one has. */
    public val dial: TvDial = TvDial { port ->
        val door = doors.getOrNull(if (port == 6467) 0 else 1) ?: throw ConnectException("unplugged")
        Socket().apply { connect(InetSocketAddress(InetAddress.getLoopbackAddress(), door.localPort), 2_000) }
    }

    public fun plug() {
        doors = listOf(door(::pair), door(::remote))
    }

    /** Off the wall: every connection drops and nothing answers. */
    public fun unplug() {
        doors.forEach { runCatching { it.close() } }
        doors = emptyList()
        hangUp()
    }

    /** Drops the connections there are; a new one is taken. */
    public fun hangUp() {
        open.forEach { runCatching { it.close() } }
        open.clear()
    }

    /** Back to how it left the factory: it knows no phone, and shows no code. */
    public fun forgetPhones() {
        phones.clear()
        code = null
        hangUp()
    }

    /** Someone used the TV's own buttons. */
    public fun turn(on: Boolean) {
        this.on = on
        tell(power())
    }

    public fun setVolume(level: Int, muted: Boolean = false) {
        volume = level
        this.muted = muted
        tell(volume())
    }

    override fun close(): Unit = unplug()

    private fun door(serve: (SSLSocket, X509Certificate) -> Unit): ServerSocket {
        val server = ServerSocket(0, 20, InetAddress.getLoopbackAddress())
        thread(isDaemon = true, name = "tv-door") {
            while (!server.isClosed) {
                val plain = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                val remote = doors.getOrNull(1) === server
                if (remote && refusal == Refusal.RESET && phones.isEmpty()) {
                    plain.setSoLinger(true, 0)
                    plain.close()
                    continue
                }
                open += plain
                thread(isDaemon = true, name = "tv-talk") {
                    try {
                        plain.tcpNoDelay = true
                        val socket = context.socketFactory.createSocket(plain, null, plain.port, true) as SSLSocket
                        socket.useClientMode = false
                        socket.needClientAuth = true
                        if (remote && refusal == Refusal.ALERT) strict.set(true)
                        socket.startHandshake()
                        val phone = socket.session.peerCertificates.first() as X509Certificate
                        if (!remote || modulus(phone) in phones) serve(socket, phone)
                    } catch (_: IOException) {
                        // The phone left, or was turned away.
                    } finally {
                        runCatching { plain.close() }
                        open -= plain
                    }
                }
            }
        }
        return server
    }

    /** Set in the thread that serves one connection, where the check of its certificate runs too. */
    private val strict = ThreadLocal.withInitial { false }

    private inner class Whoever : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>, type: String?) {
            if (strict.get() && modulus(chain.first()) !in phones) throw CertificateException("unknown phone")
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>, type: String?) = throw CertificateException()
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    /** The code leaves the screen with the phone that asked for it. */
    private fun pair(socket: SSLSocket, phone: X509Certificate) = try {
        talk(socket, phone)
    } finally {
        if (asker === socket) code = null
    }

    private fun talk(socket: SSLSocket, phone: X509Certificate) {
        val input = socket.inputStream
        val out = socket.outputStream
        fun answer(field: Int, content: ByteArray, status: Int = 200) = send(out, number(1, 2) + number(2, status) + bytes(field, content))
        while (true) {
            val message = parts(receive(input) ?: return)
            if (!alive) continue
            val field = message.keys.first { it >= 10 }
            val content = parts(message.getValue(field) as ByteArray)
            when (field) {
                10 -> {
                    if ((content[1] as ByteArray).decodeToString() != "atvremote") return answer(11, ByteArray(0), 400)
                    callers += (content[2] as ByteArray).decodeToString()
                    answer(11, bytes(1, "Simulated".encodeToByteArray()))
                }
                20 -> answer(20, bytes(1, number(1, 3) + number(2, 6)) + number(3, 1))
                30 -> {
                    val letters = ByteArray(2).also(SecureRandom()::nextBytes)
                    val hash = hash(phone, letters)
                    asker = socket
                    code = (byteArrayOf(hash[0]) + letters).joinToString("") { "%02X".format(it) }
                    answer(31, ByteArray(0))
                }
                40 -> {
                    val now = code ?: return
                    val letters = ByteArray(2) { now.substring(2 + 2 * it, 4 + 2 * it).toInt(16).toByte() }
                    val right = asker === socket && (content[1] as ByteArray).contentEquals(hash(phone, letters))
                    code = null
                    if (!right) return answer(41, ByteArray(0), 402)
                    phones += modulus(phone)
                    return answer(41, bytes(1, hash(phone, letters)))
                }
            }
        }
    }

    private fun remote(socket: SSLSocket, @Suppress("UNUSED_PARAMETER") phone: X509Certificate) {
        val input = socket.inputStream
        val out = socket.outputStream
        val lock = Any()
        val say: (ByteArray) -> Unit = { synchronized(lock) { if (alive) send(out, it) } }
        // 1 ping, 2 key, 4 keyboard, 8 voice, 32 power, 64 volume, 512 links.
        say(bytes(1, number(1, 1 + 2 + 4 + 8 + 32 + 64 + 512) + bytes(2, bytes(1, name.encodeToByteArray()) + bytes(2, "Google".encodeToByteArray()))))
        val hello = parts(parts(receive(input) ?: return).getValue(1) as ByteArray)
        asked += (hello[1] as Long).toInt()
        told += parts(hello.getValue(2) as ByteArray).values.filterIsInstance<ByteArray>().map { it.decodeToString() }
        say(bytes(2, ByteArray(0)))
        if (2 !in parts(receive(input) ?: return)) return
        visits++
        remotes += say
        say(power())
        say(volume())
        val spoken = AtomicLong(System.nanoTime())
        val pings = thread(isDaemon = true, name = "tv-ping") {
            var count = 1
            try {
                while (!socket.isClosed) {
                    val left = pingEveryMs - (System.nanoTime() - spoken.get()) / 1_000_000
                    if (left > 0) {
                        Thread.sleep(left)
                    } else {
                        spoken.set(System.nanoTime())
                        say(bytes(8, number(1, count++) + number(2, 7)))
                    }
                }
            } catch (_: IOException) {
            } catch (_: InterruptedException) {
            }
        }
        try {
            while (true) {
                val message = parts(receive(input) ?: return)
                spoken.set(System.nanoTime())
                if (9 in message) pongs++
                (message[10] as? ByteArray)?.let { key(parts(it)) }
            }
        } finally {
            pings.interrupt()
            remotes -= say
        }
    }

    private fun key(content: Map<Int, Any>) {
        val number = (content.getValue(1) as Long).toInt()
        val press = (content[2] as? Long)?.toInt() ?: 0
        keys += number to press
        if (press == 2) return
        when {
            number == 26 -> turn(!on)
            !on -> Unit // Asleep, it does nothing with the others.
            number == 24 -> setVolume(minOf(TOP, volume + 1))
            number == 25 -> setVolume(maxOf(0, volume - 1))
            number == 164 -> setVolume(volume, !muted)
        }
    }

    private fun power() = bytes(40, if (on) number(1, 1) else ByteArray(0))

    private fun volume() = bytes(50, number(6, TOP) + (if (volume > 0) number(7, volume) else ByteArray(0)) + (if (muted) number(8, 1) else ByteArray(0)))

    private fun tell(message: ByteArray) = remotes.forEach { say -> runCatching { say(message) } }

    private fun hash(phone: X509Certificate, letters: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").run {
        for (key in listOf(phone, certificate).map { it.publicKey as RSAPublicKey }) {
            // As the first who described it does: the number in hexadecimal, two letters to a byte.
            for (n in listOf(key.modulus, key.publicExponent)) update(hexadecimal(n.toString(16).let { if (it.length % 2 == 0) it else "0$it" }))
        }
        digest(letters)
    }

    private fun hexadecimal(text: String) = ByteArray(text.length / 2) { text.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    private fun modulus(certificate: X509Certificate) = (certificate.publicKey as RSAPublicKey).modulus

    public companion object {
        /** The highest volume of this TV. */
        public const val TOP: Int = 25

        private fun send(out: OutputStream, message: ByteArray) {
            out.write(varint(message.size.toLong()) + message)
            out.flush()
        }

        private fun receive(input: InputStream): ByteArray? {
            var length = 0
            var shift = 0
            while (true) {
                val b = input.read()
                if (b < 0) return null
                length = length or ((b and 0x7F) shl shift)
                shift += 7
                if (b < 0x80) break
            }
            val message = input.readNBytes(length)
            return if (message.size == length) message else null
        }

        private fun varint(value: Long): ByteArray = ByteArrayOutputStream().apply {
            var left = value
            while (left >= 0x80) {
                write((left % 0x80 + 0x80).toInt())
                left /= 0x80
            }
            write(left.toInt())
        }.toByteArray()

        private fun number(field: Int, value: Int): ByteArray = varint(field * 8L) + varint(value.toLong())

        private fun bytes(field: Int, value: ByteArray): ByteArray = varint(field * 8L + 2) + varint(value.size.toLong()) + value

        /** Each field's last value: a number, or bytes. */
        private fun parts(message: ByteArray): Map<Int, Any> {
            val input = ByteArrayInputStream(message)
            fun next(): Long {
                var value = 0L
                var shift = 0
                while (true) {
                    val b = input.read()
                    check(b >= 0) { "cut" }
                    value += (b % 0x80).toLong() shl shift
                    shift += 7
                    if (b < 0x80) return value
                }
            }
            val out = LinkedHashMap<Int, Any>()
            while (input.available() > 0) {
                val tag = next().toInt()
                out[tag / 8] = when (tag % 8) {
                    0 -> next()
                    2 -> input.readNBytes(next().toInt())
                    else -> error("wire ${tag % 8}")
                }
            }
            return out
        }
    }
}
