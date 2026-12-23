package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.features.TriggerTrials
import club.touchtech.openmemeband.protocol.activity.WearLog
import club.touchtech.openmemeband.protocol.rules.TriggerTrial

/** Gathers what the band said live and what it recorded, to compare them ([TriggerTrial]). Reads only. */
internal object TriggerTrialData {
    private const val DAYS = 30L

    fun read(context: Context, store: HealthStore, band: String, now: Long = System.currentTimeMillis() / 1000): TriggerTrials {
        val from = now - DAYS * 86_400
        val worn = WearLogStore.list(context, band)
        val charging = TriggerTrial.chargerStarts(BatteryLogStore.list(context, band)).filter { it >= from }
        // Readings only matter where the band said it was off the wrist.
        val heartAt = WearLog.offSpans(worn, from, now).flatMap { off ->
            store.minutes(off.start, off.end).filter { it.hr != null && it.hrOrigin == HealthStore.ReadingOrigin.BAND }.map { it.time }
        }
        return TriggerTrials(
            asleep = TriggerTrial.asleep(SleepSignalStore.list(context, band), worn, store.sleeps(from, now).filter { !it.imported }.map { WearLog.Span(it.start, it.end) }),
            takenOff = TriggerTrial.takenOff(worn, charging, heartAt),
        )
    }
}
