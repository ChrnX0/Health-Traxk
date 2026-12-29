package club.touchtech.openmemeband.ui

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.READ_CALENDAR
import android.Manifest.permission.READ_CALL_LOG
import android.Manifest.permission.READ_CONTACTS
import android.app.AppOpsManager
import android.os.Process
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.MomentSource
import club.touchtech.openmemeband.health.MomentLog
import club.touchtech.openmemeband.protocol.discovery.LifeMoments
import club.touchtech.openmemeband.protocol.discovery.LifeThing.Group
import club.touchtech.openmemeband.protocol.discovery.LifeThing.Kind
import club.touchtech.openmemeband.ui.LivedDays.Companion.BOARD
import club.touchtech.openmemeband.ui.LivedDays.Companion.CARLOS
import club.touchtech.openmemeband.ui.LivedDays.Companion.LONG
import club.touchtech.openmemeband.ui.LivedDays.Companion.OFFICE
import club.touchtech.openmemeband.ui.LivedDays.Companion.UNNAMED
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * The pages of "O que mexe com o seu coração" in all that they can say: over days with long names, over days that tell nothing yet, and with what Android holds
 * back. In both languages and at each text size no text is cut, torn or covered, and nothing is without words for a screen reader.
 */
class WholeMoversTest : WholeTexts() {
    /** The last [days] of somebody, whose band read [every] so many minutes, and never for 0. The same for all sizes. */
    private fun lived(days: Int = 42, every: Int = 1) = LivedDays(app, days).run {
        if (every > 0) pulse(every)
        moments()
    }

    /** Opens [page], and looks at it once it says all of [texts]. The last of them is at its end, where there is one. */
    private fun page(page: Route, @StringRes vararg texts: Int, open: () -> Unit = {}): List<String> {
        // Hours take the most room in English.
        if (activity.resources.configuration.locales[0].language == "en") Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "12")
        go(page)
        assertGone(told(R.string.movers_loading))
        open()
        return look("$page", *texts)
    }

    /** What is wrong with what is on screen once it says all of [texts]: with each of them, what comes before the first name or number to be put in. */
    private fun look(where: String, @StringRes vararg texts: Int): List<String> {
        texts.forEach { assertSees(told(it).substringBefore('%')) }
        return (still() - TORN_ONLY_HERE + unnamed().map { "has no name for $it" }).map { "$where: $it" }
    }

    /** Opens one more of the lists that end in "Mostrar mais". */
    private fun more() = tap(told(R.string.band_use_more).substringBefore('%'))

    @Test
    fun `what it finds, with all of it open`() {
        lived()
        val log = MomentLog.get(app)
        for ((group, name) in listOf(Group.MEETING to "Acompanhamento com o cardiologista e a nutricionista", Group.PERSON to "+55 21 99876-5432", Group.APP to "Jogo da memória")) {
            log.leaveOut(MomentLog.LeftOut(group, LifeMoments.keyOf(name), name))
        }
        atEverySize {
            val page = page(Route.HeartMovers, R.string.movers_scale, R.string.movers_latest_note, R.string.movers_noted, R.string.movers_erase)
            tap(told(R.string.movers_erase))
            val question = look("to erase", R.string.movers_erase_q)
            tap(told(R.string.cancel))
            // One after the other: with all of it open at once the page is longer than the window.
            val folds = listOf(R.string.movers_left_out to R.string.own_face_bring_back, R.string.ux_how_it_works to R.string.movers_how_tried).flatMap { (title, inside) ->
                tap(told(title))
                look(told(title), inside).also { tap(told(title)) }
            }
            more()
            assertSees(LONG)
            more()
            page + question + folds + look("the lists", R.string.movers_latest)
        }
        // What each test ends on is looked at once more, with TORN_ONLY_HERE too.
        // Hoje has the hour of going to bed, which only tests tear for the same reason. It follows the phone's clock seconds later, so it was torn only now and then.
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
        back()
        settle(40_000)
        assertSees("23:00")
    }

    @Test
    fun `all that was compared, and a search that finds nothing`() {
        lived()
        atEverySize {
            val page = page(Route.HeartMoversAll, R.string.movers_topic_music, R.string.movers_scale, R.string.movers_speeds, R.string.movers_calms, R.string.movers_same, R.string.movers_open, R.string.movers_always)
            assertSees("Dentista")
            type(told(R.string.movers_search), "Ninguém")
            page + look("found nothing", R.string.movers_search_none)
        }
    }

    @Test
    fun `one thing, with a finger on its chart`() {
        lived()
        atEverySize {
            val page = page(Route.HeartMover(Kind.MEETING, "diretoria"), R.string.movers_quicker, R.string.movers_legend_margin, R.string.movers_along_note, R.string.movers_times, R.string.movers_leave)
            assertSees(CARLOS)
            val course = told(R.string.movers_course)
            val held = listOf(0.02f, 0.3f, 0.5f, 0.7f, 0.98f).flatMap { part ->
                val says = touched(course, part).orEmpty()
                // While it is there it lies over the title of the card, and over the numbers at the top of the scale. Nothing lies over its own words.
                val covered = unreadTexts().filter { it.startsWith("hides") && it.substringAfter('\'').dropLast(1).run { any(Char::isLetter) && this in says && this !in course } }
                (badTexts() + cutTips() + covered + listOfNotNull("nothing is said".takeIf { says.isEmpty() })).map { "at $part of the chart, '$says': $it" }
            }
            page + held + page(Route.HeartMover(Kind.CALLED, "mãe"), R.string.movers_slower, R.string.movers_times, R.string.movers_leave)
        }
    }

    @Test
    fun `what can't be told yet, and what is no more`() {
        lived()
        atEverySize {
            page(Route.HeartMover(Kind.WROTE, "bia"), R.string.movers_open, R.string.movers_leave) +
                page(Route.HeartMover(Kind.WROTE, "ana"), R.string.movers_person, R.string.movers_leave) +
                page(Route.HeartMover(Kind.MEETING, "dentista"), R.string.movers_few_note, R.string.movers_leave) +
                page(Route.HeartMover(Kind.PLACE, "$OFFICE"), R.string.movers_always_note, R.string.movers_rename, R.string.movers_leave) +
                page(Route.HeartMover(Kind.MEETINGS, ""), R.string.movers_all_meetings, R.string.movers_times, R.string.hcx_more) +
                page(Route.HeartMover(Kind.APP, "com.example.gone"), R.string.movers_gone, R.string.movers_gone_sub)
        }
    }

    @Test
    fun `the window for the name of a place, and the questions before something is left out`() {
        lived()
        atEverySize {
            val place = page(Route.HeartMover(Kind.PLACE, "$UNNAMED"), R.string.movers_name, R.string.movers_map_sub, R.string.movers_leave)
            tap(told(R.string.movers_name))
            val name = look("its name", R.string.movers_name_field, R.string.traxk_save)
            tap(told(R.string.cancel))
            place + name + listOf(Kind.PLACE to "$UNNAMED", Kind.MET to LifeMoments.keyOf(CARLOS), Kind.MEETING to LifeMoments.keyOf(LONG)).flatMap { (kind, key) ->
                val page = page(Route.HeartMover(kind, key), R.string.movers_leave)
                tap(told(R.string.movers_leave))
                val question = look("to leave out one of $kind", R.string.movers_leave, R.string.cancel)
                tap(told(R.string.cancel))
                page + question
            }
        }
    }

    @Test
    fun `what Android holds back, the sheets that ask for it, and nothing on at all`() {
        lived()
        shadowOf(app.getSystemService(AppOpsManager::class.java))
            .setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName, AppOpsManager.MODE_IGNORED)
        app.letReadNotifications(false)
        shadowOf(app).denyPermissions(READ_CALENDAR, READ_CALL_LOG, READ_CONTACTS, ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION, ACCESS_BACKGROUND_LOCATION)
        val asked = listOf(
            R.string.movers_ask_calendar_title, R.string.movers_ask_calls_title, R.string.movers_ask_notices_body, R.string.movers_ask_notices_body, R.string.movers_ask_apps_title,
            R.string.movers_ask_places_title,
        )
        atEverySize {
            app.features.update { it.copy(moments = MomentSource.entries.toSet()) }
            val page = page(
                Route.HeartMovers, R.string.movers_missing_calendar, R.string.movers_missing_calls, R.string.movers_missing_notices, R.string.movers_missing_apps,
                R.string.movers_missing_places, R.string.movers_erase,
            )
            /** Turned off and on again, a source asks for what it waits for. */
            fun sheet(source: Int, @StringRes title: Int): List<String> {
                fun state() = inFront().mapNotNull { it.config.getOrNull(SemanticsProperties.ToggleableState) }.getOrNull(source)
                flip(source)
                // The switch shows what was saved, a moment later: pressed before that, it would be turned off twice.
                assertTrue("switch $source stays on", await { state() == ToggleableState.Off })
                flip(source)
                return look("the sheet '${told(title)}'", title, R.string.perm_not_now).also { tap(told(R.string.perm_not_now)) }
            }
            val sheets = asked.withIndex().distinctBy { it.value }.flatMap { (source, title) -> sheet(source, title) }
            shadowOf(app).grantPermissions(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)
            val always = sheet(asked.lastIndex, R.string.movers_ask_always_title)
            shadowOf(app).denyPermissions(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)
            app.features.update { it.copy(moments = emptySet()) }
            page + sheets + always + look("nothing on", R.string.movers_none_on, R.string.movers_none_on_sub)
        }
    }

    @Test
    fun `before the first reading`() {
        lived(every = 0)
        atEverySize { page(Route.HeartMovers, R.string.movers_no_pulse, R.string.movers_no_pulse_sub, R.string.movers_erase) }
    }

    @Test
    fun `after a few days of a band that reads seldom`() {
        lived(days = 6, every = 10)
        atEverySize {
            page(Route.HeartMovers, R.string.movers_open, R.string.movers_need, R.string.movers_seldom, R.string.movers_latest_note, R.string.movers_erase) +
                page(Route.HeartMoversAll, R.string.movers_open) + page(Route.HeartMover(Kind.MEETING, LifeMoments.keyOf(BOARD)), R.string.movers_few_note, R.string.movers_leave)
        }
    }

    private companion object {
        /**
         * Java lets a word end after the colon of an hour, and only tests have its rules. Here the longest word of this name is then "30 PM", which leaves its figure room
         * beside it, and "6:30 PM" is torn. A phone has the rules of ICU, for which that is one word: there the figure goes under the name.
         */
        const val TORN_ONLY_HERE = "tears a word of 'Place from 6:30 PM to 7:30 PM'"
    }
}
