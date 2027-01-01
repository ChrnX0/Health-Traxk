package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.ask.AskNumbers.PRESSURES
import club.touchtech.openmemeband.protocol.ask.Topics.key
import club.touchtech.openmemeband.protocol.ask.Understood.Why

/**
 * Makes questions of the words that [Cover] told apart: one, or as many as were asked in one breath, "passos e calorias de hoje". What they leave out of a
 * question that goes on from [before] is taken from there.
 *
 * Every chunk that says something is used by the rule that takes it. What no rule took is told back, so that nobody is answered something that they didn't ask
 * without knowing it.
 */
internal class Reading(private val cover: Cover, private val now: AskNow, private val before: Understood.Asked?) {
    fun understood(): Understood {
        val said = cover.chunks
        said.firstNotNullOfOrNull { it.the<Sense.No>() }?.let { return refused(it.why) }
        said.firstOrNull { it.the<Sense.Illness>() != null }?.let { chunk ->
            val illness = chunk.the<Sense.Illness>()!!
            // "Apneias desta noite" asks for the number, "tenho apneia?" for a doctor.
            if (!illness.measured || said.has(Cue.HAVE)) return refused(Why.DIAGNOSIS, illness.about?.let(About::Number))
            chunk.means(Sense.Thing(illness.about!!))
        }
        slashed(said)
        ranked(said)
        versus(said)
        val new = Rivals.of(said)
        val more = if (new == null) before?.rivals?.with(said) else null
        val rivals = new ?: more ?: before?.rivals?.after(said)
        val spoken = new?.rest ?: said
        val words = (if (more != null) before!!.words.map { it.at(it.from, old = true) } else before?.let { GoingOn(it.words, spoken, Calendar(now)).words() } ?: spoken).mapIndexed { i, chunk -> chunk.at(i) }
        val parts = Circumstances(words).parts()
        if (Topics.of(parts.main).any { topic -> topic.number?.let { AskNumbers[it].days } == AskNumbers.Days.NIGHT }) words.forEach { it.slept() }
        val phrases = Clauses(parts).phrases()
        val questions = ArrayList<Question>()
        val left = HashSet<Int>()
        val seen = HashSet<Int>()
        for (phrase in phrases) {
            if (questions.size == MOST) break
            val asking = Asking(phrase, now, known = cover.unknown.isEmpty())
            val read = asking.questions()
            if (read.isNotEmpty() && asking.byHour(read)) return refused(Why.HOUR, read.first().about, cover.unknown.map { cover.words[it].raw })
            questions += read.map { rivals?.held(it) ?: it }.filter { it !in questions }
            left += asking.left(read).map { it.from }
            seen += (phrase.parts.all + phrase.also.flatMap { it.all }).map { it.from }
        }
        val unknown = cover.unknown.map { it to cover.words[it].raw }
        // Only where nothing else was asked and every word was understood: "o que devo fazer para dormir melhor?" is a question about the sleep.
        if (questions.isEmpty()) return refused(if (said.has(Cue.GUIDE) && unknown.isEmpty()) Why.WHAT_TO_DO else Why.NOTHING, unknown = unknown.map { it.second })
        // What stands in no phrase did its part when they were cut, or else it was one too many.
        val lost = words.filter { !it.old && !it.used && if (it.from in seen) it.from in left else it.says }
        return Understood.Asked(questions, (unknown + lost.map { it.place to it.said }).sortedBy { it.first }.map { it.second }, cover.fixed, words, rivals)
    }

    /** 12/8 is a day, but beside the pressure, or where somebody asks how good it is, it is one. */
    private fun slashed(said: List<Chunk>) {
        for (chunk in said) {
            val value = chunk.values.firstOrNull { it.lower != null } ?: continue
            if (!chunk.time) continue
            val pressure = said.any { it.key in PRESSURES } || Topics.of(said).isEmpty() && said.has(Cue.NORMAL, Cue.GOOD, Cue.BAD, Cue.HIGH, Cue.LOW)
            chunk.means(if (pressure) value else chunk.the<Sense.Time>()!!)
        }
    }

    /** "Passos x sono" holds one against the other, and "quanto comi x gastei" asks for both, as all do that speak of a single day. */
    private fun versus(said: List<Chunk>) {
        val both = said.has(Cue.HOW_MUCH) || said.any { chunk -> chunk.period?.let { it.first == it.last } == true }
        for (chunk in said.filter { Cue.VERSUS in it }) {
            val left = Topics.of(said.filter { it.to <= chunk.from }).lastOrNull() ?: continue
            val right = Topics.of(said.filter { it.from >= chunk.to }).firstOrNull() ?: continue
            if (left.about != right.about) if (both) chunk.means(Cue.AND) else chunk.means(Cue.THAN, Cue.COMPARE)
        }
    }

    /** "A segunda melhor noite" is told by the best two. */
    private fun ranked(said: List<Chunk>) {
        val content = said.filterNot { it.filler }
        for ((i, chunk) in content.withIndex()) {
            val nth = chunk.the<Sense.Nth>() ?: continue
            if (content.drop(i + 1).take(2).has(*Cue.RANKING)) chunk.means(Sense.Value(nth.place.toDouble()))
        }
    }

    private val Chunk.says: Boolean get() = !filler && !any(Cue.AND, Cue.WITH, Cue.IF, Cue.HOW_MUCH, Cue.WHAT)

    private fun refused(why: Why, about: About? = null, unknown: List<String> = emptyList()) = Understood.Refused(why, about, unknown, cover.fixed)

    private companion object {
        /** Whoever asks for more at once gets the first of them, and is told what was left out. */
        const val MOST = 6
    }
}
