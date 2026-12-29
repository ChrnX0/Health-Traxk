package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.data.Span
import java.util.Locale

/** Something of a person's days that their pulse may go along with. [key] tells those of a kind apart, and is empty where there is only one. */
public data class LifeThing(val kind: Kind, val key: String = "") {
    /** Those of a [group] are first looked at as a whole: see [HeartMovers.of]. [whole] is there whenever one of this kind is. */
    public enum class Kind(public val group: Group, public val whole: Kind? = null) {
        /** All of them together, whatever and whoever they were with. */
        MEETINGS(Group.GENERAL),
        CALLS(Group.GENERAL),
        MESSAGES(Group.GENERAL),
        MUSIC(Group.GENERAL),

        /** Anywhere but at home. */
        OUT(Group.GENERAL),

        /** What is in the calendar under one title. */
        MEETING(Group.MEETING, MEETINGS),

        /** To be with somebody, to talk with them and to read them aren't the same, so each is a thing of its own. */
        MET(Group.PERSON, MEETINGS),
        CALLED(Group.PERSON, CALLS),
        WROTE(Group.PERSON, MESSAGES),

        /** Any message in a chat of several people. */
        CHAT(Group.PERSON, MESSAGES),
        APP(Group.APP),
        PLACE(Group.PLACE, OUT),
        ARTIST(Group.ARTIST, MUSIC),
    }

    public enum class Group { GENERAL, MEETING, PERSON, APP, PLACE, ARTIST }
}

/** What the phone knows of a person's days, as the [things] that [HeartMovers] holds their pulse against. */
public class LifeMoments private constructor(
    /** When each was there, in order and without overlaps. */
    public val things: Map<LifeThing, List<Span>>,
    /** What each was last called, where it is its name that tells it apart. */
    public val names: Map<LifeThing, String>,
) {
    /** Something with a time in the calendar. [people] are the others invited. */
    public data class Meeting(val span: Span, val title: String, val people: List<String> = emptyList())

    /** A call that was answered. [who] is null when nobody knows. */
    public data class Call(val span: Span, val who: String?)

    /** One that came, from [who] or, when it is a [crowd], in the chat of that name. */
    public data class Message(val at: Long, val who: String, val crowd: Boolean = false)

    public data class Played(val span: Span, val artist: String?)
    public data class Used(val span: Span, val app: String)
    public data class Stay(val span: Span, val place: Long)

    private class Gathered {
        val spans = HashMap<LifeThing, ArrayList<Span>>()
        val names = HashMap<LifeThing, Pair<Long, String>>()

        fun add(kind: LifeThing.Kind, span: Span) = add(LifeThing(kind), span)

        fun add(kind: LifeThing.Kind, name: String, span: Span) {
            val said = said(name)
            val thing = LifeThing(kind, keyOf(said))
            if (thing.key.isEmpty()) return
            add(thing, span)
            if (span.start >= (names[thing]?.first ?: Long.MIN_VALUE)) names[thing] = span.start to said
        }

        fun add(thing: LifeThing, span: Span) {
            spans.getOrPut(thing, ::ArrayList) += span
        }
    }

    public companion object {
        /** Longer than a working day is a trip or a shift, and not something that one goes to. */
        public const val LONGEST_MEETING_S: Long = 8 * 3600L

        /** With more people than these it is an event, and not a time with each of them. */
        public const val MOST_PEOPLE: Int = 10

        /** What one says or hears in a call goes on for a while. */
        public const val AFTER_CALL_S: Long = 5 * 60L

        /** How long a message counts for: to see it, to read it and to have it in mind. */
        public const val MESSAGE_S: Long = 20 * 60L

        /** Less than this in one app, or of one artist, is a look or a skip. */
        public const val LEAST_APP_S: Long = 5 * 60L
        public const val LEAST_MUSIC_S: Long = 3 * 60L

        /** A pause as short as this doesn't end what was playing. */
        public const val MUSIC_PAUSE_S: Long = 5 * 60L

        /**
         * All of them that were over [until] then. [home] is the [Stay.place] that the person lives at: to be there is what the rest is compared with, so
         * it is none of the things. Of what is [leftOut], by its group and its key, nothing is told, neither alone nor together with others.
         */
        public fun of(
            meetings: List<Meeting> = emptyList(),
            calls: List<Call> = emptyList(),
            messages: List<Message> = emptyList(),
            played: List<Played> = emptyList(),
            used: List<Used> = emptyList(),
            stays: List<Stay> = emptyList(),
            home: Long? = null,
            until: Long,
            leftOut: Set<Pair<LifeThing.Group, String>> = emptySet(),
        ): LifeMoments {
            val all = Gathered()
            fun out(group: LifeThing.Group, name: String?) = name != null && group to keyOf(name) in leftOut
            for ((span, called, people) in meetings) {
                val title = withoutNumber(called)
                if (span.seconds > LONGEST_MEETING_S || out(LifeThing.Group.MEETING, title)) continue
                all.add(LifeThing.Kind.MEETINGS, span)
                all.add(LifeThing.Kind.MEETING, title, span)
                if (people.size <= MOST_PEOPLE) people.forEach { if (!out(LifeThing.Group.PERSON, it)) all.add(LifeThing.Kind.MET, it, span) }
            }
            for ((span, who) in calls) {
                if (span.seconds < 1 || out(LifeThing.Group.PERSON, who)) continue
                val felt = Span(span.start, span.end + AFTER_CALL_S)
                all.add(LifeThing.Kind.CALLS, felt)
                who?.let { all.add(LifeThing.Kind.CALLED, it, felt) }
            }
            for ((at, who, crowd) in messages) {
                if (out(LifeThing.Group.PERSON, who)) continue
                val felt = Span(at, at + MESSAGE_S)
                all.add(LifeThing.Kind.MESSAGES, felt)
                all.add(if (crowd) LifeThing.Kind.CHAT else LifeThing.Kind.WROTE, who, felt)
            }
            for ((span, artist) in played) {
                if (out(LifeThing.Group.ARTIST, artist)) continue
                all.add(LifeThing.Kind.MUSIC, span)
                artist?.let { all.add(LifeThing.Kind.ARTIST, it, span) }
            }
            for ((span, app) in used) if (LifeThing.Group.APP to app !in leftOut) all.add(LifeThing(LifeThing.Kind.APP, app), span)
            for ((span, place) in stays) if (place != home && LifeThing.Group.PLACE to place.toString() !in leftOut) {
                all.add(LifeThing(LifeThing.Kind.PLACE, place.toString()), span)
                // Without knowing where home is, a stay says nothing of having been out.
                if (home != null) all.add(LifeThing.Kind.OUT, span)
            }
            val things = all.spans.mapValues { (thing, spans) ->
                val music = thing.kind.group == LifeThing.Group.ARTIST || thing.kind == LifeThing.Kind.MUSIC
                val least = if (music) LEAST_MUSIC_S else if (thing.kind == LifeThing.Kind.APP) LEAST_APP_S else 1
                joined(spans, if (music) MUSIC_PAUSE_S else 0).filter { it.seconds >= least && it.end <= until }
            }.filterValues { it.isNotEmpty() }
            return LifeMoments(things, things.keys.mapNotNull { thing -> all.names[thing]?.let { thing to it.second } }.toMap())
        }

        /** In order, with those that overlap, or that no more than [pause] seconds are between, as one. */
        internal fun joined(spans: List<Span>, pause: Long = 0): List<Span> = buildList {
            for (span in spans.sortedBy { it.start }) {
                if (isNotEmpty() && span.start - last().end <= pause) set(size - 1, Span(last().start, maxOf(last().end, span.end))) else add(span)
            }
        }

        /** The same name written in another way is the same thing: with other capitals, or a phone number with dashes of another kind. */
        public fun keyOf(name: String): String = said(name).replace(UNSEEN, "").replace(DASHES, "-").lowercase(Locale.ROOT)

        /** Without what is no part of the name: the "~" that WhatsApp puts before those that aren't among the contacts, and marks that only say which way to read. */
        private fun said(name: String): String = name.replace(READING_WAYS, "").trim().trimStart('~').replace(SPACES, " ").trim()

        /** "Class 3" and "Class 4", or "Review 05/12" and "Review 05/19", are the same thing on two days. */
        internal fun withoutNumber(title: String): String {
            var rest = title.trim()
            while (true) {
                val number = NUMBERED.find(rest) ?: return rest
                val before = rest.take(number.range.first).trim()
                if (before.count(Char::isLetter) < LEAST_LETTERS) return rest
                rest = before
            }
        }

        private const val LEAST_LETTERS = 3
        private val SPACES = Regex("[\\s\\u00A0]+")
        private val DASHES = Regex("\\p{Pd}")
        private val READING_WAYS = Regex("[\\u061C\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]")

        /** What joins two pictures into one, or gives one its colours, is drawn with a name and tells no two names apart. */
        private val UNSEEN = Regex("[\\p{Cf}\\uFE0E\\uFE0F]")

        /** A date, an hour or a count at the end, with what sets it apart from the words. */
        private val NUMBERED = Regex("(?:[\\s#(\\[\\-–—_:,.|/]|\\bn[º°.])+\\d[\\d/.:h\\-]*[)\\]]?\\s*$", RegexOption.IGNORE_CASE)
    }
}
