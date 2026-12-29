package club.touchtech.openmemeband.ui.band

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.BundledApp
import club.touchtech.openmemeband.features.BundledApps
import club.touchtech.openmemeband.features.MapsNavigation
import club.touchtech.openmemeband.features.QrCodes
import club.touchtech.openmemeband.features.TraxkBandApp
import club.touchtech.openmemeband.tv.TvBandApp
import club.touchtech.openmemeband.ui.nav.Route

/** The band apps of this project, in the order they are offered. The phone has its own names for them, and a page for each. */
internal enum class OurApp(
    val packageName: String,
    /** The one inside this APK: null in builds without it. */
    val carried: (Context) -> BundledApp?,
    @param:StringRes val title: Int,
    /** What it is for, where it isn't on the band yet. */
    @param:StringRes val offer: Int,
    /** What its page has, where it is. */
    @param:StringRes val sub: Int,
    @param:DrawableRes val icon: Int,
    val route: Route,
) {
    TRAXK(TraxkBandApp.APP, { BundledApps.traxk(it) }, R.string.traxk_band_title, R.string.traxk_band_desc, R.string.traxk_band_open, R.drawable.ic_watch, Route.TraxkBand),
    TV(TvBandApp.APP, { BundledApps.tv(it) }, R.string.tv_title, R.string.tv_desc, R.string.tv_open, R.drawable.ic_tv, Route.TvRemote),
    NAVIGATE(
        MapsNavigation.NAV_APP, { BundledApps.nav(it) }, R.string.band_nav_app_name, R.string.band_nav_app_desc, R.string.band_nav_app_settings, R.drawable.ic_navigation,
        Route.Navigation,
    ),
    QR_CODES(QrCodes.APP, { BundledApps.qr(it) }, R.string.qrc_title, R.string.qrc_app_desc, R.string.qrc_app_open, R.drawable.ic_qr_code, Route.QrCodes),
}
