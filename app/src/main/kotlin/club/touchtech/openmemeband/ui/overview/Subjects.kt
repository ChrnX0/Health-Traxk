package club.touchtech.openmemeband.ui.overview

import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.ui.theme.SubjectPalette
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * What the Health tab shows one at a time. All of them are drawn with the same pieces, one for each of the 28 days, which go to another place as one goes from
 * subject to subject: a day keeps being the same object, and the eye can follow it.
 */
internal enum class Subject(@param:StringRes val title: Int, @param:StringRes val hint: Int, val area: HealthArea?, val palette: SubjectPalette) {
    MONTH(R.string.month_title, R.string.month_hint, null, SubjectPalette.MONTH),
    SLEEP(R.string.ov_area_sleep, R.string.month_sleep_hint, HealthArea.SLEEP, SubjectPalette.SLEEP),
    HEART(R.string.ov_area_heart, R.string.month_heart_hint, HealthArea.HEART, SubjectPalette.HEART),
    MOVEMENT(R.string.ov_area_movement, R.string.month_move_hint, HealthArea.MOVEMENT, SubjectPalette.MOVEMENT),
    PRESSURE(R.string.month_pressure, R.string.month_pressure_hint, HealthArea.PRESSURE, SubjectPalette.PRESSURE),
    WEIGHT(R.string.month_weight, R.string.month_weight_hint, HealthArea.BODY, SubjectPalette.WEIGHT);

    /** Whether [day] has what this subject draws. */
    fun has(day: MonthDay): Boolean = when (this) {
        MONTH -> day.recovery != null || day.slept != null || day.heart != null
        SLEEP -> day.bed != null && day.wake != null
        HEART -> day.heart != null
        MOVEMENT -> day.active != null || day.strength
        PRESSURE -> day.systolic != null && day.diastolic != null
        WEIGHT -> day.weight != null
    }

    fun off(day: MonthDay): Boolean = when (this) {
        MONTH -> day.off
        SLEEP -> day.sleepOff
        HEART -> day.heartOff
        PRESSURE -> day.pressureAlarm
        MOVEMENT, WEIGHT -> false
    }

    /**
     * The day to look at first: the last one outside the usual, and where nothing says what is usual the one that the page is about, which is the most active
     * day or the last measurement.
     */
    fun first(month: List<MonthDay>): Int = when (this) {
        MOVEMENT -> month.indices.filter { month[it].active != null }.maxByOrNull { month[it].active!! } ?: month.indexOfLast(::has)
        PRESSURE, WEIGHT -> month.indexOfLast(::has)
        else -> month.indexOfLast(::off).takeIf { it >= 0 } ?: month.indexOfLast(::has)
    }.coerceAtLeast(0)

    /** Whether its [first] day stands out though nothing is outside the usual. */
    val pointsAtFirst: Boolean get() = this == MOVEMENT || this == PRESSURE || this == WEIGHT
}

/** The subjects that have something to draw. The month itself is one as soon as any other is. */
internal fun subjectsOf(month: List<MonthDay>): List<Subject> {
    val own = Subject.entries.drop(1).filter { of -> month.any(of::has) }
    return if (own.isEmpty() && month.none(Subject.MONTH::has)) emptyList() else listOf(Subject.MONTH) + own
}

/** The parts of the health that have a page of their own among the subjects, and so need no row under the month. */
internal fun inMonth(month: List<MonthDay>): Set<HealthArea> = subjectsOf(month).mapNotNullTo(LinkedHashSet()) { it.area }

private fun <T> fluid(response: Float, damping: Float = 1f) = spring<T>(damping, (2 * Math.PI / response).let { it * it }.toFloat())

/** How far a throw goes on by itself, in seconds of its speed. */
private const val THROW_S = 0.16f

/** How long a day is on show while the month goes by. */
private const val FILM_MS = 105L
private const val FILM_STILL_MS = 450L
private const val FILM_END_MS = 700L

/**
 * Where the tab stands between its subjects, and the day under the finger. What moves starts from where it is, with the speed of the finger, so that it can be
 * caught on its way and sent back. With less motion ([still]) everything is at its end at once.
 */
@Stable
internal class Stage(val subjects: List<Subject>, start: Int, grown: Boolean, val still: Boolean, private val scope: CoroutineScope, read: Int? = null) {
    private val last = subjects.lastIndex
    val page = Animatable(start.toFloat())
    val at by derivedStateOf { page.value.roundToInt().coerceIn(0, last) }
    val subject: Subject get() = subjects[at]

    private var picked by mutableStateOf(read?.let { start to it })

    /** The day being read on the subject in sight, if any. */
    val day: Int? by derivedStateOf { picked?.takeIf { it.first == at }?.second }

    /** How much the day being read stands out, and where the finger is among the days: along them, and on the month by column and row. */
    val lit = Animatable(if (read != null) 1f else 0f)
    val along = Animatable((read ?: 0).toFloat())
    val column = Animatable(((read ?: 0) % 7).toFloat())
    val row = Animatable(((read ?: 0) / 7).toFloat())

    /** The jump of a day that was tapped. */
    val hop = Animatable(0f)

    /** The days come in one after another the first time. */
    val grown = Animatable(if (grown || still) 1f else 0f)

    private var pulled = 0f
    private var from = start
    private var film by mutableStateOf<Job?>(null)
    val playing: Boolean get() = film != null

    fun hold() {
        stop()
        pulled = page.value
        from = at
        scope.launch { page.stop() }
    }

    /** [by] of a page, one to one. Past the first and the last it gives way less and less. */
    fun pull(by: Float) {
        pulled += by
        val past = pulled - pulled.coerceIn(0f, last.toFloat())
        val there = pulled - past + past * 0.3f / (1f + abs(past))
        if (still) return
        scope.launch { page.snapTo(there) }
    }

    fun release(speed: Float) {
        val to = (pulled + speed * THROW_S).roundToInt().coerceIn(from - 1, from + 1).coerceIn(0, last)
        if (to != from) leave()
        go(to, if (still) 0f else speed)
    }

    fun go(to: Int, speed: Float = 0f) {
        scope.launch { if (still) page.snapTo(to.toFloat()) else page.animateTo(to.toFloat(), fluid(0.42f), speed) }
    }

    /** To [subject], with [day] under the finger there. */
    fun go(subject: Subject, day: Int? = null) {
        stop()
        val to = subjects.indexOf(subject).takeIf { it >= 0 } ?: return
        if (to != at || day != null) leave()
        go(to)
        if (day != null) show(day, to)
    }

    fun show(day: Int, on: Int = at) {
        picked = on to day
        val near = lit.value < 0.05f || still
        scope.launch { if (still) lit.snapTo(1f) else lit.animateTo(1f, fluid(0.28f)) }
        listOf(along to day.toFloat(), column to (day % 7).toFloat(), row to (day / 7).toFloat()).forEach { (axis, to) ->
            scope.launch { if (near) axis.snapTo(to) else axis.animateTo(to, fluid(0.16f)) }
        }
    }

    fun jump() {
        if (still) return
        scope.launch { hop.animateTo(0f, spring(0.32f, 420f), initialVelocity = 22f) }
    }

    fun leave() {
        picked = null
        scope.launch { if (still) lit.snapTo(0f) else lit.animateTo(0f, fluid(0.28f)) }
    }

    fun stop() {
        film?.cancel()
        film = null
    }

    /** The month goes by, day after day, and stands still again. Anything that is touched meanwhile ends it. */
    fun play(month: List<MonthDay>) {
        if (playing) {
            stop()
            leave()
            return
        }
        film = scope.launch {
            month.indices.filter { subject.has(month[it]) }.forEach {
                show(it)
                delay(if (still) FILM_STILL_MS else FILM_MS)
            }
            delay(FILM_END_MS)
            leave()
            film = null
        }
    }

    suspend fun grow() {
        if (grown.value < 1f) grown.animateTo(1f, fluid(1f))
    }
}
