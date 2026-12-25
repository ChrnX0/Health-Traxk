package club.touchtech.openmemeband.data

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.telecom.TelecomManager
import android.telephony.PhoneStateListener
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowSmsManager
import org.robolectric.shadows.ShadowTelecomManager
import org.robolectric.shadows.ShadowTelephonyManager

/** The phone's own calls. The app hears of them the way it does on a phone, and may end or take one. Set who calls from the main thread. */
@Implements(TelecomManager::class)
class ShadowPhoneCalls : ShadowTelecomManager() {
    /**
     * As Android documents it: "If there is a single call and it is ringing, calling this method rejects the ringing call.
     * Otherwise, the foreground (active) call is ended preferentially." A call that an app has with its own people is left alone: seen
     * on Android 17, which says that it wasn't ended, and nothing at all of one that wasn't answered.
     */
    @Implementation
    override fun endCall(): Boolean = if (ofAnApp) false else if (onTheLine != null) hangUp() else turnDown()

    @Implementation
    public override fun acceptRingingCall() {
        if (!ofAnApp) answer()
    }

    companion object {
        /** Who the user is talking to. */
        @Volatile var onTheLine: String? = null
            private set

        /** Who is calling: "" when the number is hidden. */
        @Volatile var ringing: String? = null
            private set

        /** The one that rings or goes on is of another app, which has Android know of it. */
        private var ofAnApp = false

        /** The state last told of. Android tells of changes only: not that the first of two calls ended while the second rings. */
        private var told: String? = null

        fun ring(number: String, otherCard: Boolean = false) {
            ofAnApp = false
            ringing = number
            tell(otherCard)
        }

        /** Another app has Android know that it is being called: the phone rings, and nobody is told that it is an app's call. */
        fun ringForAnApp() {
            ofAnApp = true
            ringing = ""
            tell()
        }

        /** The user calls someone. */
        fun dial(number: String) {
            onTheLine = number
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

        /** What the calls are doing, on whichever SIM card. */
        val state get() = when {
            ringing != null -> TelephonyManager.CALL_STATE_RINGING
            onTheLine != null -> TelephonyManager.CALL_STATE_OFFHOOK
            else -> TelephonyManager.CALL_STATE_IDLE
        }

        fun may(permission: String) = RuntimeEnvironment.getApplication().checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

        /** Says it twice, as Android does: first to everyone, then with the number, "" when it is hidden, to an app that may see the call log. */
        private fun tell(otherCard: Boolean = false) {
            val number = ringing
            val state = when (state) {
                TelephonyManager.CALL_STATE_RINGING -> TelephonyManager.EXTRA_STATE_RINGING
                TelephonyManager.CALL_STATE_OFFHOOK -> TelephonyManager.EXTRA_STATE_OFFHOOK
                else -> TelephonyManager.EXTRA_STATE_IDLE
            }
            val app = RuntimeEnvironment.getApplication()
            val seesLog = may(Manifest.permission.READ_CALL_LOG)
            // Who begins to listen by a PhoneStateListener is told of this at once. Of a call on the other SIM card it isn't.
            if (!otherCard) shadowOf(app.getSystemService(TelephonyManager::class.java)).setCallState(this.state, if (seesLog) number.orEmpty() else "")
            app.getSystemService(AudioManager::class.java).mode = when {
                onTheLine != null -> AudioManager.MODE_IN_CALL
                number != null -> AudioManager.MODE_RINGTONE
                else -> AudioManager.MODE_NORMAL
            }
            if (state == told) return
            told = state
            Handler(Looper.getMainLooper()).postDelayed({
                val said = Intent(TelephonyManager.ACTION_PHONE_STATE_CHANGED).putExtra(TelephonyManager.EXTRA_STATE, state)
                app.sendBroadcast(said)
                @Suppress("DEPRECATION")
                if (seesLog) app.sendBroadcast(Intent(said).putExtra(TelephonyManager.EXTRA_INCOMING_NUMBER, number.orEmpty()))
            }, TELL_MS)
        }

        /** Android takes a moment to tell the apps. */
        private const val TELL_MS = 150L

        /** Nobody calls and nobody is on the line. */
        fun quiet() {
            ofAnApp = false
            onTheLine = null
            ringing = null
            told = null
        }
    }
}

/** What the calls are doing is told only to an app that may know, as since Android 12. */
@Implements(TelephonyManager::class)
class ShadowCallState : ShadowTelephonyManager() {
    @Implementation
    public override fun getCallState(): Int {
        ask()
        return ShadowPhoneCalls.state
    }

    @Implementation
    public override fun listen(listener: PhoneStateListener, flags: Int) {
        if (flags != PhoneStateListener.LISTEN_NONE) ask()
        super.listen(listener, flags)
    }

    private fun ask() {
        if (!ShadowPhoneCalls.may(Manifest.permission.READ_PHONE_STATE)) throw SecurityException("READ_PHONE_STATE")
    }
}

/** Text messages as a phone with a SIM card sends them: Robolectric's phone says that it can't. */
@Implements(SmsManager::class)
class ShadowTextMessages : ShadowSmsManager() {
    @Implementation
    fun divideMessage(text: String): ArrayList<String> = arrayListOf(text)
}
