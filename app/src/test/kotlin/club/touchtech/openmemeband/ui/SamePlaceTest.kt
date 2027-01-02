package club.touchtech.openmemeband.ui

import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.WellbeingStore
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.rememberKeptScroll
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A page seen again, after another one, with the phone turned or once Android had ended the app, shows what it was showing, although it reads its data
 * again and its cards come one by one.
 */
class SamePlaceTest : RealApp() {
    private var over by mutableStateOf(false)
    private var cards by mutableIntStateOf(20)
    private var tall by mutableIntStateOf(120)
    private var above by mutableStateOf(false)
    private var long by mutableStateOf(false)
    private var read by mutableStateOf(true)

    private fun low() = open(width = 384, height = 640)

    /** The one on the screen: the period before is ready beside the one that Histórico shows. */
    private fun list() = nodes().single {
        SemanticsProperties.VerticalScrollAxisRange in it.config && SemanticsActions.ScrollBy in it.config && it.layoutInfo.isPlaced && it.boundsInWindow.width > 0
    }

    private fun scroll(dp: Int) {
        list().config[SemanticsActions.ScrollBy].action?.invoke(0f, dp * 2f)
        settle(600)
    }

    /** The texts on the screen, each with where it is. */
    private fun shown() = nodes().filter { words(it).isNotBlank() && it.layoutInfo.isPlaced && it.boundsInWindow.height > 0 }.map { "${words(it)} at ${it.positionInWindow.y}" }

    /** 900 dp tall once it has read what it shows, which it does by itself and only while it is on the screen. */
    @Composable
    private fun LongCard() {
        var grown by remember { mutableStateOf(false) }
        LaunchedEffect(read) { grown = read }
        Text("Cartão comprido", Modifier.height(if (grown) 900.dp else 120.dp))
    }

    /** A page of cards 120 dp tall with [cards] of them read already; [named] cards have a key. */
    private fun page(named: Boolean) {
        low()
        activity.setContent {
            OpenMemeBandTheme(reduceMotion = true) {
                val kept = rememberSaveableStateHolder()
                if (!over) kept.SaveableStateProvider("page") {
                    PushedScreen("Página", {}) {
                        if (above) item(key = "above") { Text("Cartão de cima", Modifier.height(120.dp)) }
                        if (long) item(key = "long") { LongCard() }
                        items(cards, key = if (named) { i -> "card $i" } else null) { Text("Cartão $it", Modifier.height(tall.dp)) }
                    }
                }
            }
        }
        assertSees("Página")
        settle(300)
        scroll(700)
    }

    private fun leave(change: () -> Unit) {
        over = true
        settle(300)
        change()
        over = false
        settle(300)
    }

    @Test
    fun `its cards are read again`() {
        page(named = true)
        val before = shown()
        leave { cards = 0 }
        cards = 3
        settle(300)
        assertNotEquals(before, shown())
        cards = 20
        settle(300)
        assertEquals(before, shown())
    }

    @Test
    fun `a card that wasn't there comes in above`() {
        page(named = true)
        val before = shown()
        leave { above = true }
        assertEquals(before, shown())
    }

    @Test
    fun `cards without a key grow as each reads what it shows`() {
        cards = 10
        page(named = false)
        val before = shown()
        // So short that the page has nothing to move, or that the card is there but not yet at the top.
        for (short in listOf(20, 60)) {
            leave { tall = short }
            assertNotEquals(before, shown())
            tall = 120
            settle(300)
            assertEquals("from $short dp", before, shown())
        }
    }

    @Test
    fun `a card is short until it reads what it shows`() {
        long = true
        page(named = true)
        val before = shown()
        assertTrue("$before", before.any { it.startsWith("Cartão comprido") })
        leave { read = false }
        assertNotEquals(before, shown())
        read = true
        settle(300)
        assertEquals(before, shown())
    }

    @Test
    fun `a card that comes back long after moves nothing`() {
        above = true
        page(named = true)
        scroll(-640)
        leave { above = false }
        val before = shown()
        pass(Duration.ofSeconds(11))
        above = true
        settle(300)
        assertEquals(before, shown())
    }

    /** As those of the band do while the phone connects to it again: what it had, "Lendo…", what it has. */
    @Test
    fun `cards shrink for a moment, with the page at its end`() {
        page(named = true)
        scroll(2_000)
        val before = shown()
        assertTrue("$before", before.any { it.startsWith("Cartão 19") })
        leave {}
        assertEquals(before, shown())
        tall = 100
        settle(300)
        assertNotEquals(before, shown())
        tall = 120
        settle(300)
        assertEquals(before, shown())
    }

    @Test
    fun `what a window shows shrinks for a moment, with the window at its end`() {
        low()
        activity.setContent {
            OpenMemeBandTheme(reduceMotion = true) {
                val kept = rememberSaveableStateHolder()
                if (!over) kept.SaveableStateProvider("window") {
                    Column(Modifier.verticalScroll(rememberKeptScroll())) { repeat(cards) { Text("Linha $it", Modifier.height(tall.dp)) } }
                }
            }
        }
        assertSees("Linha 0")
        scroll(2_000)
        val before = shown()
        leave {}
        for (short in listOf(100, 20)) {
            tall = short
            settle(300)
            assertNotEquals(before, shown())
            tall = 120
            settle(300)
            assertEquals("from $short dp", before, shown())
        }
    }

    @Test
    fun `whoever goes to the top of a page just seen again stays there`() {
        page(named = true)
        leave {}
        val before = shown()
        scroll(-2_000)
        val top = shown()
        assertNotEquals(before, top)
        tall = 100
        settle(300)
        tall = 120
        settle(300)
        assertEquals(top, shown())
    }

    @Test
    fun `a finger moves the page before all is read`() {
        page(named = true)
        leave { cards = 8 }
        finger(list(), dy = 100f)
        val before = shown()
        cards = 20
        settle(300)
        assertEquals(before, shown())
    }

    @Test
    fun `symptoms, after a look at another page`() {
        val now = System.currentTimeMillis() / 1000
        repeat(30) { WellbeingStore.save(app, Wellbeing.Symptom("s$it", if (it % 3 == 0) "Palpitação" else "Dor de cabeça", now - it * 86_400L, 3, null)) }
        low()
        go(Route.Symptoms)
        assertSees("Sono da noite anterior")
        scroll(250)
        val before = shown()
        assertTrue("$before", before.any { "Sono da noite anterior" in it })
        go(Route.DaysOff)
        back()
        assertSees("Sono da noite anterior")
        settle(600)
        assertEquals(before, shown())
    }

    /** Android had ended the app: its screen is made from what was kept of it, and all that the page shows is read again. */
    private fun assertSameAfterTheEnd(seen: String) {
        val before = shown()
        assertTrue("$before", before.any { seen in it })
        openAgainFrom(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(app.packageName))
        await { shown() == before }
        assertEquals(before, shown())
    }

    @Test
    fun `the history tab, once Android had ended the app`() {
        val zone = ZoneId.systemDefault()
        for (back in 0L..20L) {
            val midnight = LocalDate.now().minusDays(back).atStartOfDay(zone).toEpochSecond()
            val tz = zone.rules.getOffset(java.time.Instant.ofEpochSecond(midnight)).totalSeconds
            app.features.health.store.putSummary(DailySummary(midnight, tz, steps = 7_200, restingHr = 55, avgStress = 30, avgSpo2 = 96), midnight + 60)
            app.features.health.store.putSleep(HealthStore.Sleep(midnight - 3_600, midnight + 25_200, tz, 120, 240, 90, 30, null, 52, null, nap = false), emptyList(), "night $back")
        }
        low()
        go(Tab.TRENDS)
        assertSees("Passos")
        scroll(900)
        assertSameAfterTheEnd("Mais análises")
    }

    @Test
    fun `the apps to choose from, once Android had ended the app`() {
        repeat(30) { app.putApp("com.example.app$it", "Aplicativo ${10 + it}") }
        low()
        go(Route.AppPicker)
        assertSees("Aplicativo 10")
        scroll(900)
        assertSameAfterTheEnd("Aplicativo 28")
    }
}
