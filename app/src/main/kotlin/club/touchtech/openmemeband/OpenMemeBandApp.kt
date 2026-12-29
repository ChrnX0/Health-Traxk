package club.touchtech.openmemeband

import android.app.Application
import androidx.work.Configuration
import club.touchtech.openmemeband.backup.AppBackup
import club.touchtech.openmemeband.backup.PreferencesTransfer
import club.touchtech.openmemeband.data.BandManager
import club.touchtech.openmemeband.data.CompanionLink
import club.touchtech.openmemeband.data.LastSeenStore
import club.touchtech.openmemeband.data.RetentionPrefs
import club.touchtech.openmemeband.data.StarNudge
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features.FeatureHub
import club.touchtech.openmemeband.health.BackAfterDamage
import club.touchtech.openmemeband.health.HistoryCheck
import club.touchtech.openmemeband.health.plannedWork
import club.touchtech.openmemeband.update.AppUpdater
import club.touchtech.openmemeband.widget.HomeWidgets
import kotlin.concurrent.thread

class OpenMemeBandApp : Application(), Configuration.Provider {
    val manager: BandManager by lazy { BandManager(this) }
    val features: FeatureHub by lazy { FeatureHub(this, manager) }
    val lastSeen: LastSeenStore by lazy { LastSeenStore(this, manager.link, manager.connection.batteryReadAt) { manager.connection.readyAddress } }
    val starNudge: StarNudge by lazy { StarNudge(this, manager.link) }
    val updater: AppUpdater by lazy { AppUpdater(this) }

    override val workManagerConfiguration: Configuration get() = plannedWork()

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
        starNudge
        HomeWidgets.start(this)
        CompanionLink.observeAll(this)
        manager.resumeIfEnabled()
        thread(name = "retention", isDaemon = true) {
            RetentionPrefs.apply(this)
            HistoryCheck.schedule(this)
        }
    }
}

val android.content.Context.bandManager: BandManager
    get() = (applicationContext as OpenMemeBandApp).manager

val android.content.Context.features: FeatureHub
    get() = (applicationContext as OpenMemeBandApp).features

val android.content.Context.lastSeen: LastSeenStore
    get() = (applicationContext as OpenMemeBandApp).lastSeen

val android.content.Context.starNudge: StarNudge
    get() = (applicationContext as OpenMemeBandApp).starNudge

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
