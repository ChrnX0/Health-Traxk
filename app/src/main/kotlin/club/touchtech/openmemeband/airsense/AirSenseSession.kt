package club.touchtech.openmemeband.airsense

import club.touchtech.openmemeband.protocol.airsense.AirSenseAsk
import club.touchtech.openmemeband.protocol.airsense.AirSenseFrame
import club.touchtech.openmemeband.protocol.airsense.AirSenseKey
import club.touchtech.openmemeband.protocol.airsense.AirSenseLane
import club.touchtech.openmemeband.protocol.airsense.AirSensePairing
import club.touchtech.openmemeband.protocol.airsense.AirSenseRound
import club.touchtech.openmemeband.protocol.airsense.AirSenseSaid
import club.touchtech.openmemeband.protocol.airsense.AirSenseSeal
import club.touchtech.openmemeband.protocol.airsense.AirSenseStream
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.withTimeoutOrNull

/** Not a data class: the [serial] goes in no log. */
internal class AirSenseState(val serial: String?, val treating: Boolean)

/** [product] is written as the machine writes it, "AirSense 11 AutoSet" or the same without the spaces. [version] is of what runs on it. */
internal class AirSenseAbout(val product: String?, val version: String?)

/** A code that the machine shows [since] then, with what the two said to each other for it. It is good for one try. */
internal class AirSenseCode(val pairing: AirSensePairing, val theirs: String, val salt: String, val since: Instant)

/**
 * One visit to a machine over [link]: the two show each other that they know each other, and then the app asks for what the machine keeps. The order
 * of the steps comes from hms-cpap and hass-resmed-airsense (both MIT, see NOTICE). Nothing here changes anything on the machine, except which
 * phone it knows.
 */
internal class AirSenseSession(private val link: AirSenseLink, private val now: () -> Instant = Instant::now) {
    private val chance = SecureRandom()
    private val stream = AirSenseStream()

    /** What came whole, and nobody looked at yet. */
    private val waiting = ArrayDeque<AirSenseFrame>()

    /** Once the two know each other, all that they say is sealed with this, and nothing that comes in the clear counts. */
    private var seal: AirSenseSeal? = null
    private var number = AirSenseAsk.FIRST

    /** Makes the machine show a code. It waits [CODE_MS] for it. */
    suspend fun askForCode(): AirSenseCode {
        val pairing = AirSensePairing(chance(32))
        val (theirs, salt) = ask("a code") { AirSenseAsk.pair(pairing.hello) }.exchange ?: throw strange("a code")
        return AirSenseCode(pairing, theirs, salt, now())
    }

    /**
     * Pairs with the [typed] code. From here on the machine knows this phone and no other, whatever goes wrong after that, and the visit is open:
     * it needs no [open].
     */
    suspend fun pair(code: AirSenseCode, typed: String): AirSenseKey {
        val proof = code.pairing.answer(code.theirs, code.salt, typed) ?: throw strange("a code")
        val late = Duration.between(code.since, now()).toMillis() > CODE_MS
        val answer = ask("the code", if (late) AirSenseTrouble.LATE_CODE else AirSenseTrouble.WRONG_CODE) { AirSenseAsk.prove(proof.mine) }
        val (client, confirmation) = answer.paired ?: throw strange("the code")
        if (!proof.isAnsweredBy(confirmation)) throw silent("it can't show that it knows the code")
        return AirSenseKey(client, proof.key).also { seal(it, answer.drawn) }
    }

    /** Opens the visit to a machine that was paired before. */
    suspend fun open(key: AirSenseKey) {
        val (challenge, drawn) = ask("a visit", AirSenseTrouble.FORGOTTEN) { AirSenseAsk.visit(key.client) }.challenge ?: throw strange("a visit")
        val answer = key.answer(challenge) ?: throw strange("a visit")
        val checked = ask("the key", AirSenseTrouble.FORGOTTEN) { AirSenseAsk.proveVisit(answer) }
        if (!checked.confirmed) throw AirSenseError(AirSenseTrouble.FORGOTTEN, "it has another key")
        seal(key, drawn)
    }

    private fun seal(key: AirSenseKey, drawn: String?) {
        seal = drawn?.let(key::seal) ?: throw strange("a visit")
        number = AirSenseAsk.FIRST + 1
    }

    suspend fun state(): AirSenseState = askAbout("its state") { AirSenseAsk.state(it) }.let { AirSenseState(it.serial, it.treating == true) }

    suspend fun about(): AirSenseAbout = askAbout("what it is") { AirSenseAsk.about(it) }.let { AirSenseAbout(it.product, it.version) }

    /** How far its clock is ahead of the phone's. Null when it doesn't say. */
    suspend fun clockAhead(): Duration? {
        val asked = now()
        val theirs = ask("the time") { AirSenseAsk.time(it) }.time ?: return null
        return Duration.between(asked.plus(Duration.between(asked, now()).dividedBy(2)), theirs)
    }

    /**
     * Reads a [log] from [since] on and hands over [each] page, which says whether to go on. False when the machine doesn't give that log, as an
     * older one doesn't give the finest.
     */
    suspend fun read(log: String, since: Instant, each: suspend (page: ByteArray) -> Boolean): Boolean {
        var from = WRITTEN.format(since)
        val asked = mutableSetOf(from)
        while (true) {
            val round = try {
                round(log, from)
            } catch (e: Refusal) {
                if (asked.size == 1) return false else throw e
            }
            if (round.bytes.isNotEmpty() && !each(round.bytes)) return true
            // The same place twice would go on for ever.
            from = round.next?.takeIf(asked::add) ?: return true
        }
    }

    private suspend fun round(log: String, from: String): AirSenseRound {
        var why = "$log didn't come whole"
        repeat(TRIES) {
            val round = tryRound(log, from)
            if (round.state == AirSenseRound.State.WHOLE && !round.unfinished) return round
            round.reason?.let { why = it }
        }
        throw silent(why)
    }

    private suspend fun tryRound(log: String, from: String): AirSenseRound {
        val spool = ask(log) { AirSenseAsk.log(it, log, from) }.spool ?: throw strange(log)
        val round = AirSenseRound(log, spool)
        val id = say { AirSenseAsk.pieces(it, spool) }
        var answered = false
        // The answer may come before the pieces or after them, and only it may say where the log goes on.
        while (round.state == AirSenseRound.State.COMING || round.unfinished && !answered) {
            when (val said = withTimeoutOrNull(ANSWER_MS) { hear() } ?: break) {
                is AirSenseSaid.Piece -> round.add(said)
                is AirSenseSaid.Answer -> if (said.id == id) round.answered(said).also { answered = true }
                is AirSenseSaid.No -> if (said.id == id) throw Refusal(said, AirSenseTrouble.SILENT, log)
            }
        }
        return round
    }

    /** A name that the machine doesn't know is no reason to lose what it told about the others. */
    private suspend fun askAbout(what: String, question: (Int) -> String) = try {
        ask(what, question = question)
    } catch (e: Refusal) {
        e.no.known ?: throw e
    }

    /** Asks for [what], and gives the answer. [unknown]: what it means when the machine says that it doesn't know who asks. */
    private suspend fun ask(what: String, unknown: AirSenseTrouble = AirSenseTrouble.SILENT, question: (Int) -> String): AirSenseSaid.Answer {
        val id = say(question)
        while (true) {
            when (val said = withTimeoutOrNull(ANSWER_MS) { hear() } ?: throw silent("no answer to $what")) {
                is AirSenseSaid.Answer -> if (said.id == id) return said
                is AirSenseSaid.No -> if (said.id == id) throw Refusal(said, if (said.unknown) unknown else AirSenseTrouble.SILENT, what)
                is AirSenseSaid.Piece -> Unit
            }
        }
    }

    /** Gives the number of the question. */
    private suspend fun say(question: (Int) -> String): Int {
        val sealed = seal
        val id = if (sealed == null) number else number++
        val frame = if (sealed == null) AirSenseFrame(AirSenseLane.ASKED, question(id).encodeToByteArray()) else AirSenseFrame(AirSenseLane.ASKED_SEALED, sealed.close(question(id), chance(16)))
        link.say(frame.bytes())
        return id
    }

    /** The next thing that it says and that was asked for, or may have been. Its heartbeats are passed over. */
    private suspend fun hear(): AirSenseSaid {
        while (true) {
            val frame = waiting.removeFirstOrNull()
            if (frame != null) {
                read(frame)?.let(AirSenseSaid::of)?.let { return it }
            } else {
                waiting += stream.add(link.heard.receiveCatching().getOrNull() ?: throw AirSenseError(AirSenseTrouble.LOST, "it went away"))
            }
        }
    }

    private fun read(frame: AirSenseFrame): String? {
        val sealed = seal ?: return if (frame.lane == AirSenseLane.SAID) frame.body.decodeToString() else null
        return if (frame.lane == AirSenseLane.SAID_SEALED) sealed.open(frame.body) else null
    }

    private fun chance(size: Int) = ByteArray(size).also(chance::nextBytes)

    private fun silent(why: String) = AirSenseError(AirSenseTrouble.SILENT, why)

    private fun strange(what: String) = silent("it answers to $what in a way that isn't known")

    private class Refusal(val no: AirSenseSaid.No, trouble: AirSenseTrouble, what: String) : AirSenseError(trouble, "it says no to $what: ${no.code} ${no.why}")

    companion object {
        /** How long the machine waits for the code that it shows. */
        const val CODE_MS = 45_000L
        private const val ANSWER_MS = 10_000L
        private const val TRIES = 2
        private val WRITTEN = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)
    }
}
