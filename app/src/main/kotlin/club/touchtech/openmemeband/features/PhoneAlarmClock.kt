package club.touchtech.openmemeband.features

/** An alarm of the phone's that rings now. [since] is in seconds and tells one ringing from the next; [heard] once its sound was noticed. */
data class PhoneRinging(val since: Long, val heard: Boolean = false)

/** The two buttons an alarm has, on the phone and on the wrist. */
enum class AlarmButton { OFF, SNOOZE }
