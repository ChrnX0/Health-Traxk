package club.touchtech.openmemeband.protocol.rules

import kotlin.test.Test
import kotlin.test.assertEquals

class AutomationRuleTest {
    @Test
    fun `rules survive storage`() {
        val rules = listOf(
            AutomationRule("a", Trigger.FellAsleep, Action.LetThrough(Audience.PEOPLE), people = listOf("Ana \"Nana\"", "João")),
            AutomationRule("b", Trigger.TookOff, Action.LetThrough(Audience.NOBODY), enabled = false),
            AutomationRule("c", Trigger.WorkoutStarted, Action.LetThrough(Audience.CALLS)),
            AutomationRule("d", Trigger.BeforeMeeting(10), Action.LetThrough(Audience.CALLS)),
            AutomationRule("e", Trigger.HeartHigh(110, 5), Action.Open(Screen.NOTICE)),
        )
        assertEquals(rules, AutomationRule.decode(AutomationRule.encode(rules)))
    }

    @Test
    fun `a rule this version doesn't know is left out, never guessed`() {
        val good = AutomationRule.encode(listOf(AutomationRule("a", Trigger.TookOff, Action.LetThrough(Audience.CALLS))))
        val item = good.removeSurrounding("""{"rules":[""", "]}")
        val bad = listOf(
            item.replace("TOOK_OFF", "SNEEZED"),
            item.replace("CALLS", "PETS"),
            item.replace("\"a\"", "\"\""),
            """{"id":"x","trigger":"HEART_HIGH","bpm":20,"minutes":5,"action":"OPEN","screen":"NOTICE"}""",
            """{"id":"y","trigger":"BEFORE_MEETING","action":"OPEN","screen":"NOTICE"}""",
            "3",
        )
        assertEquals(listOf("a"), AutomationRule.decode("""{"rules":[${(bad + item + item).joinToString(",")}]}""").map { it.id })
        assertEquals(emptyList(), AutomationRule.decode(null))
        assertEquals(emptyList(), AutomationRule.decode("not json"))
    }
}
