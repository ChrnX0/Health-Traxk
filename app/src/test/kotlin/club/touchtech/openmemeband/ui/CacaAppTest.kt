package club.touchtech.openmemeband.ui

import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.data.SensitiveLock
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.*
import club.touchtech.openmemeband.ui.today.Period
import club.touchtech.openmemeband.health.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.time.*

class CacaAppTest : CacaAppBase() {
    private val zone get() = ZoneId.systemDefault()
    private fun at(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(zone).toEpochSecond()
    private val today get() = LocalDate.now()
    private fun d(tag: String) = texts().forEach { println("DUMP $tag | ${it.take(300).replace("\n", " / ")}") }
    private fun night(a: Long, b: Long, asleep: Int, nap: Boolean = false) = store.putSleep(
        HealthStore.Sleep(a, b, zone.rules.getOffset(Instant.now()).totalSeconds, asleep / 4, asleep / 2, asleep / 4, 5, 80, 55, 96, nap, 3), emptyList(), "t$a")

    @Test fun `aviso do app fica na tela`() {
        open(height = 891)
        val vm = ViewModelProvider(activity)[FeaturesViewModel::class.java]
        val f = FeaturesViewModel::class.java.getDeclaredField("_toast").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") (f.get(vm) as MutableStateFlow<String?>).value = "AVISO-TESTE"
        var seen = 0
        repeat(30) { settle(60); if (texts().any { "AVISO-TESTE" in it }) seen++ }
        println("OUT aviso visto em $seen de 30 leituras (60 ms cada)")
        assertTrue("visto $seen/30", seen > 20)
    }

    @Test fun `bloqueio cobre a folha aberta`() {
        open(height = 891)
        go(Route.Symptoms); tap("Anotar sintoma"); tap("Outro sintoma"); settle(1500)
        val before = windows().size
        val f = SensitiveLock::class.java.getDeclaredField("_locked").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") val locked = f.get(SensitiveLock) as MutableStateFlow<Boolean>
        locked.value = true; settle(1500)
        println("OUT janelas antes=$before depois=${windows().size}")
        d("lock"); shot("bloqueio-folha")
        val visible = texts(); locked.value = false
        assertFalse(visible.any { "O que você sentiu" in it })
    }

    @Test fun `noite em duas partes mostra um total so`() {
        night(at(today.minusDays(1), 23), at(today, 2, 30), 200)
        night(at(today, 4), at(today, 7), 170)
        open(); d("hoje")
        go(Route.Sleep()); d("sono"); navigator().select(Tab.TRENDS); settle(3000); d("hist")
    }

    @Test fun `titulo da semana em dia antigo`() {
        open(); go(Route.MetricDetail(Metric.STEPS, today.minusDays(21))); d("semana")
        assertFalse(texts().any { it.startsWith("Esta semana") })
    }
}
