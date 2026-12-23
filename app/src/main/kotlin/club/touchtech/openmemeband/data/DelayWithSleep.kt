package club.touchtech.openmemeband.data

import android.os.SystemClock
import kotlinx.coroutines.delay

/**
 * delay() stands still while the phone sleeps: an hour that began in the evening still has most of it to go in the morning. This
 * one counts the sleep too. It doesn't wake the phone: it ends within [lookMillis] of the phone waking up by itself.
 */
suspend fun delayWithSleep(millis: Long, lookMillis: Long = 15_000L) {
    val until = SystemClock.elapsedRealtime() + millis
    while (true) {
        val left = until - SystemClock.elapsedRealtime()
        if (left <= 0) return
        delay(minOf(left, lookMillis))
    }
}
