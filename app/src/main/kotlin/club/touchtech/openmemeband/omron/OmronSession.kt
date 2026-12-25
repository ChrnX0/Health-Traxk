package club.touchtech.openmemeband.omron

import club.touchtech.openmemeband.protocol.omron.OmronAnswer
import club.touchtech.openmemeband.protocol.omron.OmronAsk
import club.touchtech.openmemeband.protocol.omron.OmronBlock
import club.touchtech.openmemeband.protocol.omron.OmronFound
import club.touchtech.openmemeband.protocol.omron.OmronLock
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.protocol.omron.OmronPieces
import club.touchtech.openmemeband.protocol.omron.find
import java.time.Duration
import java.time.LocalDateTime
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What came of one visit. */
internal class OmronRead(
    /** What was found for each person that was asked for, counted from zero. */
    val people: Map<Int, OmronFound>,
    /** In percent. Null when the device doesn't say. */
    val battery: Int?,
    /** How far the device's clock is ahead of the phone's. Null when it can't be read, as on a scale. */
    val clockAhead: Duration?,
)

/**
 * One visit to a device over [link]: its key, then its memory. The order of the steps and the pauses between them are the ones that hass-omron and
 * omron-viva (both MIT, see NOTICE) found by watching the official app. A scale that hears them in another order doesn't answer, and stays on
 * "Err". Nothing here writes to the memory.
 */
internal class OmronSession(private val link: OmronLink, private val model: OmronModel, private val now: () -> LocalDateTime = LocalDateTime::now) {
    private val isScale = model == OmronModel.SCALE
    private val pieces = OmronPieces()

    suspend fun model(): String? = link.model()

    /**
     * Gives the device our [key], which takes the place of the one that it has. Its "P" has to be blinking. [taken] is told once it said yes,
     * also when the person left meanwhile: from then on the device opens to nobody else.
     */
    suspend fun pair(key: ByteArray, taken: () -> Unit) {
        link.listen(OmronEar.FIRST)
        delay(if (isScale) 1_000 else 250)
        link.listen(OmronEar.LOCK)
        if (!takesAKey()) throw OmronError(OmronTrouble.NOT_WAITING, "it isn't waiting for a new app")
        withContext(NonCancellable) {
            link.knock(OmronLock.newKey(key))
            // Some models say yes with a number that others say no with. That the key was taken shows when it opens the memory.
            lockSays(OmronLock.About.NEW_KEY, LOCK_MS) ?: throw OmronError(OmronTrouble.SILENT, "no answer to the new key")
            taken()
        }
        link.listen(OmronEar.LOCK, on = false)
        link.listen(OmronEar.FIRST, on = false)
        delay(1_000)
    }

    private suspend fun takesAKey(): Boolean {
        repeat(5) { attempt ->
            if (attempt > 0) delay(1_000)
            link.knock(OmronLock.mayIGiveAKey())
            if (lockSays(OmronLock.About.READY_FOR_A_KEY, 2_000)?.readyForAKey == true) return true
        }
        return false
    }

    /** All that the device keeps for these [people], counted from zero. [told] says how much of it is here by now. */
    suspend fun read(key: ByteArray, people: Collection<Int>, told: (done: Int, of: Int) -> Unit): OmronRead {
        val doubt = open(key)
        if (isScale) MEMORY.drop(1).forEach { link.listen(it) } else MEMORY.forEach { link.listen(it) }
        delay(SETTLE_MS)
        val (found, clockAhead) = try {
            begin(doubt)
            memory(people, told)
        } catch (e: Throwable) {
            // Whatever went wrong, and also when the person left the page: a scale that isn't told stays on "Err".
            withContext(NonCancellable) { thatIsAll(OmronAsk.giveUp()) }
            throw e
        }
        thatIsAll(OmronAsk.end())
        val battery = orNull { link.battery() }
        leave()
        return OmronRead(found, battery, clockAhead)
    }

    /** Gives what to blame if the memory doesn't open after all: null when the lock said a plain yes. */
    private suspend fun open(key: ByteArray): OmronError? {
        link.listen(OmronEar.FIRST)
        delay(SETTLE_MS)
        link.listen(OmronEar.LOCK)
        delay(SETTLE_MS)
        if (!isScale) {
            // Not to give it one: monitors open more surely after it.
            link.knock(OmronLock.mayIGiveAKey())
            lockSays(OmronLock.About.READY_FOR_A_KEY, 2_000)
        }
        val answer = tryToOpen(key)
        link.listen(OmronEar.LOCK, on = false)
        if (!isScale) link.listen(OmronEar.FIRST, on = false)
        val doubt = when {
            answer.code == 0 -> null
            answer.unknownKey -> OmronError(OmronTrouble.ANOTHER_KEY, "it doesn't know the key")
            answer.notPaired -> OmronError(OmronTrouble.NOT_PAIRED, "its link isn't encrypted")
            else -> OmronError(OmronTrouble.SILENT, "its lock said ${answer.code}")
        }
        if (isScale && answer.unknownKey) throw doubt!!
        return doubt
    }

    private suspend fun tryToOpen(key: ByteArray): OmronLock.Answer {
        var confirmed = true
        var unpaired = 0
        while (true) {
            link.knock(OmronLock.open(key), confirmed)
            val answer = lockSays(OmronLock.About.OPEN, LOCK_MS)
            when {
                answer == null && !confirmed -> throw OmronError(OmronTrouble.SILENT, "no answer to the key")
                answer == null -> confirmed = false
                answer.notPaired && ++unpaired < 5 -> delay(1_000)
                else -> return answer
            }
        }
    }

    private suspend fun lockSays(about: OmronLock.About, wait: Long): OmronLock.Answer? = withTimeoutOrNull(wait) {
        var answer: OmronLock.Answer?
        do {
            val heard = hear()
            answer = if (heard.ear == OmronEar.LOCK) OmronLock.answer(heard.bytes) else null
        } while (answer?.about != about)
        answer
    }

    private suspend fun begin(doubt: OmronError?) {
        val begun = try {
            ask(OmronAsk.begin(), "the beginning", tries = if (doubt == null) TRIES else 1) { it as? OmronAnswer.Begun }
        } catch (e: OmronError) {
            throw if (e.trouble == OmronTrouble.SILENT && doubt != null) doubt else e
        }
        if (begun.code != 0) throw doubt ?: OmronError(OmronTrouble.SILENT, "it won't begin (${begun.code})")
    }

    private suspend fun memory(people: Collection<Int>, told: (done: Int, of: Int) -> Unit): Pair<Map<Int, OmronFound>, Duration?> {
        val shelves = read(model.index)?.let(model::shelves)
        val clockAhead = model.clock?.let { read(it) }?.let(model::time)?.let { Duration.between(now(), it) }
        val blocks = people.associateWith { person -> shelves?.get(person).let { shelf -> model.blocks(person, shelf?.holds ?: model.kept) } }
        val of = blocks.values.sumOf { it.size }
        var done = 0
        told(done, of)
        val found = blocks.mapValues { (person, theirs) ->
            val places = mutableListOf<ByteArray?>()
            for ((i, block) in theirs.withIndex()) {
                val bytes = read(block)
                done++
                if (bytes == null && i == 0) {
                    // Nobody is registered there.
                    done += theirs.size - 1
                    break
                }
                repeat(block.size / model.recordSize) { places += bytes?.copyOfRange(it * model.recordSize, (it + 1) * model.recordSize) }
                told(done, of)
            }
            model.find(shelves?.get(person), places)
        }
        told(of, of)
        return found to clockAhead
    }

    /** Null when the device won't tell what is there. */
    private suspend fun read(block: OmronBlock): ByteArray? {
        val answer = ask(OmronAsk.read(block), "a question about %04x".format(block.address)) { answer ->
            answer.takeIf { it is OmronAnswer.Memory && it.address == block.address && it.bytes.size == block.size || it is OmronAnswer.Refused && it.address == block.address }
        }
        return (answer as? OmronAnswer.Memory)?.bytes
    }

    /** Asks until the answer that is [wanted] comes. One that comes late for the question before isn't it. */
    private suspend fun <T : Any> ask(message: ByteArray, what: String, tries: Int = TRIES, wanted: (OmronAnswer) -> T?): T {
        repeat(tries) { attempt ->
            if (attempt > 0) delay(BACKOFF_MS)
            link.ask(message)
            withTimeoutOrNull(ANSWER_MS) { next(wanted) }?.let { return it }
        }
        throw OmronError(OmronTrouble.SILENT, "no answer to $what")
    }

    private suspend fun <T : Any> next(wanted: (OmronAnswer) -> T?): T {
        while (true) {
            val heard = hear()
            if (heard.ear == OmronEar.LOCK) continue
            val answer = pieces.add(heard.ear.ordinal, heard.bytes)?.let(OmronAnswer::of) ?: continue
            wanted(answer)?.let { return it }
            if (answer is OmronAnswer.Ended) throw OmronError(OmronTrouble.SILENT, "it doesn't take what was asked (${answer.code})")
        }
    }

    private suspend fun hear(): OmronHeard = link.heard.receiveCatching().getOrNull() ?: throw OmronError(OmronTrouble.LOST, "it went away")

    /** What was read is here by now, so an end that isn't answered takes nothing from it. */
    private suspend fun thatIsAll(message: ByteArray) {
        if (link.up) orNull { ask(message, "the end", tries = 1) { it as? OmronAnswer.Ended } }
    }

    private suspend fun leave() {
        if (isScale) {
            // The official app says nothing more, and the scale hangs up by itself.
            withTimeoutOrNull(HANG_UP_MS) { link.heard.consumeEach { } }
        } else {
            orNull { MEMORY.reversed().forEach { link.listen(it, on = false) } }
        }
    }

    private suspend fun <T> orNull(what: suspend () -> T): T? = try {
        what()
    } catch (_: OmronError) {
        null
    }

    private companion object {
        val MEMORY = listOf(OmronEar.FIRST, OmronEar.SECOND, OmronEar.THIRD, OmronEar.FOURTH)
        const val TRIES = 4

        /** Between the app asking to be spoken to and the first thing that it says. */
        const val SETTLE_MS = 750L
        const val LOCK_MS = 5_000L
        const val ANSWER_MS = 5_000L
        const val BACKOFF_MS = 250L
        const val HANG_UP_MS = 5_000L
    }
}
