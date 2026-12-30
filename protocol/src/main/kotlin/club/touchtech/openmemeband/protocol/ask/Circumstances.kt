package club.touchtech.openmemeband.protocol.ask

import club.touchtech.openmemeband.protocol.ask.Topics.names
import club.touchtech.openmemeband.protocol.ask.Topics.night

/** What is asked, and under what circumstances, "durmo pior" and "quando bebo", or by the doing of what, where the [other] is a [cause]. With [causes] it is what does something that is looked for. */
internal class Parts(val main: List<Chunk>, val other: List<Chunk> = emptyList(), val there: Boolean = true, val cause: Boolean = false, val causes: Boolean = false) {
    val all: List<Chunk> get() = (main + other).sortedBy { it.from }

    fun with(main: List<Chunk> = this.main, other: List<Chunk> = this.other): Parts = Parts(main, other, there, cause, causes)
}

/** Tells what somebody asks for from the circumstances that they ask it under. */
internal class Circumstances(private val all: List<Chunk>) {
    private val content = all.filterNot { it.filler }

    fun parts(): Parts = causal() ?: condition() ?: beside() ?: compared() ?: Parts(all)

    private fun subjects(part: List<Chunk>): List<Chunk> = part.filter { it.names }.ifEmpty { part.filter { it.night } }

    /** One thing that changes another: "o álcool afeta meu sono", "o que melhora minha VFC", "relação entre passos e sono". */
    private fun causal(): Parts? {
        if (content.has(Cue.WHY, Cue.WHAT_AFFECTS)) return if (subjects(content).isEmpty()) null else Parts(all, causes = true)
        for (word in content) {
            val clear = word.any(Cue.AFFECTS, Cue.MAKES, Cue.AFFECTED_BY, Cue.RELATION, Cue.THE_MORE)
            if (!clear && !word.any(Cue.IMPROVES, Cue.WORSENS, Cue.UP, Cue.DOWN, Cue.CHANGES)) continue
            val left = all.filter { it.to <= word.from }
            val right = all.filter { it.from >= word.to }
            val sayers = subjects(left)
            val told = subjects(right)
            // "Minha VFC cai quando bebo" and "meu sono piorou e a VFC caiu" have no doer before the verb.
            if (!clear && (told.isEmpty() || right.takeWhile { it != told.first() }.let { between -> between.has(Cue.IF, Cue.WITH, Cue.WITHOUT, Cue.AFTER, Cue.AND, Cue.OR, Cue.THAN) || between.any { it.pause } || told.first().pause })) continue
            val asked = left.filterNot { it.filler }
            if (!clear && sayers.isEmpty() && !(asked.has(Cue.WHAT_DOES) && !word.any(Cue.CHANGES))) continue
            word.used = true
            if (sayers.isNotEmpty() && told.isNotEmpty()) {
                val (cause, outcome) = if (word.any(Cue.AFFECTED_BY, Cue.RELATION)) right to left else left to right
                return Parts(outcome, cause, there = !cause.has(Cue.NOT, Cue.WITHOUT), cause = true)
            }
            val side = if (told.isEmpty()) left else right
            val topics = Topics.of(side)
            // "O que afeta meu sono e minha VFC" asks for what does something, "qual o efeito do álcool no meu sono" says it.
            val doer = Cue.RELATION !in word && sayers.isEmpty() && asked.has(Cue.WHAT) && (topics.size < 2 || side.any { it.from > topics.first().from && it.from < topics.last().from && it.any(Cue.AND, Cue.OR) })
            if (topics.size > 1 && !doer) {
                val outcome = side.filter { it.from >= topics.last().from }
                return Parts(outcome, side - outcome.toSet(), there = !side.has(Cue.WITHOUT), cause = true)
            }
            if (topics.isEmpty()) return null
            val only = topics.first().about
            // "O que a bebida faz comigo".
            return if (only is About.Tag || only is About.Workouts && !doer) Parts(emptyList(), side, cause = true) else Parts(all, causes = true)
        }
        return null
    }

    private fun next(chunk: Chunk): Chunk? = content.firstOrNull { it.from >= chunk.to }

    /** Some days held against the others by what they had: "durmo pior quando bebo", "minha VFC nos dias sem treino". */
    private fun condition(): Parts? {
        val markers = content.filter { chunk -> chunk.any(Cue.IF, Cue.WITH, Cue.WITHOUT, Cue.AFTER) && !(chunk.the<Sense.Side>() != null && next(chunk)?.the<Sense.Clock>() != null) }
        val later = markers.firstOrNull { marker ->
            val said = content.filter { it.to <= marker.from }
            val rest = content.filter { it.from >= marker.to && !it.time }
            subjects(said).isNotEmpty() && rest.any { it.names || it.kind || it.the<Sense.Value>() != null || it.the<Sense.Clock>() != null } && !(content.has(Cue.COMPARE) && rest.none { it.names || it.kind })
        }
        if (later != null) {
            val rest = all.filter { it.from >= later.to }
            val own = rest.filter { !it.time && !it.any(Cue.AVERAGE, Cue.TOTAL, Cue.MEDIAN, Cue.HISTORY) && it.the<Sense.Per>() == null }
            val said = all.filter { it.to <= later.from }
            later.used = true
            if (later.any(Cue.IF, Cue.WITH) && later.unit == null && likeThis(said, own)) return Parts(all)
            if (Cue.IF in later && later.unit == null) {
                if (ofWorkouts(said, own)) return Parts(all)
                val asleep = own.filterNot { it.filler }
                if (asleep.isNotEmpty() && asleep.all { it.the<Sense.Act>()?.verb == Verb.SLEEP }) {
                    // "Meu batimento quando durmo" is that of the night, and nothing tells whether it is lower then than by day.
                    later.means(if (held) Cue.BY_DAY else Cue.AT_NIGHT)
                    asleep.forEach { it.means(Sense.Filler(it.tenses.firstOrNull())) }
                    return Parts(all)
                }
            }
            return Parts(said + (rest - own.toSet()), own, there = Cue.WITHOUT !in later && !own.has(Cue.NOT))
        }
        // "Quando durmo menos meu estresse aumenta?" has two subjects, "quando durmo menos?" asks for the days.
        val first = markers.firstOrNull()?.takeIf { it == content.first() } ?: return null
        if (content.has(Cue.LAST_TIME, Cue.FIRST_TIME)) return null
        val rest = all.filter { it.from >= first.to }
        val topics = Topics.of(rest)
        if (topics.size < 2) return null
        val main = rest.filter { it.from >= topics.last().from }
        val own = (rest - main.toSet()).filter { !it.time }
        first.used = true
        return Parts(main, own, there = Cue.WITHOUT !in first && !own.has(Cue.NOT))
    }

    /** Whether it asks for something of the workouts themselves, "quantas calorias gasto quando corro", and doesn't hold those days against the others. */
    private fun ofWorkouts(said: List<Chunk>, given: List<Chunk>): Boolean =
        !held && Topics.of(given).singleOrNull()?.about is About.Workouts && Topics.of(said).singleOrNull()?.let(Topics::ofWorkouts) == true

    /** Whether it says how each of the workouts was, "treinos com o batimento acima de 150", and nothing else of those days. */
    private fun likeThis(said: List<Chunk>, given: List<Chunk>): Boolean {
        val measured = given.any { chunk -> chunk.values.any { it.unit == null || it.unit in Topics.OF_A_WORKOUT } }
        return measured && Topics.of(said).singleOrNull()?.about is About.Workouts && given.none { chunk -> chunk.kind || chunk.names && Topics.figure(chunk) == null }
    }

    /** Whether some words hold one thing against another. */
    private val held: Boolean get() = content.has(Cue.MORE, Cue.LESS, Cue.BETTER, Cue.WORSE, Cue.LATER, Cue.EARLIER, Cue.UP, Cue.DOWN, Cue.IMPROVES, Cue.WORSENS, Cue.CHANGES, Cue.HIGH, Cue.LOW)

    /** The same without a word that says so: "durmo melhor em casa ou viajando?". */
    private fun beside(): Parts? {
        val topics = Topics.of(all)
        if (topics.firstOrNull()?.number == null || topics.drop(1).none { it.about is About.Tag }) return null
        val tag = topics.first { it.about is About.Tag }
        val between = content.filter { it.from > topics.first().from && it.to <= tag.from }
        if (between.any { it.any(Cue.AND, Cue.OR) } || tag.chunks.any { it.pause } || topics.indexOf(tag) != 1) return null
        val own = all.filter { it.from >= tag.from && !it.time && !it.kind }
        return Parts(all - own.toSet(), own)
    }

    /** "Compare meu sono e minha VFC". */
    private fun compared(): Parts? {
        if (!content.has(Cue.COMPARE) || content.count { it.time } > 1 || content.count { it.kind } > 1) return null
        val topics = Topics.of(all)
        val join = content.singleOrNull { it.any(Cue.AND, Cue.OR, Cue.WITH, Cue.THAN) } ?: return null
        if (topics.size != 2 || topics.any { it.about is About.Tag } || topics[0].from > join.from || topics[1].from < join.from) return null
        content.filter { it == join || Cue.COMPARE in it }.forEach { it.used = true }
        val other = all.filter { it.from < join.from && !it.time && !it.kind && Cue.COMPARE !in it }
        return Parts(all - other.toSet() - join, other)
    }
}
