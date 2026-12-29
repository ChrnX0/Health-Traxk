package club.touchtech.openmemeband

import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.data.PairedDevices
import club.touchtech.openmemeband.data.PermissionHistory
import club.touchtech.openmemeband.data.SensitiveLock
import club.touchtech.openmemeband.data.SharedAccess
import club.touchtech.openmemeband.ui.AppShell
import club.touchtech.openmemeband.ui.FirstFrame
import club.touchtech.openmemeband.ui.LocalFirstFrame
import club.touchtech.openmemeband.ui.components.SensitiveLockGate
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.settings.SetupSkip
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import club.touchtech.openmemeband.ui.theme.isAppDark
import club.touchtech.openmemeband.ui.today.readTodayAhead
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class MainActivity : ComponentActivity() {
    /** What a page changes is looked after as what the app changes ([OpenMemeBandApp]). */
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = applicationContext.getSharedPreferences(name, mode)

    override fun onStart() {
        super.onStart()
        SensitiveLock.onStart(this)
        updater.cameToFront()
    }

    override fun onStop() {
        super.onStop()
        SensitiveLock.onStop()
        updater.leftFront()
        bandManager.onAppLeft()
    }

    override fun onResume() {
        super.onResume()
        if (PairedDevices.hasPermission(this)) bandManager.onAppOpened()
        // Android doesn't say when a permission changes, so the app looks each time it opens (082).
        applicationContext.features.onAppOpened()
        lifecycleScope.launch { runCatching { PermissionHistory.observe(this@MainActivity) } }
        lifecycleScope.launch(Dispatchers.IO) { runCatching { SharedAccess.refresh(applicationContext) } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Optional lock of sensitive data (085): a cold start with it on opens locked.
        SensitiveLock.onCreate(this)
        // "Add to band QR codes" from another app's share sheet, or what a notification or widget asks for. Only once: not again after
        // rotation, nor days later, when Android's list of recent apps opens the app with the same intent.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
            SharedToApp.take(intent)
            RouteRequest.take(intent)
        }
        readTodayAhead(this)
        // First run (no band or key yet) opens on Setup; afterwards on Today.
        // A small local read, done once before the first frame so the wrong tab never flashes.
        val needsSetup = runCatching {
            runBlocking { bandManager.settings.settings.first().let { it.band == null || it.authKey == null } }
        }.getOrDefault(true) && !SetupSkip.skipped(this)
        val firstFrame = FirstFrame()
        setContent {
            val features: FeaturesViewModel = viewModel()
            val settings by features.settings.collectAsStateWithLifecycle()
            val dark = isAppDark(settings.themeMode)
            // The app's own theme can differ from the phone's, and the clock and battery have to stay readable on it.
            LaunchedEffect(dark) {
                enableEdgeToEdge(
                    SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    SystemBarStyle.auto(Color.argb(0xe6, 0xFF, 0xFF, 0xFF), Color.argb(0x80, 0x1b, 0x1b, 0x1b)) { dark },
                )
            }
            OpenMemeBandTheme(dark, settings.highContrast, settings.reduceMotion) {
                CompositionLocalProvider(LocalFirstFrame provides firstFrame) {
                    SensitiveLockGate { AppShell(startOnSetup = needsSetup) }
                }
            }
        }
        // Behind the lock there is nothing worth the wait.
        if (!SensitiveLock.locked.value) firstFrame.hold(window.decorView)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        SharedToApp.take(intent)
        RouteRequest.take(intent)
    }
}
