package club.touchtech.openmemeband.protocol.backup

import java.security.MessageDigest

/**
 * What one phone shows and the other types to move the data over: where to connect and an 80-bit secret, as
 * 24 letters and digits without look-alikes. The secret never travels: [token] asks for the file and
 * [password] opens it, and neither gives away the other.
 */
public class TransferCode(address: ByteArray, public val port: Int, secret: ByteArray) {
    private val ip = address.copyOf()
    private val secret = secret.copyOf()

    init {
        require(ip.size == 4) { "IPv4 only" }
        require(port in PORTS) { "port" }
        require(this.secret.size == SECRET) { "secret" }
    }

    public val address: ByteArray get() = ip.copyOf()

    public val token: ByteArray get() = derive("token").copyOf(TOKEN)

    public val password: CharArray get() = derive("password").joinToString("") { "%02x".format(it.toInt() and 0xff) }.toCharArray()

    private fun derive(use: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest("health-traxk transfer $use ".toByteArray() + secret)

    /** Written in groups of four, for reading aloud or typing. */
    public fun written(): String {
        val bytes = ByteArray(BYTES)
        ip.copyInto(bytes)
        secret.copyInto(bytes, 4)
        bytes[BYTES - 1] = ((port - PORTS.first) shl 4).toByte()
        bytes[BYTES - 1] = (bytes[BYTES - 1].toInt() or check(bytes)).toByte()
        val text = StringBuilder()
        var held = 0
        var bits = 0
        for (b in bytes) {
            held = (held shl 8) or (b.toInt() and 0xff)
            bits += 8
            while (bits >= 5) {
                bits -= 5
                text.append(ALPHABET[(held shr bits) and 31])
            }
            held = held and ((1 shl bits) - 1)
        }
        return text.chunked(4).joinToString("-")
    }

    public companion object {
        /** The sender listens on the first of these that is free. */
        public val PORTS: IntRange = 47600..47615
        public const val SECRET: Int = 10
        public const val TOKEN: Int = 16
        public const val LETTERS: Int = 24
        private const val BYTES = 15
        private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

        /** Null when it isn't a whole code; case, spaces, dashes and the usual look-alikes don't matter. */
        public fun read(text: String): TransferCode? {
            val letters = text.uppercase().filterNot { it == '-' || it.isWhitespace() }
                .map { when (it) { 'O' -> '0'; 'I', 'L' -> '1'; else -> it } }
            if (letters.size != LETTERS) return null
            val bytes = ByteArray(BYTES)
            var held = 0
            var bits = 0
            var at = 0
            for (letter in letters) {
                val value = ALPHABET.indexOf(letter)
                if (value < 0) return null
                held = (held shl 5) or value
                bits += 5
                if (bits >= 8) {
                    bits -= 8
                    bytes[at++] = (held shr bits).toByte()
                    held = held and ((1 shl bits) - 1)
                }
            }
            val last = bytes[BYTES - 1].toInt() and 0xff
            bytes[BYTES - 1] = (last and 0xf0).toByte()
            if (last and 0x0f != check(bytes)) return null
            return TransferCode(bytes.copyOf(4), PORTS.first + (last shr 4), bytes.copyOfRange(4, 4 + SECRET))
        }

        /** Catches most typing mistakes before anything is sent. [bytes] with its low four bits clear. */
        private fun check(bytes: ByteArray): Int = MessageDigest.getInstance("SHA-256").digest(bytes)[0].toInt() and 0x0f
    }
}
