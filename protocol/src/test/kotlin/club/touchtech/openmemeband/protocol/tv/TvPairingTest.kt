package club.touchtech.openmemeband.protocol.tv

import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.RSAPublicKeySpec
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.bouncycastle.asn1.x500.X500NameBuilder
import org.bouncycastle.asn1.x500.style.BCStyle

class TvPairingTest {
    private val tv = SimulatedTv(name = "Sala")
    private val phone = TvIdentity.create("Health-Traxk")

    @AfterTest
    fun unplug() = tv.close()

    @Test
    fun theCodeOnTheTvPairsThePhone() {
        val pairing = TvPairing.start(tv.dial, phone, "Health-Traxk")
        val code = assertNotNull(tv.code)
        assertEquals(TvPairing.CODE_LETTERS, code.length)
        assertEquals(listOf("Health-Traxk"), tv.callers.toList())
        // Typed small and in two halves, as people do.
        val paired = pairing.finish(code.lowercase().chunked(3).joinToString(" "))
        assertEquals("Sala", paired.name)
        assertEquals(tv.mac, paired.mac)
        assertFalse(pairing.open)
        TvSession.open(tv.dial, phone, listOf(paired.key)).use { assertTrue(it.state.on) }
    }

    @Test
    fun aTypingErrorLeavesTheCodeOnTheTv() {
        val pairing = TvPairing.start(tv.dial, phone, "Health-Traxk")
        val code = assertNotNull(tv.code)
        val first = if (code[0] == '0') '1' else '0'
        for (typed in listOf("", "12345", first + code.drop(1), code + "0")) {
            assertEquals(TvFault.WRONG_CODE, assertFailsWith<TvException> { pairing.finish(typed) }.fault, typed)
            assertTrue(pairing.open)
        }
        assertEquals(code, tv.code)
        pairing.finish(code)
    }

    /** One wrong code in 256 fits this phone's own sum, and only the TV can refuse it. */
    @Test
    fun aCodeThatOnlyTheTvCanRefuseAsksForAnother() {
        val pairing = TvPairing.start(tv.dial, phone, "Health-Traxk")
        val code = assertNotNull(tv.code)
        val shown = certificateOf(tv)
        val fits = (0..0xFFFF).asSequence().map { byteArrayOf((it shr 8).toByte(), it.toByte()) }
            .map { letters -> (byteArrayOf(TvPairing.secret(TvPairing.keyIn(phone.certificate), TvPairing.keyIn(shown), letters)[0]) + letters).joinToString("") { "%02X".format(it) } }
            .first { it != code }
        assertEquals(TvFault.WRONG_CODE, assertFailsWith<TvException> { pairing.finish(fits) }.fault)
        assertFalse(pairing.open)
        assertNull(tv.code)
        assertEquals(TvFault.UNKNOWN_PHONE, assertFailsWith<TvException> { TvSession.open(tv.dial, phone, listOf(TvLink.keyOf(shown))) }.fault)
    }

    @Test
    fun whatTheTvDoesMeanwhileIsNoticed() {
        val gone = TvPairing.start(tv.dial, phone, "Health-Traxk")
        val code = assertNotNull(tv.code)
        tv.hangUp()
        assertEquals(TvFault.CODE_GONE, assertFailsWith<TvException> { gone.finish(code) }.fault)
        tv.unplug()
        assertEquals(TvFault.AWAY, assertFailsWith<TvException> { TvPairing.start(tv.dial, phone, "Health-Traxk") }.fault)
    }

    @Test
    fun bothWaysOfNamingATvAreRead() {
        fun named(build: X500NameBuilder.() -> Unit): Pair<String?, String?> {
            val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }.generateKeyPair()
            val who = X500NameBuilder().apply(build).build().encoded
            val now = Instant.parse("2026-12-29T01:30:00Z")
            val der = SelfSignedCertificate.write(keys, "tv", BigInteger.ONE, now, now.plusSeconds(60), who)
            return TvPairing.whoIs(CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate)
        }
        assertEquals("SHIELD, Android TV" to "AA:BB:CC:DD:EE:0F", named { addRDN(BCStyle.CN, "atvremote/darcy/darcy/SHIELD, Android TV/aa:bb:cc:dd:ee:0f") })
        // As the living room's Chromecast shows it.
        assertEquals(
            "Chromecast" to "AA:BB:CC:DD:EE:0F",
            named {
                addRDN(BCStyle.DN_QUALIFIER, "sabrina_prod_stable/sabrina/Chromecast")
                addRDN(BCStyle.CN, "atvremote/AA:BB:CC:DD:EE:0F")
            },
        )
        assertEquals(null to null, named { addRDN(BCStyle.O, "Someone else") })
        assertEquals(null to null, named { addRDN(BCStyle.CN, "atvremote") })
        // Longer than a length of one byte can say.
        assertEquals("N".repeat(300) to null, named { addRDN(BCStyle.DN_QUALIFIER, "a/" + "N".repeat(300)) })
    }

    /** The sum as a program that pairs with real TVs works it out (androidtvremote2 0.3.3), for two keys that never change. */
    @Test
    fun theSecretIsTheSumOfBothKeysAndTheLetters() {
        fun key(modulus: String) = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(BigInteger(modulus, 16), BigInteger("65537"))) as RSAPublicKey
        val phone = key(
            "cf9b393a7a1905529a366b8dca2bf0db214b67b804a0ec03e45dc9fef984b29e" +
                "b3788a131520d2004da9f2c33c37b018aceaeffd317264c045800abea1b8e653",
        )
        // Its first bits are zero, which is where the two sides could disagree about its bytes.
        val tv = key(
            "466b34163c9775ce8818cf2588680d1c1c2605e532bf0e738213c3f1649a5d04" +
                "e044645e161e62d4b65c5d19719260e0194c65cd3ad9011e9079508022d4297",
        )
        assertEquals(
            "6bda361d86c4f5ec558a9505a0428a9602d14ae904c64556e3313b8f44ec04ef",
            TvPairing.secret(phone, tv, byteArrayOf(0x5A, 0x0F)).joinToString("") { "%02x".format(it) },
        )
    }

    private fun certificateOf(tv: SimulatedTv): X509Certificate = TvLink.open(tv.dial, TvPairing.PORT, phone, emptyList()).use { it.tv }

    @Test
    fun onlyLettersOfACodeCount() {
        assertEquals("0A1B2C", TvPairing.clean(" 0a1-b2 c\n"))
        assertEquals("ABCDEF", TvPairing.clean("abcdefgh"))
        assertEquals("", TvPairing.clean("—"))
    }

    /** No code has an O, an I or an L in it: what looks like one on the TV is a digit. */
    @Test
    fun aLetterThatLooksLikeADigitIsThatDigit() = assertEquals("01A1B0", TvPairing.clean("OlAIBo"))
}
