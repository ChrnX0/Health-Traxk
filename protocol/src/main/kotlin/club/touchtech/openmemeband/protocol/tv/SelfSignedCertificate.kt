package club.touchtech.openmemeband.protocol.tv

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPair
import java.security.Signature
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Writes the certificate a remote shows to a TV: X.509 v3, signed by its own RSA key with SHA-256.
 * Android can only make one inside its Keystore, where a key of this kind can't be moved into TLS on every phone.
 */
internal object SelfSignedCertificate {
    private val COMMON_NAME = oid(0x55, 0x04, 0x03)
    private val ALTERNATIVE_NAME = oid(0x55, 0x1D, 0x11)
    private val BASIC_CONSTRAINTS = oid(0x55, 0x1D, 0x13)
    private val SHA256_WITH_RSA = sequence(oid(0x2A, 0x86, 0x48, 0x86, 0xF7, 0x0D, 0x01, 0x01, 0x0B), tagged(0x05))

    /** [name] is told to the TV, so it must not be anyone's: the app's own name will do. [who] is the same, as the standard writes it. */
    fun write(keys: KeyPair, name: String, serial: BigInteger, from: Instant, until: Instant, who: ByteArray = commonName(name)): ByteArray {
        val extensions = sequence(
            // An authority of its own, and of nobody below it.
            sequence(BASIC_CONSTRAINTS, tagged(0x04, sequence(tagged(0x01, byteArrayOf(-1)), integer(BigInteger.ZERO)))),
            sequence(ALTERNATIVE_NAME, tagged(0x04, sequence(tagged(0x82, name.toByteArray(Charsets.US_ASCII))))),
        )
        val body = sequence(
            tagged(0xA0, integer(BigInteger.TWO)), // Version 3 is written as 2.
            integer(serial),
            SHA256_WITH_RSA,
            who,
            sequence(time(from), time(until)),
            who,
            keys.public.encoded,
            tagged(0xA3, extensions),
        )
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(keys.private)
            update(body)
            sign()
        }
        return sequence(body, SHA256_WITH_RSA, tagged(0x03, byteArrayOf(0) + signature))
    }

    private fun commonName(name: String) = sequence(tagged(0x31, sequence(COMMON_NAME, tagged(0x0C, name.toByteArray()))))

    /** Two digits of the year until 2049, four from then on: the standard asks for both. */
    private fun time(at: Instant): ByteArray {
        val utc = at.atZone(ZoneOffset.UTC)
        val short = utc.year < 2050
        val text = DateTimeFormatter.ofPattern(if (short) "yyMMddHHmmss'Z'" else "yyyyMMddHHmmss'Z'").format(utc)
        return tagged(if (short) 0x17 else 0x18, text.toByteArray(Charsets.US_ASCII))
    }

    private fun integer(value: BigInteger) = tagged(0x02, value.toByteArray())

    private fun oid(vararg bytes: Int) = tagged(0x06, ByteArray(bytes.size) { bytes[it].toByte() })

    private fun sequence(vararg parts: ByteArray) = tagged(0x30, *parts)

    /** One piece of DER: what it is, how long, and what is inside. */
    private fun tagged(tag: Int, vararg parts: ByteArray): ByteArray {
        val length = parts.sumOf { it.size }
        val out = ByteArrayOutputStream()
        out.write(tag)
        if (length < 0x80) {
            out.write(length)
        } else {
            val bytes = BigInteger.valueOf(length.toLong()).toByteArray().dropWhile { it == 0.toByte() }
            out.write(0x80 or bytes.size)
            bytes.forEach { out.write(it.toInt()) }
        }
        parts.forEach(out::write)
        return out.toByteArray()
    }
}
