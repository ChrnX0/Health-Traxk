package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.protocol.activity.StudyFile
import club.touchtech.openmemeband.protocol.activity.StudySync
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.session.BandEvent
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Weeks of nights that two bands record, in an order of events drawn from a seed: syncs cut half way, files that come broken, late or never, a
 * phone without room, an app that dies, nights deleted in the app, switches turned off. The band only hears that it can delete what the phone
 * has as whole, and at rest every night is on the phone, but for the ones deleted there.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class RecordingsInNoOrderTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val folder get() = File(context.filesDir, "recordings")

    /** How often each thing happened, over all the lives: a life in which nothing goes wrong proves nothing. */
    private val happened = sortedMapOf<String, Int>()

    /** What the band has of a night from [from] on. [blocks]: how many ten minutes of it are whole. */
    private class Version(val from: Long, val file: StudyFile, val blocks: Int, val closed: Boolean)

    private inner class Night(val band: Band, val start: Long, private val random: Random) {
        val id = recordingId(start)
        val key = id.key(band.number)
        private var blocks = random.nextInt(1, 4)
        private var awake = start + random.nextLong(3, 9) * HOUR
        private val toCome = ArrayDeque<Version>()

        /** Everything that the band made of it, and what it has now. */
        val made = mutableListOf<Version>()
        var has: Version? = null

        /** Deleted in the app by the person. */
        var deleted = false

        /** When they wake up for the first time. Null once they have. */
        val wakes: Long? get() = toCome.firstOrNull()?.from?.takeIf { made.isEmpty() }

        init {
            toCome += version(awake, closed = false)
            if (random.nextInt(3) == 0) {
                // Back to sleep before the band closed it.
                awake += random.nextLong(20 * 60, 59 * 60) + random.nextLong(1, 3) * HOUR
                blocks += random.nextInt(3)
                toCome += version(awake, closed = false)
            }
            toCome += version(awake + HOUR + random.nextLong(240), closed = true)
        }

        /** One in three times the band fails to put together the last one, and leaves what it had written. */
        private fun version(from: Long, closed: Boolean): Version {
            val cut = if (closed && random.nextInt(3) == 0) random.nextInt(5, FIRST_BLOCK + blocks * BLOCK) else null
            val file = recording(start, finished = closed, awake = awake, blocks = blocks, band = band.number, cut = cut)
            return Version(from, file, if (cut == null) blocks else maxOf(0, cut - FIRST_BLOCK) / BLOCK, closed)
        }

        fun at(now: Long) {
            while (toCome.firstOrNull()?.let { it.from <= now } == true) has = toCome.removeFirst().also(made::add)
        }

        /** The study was turned off: a night still going is over, and one waiting to be closed waits for the band to restart. */
        fun turnedOff(now: Long) {
            toCome.clear()
            if (made.isNotEmpty()) return
            awake = now
            toCome += version(now, closed = true)
        }

        fun restarted(now: Long) {
            if (made.lastOrNull()?.closed == true) return
            if (made.isEmpty()) awake = now
            toCome.clear()
            toCome += version(now, closed = true)
        }
    }

    private class Band(val address: String, val number: Int) {
        val nights = mutableListOf<Night>()
        var on = false
    }

    private inner class Life(private val test: TestScope, private val seed: Int) {
        private val random = Random(seed)
        private val link = FakeBandLink()
        private val bands = listOf(Band("AA:BB:CC:DD:EE:01", 1), Band("AA:BB:CC:DD:EE:02", 2))
        private val nights get() = bands.flatMap { it.nights }
        private var worn = bands.first()
        private val now get() = BEGAN + test.currentTime / 1000

        /** Nothing goes wrong any more, and nobody sleeps. */
        private var calm = false
        private var app = Job()
        private var radio = Job()
        private lateinit var syncer: RecordingSyncer

        /** The most that was ever on the phone of each night. */
        private val most = mutableMapOf<String, Int>()
        private val done = mutableListOf<String>()
        private val wrong = mutableListOf<String>()

        /** The nights that came before the band had closed them. */
        private val opened = mutableSetOf<Night>()

        private fun note(what: String, times: Int = 1) {
            happened.merge(what.substringBefore(':'), times, Int::plus)
            done += "${(now - BEGAN) / HOUR} h $what"
        }

        private fun story() = "life $seed, after\n${done.joinToString("\n")}\n"

        // The app and its link.

        private fun open() {
            app = Job()
            syncer = RecordingSyncer(
                context, link, CoroutineScope(test.backgroundScope.coroutineContext + app),
                bandNumber = { address -> bands.first { it.address == address }.number },
                isSleepDeleted = { head -> nights.any { it.deleted && it.start + 600 == head.asleep } },
            ) { now }
            syncer.start()
            test.runCurrent()
        }

        private fun connect(band: Band) {
            if (link.isReady && worn == band) return
            lose()
            worn = band
            link.address = band.address
            link.isReady = true
            syncer.onSwitch(band.on)
        }

        private fun lose() {
            radio.cancel()
            radio = Job()
            link.lose()
        }

        private fun hear(bytes: ByteArray) {
            val band = worn
            CoroutineScope(test.backgroundScope.coroutineContext + radio).launch {
                delay(random.nextLong(5, 1_500))
                band.nights.forEach { it.at(now) }
                val listed = band.nights.filter { it.has != null }
                when (FakeBandLink.commandOf(bytes)) {
                    "8/71" -> tell(true, listed.filter { it.start > now - DAY })
                    "8/72" -> tell(false, listed.filter { it.start <= now - DAY })
                    "8/73" -> listed.firstOrNull { bytes.contentEquals(StudySync.request(it.id)) }?.let { send(it, listed) }
                    "8/75" -> listed.filter { bytes.contentEquals(StudySync.ack(it.id)) }.forEach(::confirmed)
                }
            }
        }

        private fun tell(today: Boolean, listed: List<Night>) =
            listed.map { it.id }.chunked(StudySync.IDS_A_MESSAGE).ifEmpty { listOf(emptyList()) }.forEach { syncer.onBand(Incoming.StudyFileIds(today, it)) }

        private suspend fun send(night: Night, listed: List<Night>) {
            val file = night.has!!.file
            repeat(4) {
                delay(if (!calm && random.nextInt(40) == 0) random.nextLong(15_000, 45_000) else random.nextLong(100, 9_000))
                link.studies.emit(BandEvent.StudyChunk(it + 1, 5))
            }
            when (if (calm) 0 else random.nextInt(30)) {
                1 -> note("a file broken on the way").also { link.studies.emit(BandEvent.StudyFileError("bad CRC")) }
                2 -> note("a file that never came")
                3 -> listed.random(random).let { other ->
                    note("a file nobody asked for")
                    link.studies.emit(BandEvent.StudyFileReceived(other.has?.file?.let { StudyFile(it.id, it.raw) } ?: return))
                }
                else -> link.studies.emit(BandEvent.StudyFileReceived(StudyFile(file.id, file.raw)))
            }
        }

        /** The band deletes its own, unless it isn't closed. */
        private fun confirmed(night: Night) {
            val its = night.has!!
            val here = onPhone(night)
            if (!night.deleted && (here == null || here.blocks < its.blocks)) wrong += "${night.key}: the band had ${its.blocks} blocks and the phone ${here?.blocks}"
            if (its.closed) night.has = null
        }

        private fun onPhone(night: Night): Version? =
            RecordingStore.file(context, night.key)?.let { here -> night.made.last { it.file.raw.contentEquals(here.raw) } }

        // The person.

        private fun delete(keys: List<String>) {
            assertEquals(keys.size, RecordingStore.delete(context, keys))
            nights.filter { it.key in keys }.forEach { it.deleted = true }
        }

        private fun turn(on: Boolean) {
            if (!link.isReady) return
            worn.on = on
            syncer.onSwitch(on)
            if (!on) worn.nights.forEach { it.at(now) }.also { worn.nights.forEach { it.turnedOff(now) } }
        }

        /** Without room no recording can be written: a folder with something in it stands where each would go. */
        private fun full(yes: Boolean) = nights.forEach { night ->
            val place = File(folder, "${night.key}.part")
            if (yes) File(place, "something").mkdirs() else place.deleteRecursively()
        }

        private fun pass(hours: Long) {
            repeat(hours.toInt()) {
                test.advanceTimeBy(HOUR * 1000)
                // At eleven at night by the clock the lives begin with.
                if ((now - BEGAN) / HOUR % 24 == 14L && !calm) for (band in bands) {
                    if (band.on && random.nextInt(8) > 0) band.nights += Night(band, now - random.nextLong(3_600) + band.number, random)
                }
            }
            nights.forEach { it.at(now) }
        }

        fun act() {
            when (random.nextInt(24)) {
                0 -> RecordingStore.list(context).randomOrNull(random)?.let { note("a night deleted").also { _ -> delete(listOf(it.key)) } }
                1 -> {
                    val from = now - random.nextLong(1, 20) * DAY
                    val to = from + random.nextLong(1, 5) * DAY
                    // Their sleep is on the phone, which brings it before the recordings.
                    val gone = nights.filter { it.start + 600 in from..to && it.made.isNotEmpty() && !it.deleted }
                    val (here, stillThere) = gone.partition { onPhone(it) != null }
                    note("a period deleted", here.size)
                    note("a sleep deleted before its recording came", stillThere.size)
                    assertEquals(here.size, RecordingStore.deleteRange(context, from, to))
                    gone.forEach { it.deleted = true }
                }
                2, 3 -> turn(!worn.on).also { note("the switch turned: ${worn.on}") }
                4, 5 -> connect(bands.first { it != worn }).also { note("the other band") }
                6 -> worn.nights.forEach { it.at(now) }.also { worn.nights.forEach { it.restarted(now) } }.also { note("the band restarted") }
                7 -> lose().also { note("out of reach for days") }.also { pass(random.nextLong(3, 20) * 24) }
                8 -> end("the app died")
                9 -> full(true).also { note("no room") }
                10 -> full(false)
                in 11..18 -> {
                    // Whoever wakes up looks at the night at once, and the band closes it only later.
                    repeat(30) { if (worn.on && worn.nights.none { it.wakes != null }) pass(1) }
                    worn.nights.firstNotNullOfOrNull { it.wakes }?.let { test.advanceTimeBy((it - now + random.nextLong(50 * 60)) * 1000) }
                    sync()
                }
                else -> sync()
            }
            pass(random.nextLong(1, 20))
            check()
        }

        private fun end(why: String) {
            note(why)
            app.cancel()
            lose()
            open()
        }

        private fun sync() {
            connect(worn)
            val pass = CoroutineScope(test.backgroundScope.coroutineContext + app).launch { syncer.run(worn.address) { done, total -> assertTrue("$done of $total", done <= total) } }
            test.runCurrent()
            while (pass.isActive) {
                val coming = syncer.state.value.receiving
                if (!calm) when (random.nextInt(400)) {
                    0, 1 -> note(if (coming != null) "the link lost half way" else "the link lost").also { pass.cancel() }.also { lose() }
                    2 -> end(if (coming != null) "the app died half way" else "the app died")
                    3 -> note("carried away without anyone noticing").also { radio.cancel() }.also { link.gone = true }
                    4 -> note("no room half way").also { full(true) }
                    in 5..24 -> coming?.key(worn.number)?.takeIf { RecordingStore.kept(context, it) != null }?.let { note("deleted while it comes again").also { _ -> delete(listOf(it)) } }
                }
                test.advanceTimeBy(1_000)
                test.runCurrent()
            }
            assertEquals(null, syncer.state.value.receiving)
            if (link.gone) lose()
            // The last of what was sent gets there, if nobody leaves at once.
            if (calm || random.nextBoolean()) test.advanceTimeBy(5_000)
        }

        private fun check() {
            assertEquals("${story()}told to delete too early", emptyList<String>(), wrong)
            for (night in nights) {
                val here = onPhone(night)
                assertTrue("${story()}${night.key} is back", here == null || !night.deleted)
                assertTrue("${story()}${night.key} had ${most[night.key]} blocks on the phone, and now ${here?.blocks}", night.deleted || (here?.blocks ?: -1) >= (most[night.key] ?: -1))
                if (here != null) most[night.key] = here.blocks
                if (here?.closed == false) opened += night
            }
        }

        /** Everything works again, and the phone brings what is left. The switches stay as they are. */
        fun rest() {
            calm = true
            full(false)
            pass(48)
            // Each time twice as long, as the phone waits for a night that the band was long without closing.
            repeat(8) { times ->
                bands.forEach { connect(it).also { sync() } }
                pass(30L shl times)
                check()
            }
            for (night in nights) {
                val here = onPhone(night)
                note("nights")
                if (night in opened) note("nights that came open")
                if (here != null && here.blocks > night.made.last().blocks) note("nights that came whole and were closed with less")
                if (night.deleted) assertEquals("${story()}${night.key} was deleted", null, here)
                else assertTrue("${story()}${night.key} on band ${night.band.number}: ${here?.blocks} of ${night.made.last().blocks} blocks on the phone", here != null && here.blocks >= night.made.last().blocks)
                assertTrue("${story()}${night.key} is still on the band", night.has?.closed != true)
            }
            app.cancel()
            radio.cancel()
        }

        fun begin() {
            link.isReady = false
            link.onSend = ::hear
            open()
            connect(worn)
            turn(true)
        }
    }

    @Test
    fun `no night is lost, whatever happens`() {
        repeat(SEEDS) { seed ->
            folder.deleteRecursively()
            context.getSharedPreferences("night_recordings", Context.MODE_PRIVATE).edit().clear().commit()
            runTest {
                val life = Life(this, seed)
                life.begin()
                repeat(60) { life.act() }
                life.rest()
            }
        }
        println("RECORDINGS $happened")
        val needed = listOf(
            "nights that came open", "nights that came whole and were closed with less", "deleted while it comes again",
            "the link lost half way", "the app died half way", "no room half way", "a file broken on the way", "a file that never came",
            "a sleep deleted before its recording came",
        )
        assertEquals("never happened", emptyList<String>(), needed - happened.filterValues { it > 0 }.keys)
    }

    private companion object {
        const val SEEDS = 20
        const val HOUR = 3_600L
        const val DAY = 24 * HOUR

        /** 9:00 of 1 December 2026, 3 hours west of UTC. */
        const val BEGAN = 1_796_126_400L

        /** Bytes of what [recording] writes: before its first block, and of each one with its header. */
        const val FIRST_BLOCK = 80
        const val BLOCK = 12_017
    }
}
