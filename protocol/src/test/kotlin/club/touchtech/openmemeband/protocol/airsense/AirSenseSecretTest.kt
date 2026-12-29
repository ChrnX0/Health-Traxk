package club.touchtech.openmemeband.protocol.airsense

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.bouncycastle.crypto.agreement.srp.SRP6Server
import org.bouncycastle.crypto.agreement.srp.SRP6StandardGroups
import org.bouncycastle.crypto.digests.SHA256Digest

/** The numbers that are written out come from the tests of hms-cpap (MIT, see NOTICE): what the first implementation of all gives. */
class AirSenseSecretTest {
    private val secret = ByteArray(32) { (it + 1).toByte() }

    @Test
    fun `it is paired with the code of its screen`() {
        val pairing = AirSensePairing(secret)
        assertEquals(HELLO, pairing.hello)
        val proof = assertNotNull(pairing.answer(THEIRS, SALT, "4829"))
        assertEquals(PROOF, proof.mine)
        assertEquals(KEY, proof.key.toHexString(HexFormat.UpperCase))
        assertTrue(proof.isAnsweredBy(THEIR_PROOF))
        assertTrue(proof.isAnsweredBy(THEIR_PROOF.lowercase()))
    }

    @Test
    fun `whoever answers without knowing the code isn't the machine`() {
        val proof = assertNotNull(AirSensePairing(secret).answer(THEIRS, SALT, "4829"))
        for (other in listOf(KEY, PROOF, THEIR_PROOF.dropLast(2), THEIR_PROOF + "00", THEIR_PROOF.dropLast(1), "", "zz")) assertFalse(proof.isAnsweredBy(other), other)
    }

    @Test
    fun `another code gives another proof`() {
        val pairing = AirSensePairing(secret)
        assertNotEquals(PROOF, assertNotNull(pairing.answer(THEIRS, SALT, "4830")).mine)
        // A code is what stands on the screen, with its zeros.
        assertNotEquals(pairing.answer(THEIRS, SALT, "0482")?.mine, pairing.answer(THEIRS, SALT, "482")?.mine)
    }

    /** With a zero in its place anyone could tell the key without knowing the code. */
    @Test
    fun `numbers that would open to anybody are refused`() {
        val group = SRP6StandardGroups.rfc5054_2048.n
        for (theirs in listOf(BigInteger.ZERO, group)) assertNull(AirSensePairing(secret).answer(theirs.whole().toHexString(), SALT, "4829"))
        for (theirs in listOf("", "00", "zz", THEIRS + "00", THEIRS.dropLast(1))) assertNull(AirSensePairing(secret).answer(theirs, SALT, "4829"), theirs)
        for (salt in listOf("", "zz", "123")) assertNull(AirSensePairing(secret).answer(THEIRS, salt, "4829"), salt)
        assertFailsWith<IllegalArgumentException> { AirSensePairing(ByteArray(16) { 1 }) }
        assertFailsWith<IllegalArgumentException> { AirSensePairing(ByteArray(32)) }
    }

    /** Bouncy Castle plays the machine. It hashes the number that both come to in another way, so that is done here. */
    @Test
    fun `it comes to the same key as another implementation, also with numbers that begin with zeros`() {
        val group = SRP6StandardGroups.rfc5054_2048
        val chance = Random(11)
        // 2 and 2 to the 200th: hundreds of zeros before the first digit.
        val small = listOf(1, 200).map { ByteArray(32).also { bytes -> bytes[31] = it.toByte() } }
        for (mine in small + List(3) { chance.nextBytes(32) }) {
            val pairing = AirSensePairing(mine)
            val salt = chance.nextBytes(32)
            val code = "%04d".format(chance.nextInt(10_000))
            val x = BigInteger(1, sha(salt + sha(code.toByteArray())))
            val machine = SRP6Server().apply { init(group, group.g.modPow(x, group.n), SHA256Digest(), SecureRandom()) }
            val theirs = machine.generateServerCredentials()
            val proof = assertNotNull(pairing.answer(theirs.whole().toHexString(), salt.toHexString(), code))
            val shared = machine.calculateSecret(BigInteger(pairing.hello, 16))
            assertContentEquals(sha(shared.whole()), proof.key)
            assertEquals(512, pairing.hello.length)
        }
    }

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun BigInteger.whole(): ByteArray = toString(16).padStart(512, '0').hexToByteArray()

    // --- once it is paired ---

    @Test
    fun `it opens to the key and not to another one`() {
        val key = AirSenseKey("client-0001", KEY.hexToByteArray())
        assertEquals(RESPONSE, key.answer("11".repeat(32)))
        assertNotEquals(RESPONSE, AirSenseKey("client-0001", SESSION.hexToByteArray()).answer("11".repeat(32)))
        assertNull(key.answer("xyz"))
        assertNull(key.answer(""))
        assertFailsWith<IllegalArgumentException> { AirSenseKey("client-0001", ByteArray(31)) }
        assertFailsWith<IllegalArgumentException> { AirSenseKey("", ByteArray(32)) }
        assertFailsWith<IllegalArgumentException> { AirSenseKey("c".repeat(33), ByteArray(32)) }
    }

    @Test
    fun `nothing of them is printed`() {
        val key = AirSenseKey("client-0001", KEY.hexToByteArray())
        for (thing in listOf(key, AirSensePairing(secret), AirSensePairing(secret).answer(THEIRS, SALT, "4829"), key.seal("22".repeat(32)))) {
            assertTrue(Regex("""[\w.$]+@[0-9a-f]{1,8}""").matches(thing.toString()), "It prints something of its own: ${thing?.javaClass?.simpleName}")
        }
    }

    private val asked = """{"id":2,"jsonrpc":"1.0","method":"Get","params":["SerialNumber"]}"""

    @Test
    fun `what is said is sealed as the machine opens it`() {
        val seal = assertNotNull(AirSenseKey("client-0001", KEY.hexToByteArray()).seal("22".repeat(32)))
        val sealed = seal.close(asked, ByteArray(16) { it.toByte() })
        assertEquals(SEALED, sealed.toHexString(HexFormat.UpperCase))
        assertEquals(asked, seal.open(sealed))
    }

    @Test
    fun `texts of any length are sealed and opened again`() {
        val seal = assertNotNull(AirSenseKey("c", Random(3).nextBytes(32)).seal("ab"))
        for (size in listOf(0, 1, 13, 14, 15, 16, 30, 31, 5_000)) {
            val text = "ã".repeat(size / 2) + "x".repeat(size % 2)
            val sealed = seal.close(text, Random(size).nextBytes(16))
            assertEquals(0, sealed.size % 16)
            assertEquals(text, seal.open(sealed))
        }
        assertFailsWith<IllegalArgumentException> { seal.close("x".repeat(0x10000), ByteArray(16)) }
    }

    @Test
    fun `what can't be opened is nothing`() {
        val seal = assertNotNull(AirSenseKey("client-0001", KEY.hexToByteArray()).seal("22".repeat(32)))
        val sealed = SEALED.hexToByteArray()
        for (size in listOf(0, 16, 17, 31, sealed.size - 1)) assertNull(seal.open(sealed.copyOf(size)), "$size")
        // Another key opens it to noise, whose length runs past the end: that isn't a shorter text.
        assertNull(assertNotNull(AirSenseKey("client-0001", SESSION.hexToByteArray()).seal("33")).open(sealed))
    }

    @Test
    fun `a session needs the number that the machine drew for it`() {
        val key = AirSenseKey("client-0001", KEY.hexToByteArray())
        for (drawn in listOf("", "xyz", "22".repeat(65))) assertNull(key.seal(drawn), drawn)
        assertNotNull(key.seal("22".repeat(64)))
    }

    private companion object {
        const val HELLO =
            "630ACDFF5D334462D92A29E0B7FA6E20020F3333292F6D3A640F1C7A76AD9D317531C57979952E5736C88DB118D060DC0539A812B9B0AF3B4002380A9F28AE4A" +
                "7C45A896542DE05FBCF76A4E7E0739B9A55D5D6C7ABA4F1E1B58729A79BC084D5FF513EAEC33CE978F5BAD87E579B5A95FC773198E22697B2EADAB9EB94F84CD" +
                "CF1FE94FF09F88D4CA46E968BBA443FF71167571F19FEB052869BD28D7DABF963B7FE399A1F70E7E08D00E1A3778ED1DDDC3325DD09E05D31E774D1FD295C4AB" +
                "FBC613446232004D67CB03D6A034D2CE6CA0A544A0FF5B434B4B4267FA6C6D72ACBBDA2EFC1EF1D1FE36D35382B089ABE556862AEC35B29D3D0CDF359A9CFED3"
        const val THEIRS =
            "4A543A4E438654FD009A367BE0D7399605883DCF77D66CA9089F5EE6AA02F4DD8DE04F4AD22717770E94FA03BFDDC76ECA756EAB79832DCCF55DFF0478897243" +
                "DED17928EB18850BBC1A414B081D690E089D20564F524313BBF7A9BB43A8D5FA20ED1C8353662D35281F69C6DEE2858CDD2CCAC249611A541362CB76C46166A4" +
                "5CBDF2D5BD02820D53915E789FBC50067ABCD4BCFE9B7B18DE6260BB1884E65F35A246E24BB0CB336F0DA1D4CA936A54F8A02E2B882DEBC2F28B98B10FD1B7F2" +
                "6C162C3E2AE1076EAE115D2F563612B7DC8FC322D065E2028893DC3F4690E254DF4B721CAB1B878F51FE5BB8004EC655669C54CB2033BBCD2E02A85ED860D2D0"
        const val SALT = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff"
        const val PROOF = "4D83AB47D53E0B11E7E686CB8E35479E98B2830350CFDDC3A9A963D3318E1EB7"
        const val THEIR_PROOF = "1EE6ADAE4718D5C203EBE7BE5CAD69FF1E2DAEC0E0D03A6B42EF606FF177F336"
        const val KEY = "B93068BFDF2B1D98577F696CC022FA049273FD4AC8F42DCC5A3D13E28FF14BC2"
        const val SESSION = "67E90B8C4336B3348D882C3D1F1AD07F83A38DBC4597090C89FFDF79F9F503AA"
        const val RESPONSE = "0BAD7C7B0B814A7EF25E2281E1EEC56058B84D251B6345ECD863A61D2BB322FF"
        const val SEALED =
            "000102030405060708090A0B0C0D0E0F5BED79EA22FA94E1493CF4FCF5C166B9C211685736EB3ED1ECC0CF13D2CC38A2143913D5E44ABCF9B66E22DBBE00BE3F" +
                "DF379C23BCC075129419E067B044110A43213B33617C0CB05EC416BA60813524"
    }
}
