package club.touchtech.openmemeband.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.widget.Toast
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.IntakeStore
import club.touchtech.openmemeband.protocol.intake.IntakeKind
import club.touchtech.openmemeband.ui.intake.title
import club.touchtech.openmemeband.ui.today.timeFormat
import java.time.Instant
import java.time.ZoneId

/**
 * A home screen widget with a button for each [IntakeKind]: a tap notes it with the time of now, without opening the app. The receiver isn't
 * exported, so no other app can write a note; it shows nothing of what was noted before.
 */
class IntakeWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val views = RemoteViews(context.packageName, R.layout.home_widget_intake)
        BUTTONS.forEach { (button, kind) ->
            val tap = Intent(context, IntakeWidget::class.java).setAction(NOTE).putExtra(KIND, kind.key)
            views.setOnClickPendingIntent(button, PendingIntent.getBroadcast(context, kind.ordinal, tap, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
        ids.forEach { manager.updateAppWidget(it, views) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != NOTE) return super.onReceive(context, intent)
        val kind = IntakeKind.of(intent.getStringExtra(KIND).orEmpty()) ?: return
        val at = System.currentTimeMillis() / 1000
        IntakeStore.add(context.applicationContext, kind, at)
        val time = Instant.ofEpochSecond(at).atZone(ZoneId.systemDefault()).format(timeFormat(context, context.resources.configuration.locales[0]))
        Toast.makeText(context, context.getString(R.string.intake_saved, context.getString(kind.title), time), Toast.LENGTH_SHORT).show()
    }

    private companion object {
        const val NOTE = "club.touchtech.openmemeband.NOTE_INTAKE"
        const val KIND = "kind"
        val BUTTONS = mapOf(
            R.id.widget_coffee to IntakeKind.COFFEE, R.id.widget_drink to IntakeKind.DRINK,
            R.id.widget_meal to IntakeKind.MEAL, R.id.widget_medicine to IntakeKind.MEDICINE,
        )
    }
}
