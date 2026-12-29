package club.touchtech.openmemeband.data

import java.util.concurrent.CopyOnWriteArrayList

/**
 * What a made-up Band 10 asks of the phone while its wearer may be falling asleep, and what it makes of the answers. Both were read
 * in the program of firmware 3.2.7 (docs/protocol/spec-phone-use.md). A real one was seen saying 23/17 and 23/18 in turns.
 */
class BandBedtime(private val band: SimulatedBand) {
    /** How long a minute lasts for this band. */
    @Volatile var minuteMs = 300L

    /** Its wearer lies there, their wrist as still as in sleep. */
    @Volatile private var still = false

    /** While it wants to hear of the phone, and while it has its movement followed: a new one each time, null in between. */
    @Volatile private var watch: Any? = null
    @Volatile private var trace: Any? = null

    /** Whether the night that it sends by itself gets through. */
    @Volatile var handsOver = true

    /** While its wearer has been up for less than an hour: the night isn't closed yet, and goes on if they fall asleep again. */
    @Volatile private var closing: Any? = null

    /** What it goes by. It takes the phone's screen for off until it is told of it. */
    @Volatile private var screen = OFF
    @Volatile private var unlockedAt: Long? = null

    /** All that it was told, oldest first: the screen, and how often the phone moved. */
    val screens = CopyOnWriteArrayList<Int>()
    val traces = CopyOnWriteArrayList<Int>()

    /** How often a phone in use showed it that its wearer was awake after all. */
    @Volatile var foundAwake = 0
        private set

    /** It takes its wearer for asleep. */
    @Volatile var asleep = false
        private set

    /** Someone lies down, and two minutes go by. */
    fun lieDown() = band.onItsThread {
        still = true
        watch()
    }

    /** Someone lies there asleep already. */
    fun sleep() = band.onItsThread {
        still = true
        if (watch == null) watch()
        fallAsleep()
    }

    private fun fallAsleep() {
        asleep = true
        closing = null
    }

    fun getUp() = band.onItsThread {
        still = false
        wake()
    }

    /** With the phone away it goes by the wrist alone, and asks again once it is back. */
    internal fun phoneGone() = forget()

    internal fun phoneBack() {
        if (watch != null) ask(WATCH)
    }

    /** 23/19. The three fields have to be there, or it reads nothing. */
    internal fun screenIs(told: Message?) {
        val now = told?.takeIf { (1..3).all { field -> it.int(field) != null } }?.int(2) ?: return
        screens += now
        if (watch == null) return
        if (now == UNLOCKED && screen != UNLOCKED) unlockedAt = DelayClock.now()
        screen = now
        if (now == UNLOCKED) trace()
    }

    /** 23/22. Of the five fields, all of which have to be there, it goes by the second alone. */
    internal fun moved(told: Message?) {
        val times = told?.takeIf { (1..5).all { field -> it.int(field) != null } }?.int(2)?.toShort()?.toInt() ?: return
        traces += times
        if (times > 0 && watch != null && (screen == UNLOCKED || justPutDown())) {
            foundAwake++
            wake()
            band.after(2 * minuteMs) { if (still && watch == null) watch() }
        }
    }

    /** A phone used for less than a minute is off again by the time it is said to have moved. */
    private fun justPutDown() = screen == OFF && unlockedAt?.let { DelayClock.now() - it <= minuteMs * 65 / 60 * 1_000_000 } == true

    private fun watch() {
        val mine = Any()
        watch = mine
        ask(WATCH)
        band.after(10 * minuteMs) { if (watch === mine) fallAsleep() }
    }

    private fun wake() {
        val slept = asleep
        asleep = false
        if (trace != null) ask(FINISH_TRACE)
        if (watch != null) ask(STOP_WATCHING)
        watch = null
        forget()
        if (slept) handOver()
    }

    /**
     * Seen on a Band 10 with the official app (docs/protocol/spec-activity-sync.md §7.2): it sends the night that it has so far right after
     * saying that its wearer is up, and once more as it closes it, when they have been up for an hour. Nobody asks for either.
     */
    private fun handOver() {
        val mine = Any()
        closing = mine
        band.after(HANDED_OVER_MS) { if (handsOver) band.handOverNight() }
        band.after(60 * minuteMs) {
            if (closing !== mine) return@after
            closing = null
            if (handsOver) band.handOverNight()
        }
    }

    private fun trace() {
        if (trace != null) return
        val mine = Any()
        trace = mine
        ask(TRACE)
        band.after(minuteMs) {
            if (trace !== mine) return@after
            trace = null
            ask(FINISH_TRACE)
            if (screen == UNLOCKED) trace()
        }
    }

    private fun forget() {
        screen = OFF
        unlockedAt = null
        trace = null
    }

    private fun ask(subtype: Int) = band.send(23, subtype) { body ->
        if (subtype == WATCH || subtype == STOP_WATCHING) body.message(25, Fields().message(16, Fields().int(1, 0).int(2, 0).int(3, 0)))
        else body.message(25, Fields().message(17, Fields().apply { (1..5).forEach { int(it, 0) } }))
    }

    companion object {
        const val OFF = 0
        const val LOCKED = 1
        const val UNLOCKED = 2
        private const val HANDED_OVER_MS = 20L
        private const val WATCH = 17
        private const val STOP_WATCHING = 18
        private const val TRACE = 20
        private const val FINISH_TRACE = 21
    }
}
