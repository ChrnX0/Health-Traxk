package club.touchtech.openmemeband.ui

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import club.touchtech.openmemeband.backup.PhoneMove
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.protocol.tv.SimulatedTv
import club.touchtech.openmemeband.tv.FoundTv
import club.touchtech.openmemeband.tv.Pairing
import club.touchtech.openmemeband.tv.PretendHouse
import club.touchtech.openmemeband.tv.RemoteState
import club.touchtech.openmemeband.tv.SavedTv
import club.touchtech.openmemeband.tv.TvFeature
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/**
 * The real app in a house with TVs, which speak as one with Google TV does. Only what Android does is played: finding them on the network and
 * reaching their address. While one is plugged in, time goes by as it is, for the app and the TV talk through real sockets.
 */
abstract class RealTv : RealUse() {
    internal val house = PretendHouse { PhoneMove.needsPermission(app) }

    /** Until the app of this test is gone: on its way out it would look for its TV in the house of whoever runs the tests. */
    @get:Rule
    val movedIn = object : ExternalResource() {
        override fun before() {
            TvFeature.replacement = house
        }

        override fun after() {
            TvFeature.replacement = null
        }
    }

    @Before
    fun getTheKeys() {
        SoftwareKeyStore.install()
        SoftwareKeyStore.broken = false
    }

    /** The page stays as the test left it, to be looked at. What goes on behind it ends. */
    @After
    fun moveOut() {
        leave()
        app.features.tv.pairer.stop()
        app.features.tv.remote.rest()
        house.close()
        SoftwareKeyStore.broken = false
    }

    /** A TV that is on, at [host], which the network calls [name]: null when it doesn't tell of it. */
    internal fun tv(name: String?, host: String, mac: String = "AA:BB:CC:DD:EE:" + host.substringAfterLast('.')): SimulatedTv = house.put(SimulatedTv("Chromecast", mac), host, name)

    /** [tv] was paired before, and is the one in use. */
    internal fun paired(tv: SimulatedTv, name: String, host: String): SavedTv {
        val pairer = app.features.tv.pairer
        pairer.begin(FoundTv(name, host, tv.mac))
        assertTrue("${pairer.state.value}", await { pairer.state.value is Pairing.Code })
        pairer.code(tv.code!!)
        assertTrue("${pairer.state.value}", await { pairer.state.value is Pairing.Done })
        val saved = (pairer.state.value as Pairing.Done).tv
        pairer.stop()
        assertTrue("${app.features.tv.remote.state.value}", await { app.features.tv.remote.state.value is RemoteState.Ready })
        app.features.tv.remote.rest()
        return saved
    }

    protected fun onSheet(text: String): Boolean = inFront().any { text in words(it) }

    protected fun assertOnSheet(text: String) {
        assertTrue("'$text' is not on the sheet: ${inFront().map(::words).filter { it.isNotEmpty() }.distinct()}", await { onSheet(text) })
    }

    protected fun assertOffSheet(text: String) {
        assertTrue("'$text' is still on the sheet: ${inFront().map(::words).filter { it.isNotEmpty() }.distinct()}", await { !onSheet(text) })
    }

    /** No sheet is over the page any more. */
    protected fun assertClosed() = assertGone("Alça do painel")

    /** The person answers Android's question about a permission, [after] this many milliseconds. */
    protected fun answer(yes: Boolean, after: Long = 2_000) {
        val asked = shadowOf(activity).lastRequestedPermission
        assertEquals("the question", "android.content.pm.action.REQUEST_PERMISSIONS", shadowOf(activity).nextStartedActivity?.action)
        ShadowSystemClock.advanceBy(Duration.ofMillis(after))
        if (yes) shadowOf(app).grantPermissions(*asked.requestedPermissions)
        val said = Intent().putExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES", asked.requestedPermissions).putExtra(
            "android.content.pm.extra.REQUEST_PERMISSIONS_RESULTS",
            IntArray(asked.requestedPermissions.size) { if (yes) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED },
        )
        ReflectionHelpers.callInstanceMethod<Unit>(
            Activity::class.java, activity, "dispatchRequestPermissionsResult",
            ClassParameter.from(Int::class.javaPrimitiveType!!, asked.requestCode), ClassParameter.from(Intent::class.java, said),
        )
        settle(600)
    }

    /** Android's windows that opened before this don't count. */
    protected fun forgetWhatWasOpened() {
        generateSequence { shadowOf(activity).nextStartedActivity }.count()
        generateSequence { shadowOf(activity).nextStartedActivityForResult }.count()
    }
}
