package club.touchtech.openmemeband.protocol.rules

/** What to say under a rule: whether it is on now, still being checked, or what it has done. */
public sealed interface AutomationProof {
    public data object Off : AutomationProof

    /** [until] when it is known, as with a meeting. */
    public data class Now(val since: Long, val until: Long?) : AutomationProof

    /** The band got the trigger right [seen] times out of [cases], and said it [falseAlarms] times for nothing. */
    public data class Testing(val seen: Int, val cases: Int, val falseAlarms: Int) : AutomationProof

    /** This band never tells when it happens, so the rule can't act. */
    public data object Never : AutomationProof

    /** Ready, and its moment hasn't come yet. */
    public data object Waiting : AutomationProof
    public data class Done(val tally: AutomationLog.Tally) : AutomationProof

    public companion object {
        /** Triggers the band has to prove first, see [TriggerTrial]. */
        public val NEEDS_TRIAL: Set<Trigger.Kind> = setOf(Trigger.Kind.FELL_ASLEEP, Trigger.Kind.TOOK_OFF)

        /** [trial] is the one for this rule's trigger, null when there is none yet; [untold], the triggers this band never tells of. */
        public fun of(
            rule: AutomationRule,
            state: AutomationEngine.State,
            log: List<AutomationLog.Entry>,
            trial: TriggerTrial.Result?,
            untold: Set<Trigger.Kind> = emptySet(),
        ): AutomationProof {
            if (!rule.enabled) return Off
            if (rule.trigger.kind in untold) return Never
            state.active[rule.id]?.takeIf { it.acting }?.let { return Now(it.since, AutomationEngine.until(state, rule)) }
            if (rule.trigger.kind in NEEDS_TRIAL && trial?.trusted != true) {
                val inReach = trial?.cases.orEmpty().filter { it.outcome != TriggerTrial.Outcome.OUT_OF_REACH }
                return Testing(trial?.seen ?: 0, inReach.size, trial?.falseAlarms ?: 0)
            }
            return AutomationLog.tally(log, rule.id).let { if (it.acted == 0) Waiting else Done(it) }
        }
    }
}
