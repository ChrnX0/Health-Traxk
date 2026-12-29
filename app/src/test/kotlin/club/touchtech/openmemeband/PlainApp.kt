package club.touchtech.openmemeband

import android.app.Application
import android.content.Context
import androidx.work.Configuration
import club.touchtech.openmemeband.data.PlannedWork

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
private fun Context.onlyListed(): Configuration {
    val own = PlannedWork.get(this).configuration
    return Configuration.Builder().setExecutor { }.setTaskExecutor(own.taskExecutor).setInitializationExceptionHandler(own.initializationExceptionHandler!!).build()
}
