package club.touchtech.openmemeband.protocol.airsense

import club.touchtech.openmemeband.protocol.mifitness.Json
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.Base64

/*
 * What this phone and an AirSense 11 say to each other, which is JSON-RPC. The questions come from hms-cpap and hass-resmed-airsense, and what
 * is in the answers from airbreak-plus as well (all MIT, see NOTICE). ResMed publishes none of it.
 */

/**
 * What the app asks. Each question has a number, and the answer comes with the same one.
 *
 * The machine also takes orders: to begin and to stop the therapy, to change its pressure, to erase what it keeps. It treats a person while
 * they sleep, so none of that is here, and a test counts what there is.
 */
public object AirSenseAsk {
    /** The number of the questions that come before the two know each other. The others count from the next one on. */
    public const val FIRST: Int = 1

    /** Begins to pair: the machine shows its code. [hello] is [AirSensePairing.hello]. */
    public fun pair(hello: String): String = ask(FIRST, "2.0", "StartKeyExchange", mapOf("clientPk" to hello))

    /** Shows that the code is known. [proof] is [AirSensePairing.Proof.mine]. */
    public fun prove(proof: String): String = ask(FIRST, "2.0", "ConfirmKeyExchange", mapOf("clientConfirmation" to proof))

    /** Begins a visit as [client], which is how the machine calls this phone since they were paired. */
    public fun visit(client: String): String = ask(FIRST, "2.0", "RequestSession", mapOf("clientId" to client))

    /** Shows that this phone has the key. [answer] is what [AirSenseKey.answer] gives. From here on all is sealed. */
    public fun proveVisit(answer: String): String = ask(FIRST, "2.0", "CheckSessionIntegrity", mapOf("response" to answer))

    /** Which machine it is, and whether it is treating somebody now. */
    public fun state(id: Int): String = ask(id, "1.0", "Get", listOf(SERIAL, STATE))

    /** What it is and what it runs on. */
    public fun about(id: Int): String = ask(id, "1.0", "Get", listOf(PROFILES))

    /** The time by its own clock. */
    public fun time(id: Int): String = ask(id, "1.0", "GetDateTime")

    /**
     * Opens a [log] to be read [from] a time on, written as the machine writes it, in UTC. How far it goes in one round is up to the machine,
     * within [AirSenseRound.MOST].
     */
    public fun log(id: Int, log: String, from: String): String =
        ask(id, "1.0", "StartSpool", linkedMapOf("maxSpoolSize" to AirSenseRound.MOST, "spoolAddress" to mapOf(log to mapOf("fromDateTime" to from))))

    /** Asks for all the pieces of a round that was opened, one after the other. */
    public fun pieces(id: Int, spool: Int): String =
        ask(id, "1.0", "PullSpoolFragments", linkedMapOf("maxFragmentSize" to AirSenseRound.PIECE, "maxNotifications" to 0, "spoolId" to spool))

    private fun ask(id: Int, version: String, method: String, params: Any? = null): String {
        val question = linkedMapOf("id" to id, "jsonrpc" to version, "method" to method)
        // It doesn't take an empty list for none.
        return Json.text(if (params == null) question else question + ("params" to params))
    }
}

private const val SERIAL = "SerialNumber"
private const val STATE = "FGState"
private const val PROFILES = "IdentificationProfiles"

/** What the machine says and the app listens to. */
public sealed interface AirSenseSaid {
    /** The answer to the question number [id]. Each of the others is null when that isn't in it. */
    public class Answer internal constructor(public val id: Int, private val content: Map<*, *>) : AirSenseSaid {
        /** Its number for this pairing, and the salt that goes with the code. */
        public val exchange: Pair<String, String>? get() = both("serverPk", "salt")

        /** How it calls this phone from now on, and its proof that it knows the code too. */
        public val paired: Pair<String, String>? get() = both("clientId", "serverConfirmation")?.takeIf { it.first.length in 1..AirSenseKey.MOST_CLIENT }

        /** The number that it drew for this visit, which goes into what the two seal their messages with. */
        public val drawn: String? get() = text("nonce")

        /** What it wants to see answered with the key, and what it has [drawn]. */
        public val challenge: Pair<String, String>? get() = both("challenge", "nonce")

        /** Whether it took the answer to its challenge. */
        public val confirmed: Boolean get() = content["confirmation"] == true

        public val serial: String? get() = text(SERIAL)

        /** Whether it is treating somebody now. */
        public val treating: Boolean? get() = text(STATE)?.let { it == "Therapy" }

        /** What it is called. */
        public val product: String? get() = about("Product", "ProductName")

        /** Of what runs on it, as in "17.8.6.0". */
        public val version: String? get() = about("Software", "ApplicationIdentifier")?.let { VERSION.find(it)?.groupValues?.get(1) }

        public val time: Instant? get() = text("dateTime")?.let { runCatching { Instant.parse(it) }.getOrNull() }

        /** The number of the round that it opened. */
        public val spool: Int? get() = (content["spoolId"] as? Double)?.toInt()?.takeIf { it > 0 }

        /** Where a [log] goes on after this round. */
        internal fun next(log: String): String? = nextOf(content, log)

        private fun text(name: String) = content[name] as? String

        private fun both(one: String, other: String) = text(one)?.let { first -> text(other)?.let { first to it } }

        private fun about(part: String, name: String) = ((content[PROFILES] as? Map<*, *>)?.get(part) as? Map<*, *>)?.get(name) as? String
    }

    /** It doesn't answer the question number [id], and says [why] in one word. What it answered all the same is [known]. */
    public class No internal constructor(public val id: Int, public val code: Int, public val why: String, public val known: Answer?) : AirSenseSaid {
        /** It doesn't know who asks: the code or the key isn't the right one, or came too late. */
        public val unknown: Boolean get() = code == UNKNOWN

        private companion object {
            const val UNKNOWN = -11005
        }
    }

    /** A piece of a round, for [AirSenseRound]. */
    public class Piece internal constructor(internal val spool: Int, internal val place: Int, internal val status: String, private val content: Map<*, *>) : AirSenseSaid {
        /** None when there is nothing in it, and null when it can't be read. */
        internal val bytes: ByteArray? by lazy {
            val data = content["data"] as? String ?: return@lazy ByteArray(0)
            runCatching { Base64.getDecoder().decode(data) }.getOrNull()
        }

        /** Of the whole round, with the last piece. */
        internal val hash get() = content["spoolHash"] as? String

        internal fun next(log: String): String? = nextOf(content, log)
    }

    public companion object {
        /** Null for whatever it says that the app didn't ask for, and for what can't be read. */
        public fun of(text: String): AirSenseSaid? {
            val said = Json.obj(text) ?: return null
            if ("method" in said) return if (said["method"] == "SpoolFragment") piece(said["params"] as? Map<*, *>) else null
            val id = (said["id"] as? Double)?.toInt() ?: return null
            if (said["error"] != null) return no(id, said["error"] as? Map<*, *>)
            return if ("result" in said) Answer(id, said["result"] as? Map<*, *> ?: emptyMap<Any?, Any?>()) else null
        }

        private fun piece(params: Map<*, *>?): Piece? {
            val spool = (params?.get("spoolId") as? Double)?.toInt() ?: return null
            return Piece(spool, (params["seq"] as? Double)?.toInt() ?: 0, params["status"] as? String ?: "", params)
        }

        private fun no(id: Int, error: Map<*, *>?): No {
            val why = (error?.get("message") as? String)?.takeIf(ONE_WORD::matches) ?: "?"
            return No(id, (error?.get("code") as? Double)?.toInt() ?: 0, why, (error?.get("data") as? Map<*, *>)?.let { Answer(id, it) })
        }

        private fun nextOf(content: Map<*, *>, log: String): String? =
            ((content["nextSpoolAddress"] as? Map<*, *>)?.get(log) as? Map<*, *>)?.get("fromDateTime") as? String

        private val VERSION = Regex("""^SW\d+\.(\d+(?:\.\d+){3})(?:\.|$)""")

        /** Anything longer may carry what isn't for a log. */
        private val ONE_WORD = Regex("[A-Za-z ]{1,40}")
    }
}

/** One round of a [log], put together from its pieces. The machine may need several rounds for all that it keeps. [spool] is its number. */
public class AirSenseRound(private val log: String, private val spool: Int) {
    public enum class State {
        COMING,

        /** All of it is here, also when there was nothing. */
        WHOLE,

        /** Something of it is missing or was changed on the way, so nothing of it counts. It can be asked for again. */
        LOST,
    }

    public var state: State = State.COMING
        private set

    /** Why it was lost, for the log. */
    public var reason: String? = null
        private set

    /** Where the log goes on after this round, written as the machine wants it back. Null when this was all. */
    public val next: String? get() = if (goesOn) onward ?: told else null

    /** It is all here, and the log goes on, and nobody has said yet where. The machine may say that with its answer, which can come last. */
    public val unfinished: Boolean get() = goesOn && next == null

    private val held = ByteArrayOutputStream()

    /** The number of the piece that has to come now. */
    private var place = 0
    private var goesOn = false
    private var onward: String? = null
    private var told: String? = null

    /** The page, once the round is whole. */
    public val bytes: ByteArray get() = if (state == State.WHOLE) held.toByteArray() else ByteArray(0)

    /** The answer to [AirSenseAsk.pieces]. It may say where the log goes on. */
    public fun answered(answer: AirSenseSaid.Answer) {
        told = answer.next(log)
    }

    public fun add(piece: AirSenseSaid.Piece) {
        if (state != State.COMING || piece.spool != spool) return
        if (piece.place != place) return lose("piece $place of $log didn't come")
        held.write(piece.bytes ?: return lose("piece $place of $log can't be read"))
        place++
        if (held.size() > MOST + PIECE) return lose("$log is longer than what was asked for")
        when {
            piece.status.startsWith("SPOOL_COMPLETE") || piece.status == NOTHING -> end(piece)
            "ERROR" in piece.status -> lose("$log ended with ${piece.status.take(40)}")
        }
    }

    private fun end(last: AirSenseSaid.Piece) {
        val hash = last.hash
        if (hash != null && !hash.equals(sha(held.toByteArray()).toHexString(), ignoreCase = true)) return lose("$log isn't what it was")
        state = State.WHOLE
        goesOn = last.status.endsWith("MORE_DATA_PENDING")
        onward = last.next(log)
    }

    private fun lose(why: String) {
        state = State.LOST
        reason = why
        held.reset()
    }

    public companion object {
        /** The most that one round brings, in bytes. */
        public const val MOST: Int = 65_535

        /** The most that one piece brings. */
        public const val PIECE: Int = 2_808

        /** It keeps nothing of that log from that time on. */
        private const val NOTHING = "ERROR_DATA_UNAVAILABLE"
    }
}
