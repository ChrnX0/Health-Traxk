package club.touchtech.openmemeband

import androidx.core.graphics.drawable.IconCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.content.pm.ShortcutInfoCompat
import android.app.Application
import android.content.SharedPreferences
import androidx.work.Configuration
import club.touchtech.openmemeband.backup.AppBackup
import club.touchtech.openmemeband.backup.PreferencesTransfer
import club.touchtech.openmemeband.data.BandManager
import club.touchtech.openmemeband.data.CompanionLink
import club.touchtech.openmemeband.data.KeptPreferences
import club.touchtech.openmemeband.data.LastSeenStore
import club.touchtech.openmemeband.data.PlannedWork
import club.touchtech.openmemeband.data.RetentionPrefs
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features.FeatureHub
import club.touchtech.openmemeband.health.BackAfterDamage
import club.touchtech.openmemeband.health.HistoryCheck
import club.touchtech.openmemeband.update.AppUpdater
import club.touchtech.openmemeband.update.UpdateCheck
import club.touchtech.openmemeband.widget.HomeWidgets
import kotlin.concurrent.thread

open class OpenMemeBandApp : Application(), Configuration.Provider {
    val manager: BandManager by lazy { BandManager(this) }
    val features: FeatureHub by lazy { FeatureHub(this, manager) }
    val lastSeen: LastSeenStore by lazy { LastSeenStore(this, manager.link, manager.connection.batteryReadAt) { manager.connection.readyAddress } }
    val updater: AppUpdater by lazy { AppUpdater(this) }

    override val workManagerConfiguration: Configuration get() = PlannedWork.get(this).configuration

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = KeptPreferences.follow(this, super.getSharedPreferences(name, mode))

    /** A long press on the app's icon offers the page of notes. Set from code: the id of the app differs between its builds. */
    private fun offerShortcut() {
        runCatching {
            val note = ShortcutInfoCompat.Builder(this, "intake")
                .setShortLabel(getString(R.string.intake_shortcut))
                .setIcon(IconCompat.createWithResource(this, R.drawable.ic_shortcut_intake))
                .setIntent(RouteRequest.intent(this, RouteRequest.INTAKE))
                .build()
            ShortcutManagerCompat.setDynamicShortcuts(this, listOf(note))
        }
    }

    override fun onCreate() {
        super.onCreate()
        // The log's own comes after it and is asked first, so what closes the app is written down before it opens again.
        BackAfterDamage.install(this)
        LogBook.init(this)
        // Before anything opens the database or reads settings.
        AppBackup.applyPending(this)
        PreferencesTransfer.applyPending(this)
        features.start()
        lastSeen
        HomeWidgets.start(this)
        offerShortcut()
        CompanionLink.observeAll(this)
        manager.resumeIfEnabled()
        thread(name = "retention", isDaemon = true) {
            RetentionPrefs.apply(this)
            HistoryCheck.schedule(this)
            UpdateCheck.schedule(this, updater.enabled && updater.daily.value)
        }
    }
}

val android.content.Context.bandManager: BandManager
    get() = (applicationContext as OpenMemeBandApp).manager

val android.content.Context.features: FeatureHub
    get() = (applicationContext as OpenMemeBandApp).features

val android.content.Context.lastSeen: LastSeenStore
    get() = (applicationContext as OpenMemeBandApp).lastSeen

val android.content.Context.updater: AppUpdater
    get() = (applicationContext as OpenMemeBandApp).updater

/** Closes the app and opens it again, for what can only be done before any part of it runs. */
internal fun android.content.Context.startOver() {
    val launch = packageManager.getLaunchIntentForPackage(packageName) ?: return
    startActivity(android.content.Intent.makeRestartActivityTask(launch.component))
    endProcess()
}

/** A test, which would end with it, puts another in its place. */
internal var endProcess: () -> Unit = { Runtime.getRuntime().exit(0) }
