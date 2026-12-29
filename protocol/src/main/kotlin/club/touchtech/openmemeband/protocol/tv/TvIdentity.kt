package club.touchtech.openmemeband.protocol.tv

import club.touchtech.openmemeband.protocol.wire.ProtoException
import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Duration
import java.time.Instant

/** Who this phone is to a TV: a private key and the certificate made for it. A TV keeps the certificate when the two are paired. */
public class TvIdentity private constructor(internal val key: PrivateKey, internal val certificate: X509Certificate) {

    /** What to keep. The private key is in it, so it must be sealed before it touches a file. */
    public fun encoded(): ByteArray = ProtoWriter().bytes(1, key.encoded).bytes(2, certificate.encoded).toByteArray()

    public companion object {
        private const val BITS = 2048
        private val EARLIER = Duration.ofDays(1)
        private val VALID = Duration.ofDays(3650)

        /** Takes up to a second. [name] is what the TV may show; it must not be anyone's name. */
        public fun create(name: String, now: Instant = Instant.now()): TvIdentity {
            val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(BITS) }.generateKeyPair()
            val serial = BigInteger(63, SecureRandom()).add(BigInteger.ONE)
            // From the day before: the TV's clock may be behind the phone's.
            val der = SelfSignedCertificate.write(keys, name, serial, now.minus(EARLIER), now.plus(VALID))
            return TvIdentity(keys.private, certificate(der))
        }

        /** Reads back [encoded]; null when it is damaged or its two halves don't belong together. */
        public fun decode(bytes: ByteArray): TvIdentity? = try {
            val message = ProtoMessage.parse(bytes)
            val key = message.bytes(1)?.let { KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(it)) }
            val certificate = message.bytes(2)?.let(::certificate)
            val same = (key as? RSAPrivateKey)?.modulus == (certificate?.publicKey as? RSAPublicKey)?.modulus
            if (key != null && certificate != null && same) TvIdentity(key, certificate) else null
        } catch (_: ProtoException) {
            null
        } catch (_: GeneralSecurityException) {
            null
        }

        private fun certificate(der: ByteArray): X509Certificate =
            CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate
    }
}
