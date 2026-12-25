package club.touchtech.openmemeband.ui.rules

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.BandSupport
import club.touchtech.openmemeband.protocol.rules.Action
import club.touchtech.openmemeband.protocol.rules.Audience
import club.touchtech.openmemeband.protocol.rules.AutomationProof
import club.touchtech.openmemeband.protocol.rules.AutomationRule
import club.touchtech.openmemeband.protocol.rules.Screen
import club.touchtech.openmemeband.protocol.rules.Trigger
import club.touchtech.openmemeband.protocol.rules.TriggerTrial
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.trends.hm
import club.touchtech.openmemeband.ui.workouts.timeOfDay
import club.touchtech.openmemeband.ui.workouts.whenText

/** What a new rule can start as. The words are changed afterwards, in the sentence itself. */
internal val ruleTemplates: List<Pair<Trigger, Action>> = listOf(
    Trigger.FellAsleep to Action.LetThrough(Audience.CALLS),
    Trigger.TookOff to Action.LetThrough(Audience.NOBODY),
    Trigger.WorkoutStarted to Action.LetThrough(Audience.CALLS),
    Trigger.BeforeMeeting(10) to Action.LetThrough(Audience.CALLS),
    Trigger.HeartHigh(110, 5) to Action.Open(Screen.BREATHING),
)

/** The triggers a band never tells of, by what is known of it: a rule about them would wait for ever. */
internal fun untold(support: Map<String, Boolean>): Set<Trigger.Kind> =
    if (support[BandSupport.OFF_WRIST] == false) setOf(Trigger.Kind.TOOK_OFF) else emptySet()

@Composable
internal fun rulePieces(rule: AutomationRule): List<Piece> {
    val action = Slot.ACTION to actionWord(rule.action, rule.people)
    val (template, words) = when (val t = rule.trigger) {
        Trigger.FellAsleep, Trigger.TookOff, Trigger.WorkoutStarted -> R.string.rules_sentence_when to listOf(Slot.TRIGGER to triggerWord(t), action)
        is Trigger.BeforeMeeting -> R.string.rules_sentence_meeting to listOf(Slot.LEAD to minutesWord(t.minutes), action)
        is Trigger.HeartHigh -> R.string.rules_sentence_heart to listOf(Slot.BPM to bpmWord(t.bpm), Slot.STILL to minutesWord(t.minutes), action)
    }
    return Sentence.pieces(stringResource(template, *Sentence.marks(words.size)), words)
}

@Composable
internal fun triggerWord(trigger: Trigger): String = stringResource(
    when (trigger) {
        Trigger.FellAsleep -> R.string.rules_when_asleep
        Trigger.TookOff -> R.string.rules_when_off
        else -> R.string.rules_when_workout
    },
)

@Composable
internal fun minutesWord(minutes: Int): String = stringResource(R.string.rules_minutes, minutes)

@Composable
internal fun bpmWord(bpm: Int): String = stringResource(R.string.rules_bpm, bpm)

@Composable
internal fun actionWord(action: Action, people: List<String>): String = when (action) {
    is Action.LetThrough -> when (action.who) {
        Audience.CALLS -> stringResource(R.string.rules_do_calls)
        Audience.NOBODY -> stringResource(R.string.rules_do_nobody)
        Audience.PEOPLE -> stringResource(R.string.rules_do_people, namesText(people))
    }
    is Action.Open -> stringResource(if (action.screen == Screen.BREATHING) R.string.rules_do_breathe else R.string.rules_do_notice)
}

/** "Ana, Bia and Mum" */
@Composable
private fun namesText(names: List<String>): String =
    if (names.size < 2) names.joinToString() else stringResource(R.string.rules_names, names.dropLast(1).joinToString(), names.last())

/** The line under a rule: what it has really done, or why it isn't acting. */
@Composable
internal fun proofText(proof: AutomationProof): String = when (proof) {
    AutomationProof.Off -> stringResource(R.string.rules_proof_off)
    AutomationProof.Never -> stringResource(R.string.rules_proof_never)
    AutomationProof.Waiting -> stringResource(R.string.rules_proof_waiting)
    is AutomationProof.Now -> proof.until?.let { stringResource(R.string.rules_proof_until, timeOfDay(it)) } ?: stringResource(R.string.rules_proof_since, whenText(proof.since, inside = true))
    is AutomationProof.Testing ->
        if (proof.cases == 0 && proof.falseAlarms == 0) {
            stringResource(R.string.rules_proof_untested)
        } else {
            stringResource(R.string.rules_proof_testing, proof.seen, proof.cases, counted(R.plurals.count_false_alarms, proof.falseAlarms), TriggerTrial.ENOUGH)
        }
    is AutomationProof.Done -> {
        val tally = proof.tally
        val last = whenText(tally.lastAt ?: 0, inside = true)
        val ran = tally.lastSeconds?.let { (it / 60).toInt() }?.takeIf { it > 0 }
        listOfNotNull(
            pluralStringResource(R.plurals.rules_proof_done, tally.acted, tally.acted),
            if (ran == null) stringResource(R.string.rules_proof_last, last) else stringResource(R.string.rules_proof_last_for, last, hm(ran)),
            tally.lost.takeIf { it > 0 }?.let { stringResource(R.string.rules_proof_lost, it) },
            tally.failed.takeIf { it > 0 }?.let { stringResource(R.string.rules_proof_failed, it) },
        ).joinToString(" ")
    }
}
