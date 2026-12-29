package club.touchtech.openmemeband

import android.app.Application
import androidx.work.Configuration
import club.touchtech.openmemeband.health.plannedWork

/** The application of the tests that start by themselves what they need: the real one would open the connection to the band. */
class PlainApp : Application(), Configuration.Provider {
    override val workManagerConfiguration: Configuration get() = plannedWork()
}
