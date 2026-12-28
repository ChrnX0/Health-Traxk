package club.touchtech.openmemeband.features

import android.app.Notification
import android.content.Context
import android.os.Process
import android.service.notification.StatusBarNotification
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.NotificationRef
import club.touchtech.openmemeband.protocol.rules.AppRule
import club.touchtech.openmemeband.protocol.wire.ProtoDump
import kotlin.random.Random
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Chats that say something, say it again and are cleared, in any order, while the band is carried away before the phone notices, some are seen on the
 * wrist and Android closes the app. Whenever the band is in reach it shows what the phone shows and the wearer hasn't seen there, and it buzzes for
 * nothing that it shows already. JUnit 4, for Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class RandomNoticesTest {
    private enum class Act(val weight: Int) { SAYS(12), GOES(4), SEEN(3), CARRIED(3), NOTICED(4), BACK(7), CLOSED(2), OPENED(5), LATER(4) }

    private data class Step(val act: Act, val chat: Int, val text: Char) {
        override fun toString() = when (act) {
            Act.SAYS -> "chat $chat says $text"
            Act.GOES -> "chat $chat is cleared on the phone"
            Act.SEEN -> "chat $chat is seen on the wrist"
            Act.CARRIED -> "the band is carried away"
            Act.NOTICED -> "the phone notices"
            Act.BACK -> "the band is back"
            Act.CLOSED -> "Android closes the app"
            Act.OPENED -> "the app is there again"
            Act.LATER -> "five minutes go by"
        }
    }

    private val context: Context get() = RuntimeEnvironment.getApplication()

    /** A phone and a band, and what they do with [state]. A step that can't be now is left out. */
    private inner class World(private val state: FeatureState) {
        private val shade = LinkedHashMap<Int, StatusBarNotification>()

        /** What the band shows, by the number it has there. */
        private val wrist = LinkedHashMap<Int, String>()

        /** The chats that said something else since the wrist got their text: the same one again may be told again. */
        private val changed = HashSet<Int>()

        /** What the wearer saw and cleared on the wrist, by chat, until the wrist gets something else from it. */
        private val seen = HashMap<Int, Char>()
        private var now = 10_000_000L
        private var awaySince: Long? = null
        private var alarm: Long? = null
        private var wrong: String? = null
        private var link = link()
        private var forwarder: NotificationForwarder? = null

        init {
            KeptNotifications.NONE.write(context)
            start()
        }

        private fun link() = FakeBandLink().apply { onSend = ::receives }

        private fun start() {
            forwarder = NotificationForwarder(context, link, { state }, wakeAt = { alarm = it }, registered = { true }) { now }.apply {
                catchUp(sawUntil()) { shade.values.toList() }
            }
        }

        private fun receives(bytes: ByteArray) {
            val says = ProtoDump.describe(bytes)
            fun texts(field: Int) = Regex("^ +$field: \"(.*)\"$", RegexOption.MULTILINE).findAll(says).map { it.groupValues[1] }.toList()
            if (FakeBandLink.commandOf(bytes) == "7/1") {
                says.lines().map { it.trim() }.filter { it.startsWith("1: ") }.drop(1).forEach { wrist -= it.substringAfter(": ").toInt() }
                return
            }
            val one = "${texts(3).first()} ${texts(5).first()}"
            val chat = one[4].digitToInt()
            seen -= chat
            if (!changed.remove(chat) && one in wrist.values) wrong = "it buzzes for \"$one\", which it shows already"
            wrist[Regex("^ +7: (\\d+)$", RegexOption.MULTILINE).find(says)!!.groupValues[1].toInt()] = one
        }

        @Suppress("DEPRECATION") // the only public constructor
        private fun notice(chat: Int, text: Char): StatusBarNotification {
            val n = Notification.Builder(context, "c").setContentTitle("chat$chat").setContentText("$text").build()
            return StatusBarNotification(CHAT, CHAT, chat, null, 1000, 0, 0, n, Process.myUserHandle(), System.currentTimeMillis())
        }

        private fun textOf(chat: Int) = shade[chat]?.notification?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.single()

        fun take(step: Step) {
            val chat = step.chat
            // Android and the app tell the order of things by the millisecond.
            val last = System.currentTimeMillis()
            while (System.currentTimeMillis() == last) Thread.onSpinWait()
            when (step.act) {
                Act.SAYS -> {
                    if (textOf(chat).let { it != null && it != step.text }) changed += chat
                    shade[chat] = notice(chat, step.text)
                    forwarder?.onPosted(shade.getValue(chat))
                }
                Act.GOES -> {
                    forwarder?.onRemoved(shade.remove(chat) ?: return)
                    if (forwarder != null) seen -= chat
                }
                // Out of reach the app doesn't hear of it.
                Act.SEEN -> if (link.isReady && !link.gone) {
                    val (id, one) = wrist.entries.firstOrNull { it.value.startsWith("chat$chat ") } ?: return
                    wrist -= id
                    seen[chat] = one.last()
                    forwarder!!.onBand(Incoming.DismissedOnBand(listOf(NotificationRef(id, CHAT))))
                }
                Act.CARRIED -> if (link.isReady) {
                    link.gone = true
                    awaySince = now
                }
                Act.NOTICED -> if (link.gone) link.lose()
                Act.BACK -> if (!link.isReady && forwarder != null) {
                    awaySince = null
                    link.isReady = true
                    forwarder!!.onReady()
                }
                Act.CLOSED -> if (forwarder != null) {
                    if (link.gone) link.lose()
                    link = link().apply { isReady = false }
                    forwarder = null
                    alarm = null
                    awaySince = awaySince ?: now
                }
                Act.OPENED -> if (forwarder == null) {
                    start()
                    seen.keys.retainAll(shade.keys)
                }
                // What came more than an hour before the band is back stays on the phone: here none does.
                Act.LATER -> if (awaySince.let { it == null || now - it < 40 * 60_000 }) {
                    now += 5 * 60_000 + 1
                    if (alarm.let { it != null && it <= now }) {
                        alarm = null
                        forwarder?.repeatDue()
                    }
                }
            }
        }

        fun problem(): String? {
            wrong?.let { return it }
            if (forwarder == null || !link.isReady || link.gone) return null
            val right = shade.keys.mapNotNull { chat -> textOf(chat)?.takeIf { it != seen[chat] }?.let { "chat$chat $it" } }
            return if (wrist.values.sorted() == right.sorted()) null else "the wrist shows ${wrist.values.sorted()}, not ${right.sorted()}"
        }
    }

    /** What went wrong with these [steps], and after how many of them. */
    private fun play(steps: List<Step>, state: FeatureState): Pair<Int, String>? {
        val world = World(state)
        (steps + END).forEachIndexed { i, step ->
            world.take(step)
            world.problem()?.let { return i to it }
        }
        return null
    }

    /** The fewest of the [steps] that still go wrong. */
    private fun shortest(steps: List<Step>, state: FeatureState): List<Step> {
        var left = steps
        do {
            val before = left.size
            for (i in left.indices.reversed()) {
                val fewer = left.filterIndexed { k, _ -> k != i }
                if (play(fewer, state) != null) left = fewer
            }
        } while (left.size < before)
        return left
    }

    /** The same story with the first chat called 0 and the first text a, so that two of a kind are told once. */
    private fun plain(steps: List<Step>): List<Step> {
        val chats = steps.filter { it.act in OF_A_CHAT }.map { it.chat }.distinct()
        val texts = steps.filter { it.act == Act.SAYS }.map { it.text }.distinct()
        return steps.map { it.copy(chat = chats.indexOf(it.chat).coerceAtLeast(0), text = "abc"[texts.indexOf(it.text).coerceAtLeast(0)]) }
    }

    private fun live(seeds: IntRange, rule: AppRule?) {
        val state = FeatureState(notificationsOn = true, allowedApps = setOf(CHAT), dismissOnPhone = false, appRules = if (rule == null) emptyMap() else mapOf(CHAT to rule))
        val stories = LinkedHashMap<String, Int>()
        for (seed in seeds) {
            val random = Random(seed)
            val steps = List(STEPS) {
                var at = random.nextInt(Act.entries.sumOf { it.weight })
                Step(Act.entries.first { a -> (at < a.weight).also { at -= a.weight } }, random.nextInt(3), "abc".random(random))
            }
            if (play(steps, state) == null) continue
            val few = plain(shortest(steps, state))
            val (at, what) = play(few, state) ?: error("seed $seed doesn't go wrong every time")
            stories.merge((few + END).take(at + 1).joinToString("\n  ", "\n  ") + "\n  => $what", 1, Int::plus)
        }
        if (stories.isNotEmpty()) fail(stories.entries.sortedByDescending { it.value }.take(12).joinToString("\n") { "${it.value} times:${it.key}" })
    }

    @Test
    fun `what the phone and the wrist show is the same`() = live(1..120, rule = null)

    @Test
    fun `so it is with an app that buzzes again until it is seen`() = live(1..120, AppRule(repeatEveryMinutes = 5, repeatTimes = 2))

    private companion object {
        const val CHAT = "com.chat"
        const val STEPS = 40
        val OF_A_CHAT = setOf(Act.SAYS, Act.GOES, Act.SEEN)
        val END = listOf(Act.OPENED, Act.NOTICED, Act.BACK).map { Step(it, 0, 'a') }
    }
}
