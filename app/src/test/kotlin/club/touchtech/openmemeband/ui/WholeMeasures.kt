package club.touchtech.openmemeband.ui

import android.provider.Settings
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.OmronOwner
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.health.putOmron
import club.touchtech.openmemeband.protocol.omron.OmronReading
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import club.touchtech.openmemeband.ui.nav.Route
import java.time.LocalDateTime
import org.junit.Assert.assertEquals

/** The page of one measure in all that it can say, in both languages: no text cut, torn or covered, and none that a screen reader says alone. */
abstract class WholeMeasures : WholeTexts() {
    protected fun moment(back: Long, hour: Int, minute: Int): LocalDateTime = today.minusDays(back).atTime(hour, minute)

    protected fun own(vararg readings: OmronReading) =
        app.features.health.store.putOmron(readings.mapIndexed { i, it -> OmronRecord(i, byteArrayOf(i.toByte()), it) }, OmronOwner("5f1c09aa", 0))

    protected fun theirs(who: String, kind: String, vararg times: LocalDateTime, value: (Int) -> Pair<Double, Double?>) = app.features.health.store.putExternal(
        times.mapIndexed { i, time ->
            val second = time.atZone(zone).toEpochSecond()
            val (first, other) = value(i)
            ExternalRow("$who$kind$second", kind, second, second, null, first, other, app = who)
        },
        1,
    )

    /** What is wrong with the page of the [kind] at each size of text and in each language, as [look] tells it. */
    protected fun everywhere(kind: String, look: () -> List<String>) {
        val found = mutableListOf<String>()
        for (language in listOf("pt-rBR", "en-rUS")) for (size in sizes) {
            if (language != "pt-rBR" || size !== sizes.first()) another()
            // Seven in the morning is longest where a day has twelve hours.
            Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, if (language == "en-rUS") "12" else "24")
            // All the readings at once, so that what comes after them is there too.
            open(language, height = 20_000, fontScale = size.fontScale, width = size.width, bold = size.bold)
            go(Route.OtherAppMetric(kind))
            look().forEach { found += "$language $size $it" }
        }
        assertEquals("", found.joinToString("\n"))
    }

    /** What is wrong with the page as it stands, once it [says] all of these texts, whatever numbers or days stand in them. */
    protected fun with(what: String, vararg says: Int): List<String> {
        says.forEach { id -> assertSees(told(id).split(Regex("%\\d\\\$[sd]")).maxBy { it.length }.trim()) }
        return still().map { "$what: $it" }
    }
}
