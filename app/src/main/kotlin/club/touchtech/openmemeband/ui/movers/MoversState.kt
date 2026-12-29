package club.touchtech.openmemeband.ui.movers

import androidx.annotation.StringRes
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HeartLife
import club.touchtech.openmemeband.health.MomentLog
import club.touchtech.openmemeband.protocol.discovery.Habits.Answer
import club.touchtech.openmemeband.protocol.discovery.HeartMovers
import club.touchtech.openmemeband.protocol.discovery.LifeThing
import club.touchtech.openmemeband.protocol.discovery.LifeThing.Group
import club.touchtech.openmemeband.protocol.discovery.LifeThing.Kind
import club.touchtech.openmemeband.protocol.discovery.StayPoints
import java.time.Instant
import java.time.ZoneId

/** Something of the person's days, with what their pulse goes along with. */
internal class Mover(
    val thing: LifeThing,
    val found: HeartMovers.Found,
    /** Null for what the app has a word of its own for, and for a place that nobody has named. */
    val name: String?,
    /** For a place without a name, the minutes of the day between which the person is usually there. */
    val hours: Pair<Int, Int>? = null,
    /** Where a place is. */
    val spot: StayPoints.Place? = null,
) {
    /** Tells it from all others on a page. */
    val id: String get() = "${thing.kind}:${thing.key}"
}

/** One moment that something was there in. */
internal class Latest(val mover: Mover, val moment: HeartMovers.Moment)

/** One line of a list: a thing, [with] those that were there at exactly the same times, such as the people that a meeting is always with. */
internal class Line(val mover: Mover, val with: List<Mover> = emptyList()) {
    val found: HeartMovers.Found get() = mover.found
}

/** What there is to tell of [all] these things, in the order that it is shown. Those that were always there together are one line, for nothing tells them apart. */
internal class Told(all: List<Mover>) {
    private val lines = all.groupBy { one -> one.found.moments.map { it.span } }.values.map { same ->
        // A meeting before who it is with, and any of them before all of its kind. How sure one has to be isn't the same for all, though.
        val first = same.minWith(compareBy({ !it.found.told }, { it.thing.kind.group == Group.GENERAL }, { it.thing.kind == Kind.MET }, { it.name }))
        Line(first, same.filter { it !== first && it.thing.kind.group != Group.GENERAL }.sortedBy { it.name })
    }

    /** The strongest first. */
    val faster: List<Line> = lines(Answer.HIGHER).sortedByDescending { it.found.by?.value }
    val calmer: List<Line> = lines(Answer.LOWER).sortedBy { it.found.by?.value }

    /** Those that most days tell of first. */
    val alike: List<Line> = lines(Answer.ALIKE).sortedByDescending { it.found.days }

    /** Those that are the nearest to be told first: how little is known of it before how few days. */
    val unknown: List<Line> = lines(Answer.UNKNOWN).sortedWith(
        compareBy<Line> { one -> one.found.by?.let { it.high - it.low } ?: Double.MAX_VALUE }.thenByDescending { it.found.days }.thenByDescending { it.found.moments.size },
    )

    /** How many were held against other days. */
    val compared: Int = lines.count { it.found.by != null }

    val any: Boolean get() = lines.isNotEmpty()

    private fun lines(answer: Answer) = lines.filter { it.found.answer == answer }
}

/** What somebody looks for among all of them. */
internal enum class Topic(@StringRes val title: Int, vararg val kinds: Kind) {
    ALL(R.string.movers_topic_all, *Kind.entries.toTypedArray()),
    EVENTS(R.string.movers_topic_events, Kind.MEETINGS, Kind.MEETING),
    PEOPLE(R.string.movers_topic_people, Kind.CALLS, Kind.MESSAGES, Kind.MET, Kind.CALLED, Kind.WROTE, Kind.CHAT),
    APPS(R.string.movers_topic_apps, Kind.APP),
    PLACES(R.string.movers_topic_places, Kind.OUT, Kind.PLACE),
    MUSIC(R.string.movers_topic_music, Kind.MUSIC, Kind.ARTIST),
}

/** What the pages show, put in order away from the screen. */
internal class MoversState(private val life: HeartLife, val movers: Map<LifeThing, Mover>, val noted: MomentLog.Noted, val leftOut: List<MomentLog.LeftOut>) {
    /** What there is to tell of each topic, without those that nothing is known of. */
    val topics: Map<Topic, Told> = Topic.entries.associateWith { topic -> Told(movers.values.filter { it.thing.kind in topic.kinds }) }.filterValues { it.any }

    /** And of all of them. */
    val told: Told = topics[Topic.ALL] ?: Told(emptyList())

    /** The last time of each, newest first. Those a meeting was with are told by the meeting. */
    val latest: List<Latest> = movers.values.filter { it.thing.kind in ONE_AT_A_TIME }
        .mapNotNull { mover -> mover.found.moments.firstOrNull { it.pulse != null }?.let { Latest(mover, it) } }
        .sortedByDescending { it.moment.span.start }.take(MOST_LATEST)

    /** How many minutes there are between two readings of the pulse. 0 while there is none. */
    val every: Int get() = life.every

    fun course(thing: LifeThing): HeartMovers.Course = life.course(thing)

    fun along(thing: LifeThing): List<Pair<Mover, Double>> = life.along(thing).mapNotNull { (one, share) -> movers[one]?.let { it to share } }

    companion object {
        private val ONE_AT_A_TIME = setOf(Kind.MEETING, Kind.CALLED, Kind.WROTE, Kind.CHAT, Kind.APP, Kind.PLACE, Kind.ARTIST)
        private const val MOST_LATEST = 30

        /** [appName] is what the phone calls an app. Call off the main thread. */
        fun of(life: HeartLife, log: MomentLog, appName: (String) -> String, zone: ZoneId): MoversState {
            val places = log.places().associateBy { it.at.id.toString() }
            // The calendar goes further back than the band: nothing was ever read in what is from before it.
            val movers = life.found.filterValues { found -> found.moments.any { it.pulse != null } }.mapValues { (thing, found) ->
                when (thing.kind) {
                    Kind.APP -> Mover(thing, found, appName(thing.key))
                    Kind.PLACE -> places[thing.key].let { place -> Mover(thing, found, place?.name, if (place?.name == null) usualHours(found.moments, zone) else null, place?.at) }
                    else -> Mover(thing, found, life.names[thing])
                }
            }
            val leftOut = log.leftOut().map { if (it.group == Group.APP) it.copy(name = appName(it.key)) else it }
            return MoversState(life, movers, log.noted(), leftOut)
        }

        /** From when on, and until when, most of the [moments] go: the middle one of their beginnings and of their lengths, to the quarter of an hour. */
        internal fun usualHours(moments: List<HeartMovers.Moment>, zone: ZoneId): Pair<Int, Int> {
            fun middle(of: (HeartMovers.Moment) -> Int) = moments.map(of).sorted()[moments.size / 2]
            fun quarters(minutes: Int) = (minutes + QUARTER_MIN / 2) / QUARTER_MIN * QUARTER_MIN
            // As the minutes since the night, or whoever comes around midnight would seem to come at noon.
            val from = quarters(middle { Math.floorMod(Instant.ofEpochSecond(it.span.start).atZone(zone).toLocalTime().toSecondOfDay() / 60 - NIGHT_MIN, DAY_MIN) } + NIGHT_MIN)
            return from to from + quarters(middle { (it.span.seconds / 60).toInt() }).coerceAtLeast(QUARTER_MIN)
        }

        private const val QUARTER_MIN = 15
        private const val DAY_MIN = 24 * 60

        /** Hardly anybody comes anywhere at four. */
        private const val NIGHT_MIN = 4 * 60
    }
}
