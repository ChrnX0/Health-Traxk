package club.touchtech.openmemeband.airsense

import java.math.BigInteger
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.CRC32
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** What can go wrong with one thing asked of the pretend machine. */
internal enum class Mishap {
    /** It doesn't answer. */
    SILENCE,

    /** It says no. */
    REFUSAL,

    /** A bit of its answer changed on the way. */
    SPOILED,

    /** It goes away before it answers. */
    GONE,

    /** Of a log: the second of its pieces isn't heard. */
    LOST_PIECE,

    /** Of a log: it stops after the first of its pieces. */
    STALLED,

    /** Of a log: it goes away after the first of its pieces. */
    GONE_HALFWAY,
}

/**
 * An AirSense 11 for a test. It behaves as hms-cpap and hass-resmed-airsense (both MIT, see NOTICE) say that the real one does: it knows one phone
 * at a time, shows a code to whoever wants to take that place, seals all that it says from then on, and hands its logs over round by round, each in
 * pieces. It was written from what those projects tell, with Java's own cryptography and nothing of the app's: a mistake that both sides shared
 * would pass. Nobody here has seen a real one.
 */
internal class PretendAirSense(private val scope: CoroutineScope, val serial: String = "23221535441", val mac: String = "C0:DE:52:35:41:11") {
    /** What it calls itself to whoever is near: the last numbers of the one written under it. */
    @Volatile var airName: String? = "ResMed ${serial.takeLast(6)}"

    /** The phone that it knows: how it calls it, and the key of the two. */
    @Volatile var knows: Pair<String, ByteArray>? = null

    /** What it draws for the next pairings. */
    val codes = ArrayDeque(listOf("4071", "0382", "9915", "2264"))

    /** The code on its screen. Null when there is none. */
    @Volatile var shows: String? = null

    /** It is treating somebody now. */
    @Volatile var treating = false

    /** What its clock shows. */
    @Volatile var clock: () -> Instant = { Instant.parse("2026-12-29T09:30:00Z") }

    @Volatile var product = "AirSense 11 AutoSet"
    @Volatile var software = "SW04600.17.8.6.0.26a4ea1c2"

    /** What it keeps, by the names of its logs: when each page begins, Unix milliseconds, and the page. */
    val logs = mutableMapOf<String, List<Pair<Long, ByteArray>>>()

    /** The most that it puts in one round, whatever it is asked for. */
    @Volatile var mostInARound = Int.MAX_VALUE

    /** It says where a log goes on with its answer, which comes after the pieces, and not with the last piece. */
    @Volatile var answersLast = false

    /** What goes wrong with what it is asked, by the words that are kept in [asked]. */
    @Volatile var mishap: (String) -> Mishap? = { null }

    /** What it shows in place of the proof that it knows the code. */
    @Volatile var proof: String? = null

    /** With a key that isn't the right one it says no to the check, in place of answering that it failed. */
    @Volatile var refusesTheCheck = false

    /** How long it takes to answer. */
    @Volatile var takes = 40L

    /** All that was asked of it, oldest first. */
    val asked = CopyOnWriteArrayList<String>()

    /** The connections that it had. */
    @Volatile var visits = 0

    /** Set by the link: how it speaks, and how it hangs up. */
    var speak: (ByteArray) -> Unit = {}
    var hangUp: () -> Unit = {}

    /** The most that goes in one notification. The link says how much fits. */
    var pieceSize = 20

    private val chance = Random(serial.toLong())
    private var held = byteArrayOf()
    private var exchange: Exchange? = null
    private var challenge: ByteArray? = null
    private var visitor: Pair<String, ByteArray>? = null
    private var drawn = byteArrayOf()
    private var seal: ByteArray? = null
    private var spool = 0
    private var opened: Opened? = null
    private var timer: Job? = null

    /** All that it is about to answer to the phone that it has now. */
    private var visit = SupervisorJob(scope.coroutineContext[Job])

    /** A pairing that has begun: what the phone said, and what the machine drew for it. */
    private class Exchange(val theirs: BigInteger, val salt: ByteArray, val mine: BigInteger, val shown: BigInteger, val verifier: BigInteger)

    private class Opened(val number: Int, val log: String, val from: Instant)

    fun connected() {
        visits++
        left()
    }

    /** The phone went away: the machine forgets how far the two were, and answers nobody. It does one thing at a time, so its own thread has to say this. */
    fun left() {
        visit.cancel()
        visit = SupervisorJob(scope.coroutineContext[Job])
        held = byteArrayOf()
        exchange = null
        shows = null
        challenge = null
        seal = null
        opened = null
        timer?.cancel()
    }

    // --- frames ---

    /** One write of the phone's. */
    fun hear(piece: ByteArray) {
        held += piece
        while (held.size >= HEAD) {
            check(held.copyOf(4).contentEquals(BEGINNING)) { "The phone said something that is no message" }
            check(number(12, 4) == sum(held.copyOfRange(4, 12))) { "The head of a message is wrong" }
            val size = number(6, 2).toInt()
            check(HEAD + size <= MOST) { "It has no room for a message of $size bytes" }
            if (held.size < HEAD + size) return
            val body = held.copyOfRange(HEAD, HEAD + size)
            check(number(8, 4) == sum(body)) { "The body of a message is wrong" }
            val lane = number(4, 2).toInt()
            held = held.copyOfRange(HEAD + size, held.size)
            // What isn't on the lane of the moment says nothing to it.
            if (lane == (if (seal == null) CLEAR else SEALED)) understand(if (seal == null) body.decodeToString() else open(body))
        }
    }

    private fun number(at: Int, size: Int) = (0 until size).sumOf { (held[at + it].toLong() and 0xFF) shl 8 * it }

    private fun sum(bytes: ByteArray) = CRC32().apply { update(bytes) }.value

    /** Says [text], sealed if the visit is by now. [then] comes before the phone hears it: whatever it says next finds the machine ready. */
    fun say(text: String, spoiled: Boolean = false, then: () -> Unit = {}) {
        val body = if (seal == null) text.encodeToByteArray() else close(text)
        var frame = BEGINNING + bytes(if (seal == null) CLEAR - 1L else SEALED - 1L, 2) + bytes(body.size.toLong(), 2) + bytes(sum(body), 4)
        frame = frame + bytes(sum(frame.copyOfRange(4, 12)), 4) + body
        if (spoiled) frame[frame.size / 2] = (frame[frame.size / 2].toInt() xor 4).toByte()
        then()
        for (piece in frame.asList().chunked(pieceSize)) speak(piece.toByteArray())
    }

    private fun bytes(number: Long, size: Int) = ByteArray(size) { (number shr 8 * it).toByte() }

    private fun close(text: String): ByteArray {
        val said = text.encodeToByteArray()
        val whole = bytes(said.size.toLong(), 2) + said
        val first = chance.nextBytes(16)
        return first + cipher(Cipher.ENCRYPT_MODE, first).doFinal(whole.copyOf((whole.size + 15) / 16 * 16))
    }

    private fun open(body: ByteArray): String {
        val whole = cipher(Cipher.DECRYPT_MODE, body.copyOf(16)).doFinal(body, 16, body.size - 16)
        return whole.decodeToString(2, 2 + (whole[0].toInt() and 0xFF or (whole[1].toInt() and 0xFF shl 8)))
    }

    private fun cipher(mode: Int, first: ByteArray) = Cipher.getInstance("AES/CBC/NoPadding").apply { init(mode, SecretKeySpec(seal, "AES"), IvParameterSpec(first)) }

    // --- what it is asked ---

    private fun understand(text: String) {
        val question = JSONObject(text)
        val method = question.getString("method")
        check(question.getString("jsonrpc") == if (seal == null) "2.0" else "1.0") { "$method in a version that it doesn't take" }
        val word = when (method) {
            "StartKeyExchange" -> "pair"
            "ConfirmKeyExchange" -> "prove"
            "RequestSession" -> "visit"
            "CheckSessionIntegrity" -> "prove the visit"
            "Get" -> question.getJSONArray("params").let { if ("IdentificationProfiles" in it) "about" else "state" }
            "GetDateTime" -> "time"
            "StartSpool" -> question.getJSONObject("params").getJSONObject("spoolAddress").let { "open ${it.keys().next()} ${it.getJSONObject(it.keys().next()).getString("fromDateTime")}" }
            "PullSpoolFragments" -> "pieces of ${opened?.log}"
            // Nothing that this phone may ask for. The real one doesn't answer either.
            else -> error("The app asked it for $method, and it only reads")
        }
        asked += word
        val wrong = mishap(word)
        scope.launch(visit) {
            delay(takes)
            when (wrong) {
                Mishap.SILENCE -> return@launch
                Mishap.GONE -> return@launch hangUp()
                else -> Unit
            }
            // It says these all the time, and nobody has to answer.
            say("""{"jsonrpc":"2.0","method":"HeartBeat"}""")
            val answer = JSONObject().put("id", question.get("id")).put("jsonrpc", question.get("jsonrpc"))
            if (wrong == Mishap.REFUSAL) return@launch say(answer.put("error", no(-11201, "InvalidObject")).toString())
            answer(method, question.opt("params"), answer, wrong)
        }
    }

    private operator fun JSONArray.contains(name: String) = (0 until length()).any { getString(it) == name }

    private fun no(code: Int, why: String) = JSONObject().put("code", code).put("message", why)

    private suspend fun answer(method: String, params: Any?, answer: JSONObject, wrong: Mishap?) {
        fun yes(result: JSONObject, then: () -> Unit = {}) = say(answer.put("result", result).toString(), wrong == Mishap.SPOILED, then)
        fun no() = say(answer.put("error", no(-11005, "VerificationFailure")).toString(), wrong == Mishap.SPOILED)
        when (method) {
            "StartKeyExchange" -> yes(begin((params as JSONObject).getString("clientPk")))
            "ConfirmKeyExchange" -> confirm((params as JSONObject).getString("clientConfirmation"))?.let { (result, key) -> yes(result) { seal = sha(key, drawn) } } ?: no()
            "RequestSession" -> knows?.takeIf { it.first == (params as JSONObject).getString("clientId") }?.let {
                visitor = it
                drawn = chance.nextBytes(32)
                yes(JSONObject().put("challenge", chance.nextBytes(32).also { drawn -> challenge = drawn }.hex()).put("nonce", drawn.hex()))
            } ?: no()
            "CheckSessionIntegrity" -> {
                val (_, key) = visitor!!
                val right = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(challenge!!).hex() == (params as JSONObject).getString("response")
                if (!right && refusesTheCheck) return no()
                yes(JSONObject().put("confirmation", right)) { if (right) seal = sha(key, drawn) }
            }
            "Get" -> yes(
                if ("IdentificationProfiles" in params as JSONArray) {
                    val product = JSONObject().put("ProductName", product).put("SerialNumber", serial)
                    JSONObject().put("IdentificationProfiles", JSONObject().put("Product", product).put("Software", JSONObject().put("ApplicationIdentifier", software)))
                } else {
                    JSONObject().put("SerialNumber", serial).put("FGState", if (treating) "Therapy" else "Standby")
                },
            )
            "GetDateTime" -> yes(JSONObject().put("dateTime", WRITTEN.format(clock())))
            "StartSpool" -> {
                val address = (params as JSONObject).getJSONObject("spoolAddress")
                check(params.getInt("maxSpoolSize") <= 65_535 && address.length() == 1) { "A round that it doesn't take: $params" }
                val log = address.keys().next()
                val from = address.getJSONObject(log).getString("fromDateTime")
                check(from.length == 24 && from.endsWith("Z")) { "A time that it doesn't take: $from" }
                opened = Opened(++spool, log, Instant.parse(from))
                yes(JSONObject().put("spoolId", spool))
            }
            "PullSpoolFragments" -> pieces(params as JSONObject, { yes(it) }, wrong)
        }
    }

    // --- pairing: the other half of SRP-6a, RFC 5054 ---

    private fun begin(hello: String): JSONObject {
        check(hello.length == 512 && hello == hello.uppercase()) { "It takes 512 digits for a hello, not ${hello.length}" }
        val code = codes.removeFirst()
        val salt = chance.nextBytes(16)
        val mine = BigInteger(1, chance.nextBytes(32))
        val verifier = TWO.modPow(BigInteger(1, sha(salt, sha(code.encodeToByteArray()))), GROUP)
        val shown = BigInteger(1, sha(GROUP.wide(), TWO.wide())).multiply(verifier).add(TWO.modPow(mine, GROUP)).mod(GROUP)
        exchange = Exchange(BigInteger(hello, 16), salt, mine, shown, verifier)
        shows = code
        timer?.cancel()
        // It waits for the code no longer than this.
        timer = scope.launch {
            delay(45_000)
            exchange = null
            shows = null
        }
        return JSONObject().put("serverPk", shown.wide().hex()).put("salt", salt.hex())
    }

    /** What it answers to who knows the code, and the key of the two. It takes one try for each code, a right one or a wrong one. */
    private fun confirm(theirs: String): Pair<JSONObject, ByteArray>? {
        val begun = exchange ?: return null
        exchange = null
        shows = null
        timer?.cancel()
        val mix = BigInteger(1, sha(begun.theirs.wide(), begun.shown.wide()))
        val key = sha(begun.theirs.multiply(begun.verifier.modPow(mix, GROUP)).modPow(begun.mine, GROUP).wide())
        val group = sha(GROUP.wide())
        val base = sha(TWO.wide())
        val wanted = sha(ByteArray(32) { (group[it].toInt() xor base[it].toInt()).toByte() }, begun.salt, begun.theirs.wide(), begun.shown.wide(), key)
        if (wanted.hex() != theirs) return null
        val client = chance.nextBytes(16).hex()
        knows = client to key
        drawn = chance.nextBytes(32)
        return JSONObject().put("clientId", client).put("serverConfirmation", proof ?: sha(begun.theirs.wide(), wanted, key).hex()).put("nonce", drawn.hex()) to key
    }

    private fun BigInteger.wide() = toByteArray().let { bytes -> ByteArray(256 - minOf(256, bytes.size)) + bytes.takeLast(256) }

    private fun sha(vararg parts: ByteArray) = MessageDigest.getInstance("SHA-256").digest(parts.fold(byteArrayOf()) { all, part -> all + part })

    private fun ByteArray.hex() = joinToString("") { "%02X".format(it) }

    // --- its logs ---

    private suspend fun pieces(asked: JSONObject, yes: (JSONObject) -> Unit, wrong: Mishap?) {
        val round = opened!!
        check(asked.getInt("spoolId") == round.number && asked.getInt("maxNotifications") == 0) { "Pieces of something else: $asked" }
        val all = logs[round.log].orEmpty().filter { it.first >= round.from.toEpochMilli() }
        var bytes = byteArrayOf()
        // It always gives something, or a log would never end.
        val given = all.takeWhile { (_, page) -> (bytes.isEmpty() || bytes.size + page.size <= minOf(65_535, mostInARound)).also { if (it) bytes += page } }
        val next = all.getOrNull(given.size)?.let { JSONObject().put(round.log, JSONObject().put("fromDateTime", WRITTEN.format(Instant.ofEpochMilli(it.first)))) }
        val answer = JSONObject().put("spoolId", round.number)
        if (answersLast) next?.let { answer.put("nextSpoolAddress", it) } else yes(answer)
        val pieces = bytes.asList().chunked(asked.getInt("maxFragmentSize")).ifEmpty { listOf(emptyList()) }
        for ((i, piece) in pieces.withIndex()) {
            delay(20)
            if (i == 1 && wrong == Mishap.LOST_PIECE) continue
            if (i == 1 && wrong == Mishap.STALLED) return
            if (i == 1 && wrong == Mishap.GONE_HALFWAY) return hangUp()
            val said = JSONObject().put("spoolId", round.number).put("seq", i)
            if (piece.isNotEmpty()) said.put("data", Base64.getEncoder().encodeToString(piece.toByteArray()))
            when {
                all.isEmpty() -> said.put("status", "ERROR_DATA_UNAVAILABLE")
                i < pieces.lastIndex -> said.put("status", "SPOOL_INCOMPLETE")
                else -> {
                    said.put("status", if (next == null) "SPOOL_COMPLETE_NO_MORE_DATA" else "SPOOL_COMPLETE_MORE_DATA_PENDING").put("spoolHash", sha(bytes).hex().lowercase())
                    if (!answersLast) next?.let { said.put("nextSpoolAddress", it) }
                }
            }
            say(JSONObject().put("jsonrpc", "2.0").put("method", "SpoolFragment").put("params", said).toString())
        }
        if (answersLast) yes(answer)
    }

    companion object {
        private val BEGINNING = byteArrayOf(0xBE.toByte(), 0xBA.toByte(), 0xFE.toByte(), 0xCA.toByte())
        private const val HEAD = 16

        /** Its room for what it hears. */
        private const val MOST = 7_650
        private const val CLEAR = 0x0393
        private const val SEALED = 0x0397
        private val WRITTEN = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)
        private val TWO: BigInteger = BigInteger.valueOf(2)

        /** The group of 2048 bits of RFC 5054, appendix A. */
        private val GROUP = BigInteger(
            """
            AC6BDB41 324A9A9B F166DE5E 1389582F AF72B665 1987EE07 FC319294 3DB56050 A37329CB B4A099ED 8193E075 7767A13D D52312AB 4B03310D CD7F48A9 DA04FD50
            E8083969 EDB767B0 CF609517 9A163AB3 661A05FB D5FAAAE8 2918A996 2F0B93B8 55F97993 EC975EEA A80D740A DBF4FF74 7359D041 D5C33EA7 1D281E44 6B14773B
            CA97B43A 23FB8016 76BD207A 436C6481 F1D2B907 8717461A 5B9D32E6 88F87748 544523B5 24B0D57D 5EA77A27 75D2ECFA 032CFBDB F52FB378 61602790 04E57AE6
            AF874E73 03CE5329 9CCC041C 7BC308D8 2A5698F3 A8D0C382 71AE35F8 E9DBFBB6 94B5C803 D89F7AE4 35DE236D 525F5475 9B65E372 FCD68EF2 0FA7111F 9E4AFF73
            """.filterNot(Char::isWhitespace),
            16,
        )
    }
}

/** The link with a pretend machine, with nothing of Android's in between. [fits]: how many bytes go in one write and in one notification. */
internal class PretendAirSenseLink(private val device: PretendAirSense, private val fits: Int = 244) : AirSenseLink {
    override val heard = Channel<ByteArray>(Channel.UNLIMITED)
    override var up = true
        private set

    init {
        device.pieceSize = fits
        device.speak = { if (up) heard.trySend(it) }
        device.hangUp = ::end
        device.connected()
    }

    override suspend fun say(message: ByteArray) {
        for (piece in message.asList().chunked(fits)) {
            delay(5)
            if (!up) throw AirSenseError(AirSenseTrouble.LOST, "the link ended")
            device.hear(piece.toByteArray())
        }
    }

    private fun end() {
        up = false
        heard.close()
    }

    override fun close() {
        if (up) device.left()
        end()
    }
}
