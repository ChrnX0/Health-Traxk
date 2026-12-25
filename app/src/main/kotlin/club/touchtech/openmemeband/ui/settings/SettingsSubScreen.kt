package club.touchtech.openmemeband.ui.settings

import androidx.compose.runtime.Composable
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.workouts.WristRecordsPage

/** One Settings sub-page, pushed over Settings. */
@Composable
fun SettingsSubScreen(page: SettingsPage) {
    when (page) {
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
        SettingsPage.BAND_USE -> BandUsePage()
        SettingsPage.FIRMWARE_MAP -> FirmwareMapPage()
        SettingsPage.IMPORT_TRACKS -> ImportTracksPage()
        SettingsPage.COMPARE_SOURCES -> CompareSourcesPage()
        SettingsPage.OTHER_APPS -> OtherAppsPage()
        SettingsPage.MOVE_PHONE -> MovePhonePage()
        SettingsPage.SHARED_ACCESS -> SharedAccessPage()
        SettingsPage.LIGHT_MOVEMENT -> LightMovementPage()
        SettingsPage.DIARY_REMINDER -> DiaryReminderPage()
        SettingsPage.WRIST_RECORDS -> WristRecordsPage()
        SettingsPage.CAMERA_BUTTON -> CameraButtonPage()
    }
}
