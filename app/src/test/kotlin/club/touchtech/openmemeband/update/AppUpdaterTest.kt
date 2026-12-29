package club.touchtech.openmemeband.update

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Looper
import club.touchtech.openmemeband.update.UpdateFailure.NO_ANSWER
import club.touchtech.openmemeband.update.UpdateFailure.NO_ROOM
import club.touchtech.openmemeband.update.UpdateFailure.REFUSED
import club.touchtech.openmemeband.update.UpdateFailure.UNVERIFIED
import club.touchtech.openmemeband.update.UpdateFailure.WRONG_FILE
import club.touchtech.openmemeband.update.UpdateStep.Downloading
import club.touchtech.openmemeband.update.UpdateStep.Failed
import club.touchtech.openmemeband.update.UpdateStep.Held
import club.touchtech.openmemeband.update.UpdateStep.Installing
import club.touchtech.openmemeband.update.UpdateStep.Offered
import java.io.File
import java.time.Duration
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/** An update from the look for a newer version to what Android's installer says of it. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AppUpdaterTest {
    @get:Rule
    val github = PretendReleases()

    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val installer get() = ShadowAppInstaller.of(app)
    private val looper get() = shadowOf(Looper.getMainLooper())

    @Volatile
    private var held: UpdateHold? = null
    private lateinit var updater: AppUpdater

    @Before
    fun use() {
        github.install(OURS)
        github.publish(NEWEST, "A noite chega antes", "Um aviso novo")
        open()
    }

    /** The app begins, with nothing in its memory, and is before one's eyes. */
    private fun open() {
        start()
        updater.cameToFront()
        updater.uncovered(true)
    }

    private fun start() {
        updater = AppUpdater(app) { held }
    }

    private fun until(done: () -> Boolean) {
        val limit = System.nanoTime() + Duration.ofSeconds(20).toNanos()
        while (true) {
            looper.idle()
            if (done()) return
            assertTrue("${updater.offer.value}, ${updater.look.value}, ${github.asked}, ${installer.handed.keys}", System.nanoTime() < limit)
            Thread.sleep(2)
        }
    }

    /** The seconds that the updater counts go by. */
    private fun pass(seconds: Long) = looper.idleFor(Duration.ofSeconds(seconds))

    private val step get() = updater.offer.value?.step
    private val offered get() = updater.offer.value?.info?.versionCode
    private fun file(code: Long = NEWEST) = File(app.cacheDir, "updates/$code.apk")
    private fun published(code: Long = NEWEST) = github.files.entries.single { "%07x".format(code) in it.key }.value

    private fun look(): Boolean {
        val answer = updater.look()
        until { answer.isCompleted }
        return answer.getCompleted()
    }

    /** What was asked for since the last time, but for what the newest version is. */
    private fun downloads() = github.asked.filter { it != "update.json" }.also { github.asked.clear() }

    /** All goes well up to where Android has the file. */
    private fun handOver() {
        if (offered == null) look()
        handsOver { updater.update() }
        assertEquals(Installing, step)
    }

    /** How often the updater handed a file over, and went on to wait for what Android says of it. */
    private val waits get() = ShadowLog.getLogs().count { it.msg.startsWith("Update: Android has it") }

    /** After [what], Android gets the file in a session of its own. */
    private fun handsOver(what: () -> Unit) {
        val before = waits
        what()
        until { waits > before }
        assertNotNull(installer.handed.lastEntry()!!.value.answer)
    }

    private fun says(status: Int, question: Intent? = null, unverified: Int? = null) {
        updater.onInstallerSays(InstallerWord(installer.handed.lastKey(), status, question, unverified))
        looper.idle()
    }

    @Test
    fun `a newer version is offered with what it changes, also by the app that starts after this one`() {
        assertNull(offered)
        assertTrue(look())
        val offer = UpdateOffer(updater.offer.value!!.info)
        assertEquals(offer, updater.offer.value)
        assertEquals(NEWEST, offer.info.versionCode)
        assertEquals(listOf("A noite chega antes", "Um aviso novo"), offer.info.changes)
        val at = updater.look.value.at!!
        assertTrue("$at", System.currentTimeMillis() - at in 0..20_000)
        open()
        assertEquals(offer, updater.offer.value)
        assertEquals(UpdateLook(at), updater.look.value)
        assertTrue(updater.showsCard.value)
        assertEquals("nobody asked for it yet", listOf("update.json"), github.asked)
    }

    @Test
    fun `no answer is told, and takes nothing away`() {
        github.away = true
        assertFalse(look())
        assertEquals(UpdateLook(at = null, failed = true), updater.look.value)
        github.away = false
        assertTrue(look())
        val before = updater.look.value
        assertEquals(NEWEST, offered)
        for (refuse in listOf<() -> Unit>({ github.away = true }, { github.away = false; github.newest = null }, { github.newest = "{}" }, { github.newest = "<html>" })) {
            refuse()
            assertFalse(look())
            assertEquals(before.copy(failed = true), updater.look.value)
            assertEquals(NEWEST, offered)
        }
    }

    @Test
    fun `with the newest one installed there is nothing to offer`() {
        github.publish(OURS)
        assertTrue(look())
        assertNull(offered)
        assertTrue(updater.look.value.run { at != null && !failed && !running })
        updater.update()
        looper.idle()
        assertEquals(emptyList<String>(), downloads())
    }

    /** One that breaks something is taken back, and the one before it is the newest again. */
    @Test
    fun `an offer goes when its version does`() {
        look()
        updater.cameToFront()
        assertTrue(updater.showsCard.value)
        github.publish(OURS)
        look()
        assertNull(offered)
        assertFalse(updater.showsCard.value)
        open()
        assertNull(offered)
    }

    @Test
    fun `two that look at once ask only once`() {
        github.stuckAt = 0
        val first = updater.look()
        assertTrue(first === updater.look())
        assertTrue(updater.look.value.running)
        github.stuckAt = null
        until { first.isCompleted }
        assertEquals(NEWEST, offered)
        assertEquals(listOf("update.json"), github.asked)
        look()
        assertEquals(listOf("update.json", "update.json"), github.asked)
    }

    @Test
    fun `Today begins to tell of it as the app is opened, not while someone reads`() {
        look()
        assertFalse(updater.showsCard.value)
        updater.leftFront()
        assertFalse(updater.showsCard.value)
        updater.cameToFront()
        assertTrue(updater.showsCard.value)
    }

    @Test
    fun `who asks for it on its page finds it on Today as well`() {
        updater.lookAsked()
        until { updater.showsCard.value }
        assertEquals(NEWEST, offered)
    }

    @Test
    fun `put away, only another version comes back`() {
        look()
        updater.cameToFront()
        updater.dismiss()
        assertFalse(updater.showsCard.value)
        updater.lookAsked()
        until { github.asked.size == 2 && !updater.look.value.running }
        assertFalse("the same one again", updater.showsCard.value)
        open()
        assertFalse("in the next app", updater.showsCard.value)
        assertEquals("its page has it still", NEWEST, offered)
        github.publish(NEWEST + 1, "Outra")
        look()
        updater.cameToFront()
        assertTrue(updater.showsCard.value)
    }

    @Test
    fun `a tap brings it, and Android gets the very file that was published`() {
        handOver()
        assertEquals(listOf("Health-Traxk-debug.apk"), downloads())
        val (session, handed) = installer.handed.entries.single()
        assertArrayEquals(published(), handed.file)
        assertEquals(app.packageName, app.packageManager.packageInstaller.getSessionInfo(session)!!.appPackageName)
        assertTrue(updater.showsCard.value)
        // A second tap changes nothing.
        updater.update()
        updater.cancel()
        looper.idle()
        assertEquals(Installing, step)
        assertEquals(1, installer.handed.size)
    }

    /** Only then does Android let it go without a question of its own, and only from Android 12 on can it be asked for. */
    @Test
    fun `the tap is told to Android as the yes`() {
        handOver()
        val asked = installer.handed.values.single().asked
        val action = asked.javaClass.getField("requireUserAction").getInt(asked)
        assertEquals(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED, action)
    }

    @Test
    @Config(sdk = [30])
    fun `on Android 11 it goes the same way, with Android's question`() {
        handOver()
        assertArrayEquals(published(), installer.handed.values.single().file)
    }

    @Test
    fun `what came with the version installed is told until there is another`() {
        look()
        github.install(NEWEST)
        github.publish(NEWEST)
        repeat(2) {
            open()
            assertNull(offered)
            assertEquals(listOf("A noite chega antes", "Um aviso novo"), updater.arrived)
            look()
        }
        github.install(NEWEST + 1)
        open()
        assertEquals("of a version that never was offered", emptyList<String>(), updater.arrived)
    }

    /** On a busy day the one that was offered in the morning is ten versions behind by the evening. */
    @Test
    fun `the newest one is brought, not the one that was offered`() {
        look()
        github.publish(NEWEST + 1, "Outra", "A noite chega antes", "Um aviso novo")
        handOver()
        assertEquals(NEWEST + 1, offered)
        assertArrayEquals(published(NEWEST + 1), installer.handed.values.single().file)
    }

    @Test
    fun `one that was taken back isn't brought any more`() {
        look()
        github.publish(OURS)
        updater.update()
        until { offered == null }
        assertEquals(emptyList<String>(), downloads())
        assertFalse(updater.showsCard.value)
    }

    @Test
    fun `it doesn't wait for a word on the newest that doesn't come`() {
        look()
        github.newest = null
        handOver()
        assertEquals(NEWEST, offered)
    }

    @Test
    fun `given up in the middle, it goes on from there`() {
        look()
        github.stuckAt = 40_000
        updater.update()
        until { step == Downloading(40) }
        updater.cancel()
        until { step == Offered }
        github.stuckAt = null
        downloads()
        handOver()
        assertEquals(listOf("Health-Traxk-debug.apk from 40000"), downloads())
        assertArrayEquals(published(), installer.handed.values.single().file)
    }

    /** The one before still has the file for a moment. */
    @Test
    fun `given up and wanted again at once, it goes on too`() {
        look()
        github.stuckAt = 40_000
        updater.update()
        until { step == Downloading(40) }
        handsOver {
            updater.cancel()
            updater.update()
            github.stuckAt = null
        }
        assertArrayEquals(published(), installer.handed.values.single().file)
    }

    @Test
    fun `a workout isn't cut short, and after it the update waits for another tap`() {
        look()
        held = UpdateHold.WORKOUT
        updater.update()
        until { step == Held(UpdateHold.WORKOUT) }
        pass(600)
        assertEquals(Held(UpdateHold.WORKOUT), step)
        held = UpdateHold.SENDING
        pass(2)
        assertEquals("another thing by now", Held(UpdateHold.SENDING), step)
        held = null
        // With the app in a pocket nobody needs to know at once.
        updater.uncovered(false)
        pass(600)
        assertEquals(Held(UpdateHold.SENDING), step)
        updater.uncovered(true)
        looper.idle()
        assertEquals(Offered, step)
        assertEquals("nothing was brought meanwhile", emptyList<String>(), downloads())
        handOver()
    }

    @Test
    fun `a workout that begins during the download isn't cut short either`() {
        look()
        github.stuckAt = 40_000
        updater.update()
        until { step == Downloading(40) }
        held = UpdateHold.WORKOUT
        github.stuckAt = null
        until { step == Held(UpdateHold.WORKOUT) }
        assertTrue(installer.handed.isEmpty())
        held = null
        pass(2)
        assertEquals(Offered, step)
        downloads()
        handOver()
        assertEquals("the file was there", emptyList<String>(), downloads())
    }

    @Test
    fun `the wait can be given up, and is with its card`() {
        look()
        held = UpdateHold.WORKOUT
        for (give in listOf(updater::cancel, updater::dismiss)) {
            updater.update()
            until { step is Held }
            assertTrue(updater.showsCard.value)
            give()
            until { step == Offered }
        }
        assertFalse(updater.showsCard.value)
        held = null
        pass(600)
        assertEquals(Offered, step)
    }

    @Test
    fun `another file than the one published never reaches Android`() {
        val wrong = listOf<Pair<String, () -> Unit>>(
            "another sum" to { github.publish(NEWEST, "Um", sum = "0f".repeat(32)) },
            "not an app" to { github.publish(NEWEST, "Dois"); shadowOf(app.packageManager).setPackageArchiveInfo(file().path, null) },
            "another app" to { github.publish(NEWEST, "Tres") { packageName = "com.another" } },
            "an older version" to { github.publish(NEWEST, "Quatro") { longVersionCode = OURS - 1 } },
            "another signature" to { github.publish(NEWEST, "Cinco") { signingInfo = github.signedBy("someone else") } },
        )
        for ((what, publish) in wrong) {
            publish()
            look()
            updater.update()
            until { step is Failed }
            assertEquals(what, Failed(WRONG_FILE), step)
            assertTrue("$what reached Android", installer.handed.isEmpty())
            assertFalse("$what is kept", file().exists())
        }
        // The card stays with what went wrong, and a tap on it tries anew.
        updater.cameToFront()
        assertEquals(Failed(WRONG_FILE), step)
        github.publish(NEWEST, "Um aviso novo")
        handOver()
    }

    /** Android 10 leaves it out for a file, and refuses one with another signature by itself. */
    @Test
    fun `an Android that doesn't tell who signed a file isn't a reason to stop`() {
        github.publish(NEWEST, "Um aviso novo") { signingInfo = null }
        handOver()
    }

    @Test
    fun `each answer of Android is told for what it is`() {
        val answers = mapOf(
            InstallerWord(0, PackageInstaller.STATUS_SUCCESS) to Installing,
            InstallerWord(0, PackageInstaller.STATUS_FAILURE) to Failed(REFUSED),
            InstallerWord(0, PackageInstaller.STATUS_FAILURE_BLOCKED) to Failed(REFUSED),
            InstallerWord(0, PackageInstaller.STATUS_FAILURE_ABORTED) to Offered,
            InstallerWord(0, PackageInstaller.STATUS_FAILURE_INVALID) to Failed(REFUSED),
            InstallerWord(0, PackageInstaller.STATUS_FAILURE_CONFLICT) to Failed(REFUSED),
            InstallerWord(0, PackageInstaller.STATUS_FAILURE_STORAGE) to Failed(NO_ROOM),
            InstallerWord(0, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE) to Failed(REFUSED),
            InstallerWord(0, PackageInstaller.STATUS_FAILURE_TIMEOUT) to Failed(REFUSED),
            InstallerWord(0, PackageInstaller.STATUS_FAILURE_ABORTED, unverified = PackageInstaller.DEVELOPER_VERIFICATION_FAILED_REASON_UNKNOWN) to Failed(UNVERIFIED),
            InstallerWord(0, PackageInstaller.STATUS_FAILURE_ABORTED, unverified = PackageInstaller.DEVELOPER_VERIFICATION_FAILED_REASON_NETWORK_UNAVAILABLE) to Failed(NO_ANSWER),
            InstallerWord(0, PackageInstaller.STATUS_FAILURE_ABORTED, unverified = PackageInstaller.DEVELOPER_VERIFICATION_FAILED_REASON_DEVELOPER_BLOCKED) to Failed(UNVERIFIED),
        )
        for ((word, then) in answers) {
            handOver()
            says(word.status, word.question, word.unverified)
            until { step == then }
            open()
        }
        downloads().let { assertEquals("the same file each time", 1, it.size) }
    }

    @Test
    fun `an answer to another session isn't an answer`() {
        handOver()
        updater.onInstallerSays(InstallerWord(installer.handed.lastKey() - 1, PackageInstaller.STATUS_FAILURE_ABORTED))
        looper.idle()
        assertEquals(Installing, step)
    }

    @Test
    fun `Android's question is opened once, and may be thought over`() {
        handOver()
        val question = Intent("android.content.pm.action.CONFIRM_INSTALL")
        says(PackageInstaller.STATUS_PENDING_USER_ACTION, question)
        assertEquals(question, updater.question.value)
        assertEquals(Installing, step)
        // It is opened, and stands over the app or takes the whole screen.
        updater.questionShown()
        updater.uncovered(false)
        updater.leftFront()
        assertNull(updater.question.value)
        assertTrue(updater.inFront)
        pass(3_600)
        assertEquals(Installing, step)
        says(PackageInstaller.STATUS_FAILURE_ABORTED)
        assertEquals("no was said", Offered, step)
        updater.cameToFront()
        updater.uncovered(true)
        updater.leftFront()
        assertFalse(updater.inFront)
    }

    @Test
    fun `a question left unanswered ends some time after the app is back`() {
        handOver()
        says(PackageInstaller.STATUS_PENDING_USER_ACTION, Intent("question"))
        updater.questionShown()
        updater.uncovered(false)
        pass(3_600)
        updater.uncovered(true)
        pass(55)
        assertEquals(Installing, step)
        pass(10)
        assertEquals(Offered, step)
        // The answer may come all the same.
        says(PackageInstaller.STATUS_FAILURE_STORAGE)
        assertEquals(Failed(NO_ROOM), step)
    }

    @Test
    fun `an installer that says nothing isn't waited for without end`() {
        handOver()
        updater.uncovered(false)
        pass(3_600)
        updater.uncovered(true)
        pass(115)
        assertEquals(Installing, step)
        pass(10)
        assertEquals(Failed(REFUSED), step)
    }

    /** Android may have closed the app while the installer was at work. */
    @Test
    fun `an answer finds the app that starts after the one that asked`() {
        handOver()
        start()
        assertEquals(Offered, step)
        val question = Intent("question")
        says(PackageInstaller.STATUS_PENDING_USER_ACTION, question)
        assertEquals(question, updater.question.value)
        updater.questionShown()
        says(PackageInstaller.STATUS_FAILURE_INCOMPATIBLE)
        assertEquals(Failed(REFUSED), step)
        // The new version, once it is there, has nothing to do with it.
        github.install(NEWEST)
        start()
        says(PackageInstaller.STATUS_SUCCESS)
        assertNull(updater.offer.value)
    }

    @Test
    fun `without internet it says so, and asks nothing more of who comes back later`() {
        look()
        github.away = true
        updater.update()
        // It waits a little between one try and the next.
        until { pass(1); step == Failed(NO_ANSWER) }
        assertEquals(3, downloads().size)
        github.away = false
        updater.leftFront()
        assertEquals(Failed(NO_ANSWER), step)
        updater.cameToFront()
        assertEquals(Offered, step)
        assertTrue(updater.showsCard.value)
    }

    @Test
    fun `without room it says so, and offers it again to who made some`() {
        installer.full = true
        look()
        updater.update()
        until { step is Failed }
        updater.leftFront()
        assertEquals(Failed(NO_ROOM), step)
        installer.full = false
        updater.cameToFront()
        assertEquals(Offered, step)
        downloads()
        handOver()
        assertEquals(emptyList<String>(), downloads())
    }

    @Test
    fun `nothing is left of what isn't wanted any more`() {
        look()
        github.stuckAt = 40_000
        updater.update()
        until { step == Downloading(40) }
        updater.cancel()
        until { step == Offered }
        github.stuckAt = null
        // Cut by Android before it was committed.
        installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
        github.publish(NEWEST + 1, "Outra")
        handOver()
        assertEquals("sessions", 1, installer.handed.size)
        assertEquals(listOf(file(NEWEST + 1)), file().parentFile!!.listFiles()!!.toList())
        github.install(NEWEST + 1)
        open()
        until { file().parentFile!!.listFiles()!!.isEmpty() }
    }

    /** They had the app in their hands as Android closed it. */
    @Test
    fun `who saw it close gets it back, once`() {
        handOver()
        github.install(NEWEST)
        start()
        assertTrue(updater.wasSeenClosing())
        assertFalse(updater.wasSeenClosing())
        start()
        assertFalse(updater.wasSeenClosing())
    }

    @Test
    fun `who had left it doesn't`() {
        look()
        github.stuckAt = 40_000
        updater.update()
        until { step == Downloading(40) }
        updater.leftFront()
        handsOver { github.stuckAt = null }
        github.install(NEWEST)
        start()
        assertFalse(updater.wasSeenClosing())
    }

    @Test
    fun `nor does who installed it another way`() {
        // Refused here, and downloaded by the browser instead.
        handOver()
        says(PackageInstaller.STATUS_FAILURE)
        assertEquals(Failed(REFUSED), step)
        github.install(NEWEST)
        start()
        assertFalse(updater.wasSeenClosing())
        // Or a later one, while this one was on its way.
        github.install(OURS)
        open()
        handOver()
        github.install(NEWEST + 1)
        start()
        assertFalse(updater.wasSeenClosing())
    }

    /** One of a check, or built at home: what is published would take its place, or be refused for its signature. */
    @Test
    fun `a version that isn't published knows of no other`() {
        look()
        github.install(75)
        start()
        assertFalse(updater.enabled)
        assertNull(offered)
        assertTrue(File(app.cacheDir, "updates").listFiles().isNullOrEmpty())
    }

    private companion object {
        const val OURS = 100_283L
        const val NEWEST = 100_290L
    }
}
