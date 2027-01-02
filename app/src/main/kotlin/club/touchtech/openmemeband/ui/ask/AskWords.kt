package club.touchtech.openmemeband.ui.ask

import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.DayKind
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.ask.About
import club.touchtech.openmemeband.protocol.ask.Amount
import club.touchtech.openmemeband.protocol.ask.countsNights
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.protocol.ask.Answer
import club.touchtech.openmemeband.protocol.ask.Figure
import club.touchtech.openmemeband.protocol.ask.Limit
import club.touchtech.openmemeband.protocol.ask.Question
import club.touchtech.openmemeband.protocol.ask.Row
import club.touchtech.openmemeband.protocol.ask.Said
import club.touchtech.openmemeband.protocol.ask.Side
import club.touchtech.openmemeband.protocol.ask.Span
import club.touchtech.openmemeband.protocol.ask.Sports
import club.touchtech.openmemeband.protocol.ask.Want
import club.touchtech.openmemeband.protocol.ask.Which
import club.touchtech.openmemeband.protocol.ask.askNumber
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.discovery.TwoMeasures
import club.touchtech.openmemeband.protocol.overview.NumberKind
import club.touchtech.openmemeband.ui.discoveries.factorName
import club.touchtech.openmemeband.ui.overview.amountText
import club.touchtech.openmemeband.ui.overview.listed
import club.touchtech.openmemeband.ui.overview.numberName
import club.touchtech.openmemeband.ui.overview.numberText
import club.touchtech.openmemeband.ui.settings.otherAppName
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.dateRange
import club.touchtech.openmemeband.ui.today.shortDate
import club.touchtech.openmemeband.ui.trends.hm
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** An answer in the words of the page. [headline] is the figure or the word that answers, [label] what it is of. */
internal class Told(
    val headline: String?,
    val label: String? = null,
    val lines: List<String> = emptyList(),
    val rows: List<Pair<String, String>> = emptyList(),
)

/** The names of the person's sports, by the key that the answers tell them by. */
internal typealias SportNames = Map<String, Int>

/** The numbers that the other pages of the app have no name for. */
private val OWN_NAMES = mapOf(
    "light" to R.string.ask_k_light, "wakeups" to R.string.ask_k_wakeups, "wake" to R.string.ask_k_wake, "sleep_hr" to R.string.ask_k_sleep_hr,
    "naps" to R.string.ask_k_naps,
    "hr_min" to R.string.ask_k_hr_min, "hr_max" to R.string.ask_k_hr_max, "pressure" to R.string.ask_k_pressure, "bmi" to R.string.ask_k_bmi,
    "visceral" to R.string.ask_k_visceral, "muscle" to R.string.ask_k_muscle,
)

private val FAMILY_NAMES = mapOf(
    Sports.RUN to R.string.ask_run, Sports.WALK to R.string.ask_walk, Sports.TREADMILL to R.string.ask_treadmill, Sports.TRAIL_RUN to R.string.ask_trail,
    Sports.RIDE to R.string.ask_ride, Sports.INDOOR_RIDE to R.string.ask_indoor_ride, Sports.SWIM to R.string.ask_swim, Sports.HIKE to R.string.ask_hike,
    Sports.STRENGTH to R.string.ask_strength, Sports.FOOTBALL to R.string.ask_football, Sports.YOGA to R.string.ask_yoga,
)

internal val HABIT_NAMES = mapOf(
    "auto_workout" to R.string.ask_h_workout, "auto_walk" to R.string.ask_h_walking, "late_workout" to R.string.ask_h_late, "nap" to R.string.ask_h_nap,
    "auto_steps" to R.string.ask_h_steps, "auto_stress" to R.string.ask_h_stress, "auto_late_bed" to R.string.ask_h_bed, "auto_cpap" to R.string.ask_h_cpap,
    "auto_alarm" to R.string.ask_h_alarm, "auto_reminder" to R.string.ask_h_reminder,
    "intake_late_meal" to R.string.intake_late_meal,
    "rested" to R.string.ask_h_rested,
)

@Composable
internal fun keyName(key: String, inside: Boolean = false): String =
    OWN_NAMES[key]?.let { stringResource(it) }?.let { if (inside && key != "bmi") it.replaceFirstChar(Char::lowercase) else it }
        ?: numberName(askNumber(key), inside)

@Composable
private fun sportName(sport: String?, sports: SportNames): String =
    stringResource(FAMILY_NAMES[sport] ?: sports[sport] ?: R.string.ask_workouts)

@Composable
private fun tagName(key: String): String = HABIT_NAMES[key]?.let { stringResource(it) } ?: factorName(key, inside = true)

/** The phone's language, read so that the page is written again when it changes. */
@Composable
private fun locale(): Locale = LocalConfiguration.current.locales[0]

/** What a workout's [figure] is written as. */
@Composable
private fun figureText(figure: Figure, value: Double): String = when (figure) {
    Figure.TIME -> hm((value).roundToInt())
    // A number keeps its unit on its line.
    Figure.DISTANCE, Figure.LENGTH -> "%.2f\u00a0km".format(locale(), value / 1000)
    Figure.ENERGY -> "${value.roundToInt()}\u00a0kcal"
    Figure.PACE -> "${value.roundToInt() / 60}:%02d\u00a0/km".format(value.roundToInt() % 60)
    Figure.HEART, Figure.PEAK -> stringResource(R.string.sleep_bpm, value.roundToInt())
    Figure.CLIMB -> "${value.roundToInt()}\u00a0m"
    Figure.LOAD -> "${value.roundToInt()}"
}

/** A value of what was asked about. */
@Composable
private fun value(about: About, amount: Amount): String = when (about) {
    is About.Number -> {
        val kind = askNumber(about.key)
        when (about.key) {
            "pressure" -> stringResource(R.string.ov_u_mmhg, "${amount.value.roundToInt()}/${amount.lower?.roundToInt() ?: "?"}")
            "wake" -> numberText(askNumber("bedtime"), amount.value)
            "light", "naps" -> hm(amount.value.roundToInt())
            "wakeups" -> plain(amount.value)
            "sleep_hr", "hr_min", "hr_max" -> stringResource(R.string.sleep_bpm, amount.value.roundToInt())
            "bmi", "visceral" -> plain(amount.value)
            "muscle" -> "${plain(amount.value)}%"
            "sleep" -> hm(amount.value.roundToInt())
            else -> numberText(kind, amount.value)
        }
    }
    is About.Workouts -> about.figure?.let { figureText(it, amount.value) } ?: plain(amount.value)
    else -> plain(amount.value)
}

/** How far apart two values are, without a sign. */
@Composable
private fun apart(about: About, amount: Amount): String {
    val by = Amount(abs(amount.value), amount.lower?.let(::abs))
    return when {
        about is About.Number && about.key !in OWN_NAMES && about.key != "sleep" -> amountText(askNumber(about.key), by.value)
        // A difference in the time of waking is a length, not an hour of the day.
        about is About.Number && (about.key == "wake" || about.key == "sleep") -> hm(by.value.roundToInt())
        else -> value(about, by)
    }
}

@Composable
private fun plain(value: Double): String =
    if (abs(value - value.roundToInt()) < 0.05) value.roundToInt().toString() else "%.1f".format(locale(), value)

/** True while what is being written must carry no date: the text that goes to an AI, unless the person asks for the dates to go. */
internal val LocalDateless = compositionLocalOf { false }

@Composable
private fun day(epochDay: Long): String {
    if (!LocalDateless.current) return shortDate(LocalDate.ofEpochDay(epochDay))
    // How long ago instead of when: the order and the distances stay, the calendar doesn't.
    val ago = (currentDate().toEpochDay() - epochDay).toInt()
    return if (ago == 0) stringResource(R.string.ask_ai_today) else pluralStringResource(R.plurals.ask_ai_days_ago, ago, ago)
}

@Composable
private fun span(span: Span): String = when (val first = span.first) {
    null -> stringResource(R.string.ask_until, day(span.last.toEpochDay()))
    span.last -> day(first.toEpochDay())
    else -> between(first.toEpochDay(), span.last.toEpochDay())
}

@Composable
private fun between(first: Long, last: Long): String =
    if (LocalDateless.current) stringResource(R.string.ask_ai_between, day(first), day(last)) else dateRange(LocalDate.ofEpochDay(first), LocalDate.ofEpochDay(last))

@Composable
private fun limit(about: About, limit: Limit): String = when (limit) {
    is Limit.Value -> {
        val of = limit.figure?.let { About.Workouts(figure = it) } ?: about
        val one = value(of, Amount(limit.value, limit.lower))
        when (limit.than) {
            Limit.Than.MORE -> stringResource(R.string.ask_more_than, one)
            Limit.Than.AT_LEAST -> stringResource(R.string.ask_at_least, one)
            Limit.Than.LESS -> stringResource(R.string.ask_less_than, one)
            Limit.Than.AT_MOST -> stringResource(R.string.ask_at_most, one)
            Limit.Than.BETWEEN -> stringResource(R.string.ask_between, one, value(of, Amount(limit.to ?: limit.value, limit.lowerTo)))
        }
    }
    is Limit.Word -> stringResource(
        when (limit) {
            Limit.Word.HIGH -> R.string.ask_high
            Limit.Word.LOW -> R.string.ask_low
            Limit.Word.GOOD -> R.string.ask_good
            Limit.Word.BAD -> R.string.ask_bad
            Limit.Word.GOAL -> R.string.ask_to_goal
            Limit.Word.NO_GOAL -> R.string.ask_under_goal
        },
    )
}

@Composable
private fun which(which: Which, sports: SportNames): String = when (which) {
    is Which.Weekdays -> when {
        which.weekend -> stringResource(R.string.ask_weekend)
        which.week -> stringResource(R.string.ask_weekdays)
        else -> listed(which.days.sorted().map { it.getDisplayName(TextStyle.FULL, locale()) })
    }
    is Which.Kind -> stringResource(if (which.kind == DayKind.WORK) R.string.ask_work else R.string.ask_off)
    Which.Holiday -> stringResource(R.string.ask_holiday)
    is Which.Tag -> stringResource(if (which.there) R.string.ask_with else R.string.ask_without, tagName(which.key))
    is Which.Workouts -> stringResource(if (which.there) R.string.ask_with else R.string.ask_without, sportName(which.sport, sports))
    is Which.Part -> stringResource(if (which.part == HomePressure.Part.MORNING) R.string.ask_morning else R.string.ask_night)
    is Which.Number -> "${keyName(which.key, inside = true)} ${limit(About.Number(which.key), which.limit)}"
}

@Composable
private fun subject(about: About, sports: SportNames): String = when (about) {
    is About.Number -> keyName(about.key)
    is About.Workouts -> sportName(about.sport, sports)
    is About.Tag -> tagName(about.key)
    About.Goals -> stringResource(R.string.ask_goals)
    About.Everything -> stringResource(R.string.ask_everything)
}

@StringRes
private fun wanted(want: Want): Int? = when (want) {
    Want.AMOUNT, Want.HOW -> null
    Want.AVERAGE -> R.string.ask_w_average
    Want.TOTAL -> R.string.ask_w_total
    Want.MEDIAN -> R.string.ask_w_median
    Want.SPREAD -> R.string.ask_w_spread
    Want.USUAL -> R.string.ask_w_usual
    Want.NEED -> R.string.ask_w_need
    Want.LEFT -> R.string.ask_w_left
    Want.TREND -> R.string.ask_w_trend
    Want.CHANGE -> R.string.ask_w_change
    Want.AGAINST -> null
    Want.MOST -> R.string.ask_w_most
    Want.LEAST -> R.string.ask_w_least
    Want.BEST -> R.string.ask_w_best
    Want.WORST -> R.string.ask_w_worst
    Want.DAYS -> R.string.ask_w_days
    Want.LAST -> R.string.ask_w_last
    Want.FIRST -> R.string.ask_w_first
    Want.RUN -> R.string.ask_w_run
    Want.EACH, Want.GROUPS -> R.string.ask_w_each
    Want.TOGETHER -> R.string.ask_w_together
    Want.CAUSES -> R.string.ask_w_causes
}

/** The question as it was answered, so that whoever asked sees at once when it was taken for another. */
@Composable
internal fun understood(question: Question, sports: SportNames): String {
    val parts = mutableListOf(subject(question.about, sports))
    question.other?.let { parts += subject(it, sports) }
    (question.about as? About.Workouts)?.figure?.let { parts += figureName(it) }
    wanted(question.want)?.let { parts += stringResource(it) }
    question.span?.let { parts += span(it) }
    question.than?.let { parts += stringResource(R.string.ask_against, span(it)) }
    question.only.forEach { parts += which(it, sports) }
    question.beside?.let { parts += which(it, sports) }
    question.limit?.let { parts += limit(question.about, it) }
    question.check?.let { parts += limit(question.about, it) + "?" }
    return stringResource(R.string.ask_understood, parts.joinToString("\u00a0· "))
}

@Composable
private fun figureName(figure: Figure): String = when (figure) {
    Figure.TIME -> keyName("exercise", inside = true)
    Figure.DISTANCE, Figure.LENGTH -> keyName("distance", inside = true)
    Figure.ENERGY -> keyName("active_kcal", inside = true)
    Figure.PACE -> "/km"
    Figure.HEART -> keyName("heart_rate", inside = true)
    Figure.PEAK -> keyName("hr_max", inside = true)
    Figure.CLIMB -> keyName("climb", inside = true)
    Figure.LOAD -> keyName("effort", inside = true)
}

/** What a row of a table is called. */
@Composable
private fun rowName(row: Row, sports: SportNames): String {
    val first = row.first
    val last = row.last
    return when {
        row.weekday != null -> row.weekday!!.getDisplayName(TextStyle.FULL, locale()).replaceFirstChar(Char::uppercase)
        row.part != null -> stringResource(if (row.part == HomePressure.Part.MORNING) R.string.ask_morning else R.string.ask_night)
        first != null && last != null && last != first -> between(first, last)
        first != null -> if (row.sport != null) "${day(first)}\u00a0· ${sportName(row.sport, sports)}" else day(first)
        row.sport != null -> sportName(row.sport, sports)
        else -> stringResource(R.string.ask_no_data)
    }
}

@Composable
private fun rows(about: About, rows: List<Row>, sports: SportNames): List<Pair<String, String>> = rows.map { rowName(it, sports) to value(about, it.amount) }

@Composable
private fun days(count: Int): String = count.toString()

/** What there is to say of [answer]. */
@Composable
internal fun told(answer: Answer, sports: SportNames): Told {
    val question = answer.question
    val about = question.about
    val check = answer.check
    val verdict = check?.let {
        stringResource(
            when {
                it.so == null -> R.string.ask_cannot_say
                it.so == true && it.open -> R.string.ask_so_far
                it.so == true -> R.string.ask_yes
                it.open -> R.string.ask_not_yet
                else -> R.string.ask_no
            },
        )
    }
    val told = when (val said = answer.said) {
        is Said.One -> {
            val lines = mutableListOf<String>()
            said.day?.let { lines += day(it) }
            said.lately?.let { lines += stringResource(R.string.ask_lately, value(about, Amount(it))) }
            said.share?.let { lines += stringResource(R.string.ask_share, "${(it * 100).roundToInt()}%") }
            said.times?.let { lines += stringResource(R.string.ask_times, days(it)) }
            said.normal?.let { normal ->
                val low = normal.low
                val high = normal.high
                if (low != null && high != null) {
                    lines += stringResource(if (normal.wide) R.string.ask_usual_wide else usual(normal.of), value(about, low), value(about, high))
                }
                normal.place?.let { lines += stringResource(place(it)) }
            }
            said.moved?.let { lines += moved(about, it) }
            val how = stringResource(
                when (said.how) {
                    Said.How.DAY -> R.string.ask_day
                    Said.How.AVERAGE -> R.string.ask_average
                    Said.How.TOTAL -> R.string.ask_total
                    Said.How.MEDIAN -> R.string.ask_median
                    Said.How.LATEST -> R.string.ask_latest
                    Said.How.COUNT -> R.string.ask_count
                    Said.How.HIGHEST -> R.string.ask_highest
                },
            )
            val figure = if (said.how == Said.How.COUNT) plain(said.amount.value) else value(about, said.amount)
            val also = said.also
            Told(if (also != null && about is About.Workouts) stringResource(R.string.ask_pair, figure, plain(also)) else figure, how, lines)
        }
        is Said.Normals -> Told(
            said.normals.firstOrNull()?.let { n -> n.low?.let { low -> n.high?.let { high -> "${value(about, low)}\u00a0– ${value(about, high)}" } } },
            stringResource(R.string.ask_w_usual),
            said.normals.mapNotNull { n ->
                val low = n.low
                val high = n.high
                if (low == null || high == null) null else stringResource(usual(n.of), value(about, low), value(about, high))
            }.drop(if (said.normals.size > 1) 0 else 1),
        )
        is Said.Spread -> Told(
            "${value(about, Amount(said.low))}\u00a0– ${value(about, Amount(said.high))}",
            stringResource(R.string.ask_w_spread),
            rows = rows(about, listOf(said.least, said.most), sports),
        )
        is Said.Trained -> {
            val lines = mutableListOf(hm(said.minutes.roundToInt()))
            said.metres?.let { lines += figureText(Figure.DISTANCE, it) }
            said.kcal?.let { lines += figureText(Figure.ENERGY, it) }
            said.lately?.let { lines += stringResource(R.string.ask_lately, days(it)) }
            Told(days(said.count), stringResource(R.string.ask_workouts), lines)
        }
        is Said.Two -> {
            // Where what lies between them is between what each has together, those are the two figures: an average of each beside it would not add up.
            @Composable
            fun of(side: Side, what: About): String {
                val total = side.total
                return when {
                    said.sums && total != null && side.amount != null -> value(what, Amount(total))
                    else -> side.amount?.let { value(what, it) } ?: total?.let { plain(it) } ?: stringResource(R.string.ask_no_data)
                }
            }
            val one = of(said.one, about)
            val other = of(said.other, question.other ?: about)
            val lines = mutableListOf<String>()
            val by = said.by
            if (by != null) {
                lines += when {
                    said.answer == Habits.Answer.ALIKE -> stringResource(R.string.ask_same, other)
                    said.answer == Habits.Answer.UNKNOWN -> stringResource(R.string.ask_cannot_say)
                    by.value >= 0 -> stringResource(R.string.ask_up, apart(about, by), other)
                    else -> stringResource(R.string.ask_down, apart(about, by), other)
                }
            }
            said.lately?.let { lines += moved(about, it) }
            Told(stringResource(R.string.ask_pair, one, other), lines = lines, rows = rows(about, said.parts, sports))
        }
        is Said.Rows -> {
            val lines = mutableListOf<String>()
            if (said.record) lines += stringResource(R.string.ask_record)
            said.former?.let { lines += stringResource(R.string.ask_former, value(about, it.amount) + "\u00a0· " + rowName(it, sports)) }
            val first = said.rows.firstOrNull()
            Told(
                first?.let { value(about, it.amount) }, first?.let { rowName(it, sports) }, lines,
                rows(about, said.rows.drop(1) + said.ends, sports),
            )
        }
        is Said.Count -> {
            val lines = mutableListOf<String>()
            if (said.untold > 0) lines += stringResource(R.string.ask_untold, days(said.untold))
            if (said.open) lines += stringResource(R.string.ask_open)
            said.lately?.let { (n, of) -> lines += stringResource(R.string.ask_lately, stringResource(R.string.ask_of_days, days(n), days(of))) }
            said.times?.let { lines += stringResource(R.string.ask_times, days(it)) }
            said.closest?.let { lines += stringResource(R.string.ask_closest, value(about, it.amount), rowName(it, sports)) }
            // Where nearly every day was so, the ones that were not say more than the list of those that were.
            if (said.list.isEmpty() && said.missed.isNotEmpty()) lines += stringResource(R.string.ask_missed)
            Told(stringResource(R.string.ask_of_days, days(said.days), days(said.of)), lines = lines, rows = rows(about, said.list.ifEmpty { said.missed }, sports))
        }
        is Said.When -> {
            val row = said.row
            if (row == null) {
                Told(stringResource(R.string.ask_never_so), lines = listOfNotNull(said.closest?.let { stringResource(R.string.ask_closest, value(about, it.amount), rowName(it, sports)) }))
            } else {
                Told(rowName(row, sports), lines = listOfNotNull(said.ago?.takeIf { it > 0 }?.let { stringResource(R.string.ask_ago, ago(it)) }, value(about, row.amount)))
            }
        }
        is Said.Streak -> {
            val lines = mutableListOf<String>()
            said.longest?.let { lines += stringResource(R.string.ask_streak_longest, plain(it.amount.value), rowName(it, sports)) }
            if (said.maybe != null) lines += stringResource(R.string.ask_streak_maybe)
            said.last?.let { lines += stringResource(R.string.ask_last_one, rowName(it, sports), plain(it.amount.value)) }
            Told(plain(said.now?.amount?.value ?: 0.0), stringResource(R.string.ask_streak_now), lines)
        }
        is Said.Goals -> Told(
            stringResource(R.string.ask_of_days, days(said.goals.count { it.met }), days(said.goals.size)), stringResource(R.string.ask_goals),
            rows = said.goals.map { goal ->
                val number = About.Number(goal.key)
                keyName(goal.key) to stringResource(R.string.ask_of_days, goal.has?.let { value(number, Amount(it)) } ?: stringResource(R.string.ask_no_data), value(number, Amount(goal.goal)))
            },
        )
        is Said.Left -> {
            val number = About.Number(said.goal.key)
            Told(value(number, Amount(said.by)), stringResource(R.string.ask_left), listOf(day(said.day)))
        }
        is Said.Need -> Told(
            hm(said.need.minutes), stringResource(R.string.ask_need),
            listOfNotNull(said.lately?.let { stringResource(R.string.ask_lately, hm(it.roundToInt())) }),
        )
        is Said.Together -> {
            val result = said.result
            val first = subject(about, sports)
            val beside = question.other ?: About.Number("sleep")
            val second = subject(beside, sports)
            when (result.kind) {
                TwoMeasures.Kind.TOO_FEW -> Told(stringResource(R.string.ask_too_few, days(result.days), days(TwoMeasures.MIN_DAYS)), lines = listOf("$first\u00a0· $second"))
                TwoMeasures.Kind.NONE -> Told(stringResource(R.string.ask_no), lines = listOf(stringResource(R.string.ask_together_no), "$first\u00a0· $second"))
                else -> {
                    val way = stringResource(if (result.kind == TwoMeasures.Kind.TOGETHER) R.string.ask_together_same else R.string.ask_together_opposite)
                    // What the two thirds hold is of what was asked about, told apart by the other one.
                    val rows = listOfNotNull(
                        result.whenHigh?.let { stringResource(R.string.ask_when_high, second) to value(about, Amount(it)) },
                        result.whenLow?.let { stringResource(R.string.ask_when_low, second) to value(about, Amount(it)) },
                    )
                    Told(stringResource(R.string.ask_yes), first, listOf(stringResource(R.string.ask_together_yes, way)), rows)
                }
            }
        }
        is Said.Causes -> Told(
            if (said.causes.isEmpty()) stringResource(R.string.ask_cause_none) else null,
            lines = said.causes.map {
                stringResource(R.string.ask_cause, which(it.which, sports), value(about, Amount(it.with)), value(about, Amount(it.without)), days(it.days))
            } + listOfNotNull(if (said.causes.isEmpty()) null else stringResource(R.string.ask_cause_note)),
        )
        // Each of them says what it would say by itself: a count of days, two sides or a record, not only one figure.
        is Said.Report -> Told(
            null,
            rows = said.numbers.mapNotNull { one ->
                val part = told(one, sports)
                val figure = part.headline ?: part.rows.firstOrNull()?.second ?: return@mapNotNull null
                // A record is told by what it is of, the way or the figure, and by its sport and day.
                // Week by week is rows too, but of one subject, which has to be named.
                val best = (one.said as? Said.Rows)?.takeIf { one.question.about is About.Workouts && one.question.want != Want.EACH }
                val of = if (best == null) {
                    listOfNotNull(subject(one.question.about, sports), part.label.takeIf { one.said is Said.Rows }).joinToString("\u00a0· ")
                } else {
                    val what = best.metres?.let { figureText(Figure.DISTANCE, it) } ?: (one.question.about as? About.Workouts)?.figure?.let { figureName(it) }
                    listOfNotNull(what, part.label).joinToString("\u00a0· ")
                }
                of to figure
            },
        )
        is Said.Health -> Told(null, lines = portraitLines(said.overview))
        is Said.Nothing -> Told(
            stringResource(
                when (said.why) {
                    Said.Nothing.Why.NEVER -> R.string.ask_never
                    Said.Nothing.Why.NOT_THEN -> R.string.ask_not_then
                    Said.Nothing.Why.NONE -> R.string.ask_none
                    Said.Nothing.Why.TOO_FEW -> R.string.ask_not_then
                    Said.Nothing.Why.NO_GOAL -> R.string.ask_no_goal
                    Said.Nothing.Why.NOT_OF_IT -> R.string.ask_not_of_it
                },
            ).let { if (said.why == Said.Nothing.Why.TOO_FEW) stringResource(R.string.ask_too_few, days(said.has), days(said.needs)) else it },
            lines = listOfNotNull(
                said.newest?.let { stringResource(R.string.ask_last_one, value(about, it.amount), rowName(it, sports)) },
                said.closest?.let { stringResource(R.string.ask_closest, value(about, it.amount), rowName(it, sports)) },
            ),
        )
    }
    // Where a yes or a no was asked for, that is the answer, and the figure says why.
    return if (verdict == null) told else Told(verdict, listOfNotNull(told.headline, told.label).joinToString(" "), told.lines, told.rows)
}

private fun usual(of: DayKind?): Int = when (of) {
    DayKind.WORK -> R.string.ask_usual_work
    DayKind.OFF -> R.string.ask_usual_off
    else -> R.string.ask_usual
}

private fun place(position: PersonalRange.Position): Int = when (position) {
    PersonalRange.Position.ABOVE -> R.string.ask_above
    PersonalRange.Position.BELOW -> R.string.ask_below
    PersonalRange.Position.WITHIN -> R.string.ask_within
}

@Composable
private fun moved(about: About, moved: Said.Moved): String {
    val than = moved.than?.let { span(it) } ?: stringResource(R.string.ask_before)
    return when {
        moved.answer == Habits.Answer.ALIKE -> stringResource(R.string.ask_same, than)
        moved.answer == Habits.Answer.UNKNOWN -> stringResource(R.string.ask_cannot_say)
        moved.by.value >= 0 -> stringResource(R.string.ask_up, apart(about, moved.by), than)
        else -> stringResource(R.string.ask_down, apart(about, moved.by), than)
    }
}

/** "3 dias", "2 semanas", in the phone's own words. */
private fun ago(days: Long): String = DateUtils.getRelativeTimeSpanString(0, days * DateUtils.DAY_IN_MILLIS, DateUtils.DAY_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()

/** Each day of an average or a total, for what leaves the phone: the chart shows them, and the words alone had only the result. */
@Composable
internal fun dayValues(answer: Answer): List<Pair<String, String>> {
    val said = answer.said as? Said.One ?: return emptyList()
    if (said.how != Said.How.AVERAGE && said.how != Said.How.TOTAL) return emptyList()
    if (answer.points.size < 2) return emptyList()
    return answer.points.map { point ->
        val name = if (point.to == point.from) day(point.from) else between(point.from, point.to)
        name to value(answer.question.about, Amount(point.value, point.second))
    }
}

/** Which days an answer was made from, and whose numbers. */
@Composable
internal fun basis(answer: Answer): List<String> {
    val basis = answer.basis ?: return emptyList()
    // "6 noites", "3 treinos": a bare number says nothing of what was counted.
    val unit = when {
        answer.question.about is About.Workouts -> R.plurals.count_workouts
        answer.question.about.countsNights -> R.plurals.count_nights
        else -> R.plurals.count_days
    }
    val known = counted(unit, basis.known)
    val lines = mutableListOf(if (basis.wanted > basis.known) stringResource(R.string.ask_basis, known, days(basis.wanted)) else stringResource(R.string.ask_basis_all, known))
    if (basis.cut) lines += stringResource(R.string.ask_cut)
    // With another app in it, what this app measured is named too, each with how much of the answer is its: naming only the other would credit it with all.
    if (basis.sources.keys.any { it != null }) {
        val mixed = basis.sources.size > 1
        val from = basis.sources.entries.sortedByDescending { it.value }.map { (app, count) ->
            val name = if (app == null) stringResource(R.string.ask_from_own) else otherAppName(app)
            if (mixed) "$name (${counted(unit, count)})" else name
        }
        lines += stringResource(R.string.ask_from, listed(from))
    }
    return lines
}

/** The words of [value] and [subject], for the chart under an answer. */
@Composable
internal fun valueText(about: About, amount: Amount): String = value(about, amount)

@Composable
internal fun subjectText(about: About, sports: SportNames): String = subject(about, sports)
