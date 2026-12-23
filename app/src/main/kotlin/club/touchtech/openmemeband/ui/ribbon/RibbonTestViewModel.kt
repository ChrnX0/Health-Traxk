package club.touchtech.openmemeband.ui.ribbon

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.minutes
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.health.stages
import club.touchtech.openmemeband.health.workoutsIn
import club.touchtech.openmemeband.protocol.activity.DayRibbon
import club.touchtech.openmemeband.protocol.activity.LocalDayWindow
import club.touchtech.openmemeband.protocol.activity.RibbonTrial
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How dense the readings are, without any health value: what tells whether the ribbon can work for someone. */
data class ReadingDensity(val coveragePercent: Int, val minutesWithHrPercent: Int, val minutesWithEnergyPercent: Int)

/**
 * The ribbon against the plain list, on the user's own last days. Everything is read from this phone's
 * database and nothing is stored or sent.
 */
class RibbonTestViewModel(application: Application) : AndroidViewModel(application) {
    enum class Step { LOADING, INTRO, LOOKING, ASKING, RESULT }

    data class State(
        val step: Step = Step.LOADING,
        val days: List<DayRibbon.Day> = emptyList(),
        /** Sport code by workout start. */
        val sports: Map<Long, Int> = emptyMap(),
        val density: ReadingDensity? = null,
        val rounds: List<RibbonTrial.Round> = emptyList(),
        val round: Int = 0,
        val question: Int = 0,
        val scores: Map<RibbonTrial.Format, RibbonTrial.Score> = emptyMap(),
        val preference: RibbonTrial.Format? = null,
    ) {
        val current: RibbonTrial.Round? get() = rounds.getOrNull(round)

        fun score(format: RibbonTrial.Format) = scores[format] ?: RibbonTrial.Score(0, 0)
    }

    private val store = application.features.health.store
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private var timer: Job? = null

    init {
        viewModelScope.launch { _state.value = withContext(Dispatchers.IO) { load() } }
    }

    private fun load(): State {
        val today = LocalDate.now(zone)
        val from = LocalDayWindow.bounds(today.minusDays(HISTORY_DAYS), zone).first
        val to = LocalDayWindow.bounds(today, zone).first
        val minutes = store.minutes(from, to)
        val readings = minutes.map { DayRibbon.Reading(it.time, it.hr, it.steps, it.activeKcal) }
        val nights = store.sleeps(from, to).map { s ->
            DayRibbon.Night(s.start, s.end, s.nap, store.stages(s.start).map { SleepSegment(it.start, it.end, it.stage) })
        }
        val workouts = store.workoutsIn(from, to)
        val spans = workouts.map { DayRibbon.Span(it.start, it.end) }
        val normal = DayRibbon.normal(readings, nights, spans, zone)
        val days = (1..TEST_DAYS).map { DayRibbon.build(today.minusDays(it), zone, readings, nights, spans, normal) }
        val recent = minutes.filter { it.time >= LocalDayWindow.bounds(today.minusDays(TEST_DAYS), zone).first }
        fun percent(count: Int) = (count * 100.0 / (TEST_DAYS * 1440)).toInt().coerceAtMost(100)
        return State(
            step = Step.INTRO,
            days = days,
            sports = workouts.associate { it.start to it.sport },
            density = ReadingDensity(
                coveragePercent = (days.map { it.coverage }.average() * 100).toInt(),
                minutesWithHrPercent = percent(recent.count { (it.hr ?: 0) > 0 }),
                minutesWithEnergyPercent = percent(recent.count { (it.energy ?: 0) > 0 }),
            ),
        )
    }

    fun start() {
        val rounds = RibbonTrial.rounds(_state.value.days, zone, Random.Default)
        _state.update { it.copy(rounds = rounds, round = 0, question = 0, scores = emptyMap(), preference = null) }
        if (rounds.isEmpty()) _state.update { it.copy(step = Step.RESULT) } else look()
    }

    /** With a screen reader five seconds are not a fair limit, so the screen offers a button instead. */
    var timed = true

    private fun look() {
        _state.update { it.copy(step = Step.LOOKING) }
        timer?.cancel()
        if (!timed) return
        timer = viewModelScope.launch {
            delay(LOOK_MILLIS)
            ask()
        }
    }

    fun ask() {
        timer?.cancel()
        _state.update { if (it.step == Step.LOOKING) it.copy(step = Step.ASKING) else it }
    }

    /** [answer] is null for "I couldn't tell", which counts as asked and not right. */
    fun answer(answer: Int?) {
        val now = _state.value
        val round = now.current ?: return
        val question = round.questions.getOrNull(now.question) ?: return
        val score = now.score(round.format)
        val scored = now.copy(
            scores = now.scores + (round.format to RibbonTrial.Score(score.right + if (answer == question.answer) 1 else 0, score.asked + 1)),
        )
        when {
            now.question + 1 < round.questions.size -> _state.value = scored.copy(question = now.question + 1)
            now.round + 1 < now.rounds.size -> {
                _state.value = scored.copy(round = now.round + 1, question = 0)
                look()
            }
            else -> _state.value = scored.copy(step = Step.RESULT)
        }
    }

    fun prefer(format: RibbonTrial.Format) = _state.update { it.copy(preference = format) }

    companion object {
        const val LOOK_MILLIS = 5_000L
        private const val TEST_DAYS = 14L
        private const val HISTORY_DAYS = 42L
    }
}
