package club.touchtech.openmemeband.protocol.airsense

import java.math.BigInteger
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/*
 * How an AirSense 11 comes to know this phone, and how the two keep what they say to themselves. The machine shows a code on its screen, the
 * person types it here, and both come to the same key out of it without the code ever going through the air: that is SRP-6a, of RFC 5054. The
 * steps come from hms-cpap and hass-resmed-airsense (both MIT, see NOTICE).
 */

/**
 * One try at pairing. It is good for one code only: the machine draws new numbers for the next one. [secret] is 32 random bytes that nobody
 * else may ever see.
 */
public class AirSensePairing(secret: ByteArray) {
    private val mine = BigInteger(1, secret)

    init {
        require(secret.size == 32 && mine.signum() > 0) { "The secret has to be 32 random bytes" }
    }

    private val shown = BASE.modPow(mine, GROUP)

    /** What the machine is told first. It shows its code after that. */
    public val hello: String = shown.whole().toHexString(HexFormat.UpperCase)

    /**
     * Shows the machine that the [code] is known, without telling it. [theirs] and [salt] are what it said to the [hello]. Null when they can't
     * be used: with some numbers anyone could come to the key.
     */
    public fun answer(theirs: String, salt: String, code: String): Proof? {
        val given = bytesOf(theirs)?.takeIf { it.size in 1..SIZE }?.let { BigInteger(1, it) } ?: return null
        val grain = bytesOf(salt)?.takeIf { it.isNotEmpty() } ?: return null
        if (given.mod(GROUP).signum() == 0) return null
        val mix = BigInteger(1, sha(shown.whole(), given.whole()))
        if (mix.signum() == 0) return null
        val x = BigInteger(1, sha(grain, sha(code.toByteArray())))
        val shared = given.subtract(MULTIPLIER.multiply(BASE.modPow(x, GROUP))).mod(GROUP).modPow(mine.add(mix.multiply(x)), GROUP)
        val key = sha(shared.whole())
        val proof = sha(GROUP_AND_BASE, grain, shown.whole(), given.whole(), key)
        return Proof(proof.toHexString(HexFormat.UpperCase), sha(shown.whole(), proof, key), key)
    }

    /** [mine] is for the machine. The [key] is the same on both sides only if the code was the right one. */
    public class Proof internal constructor(public val mine: String, private val theirs: ByteArray, public val key: ByteArray) {
        /** Whether the [confirmation] comes from who knows the code too, which is the machine and nobody else. */
        public fun isAnsweredBy(confirmation: String): Boolean = bytesOf(confirmation)?.let { MessageDigest.isEqual(it, theirs) } == true
    }

    private companion object {
        /** The group of 2048 bits of RFC 5054. */
        val GROUP = BigInteger(
            "AC6BDB41324A9A9BF166DE5E1389582FAF72B6651987EE07FC3192943DB56050A37329CBB4A099ED8193E0757767A13DD52312AB4B03310DCD7F48A9DA04FD50" +
                "E8083969EDB767B0CF6095179A163AB3661A05FBD5FAAAE82918A9962F0B93B855F97993EC975EEAA80D740ADBF4FF747359D041D5C33EA71D281E446B14773B" +
                "CA97B43A23FB801676BD207A436C6481F1D2B9078717461A5B9D32E688F87748544523B524B0D57D5EA77A2775D2ECFA032CFBDBF52FB3786160279004E57AE6" +
                "AF874E7303CE53299CCC041C7BC308D82A5698F3A8D0C38271AE35F8E9DBFBB694B5C803D89F7AE435DE236D525F54759B65E372FCD68EF20FA7111F9E4AFF73",
            16,
        )
        val BASE: BigInteger = BigInteger.valueOf(2)
        const val SIZE = 256
        val MULTIPLIER = BigInteger(1, sha(GROUP.whole(), BASE.whole()))
        val GROUP_AND_BASE = sha(GROUP.whole()).let { group -> sha(BASE.whole()).let { base -> ByteArray(group.size) { (group[it].toInt() xor base[it].toInt()).toByte() } } }

        /** With the zeros before it: both sides hash the numbers at their whole length. */
        fun BigInteger.whole(): ByteArray {
            val bytes = toByteArray()
            // It gives one more byte when the first bit is a one, so that the number isn't taken for a negative one.
            val from = maxOf(0, bytes.size - SIZE)
            return ByteArray(SIZE).also { bytes.copyInto(it, SIZE - (bytes.size - from), from) }
        }
    }
}

/** What opens a machine to this phone after they were paired. Not a data class: nothing may print it. */
public class AirSenseKey(public val client: String, public val key: ByteArray) {
    init {
        require(client.length in 1..MOST_CLIENT) { "The machine gives a name of 1 to $MOST_CLIENT letters" }
        require(key.size == 32) { "A key has 32 bytes, not ${key.size}" }
    }

    /** Shows the machine that this phone has the key, by what it does to the [challenge] that the machine drew. Null when there is none. */
    public fun answer(challenge: String): String? = bytesOf(challenge)?.takeIf { it.isNotEmpty() }?.let { drawn ->
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(drawn).toHexString(HexFormat.UpperCase)
    }

    /** What the two seal their messages with during one visit. [drawn] is the number that the machine drew for it. Null when there is none. */
    public fun seal(drawn: String): AirSenseSeal? = bytesOf(drawn)?.takeIf { it.size in 1..MOST_DRAWN }?.let { AirSenseSeal(sha(key, it)) }

    public companion object {
        public const val MOST_CLIENT: Int = 32
        private const val MOST_DRAWN = 64
    }
}

/** Seals what this phone says during one visit, and opens what the machine says. */
public class AirSenseSeal internal constructor(key: ByteArray) {
    private val key = SecretKeySpec(key, "AES")

    /** [chance] is 16 random bytes, new ones for each message. */
    public fun close(text: String, chance: ByteArray): ByteArray {
        val said = text.toByteArray()
        require(said.size <= 0xFFFF) { "Too long to be sealed: ${said.size} bytes" }
        val whole = ByteArray((2 + said.size + BLOCK - 1) / BLOCK * BLOCK)
        whole[0] = said.size.toByte()
        whole[1] = (said.size shr 8).toByte()
        said.copyInto(whole, 2)
        return chance + cipher(Cipher.ENCRYPT_MODE, chance).doFinal(whole)
    }

    /** Null for what wasn't sealed with the same key, or came cut. */
    public fun open(body: ByteArray): String? {
        if (body.size < 2 * BLOCK || body.size % BLOCK != 0) return null
        val whole = cipher(Cipher.DECRYPT_MODE, body.copyOf(BLOCK)).doFinal(body, BLOCK, body.size - BLOCK)
        val size = whole[0].toInt() and 0xFF or (whole[1].toInt() and 0xFF shl 8)
        return if (2 + size > whole.size) null else whole.decodeToString(2, 2 + size)
    }

    private fun cipher(mode: Int, chance: ByteArray) = Cipher.getInstance("AES/CBC/NoPadding").apply { init(mode, key, IvParameterSpec(chance)) }

    private companion object {
        const val BLOCK = 16
    }
}

internal fun sha(vararg parts: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").apply { parts.forEach(::update) }.digest()

private fun bytesOf(hex: String): ByteArray? = runCatching { hex.hexToByteArray() }.getOrNull()
