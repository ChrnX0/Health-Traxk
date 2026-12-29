package club.touchtech.openmemeband

import android.app.Application
import androidx.work.Configuration
import club.touchtech.openmemeband.health.plannedWork
import java.util.concurrent.Executors

/** The application of the tests that start by themselves what they need: the real one would open the connection to the band. */
class PlainApp : Application(), Configuration.Provider {
    override val workManagerConfiguration: Configuration get() = onlyListed()
}

/** The whole app, for the tests that open it. */
class WholeApp : OpenMemeBandApp() {
    override val workManagerConfiguration: Configuration get() = onlyListed()
}

/**
 * What is put off for later stays in its list. There is one WorkManager per process, begun by whoever asks for it first, also a thread of the app
 * before the test has said a word: what it ran would run with the first test's app.
 */
private fun onlyListed() = Configuration.Builder()
    .setExecutor { }
    .setTaskExecutor(Executors.newSingleThreadExecutor())
    .setInitializationExceptionHandler(plannedWork().initializationExceptionHandler!!)
    .build()
