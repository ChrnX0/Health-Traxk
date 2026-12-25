package club.touchtech.openmemeband.features

import android.app.Application
import android.app.Notification
import android.app.Person
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.res.Configuration
import android.os.Process
import android.service.notification.StatusBarNotification
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.HiddenNotices
import club.touchtech.openmemeband.protocol.rules.AppRule
import club.touchtech.openmemeband.protocol.wire.ProtoDump
import club.touchtech.openmemeband.service.Android17Runner
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Since Android 15 a message with a verification code comes without its text to an app that has no watch or band registered with
 * Android, and nothing in it says so. It is the message one most wants on the wrist.
 */
abstract class HiddenMessages {
    protected val context: Application get() = RuntimeEnvironment.getApplication()
    protected val link = FakeBandLink()
    protected var state = FeatureState(notificationsOn = true, allowedApps = setOf(MESSAGES, BANK))

    /** Whether a band is registered with Android, and how often it was asked to look at that again. */
    protected var registered = false
    protected var asked = 0

    /** A moment ago. What came more than an hour before the band can get it stays on the phone. */
    private val lately = System.currentTimeMillis() - 10_000

    protected fun forwarder(context: Context = this.context) =
        NotificationForwarder(context, link, { state }, wakeAt = {}, registered = { registered }, bindAgain = { asked++ }) { 1_000L }

    /** Android begins anew to give the app the notifications, and these are there. */
    private fun NotificationForwarder.sees(vararg shade: StatusBarNotification) = catchUp(sawUntil()) { shade.toList() }

    @Before
    fun theApps() = mapOf(MESSAGES to "Messages", BANK to "Bank").forEach { (app, name) ->
        shadowOf(context.packageManager).installPackage(
            PackageInfo().apply { packageName = app; applicationInfo = ApplicationInfo().apply { packageName = app; nonLocalizedLabel = name } },
        )
    }

    @Suppress("DEPRECATION") // the only public constructor
    protected fun posted(app: String, notice: Notification, at: Long, id: Int = 1) =
        StatusBarNotification(app, app, id, null, 1000, 0, 0, notice, Process.myUserHandle(), at)

    /** A chat with one more message, from [from]; null: written by the user. */
    protected fun message(text: String, at: Long = FIRST, from: Person? = ANA, me: Person = ME): StatusBarNotification = posted(
        MESSAGES,
        Notification.Builder(context, "c").setWhen(at).setStyle(Notification.MessagingStyle(me).addMessage(text, at, from)).build(),
        at,
    )

    /** From an app that writes notices, not messages. [long]: what it says when opened. */
    protected fun notice(text: String, at: Long = FIRST, long: String? = text): StatusBarNotification = posted(
        BANK,
        Notification.Builder(context, "c").setWhen(at).setContentTitle("Your bank").setContentText(text)
            .apply { long?.let { setStyle(Notification.BigTextStyle().bigText(it)) } }.build(),
        at,
    )

    /** The same in a chat of several. */
    protected fun inGroup(name: String, text: String): StatusBarNotification = posted(
        MESSAGES,
        Notification.Builder(context, "c").setWhen(FIRST)
            .setStyle(Notification.MessagingStyle(ME).setConversationTitle(name).setGroupConversation(true).addMessage(text, FIRST, ANA)).build(),
        FIRST,
    )

    protected fun hidden(sbn: StatusBarNotification) = HiddenNotices.withCode(context, sbn)

    /** The app posts the same one once more, a while later. */
    protected fun again(sbn: StatusBarNotification) = posted(sbn.packageName, sbn.notification, sbn.postTime + 5_000, sbn.id)

    /** What the band shows of the last one: the app, the title and the text. */
    protected fun shown(): List<String> = listOf(2, 3, 5).map { field ->
        Regex("^ +$field: \"(.*)\"$", RegexOption.MULTILINE).find(ProtoDump.describe(link.sent.last()))?.groupValues?.get(1).orEmpty()
    }

    /** The number that the band knows each by. */
    private fun ids(): List<String> = link.sent.map { Regex("^ +7: (\\d+)$", RegexOption.MULTILINE).find(ProtoDump.describe(it))!!.groupValues[1] }

    @Test
    fun `a message whose text Android hides isn't taken for an answer of the user's own`() {
        forwarder().onPosted(hidden(message("Your code is 482913")))
        assertEquals(listOf("7/0"), link.commands)
        assertEquals("Messages", shown()[1])
    }

    /** All of them say the same. */
    @Test
    fun `the next one in the same chat buzzes too, and the same one posted again doesn't`() {
        val forwarder = forwarder()
        val (first, second) = hidden(message("Your code is 482913")) to hidden(message("Your code is 517204", at = FIRST + 60_000))
        listOf(first, again(first), second, again(second)).forEach(forwarder::onPosted)
        assertEquals(listOf("7/0", "7/0"), link.commands)
    }

    @Test
    fun `so does the next notice of an app that writes no messages`() {
        val forwarder = forwarder()
        val (first, second) = hidden(notice("482913")) to hidden(notice("517204", at = FIRST + 60_000))
        listOf(first, again(first), second, again(second)).forEach(forwarder::onPosted)
        assertEquals(listOf("7/0", "7/0"), link.commands)
        assertEquals("Bank", shown()[1])
    }

    /** "Sensitive notification content hidden" would help nobody. */
    @Test
    fun `without a band registered it says why there is no text, and where to have it`() {
        forwarder().onPosted(hidden(message("Your code is 482913")))
        assertEquals(listOf("Messages", "Messages", "Android hid this text. To see codes here, open Alerts & calls in the app."), shown())
        assertEquals("there is nothing for Android to look at", 0, asked)
    }

    /** Android looks at that only as it begins to give the notifications, and the band may have been registered since. */
    @Test
    fun `with a band registered Android is asked to look again, once`() {
        val forwarder = forwarder()
        forwarder.onPosted(hidden(message("Your code is 482913")))
        registered = true
        listOf("517204", "660132").forEachIndexed { i, code -> forwarder.onPosted(hidden(message("Your code is $code", at = FIRST + (i + 1) * 60_000))) }
        assertEquals(1, asked)
        assertEquals("the page has nothing more to do", HiddenNotices.CODE, shown()[2])
    }

    @Test
    fun `the whole text takes its place once Android gives it`() {
        val forwarder = forwarder()
        val whole = message("Your code is 482913", at = lately)
        forwarder.onPosted(hidden(whole))
        forwarder.sees(whole)
        assertEquals(listOf("Messages", "Ana", "Your code is 482913"), shown())
        assertEquals("one beside the other", 1, ids().distinct().size)
        forwarder.sees(whole)
        assertEquals("said again", 2, link.sent.size)
    }

    /** The first buzz said nothing. */
    @Test
    fun `also of an app that may buzz only now and then`() {
        state = state.copy(appRules = mapOf(MESSAGES to AppRule(cooldownSeconds = 600)))
        val forwarder = forwarder()
        val whole = message("Your code is 482913", at = lately)
        forwarder.onPosted(hidden(whole))
        forwarder.sees(whole)
        assertEquals("Your code is 482913", shown()[2])
        forwarder.onPosted(message("Are you there?", at = lately + 5_000))
        assertEquals("the next one didn't wait", 2, link.sent.size)
    }

    @Test
    fun `what comes after one without its text waits for its turn`() {
        state = state.copy(appRules = mapOf(MESSAGES to AppRule(cooldownSeconds = 600)))
        val forwarder = forwarder()
        forwarder.onPosted(hidden(message("Your code is 482913", at = lately)))
        forwarder.onPosted(message("Are you there?", at = lately + 5_000))
        assertEquals(1, link.sent.size)
    }

    @Test
    fun `a rule that waits for a word finds it once the text is there`() {
        state = state.copy(appRules = mapOf(MESSAGES to AppRule(onlyIf = listOf("code"))))
        val forwarder = forwarder()
        val whole = message("Your code is 482913", at = lately)
        forwarder.onPosted(hidden(whole))
        assertEquals(emptyList<String>(), link.commands)
        forwarder.sees(whole)
        assertEquals("Your code is 482913", shown()[2])
    }

    @Test
    fun `out of reach until the text is there, the band gets only that`() {
        val forwarder = forwarder()
        val whole = message("Your code is 482913", at = lately)
        link.isReady = false
        forwarder.onPosted(hidden(whole))
        forwarder.sees(whole)
        link.isReady = true
        forwarder.onReady()
        assertEquals(listOf("7/0"), link.commands)
        assertEquals("Your code is 482913", shown()[2])
    }

    @Test
    fun `out of reach as the text came, the band gets it when it is back`() {
        state = state.copy(appRules = mapOf(MESSAGES to AppRule(cooldownSeconds = 600)))
        val forwarder = forwarder()
        val whole = message("Your code is 482913", at = lately)
        forwarder.onPosted(hidden(whole))
        link.isReady = false
        forwarder.sees(whole)
        link.isReady = true
        forwarder.onReady()
        assertEquals("Your code is 482913", shown()[2])
        assertEquals("one beside the other", 1, ids().distinct().size)
    }

    @Test
    fun `still without its text, it isn't said again`() {
        val forwarder = forwarder()
        val one = hidden(message("Your code is 482913", at = lately))
        forwarder.onPosted(one)
        forwarder.sees(one)
        assertEquals(1, link.sent.size)
    }

    @Test
    fun `read on the phone, it leaves the wrist`() {
        val forwarder = forwarder()
        val one = hidden(message("Your code is 482913"))
        forwarder.onPosted(one)
        forwarder.onRemoved(one)
        assertEquals(listOf("7/0", "7/1"), link.commands)
    }

    /** A maker may have its own. */
    @Test
    fun `in words that aren't Android's it still isn't an answer of the user's own`() {
        val forwarder = forwarder()
        val (first, second) = listOf(FIRST, FIRST + 60_000).map { HiddenNotices.withCode(context, message("Your code is 482913", at = it), says = "Protected") }
        listOf(first, again(first), second, again(second)).forEach(forwarder::onPosted)
        assertEquals(listOf("7/0", "7/0"), link.commands)
        assertEquals(listOf("Messages", "Messages", "Protected"), shown())
    }

    /** Android leaves it behind in the copy. */
    @Test
    fun `the name of the group doesn't get to the wrist`() {
        forwarder().onPosted(hidden(inGroup("Family", "Your code is 482913")))
        assertEquals("Messages", shown()[1])
    }

    /** Then the phone's own hour tells one from the next. */
    @Test
    fun `an app that doesn't say when buzzes for each too`() {
        fun notice(at: Long) = hidden(posted(BANK, Notification.Builder(context, "c").setWhen(0).setContentTitle("Your bank").setContentText("482913").build(), at))
        val forwarder = forwarder()
        listOf(notice(FIRST), notice(FIRST), notice(FIRST + 60_000)).forEach(forwarder::onPosted)
        assertEquals(listOf("7/0", "7/0"), link.commands)
    }

    @Test
    fun `the report tells how many, and nothing of them`() {
        val forwarder = forwarder()
        registered = true
        val one = hidden(message("Your code is 482913"))
        link.isReady = false
        forwarder.onPosted(one)
        link.isReady = true
        forwarder.onReady()
        listOf(again(one), hidden(notice("517204"))).forEach(forwarder::onPosted)
        assertEquals(
            "Texts kept back by Android: code 2; band registered with Android: true, notification access begun anew: true",
            forwarder.report().single { "kept back" in it },
        )
    }

    @Test
    fun `what the user wrote stays on the phone`() {
        val forwarder = forwarder()
        forwarder.onPosted(message("On my way", from = null))
        forwarder.onPosted(message("On my way", from = ME))
        val withKey = Person.Builder().setName("Eu").setKey("me").build()
        forwarder.onPosted(message("On my way", from = withKey, me = withKey))
        assertEquals(emptyList<String>(), link.commands)
        forwarder.onPosted(message("Where are you?"))
        assertEquals(listOf("Messages", "Ana", "Where are you?"), shown())
    }

    protected companion object {
        const val MESSAGES = "com.example.messages"
        const val BANK = "com.example.bank"
        const val FIRST = 1_700_000_000_000
        val ME: Person get() = Person.Builder().setName("Eu").build()
        val ANA: Person get() = Person.Builder().setName("Ana").build()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class HiddenNotificationsTest : HiddenMessages() {
    /** It began by writing over the short text only. */
    @Test
    fun `what the first Android 15 left whole goes whole`() {
        val half = Notification.Builder(context, "c").setContentTitle("Bank").setContentText(HiddenNotices.CODE)
            .setStyle(Notification.BigTextStyle().bigText("Your code is 482913")).build()
        forwarder().onPosted(posted(BANK, half, FIRST))
        assertEquals("Your code is 482913", shown()[2])
    }
}

/** Since Android 17 the user can lock an app, and nobody else gets a word of what comes from it. */
@RunWith(Android17Runner::class)
@Config(manifest = Config.NONE, sdk = [37])
class HiddenNotificationsOnAndroid17Test : HiddenMessages() {
    /** Android writes in the language of the phone. The Android 15 that runs here has the sentence only in English. */
    @Test
    @Config(qualifiers = "pt-rBR")
    fun `it says so in the language of the app, whatever the phone's is`() {
        fun hidden(at: Long) = HiddenNotices.withCode(context, message("Seu código é 482913", at), says = HiddenNotices.CODE_IN_PORTUGUESE)
        forwarder().onPosted(hidden(FIRST))
        assertEquals("O Android escondeu este texto. Para ver códigos aqui, abra Alertas e chamadas no app.", shown()[2])
        forwarder(context.createConfigurationContext(Configuration().apply { setLocale(Locale.ENGLISH) })).onPosted(hidden(FIRST + 60_000))
        assertEquals("Android hid this text. To see codes here, open Alerts & calls in the app.", shown()[2])
    }

    @Test
    fun `each message of a locked app buzzes`() {
        val forwarder = forwarder()
        val (first, second) = listOf(message("Hi"), message("Are you there?", at = FIRST + 60_000)).map { HiddenNotices.ofLockedApp(context, it) }
        listOf(first, again(first), second, again(second)).forEach(forwarder::onPosted)
        assertEquals(listOf("7/0", "7/0"), link.commands)
        assertEquals(listOf("Messages", "Messages", "New message"), shown())
    }

    @Test
    fun `also in a chat that opens in a bubble`() {
        forwarder().onPosted(HiddenNotices.ofLockedApp(context, message("Hi"), inBubble = true))
        assertEquals(listOf("7/0"), link.commands)
        assertEquals("New message", shown()[2])
    }

    @Test
    fun `each notice of a locked app buzzes`() {
        val forwarder = forwarder()
        listOf(notice("One", long = null), notice("Another", at = FIRST + 60_000, long = null))
            .map { HiddenNotices.ofLockedApp(context, it) }.forEach(forwarder::onPosted)
        assertEquals(listOf("7/0", "7/0"), link.commands)
        assertEquals(listOf("Bank", "Bank", "New notification"), shown())
    }

    /** Android leaves the long text behind in the copy. */
    @Test
    fun `what a locked app wrote at length doesn't get to the wrist`() {
        forwarder().onPosted(HiddenNotices.ofLockedApp(context, notice("Your balance is 1,204.30")))
        assertEquals(listOf("Bank", "Bank", "New notification"), shown())
    }

    /** And the name of the group. */
    @Test
    fun `nor who a locked app has a group of`() {
        forwarder().onPosted(HiddenNotices.ofLockedApp(context, inGroup("Family", "Hi")))
        assertEquals(listOf("Messages", "Messages", "New message"), shown())
    }

    /** It is Android's sentence, but the title is the app's own. */
    @Test
    fun `an app that itself says only that there is a new message keeps its title`() {
        fun notice(at: Long) = posted(BANK, Notification.Builder(context, "c").setWhen(at).setContentTitle("Ana").setContentText("New message").build(), at)
        val forwarder = forwarder()
        listOf(notice(FIRST), again(notice(FIRST)), notice(FIRST + 60_000)).forEach(forwarder::onPosted)
        assertEquals(listOf("7/0", "7/0"), link.commands)
        assertEquals(listOf("Bank", "Ana", "New message"), shown())
    }

    /** No band changes what Android does with these. */
    @Test
    fun `for a locked app Android isn't asked to look again`() {
        val forwarder = forwarder()
        registered = true
        forwarder.onPosted(HiddenNotices.ofLockedApp(context, message("Hi")))
        assertEquals(0, asked)
    }
}
