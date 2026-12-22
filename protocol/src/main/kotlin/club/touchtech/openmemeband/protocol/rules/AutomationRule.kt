package club.touchtech.openmemeband.protocol.rules

import club.touchtech.openmemeband.protocol.mifitness.Json

/** The "when" of a rule. Each one but [HeartHigh] lasts while it's true, so what the rule does lasts as long. */
public sealed interface Trigger {
    /** The wearer is asleep, as the band says it. */
    public data object FellAsleep : Trigger

    /** The band is off the wrist, as the band says it. */
    public data object TookOff : Trigger

    /** A workout is running on the band. */
    public data object WorkoutStarted : Trigger

    /** From [minutes] before a calendar event until it ends. */
    public data class BeforeMeeting(val minutes: Int) : Trigger

    /** At or above [bpm] for [minutes] without walking or training. Needs live readings from the band. */
    public data class HeartHigh(val bpm: Int, val minutes: Int) : Trigger

    /** The names are stored: don't rename them. */
    public enum class Kind { FELL_ASLEEP, TOOK_OFF, WORKOUT_STARTED, BEFORE_MEETING, HEART_HIGH }

    public val kind: Kind
        get() = when (this) {
            FellAsleep -> Kind.FELL_ASLEEP
            TookOff -> Kind.TOOK_OFF
            WorkoutStarted -> Kind.WORKOUT_STARTED
            is BeforeMeeting -> Kind.BEFORE_MEETING
            is HeartHigh -> Kind.HEART_HIGH
        }
}

/** Who still reaches the band. "Silence all but calls" is [CALLS], "silence everything" is [NOBODY]. */
public enum class Audience { PEOPLE, CALLS, NOBODY }

public enum class Screen { BREATHING, NOTICE }

/** The "do this" of a rule. None of them changes a setting on the band. */
public sealed interface Action {
    public data class LetThrough(val who: Audience) : Action
    public data class Open(val screen: Screen) : Action
}

/** "When [trigger], [action]". [people] are the names [Audience.PEOPLE] lets through. */
public data class AutomationRule(
    val id: String,
    val trigger: Trigger,
    val action: Action,
    val people: List<String> = emptyList(),
    val enabled: Boolean = true,
) {
    /** The rule with another trigger. One of another kind gets a new id, so what the old one did isn't told as its own. */
    public fun with(trigger: Trigger, newId: () -> String): AutomationRule =
        copy(id = if (trigger.kind == this.trigger.kind) id else newId(), trigger = trigger)

    public companion object {
        /** Rules as JSON, in the order the user keeps them. */
        public fun encode(rules: List<AutomationRule>): String = rules.joinToString(",", "{\"rules\":[", "]}") { rule ->
            buildString {
                append("{\"id\":").append(NotificationRules.quote(rule.id))
                append(",\"trigger\":\"").append(rule.trigger.kind.name).append('"')
                when (val t = rule.trigger) {
                    is Trigger.BeforeMeeting -> append(",\"minutes\":").append(t.minutes)
                    is Trigger.HeartHigh -> append(",\"bpm\":").append(t.bpm).append(",\"minutes\":").append(t.minutes)
                    Trigger.FellAsleep, Trigger.TookOff, Trigger.WorkoutStarted -> Unit
                }
                when (val a = rule.action) {
                    is Action.LetThrough -> append(",\"action\":\"LET_THROUGH\",\"who\":\"").append(a.who.name).append('"')
                    is Action.Open -> append(",\"action\":\"OPEN\",\"screen\":\"").append(a.screen.name).append('"')
                }
                append(",\"people\":").append(rule.people.joinToString(",", "[", "]", transform = NotificationRules::quote))
                append(",\"enabled\":").append(rule.enabled).append('}')
            }
        }

        /** A rule with anything this version doesn't know is left out: half a rule could hold back the wrong things. */
        public fun decode(text: String?): List<AutomationRule> =
            (text?.let(Json::obj)?.get("rules") as? List<*>).orEmpty().mapNotNull(::rule).distinctBy { it.id }

        private fun rule(value: Any?): AutomationRule? {
            val m = value as? Map<*, *> ?: return null
            fun number(key: String, range: IntRange) = (m[key] as? Number)?.toInt()?.takeIf { it in range }
            val trigger = when (Trigger.Kind.entries.firstOrNull { it.name == m["trigger"] } ?: return null) {
                Trigger.Kind.FELL_ASLEEP -> Trigger.FellAsleep
                Trigger.Kind.TOOK_OFF -> Trigger.TookOff
                Trigger.Kind.WORKOUT_STARTED -> Trigger.WorkoutStarted
                Trigger.Kind.BEFORE_MEETING -> Trigger.BeforeMeeting(number("minutes", 0..120) ?: return null)
                Trigger.Kind.HEART_HIGH -> Trigger.HeartHigh(number("bpm", 60..220) ?: return null, number("minutes", 1..60) ?: return null)
            }
            val action = when (m["action"]) {
                "LET_THROUGH" -> Action.LetThrough(Audience.entries.firstOrNull { it.name == m["who"] } ?: return null)
                "OPEN" -> Action.Open(Screen.entries.firstOrNull { it.name == m["screen"] } ?: return null)
                else -> return null
            }
            return AutomationRule(
                id = (m["id"] as? String)?.takeIf { it.isNotBlank() } ?: return null,
                trigger = trigger,
                action = action,
                people = (m["people"] as? List<*>).orEmpty().filterIsInstance<String>(),
                enabled = m["enabled"] != false,
            )
        }
    }
}
