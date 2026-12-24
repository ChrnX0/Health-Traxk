package club.touchtech.openmemeband.ui

import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.pm.PackageManager
import android.graphics.Rect
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LastSeen
import club.touchtech.openmemeband.data.LastSeenStore
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.widget.BatteryWidget
import club.touchtech.openmemeband.widget.HomeWidget
import club.touchtech.openmemeband.widget.HomeWidgets
import club.touchtech.openmemeband.widget.SleepWidget
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import org.xmlpull.v1.XmlPullParser
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** The two widgets as a home screen shows them: in each size it gives them, with each size of text, all that they say is there to read. */
class WidgetTextsTest : RealApp() {
    private val zone = ZoneId.systemDefault()

    /** Width and height in dp. */
    private val sizes = listOf(
        // Two cells by one, with the phone upright: as it comes. The narrowest and lowest that a phone gives, and two common ones.
        116 to 85, 130 to 102, 168 to 90,
        // Pulled wider, higher, or both.
        203 to 102, 276 to 102, 349 to 102, 130 to 220, 276 to 220,
        // With the phone lying down a cell is half as high.
        200 to 50, 269 to 51, 554 to 51,
        LEAST,
    )

    @After
    fun afterwards() {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
        HomeWidgets.setShowsSleep(app, false)
        app.resources.configuration.fontWeightAdjustment = 0
        RuntimeEnvironment.setFontScale(1f)
    }

    @Suppress("UNCHECKED_CAST")
    private fun battery(level: Int?, charging: Boolean?, at: LocalDateTime?) {
        val seen = LastSeenStore::class.java.getDeclaredField("_value").apply { isAccessible = true }.get(app.lastSeen) as MutableStateFlow<LastSeen>
        seen.value = LastSeen(battery = level, charging = charging, batteryAt = at?.atZone(zone)?.toInstant()?.toEpochMilli())
    }

    /** The last night, over this morning at 10:48, with so many minutes of sleep. */
    private fun night(minutes: Int) {
        val end = LocalDate.now().atTime(LocalTime.of(10, 48)).atZone(zone)
        val store = app.features.health.store
        store.writableDatabase.delete("sleep", null, null)
        store.putSleep(
            HealthStore.Sleep(end.toEpochSecond() - minutes * 60, end.toEpochSecond(), end.offset.totalSeconds, 0, minutes, 0, 0, null, null, null, false),
            emptyList(), "night",
        )
    }

    /** All that each widget can say, at its longest. */
    private val states: List<Pair<Class<out HomeWidget>, () -> Unit>> = listOf(
        BatteryWidget::class.java to { battery(100, true, LocalDate.of(2026, 5, 28).atTime(22, 48)) },
        BatteryWidget::class.java to { battery(72, false, LocalDate.of(2026, 12, 23).atTime(22, 15)) },
        BatteryWidget::class.java to { battery(null, null, null) },
        SleepWidget::class.java to { HomeWidgets.setShowsSleep(app, true).also { night(402) } },
        SleepWidget::class.java to { HomeWidgets.setShowsSleep(app, true).also { night(688) } },
        SleepWidget::class.java to { HomeWidgets.setShowsSleep(app, true).also { app.features.health.store.writableDatabase.delete("sleep", null, null) } },
        SleepWidget::class.java to { HomeWidgets.setShowsSleep(app, false) },
    )

    /** What the app hands to the launcher. */
    private fun sent(kind: Class<out HomeWidget>): RemoteViews {
        shadowOf(AppWidgetManager.getInstance(app)).bindAppWidgetId(ID, ComponentName(app, kind))
        HomeWidgets.draw(app, kind, intArrayOf(ID))
        return lastSent()
    }

    private fun lastSent(): RemoteViews {
        val drawn = ReflectionHelpers.getField<Map<Int, Any>>(shadowOf(AppWidgetManager.getInstance(app)), "widgetInfos").getValue(ID)
        return ReflectionHelpers.getField(drawn, "lastRemoteViews")
    }

    /** The widget on a launcher that has [size] for it. A new one each time: a widget keeps the size of text that it was made with. */
    private fun shown(sent: RemoteViews, size: Pair<Int, Int>): View = AppWidgetHostView(app).apply {
        // Robolectric's own puts the first contents there whatever the size is; Android's own picks them by it.
        Shadow.directlyOn<Any?, AppWidgetHostView>(this, AppWidgetHostView::class.java, "updateAppWidget", ClassParameter.from(RemoteViews::class.java, sent))
        val density = resources.displayMetrics.density
        val (w, h) = (size.first * density).toInt() to (size.second * density).toInt()
        measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        layout(0, 0, w, h)
    }

    private fun textsIn(view: View): List<TextView> = when {
        view.visibility != View.VISIBLE -> emptyList()
        view is TextView -> if (view.text.isNullOrBlank()) emptyList() else listOf(view)
        view is ViewGroup -> (0 until view.childCount).flatMap { textsIn(view.getChildAt(it)) }
        else -> emptyList()
    }

    private fun placeOf(view: View, widget: View) = Rect(0, 0, view.width, view.height).also { (widget as ViewGroup).offsetDescendantRectToMyCoords(view, it) }

    /** Where the letters of [view] are, without the blank beside them. */
    private fun letters(view: TextView, widget: View): Rect {
        val laid = view.layout
        val lines = 0 until laid.lineCount
        return placeOf(view, widget).apply {
            right = left + view.compoundPaddingLeft + lines.maxOf(laid::getLineRight).toInt()
            left += view.compoundPaddingLeft + lines.minOf(laid::getLineLeft).toInt()
        }
    }

    /** Two texts in one line with so little between them that they read as one. */
    private fun joined(widget: View): List<String> = textsIn(widget).map { it.text to letters(it, widget) }.let { all ->
        all.flatMap { (one, a) ->
            all.filter { (_, b) -> a.left < b.left && a.top < b.bottom && b.top < a.bottom && b.left - a.right < 6 * widget.resources.displayMetrics.density }
                .map { (other, _) -> "'$one' runs into '$other'" }
        }
    }

    /** What can't be read whole in [widget]. */
    private fun bad(widget: View): List<String> = joined(widget) + textsIn(widget).flatMap { view ->
        val laid = view.layout
        val text = view.text.toString()
        val at = placeOf(view, widget)
        val ends = (0 until laid.lineCount - 1).map(laid::getLineEnd)
        listOfNotNull(
            "cuts '$text'".takeIf {
                laid.lineCount > view.maxLines || laid.height > view.height - view.compoundPaddingTop - view.compoundPaddingBottom + 1 ||
                    (0 until laid.lineCount).any { laid.getEllipsisCount(it) > 0 } || !Rect(0, 0, widget.width, widget.height).contains(at)
            },
            "tears a word of '$text'".takeIf { ends.any { text[it - 1].isLetter() && text[it].isLetter() } },
        )
    } + DrawnTexts.unread(widget)

    /** Calls [look] with each widget in each state, in both languages, in each scale of text. */
    private fun everyWidget(vararg scales: Float, bold: Boolean = false, look: (name: String, scale: Float, sent: RemoteViews) -> Unit) {
        for (language in listOf("pt-rBR", "en-rUS")) for (scale in scales) {
            Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, if (language == "en-rUS") "12" else "24")
            RuntimeEnvironment.setFontScale(scale)
            RuntimeEnvironment.setQualifiers("+$language-w384dp-h832dp-notnight-xhdpi")
            app.resources.configuration.fontWeightAdjustment = if (bold) 300 else 0
            for ((kind, prepare) in states) {
                prepare()
                look("${kind.simpleName} $language", scale, sent(kind))
            }
        }
    }

    private fun assertWhole(vararg scales: Float, bold: Boolean = false) {
        val wrong = mutableListOf<String>()
        everyWidget(*scales, bold = bold) { name, scale, sent ->
            for (size in sizes) wrong += bad(shown(sent, size)).map { "$name ${scale}x in ${size.first} x ${size.second}: $it" }
        }
        assertNone(wrong)
    }

    private fun assertNone(wrong: List<String>) = assertEquals(wrong.joinToString("\n"), 0, wrong.size)

    /** The height of the letters of each text, in dp. */
    private fun heights(widget: View): Map<String, Float> = textsIn(widget).associate { it.text.toString() to it.textSize / widget.resources.displayMetrics.density }

    @Test
    fun `a widget is whole in each size with the usual text`() = assertWhole(1f)

    @Test
    fun `a widget is whole in each size with larger and smaller text`() = assertWhole(0.8f, 1.15f, 1.3f, 1.5f, 2f)

    @Test
    fun `a widget is whole in each size with bold text`() = assertWhole(1f, 1.5f, bold = true)

    @Test
    fun `larger text makes no text of a widget smaller`() {
        val usual = mutableMapOf<String, Float>()
        val wrong = mutableListOf<String>()
        everyWidget(1f, 1.15f, 1.3f, 1.5f, 2f) { name, scale, sent ->
            for (size in sizes) for ((text, height) in heights(shown(sent, size))) {
                val before = usual.getOrPut("$name $size $text") { height }
                // A line may lose one pixel to the rounding of the heights.
                if (height < before - 0.5f) wrong += "$name ${scale}x in ${size.first} x ${size.second}: '$text' from $before to $height"
            }
        }
        assertNone(wrong)
    }

    @Test
    fun `a widget is laid out again when the size of text changes on the phone`() {
        // The app draws this widget by itself a second after it starts, and when the language is another than it was then: let both pass.
        app.onConfigurationChanged(app.resources.configuration)
        settle(6_000)
        val before = sent(BatteryWidget::class.java)
        RuntimeEnvironment.setFontScale(1.5f)
        app.onConfigurationChanged(app.resources.configuration)
        assertTrue("the widget is as it was", await { lastSent() !== before })
        assertEquals(heights(shown(sent(BatteryWidget::class.java), 276 to 220)), heights(shown(lastSent(), 276 to 220)))
    }

    @Test
    fun `the usual text of a widget is large enough to read on any phone`() {
        val wrong = mutableListOf<String>()
        everyWidget(1f) { name, _, sent ->
            for (size in sizes - LEAST) wrong += heights(shown(sent, size)).filterValues { it < 9 }.map { "$name in ${size.first} x ${size.second}: $it" }
        }
        assertNone(wrong)
    }

    @Test
    fun `a widget is told from the other, also by TalkBack`() {
        val wrong = mutableListOf<String>()
        everyWidget(1f, 2f) { name, scale, sent ->
            val title = app.getString(if (name.startsWith("Battery")) R.string.traxk_widget_battery else R.string.traxk_widget_sleep)
            for (size in sizes) {
                val said = textsIn(shown(sent, size)).map { it.contentDescription ?: it.text }
                if (said.none { title in it }) wrong += "$name ${scale}x in ${size.first} x ${size.second}: $said"
            }
        }
        assertNone(wrong)
    }

    @Test
    fun `the list of widgets shows each one with its own name`() {
        for ((kind, title) in listOf(BatteryWidget::class.java to R.string.traxk_widget_battery, SleepWidget::class.java to R.string.traxk_widget_sleep)) {
            val info = app.packageManager.getReceiverInfo(ComponentName(app, kind), PackageManager.GET_META_DATA)
            for (layout in listOf("previewLayout", "initialLayout")) {
                val shown = app.resources.getXml(info.metaData.getInt(AppWidgetManager.META_DATA_APPWIDGET_PROVIDER)).use { xml ->
                    while (xml.next() != XmlPullParser.START_TAG) Unit
                    xml.getAttributeResourceValue("http://schemas.android.com/apk/res/android", layout, 0)
                }
                val said = textsIn(LayoutInflater.from(app).inflate(shown, FrameLayout(app), false)).map { it.text.toString() }
                assertTrue("the $layout of ${kind.simpleName} says $said", app.getString(title) in said)
            }
        }
    }

    private companion object {
        const val ID = 7

        /** The least that the app declares, smaller than any phone's. */
        val LEAST = 110 to 56
    }
}
