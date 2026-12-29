package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SentinelMorning
import club.touchtech.openmemeband.health.putBreaths
import club.touchtech.openmemeband.health.putHrv
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.ui.components.BUTTON_SIDE
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.dayName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** What is told of the nights when the body was under strain, on the page and on the morning itself. */
class UnderStrainTest : InTheMorning() {
    private val tz get() = ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds

    /** The last [count] nights, all much alike but those [off], by how many days back they ended: their HRV and their breaths a minute. */
    private fun nights(count: Long, off: Map<Long, Pair<Double, Double>> = emptyMap(), late: Long? = null) {
        for (back in count - 1 downTo 0L) {
            val from = if (back == late) "02:30" else "23:00"
            night(back, from to "07:00")
            val (hrv, breaths) = off[back] ?: ((48.0 + back % 5) to (13.8 + back % 4 * 0.2))
            store.putHrv(HealthStore.Hrv(at(from, back), at("07:00", back), tz, hrv, 90, 90), "night$back")
            store.putBreaths(at(from, back), at("07:00", back), tz, breaths, "night$back")
        }
        // Up for a while already, or the last night might not be over.
        val now = Instant.now().epochSecond / 60 * 60
        store.putMinutes(0, (now - 3_600..now step 60).map { MinuteSample(it, heartRate = 60) })
        store.notifyChanged()
    }

    /** As many lines as [words] has, from the one where they begin on: the page writes each by itself. */
    private fun assertLines(words: String) {
        assertSees(words.lines().first())
        assertEquals(words, written().dropWhile { it != words.lines().first() }.take(words.lines().size).joinToString("\n"))
    }

    private fun name(back: Long) = LocalDate.now().let { app.resources.dayName(it.minusDays(back), inside = false, it, Locale.forLanguageTag("pt-BR")) }.replace('\u00a0', ' ')

    /** It could only be turned on after sixty nights, each of whose warnings had been answered: a band new to somebody said nothing of a first flu. */
    @Test
    fun `the morning warning can be turned on from the first nights on`() {
        open()
        nights(5)
        go(Route.Discoveries)
        assertSees("cada um com 14 noites anteriores")
        explain("Noites em que o corpo estava sob esforço")
        assertSees("O sono aparece só para você lembrar da noite")
        assertGone("Sem aviso não quer dizer que está tudo bem")
        tap("Avisar de manhã")
        assertTrue(await { SentinelMorning.enabled(app) })
    }

    /** Three days in one title, and numbers that were of one of them. */
    @Test
    fun `a stretch of nights says which of them its numbers are of`() {
        open()
        nights(40, mapOf(6L to (30.0 to 16.0), 5L to (20.0 to 19.0), 4L to (28.0 to 16.5)))
        go(Route.Discoveries)
        explain("Noites em que o corpo estava sob esforço")
        assertSees("Sem aviso não quer dizer que está tudo bem")
        assertLines("${name(5)}, a noite de mais esforço:\nVFC noturna: 20 ms (normal 50)\nRespiração no sono: 19,0 por minuto (normal 14,1)")
    }

    @Test
    fun `the page says of the last night what the notice said`() {
        open()
        daysOff()
        nights(40, mapOf(0L to (20.0 to 19.0)), late = 0L)
        SentinelMorning.setEnabled(app, true)
        SentinelMorning.check(app, store)
        val words = "VFC noturna: 20 ms (normal 50)\nRespiração no sono: 19,0 por minuto (normal 14,1)\nSono: 4h 30m (normal 8h 00m)"
        assertEquals("$words\nVá no seu ritmo hoje.", told(41380))
        go(Route.Discoveries)
        assertLines(words)
        assertGone("a noite de mais esforço")
    }

    /** With the largest letters its name takes two lines in English, and left the arrow no width at all. */
    @Test
    fun `what opens an explanation keeps its arrow`() {
        open(language = "en-rUS", height = 14_000, fontScale = 2f, width = 320)
        nights(5)
        go(Route.Discoveries)
        val name = "How this is worked out"
        assertSees(name)
        val rows = nodes().filter { SemanticsActions.OnClick in it.config && words(it).startsWith(name) }
        val names = parts().filter { it.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text == name && SemanticsActions.OnClick !in it.config }
        assertEquals(rows.size, names.size)
        val arrow = (BUTTON_SIDE + 18.dp + 6.dp).value * app.resources.displayMetrics.density
        assertEquals(rows.indices.toList(), rows.indices.filter { rows[it].boundsInRoot.right - names[it].boundsInRoot.right >= arrow - 1 })
        assertTrue(rows.isNotEmpty())
    }
}
