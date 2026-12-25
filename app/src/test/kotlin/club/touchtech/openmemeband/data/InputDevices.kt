package club.touchtech.openmemeband.data

import android.content.Context
import android.hardware.input.InputManager
import android.view.InputDevice
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.InputDeviceBuilder
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** The keyboards, mice and remotes that the phone has taken. Whoever listens in the app is told of each that comes or goes: here nobody else does it. */
internal class InputDevices(context: Context) {
    private val input = context.getSystemService(InputManager::class.java)
    private val there = mutableSetOf<Int>()

    /** Android has taken one, and calls it by the name of what it is on. */
    fun taken(name: String, id: Int = BUTTON) {
        val made = InputDeviceBuilder.newBuilder().setId(id).setName(name).setExternal(true).setSources(InputDevice.SOURCE_KEYBOARD).build()
        shadowOf(input).addInputDevice(made)
        there += id
        tell(ADDED, id)
    }

    fun gone(id: Int = BUTTON) {
        shadowOf(input).removeInputDevice(id)
        there -= id
        tell(REMOVED, id)
    }

    /** The phone is the same for the next test. */
    fun forget() = there.toList().forEach(::gone)

    private fun tell(what: Int, id: Int) {
        val all = ReflectionHelpers.callStaticMethod<Any>(Class.forName("android.hardware.input.InputManagerGlobal"), "getInstance")
        val int = Int::class.javaPrimitiveType
        ReflectionHelpers.callInstanceMethod<Unit>(all, "sendMessageToInputDeviceListenersLocked", ClassParameter.from(int, what), ClassParameter.from(int, id))
    }

    companion object {
        /** The button of the band's Camera app. */
        const val BUTTON = 7

        /** How Android's own InputManagerGlobal calls them. */
        private const val ADDED = 1
        private const val REMOVED = 2
    }
}
