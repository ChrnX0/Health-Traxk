package club.touchtech.openmemeband.features

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSession
import android.os.Binder
import java.lang.reflect.Proxy
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** A media app called [name], as Android hands it to whoever watches the players. It only notes what it is [asked] to do. */
internal fun mediaApp(context: Context, name: String, asked: (String) -> Unit = {}): MediaController {
    val binder = Binder()
    val type = Class.forName("android.media.session.ISessionController")
    val session = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { me, method, args ->
        when (method.name) {
            "asBinder" -> binder
            "getPackageName" -> name
            "hashCode" -> System.identityHashCode(me)
            "equals" -> me === args[0]
            "toString" -> name
            "play", "pause", "next", "previous" -> null.also { asked(method.name) }
            "setVolumeTo" -> null.also { asked("volume ${args.firstNotNullOf { it as? Int }}") }
            "adjustVolume" -> null.also { asked(if (args.firstNotNullOf { it as? Int } == AudioManager.ADJUST_RAISE) "louder" else "quieter") }
            else -> null
        }
    }
    val token = ReflectionHelpers.callConstructor(
        MediaSession.Token::class.java, ClassParameter.from(Int::class.javaPrimitiveType, 10_000), ClassParameter.from(type, session),
    )
    return MediaController(context, token)
}

/** Where a media app plays and how loud, as Android tells it: [outside] the phone, on a television or a speaker of the house, or on it. */
internal fun playbackInfo(outside: Boolean, control: Int, max: Int, now: Int, attributes: AudioAttributes): MediaController.PlaybackInfo = ReflectionHelpers.callConstructor(
    MediaController.PlaybackInfo::class.java,
    ClassParameter.from(Int::class.javaPrimitiveType, if (outside) MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE else MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL),
    ClassParameter.from(Int::class.javaPrimitiveType, control),
    ClassParameter.from(Int::class.javaPrimitiveType, max),
    ClassParameter.from(Int::class.javaPrimitiveType, now),
    ClassParameter.from(AudioAttributes::class.java, attributes),
    ClassParameter.from(String::class.java, null),
)
