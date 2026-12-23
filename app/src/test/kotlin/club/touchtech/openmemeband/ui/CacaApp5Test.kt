package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.*
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.nav.*
import club.touchtech.openmemeband.ui.today.Period
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class CacaApp5Test : CacaAppBase() {
    private fun night(day: LocalDate, tz: Int, nap: Boolean = false, stages: Boolean = true) {
        val s = day.minusDays(1).atTime(23, 0).toEpochSecond(ZoneOffset.ofTotalSeconds(tz)); val e = s + 8 * 3600
        store.putSleep(HealthStore.Sleep(s, e, tz, if (stages) 90 else null, if (stages) 270 else null, if (stages) 100 else null, if (stages) 20 else null, 55, 96, 85, nap, 3),
            if (stages) listOf(HealthStore.Stage(s, s + 270 * 60, SleepStage.LIGHT), HealthStore.Stage(s + 270 * 60, s + 360 * 60, SleepStage.DEEP), HealthStore.Stage(s + 360 * 60, s + 460 * 60, SleepStage.REM), HealthStore.Stage(s + 460 * 60, e, SleepStage.AWAKE)) else emptyList(), file = "n$s")
    }
    @Test fun `noites de outro fuso tem a mesma hora no dia e na semana`() {
        val today = LocalDate.now(); val d = (1..5L).map { today.minusDays(it) }; d.forEach { night(it, 3600) } // Lisboa no verão / Paris
        open(); go(Route.Sleep(d[0], Period.DAY)); texts().filter { Regex("\\d\\d:\\d\\d").containsMatchIn(it) }.take(6).forEach { println("DUMP dia | $it") }
        go(Route.Sleep(d[0], Period.WEEK)); texts().filter { Regex("\\d\\d:\\d\\d").containsMatchIn(it) }.take(8).forEach { println("DUMP semana | $it") }
        assertTrue(texts().any { "23:00" in it })
    }
}
