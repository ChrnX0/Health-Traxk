package club.touchtech.openmemeband.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationCompat.Metric.FixedInt
import androidx.core.app.NotificationCompat.Metric.FixedText
import androidx.core.app.NotificationCompat.Metric.TimeDifference
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.health.HomeWalk
import club.touchtech.openmemeband.health.HomeWalk.End
import club.touchtech.openmemeband.protocol.hometest.WalkRun.Stage
import club.touchtech.openmemeband.says
import club.touchtech.openmemeband.service.NoticeRoom.Beside
import club.touchtech.openmemeband.ui.components.NO_FIGURE

/**
 * What a walk of six minutes looks like among the notifications, for whoever takes the phone out of the pocket: how long it still goes on, how far it was and
 * the pulse, and then what came of it. As a live update, like a workout's: see [WorkoutNotification].
 */
internal class WalkNotification(private val context: Context) {
    /** All that is seen of a walk. The clock counts by itself. */
    data class Shown(val stage: Stage, val until: Long?, val metres: Int?, val pulse: Int?, val end: End?) {
        /** Nothing happened since [before]: that would be told at once. */
        fun onlyNumbersMoved(before: Shown?): Boolean = before != null && (pulse == null) == (before.pulse == null) && copy(metres = before.metres, pulse = before.pulse) == before
    }

    private val room = NoticeRoom(context)

    /** Null before a walk begins. One that is over still goes on here for as long as its result isn't written down. */
    fun shown(walk: HomeWalk.State?): Shown? = when {
        walk == null || walk.stage == Stage.LOOKING -> null
        walk.stage != Stage.OVER -> Shown(walk.stage, walk.until, walk.metres, walk.pulse, end = null)
        walk.end == null -> Shown(Stage.RECOVERY, null, walk.metres, walk.pulse, end = null)
        else -> Shown(Stage.OVER, null, walk.metres, null, walk.end)
    }

    fun build(shown: Shown, swiped: PendingIntent): Notification {
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.home_tests_channel), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
        )
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(RouteRequest.onTap(context, HomeWalkService.ID, if (shown.end is End.Kept) RouteRequest.WALK_TEST else RouteRequest.WALK_RUN))
        if (shown.end != null) builder.result(shown.end, shown.metres ?: 0) else builder.underWay(shown, swiped)
        return builder.build()
    }

    private fun NotificationCompat.Builder.result(end: End, metres: Int) {
        val (titles, text) = when (end) {
            is End.Kept -> listOf(R.string.home_walk_notice_done, R.string.home_walk_notice_done_short) to R.string.home_walk_notice_done_text
            End.Unmeasured -> listOf(R.string.home_walk_notice_unmeasured, R.string.home_walk_notice_unmeasured_short) to R.string.home_walk_notice_unmeasured_text
            End.NotKept -> listOf(R.string.home_walk_notice_not_kept, R.string.home_walk_notice_not_kept_short) to R.string.home_walk_notice_not_kept_text
        }
        // It comes as the walk ends, and without its time there is more room for the metres.
        setContentTitle(room.title(titles.map { context.getString(it, metres) }, Beside.NOTHING)).says(context.getString(text, metres)).setAutoCancel(true).setShowWhen(false)
    }

    private fun NotificationCompat.Builder.underWay(shown: Shown, swiped: PendingIntent) {
        val numbers = room.sideBySide
        val titles = texts(
            when (shown.stage) {
                Stage.COUNTDOWN -> listOf(R.string.home_walk_notice_ready)
                Stage.RECOVERY -> listOf(R.string.home_walk_notice_still, R.string.home_walk_notice_still_short)
                else -> listOf(R.string.home_walk_notice, R.string.home_walk_notice_short)
            },
        )
        val title = room.title(titles, if (numbers) Beside.APP_NAME else Beside.TIME)
        val metres = shown.metres?.let { context.getString(R.string.home_walk_notice_metres_value, it) } ?: context.getString(R.string.home_walk_notice_metres_none)
        val pulse = shown.pulse?.let { context.getString(R.string.workouts_value_bpm, it) }
        // Closed, there is one line for it: as much as is whole there.
        val lines = if (shown.stage == Stage.COUNTDOWN) {
            texts(listOf(R.string.home_walk_notice_ready_text, R.string.home_walk_notice_ready_short, R.string.home_walk_notice_ready_shortest))
        } else {
            listOf(listOfNotNull(metres, pulse).joinToString("\u00A0· "), metres)
        }
        setContentTitle(title)
        says(room.line(lines), whole = listOfNotNull(titles.first().takeIf { it != title }, lines.first()).joinToString("\n"))
        setOngoing(true)
        setShowWhen(false)
        setDeleteIntent(swiped)
        setRequestPromotedOngoing(true)
        addExtras(Bundle().apply { putBoolean(WorkoutNotification.SAMSUNG_LIVE, true) })
        if (numbers) {
            setStyle(NotificationCompat.MetricStyle().setMetrics(metrics(shown)).also { if (shown.until != null) it.setCriticalMetric(0) })
        } else if (shown.until != null) {
            setWhen(System.currentTimeMillis() + shown.until - SystemClock.elapsedRealtime())
            setUsesChronometer(true)
            setChronometerCountDown(true)
            setShowWhen(true)
        }
    }

    @RequiresApi(37)
    private fun metrics(shown: Shown): List<NotificationCompat.Metric> = listOfNotNull(
        shown.until?.let { NotificationCompat.Metric(TimeDifference.forTimer(it, TimeDifference.FORMAT_CHRONOMETER), context.getString(R.string.home_walk_notice_left)) },
        if (shown.stage == Stage.COUNTDOWN) {
            null
        } else {
            NotificationCompat.Metric(shown.metres?.let { FixedInt(it) } ?: FixedText(NO_FIGURE), context.getString(R.string.home_walk_notice_metres))
        },
        shown.pulse?.let { NotificationCompat.Metric(FixedInt(it), context.getString(R.string.workouts_live_bpm)) },
    )

    private fun texts(@StringRes of: List<Int>): List<String> = of.map(context::getString)

    private companion object {
        const val CHANNEL = "home_tests"
    }
}
