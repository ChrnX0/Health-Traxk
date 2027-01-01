package club.touchtech.openmemeband.backup

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Whatever the app keeps on the phone goes into its backup, or stays out for a reason that someone thought of. What only the app knew
 * about the band was in neither list, and nobody missed it until a backup was put back on another phone.
 */
class EveryStoreTest {
    private val code = listOf("src/main/kotlin", "app/src/main/kotlin").map(::File).first { it.isDirectory }

    /** What stays out, and why. */
    private val leftOut = mapOf(
        "files/datastore/band.preferences_pb" to "the band's address and its key, which this phone sealed",
        "shared_prefs/setting_memory.xml" to "its choices go as files/band_choices.json, and the history of changes says that it stays here",
        "shared_prefs/setup.xml" to "'not now' was said on this phone",
        "shared_prefs/updates.xml" to "about the app installed here",
        "shared_prefs/band_notifications.xml" to "the notices this phone sent to the band",
        "shared_prefs/band_live_notices.xml" to "the cards that this phone has on the band",
        "shared_prefs/band_link_history.xml" to "how this phone's connection went",
        "shared_prefs/last_live_workout.xml" to "diagnostics",
        "shared_prefs/after_workout.xml" to "diagnostics",
        "shared_prefs/phone_workout_reports.xml" to "diagnostics",
        "shared_prefs/home_walk.xml" to "diagnostics",
        "shared_prefs/calls.xml" to "a call under way",
        "shared_prefs/damaged_history.xml" to "how the history's file on this phone is laid out, and what became of a damaged one",
        "shared_prefs/find_phone.xml" to "the phone rings to be found",
        "shared_prefs/live_workout.xml" to "a workout under way",
        "shared_prefs/phone_workout.xml" to "a workout under way",
        "shared_prefs/resting_session.xml" to "a measurement under way",
        "shared_prefs/strength_rest.xml" to "a rest under way",
        "shared_prefs/pressure_week.xml" to "a week of measuring under way, with the reminders of this phone",
        "shared_prefs/retention.xml" to "a restore must not begin to delete",
        "shared_prefs/sensitive_lock.xml" to "it could lock out a phone that has no screen lock",
        "shared_prefs/morning_notification.xml" to "a notice is turned on for each phone",
        "shared_prefs/bedtime_reminder.xml" to "a notice is turned on for each phone",
        "shared_prefs/note_notice.xml" to "a notice is turned on for each phone",
        "shared_prefs/sentinel_morning.xml" to "a notice is turned on for each phone",
        "shared_prefs/health_connect_install.xml" to "names this installation to Health Connect",
        "shared_prefs/health_connect_sync.xml" to "a count of the work this phone has queued",
        "shared_prefs/night_recordings.xml" to "when to ask each band again",
        "shared_prefs/assistant_vault.xml" to "a secret",
        "shared_prefs/daily_summary.xml" to "whether a summary goes on its own is allowed for each phone",
        "shared_prefs/ask_ai.xml" to "whether questions may be sent to an AI is turned on for each phone",
        "shared_prefs/myair_vault.xml" to "the e-mail and the password of a myAir account, sealed by this phone",
        "shared_prefs/myair.xml" to "whose account it is, and when it was last read from this phone",
        "shared_prefs/airsense_vault.xml" to "the key that the AirSense knows this phone by, sealed by it",
        "shared_prefs/airsense.xml" to "which AirSense this phone is paired with, and how far it was read",
        "shared_prefs/omron_vault.xml" to "the keys that the scale and the blood pressure monitor know this phone by, sealed by it",
        "shared_prefs/omron.xml" to "which scale and monitor this phone is paired with, and whose measurements it takes",
        "shared_prefs/omron_notice.xml" to "what this phone has told about them",
        "shared_prefs/drive_backup.xml" to "secrets",
        "shared_prefs/sync_integrations.xml" to "a sealed address, and a switch for an app of this phone",
        "shared_prefs/home_widgets.xml" to "about this phone's home screen",
        "shared_prefs/favourite_contacts.xml" to "which bands have them, to send them again",
        "files/shared_access.json" to "keys that apps of this phone hold",
        "files/tvs.json" to "the TVs that let this phone in, and the secret they know it by, sealed by this phone",
        "files/permission_history.json" to "about this phone",
        "files/connection_history.json" to "about this phone",
        "files/phone_alarm.json" to "about this phone",
        "files/route_privacy.json" to "the places that a route must hide",
        "files/assistant_log.json" to "what was sent to the assistant",
        "files/daily_summary.json" to "what was sent to the assistant",
        "files/logs/app.log" to "diagnostics",
        "files/recordings" to "up to 1.2 MB a night: who wants one exports it",
        "databases/moments.db" to "who wrote, who called, what played and where the phone was: it never leaves this phone",
        "files/moment_choices.json" to "what the person calls those places, and who is to be left out of it",
    )

    /** Every name found in the code, as a path under the app's data folder, with the file that has it. */
    private val stores: Map<String, String> by lazy {
        code.walk().filter { it.extension == "kt" }.flatMap { file ->
            val text = file.readText()
            PLACES.flatMap { (place, path) ->
                place.findAll(text).map { found ->
                    val name = found.groupValues[1]
                    val constant = Regex("const val $name = \"([^\"]+)\"").find(text)?.groupValues?.get(1)
                    path.format(name.takeIf { it.startsWith("\"") }?.trim('"') ?: constant ?: "{$name}") to file.name
                }
            }
        }.toMap()
    }

    @Test
    fun `every store of the app is in the backup or left out for a reason`() {
        // Files that hand on a name which is found where it is given, and an old list of tasks that the app deletes.
        val handedOn = setOf("files/{name}", "shared_prefs/{name}.xml", "files/{it}")
        val undecided = stores.filterKeys { path -> path !in handedOn && path !in leftOut && !AppBackup.covered(path) && !AppBackup.covered("$path/one") }
        assertEquals(emptyMap<String, String>(), undecided, "add it to AppBackup.PATHS, or here with the reason")
        assertEquals(emptyList<String>(), leftOut.keys.filter { it !in stores }, "no longer a store of the app")
        assertEquals(emptyList<String>(), leftOut.keys.filter(AppBackup::covered), "left out, and yet in the backup")
    }

    @Test
    fun `every path of the backup is a store of the app`() {
        assertEquals(emptyList<String>(), AppBackup.PATHS.filter { it.trimEnd('/') !in stores && it != "databases/health.db-wal" }, "never written, so never in a backup")
    }

    @Test
    fun `a backup made by any older version is still taken`() {
        val known = AppBackup.PATHS + AppBackup.FORMER
        assertEquals(emptyList<String>(), EVER.filter { it !in known }, "gone from AppBackup.PATHS: it goes to AppBackup.FORMER, or every backup made before is refused as one of a newer version")
        assertEquals(emptyList<String>(), known.filter { it !in EVER }, "new in a backup: write it in EVER, which never gets shorter")
        assertEquals(emptyList<String>(), AppBackup.FORMER.filter { it in stores }, "the app keeps it again: it goes back to AppBackup.PATHS")
        // The settings on their own have a list of their own, with the same trap, and none ever left it.
        assertEquals(emptyList<String>(), SETTINGS_EVER.filter { it !in PreferencesTransfer.PATHS }, "older files of settings are refused without it")
        assertEquals(emptyList<String>(), PreferencesTransfer.PATHS.filter { it !in SETTINGS_EVER }, "new among the settings: write it in SETTINGS_EVER")
    }

    private companion object {
        /** Where a name of a store stands in the code, and the path it makes. */
        val PLACES = listOf(
            Regex("getSharedPreferences\\((\"[^\"]+\"|\\w+)") to "shared_prefs/%s.xml",
            Regex("ShownOnBands\\(context, (\"[^\"]+\")") to "shared_prefs/%s.xml",
            Regex("(?:JsonFile|BandStateLog)\\((\"[^\"]+\"|\\w+)\\)") to "files/%s",
            Regex("File\\((?:context\\.)?filesDir, (\"[^\"]+\"|\\w+)\\)") to "files/%s",
            // Never the library's own preferencesDataStore: on a full phone each change would go back by itself.
            Regex("by keptSettings\\((\"[^\"]+\")\\)") to "files/datastore/%s.preferences_pb",
            Regex("SQLiteOpenHelper\\(context, (\"[^\"]+\")") to "databases/%s",
        )

        /** All that a backup ever held, in any version. */
        val EVER = listOf(
            "databases/health.db",
            "databases/health.db-wal",
            "files/datastore/features.preferences_pb",
            "files/qr_codes.json",
            "files/cycle.json",
            "files/sleep_diary.json", "files/intake.json", "files/day_notes.json", "files/labs.json", "files/heart_score.json",
            "files/sleep_adjustments.json",
            "files/sleep_marks.json",
            "files/personal_alerts.json",
            "files/irregular_rhythm.json",
            "files/sport_zones.json",
            "files/work_week.json",
            "files/days_off.json",
            "files/evenings.json",
            "files/records.json",
            "files/felt_effort.json",
            "files/typed_body.json",
            "files/workout_suggestions.json",
            "files/training_plan.json",
            "files/strength_log.json",
            "files/exercise_muscles.json",
            "files/rest_times.json",
            "files/rep_goals.json",
            "files/weekly_exercise.json",
            "files/competed_lifts.json",
            "files/wellbeing.json",
            "files/home_tests.json",
            "files/guidance.json",
            "files/readiness_feedback.json",
            "files/wrist_questions.json",
            "files/life_modes.json",
            "files/discoveries.json",
            "files/battery_log.json",
            "files/wear_log.json",
            "files/sleep_signal_log.json",
            "files/automation_rules.json",
            "files/automation_log.json",
            "files/sensor_profile.json",
            "files/traxk_band.json",
            "files/vibrations.json",
            "files/firmware_answers.json",
            "files/band_choices.json",
            "files/face-previews/",
            "files/photo_face.json",
            "files/photo-face/",
            "shared_prefs/activity_sync.xml",
            "shared_prefs/band_sync_plan.xml",
            "shared_prefs/band_card.xml",
            "shared_prefs/band_support.xml",
            "shared_prefs/calendar_feed.xml",
            "shared_prefs/health_connect.xml",
            "shared_prefs/phone_gps.xml",
            "shared_prefs/star_nudge.xml",
            "shared_prefs/sleep_notes.xml",
            "shared_prefs/sleep_briefing.xml",
        )

        /** All that a file of the settings on their own ever held. */
        val SETTINGS_EVER = listOf(
            "files/datastore/features.preferences_pb",
            "files/band_choices.json",
            "files/days_off.json",
            "files/guidance.json",
            "files/readiness_feedback.json",
            "files/sport_zones.json",
            "files/vibrations.json",
            "files/work_week.json",
            "shared_prefs/band_sync_plan.xml",
            "shared_prefs/phone_gps.xml",
            "shared_prefs/sleep_briefing.xml",
        )
    }
}
