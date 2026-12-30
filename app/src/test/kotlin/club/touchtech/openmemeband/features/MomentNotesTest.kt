package club.touchtech.openmemeband.features

import android.Manifest
import android.app.AppOpsManager
import android.app.Application
import android.app.Notification
import android.app.Person
import android.app.usage.UsageEvents.Event
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.location.Location
import android.location.LocationManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.telecom.TelecomManager
import club.touchtech.openmemeband.data.CallingApp
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.health.MomentLog
import club.touchtech.openmemeband.health.MomentLog.LeftOut
import club.touchtech.openmemeband.protocol.discovery.LifeMoments.Message
import club.touchtech.openmemeband.protocol.discovery.LifeThing.Group
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaSessionManager
import org.robolectric.util.ReflectionHelpers

/** What the phone shows, plays and has in front, and what the app notes of it. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class MomentNotesTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val state = MutableStateFlow(FeatureState())
    private val clock = TestCoroutineScheduler()
    private val scope = CoroutineScope(StandardTestDispatcher(clock) + Job())
    private val log by lazy { MomentLog(app) }
    private var loud = true
    private val notes by lazy { newNotes() }

    /** How far ahead somebody put the clock of the phone, in seconds. */
    private var ahead = 0L
    private val began = System.currentTimeMillis() - SystemClock.elapsedRealtime()
    private val now get() = (began + SystemClock.elapsedRealtime()) / 1000 + ahead

    private fun newNotes() = MomentNotes(app, scope, { state.value }, { loud }, log) { now * 1000 }

    @Before
    fun begin() {
        notes.start(state.map { it.moments })
        clock.runCurrent()
    }

    @After
    fun end() {
        scope.cancel()
        ShadowMediaSessionManager.reset()
    }

    private fun done(work: suspend () -> Unit = { notes.upToNow() }) = runBlocking { withTimeout(10_000) { work() } }

    private fun pass(minutes: Int) = repeat(minutes) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(1))
        clock.advanceTimeBy(60_000)
        clock.runCurrent()
    }

    private fun turn(source: MomentSource, on: Boolean) {
        state.value = state.value.copy(moments = if (on) state.value.moments + source else state.value.moments - source)
        clock.runCurrent()
    }

    // ------------------------------------------------------------------ Messages

    private fun person(name: String?) = Person.Builder().setName(name).build()

    @Suppress("DEPRECATION") // the only public constructor
    private fun posted(notice: Notification, at: Long, id: Int = 1, from: String = CHAT) = StatusBarNotification(from, from, id, null, 1000, 0, 0, notice, Process.myUserHandle(), at * 1000)

    /** A chat that shows these [messages], each with who wrote it, null for the user, and how many seconds ago. */
    private fun chat(vararg messages: Triple<String?, String, Long>, group: String? = null, id: Int = 1, postedAgo: Long = messages.last().third, flags: Int = 0): StatusBarNotification {
        val style = Notification.MessagingStyle(person("Eu")).setConversationTitle(group).setGroupConversation(group != null)
        messages.forEach { (who, text, ago) -> style.addMessage(text, (now - ago) * 1000, who?.let(::person)) }
        return posted(Notification.Builder(app, "c").setStyle(style).build().also { it.flags = it.flags or flags }, now - postedAgo, id)
    }

    private fun writers(): List<String> {
        done()
        return log.messages().map { it.who }
    }

    @Test
    fun `whoever writes is noted, with when it was`() {
        notes.onPosted(chat(Triple("Ana", "Oi", 300)))
        notes.onPosted(chat(Triple("Bia", "Chegou?", 200), group = "Obra (3 mensagens)", id = 2))
        notes.onPosted(chat(Triple("Bia", "Sim", 100), group = "Obra", id = 2))
        done()
        assertEquals(listOf(Message(now - 300, "Ana", crowd = false), Message(now - 200, "Obra", crowd = true), Message(now - 100, "Obra", crowd = true)), log.messages())
    }

    @Test
    fun `the count of what waits to be read is no part of a name`() {
        val names = listOf("Obra (12 mensagens)", "Obra (2 new messages)", "Obra (3 mensajes)", "Obra (4 Nachrichten)", "Obra (5 messages)", "Obra (1 mensagem)", "Obra (2024)", "Obra (3 andares)")
        names.forEachIndexed { i, name -> notes.onPosted(chat(Triple("Bia", "Oi", 100L - i), group = name, id = i)) }
        assertEquals(List(6) { "Obra" } + listOf("Obra (2024)", "Obra (3 andares)"), writers())
    }

    @Test
    fun `a chat shown again is no news, and the same words written again are`() {
        val first = chat(Triple("Ana", "Oi", 300))
        repeat(3) { notes.onPosted(first) }
        assertEquals(1, writers().size)
        // An app that gives them all another time whenever it shows them.
        notes.onPosted(chat(Triple("Ana", "Oi", 250)))
        assertEquals(1, writers().size)
        notes.onPosted(chat(Triple("Ana", "Oi", 250), Triple("Ana", "Oi", 60)))
        assertEquals(2, writers().size)
        // The app begins anew, and finds what is in the shade.
        newNotes().let { again ->
            again.start(state.map { it.moments })
            again.onShade(listOf(chat(Triple("Ana", "Oi", 250), Triple("Ana", "Oi", 60))))
            done { again.upToNow() }
        }
        assertEquals(2, writers().size)
    }

    @Test
    fun `what calls for nobody's attention is no message`() {
        notes.onPosted(chat(Triple("Ana", "Oi", 400), Triple(null, "Tudo bem?", 300)))
        notes.onPosted(chat(Triple("Eu", "Tudo?", 290)))
        notes.onPosted(chat(Triple("Bia", "Oi", 300), id = 2, flags = Notification.FLAG_GROUP_SUMMARY))
        notes.onPosted(chat(Triple("Caio", "No ar", 300), id = 3, flags = Notification.FLAG_ONGOING_EVENT))
        notes.onPosted(chat(Triple("Davi", "Ontem", 3_600), id = 4, postedAgo = 60))
        notes.onPosted(posted(Notification.Builder(app, "c").setContentTitle("Loja").setContentText("Promoção").build(), now, id = 5))
        // As Android hides one: from nobody to nobody.
        notes.onPosted(posted(Notification.Builder(app, "c").setStyle(Notification.MessagingStyle(person("")).addMessage("Conteúdo oculto", now * 1000, person(""))).build(), now, id = 6))
        loud = false
        notes.onPosted(chat(Triple("Eva", "Psiu", 300), id = 7))
        loud = true
        notes.onPosted(chat(Triple("Fábio", "Oi", 100), id = 8))
        assertEquals(listOf("Fábio"), writers())
    }

    @Test
    fun `an answer from the phone doesn't make the message before it news`() {
        notes.onPosted(chat(Triple("Ana", "Oi", 300)))
        notes.onPosted(chat(Triple("Ana", "Oi", 300), Triple(null, "Oi", 200)))
        notes.onPosted(chat(Triple("Ana", "Oi", 300), Triple(null, "Oi", 200), Triple("Ana", "Tudo bem?", 100)))
        done()
        assertEquals(listOf(now - 300, now - 100), log.messages().map { it.at })
    }

    /** Some apps don't say when a message was written, or say a time that is still to come. */
    @Test
    fun `a message with no time of its own came when it was shown`() {
        notes.onPosted(posted(Notification.Builder(app, "c").setStyle(Notification.MessagingStyle(person("Eu")).addMessage("Oi", 0, person("Ana"))).build(), now - 100))
        notes.onPosted(chat(Triple("Bia", "Oi", -900), id = 2, postedAgo = 50))
        done()
        assertEquals(listOf("Ana" to now - 100, "Bia" to now - 50), log.messages().map { it.who to it.at })
    }

    @Test
    fun `whoever is left out isn't noted, nor anybody while it is turned off`() {
        done { notes.change { leaveOut(LeftOut(Group.PERSON, "ana", "Ana")) } }
        notes.onPosted(chat(Triple("~ANA ", "Oi", 300)))
        notes.onPosted(chat(Triple("Bia", "Oi", 200), id = 2))
        assertEquals(listOf("Bia"), writers())
        turn(MomentSource.MESSAGES, on = false)
        notes.onPosted(chat(Triple("Bia", "E aí?", 100), id = 2))
        assertEquals(listOf("Bia"), writers())
    }

    // ------------------------------------------------------------------ Calls of other apps

    private fun callingApp(pkg: String = "com.whatsapp", label: String = "WhatsApp") = CallingApp(app, pkg, label).also {
        it.tells = { sbn, there -> if (there) notes.onPosted(posted(sbn.notification, now, sbn.id, pkg)) else notes.onRemoved(sbn) }
    }

    /** With whom, and for how many seconds. */
    private fun calls(): List<Pair<String?, Long>> {
        done()
        return log.calls().map { it.who to it.span.seconds }
    }

    @Test
    fun `a call is noted from when it is answered until it is over`() {
        val whatsapp = callingApp()
        whatsapp.ring("Ana")
        pass(1)
        whatsapp.answer()
        val answered = now
        pass(10)
        whatsapp.show()
        pass(2)
        assertEquals("it still goes on", emptyList<Pair<String?, Long>>(), calls())
        ahead = 3_600 // the clock goes ahead by an hour meanwhile
        whatsapp.hangUp()
        assertEquals(listOf("Ana" to 12 * 60L), calls())
        assertEquals(answered, log.calls().single().span.start)
    }

    @Test
    fun `one that nobody takes and one that falls at once are none`() {
        val whatsapp = callingApp()
        whatsapp.ring("Ana")
        pass(2)
        whatsapp.giveUp()
        whatsapp.ring("Ana")
        whatsapp.answer()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(50))
        whatsapp.hangUp()
        assertEquals(emptyList<Pair<String?, Long>>(), calls())
    }

    @Test
    fun `another call comes in and is taken`() {
        val whatsapp = callingApp()
        whatsapp.ring("Ana")
        whatsapp.answer()
        pass(5)
        whatsapp.ring("Bia")
        whatsapp.answer()
        pass(3)
        whatsapp.hangUp()
        assertEquals(listOf("Ana" to 5 * 60L, "Bia" to 3 * 60L), calls())
    }

    @Test
    fun `a call that is there as the app begins to look`() {
        val whatsapp = callingApp()
        whatsapp.age = 10 * 60_000
        whatsapp.ring("Ana")
        whatsapp.tells = { _, _ -> }
        whatsapp.answer()
        notes.onShade(listOf(whatsapp.notice!!))
        pass(5)
        notes.onRemoved(whatsapp.notice!!)
        assertEquals(15 * 60.0, calls().single().second.toDouble(), 5.0)
        // One that ended while the app couldn't look: nobody knows when.
        whatsapp.age = 0
        whatsapp.ring("Bia")
        whatsapp.answer()
        notes.onShade(listOf(whatsapp.notice!!))
        pass(30)
        notes.onShade(emptyList())
        notes.onRemoved(whatsapp.notice!!)
        assertEquals(listOf<String?>("Ana"), calls().map { it.first })
    }

    @Test
    fun `an app that doesn't say in which way it is a call`() {
        val old = callingApp("org.old", "Old").apply { styled = false }
        old.ring("Em chamada")
        pass(2)
        old.answer()
        pass(4)
        old.hangUp()
        assertEquals("the title may be anything", listOf(null to 4 * 60L), calls())
    }

    @Test
    fun `the phone's own calls are left to the phone`() {
        shadowOf(app.getSystemService(TelecomManager::class.java)).setDefaultDialerPackage("com.dialer")
        val dialer = callingApp("com.dialer", "Phone")
        dialer.ring("Ana")
        dialer.answer()
        pass(4)
        dialer.hangUp()
        assertEquals(emptyList<Pair<String?, Long>>(), calls())
    }

    // ------------------------------------------------------------------ What plays

    /** A player says that it plays something of this [artist], or that it stopped. */
    private fun MediaController.says(playing: Boolean, artist: String?) = apply {
        shadowOf(this).setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "Song").putString(MediaMetadata.METADATA_KEY_ARTIST, artist).build())
        shadowOf(this).setPlaybackState(PlaybackState.Builder().setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, 0, 1f).build())
        notes.onPlayer(this)
    }

    private fun played(): List<Pair<String?, Long>> {
        done()
        return log.played().map { it.artist to it.span.seconds / 60 }
    }

    @Test
    fun `what plays is noted by who plays it, as it goes on`() {
        val songs = mediaApp(app, "songs")
        songs.says(true, "Marisa")
        pass(3)
        songs.says(true, "Marisa") // the next one of the same album
        assertEquals("nothing yet", emptyList<Pair<String?, Long>>(), played())
        pass(3)
        assertEquals("the app may be closed at any time", listOf("Marisa" to 5L), played())
        pass(1)
        songs.says(true, "Djavan")
        pass(4)
        songs.says(false, "Djavan")
        pass(60)
        songs.says(false, "Djavan")
        notes.onPlayer(null)
        assertEquals(listOf("Marisa" to 7L, "Djavan" to 4L), played())
    }

    @Test
    fun `what is skipped is no listening, and one with no name is`() {
        val songs = mediaApp(app, "songs")
        for (artist in listOf("Ana", "Bia", "Caio")) {
            songs.says(true, artist)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(4))
        }
        mediaApp(app, "films").says(true, null)
        pass(20)
        notes.onPlayer(null)
        assertEquals(listOf(null to 20L), played())
    }

    @Test
    fun `an artist left out isn't noted, nor any while it is turned off`() {
        done { notes.change { leaveOut(LeftOut(Group.ARTIST, "marisa", "Marisa")) } }
        val songs = mediaApp(app, "songs")
        songs.says(true, "Marisa")
        pass(10)
        songs.says(true, "Djavan")
        pass(5)
        assertEquals(listOf("Djavan" to 5L), played())
        turn(MomentSource.MUSIC, on = false)
        pass(10)
        songs.says(false, "Djavan")
        assertEquals(listOf("Djavan" to 5L), played())
    }

    @Test
    fun `what played while music was turned off stays out once it is on again`() {
        val songs = mediaApp(app, "songs")
        songs.says(true, "Djavan")
        pass(5)
        assertEquals(listOf("Djavan" to 5L), played())
        turn(MomentSource.MUSIC, on = false)
        pass(20)
        done() // what was told meanwhile is looked at while it is still off
        turn(MomentSource.MUSIC, on = true)
        pass(5)
        notes.onPlayer(null)
        assertEquals(listOf("Djavan" to 5L, "Djavan" to 5L), played())
    }

    /** From the player that Android tells of to the log, with no band near. */
    @Test
    fun `the player of the phone is heard`() {
        val songs = mediaApp(app, "songs")
        MusicControl(app, FakeBandLink(), notes::onPlayer) { FeatureState() }.onListenerConnected()
        pass(1)
        songs.says(true, "Marisa")
        notes.onPlayer(null)
        ReflectionHelpers.getStaticField<MutableList<MediaController>>(ShadowMediaSessionManager::class.java, "controllers").add(songs)
        ReflectionHelpers.getStaticField<Set<MediaSessionManager.OnActiveSessionsChangedListener>>(ShadowMediaSessionManager::class.java, "listeners").toList().forEach { it.onActiveSessionsChanged(listOf(songs)) }
        pass(6)
        assertEquals(listOf("Marisa" to 5L), played())
    }

    // ------------------------------------------------------------------ Apps in front

    private fun allowUse(yes: Boolean = true) = shadowOf(app.getSystemService(AppOpsManager::class.java))
        .setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName, if (yes) AppOpsManager.MODE_ALLOWED else AppOpsManager.MODE_IGNORED)

    private fun inFront(pkg: String, from: Int, until: Int) = shadowOf(app.getSystemService(UsageStatsManager::class.java)).run {
        addEvent(pkg, (now - from * 60) * 1000, Event.ACTIVITY_RESUMED)
        addEvent(pkg, (now - until * 60) * 1000, Event.ACTIVITY_PAUSED)
    }

    private fun used(): List<Pair<String, Long>> = log.used().map { it.app to it.span.seconds / 60 }

    @Test
    fun `the apps of the days before are read once the person allows it`() {
        inFront("mail", from = 3 * 1_440, until = 3 * 1_440 - 20)
        inFront("game", from = 90, until = 60)
        allowUse(false)
        done()
        assertEquals(emptyList<Pair<String, Long>>() to null, used() to log.appsReadUntil())
        allowUse()
        done()
        assertEquals(listOf("mail" to 20L, "game" to 30L), used())
        assertEquals((now - 60).toDouble(), log.appsReadUntil()!!.toDouble(), 5.0)
    }

    @Test
    fun `after the band brought its readings, and not each time`() {
        allowUse()
        inFront("game", from = 90, until = 60)
        notes.onSynced()
        done { notes.change {} }
        assertEquals(listOf("game" to 30L), used())
        pass(5 * 60)
        inFront("mail", from = 40, until = 20)
        notes.onSynced()
        done { notes.change {} }
        assertEquals("they were read five hours ago", listOf("game" to 30L), used())
        pass(60)
        notes.onSynced()
        done { notes.change {} }
        assertEquals(listOf("game" to 30L, "mail" to 20L), used())
    }

    @Test
    fun `the home screen, the calls and an app left out are no apps to tell of`() {
        allowUse()
        shadowOf(app.packageManager).run {
            addActivityIfNotPresent(ComponentName("com.home", "Home"))
            addIntentFilterForActivity(ComponentName("com.home", "Home"), IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) })
        }
        shadowOf(app.getSystemService(TelecomManager::class.java)).setDefaultDialerPackage("com.dialer")
        done { notes.change { leaveOut(LeftOut(Group.APP, "game", "Joguinho")) } }
        for ((i, pkg) in listOf("com.home", "com.dialer", "com.android.systemui", app.packageName, "game", "mail").withIndex()) inFront(pkg, from = 200 - i * 20, until = 190 - i * 20)
        done()
        assertEquals(listOf("mail" to 10L), used())
    }

    @Test
    fun `a clock that was ahead doesn't stop it for good, and what was erased stays so`() {
        allowUse()
        inFront("game", from = 90, until = 60)
        ahead = 365 * 86_400
        done()
        ahead = 0
        assertTrue(log.appsReadUntil()!! > now + 300 * 86_400)
        done()
        assertEquals("nobody knows what was read already", emptyList<Pair<String, Long>>(), used())
        assertEquals((now - 60).toDouble(), log.appsReadUntil()!!.toDouble(), 5.0)
        done { notes.erase() }
        done()
        assertEquals(emptyList<Pair<String, Long>>(), used())
        assertEquals(now.toDouble(), log.appsReadUntil()!!.toDouble(), 5.0)
    }

    // ------------------------------------------------------------------ Places

    private val gps get() = shadowOf(app.getSystemService(LocationManager::class.java))

    private fun allowPlaces() = shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION)

    /** The phone is found so many [metres] from home, and ten minutes go by. */
    private fun findPhone(metres: Int) = gps.simulateLocation(Location(LocationManager.FUSED_PROVIDER).apply {
        latitude = -23.5 + metres / 111_195.0
        longitude = -46.6
        accuracy = 40f
        time = now * 1000
        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
    }).also { pass(10) }

    @Test
    fun `where the phone stops, once the person turned it on and Android allows it with the app closed`() {
        gps.setProviderEnabled(LocationManager.FUSED_PROVIDER, true)
        done()
        assertEquals("not by itself", 0, gps.locationUpdateListeners.size)
        turn(MomentSource.PLACES, on = true)
        done()
        assertEquals("not without the permission", 0, gps.locationUpdateListeners.size)
        allowPlaces()
        notes.check()
        done()
        val asked = gps.getLocationRequests(LocationManager.FUSED_PROVIDER).single()
        notes.check()
        done()
        assertSame("the next one would come later each time that the app is opened", asked, gps.getLocationRequests(LocationManager.FUSED_PROVIDER).single())
        repeat(7) { findPhone(metres = 0) }
        repeat(2) { findPhone(metres = 5_000) }
        done()
        assertEquals(listOf(60L), log.stays().map { it.span.seconds / 60 })

        turn(MomentSource.PLACES, on = false)
        done()
        assertEquals("nobody looks any more", 0, gps.locationUpdateListeners.size)
        assertEquals("nor keeps where it was last", 0, log.readableDatabase.rawQuery("SELECT 1 FROM fixes", null).use { it.count })
        assertEquals(1, log.stays().size)
    }

    // ------------------------------------------------------------------ Erased

    @Test
    fun `what goes on while all is erased counts from then on`() {
        val whatsapp = callingApp()
        whatsapp.ring("Ana")
        whatsapp.answer()
        val songs = mediaApp(app, "songs")
        songs.says(true, "Marisa")
        notes.onPosted(chat(Triple("Bia", "Oi", 300)))
        pass(20)
        done { notes.erase() }
        assertFalse(log.noted().any)
        notes.onPosted(chat(Triple("Bia", "Oi", 300)))
        pass(4)
        whatsapp.hangUp()
        songs.says(false, "Marisa")
        assertEquals(listOf("Ana" to 4 * 60L), calls())
        assertEquals(listOf("Marisa" to 4L), played())
        assertEquals(emptyList<String>(), writers())
    }

    /** The report goes to whoever helps with a problem. */
    @Test
    fun `a note that a full phone has no room for is lost, and nothing else`() {
        notes.onPosted(chat(Triple("Ana", "Oi", 300)))
        done()
        log.writableDatabase.execSQL("PRAGMA query_only = true")
        notes.onPosted(chat(Triple("Bia", "Oi", 200), id = 2))
        notes.onSynced()
        done { notes.change { leaveOut(LeftOut(Group.PERSON, "ana", "Ana")) } }
        assertEquals("nothing can be deleted either", listOf("Ana") to listOf("Ana"), writers() to log.leftOut().map { it.name })
        log.writableDatabase.execSQL("PRAGMA query_only = false")
        notes.onPosted(chat(Triple("Caio", "Oi", 100), id = 3))
        notes.onSynced()
        assertEquals(listOf("Caio"), writers())
    }

    @Test
    fun `the report tells how much there is and of nobody`() {
        notes.onPosted(chat(Triple("Ana", "Oi", 300)))
        notes.onPosted(chat(Triple("Bia", "Oi", 200), group = "Obra", id = 2))
        done { notes.change { leaveOut(LeftOut(Group.PERSON, "caio", "Caio")) } }
        val report = notes.report().joinToString("\n")
        assertTrue(report, "2 messages" in report && "left out: 1" in report && "calendar, calls, messages, music, apps" in report)
        for (name in listOf("Ana", "Obra", "Caio")) assertFalse(report, name in report)
    }

    private companion object {
        const val CHAT = "com.chat"
    }
}
