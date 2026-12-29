package club.touchtech.openmemeband.backup

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AppBackupPolicyTest {
    @Test
    fun `covered accepts allowed backup paths including sleep diary and adjustments`() {
        assertTrue(AppBackup.covered("databases/health.db"))
        assertTrue(AppBackup.covered("files/sleep_diary.json"))
        assertTrue(AppBackup.covered("files/sleep_adjustments.json"))
        assertTrue(AppBackup.covered("files/discoveries.json"))
        assertTrue(AppBackup.covered("files/traxk_band.json"))
        // The band never sends a rhythm back, so this is the only copy.
        assertTrue(AppBackup.covered("files/vibrations.json"))
        // Or a phone restored from it would tell again of what was told before.
        assertTrue(AppBackup.covered("files/irregular_rhythm.json"))
        // Nor does it send the days off back.
        assertTrue(AppBackup.covered("files/days_off.json"))
        // Nor what it was asked to check. The history of changes stays on this phone, as its page says.
        assertTrue(AppBackup.covered("files/band_choices.json"))
        assertFalse(AppBackup.covered("shared_prefs/setting_memory.xml"))
        // Nobody else knows which workouts the user took out of the records.
        assertTrue(AppBackup.covered("files/records.json"))
        // Nor what they said that an exercise trains.
        assertTrue(AppBackup.covered("files/exercise_muscles.json"))
        // Nor how hard each of them was to the user.
        assertTrue(AppBackup.covered("files/felt_effort.json"))
        assertTrue(AppBackup.covered("files/typed_body.json"))
        // Nor how long they rest after a set of each exercise.
        assertTrue(AppBackup.covered("files/rest_times.json"))
        // Nor how many repetitions they go for in each.
        assertTrue(AppBackup.covered("files/rep_goals.json"))
        // Nor how much exercise they say that they get.
        assertTrue(AppBackup.covered("files/weekly_exercise.json"))
        // Nor which of the lifts that people compete in they say that an exercise is.
        assertTrue(AppBackup.covered("files/competed_lifts.json"))
        assertTrue(AppBackup.covered("files/face-previews/face1.png"))
        // The band doesn't send a face back either, and the photos may have left the gallery.
        assertTrue(AppBackup.covered("files/photo_face.json"))
        assertTrue(AppBackup.covered("files/photo-face/1.jpg"))
        assertTrue(AppBackup.covered("shared_prefs/activity_sync.xml"))
        assertTrue(AppBackup.covered("shared_prefs/health_connect.xml"))
    }

    @Test
    fun `covered rejects traversal, secrets, and assistant logs`() {
        assertFalse(AppBackup.covered("../databases/health.db"))
        assertFalse(AppBackup.covered("/databases/health.db"))
        assertFalse(AppBackup.covered("files\\sleep_diary.json"))
        assertFalse(AppBackup.covered("shared_prefs/drive_backup.xml"))
        assertFalse(AppBackup.covered("shared_prefs/assistant_vault.xml"))
        assertFalse(AppBackup.covered("files/assistant_log.json"))
        assertFalse(AppBackup.covered("files/connection_history.json"))
        assertFalse(AppBackup.covered("files/route_privacy.json"))
        assertFalse(AppBackup.covered("shared_prefs/morning_notification.xml"))
        assertFalse(AppBackup.covered("shared_prefs/resting_session.xml"))
        assertFalse(AppBackup.covered("shared_prefs/bedtime_reminder.xml"))
        // Lock of sensitive data (085): a restored backup must never lock out a phone without a screen lock.
        assertFalse(AppBackup.covered("shared_prefs/sensitive_lock.xml"))
        assertFalse(AppBackup.covered("files/face-previews/"))
        // About this phone (082), and a restore must not start deleting (083).
        assertFalse(AppBackup.covered("files/permission_history.json"))
        assertFalse(AppBackup.covered("files/phone_alarm.json"))
        assertFalse(AppBackup.covered("shared_prefs/retention.xml"))
        // The account of the CPAP: a password, and whose nights are here.
        assertFalse(AppBackup.covered("shared_prefs/myair_vault.xml"))
        assertFalse(AppBackup.covered("shared_prefs/myair.xml"))
        // The keys of the scale and of the blood pressure monitor open them only to this phone.
        assertFalse(AppBackup.covered("shared_prefs/omron_vault.xml"))
        assertFalse(AppBackup.covered("shared_prefs/omron.xml"))
        // Keys other apps hold for this phone (051).
        assertFalse(AppBackup.covered("files/shared_access.json"))
    }

    @Test
    fun `settings on their own are part of a full backup and hold no data`() {
        assertTrue(PreferencesTransfer.PATHS.all(AppBackup::covered))
        assertTrue("files/vibrations.json" in PreferencesTransfer.PATHS)
        assertTrue("files/days_off.json" in PreferencesTransfer.PATHS)
        assertTrue(PreferencesTransfer.PATHS.none { it.startsWith("databases/") || "health_connect" in it || "activity_sync" in it })
    }
}
