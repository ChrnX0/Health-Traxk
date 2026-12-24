package club.touchtech.openmemeband.protocol.activity

import kotlin.math.roundToInt

/**
 * The stretches of time in which a day's steps, distance and calories are handed to another app: quarters of an hour, cut where
 * a session (a workout) begins and where it ends.
 *
 * Asked for a stretch of time, Android gives of each record the part that its time inside is worth. A quarter of an hour that is
 * half walk and half run would give half of the walk to the run. Times in Unix seconds.
 */
public object SessionStretches {
    private const val MINUTE = 60L

    /** What was counted in the minute that begins at [time]; null where nothing was said. */
    public data class Minute(val time: Long, val steps: Int?, val metres: Double?, val kcal: Double?)

    /** What was recorded as a whole until [end]. Null for what it doesn't say: then its minutes tell. */
    public data class Session(val start: Long, val end: Long, val steps: Int? = null, val metres: Double? = null, val kcal: Double? = null)

    /** [kcalTold]: the calories are part of what a session says of itself, not what the minutes add up to. */
    public data class Stretch(val start: Long, val end: Long, val steps: Int, val metres: Double, val kcal: Double, val kcalTold: Boolean)

    /** An amount, and for how many seconds it is known. */
    private class Tally {
        var sum = 0.0
        var seconds = 0L

        fun add(perMinute: Double?, seconds: Long) {
            sum += (perMinute ?: return) * seconds / MINUTE
            this.seconds += seconds
        }
    }

    private class Piece(val start: Long, val end: Long, val session: Session?) {
        val seconds = end - start
        val metres = Tally()
        val kcal = Tally()
        var steps = 0

        /** For how many seconds the steps are known. */
        var counted = 0L

        fun add(m: Minute, seconds: Long, steps: Int) {
            metres.add(m.metres, seconds)
            kcal.add(m.kcal, seconds)
            this.steps += steps
            if (m.steps != null) counted += seconds
        }
    }

    /**
     * [minutes] (oldest first) in quarters of an hour, or of another [length], cut at each of [sessions]; oldest first. No step is
     * lost or made up: they add up to those of the minutes, but for a session that has minutes missing and knows of more. The
     * distance and the calories of a session add up to what it says, whatever its minutes do.
     */
    public fun split(minutes: List<Minute>, sessions: List<Session>, length: Long = 900): List<Stretch> {
        val apart = apart(sessions)
        val pieces = sortedMapOf<Long, Piece>()
        /** The piece of time that has [at] in it. */
        fun piece(at: Long): Piece {
            val slot = Math.floorDiv(at, length) * length
            val session = apart.lastOrNull { it.start <= at }?.takeIf { it.end > at }
            val from = maxOf(slot, session?.start ?: apart.lastOrNull { it.end <= at }?.end ?: slot)
            return pieces.getOrPut(from) { Piece(from, minOf(slot + length, session?.end ?: apart.firstOrNull { it.start > at }?.start ?: Long.MAX_VALUE), session) }
        }

        /** How many steps of each minute sessions have. */
        val taken = HashMap<Long, Int>()
        for (s in apart) {
            val own = generateSequence(piece(s.start)) { if (it.end < s.end) piece(it.end) else null }.toList()
            val touched = minutes.touching(s.start, s.end)
            val steps = stepsOf(s, touched, taken)
            touched.forEachIndexed { i, m ->
                piece(maxOf(m.time, s.start)).add(m, m.seconds(s.start, s.end), steps[i])
                taken[m.time] = (taken[m.time] ?: 0) + steps[i]
            }
            val bare = own.sumOf { it.seconds - it.counted }
            val more = (s.steps ?: 0) - steps.sum()
            if (bare > 0 && more > 0) rounded(own.map { more.toDouble() * (it.seconds - it.counted) / bare }).forEachIndexed { i, n -> own[i].steps += n }
            s.metres?.let { fit(it, own) { p -> p.metres } }
            s.kcal?.let { fit(it, own) { p -> p.kcal } }
        }
        for (m in minutes) {
            val inside = apart.filter { it.start < m.time + MINUTE && it.end > m.time }
            val outside = ArrayList<Pair<Long, Long>>()
            var from = m.time
            inside.forEach {
                if (it.start > from) outside += from to it.start
                from = maxOf(from, it.end)
            }
            if (from < m.time + MINUTE) outside += from to m.time + MINUTE
            val left = (m.steps ?: 0) - (taken[m.time] ?: 0)
            if (outside.isEmpty()) piece(m.time + MINUTE - 1).steps += left
            val shares = rounded(outside.map { (a, b) -> left.toDouble() * (b - a) / outside.sumOf { (c, d) -> d - c } })
            outside.forEachIndexed { i, (a, b) -> piece(a).add(m, b - a, shares[i]) }
        }
        return pieces.values.map { Stretch(it.start, it.end, it.steps, it.metres.sum, it.kcal.sum, it.session?.kcal != null) }
    }

    /**
     * What to multiply the calories of a [day] by, in its stretches no session tells of, for the day to add up to [shown], its figure
     * here. The band rounds every minute up, so they add up to more. Never above 1: nobody knows when what is missing from
     * the minutes was burnt.
     */
    public fun kcalShare(shown: Double, day: List<Stretch>): Double {
        val (sessions, others) = day.partition { it.kcalTold }
        val told = sessions.sumOf { it.kcal }
        val rest = others.sumOf { it.kcal }
        return when {
            rest <= 0 -> 1.0
            shown > told -> ((shown - told) / rest).coerceAtMost(1.0)
            // A day that can't hold its sessions is one the band hasn't added up yet.
            else -> (shown / (told + rest)).coerceAtMost(1.0)
        }
    }

    /** In order and none over another: where two share time the later one begins where the first ends, and only its minutes tell of it. */
    private fun apart(sessions: List<Session>): List<Session> {
        val out = ArrayList<Session>()
        for (s in sessions.sortedWith(compareBy({ it.start }, { it.end }))) {
            val after = out.lastOrNull()?.end ?: s.start
            when {
                s.end <= maxOf(s.start, after) -> Unit
                s.start >= after -> out += s
                else -> out += Session(after, s.end)
            }
        }
        return out
    }

    /**
     * How many steps of each of [touched], the minutes it shares time with, are of [s]. All of them where it has the whole minute. The
     * first and the last it can share with something else: its own count says how much, or without one the time does. [taken] is
     * what the sessions before it have.
     */
    private fun stepsOf(s: Session, touched: List<Minute>, taken: Map<Long, Int>): List<Int> {
        val shared = touched.filter { it.seconds(s.start, s.end) < MINUTE }
        val free = shared.map { (it.steps ?: 0) - (taken[it.time] ?: 0) }
        val byTime = shared.mapIndexed { i, m -> minOf((m.steps ?: 0).toDouble() * m.seconds(s.start, s.end) / MINUTE, free[i].toDouble()) }
        val sure = touched.sumOf { it.steps ?: 0 } - shared.sumOf { it.steps ?: 0 }
        val known = touched.sumOf { if (it.steps == null) 0L else it.seconds(s.start, s.end) }
        val due = byTime.sum()
        val own = s.steps?.takeIf { known == s.end - s.start }?.let { (it - sure).coerceIn(0, free.sum()) }
        val here = when {
            own == null -> byTime.map { it.roundToInt() }
            own <= due -> rounded(byTime.map { if (due > 0) it * own / due else 0.0 })
            else -> rounded(byTime.mapIndexed { i, x -> x + (free[i] - x) * (own - due) / (free.sum() - due) })
        }
        val ofShared = shared.indices.associate { shared[it].time to here[it] }
        return touched.map { ofShared[it.time] ?: it.steps ?: 0 }
    }

    /** Makes an amount of a session, in its [pieces], add up to [total]. What is missing goes where nothing is known, or else to each in proportion. */
    private fun fit(total: Double, pieces: List<Piece>, amount: (Piece) -> Tally) {
        val known = pieces.sumOf { amount(it).sum }
        val bare = pieces.sumOf { it.seconds - amount(it).seconds }
        pieces.forEach { p ->
            val a = amount(p)
            a.sum = when {
                total > known && bare > 0 -> a.sum + (total - known) * (p.seconds - a.seconds) / bare
                known > 0 -> a.sum * total / known
                else -> total * p.seconds / pieces.sumOf { it.seconds }
            }
        }
    }

    /** [parts] in whole numbers that add up to the whole number the parts do. */
    private fun rounded(parts: List<Double>): List<Int> {
        var sum = 0.0
        var given = 0
        return parts.map {
            sum += it
            (sum.roundToInt() - given).also { given += it }
        }
    }

    private fun Minute.seconds(from: Long, to: Long) = (minOf(time + MINUTE, to) - maxOf(time, from)).coerceAtLeast(0)

    /** The ones that share time with [from]..[to]. */
    private fun List<Minute>.touching(from: Long, to: Long): List<Minute> {
        fun first(at: Long) = binarySearchBy(at) { it.time }.let { if (it < 0) -it - 1 else it }
        return subList(first(from - MINUTE + 1), first(to))
    }
}
