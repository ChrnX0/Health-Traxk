package club.touchtech.openmemeband.data

import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowSmsManager
import org.robolectric.shadows.ShadowTelecomManager

/** The phone's own calls. The app hears of them the way it does on a phone, and may end or take one. Set who calls from the main thread. */
@Implements(TelecomManager::class)
class ShadowPhoneCalls : ShadowTelecomManager() {
    /**
     * As Android documents it: "If there is a single call and it is ringing, calling this method rejects the ringing call.
     * Otherwise, the foreground (active) call is ended preferentially."
     */
    @Implementation
    override fun endCall(): Boolean = if (onTheLine != null) hangUp() else turnDown()

    @Implementation
    public override fun acceptRingingCall() = answer()

    companion object {
        /** Who the user is talking to. */
        @Volatile var onTheLine: String? = null
            private set

        /** Who is calling. */
        @Volatile var ringing: String? = null
            private set

        /** The state last told of. Android tells of changes only: not that the first of two calls ended while the second rings. */
        private var told: String? = null

        fun ring(number: String) {
            ringing = number
            tell()
        }

        fun answer() {
            onTheLine = ringing ?: return
            ringing = null
            tell()
        }

        fun turnDown(): Boolean {
            if (ringing == null) return false
            ringing = null
            tell()
            return true
        }

        /** Whoever is on the line hangs up, or the app does. */
        fun hangUp(): Boolean {
            if (onTheLine == null) return false
            onTheLine = null
            tell()
            return true
        }

        /** Says it twice while it rings: first to everyone, then with the number to an app that may see the call log. */
        private fun tell() {
            val number = ringing
            val state = when {
                number != null -> TelephonyManager.EXTRA_STATE_RINGING
                onTheLine != null -> TelephonyManager.EXTRA_STATE_OFFHOOK
                else -> TelephonyManager.EXTRA_STATE_IDLE
            }
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.getSystemService(TelephonyManager::class.java)).setCallState(
                when (state) {
                    TelephonyManager.EXTRA_STATE_RINGING -> TelephonyManager.CALL_STATE_RINGING
                    TelephonyManager.EXTRA_STATE_OFFHOOK -> TelephonyManager.CALL_STATE_OFFHOOK
                    else -> TelephonyManager.CALL_STATE_IDLE
                },
            )
            app.getSystemService(AudioManager::class.java).mode = when {
                onTheLine != null -> AudioManager.MODE_IN_CALL
                number != null -> AudioManager.MODE_RINGTONE
                else -> AudioManager.MODE_NORMAL
            }
            if (state == told) return
            told = state
            Handler(Looper.getMainLooper()).postDelayed({
                for (known in listOfNotNull("", number)) {
                    val said = Intent(TelephonyManager.ACTION_PHONE_STATE_CHANGED).putExtra(TelephonyManager.EXTRA_STATE, state)
                    @Suppress("DEPRECATION")
                    if (known.isNotEmpty()) said.putExtra(TelephonyManager.EXTRA_INCOMING_NUMBER, known)
                    app.sendBroadcast(said)
                }
            }, TELL_MS)
        }

        /** Android takes a moment to tell the apps. */
        private const val TELL_MS = 150L

        /** Nobody calls and nobody is on the line. */
        fun quiet() {
            onTheLine = null
            ringing = null
            told = null
        }
    }
}

/** Text messages as a phone with a SIM card sends them: Robolectric's phone says that it can't. */
@Implements(SmsManager::class)
class ShadowTextMessages : ShadowSmsManager() {
    @Implementation
    fun divideMessage(text: String): ArrayList<String> = arrayListOf(text)
}
