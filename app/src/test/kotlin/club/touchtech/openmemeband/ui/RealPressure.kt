package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.protocol.omron.PressureReading
import club.touchtech.openmemeband.ui.today.fullDate
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

/** The real app with blood pressures of made-up days: of the own monitor, as if they had been read from it before, and of another app. */
abstract class RealPressure : RealMeasures() {
    protected val clinic = "com.clinic"

    internal fun taken(back: Long, time: String, systolic: Int, diastolic: Int, pulse: Int = 62, moved: Boolean = false, irregular: Boolean = false) =
        PressureReading(moment(back, time), systolic, diastolic, pulse, moved, irregular, cuffWell = true, wristWell = true)

    /** Two readings in the morning and two in the evening of each of these days, counted back from today. */
    internal fun days(back: LongRange, morning: Pair<Int, Int>, evening: Pair<Int, Int>) = back.flatMap { day ->
        listOf("07:10", "07:12").map { taken(day, it, morning.first, morning.second, pulse = 60) } +
            listOf("19:10", "19:12").map { taken(day, it, evening.first, evening.second, pulse = 64) }
    }

    /** As another app wrote them. */
    protected fun theirs(vararg readings: Triple<LocalDateTime, Int, Int>) = store.putExternal(
        readings.map { (at, systolic, diastolic) ->
            val second = at.atZone(ZoneId.systemDefault()).toEpochSecond()
            ExternalRow("c$second", "pressure", second, second, null, systolic.toDouble(), diastolic.toDouble(), app = clinic)
        },
        1,
    )

    protected fun page(language: String = "pt-rBR") = pageOf("pressure", language)

    /** The whole date of that day. */
    protected fun date(back: Long, locale: Locale = portuguese) = plain(LocalDate.now().minusDays(back).format(fullDate(locale)))
}
