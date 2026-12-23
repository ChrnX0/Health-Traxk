package club.touchtech.openmemeband.health

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.features.BandAppLink
import club.touchtech.openmemeband.features.CalendarFeed
import club.touchtech.openmemeband.features.FeatureState
import club.touchtech.openmemeband.features.QrCodes
import club.touchtech.openmemeband.protocol.fit.TrackFiles
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class Caca2Test {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var store: HealthStore
    private val t = 1_795_300_000L

    @Before fun prepare() { context.deleteDatabase("health.db"); store = HealthStore(context) }

    private fun run(start: Long = t, sport: Int = 1) = HealthStore.Workout(start, start + 1800, 0, sport, 1, 1800, 5000, 300, 150, 170, 100, 4800, 360, 160, null, null, null, null)

    @Test fun `treino importado e depois sincronizado aparece uma vez`() {
        store.addFileWorkout(run(), emptyList(), emptyList())
        store.putBandWorkout(run(t + 5), "band-file")
        assertEquals(1, store.workoutsIn(t - 100, t + 4000).size)
    }

    @Test fun `FIT de corrida exporta passadas por minuto`() {
        val samples = List(60) { HealthStore.Sample(t + it, 150, 3f.toDouble(), 160) }
        val back = TrackFiles.parse(RouteExport.fit(run(), emptyList(), samples)).single()
        assertEquals(80, back.points.first { it.cadence != null }.cadence)
    }

    @Test fun `QR com um item ruim guarda os outros`() = runTest {
        File(context.filesDir, "qr_codes.json").writeText("""{"codes":[{"id":"a","name":"Academia","text":"A1","format":"QR_CODE","rev":1},{"id":"b","name":"X"}]}""")
        val q = QrCodes(context, BandAppLink(FakeBandLink(), backgroundScope, MutableStateFlow(null)), backgroundScope, StandardTestDispatcher(testScheduler))
        runCurrent()
        assertEquals(listOf("Academia"), q.codes.value.map { it.name })
    }

    @Test fun `VFC da manha e a da noite e nao a do cochilo`() {
        val day = LocalDate.of(2026, 11, 20); val m = day.atStartOfDay(ZoneOffset.UTC).toEpochSecond()
        store.putHrv(HealthStore.Hrv(m - 3600, m + 6 * 3600, 0, 60.0, 80, 70), "n")
        store.putHrv(HealthStore.Hrv(m + 14 * 3600, m + 15 * 3600, 0, 25.0, 12, 10), "c")
        val d = ReadinessCalc.days(store, listOf(day), ZoneOffset.UTC).single()
        println("READY $d")
        assertTrue(d.toString().contains("60"))
    }

    class Cal : ContentProvider() {
        override fun onCreate() = true
        override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): MatrixCursor {
            val c = MatrixCursor(p!!)
            if ("instances" in u.path!!) {
                val now = System.currentTimeMillis()
                c.addRow(p.map { n -> when (n) {
                    CalendarContract.Instances.EVENT_ID -> 1L
                    CalendarContract.Instances.TITLE -> "Recusado"
                    CalendarContract.Instances.BEGIN -> now + 3600_000
                    CalendarContract.Instances.END -> now + 7200_000
                    CalendarContract.Instances.ALL_DAY -> 0
                    CalendarContract.Instances.VISIBLE -> 1
                    CalendarContract.Instances.STATUS -> 1
                    CalendarContract.Instances.SELF_ATTENDEE_STATUS -> CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED
                    else -> null
                } })
            }
            return c
        }
        override fun getType(u: Uri) = null
        override fun insert(u: Uri, v: ContentValues?) = null
        override fun delete(u: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    }

    @Test fun `evento recusado nao vai para a pulseira`() = runTest {
        Robolectric.setupContentProvider(Cal::class.java, CalendarContract.AUTHORITY)
        val feed = CalendarFeed(context, FakeBandLink(), backgroundScope, { FeatureState() })
        val m = CalendarFeed::class.java.getDeclaredMethod("upcoming").apply { isAccessible = true }
        val list = m.invoke(feed) as List<*>
        assertEquals(emptyList<Any>(), list)
    }
}
