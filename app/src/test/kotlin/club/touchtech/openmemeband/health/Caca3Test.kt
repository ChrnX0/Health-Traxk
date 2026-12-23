package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.mifitness.ExportRecord
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class Caca3Test {
    @Test fun `importar conta minutos gravados`() {
        val context: Context = RuntimeEnvironment.getApplication(); context.deleteDatabase("health.db"); val store = HealthStore(context)
        val c = MiFitnessImport::class.java
        val counts = Class.forName(c.name + "\$Counts").getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        val write = c.declaredMethods.first { it.name == "write" }.apply { isAccessible = true }
        val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        val importer = unsafe.javaClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, c)
        repeat(2) { store.importBatch { w ->
            write.invoke(importer, w, ExportRecord.Minute(1_795_300_020L, heartRate = 61), ZoneOffset.UTC, counts)
            write.invoke(importer, w, ExportRecord.Minute(1_795_300_020L, steps = 42), ZoneOffset.UTC, counts)
        } }
        val shown = counts.javaClass.getDeclaredField("minutes").apply { isAccessible = true }.getInt(counts)
        println("OUT gravados ${store.counts()["minutes"]} anunciados $shown")
        assertEquals(store.counts()["minutes"], shown)
    }
}
