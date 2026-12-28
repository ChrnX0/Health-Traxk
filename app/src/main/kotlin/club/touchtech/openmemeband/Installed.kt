package club.touchtech.openmemeband

import android.content.Context
import android.content.pm.PackageInfo

/**
 * This app as Android has it installed. Its version is asked for here and never taken from BuildConfig: what is published is the very APK that
 * a check has tried, with another version written in its manifest (tools/ci/renumber.py), and the code still has the one of the check.
 */
internal val Context.installed: PackageInfo get() = packageManager.getPackageInfo(packageName, 0)
