package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.OmronOwner
import club.touchtech.openmemeband.health.putOmron
import club.touchtech.openmemeband.protocol.omron.OmronReading
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.today.dateRange
import club.touchtech.openmemeband.ui.today.dayName
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

/** The real app with measurements of made-up days, of the own devices as if they had been read from them before, and the page of one measure. */
abstract class RealMeasures : RealOmron() {
    protected val portuguese: Locale = Locale.forLanguageTag("pt-BR")

    protected fun moment(back: Long, time: String): LocalDateTime = today(time).minusDays(back)

    /** On this phone, [where] it was then. */
    internal fun kept(readings: List<OmronReading>, where: ZoneId = ZoneId.systemDefault()) =
        store.putOmron(readings.mapIndexed { i, it -> OmronRecord(i, byteArrayOf(i.toByte()), it) }, OmronOwner("5f1c09aa", 0), where)

    internal fun kept(vararg readings: OmronReading) = kept(readings.toList())

    /** That many hours ahead of this phone, or behind it. */
    protected fun away(hours: Int): ZoneOffset = ZoneOffset.ofTotalSeconds(ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds + hours * 3600)

    protected fun pageOf(kind: String, language: String = "pt-rBR") {
        open(language, height = 9_000)
        go(Route.OtherAppMetric(kind))
    }

    protected fun plain(text: String) = text.replace('\u00a0', ' ')

    /** From one text of the page to another, without the last. */
    protected fun between(first: String, last: String): List<String> {
        assertSees(first)
        return written().dropWhile { it != first }.takeWhile { it != last }
    }

    /** These days as the page writes them: two of them, one by itself and, under a chart or in a line about it, each without its weekday. */
    protected fun span(from: Long, to: Long) = LocalDate.now().let { plain(app.resources.dateRange(it.minusDays(from), it.minusDays(to), it, portuguese)) }
    protected fun day(back: Long, inside: Boolean = false) =
        LocalDate.now().let { plain(activity.resources.dayName(it.minusDays(back), inside, it, portuguese)) }
    protected fun dates(vararg back: Long) = LocalDate.now().let { today ->
        back.map { today.minusDays(it) }.map { plain((if (it.year == today.year) ShortDate.DAY else ShortDate.YEAR).format(portuguese).format(it)) }
    }
}
