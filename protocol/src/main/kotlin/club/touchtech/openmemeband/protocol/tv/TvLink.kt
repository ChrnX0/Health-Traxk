package club.touchtech.openmemeband.protocol.tv

import java.io.IOException
import java.net.Socket
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509ExtendedTrustManager

/** Opens a plain connection to a port of the TV. Whoever gives it knows the address and the network to go out by. */
public fun interface TvDial {
    @Throws(IOException::class)
    public fun connect(port: Int): Socket
}

/**
 * One encrypted connection to a TV, on which the phone shows its certificate. TVs sign their own certificates,
 * so no authority can vouch for one: the code typed while pairing does, and from then on only that key is accepted.
 */
internal class TvLink private constructor(private val plain: Socket, private val socket: SSLSocket, val tv: X509Certificate) : AutoCloseable {
    private val input = socket.inputStream.buffered()
    private val output = socket.outputStream
    private val writing = Any()

    /** The next message, or null when the TV hung up. Only one thread may read. */
    fun read(timeoutMs: Int): ByteArray? {
        socket.soTimeout = timeoutMs
        return TvFrames.read(input)
    }

    fun write(message: ByteArray): Unit = synchronized(writing) { TvFrames.write(output, message) }

    /** Frees a thread that is waiting in [read]. */
    override fun close() {
        // The plain one first: closing the encrypted one can wait for whoever is using it.
        runCatching { plain.close() }
        runCatching { socket.close() }
    }

    companion object {
        /**
         * Connects and agrees on the encryption. [known] has the keys of the TV that was paired ([keyOf]); empty, any
         * TV will do. [TvException] says that nothing answers, or that another TV does; any other failure means that
         * something is there and cut the talk short.
         */
        fun open(dial: TvDial, port: Int, identity: TvIdentity, known: List<ByteArray>): TvLink {
            val plain = try {
                dial.connect(port)
            } catch (e: IOException) {
                throw TvException(TvFault.AWAY, "no answer on $port", e)
            }
            val trust = OnlyThatTv(known)
            try {
                val context = SSLContext.getInstance("TLS").apply { init(arrayOf(ThisPhone(identity)), arrayOf(trust), null) }
                plain.soTimeout = HANDSHAKE_MS
                plain.tcpNoDelay = true // A key is a few bytes: waiting for more to send with it only delays it.
                val host = plain.inetAddress?.hostAddress ?: "tv"
                val socket = context.socketFactory.createSocket(plain, host, port, true) as SSLSocket
                socket.startHandshake()
                return TvLink(plain, socket, trust.shown ?: throw IOException("no certificate"))
            } catch (e: IOException) {
                runCatching { plain.close() }
                throw if (trust.refused) TvException(TvFault.ANOTHER_TV, "another key on $port", e) else e
            }
        }

        /** What is kept of a TV to know it again: the digest of its public key. */
        fun keyOf(certificate: X509Certificate): ByteArray = MessageDigest.getInstance("SHA-256").digest(certificate.publicKey.encoded)

        private const val HANDSHAKE_MS = 6_000
    }

    /** Always shows the one certificate there is. Java's own would hide it from a TV that lists no authority it knows. */
    private class ThisPhone(private val identity: TvIdentity) : X509ExtendedKeyManager() {
        override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?): String = ALIAS
        override fun chooseEngineClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?): String = ALIAS
        override fun getClientAliases(type: String?, issuers: Array<out Principal>?): Array<String> = arrayOf(ALIAS)
        override fun getCertificateChain(alias: String?): Array<X509Certificate> = arrayOf(identity.certificate)
        override fun getPrivateKey(alias: String?): PrivateKey = identity.key
        override fun chooseServerAlias(type: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
        override fun getServerAliases(type: String?, issuers: Array<out Principal>?): Array<String>? = null

        private companion object {
            const val ALIAS = "phone"
        }
    }

    private class OnlyThatTv(private val known: List<ByteArray>) : X509ExtendedTrustManager() {
        var shown: X509Certificate? = null
            private set
        var refused = false
            private set

        private fun check(chain: Array<out X509Certificate>?) {
            val first = chain?.firstOrNull() ?: throw CertificateException("no certificate")
            val key = keyOf(first)
            if (known.isNotEmpty() && known.none { MessageDigest.isEqual(it, key) }) {
                refused = true
                throw CertificateException("not the TV that was paired")
            }
            shown = first
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, type: String?) = check(chain)
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, type: String?, socket: Socket?) = check(chain)
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, type: String?, engine: SSLEngine?) = check(chain)
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, type: String?) = throw CertificateException("not a server")
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, type: String?, socket: Socket?) = throw CertificateException("not a server")
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, type: String?, engine: SSLEngine?) = throw CertificateException("not a server")
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}
