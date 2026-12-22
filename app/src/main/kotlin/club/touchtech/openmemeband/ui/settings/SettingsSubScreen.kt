package club.touchtech.openmemeband.ui.settings

import androidx.compose.runtime.Composable
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.ribbon.RibbonTestPage

/** One Settings sub-page, pushed over Settings. */
@Composable
fun SettingsSubScreen(page: SettingsPage) {
    when (page) {
        SettingsPage.HEALTH_TRACKING -> HealthTrackingPage()
        SettingsPage.CONNECTION -> ConnectionPage()
        SettingsPage.DATA_BACKUPS -> DataBackupsPage()
        SettingsPage.DRIVE_BACKUP -> DriveBackupPage()
        SettingsPage.SYNC_INTEGRATIONS -> SyncIntegrationsPage()
        SettingsPage.UPDATES -> UpdatesPage()
        SettingsPage.DEVELOPER -> DeveloperPage()
        SettingsPage.HEART_RATE -> HeartRatePage()
        SettingsPage.SLEEP_TRACKING -> SleepTrackingPage()
        SettingsPage.BLOOD_OXYGEN -> BloodOxygenPage()
        SettingsPage.STRESS -> StressPage()
        SettingsPage.PROFILE -> ProfilePage()
        SettingsPage.HEALTH_CONNECT -> HealthConnectPage()
        SettingsPage.SYNCED_DATA -> SyncedDataPage()
        SettingsPage.IMPORT_MI_FITNESS -> ImportMiFitnessPage()
        SettingsPage.INSPECTOR -> InspectorPage()
        SettingsPage.PERMISSION_HISTORY -> PermissionHistoryPage()
        SettingsPage.RETENTION -> RetentionPage()
        SettingsPage.DIAGNOSTICS -> DiagnosticsPage()
        SettingsPage.GUIDANCE -> GuidancePage()
        SettingsPage.SENSOR_PROFILES -> SensorProfilesPage()
        SettingsPage.BAND_CONDITION -> BandConditionPage()
        SettingsPage.FIRMWARE_MAP -> FirmwareMapPage()
        SettingsPage.IMPORT_TRACKS -> ImportTracksPage()
        SettingsPage.COMPARE_SOURCES -> CompareSourcesPage()
        SettingsPage.MOVE_PHONE -> MovePhonePage()
        SettingsPage.SHARED_ACCESS -> SharedAccessPage()
        SettingsPage.RIBBON_TEST -> RibbonTestPage()
    }
}
