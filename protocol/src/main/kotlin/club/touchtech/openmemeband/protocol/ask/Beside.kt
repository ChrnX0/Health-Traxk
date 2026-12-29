package club.touchtech.openmemeband.protocol.ask

/** What the words of a circumstance come to: days of a kind, or another number that goes along. */
internal class Beside private constructor(val which: Which?, val other: About?) {
    companion object {
        /** Nights with the CPAP, and those that began late, by the keys that the habits have. */
        const val CPAP = "auto_cpap"
        private const val LATE_BED = "auto_late_bed"

        fun of(parts: Parts): Beside? {
            val (part, there) = parts.other to parts.there
            val topic = Topics.of(part).firstOrNull()
            part.filter { it.any(Cue.NOT, Cue.WITHOUT) }.forEach { it.used = true }
            val about = topic?.use()?.about ?: Topics.guess(part) ?: return part.firstOrNull { it.kind }?.let { chunk ->
                chunk.used = true
                Beside(chunk.the<Sense.Days>()!!.which, null)
            }
            part.filter { chunk -> chunk.unit?.let { Topics.fits(about, it) } == true }.forEach { it.used = true }
            return when (about) {
                is About.Tag -> {
                    // "Em casa ou viajando" names the same days twice.
                    part.filter { Cue.OR in it }.forEach { it.used = true }
                    Beside(Which.Tag(about.key, there == about.there), null)
                }
                is About.Workouts -> Beside(Which.Workouts(about.sport, there), null)
                is About.Number -> number(about, part, there, parts.cause)
                else -> null
            }
        }

        private fun number(about: About.Number, part: List<Chunk>, there: Boolean, cause: Boolean): Beside {
            val limits = Limits(part, about)
            val value = limits.value()
            if (value == null && about.key == "cpap_use" && !part.has(Cue.MORE, Cue.LESS)) return Beside(Which.Tag(CPAP, there), null)
            if (value == null && about.key == "bedtime" && part.take(Cue.LATE) != null) return Beside(Which.Tag(LATE_BED, there), null)
            // "Quando estou estressado" is when there is much of it, and "o estresse atrapalha" speaks of all there is.
            val limit = value ?: limits.word() ?: if (about.key == "stress" && !cause && !part.has(Cue.MORE, Cue.LESS)) Limit.Word.HIGH else null
            if (limit != null) return Beside(Which.Number(if (part.has(Cue.AVERAGE)) about.key else Limits.peak(about.key, limit), if (there) limit else Limits.not(limit) ?: limit), null)
            part.filter { it.any(*Cue.COMPARATIVES) }.forEach { it.used = true }
            return Beside(null, about)
        }
    }
}
