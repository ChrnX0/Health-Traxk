package club.touchtech.openmemeband.ui.overview

import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import club.touchtech.openmemeband.health.ExternalKinds
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.discovery.Estimate
import club.touchtech.openmemeband.protocol.discovery.Habits.Answer
import club.touchtech.openmemeband.protocol.discovery.Reading
import club.touchtech.openmemeband.protocol.overview.AreaView
import club.touchtech.openmemeband.protocol.overview.Change
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.protocol.overview.HealthNumbers
import club.touchtech.openmemeband.protocol.overview.Known
import club.touchtech.openmemeband.protocol.overview.Newest
import club.touchtech.openmemeband.protocol.overview.NumberKind
import club.touchtech.openmemeband.protocol.overview.Overview
import club.touchtech.openmemeband.protocol.overview.Place
import club.touchtech.openmemeband.protocol.overview.Standing
import club.touchtech.openmemeband.protocol.overview.Urgent
import club.touchtech.openmemeband.ui.RealApp
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The words of the general health: each number has a name, a unit, a mark and a colour, and a difference is told as large as anybody would notice it. */
class OverviewTextTest : RealApp() {
    /** What [content] tells in a page of the app, with common spaces. */
    private fun <T> told(content: @Composable () -> T): T {
        var told: T? = null
        activity.setContent { OpenMemeBandTheme(reduceMotion = true) { told = content() } }
        settle(100)
        return told!!
    }

    private fun said(content: @Composable () -> String): String = told(content).replace('\u00a0', ' ')

    private fun kind(key: String): NumberKind = HealthNumbers[key]!!

    /** All there are: those the app knows of and one for each kind of Health Connect. */
    private val kinds = (HealthNumbers.ALL + ExternalKinds.ALL.flatMap { of -> of.numbers.map { it.first } }).distinctBy { it.key }

    @Test
    fun `every number has a name, a mark, a colour and a unit in both languages`() {
        val out = StringBuilder()
        for (language in listOf("pt-rBR", "en-rUS")) {
            open(language)
            class Row(val kind: NumberKind, val name: String, val value: String, val amount: String, val ink: Color, val icon: Int)
            val rows = told { kinds.map { Row(it, numberName(it), numberText(it, 72.0), amountText(it, 7.0), it.ink(), it.icon) } }
            rows.forEach { out.append("$language ${it.kind.area} ${it.kind.key}: ${it.name} | ${it.value} | ${it.amount}\n") }
            for ((area, of) in rows.groupBy { it.kind.area }) assertEquals("$language $area", of.size, of.map { it.name }.toSet().size)
            assertTrue(rows.all { it.name.isNotBlank() && it.value.any(Char::isDigit) && it.amount.any(Char::isDigit) && it.ink.alpha == 1f && it.icon != 0 })
            dropScreen()
        }
        java.io.File("/tmp/words.txt").writeText(out.toString())
    }
}
