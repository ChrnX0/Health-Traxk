package club.touchtech.openmemeband.features

import android.content.Context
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
            else -> null
        }
    }
    val token = ReflectionHelpers.callConstructor(
        MediaSession.Token::class.java, ClassParameter.from(Int::class.javaPrimitiveType, 10_000), ClassParameter.from(type, session),
    )
    return MediaController(context, token)
}
