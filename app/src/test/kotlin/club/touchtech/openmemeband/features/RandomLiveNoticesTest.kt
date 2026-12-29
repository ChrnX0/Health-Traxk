package club.touchtech.openmemeband.features

import android.app.Application
import android.app.NotificationManager
import android.os.PowerManager
import android.service.notification.StatusBarNotification
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.LiveCard
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.data.ranking
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.NotificationRef
import java.util.TreeMap
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.random.Random
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.suspendCancellableCoroutine
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Downloads, scores and chats that come, say something else, turn into one another and go, in any order, while the band is carried away before
 * the phone notices, some are dismissed on the wrist, a rule holds them for a while, the person switches the cards off and on, and Android stops
 * telling the app what is in the shade, or closes it. Whenever the band is in reach each of them has one place on the wrist and says there what it
 * says on the phone, and the wrist vibrates for what the phone sounds for and for nothing else. JUnit 4, for Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "pt-rBR")
class RandomLiveNoticesTest : PhoneNotices() {
    /** [BAR] says how far it is, [WORDS] only stays in the shade, and one that is [PLAIN] is a message like any other. */
    private enum class Kind { BAR, WORDS, PLAIN }

    private enum class Act(val weight: Int) {
        SAYS(18), GOES(3), SWIPED(4), CARRIED(3), NOTICED(6), RESTARTS(1), BACK(12), CLOSED(2), OPENED(20), LETS_GO(1), LISTENS(20), READS(20),
        OFF(1), ON(8), RULE(1), NO_RULE(8), SOON(5), LATER(6),
    }

    private data class Step(val act: Act, val slot: Int = 0, val said: Said = Said(Kind.BAR, 'a', 20), val loud: Boolean = false) {
        override fun toString() = when (act) {
            Act.SAYS -> "number $slot ${if (loud) "sounds" else "says"}: $said"
            Act.GOES -> "number $slot leaves the phone"
            Act.SWIPED -> "number $slot is swiped away on the wrist"
            Act.CARRIED -> "the band is carried away"
            Act.NOTICED -> "the phone notices"
            Act.RESTARTS -> "the band restarts out of reach"
            Act.BACK -> "the band is back"
            Act.CLOSED -> "Android closes the app"
            Act.OPENED -> "the app is there again"
            Act.LETS_GO -> "Android tells it nothing more"
            Act.LISTENS -> "Android tells it what comes"
            Act.READS -> "it reads the shade"
            Act.OFF -> "the person switches the cards off"
            Act.ON -> "the person switches the cards on"
            Act.RULE -> "a rule holds them"
            Act.NO_RULE -> "the rule ends"
            Act.SOON -> "five seconds go by"
            Act.LATER -> "a minute goes by"
        }
    }

    /** What a notice says. Only one of the kind BAR has a [percent]. */
    private data class Said(val kind: Kind, val text: Char, val percent: Int?) {
        /** As a message, which doesn't tell how far something got. */
        fun isSameMessageAs(other: Said?) = other != null && kind == other.kind && text == other.text

        override fun toString() = "$text, ${percent?.let { "at $it%" } ?: if (kind == Kind.WORDS) "and stays" else "a message"}"
    }

    /** What stands in one place on the wrist. */
    private data class Place(val slot: Int, val live: Boolean, val text: Char, val percent: Int?) {
        override fun toString() = "number $slot: $text" + (percent?.let { ", $it%" }.orEmpty()) + if (live) "" else " (a message)"
    }

    /** What the app can know of one that changes in place, seen from outside. */
    private class Known(var due: Long) {
        /** Dismissed on the wrist, and the phone sounded for no news since. Null when nobody can say whether that was news. */
        var dismissed: Boolean? = false

        /** What the app last told the wrist, or kept from it by a rule. It may have gone nowhere. Null when the app knows of nothing. */
        var told: Said? = null

        /** Whether [told] is what the app takes it for. */
        var sure = true

        /** Whether the app, since it was opened, heard what it says. */
        var heard = false

        /** When the phone last sounded for it, unless that had its turn on the wrist, or 0. */
        var soundedAt = 0L

        /** When the phone last sounded for news that waits for the wrist, which vibrates for it once. */
        var waits: Long? = null

        /** Nobody can say from outside whether something waits. */
        var mayWait = false

        /** Since when what the app tells of it goes nowhere. */
        var lostAt: Long? = null

        /** The same as [waits] and [mayWait], of what the app takes for told. */
        var lost: Long? = null
        var mayBeLost = false
    }

    private class Timer(val at: Long, val goesOn: CancellableContinuation<Unit>)

    private val quietly by lazy { ranking(NotificationManager.IMPORTANCE_LOW) }
    private val aloud by lazy { ranking(NotificationManager.IMPORTANCE_DEFAULT) }

    @Before
    fun theScreenIsOff() = shadowOf(context.getSystemService(PowerManager::class.java)).turnScreenOn(false)

    /** A phone, a band and the app between them. */
    private inner class World {
        private inner class App {
            var wrong: Throwable? = null
            val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob() + CoroutineExceptionHandler { _, e -> wrong = e })
            val ordinary = NotificationForwarder(context, link, { state }, ::lets, wakeAt = {}, registered = { true }) { now }
            val live = LiveNotices(context, scope, link, { state }, ordinary, ::lets, clock = { now }, wait = ::rest)
        }

        private var now = 10_000_000L
        private val timers = mutableListOf<Timer>()
        private var state = FeatureState(notificationsOn = true, allowedApps = setOf(FOOD), liveNotices = true, dismissOnPhone = false)

        /** What is on the phone, by number. */
        private val shade = TreeMap<Int, StatusBarNotification>()
        private val says = TreeMap<Int, Said>()

        /** What is on the wrist, by the number that the band knows it by. */
        private val wrist = LinkedHashMap<Int, Place>()

        /** What the app takes for being there once the band is gone, until the phone notices. */
        private val believed = LinkedHashMap<Int, Place>()

        /** How often the wrist vibrated for each, and how often it may have. */
        private val buzzed = HashMap<Int, Int>()
        private val maySound = HashMap<Int, Int>()

        /** The ones whose card made the wrist vibrate in this step, or would have if it had got there. */
        private val rang = mutableListOf<Int>()

        private var link = link()
        private var app: App? = App()

        /** Android tells the app of what comes and goes. */
        private var listening = false

        /** The app looked at the shade since then: first for the ones that change in place, then for the others. */
        private var saw = false
        private var caughtUp = false
        private var since = 0L

        /** Since when nobody tells the app anything. */
        private var blindAt = now
        private var ruleLets = true
        private var ruleAt = now - 3_600_000

        private val known = HashMap<Int, Known>()

        /** The ones that the phone sounded for while the app hadn't read the shade yet. */
        private val unread = HashSet<Int>()

        /** Nobody can say from outside whether the app knows that these go on: it heard nothing for a while. Of one with a bar it knows once it looks. */
        private val vague = HashSet<Int>()

        /** The ones that the app took for a card and the wrist has never had as messages, which they are once the person wants no cards. */
        private val asCard = HashSet<Int>()

        /** What each last said as a message like any other: the wrist has that, as far as the app knows, or it waits for the band. */
        private val asMessage = HashMap<Int, Said>()

        /** When each came as a message that the wrist never got, the newest one last. */
        private val owed = LinkedHashMap<Int, Long>()

        /** The ones that waited for the band when Android closed the app, until that reads the shade. */
        private val kept = HashSet<Int>()

        /** The ones whose message was swiped away on the wrist, and that said nothing new since. */
        private val swiped = HashSet<Int>()

        /** Nobody can say from outside whether the app takes the message of these for being on the wrist, or keeps it for when the band is back. */
        private val unsure = HashSet<Int>()

        /** The text of the messages that were seen on the wrist, or that a band which starts anew doesn't have any more. */
        private val seen = HashMap<Int, Char>()

        /** Since when the wrist says something else than the phone. */
        private val lateSince = HashMap<Int, Long>()
        private var wrong: String? = null

        init {
            take(Step(Act.LISTENS))
            take(Step(Act.READS))
        }

        private val option get() = state.liveNotices
        private val inReach get() = app != null && link.isReady && !link.gone

        /** As far as the app knows. */
        private val onWrist get() = if (link.gone) believed.values else wrist.values

        private fun link() = FakeBandLink().apply {
            onSend = { hears(it, wrist) }
            onNowhere = { hears(it, believed) }
        }

        private fun lets(title: String) = ruleLets || title.endsWith("!")

        private suspend fun rest(millis: Long) = suspendCancellableCoroutine { c ->
            val timer = Timer(now + millis, c)
            timers += timer
            c.invokeOnCancellation { timers -= timer }
        }

        private fun goOn(millis: Long) {
            val end = now + millis
            var looks = 0
            while (true) {
                val next = timers.filter { it.at <= end }.minByOrNull { it.at } ?: break
                check(++looks < 1_000) { "it looks again and again" }
                now = maxOf(now, next.at)
                timers -= next
                next.goesOn.resume(Unit)
            }
            now = end
        }

        /** The band, or nobody when what is [there] is only what the app takes for it. */
        private fun hears(bytes: ByteArray, there: MutableMap<Int, Place>) {
            val said = Message(bytes).message(9)!!
            said.message(4)?.all(1)?.forEach { there.remove(Message(it).int(1)) }
            val notice = said.message(3)?.message(1) ?: return
            val live = notice.message(14)?.let(LiveCard::read)
            val slot = (live?.title ?: notice.text(3)!!)[1].digitToInt()
            val place = Place(slot, live != null, (live?.text ?: notice.text(5)!!).single(), live?.percent)
            val before = there.put(notice.int(7)!!, place)
            if (before != null && before.slot != slot) wrong = "$place takes the place of $before"
            val got = there === wrist
            if (got && live?.quiet != true) buzzed.merge(slot, 1, Int::plus)
            if (live == null) {
                isNew(slot)
                if (got) seen -= slot else owed[slot] = now
                return
            }
            if (!live.quiet) rang += slot
            known[slot]?.run {
                told = Said(if (live.percent == null) Kind.WORDS else Kind.BAR, place.text, live.percent)
                sure = true
                if (got) return
                if (lostAt == null) lostAt = now
                if (!live.quiet) if (waits != null) lost = waits else mayBeLost = true
            }
        }

        /** The app learns that all that it told since the band was carried away went nowhere. */
        private fun notices() {
            link.lose()
            onlyTheNewestWait()
            for (one in known.values) {
                val lostAt = one.lostAt ?: continue
                // The phone may have sounded since for what the wrist seemed to say already.
                one.waits = listOfNotNull(one.waits, one.lost, one.soundedAt.takeIf { it > lostAt }).maxOrNull()
                if (one.mayBeLost) one.mayWait = true
                one.told = null
                one.sure = true
                one.lostAt = null
                one.lost = null
                one.mayBeLost = false
            }
        }

        private fun onlyTheNewestWait() {
            while (owed.size > AT_ONCE) owed.keys.first().let {
                owed -= it
                unsure += it
            }
        }

        private fun notice(slot: Int, said: Said) = notice(if (said.kind == Kind.PLAIN) "n$slot!" else "n$slot", "${said.text}") {
            if (said.percent != null) setProgress(100, said.percent, false)
            setOngoing(!canBeMessage(slot, said))
        }

        /** What stays in the shade is never a message. */
        private fun canBeMessage(slot: Int, said: Said) = said.kind == Kind.PLAIN || said.kind == Kind.BAR && slot % 2 != 0

        /** Whether the phone sounding for this is news on the wrist, or null when nobody can say. How far something got is none. */
        private fun Known.isNews(said: Said): Boolean? = if (sure) told?.text != said.text else null

        /** The app hears what the one in this [slot] says now, and maybe that the phone [sounded] for it. */
        private fun learns(slot: Int, sounded: Boolean, dueIn: Long) {
            val said = says[slot]
            // Where nobody could say whether the app had it, it may be new to it now.
            val anew = (sounded || said?.kind != Kind.WORDS) && vague.remove(slot)
            // One that only stays says something on the wrist where that has it already, and would go on showing what it said before.
            val asWords = sounded || slot in known || slot in asMessage && slot !in swiped && slot !in unsure
            if (said == null || !option || said.kind == Kind.PLAIN || said.kind == Kind.WORDS && !asWords) {
                if (option && said?.kind == Kind.WORDS && slot in unsure) vague += slot
                known -= slot
                return
            }
            val one = known.getOrPut(slot) { Known(now + dueIn) }
            val message = asMessage[slot]
            one.heard = true
            if (slot in unsure) one.mayWait = true
            // The wrist would have vibrated for that message. The app takes one that went nowhere for told until it notices.
            if (slot in kept) one.waits = now
            owed[slot]?.let { came ->
                if (link.gone) {
                    one.lostAt = came
                    one.lost = came
                } else {
                    one.waits = came
                }
            }
            forgetsMessage(slot)
            if (anew) {
                one.due = maxOf(one.due, now + dueIn)
                one.waits = null
                one.mayWait = true
                one.sure = false
            }
            if (!sounded) return
            one.soundedAt = now
            when (if (said.isSameMessageAs(message)) null else one.isNews(said)) {
                true -> {
                    if (one.dismissed != false) one.due = now
                    one.dismissed = false
                    one.waits = now
                }
                null -> {
                    if (one.dismissed == true) one.dismissed = null
                    one.mayWait = true
                }
                false -> Unit
            }
        }

        private fun looksAtLive() {
            forgets()
            known.keys.retainAll(shade.keys)
            vague.retainAll(shade.keys)
            shade.keys.forEach { learns(it, sounded = it in unread, dueIn = 0) }
            unread.clear()
            saw = true
            app!!.live.onShade(shade.values.toList())
        }

        /** Whether this would change anything now. */
        fun can(step: Step) = when (step.act) {
            Act.SAYS, Act.SOON, Act.LATER -> true
            Act.GOES -> step.slot in shade
            Act.SWIPED -> wrist.values.any { it.slot == step.slot }
            Act.CARRIED -> link.isReady && !link.gone
            Act.NOTICED -> link.gone
            Act.RESTARTS -> !link.isReady && wrist.isNotEmpty()
            Act.BACK -> app != null && !link.isReady
            Act.CLOSED -> app != null
            Act.OPENED -> app == null
            Act.LETS_GO -> listening
            Act.LISTENS -> app != null && !listening
            Act.READS -> listening && !caughtUp
            Act.OFF -> app != null && option
            Act.ON -> app != null && !option
            Act.RULE -> ruleLets
            Act.NO_RULE -> !ruleLets
        }

        fun take(step: Step) {
            rang.clear()
            // No two things happen at the same moment on a phone, and what came later is told by that.
            val last = System.currentTimeMillis()
            while (System.currentTimeMillis() == last) Thread.onSpinWait()
            goOn(1)
            val slot = step.slot
            val app = app
            when (step.act) {
                Act.SAYS -> says(slot, step.said, step.loud)
                Act.GOES -> {
                    val sbn = shade.remove(slot)!!
                    says -= slot
                    unread -= slot
                    asCard -= slot
                    if (listening) {
                        known -= slot
                        vague -= slot
                        seen -= slot
                        forgetsMessage(slot)
                        app!!.live.onRemoved(sbn)
                        app.ordinary.onRemoved(sbn)
                    } else if (slot in asMessage) {
                        owed -= slot
                        kept -= slot
                        unsure += slot
                    }
                }
                Act.SWIPED -> {
                    val (id, place) = wrist.entries.first { it.value.slot == slot }
                    wrist -= id
                    if (!place.live) seen[slot] = place.text
                    if (!place.live && inReach) swiped += slot
                    // Out of reach the app doesn't hear of it, and gives the band again what it should have.
                    if (inReach) {
                        // News that the phone sounded for before the app closed is still to come.
                        if (place.live) known[slot]?.run { dismissed = if (waits != null) false else if (mayWait) null else true }
                        Incoming.DismissedOnBand(listOf(NotificationRef(id, FOOD))).let { app!!.live.onBand(it); app.ordinary.onBand(it) }
                    }
                }
                Act.CARRIED -> {
                    link.gone = true
                    believed.clear()
                    believed += wrist
                }
                Act.NOTICED -> notices()
                Act.RESTARTS -> {
                    wrist.values.filter { !it.live }.forEach { seen[it.slot] = it.text }
                    wrist.clear()
                }
                Act.BACK -> {
                    link.isReady = true
                    app!!.ordinary.onReady()
                    // What didn't go to the wrist now was held by the rule for good.
                    owed.keys.toList().forEach(::forgetsMessage)
                    app.live.onReady()
                }
                Act.CLOSED -> {
                    if (link.gone) notices()
                    app!!.scope.cancel()
                    this.app = null
                    link = link().apply { isReady = false }
                    stopsHearing()
                    unread.clear()
                    kept += owed.keys
                    owed.clear()
                    unsure += swiped
                    swiped.clear()
                    for (one in known.values) {
                        one.told = null
                        one.sure = true
                        one.heard = false
                        one.soundedAt = 0
                    }
                }
                Act.OPENED -> {
                    this.app = App()
                    blindAt = now
                }
                Act.LETS_GO -> {
                    stopsHearing()
                    app!!.live.onBlind()
                }
                Act.LISTENS -> {
                    listening = true
                    since = app!!.ordinary.sawUntil()
                }
                // As [FeatureHub.onShade] does it.
                Act.READS -> {
                    looksAtLive()
                    asMessage.keys.filter { it !in shade }.forEach(::forgetsMessage)
                    for ((slot, sbn) in shade.entries.sortedBy { it.value.postTime }) {
                        val said = says.getValue(slot)
                        if (slot in known || slot !in kept && sbn.postTime <= since) continue
                        // In reach the rule holds it for good, and out of reach not before the band is back.
                        if (!canBeMessage(slot, said) || link.isReady && !ruleLets && said.kind != Kind.PLAIN) {
                            if (slot in kept) forgetsMessage(slot)
                            continue
                        }
                        val before = asMessage.put(slot, said)
                        if (link.isReady) continue
                        if (slot in kept || !said.isSameMessageAs(before)) owes(slot) else unsure += slot
                    }
                    kept.clear()
                    seen.keys.retainAll(shade.keys)
                    caughtUp = true
                    if (!option) asCard.onEach { maySound.merge(it, 1, Int::plus) }.clear()
                    app!!.ordinary.catchUp(since) { shade.values.filter { it.key !in app.live.keys } }
                }
                Act.OFF, Act.ON -> {
                    state = state.copy(liveNotices = !option)
                    if (!option) known.clear()
                    if (listening) looksAtLive() else app!!.live.onShade(null)
                }
                Act.RULE, Act.NO_RULE -> {
                    ruleLets = !ruleLets
                    ruleAt = now
                }
                Act.SOON -> goOn(5_000)
                Act.LATER -> goOn(61_000)
            }
            goOn(0)
        }

        private fun forgetsMessage(slot: Int) {
            asMessage -= slot
            isNew(slot)
        }

        /** The message of this one is on its way to the wrist, or there is none any more. */
        private fun isNew(slot: Int) {
            owed -= slot
            kept -= slot
            swiped -= slot
            unsure -= slot
        }

        /** The band is out of reach, and the app knows. */
        private fun owes(slot: Int) {
            isNew(slot)
            owed[slot] = now
            onlyTheNewestWait()
        }

        /** After two minutes in which nobody told it anything the app takes its cards off. */
        private fun forgets() {
            if (!saw && now - blindAt >= BLIND_MS) vague += says.keys + known.keys
        }

        private fun stopsHearing() {
            forgets()
            if (saw) blindAt = now
            listening = false
            saw = false
            caughtUp = false
        }

        private fun says(slot: Int, said: Said, loud: Boolean) {
            val sbn = posted(notice(slot, said), id = slot, at = System.currentTimeMillis())
            shade[slot] = sbn
            says[slot] = said
            val ordinary = !option || !listening || !saw && now - blindAt >= BLIND_MS
            if (loud || said.kind == Kind.PLAIN || ordinary) maySound.merge(slot, 1, Int::plus)
            if (said.kind != Kind.PLAIN && !ordinary) asCard += slot
            if (!listening) return
            val before = asMessage[slot]
            // What has a card waits for the app to read the shade.
            val asOne = canBeMessage(slot, said) && (said.kind == Kind.PLAIN || ordinary && ruleLets) && (saw || slot !in known || now - blindAt >= BLIND_MS)
            if (asOne) {
                asMessage[slot] = said
                if (!link.isReady && (slot in kept || !said.isSameMessageAs(before))) owes(slot)
            }
            when {
                saw -> learns(slot, loud, dueIn = SETTLED_MS)
                asOne && !said.isSameMessageAs(before) -> unread -= slot
                loud -> if (now - blindAt < BLIND_MS) unread += slot else vague += slot
            }
            if (!app!!.live.onPosted(sbn, if (loud) aloud else quietly)) app!!.ordinary.onPosted(sbn)
        }

        fun problem(): String? {
            app?.wrong?.let { throw it }
            wrong?.let { return it }
            for ((slot, times) in buzzed) if (times > (maySound[slot] ?: 0)) return "the wrist vibrated $times times for number $slot, and the phone sounded ${maySound[slot] ?: 0}"
            problemOfSounds()?.let { return it }
            val cards = wrist.values.filter { it.live }
            if (cards.size > AT_ONCE) return "$cards at once"
            if (!inReach || !saw) {
                lateSince.clear()
                return null
            }
            for (card in cards) problemOf(card)?.let { return it }
            lateSince.keys.retainAll(cards.map { it.slot }.toSet())
            val missing = known.filter { (slot, one) -> slot !in vague && one.dismissed == false && one.due <= now && cards.none { it.slot == slot } }.keys
            // One that is new to the phone waits before it gets its card, and has its place meanwhile.
            val taken = cards.size + known.values.count { it.due > now }
            if (missing.isNotEmpty() && taken < AT_ONCE && ruleLets && now - ruleAt > LOOK_MS) return "number ${missing.first()} isn't on the wrist, which has ${wrist.values}"
            return if (caughtUp) problemOfMessages() else null
        }

        /** The wrist vibrates for news as soon as it has the card that says it, and for nothing else. The app doesn't know what goes nowhere. */
        private fun problemOfSounds(): String? {
            for (slot in known.keys + rang) {
                if (slot in vague) continue
                val one = known[slot]
                val times = rang.count { it == slot }
                if (times > 1) return "the wrist vibrates $times times for number $slot"
                if (times == 1 && one?.waits == null && one?.mayWait != true) return "the wrist vibrates for number $slot, and has no news of it"
                if (one == null || !one.heard || app == null || !link.isReady) continue
                val waits = one.waits
                val isThere = onWrist.any { it.live && it.slot == slot }
                if (waits != null) {
                    val ago = now - waits
                    if (times == 0 && isThere && ago < LATE_MS) return "the phone sounded for number $slot, and the wrist stays still"
                    if (times == 1 && !one.mayWait && ago > LATE_MS + 20_000) return "the wrist vibrates for number $slot, and the phone sounded for it ${ago / 1_000} s ago"
                }
                // Without a card a rule had the last word on that sound, or others had the room.
                if (!isThere && waits != null) one.told = says[slot]
                if (!isThere && waits == null && one.mayWait) {
                    one.sure = false
                    if (one.lostAt != null) one.mayBeLost = true
                }
                if (waits != null || one.mayWait) one.soundedAt = 0
                one.waits = null
                one.mayWait = false
            }
            return null
        }

        private fun problemOf(card: Place): String? {
            val said = says[card.slot]
            val one = known[card.slot]
            return when {
                said == null -> "$card is there, and not on the phone"
                card.slot in vague -> null
                one == null -> "$card is there, and says $said on the phone"
                one.dismissed == true -> "$card came back"
                !ruleLets && now - ruleAt > LOOK_MS -> "$card is there, and the rule holds it"
                card.text == said.text && (card.percent == null) == (said.percent == null) && abs((card.percent ?: 0) - (said.percent ?: 0)) < 5 -> null.also { lateSince -= card.slot }
                now - lateSince.getOrPut(card.slot) { now } > LOOK_MS -> "$card is there for more than a minute, and says $said on the phone"
                else -> null
            }
        }

        private fun problemOfMessages(): String? {
            val messages = wrist.values.filter { !it.live }
            for (message in messages) {
                val said = says[message.slot] ?: return "$message is there, and not on the phone"
                if (said.kind == Kind.PLAIN && said.text != message.text) return "$message is there, and says $said on the phone"
                if (message.slot in known && message.slot !in vague) return "number ${message.slot} is there as a message, and changes in place"
            }
            wrist.values.groupBy { it.slot }.values.firstOrNull { it.size > 1 }?.let { return "it is there twice: $it" }
            // Of what comes out of reach only the newest go, and without the cards one with a bar is one of them.
            if (says.values.count { it.kind != Kind.WORDS } > AT_ONCE) return null
            val missing = says.entries.firstOrNull { (slot, said) -> said.kind == Kind.PLAIN && seen[slot] != said.text && messages.none { it.slot == slot } }
            return missing?.let { "number ${it.key} isn't on the wrist, and says ${it.value}" }
        }
    }

    /** What went wrong, and all that had happened. */
    private class Wrong(val steps: List<Step>, val what: String)

    /** What goes wrong in a life. [next] is the step after so many of them, or null when it's over. One that can't be then is left out. */
    private fun play(next: World.(Int) -> Step?): Wrong? {
        KeptNotifications.NONE.write(context)
        KeptLiveNotices.write(context, emptyList())
        val world = World()
        val steps = mutableListOf<Step>()
        var at = 0
        while (true) {
            val step = world.next(at++) ?: return null
            if (!world.can(step)) continue
            steps += step
            world.take(step)
            world.problem()?.let { return Wrong(steps, it) }
        }
    }

    private fun play(steps: List<Step>) = play { (steps + END).getOrNull(it) }

    /** The fewest of the [steps] that still go wrong. */
    private fun shortest(steps: List<Step>): List<Step> {
        var left = steps
        do {
            val before = left.size
            for (i in left.indices.reversed()) {
                val fewer = left.filterIndexed { k, _ -> k != i }
                if (play(fewer) != null) left = fewer
            }
        } while (left.size < before)
        return left
    }

    /** The same story with the simplest words, so that two of a kind are told once. */
    private fun plain(steps: List<Step>): List<Step> {
        val texts = steps.filter { it.act == Act.SAYS }.map { it.said.text }.distinct()
        // Only an even number stays in the shade with its bar.
        val slots = steps.filter { it.act in OF_ONE }.map { it.slot }.distinct()
        val names = slots.groupBy { it % 2 }.flatMap { (odd, each) -> each.mapIndexed { i, slot -> slot to 2 * i + odd } }.toMap()
        return steps.map { step ->
            when (step.act) {
                Act.SAYS -> step.copy(slot = names.getValue(step.slot), said = step.said.copy(text = 'a' + texts.indexOf(step.said.text)))
                in OF_ONE -> Step(step.act, names.getValue(step.slot))
                else -> Step(step.act)
            }
        }
    }

    private fun drawn(random: Random, slots: Int): Step {
        var at = random.nextInt(Act.entries.sumOf { it.weight })
        val act = Act.entries.first { a -> (at < a.weight).also { at -= a.weight } }
        val kind = listOf(Kind.BAR, Kind.BAR, Kind.BAR, Kind.WORDS, Kind.WORDS, Kind.PLAIN).random(random)
        return Step(act, random.nextInt(slots), Said(kind, "abc".random(random), if (kind == Kind.BAR) listOf(20, 23, 60, 100).random(random) else null), random.nextInt(3) == 0)
    }

    /** Every step of it is one that changes something at that moment. */
    private fun life(seed: Int, slots: Int): Wrong? {
        val random = Random(seed)
        return play { at -> if (at < STEPS) generateSequence { drawn(random, slots) }.first(::can) else END.getOrNull(at - STEPS) }
    }

    private fun live(seeds: IntRange, slots: Int) {
        val stories = LinkedHashMap<String, Int>()
        for (seed in seeds) {
            val steps = life(seed, slots)?.steps ?: continue
            val few = shortest(steps)
            val wrong = play(plain(few)) ?: play(few) ?: error("seed $seed doesn't go wrong every time")
            stories.merge(wrong.steps.joinToString("\n  ", "\n  ") + "\n  => ${wrong.what}", 1, Int::plus)
        }
        if (stories.isNotEmpty()) fail(stories.entries.sortedByDescending { it.value }.take(12).joinToString("\n") { "${it.value} times:${it.key}" })
    }

    @Test
    fun `what changes in place on the phone does so on the wrist`() = live(1..100, slots = 3)

    @Test
    fun `so it does when there are more than the wrist has room for`() = live(1..100, slots = 9)

    private companion object {
        const val STEPS = 60
        const val AT_ONCE = 5
        const val SETTLED_MS = 20_000L
        const val LOOK_MS = 60_000L
        const val BLIND_MS = 120_000L
        const val LATE_MS = 590_000L
        val OF_ONE = setOf(Act.SAYS, Act.GOES, Act.SWIPED)
        val END = listOf(Act.NO_RULE, Act.OPENED, Act.ON, Act.LISTENS, Act.READS, Act.NOTICED, Act.BACK, Act.LATER, Act.LATER).map { Step(it) }
    }
}
