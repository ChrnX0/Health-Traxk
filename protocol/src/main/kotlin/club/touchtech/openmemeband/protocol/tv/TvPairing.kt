package club.touchtech.openmemeband.protocol.tv

import club.touchtech.openmemeband.protocol.wire.ProtoException
import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import java.io.IOException
import java.math.BigInteger
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey

/** A TV that this phone may command from now on. */
public class PairedTv(
    /** What the TV calls itself; may be empty. Seldom the name its owner gave it, which only the network tells. */
    public val name: String,
    /** Its Bluetooth address, the same it announces on the network, or null when it doesn't say. */
    public val mac: String?,
    /** What proves that it is this TV and no other, where it pairs. Where it takes keys it may show another: see [TvSession.key]. */
    public val key: ByteArray,
)

/**
 * Pairing with a TV: [start] puts a code of six letters on its screen, and [finish] proves to each side that the
 * other has the certificate it showed. Someone in the middle would show another certificate, and the code would not fit.
 */
public class TvPairing private constructor(private val link: TvLink, private val identity: TvIdentity, private val called: String) : AutoCloseable {

    /**
     * Takes the code as typed. A [TvFault.WRONG_CODE] while [open] is still true leaves the code on the TV, so the
     * person can try again; anything else asks for a new [start].
     */
    public fun finish(code: String): PairedTv {
        val letters = clean(code)
        if (letters.length != CODE_LETTERS) throw TvException(TvFault.WRONG_CODE, "${letters.length} letters")
        val typed = ByteArray(CODE_LETTERS / 2) { letters.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
        val secret = secret(keyIn(identity.certificate), keyIn(link.tv), typed.copyOfRange(1, typed.size))
        // The first two letters are there to notice a typing error without asking the TV, which gives only one chance.
        if (secret[0] != typed[0]) throw TvException(TvFault.WRONG_CODE, "does not fit")
        val answer = try {
            link.write(TvPairingMessages.secret(secret))
            link.read(ANSWER_MS)?.let(ProtoMessage::parse)
        } catch (e: SocketTimeoutException) {
            throw ended(TvFault.NOT_UNDERSTOOD, "no answer to the code", e)
        } catch (e: IOException) {
            throw ended(TvFault.CODE_GONE, "hung up", e)
        } catch (e: ProtoException) {
            throw ended(TvFault.NOT_UNDERSTOOD, "odd answer to the code", e)
        } ?: throw ended(TvFault.CODE_GONE, "hung up")
        val status = TvPairingMessages.status(answer)
        if (status == TvPairingMessages.BAD_SECRET) throw ended(TvFault.WRONG_CODE, "refused")
        if (status != TvPairingMessages.OK || !answer.has(TvPairingMessages.SECRET_ACK)) throw ended(TvFault.CODE_GONE, "status $status")
        close()
        val (name, mac) = whoIs(link.tv)
        return PairedTv(name ?: called, mac, TvLink.keyOf(link.tv))
    }

    /** False once the TV has taken its code away, as far as this side knows. */
    @Volatile
    public var open: Boolean = true
        private set

    override fun close() {
        open = false
        link.close()
    }

    private fun ended(fault: TvFault, why: String, cause: Throwable? = null): TvException {
        close()
        return TvException(fault, why, cause)
    }

    public companion object {
        public const val PORT: Int = 6467
        public const val CODE_LETTERS: Int = 6
        private const val ANSWER_MS = 10_000

        /** Asks the TV to show its code, and returns once it does. [name] is what the TV shows as asking. Blocks for seconds. */
        public fun start(dial: TvDial, identity: TvIdentity, name: String): TvPairing {
            val link = try {
                TvLink.open(dial, PORT, identity, emptyList())
            } catch (e: TvException) {
                throw e
            } catch (e: IOException) {
                throw TvException(TvFault.NOT_UNDERSTOOD, "no encryption", e)
            }
            try {
                val called = ask(link, TvPairingMessages.request(name), TvPairingMessages.REQUEST_ACK).message(TvPairingMessages.REQUEST_ACK)?.string(1)
                ask(link, TvPairingMessages.options(), TvPairingMessages.OPTIONS)
                ask(link, TvPairingMessages.configuration(), TvPairingMessages.CONFIGURATION_ACK)
                return TvPairing(link, identity, called.orEmpty())
            } catch (e: IOException) {
                link.close()
                throw if (e is TvException) e else TvException(TvFault.NOT_UNDERSTOOD, "cut off while pairing", e)
            } catch (e: ProtoException) {
                link.close()
                throw TvException(TvFault.NOT_UNDERSTOOD, "odd answer while pairing", e)
            }
        }

        /** The code as it is meant, however it was typed. It has only digits and A to F, so an O in it is a zero, and an I or an L a one. */
        public fun clean(typed: String): String = typed.uppercase().replace('O', '0').replace('I', '1').replace('L', '1').filter { it in '0'..'9' || it in 'A'..'F' }

        private fun ask(link: TvLink, message: ByteArray, wanted: Int): ProtoMessage {
            link.write(message)
            val answer = ProtoMessage.parse(link.read(ANSWER_MS) ?: throw IOException("hung up"))
            val status = TvPairingMessages.status(answer)
            if (status != TvPairingMessages.OK || !answer.has(wanted)) throw TvException(TvFault.NOT_UNDERSTOOD, "status $status, fields ${answer.fieldNumbers}")
            return answer
        }

        /** What both sides work out on their own: the two keys and the letters that travelled by eye. */
        internal fun secret(phone: RSAPublicKey, tv: RSAPublicKey, letters: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").run {
            for (key in listOf(phone, tv)) {
                update(plain(key.modulus))
                update(plain(key.publicExponent))
            }
            digest(letters)
        }

        internal fun keyIn(certificate: X509Certificate): RSAPublicKey =
            certificate.publicKey as? RSAPublicKey ?: throw TvException(TvFault.NOT_UNDERSTOOD, "not an RSA key")

        /** Without the zero that Java puts in front of a number whose first bit is set. */
        private fun plain(number: BigInteger): ByteArray = number.toByteArray().dropWhile { it == 0.toByte() }.toByteArray()

        /**
         * Name and Bluetooth address, out of the TV's certificate. Two forms are known: all of it in the common name
         * (`atvremote/darcy/darcy/SHIELD/<address>`), or the name in a field of its own and the address in the common name.
         */
        internal fun whoIs(certificate: X509Certificate): Pair<String?, String?> {
            val fields = SubjectFields.read(certificate.subjectX500Principal.encoded)
            val common = fields[SubjectFields.COMMON_NAME].orEmpty().split('/')
            val mac = common.last().takeIf { MAC.matches(it) }?.uppercase()
            val apart = fields[SubjectFields.QUALIFIER]?.split('/')?.last()
            val inside = if (mac != null && common.size > 2) common[common.size - 2] else null
            return (apart ?: inside)?.trim()?.takeIf { it.isNotEmpty() } to mac
        }

        private val MAC = Regex("[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}")
    }
}
