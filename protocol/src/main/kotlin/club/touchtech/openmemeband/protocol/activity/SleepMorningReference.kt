package club.touchtech.openmemeband.protocol.activity

import java.time.LocalDate

public data class SleepMorningNight(val day: LocalDate, val minutes: Int?, val atypical: Boolean)

public object SleepMorningReference {
    public fun from(today: LocalDate, nights: List<SleepMorningNight>): SleepBaseline? {
        val days = nights.filter { it.day >= today.minusDays(14) && it.day < today && !it.atypical }
            .groupBy { it.day }
            .values.mapNotNull { group -> group.mapNotNull { it.minutes?.takeIf { minutes -> minutes > 0 } }.maxOrNull() }
        return SleepBaseline.from(days)
    }
}
