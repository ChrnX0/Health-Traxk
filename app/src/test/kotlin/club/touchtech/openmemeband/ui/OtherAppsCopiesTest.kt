package club.touchtech.openmemeband.ui

import android.content.Context
import androidx.health.connect.client.testing.FakeHealthConnectClient
import androidx.health.connect.client.testing.FakePermissionController
import club.touchtech.openmemeband.health.ExternalRead
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.FakeHealthConnect
import club.touchtech.openmemeband.health.HealthConnectAccess
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.health.externalCounts
import club.touchtech.openmemeband.health.finishExternal
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import java.io.IOException
import java.util.concurrent.CountDownLatch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

private val PAGE = Route.SettingsSub(SettingsPage.OTHER_APPS)

/**
 * What was copied from other apps stays in this one when it stops reading Health Connect, and then it can be erased. While the app reads,
 * that would be of no use: the next read would bring it all back.
 */
class OtherAppsCopiesTest : WholeTexts() {
    private val store get() = app.features.health.store
    private val weight get() = app.features.state.value.weights.now
    private val inPortuguese get() = activity.resources.configuration.locales[0].language == "pt"
    private val erase get() = if (inPortuguese) "Apagar estas cópias" else "Delete these copies"

    @Test
    fun `they can be erased once Health Connect is off in the app, and come back when it is on again`() {
        TourHealthConnect.turnOn(app)
        put("sleep", "start" to at(23, 28, today.minusDays(1)), "end_ts" to at(6, 16), "light_min" to 408, "is_nap" to 0)
        open(width = 384)
        go(PAGE)
        assertTrue("nothing was read", await { sees("Pressão arterial") && weight?.app != null })
        val copies = store.externalCounts()
        val measured = weight!!.kg
        assertGone(erase)

        go(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
        flip(0)
        tap("Dados de outros apps")
        tap(erase)
        tap("Cancelar")
        assertEquals(copies, store.externalCounts())
        tap(erase)
        tap("Apagar")
        await { store.externalCounts().isEmpty() && weight?.app == null }
        assertSees("Ligue a Conexão Saúde para ver isto")
        assertGone(erase)
        assertEquals("the weight stays, as the user's own", measured, weight!!.kg)
        assertEquals("the band's night", 1, store.sleeps(at(12, 0, today.minusDays(1)), at(12)).size)

        back()
        flip(0)
        await { store.externalCounts() == copies }
    }

    /** Once Android had closed the app, it no longer said how old they are. */
    @Test
    fun `with Health Connect off the page still says when they were read`() {
        val read = System.currentTimeMillis() / 1000 - 3 * 86_400
        store.putExternal(listOf(ExternalRow("p", "pressure", read, read, null, 121.0, 78.0, app = "com.cuff")), 1)
        store.finishExternal("pressure", 0, 1, ExternalRead("token", HealthConnectAccess(app).installation, history = false, at = read))
        open(width = 384)
        go(PAGE)
        assertSees("Apagar estas cópias")
        assertSees("Última leitura: há 3 dias")
    }

    @Test
    fun `the row and its question are whole at every letter size`() {
        val t = at(7, 10, today.minusDays(1))
        store.putExternal(listOf(ExternalRow("p", "pressure", t, t, null, 121.0, 78.0, app = "com.cuff")), 1)
        atEverySize {
            go(PAGE)
            val page = still()
            tap(erase)
            page + still().map { "asked: $it" }
        }
    }
}

/** A backup takes the copies to a new phone, where Health Connect gives the app nothing until the user lets it. */
class OtherAppsCopiesOnANewPhoneTest : RealUse() {
    private class NothingAllowed(private val context: Context) : HealthConnectAccess(context) {
        private val client by lazy { FakeHealthConnectClient(context.packageName, permissionController = FakePermissionController(grantAll = false)) }

        override fun client() = client
        override fun availability() = HealthConnectExport.Availability.AVAILABLE
        override fun has(feature: Int?) = true
    }

    @Test
    fun `they can be erased there too`() {
        val store = app.features.health.store
        TourHealthConnect.turnOn(app)
        store.putExternal(listOf(ExternalRow("w", "weight", 1_790_000_000, 1_790_000_000, null, 71.3, app = "com.scale")), 1)
        store.finishExternal("weight", 0, 1, ExternalRead("token", "the old phone", history = false, at = 1_790_000_000))
        open(width = 384)
        go(PAGE)
        assertSees("Peso")
        tap("Apagar estas cópias")
        tap("Apagar")
        await { store.externalCounts().isEmpty() }
        assertSees("Ligue a Conexão Saúde para ver isto")
    }

    companion object {
        @BeforeClass
        @JvmStatic
        fun nothingAllowed() {
            HealthConnectAccess.replacement = { NothingAllowed(it) }
        }
    }
}

/** The first reading of what other apps wrote takes a while. Until it ends nobody knows whether there is anything. */
class OtherAppsFirstReadingTest : RealUse() {
    private val end = CountDownLatch(1)

    @After
    fun letGo() {
        end.countDown()
        connect = null
    }

    private fun page(answers: () -> Unit) {
        TourHealthConnect.turnOn(app)
        connect!!.onCall = { answers() }
        open(width = 384)
        go(PAGE)
    }

    @Test
    fun `while it reads the page says so, and only then that there is nothing`() {
        page { end.await() }
        assertSees("Lendo a Conexão Saúde…")
        assertGone("Nenhum outro app gravou nada ainda")
        end.countDown()
        assertSees("Nenhum outro app gravou nada ainda")
        assertGone("Lendo a Conexão Saúde…")
    }

    @Test
    fun `when nothing could be read the page doesn't say that there is nothing`() {
        page { throw IOException("made up") }
        assertSees("A última troca não terminou")
        assertGone("Nenhum outro app gravou nada ainda")
    }

    companion object {
        private var connect: FakeHealthConnect? = null

        @BeforeClass
        @JvmStatic
        fun ownHealthConnect() {
            HealthConnectAccess.replacement = { connect ?: FakeHealthConnect().also { connect = it } }
        }
    }
}
