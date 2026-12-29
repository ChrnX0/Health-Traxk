package club.touchtech.openmemeband.ui.pressure

import android.content.Context
import android.content.res.Resources
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.Report
import club.touchtech.openmemeband.health.omronSource
import club.touchtech.openmemeband.health.pressure
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.HomePressure.LeftOut
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.omron.inShort
import club.touchtech.openmemeband.ui.settings.appName
import club.touchtech.openmemeband.ui.today.fullDate
import club.touchtech.openmemeband.ui.today.timeFormat
import java.io.Serializable
import java.text.NumberFormat
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** A report of the blood pressure alone, asked for on its page: [of] whoever is chosen there, and [until] the day that the average there ends with. */
internal data class PressureAsked(val of: String, val until: LocalDate) : Serializable

/**
 * What a report says of the blood pressure. The Brazilian guideline of 2023 lists it: the averages of all, of each day, of the mornings and of the evenings, on how
 * many days there are readings, and when each was taken. What all this means isn't said here: that is for the doctor.
 */
internal class PressureReport(private val context: Context, private val resources: Resources, locale: Locale) {
    private val date = fullDate(locale)
    private val clock = timeFormat(context, locale)
    private val number = NumberFormat.getIntegerInstance(locale)

    private class Taken(val row: ExternalRow, val reading: HomePressure.Reading, val out: LeftOut?)

    /** Of these [rows], which are all that there is of the [days] days up to [until]. A report that tells the [limit] in another place leaves it out here. */
    fun part(rows: List<ExternalRow>, until: LocalDate, days: Int, phone: ZoneId, limit: Boolean = true): Report.Part {
        val read = rows.map { it to it.pressure(phone) }.sortedBy { (_, reading) -> reading.at }
        val out = HomePressure.leftOut(read.map { it.second })
        val taken = read.mapIndexed { i, (row, reading) -> Taken(row, reading, out[i]) }
        val period = HomePressure.period(read.map { it.second }, until, days)
        val lines = if (taken.isEmpty()) listOf(Report.Line(text(R.string.bp_report_none)))
        else averages(period) + takenWith(rows) + taken.groupBy { HomePressure.day(it.reading.at) }.map { (day, all) -> ofDay(day, all) } + notes(period, taken, limit)
        return Report.Part(text(R.string.hcx_k_pressure), lines)
    }

    private fun text(of: Int, vararg with: Any) = resources.getString(of, *with)
    private fun line(of: Int, said: String) = Report.Line(said, of = text(of))
    private fun figure(of: HomePressure.Average) = text(R.string.hcx_u_pressure, number.format(of.systolic), number.format(of.diastolic))
    private fun readings(of: HomePressure.Average) = resources.counted(R.plurals.count_measured, of.readings)

    private fun averages(period: HomePressure.Period): List<Report.Line> {
        val all = period.all ?: return listOf(Report.Line(text(R.string.bp_none_counts)))
        // One alone is told in its day.
        if (all.readings == 1) return emptyList()
        val (dawn, noon, dusk) = listOf(HomePressure.DAY_STARTS, HomePressure.MORNING_ENDS, HomePressure.EVENING_STARTS).map { it.format(clock) }
        val onDays = text(R.string.occ_times_in_days, readings(all), resources.counted(R.plurals.count_days, period.days))
        return listOfNotNull(
            line(R.string.hcx_average, text(R.string.bp_report_mean, figure(all), onDays)),
            period.morning?.let { line(R.string.bp_morning, text(R.string.bp_report_morning, figure(it), readings(it), dawn, noon)) },
            period.evening?.let { line(R.string.bp_evening, text(R.string.bp_report_evening, figure(it), readings(it), dusk)) },
            all.pulse?.let { line(R.string.omron_pulse, text(R.string.today_bpm_value, it)) },
            line(R.string.bp_whole_days, text(R.string.bp_so_far, period.wholeDays, period.days)),
        )
    }

    /** The model of the own monitor, and that it is one for the wrist, which the guidelines trust less. Who has the most readings comes first. */
    private fun takenWith(rows: List<ExternalRow>): Report.Line {
        val apps = rows.groupingBy { it.app }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
        return line(R.string.bp_report_with, apps.joinToString(DOT) { app -> omronSource(app)?.let { text(R.string.bp_report_own, it.code) } ?: appName(context, app) })
    }

    private fun ofDay(day: LocalDate, taken: List<Taken>): Report.Line {
        val average = HomePressure.average(taken.filter { it.out == null }.map { it.reading })
        val each = taken.joinToString(DOT, transform = ::said)
        return Report.Line(if (average == null || average.readings == 1) each else text(R.string.bp_report_day, figure(average), readings(average), each), of = date.format(day))
    }

    private fun said(one: Taken): String = buildList {
        add(text(R.string.bp_report_reading, clock.format(one.reading.at), number.format(one.reading.systolic), number.format(one.reading.diastolic)))
        one.reading.pulse?.let { add(text(R.string.bp_pulse, it)) }
        one.row.inShort.forEach { add(text(it)) }
        if (one.out == LeftOut.UNLIKELY) add(text(R.string.bp_unlikely))
        if (one.out != null) add(text(R.string.bp_out))
    }.joinToString(", ")

    private fun notes(period: HomePressure.Period, taken: List<Taken>, limit: Boolean): List<Report.Line> = listOfNotNull(
        period.leftOut[LeftOut.BADLY_TAKEN]?.let { resources.counted(R.plurals.bp_out_badly, it) },
        period.leftOut[LeftOut.UNLIKELY]?.let { resources.counted(R.plurals.bp_out_unlikely, it) },
        if (taken.any { it.reading.at.toLocalTime() < HomePressure.DAY_STARTS }) text(R.string.bp_report_before, HomePressure.DAY_STARTS.format(clock)) else null,
        if (limit && (period.all?.readings ?: 0) > 1) text(R.string.bp_report_limit) else null,
    ).map { Report.Line(it) }
}
