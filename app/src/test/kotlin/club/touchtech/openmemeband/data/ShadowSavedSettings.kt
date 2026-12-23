package club.touchtech.openmemeband.data

import org.robolectric.annotation.Implements

/**
 * Saves with `apply()` as a phone does: the file is written later, and the caller goes on.
 *
 * Robolectric's own version makes the caller wait for every save under way in the process, and between two tests it throws
 * those away. A thread caught in between waits forever, and it is one of the few that run the background work of every
 * test that follows.
 */
@Implements(className = "android.app.SharedPreferencesImpl\$EditorImpl", isInAndroidSdk = false)
class ShadowSavedSettings
