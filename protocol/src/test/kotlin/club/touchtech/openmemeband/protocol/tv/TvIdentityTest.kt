package club.touchtech.openmemeband.protocol.tv

import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import java.time.Instant
import java.util.Date
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x500.style.IETFUtils
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Certificate
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames

class TvIdentityTest {
    private val now = Instant.parse("2026-12-29T01:30:00Z")

    @Test
    fun certificateIsWhatAnotherLibraryAndJavaBothRead() {
        val identity = TvIdentity.create("Health-Traxk", now)
        val java = identity.certificate
        java.verify(java.publicKey)
        java.checkValidity(Date.from(now))
        assertEquals(3, java.version)
        assertEquals("CN=Health-Traxk", java.subjectX500Principal.name)
        assertEquals(java.issuerX500Principal, java.subjectX500Principal)
        assertEquals("SHA256withRSA", java.sigAlgName)
        assertEquals(0, java.basicConstraints)
        assertEquals(2048, (java.publicKey as RSAPublicKey).modulus.bitLength())
        assertEquals(BigInteger.valueOf(65537), (java.publicKey as RSAPublicKey).publicExponent)

        // BouncyCastle writes it again from what it understood: the same bytes mean nothing was written loosely.
        val other = Certificate.getInstance(java.encoded)
        assertContentEquals(java.encoded, other.getEncoded("DER"))
        assertEquals("Health-Traxk", IETFUtils.valueToString(other.subject.getRDNs(BCStyle.CN).single().first.value))
        assertEquals(now.minusSeconds(86_400), other.startDate.date.toInstant())
        assertEquals(now.plusSeconds(3650L * 86_400), other.endDate.date.toInstant())
        val extensions = other.tbsCertificate.extensions
        val basic = BasicConstraints.getInstance(extensions.getExtensionParsedValue(Extension.basicConstraints))
        assertEquals(true to BigInteger.ZERO, basic.isCA to basic.pathLenConstraint)
        val names = GeneralNames.getInstance(extensions.getExtensionParsedValue(Extension.subjectAlternativeName)).names
        assertEquals(GeneralName(GeneralName.dNSName, "Health-Traxk"), names.single())
    }

    @Test
    fun yearsFrom2050OnAreWrittenWhole() {
        val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }.generateKeyPair()
        for (until in listOf("2049-12-31T23:59:59Z", "2050-01-01T00:00:00Z", "2061-07-08T09:10:11Z")) {
            val der = SelfSignedCertificate.write(keys, "x", BigInteger.TEN, now, Instant.parse(until))
            val read = Certificate.getInstance(der)
            assertContentEquals(der, read.getEncoded("DER"))
            assertEquals(Instant.parse(until), read.endDate.date.toInstant(), until)
        }
    }

    @Test
    fun whatIsKeptComesBackAndDamageIsNoticed() {
        val identity = TvIdentity.create("Health-Traxk", now)
        val kept = identity.encoded()
        val back = assertNotNull(TvIdentity.decode(kept))
        assertEquals(identity.certificate, back.certificate)
        assertEquals(identity.key, back.key)

        assertNull(TvIdentity.decode(ByteArray(0)))
        assertNull(TvIdentity.decode(kept.copyOf(kept.size - 1)))
        assertNull(TvIdentity.decode(kept.copyOfRange(0, 900)))
        // One's key with another's certificate.
        val other = TvIdentity.create("Health-Traxk", now).encoded()
        val half = identity.key.encoded.size + 4
        assertNull(TvIdentity.decode(kept.copyOf(half) + other.copyOfRange(half, other.size)))
    }
}
