package club.touchtech.openmemeband.airsense

import android.content.Context
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.cpapDetail
import club.touchtech.openmemeband.health.cpapMinutes
import club.touchtech.openmemeband.health.cpapNights
import club.touchtech.openmemeband.health.cpapReadTo
import club.touchtech.openmemeband.health.cpapSettings
import club.touchtech.openmemeband.health.cpapSummaries
import club.touchtech.openmemeband.health.deleteCpapRange
import club.touchtech.openmemeband.health.forgetCpap
import club.touchtech.openmemeband.health.putCpapSettings
import club.touchtech.openmemeband.protocol.airsense.AirSensePages
import club.touchtech.openmemeband.protocol.airsense.AirSenseSettings
import club.touchtech.openmemeband.protocol.airsense.AirSenseSignal
import club.touchtech.openmemeband.protocol.airsense.AirSenseSummary
import club.touchtech.openmemeband.protocol.airsense.PretendPages
import club.touchtech.openmemeband.protocol.airsense.TherapyMode
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Base64
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager
import org.robolectric.shadows.ShadowSystemClock

/** Pairing with a pretend AirSense 11 and reading its nights: what is asked of it, what is kept, and what never leaves the vault. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class AirSenseReaderTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.of("America/Sao_Paulo")
    private lateinit var store: HealthStore
    private lateinit var machine: PretendAirSense
    private lateinit var air: PretendAirSenseAir
    private lateinit var reader: AirSenseReader

    /** 7:00 on Tuesday, 29 December 2026, in São Paulo, when a test begins. */
    private var began = Instant.parse("2026-12-29T10:00:00Z")
    private val last = LocalDate.of(2026, 12, 28)
    private var proofs = 0

    @Before
    fun open() {
        SoftwareKeyStore.install()
        SoftwareKeyStore.broken = false
        context.deleteDatabase("health.db")
        listOf("airsense", "airsense_vault").forEach { context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
        store = HealthStore(context)
    }

    @After
    fun close() {
        SoftwareKeyStore.broken = false
        store.close()
    }

    private fun TestScope.time(): Instant = began.plusMillis(currentTime)

    /** A machine in the bedroom, with nothing in its memory yet. */
    private fun TestScope.machine(serial: String = "23221535441", mac: String = "C0:DE:52:35:41:11") = PretendAirSense(backgroundScope, serial, mac).apply { clock = { time() } }

    /** The app opens, with whatever was kept from the last time. */
    private fun TestScope.start(vararg near: PretendAirSense) {
        if (near.isNotEmpty()) {
            machine = near.first()
            air = PretendAirSenseAir(*near)
        }
        reader = AirSenseReader(context, store, air, backgroundScope, UnconfinedTestDispatcher(testScheduler), { delay(it) }) { time() }
        reader.onProof = { proofs++ }
    }

    /** The person, who has the machine in front of them and [types] something for what it shows, after so many seconds. */
    private inner class Owner(private val whose: PretendAirSense = machine, private val seconds: Long = 8, private val types: (String?) -> String? = { it }) : AirSenseOwner {
        val offered = mutableListOf<List<String?>>()
        val told = mutableListOf<AirSenseTrouble>()

        override suspend fun which(near: StateFlow<List<AirSenseNear>>): AirSenseNear {
            offered += near.value.map { it.name }
            return near.value.first { it.address == whose.mac }
        }

        override suspend fun code(): String? {
            delay(seconds * 1000)
            return types(whose.shows)
        }

        override suspend fun ready(trouble: AirSenseTrouble) {
            told += trouble
            delay(2_000)
        }
    }

    private suspend fun ended() = reader.state.first { it.step == null }

    /** From the button of the page to the last night that the machine has. */
    private suspend fun pair() {
        assertNull(reader.pair(Owner()) {})
        ended()
    }

    /** What the person's tap on "Ler agora" brings. */
    private suspend fun read(): AirSenseTrouble? {
        machine.asked.clear()
        reader.readNow()
        return ended().trouble
    }

    private fun nights(): List<CpapNight> = store.cpapNights(LocalDate.MIN, LocalDate.MAX)

    /** What was asked of each log, without the pieces that follow. */
    private fun opened() = machine.asked.filter { it.startsWith("open ") }.map { it.removePrefix("open ") }

    // --- pairing ---

    @Test
    fun `with nothing paired nothing is listened to`() = runTest {
        start(machine())
        reader.readNow()
        reader.readIfDue(opened = true)
        runCurrent()
        assertEquals(emptyList<String?>(), air.listened)
        assertEquals(AirSenseReader.State(), reader.state.value)
    }

    @Test
    fun `a machine is paired by the code on its screen, and all that it keeps comes in the same visit`() = runTest {
        start(machine().apply { sleep(last.minusDays(40)); sleep(last.minusDays(1)); sleep(last, LocalTime.of(22, 30) to 200, LocalTime.of(2, 10) to 250); set(last.minusDays(50)) })
        val steps = mutableListOf<AirSenseStep>()
        assertNull(reader.pair(Owner(), steps::add))
        assertEquals(listOf(AirSenseStep.Looking, AirSenseStep.Connecting, AirSenseStep.Code), steps)
        assertTrue("the page has what to show while they come", reader.state.value.let { it.paired && it.step != null })
        ended()
        assertEquals("the reading goes on in the visit that paired", 1, machine.visits)
        assertTrue(air.links.none { it.second.up })
        assertEquals(listOf(last.minusDays(40), last.minusDays(1), last), nights().map { it.evening })
        val night = nights().last()
        assertEquals(450 to 2, night.usageMinutes to night.maskTimes)
        assertEquals(7, night.breathing?.size)
        assertEquals("the mask to the second", last.atTime(22, 30, 7).atZone(zone).toEpochSecond(), night.mask.first().start)
        assertEquals(450, store.cpapMinutes(last).size)
        assertEquals(10.2, store.cpapMinutes(last).first().pressure)
        assertEquals(10.2, store.cpapDetail(last)?.inspiratory?.median)
        assertEquals(listOf(TherapyMode.AUTOSET), store.cpapSettings().map { it.mode })
        assertEquals(1, proofs)
        assertEquals(
            AirSenseReader.State(paired = true, product = "AirSense 11 AutoSet", readAt = reader.state.value.readAt, brought = 3, clockAhead = 0, toldFrom = last.minusDays(40)),
            reader.state.value,
        )
    }

    @Test
    fun `with more than one near the person says which is theirs, and the other one hears nothing`() = runTest {
        val neighbour = machine("23221500007", "C0:DE:52:00:00:07").apply { sleep(last) }
        start(machine().apply { sleep(last.minusDays(1)) }, neighbour)
        val owner = Owner()
        assertNull(reader.pair(owner) {})
        ended()
        assertEquals(listOf(listOf("ResMed 535441", "ResMed 500007")), owner.offered)
        assertEquals(0, neighbour.visits)
        assertEquals(listOf(last.minusDays(1)), nights().map { it.evening })
        // Nothing to ask with only one, though it calls again and again.
        air.near.remove(neighbour)
        val again = Owner()
        assertNull(reader.pair(again) {})
        assertEquals(emptyList<List<String?>>(), again.offered)
    }

    @Test
    fun `one that says its name only later has it by the time that the person picks`() = runTest {
        val other = machine("23221500007", "C0:DE:52:00:00:07").apply { airName = null }
        start(other, machine())
        val owner = Owner(machine)
        backgroundScope.launch { delay(1_000); other.airName = "ResMed 500007" }
        assertNull(reader.pair(owner) {})
        assertEquals(listOf(listOf("ResMed 500007", "ResMed 535441")), owner.offered)
    }

    @Test
    fun `a wrong code is told, and the machine shows another once the person is ready for it`() = runTest {
        start(machine())
        val typed = ArrayDeque(listOf("1234", null))
        val owner = Owner { shown -> if (typed.isEmpty()) shown else typed.removeFirst() }
        assertNull(reader.pair(owner) {})
        assertEquals(listOf(AirSenseTrouble.WRONG_CODE), owner.told)
        assertEquals("the first, the one after it, and the one that they asked for", listOf("pair", "prove", "pair", "pair", "prove"), machine.asked.take(5))
        assertEquals(1, machine.visits)
        assertNotNull(machine.knows)
    }

    @Test
    fun `a machine that hangs up while the code is typed is called again for another`() = runTest {
        start(machine())
        var times = 0
        val owner = Owner { shown -> shown.also { if (times++ == 0) machine.hangUp() } }
        assertNull(reader.pair(owner) {})
        assertEquals(listOf(AirSenseTrouble.LOST), owner.told)
        assertEquals(2, machine.visits)
    }

    @Test
    fun `nobody near is told after a minute, and also when another app has the machine`() = runTest {
        start(machine())
        air.near.clear()
        assertEquals(AirSenseTrouble.NOT_FOUND, reader.pair(Owner()) {})
        assertEquals(60_000L, currentTime)
        air.held = true
        assertEquals(AirSenseTrouble.HELD, reader.pair(Owner()) {})
        air.trouble = AirSenseTrouble.BLUETOOTH_OFF
        assertEquals(AirSenseTrouble.BLUETOOTH_OFF, reader.pair(Owner()) {})
        assertEquals(AirSenseReader.State(), reader.state.value)
    }

    @Test
    fun `whoever pairs during a reading doesn't wait for it`() = runTest {
        start(machine().apply { sleep(last) })
        pair()
        // One that falls silent keeps whoever waits for its answer.
        machine.mishap = { if (it.startsWith("open ")) Mishap.SILENCE else null }
        reader.readNow()
        while (machine.visits < 2) delay(5)
        val begun = currentTime
        assertNull(reader.pair(Owner()) {})
        assertEquals(3, machine.visits)
        assertTrue("${currentTime - begun} ms, 8 s of them for the code", currentTime - begun < 13_000)
    }

    @Test
    fun `a phone that can't keep the key never takes the place of the one that the machine knows`() = runTest {
        start(machine())
        SoftwareKeyStore.broken = true
        assertEquals(AirSenseTrouble.NOT_KEPT, reader.pair(Owner()) {})
        assertEquals(0, machine.visits)
        assertFalse(reader.state.value.paired)
    }

    @Test
    fun `whoever leaves before typing the code pairs nothing, and after it the nights come all the same`() = runTest {
        start(machine().apply { sleep(last) })
        val before = async { reader.pair(Owner()) {} }
        advanceTimeBy(6_000)
        assertNotNull(machine.shows)
        before.cancelAndJoin()
        assertTrue(air.links.none { it.second.up })
        assertNull(machine.knows)
        assertFalse(reader.state.value.paired)

        val after = launch { reader.pair(Owner()) {} }
        while ("prove" !in machine.asked) delay(5)
        after.cancelAndJoin()
        assertNotNull(machine.knows)
        reader.state.first { it.paired }
        ended()
        assertEquals("the machine knows this phone and no other by now", listOf(last), nights().map { it.evening })
    }

    @Test
    fun `what opens the machine is only in the vault, and nothing measured is in the log`() = runTest {
        start(machine().apply { sleep(last) })
        pair()
        read()
        machine.knows = null
        read()
        air.near.clear()
        pairAgainInVain()
        val (client, key) = checkNotNull(vaulted())
        val files = context.dataDir.walk().filter(File::isFile).associate { it.name to it.readText(Charsets.ISO_8859_1) }
        assertTrue("it is kept: ${files.keys}", "airsense_vault.xml" in files)
        val told = mapOf("the log" to LogBook.tail.value.joinToString("\n"), "the diagnostic" to reader.report().joinToString("\n"))
        val secrets = listOf(client, key.toHexString(), key.toHexString().uppercase(), Base64.getEncoder().encodeToString(key), machine.mac, machine.serial, "535441", "4071")
        fun found(where: Map<String, String>, what: List<String>) = where.flatMap { (name, text) -> what.filter { it in text }.map { "$it in $name" } }
        assertEquals(emptyList<String>(), found(files + told, secrets))
        assertEquals(emptyList<String>(), found(told, listOf("10.2", "11.4", "26.4", "0.9")))
    }

    private suspend fun pairAgainInVain() = assertEquals(AirSenseTrouble.NOT_FOUND, reader.pair(Owner()) {})

    private fun vaulted(): Pair<String, ByteArray>? = AirSenseVault.open(context)?.let { it.key.client to it.key.key }

    // --- the readings ---

    /** The evening after [last], a day later. */
    private fun nextMorning(): LocalDate {
        began = began.plus(Duration.ofDays(1))
        return last.plusDays(1)
    }

    private fun noonOf(evening: LocalDate) = "${evening}T15:00:00.000Z"

    @Test
    fun `the next morning only what is new is asked for`() = runTest {
        start(machine().apply { sleep(last.minusDays(5)); sleep(last); set(last.minusDays(50)) })
        pair()
        val next = nextMorning()
        machine.sleep(next)
        assertNull(read())
        assertEquals("with its name, so that it is heard with the screen off", "ResMed 535441", air.listened.last())
        assertEquals(
            listOf(
                "${AirSenseSummary.LOG} ${noonOf(last.minusDays(2))}", "SettingProfilesCollection ${noonOf(last.minusDays(50))}",
                "${AirSensePages.EVENTS} ${noonOf(next)}", "${AirSensePages.MACHINE} ${noonOf(next)}", "${AirSensePages.MINUTES} ${noonOf(next)}",
            ),
            opened(),
        )
        assertEquals(listOf(last.minusDays(5), last, next), nights().map { it.evening })
        assertEquals(1, reader.state.value.brought)
        assertEquals("as far back as it ever told of", last.minusDays(5), reader.state.value.toldFrom)
        assertNull(read())
        assertEquals("with nothing new no log of a night", listOf(AirSenseSummary.LOG, "SettingProfilesCollection"), opened().map { it.substringBefore(' ') })
        assertEquals(0, reader.state.value.brought)
        assertTrue(air.links.none { it.second.up })
    }

    @Test
    fun `a night that went on after it was read is read again`() = runTest {
        start(machine().apply { sleep(last, LocalTime.of(23, 0) to 240) })
        pair()
        assertEquals(240 to 4, nights().single().let { it.usageMinutes to it.breathing?.size })
        machine.sleep(last, LocalTime.of(23, 0) to 240, LocalTime.of(5, 0) to 120)
        assertNull(read())
        assertEquals(360 to 6, nights().single().let { it.usageMinutes to it.breathing?.size })
        assertEquals(360, store.cpapMinutes(last).size)
    }

    @Test
    fun `whoever sleeps with it isn't disturbed`() = runTest {
        start(machine().apply { sleep(last.minusDays(1)) })
        pair()
        machine.treating = true
        assertEquals(AirSenseTrouble.TREATING, read())
        assertEquals(listOf("visit", "prove the visit", "state"), machine.asked)
        assertFalse("4 minutes", goes(Duration.ofMinutes(4), opened = true))
        assertTrue("5 minutes, and somebody looks", goes(Duration.ofMinutes(1), opened = true))
        assertEquals(AirSenseTrouble.TREATING, reader.state.value.trouble)
        assertFalse("14 minutes", goes(Duration.ofMinutes(14)))
        machine.treating = false
        machine.sleep(last, LocalTime.of(23, 0) to 400)
        assertTrue("the mask may only just have come off", goes(Duration.ofMinutes(1)))
        assertEquals(null to 2, reader.state.value.trouble to nights().size)
        assertTrue("it may have been still writing", reader.state.value.early)

        machine.sleep(last, LocalTime.of(23, 0) to 400, LocalTime.of(6, 0) to 45)
        assertFalse("4 minutes after that", goes(Duration.ofMinutes(4), opened = true))
        assertTrue("5 minutes after that", goes(Duration.ofMinutes(1), opened = true))
        assertEquals(445, nights().last().usageMinutes)
        assertFalse("by now it had it all", reader.state.value.early)
        assertFalse(goes(Duration.ofMinutes(5), opened = true))
    }

    /** They read in bed with the mask on, and take it off before the band knows that they are up. */
    @Test
    fun `a night that is read while the band takes them for asleep may lack its end`() = runTest {
        start(machine().apply { sleep(last) })
        pair()
        assertFalse(reader.state.value.early)
        reader.asleep = { true }
        nextMorning()
        assertTrue(goes(Duration.ZERO, opened = true))
        assertTrue(reader.state.value.early)
        assertTrue("last night isn't here", goes(Duration.ofMinutes(5), opened = true))
        reader.asleep = { false }
        assertFalse("nobody waits for it", goes(Duration.ofMinutes(59)))
        assertTrue("within the hour, and not in three", goes(Duration.ofMinutes(1)))
        assertFalse(reader.state.value.early)
        assertFalse(goes(Duration.ofMinutes(179)))
    }

    @Test
    fun `a year comes the last night first, and what came before the link fell stays`() = runTest {
        val evenings = (0L until 70).map(last::minusDays)
        start(machine().apply { evenings.forEach { sleep(it) } })
        val steps = mutableListOf<AirSenseStep?>()
        val watching = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { reader.state.collect { steps += it.step } }
        var minutes = 0
        machine.mishap = { if (it == "pieces of ${AirSensePages.MINUTES}" && ++minutes == 3) Mishap.GONE_HALFWAY else null }
        assertNull(reader.pair(Owner()) {})
        assertEquals(AirSenseTrouble.LOST, ended().trouble)
        assertEquals("what the machine added up of every day comes first of all", 70, nights().size)
        assertEquals(evenings.take(31).toSet(), store.cpapReadTo().keys)
        assertEquals(39, reader.state.value.left)
        assertEquals(listOf(AirSenseStep.Reading(0, 0), AirSenseStep.Reading(0, 70), AirSenseStep.Reading(1, 70), AirSenseStep.Reading(31, 70)), steps.filterIsInstance<AirSenseStep.Reading>().distinct())
        assertNull(nights().first().breathing)

        machine.mishap = { null }
        assertNull(read())
        assertEquals(evenings.toSet(), store.cpapReadTo().keys)
        assertTrue(nights().all { it.breathing?.size == 7 })
        assertEquals("${AirSenseSummary.LOG} ${noonOf(evenings.last())}", opened().first())
        assertEquals("the newest of the rest, and then all of them", listOf(evenings[31], evenings.last()).map { "${AirSensePages.EVENTS} ${noonOf(it)}" }, opened().filter { it.startsWith(AirSensePages.EVENTS) })
        assertEquals(0 to 39, reader.state.value.let { it.left to it.brought })
        watching.cancel()
    }

    @Test
    fun `whoever puts the mask on while it is read is left alone from the next month on`() = runTest {
        start(machine().apply { (0L until 40).forEach { sleep(last.minusDays(it)) } })
        machine.mishap = { null.also { _ -> if (it == "pieces of ${AirSensePages.MINUTES}") machine.treating = true } }
        assertNull(reader.pair(Owner()) {})
        assertEquals(AirSenseTrouble.TREATING, ended().trouble)
        assertEquals(setOf(last), store.cpapReadTo().keys)
        assertEquals(39, reader.state.value.left)
    }

    @Test
    fun `a machine that knows another phone by now isn't asked again until it is paired again`() = runTest {
        start(machine().apply { sleep(last) })
        pair()
        machine.knows = null
        assertEquals(AirSenseTrouble.FORGOTTEN, read())
        assertFalse(goes(Duration.ofDays(3), opened = true))
        assertEquals("the nights stay", 1, nights().size)
        pair()
        assertEquals(null to true, reader.state.value.let { it.trouble to it.paired })
    }

    @Test
    fun `a phone that lost the key says so, and doesn't look for the machine`() = runTest {
        start(machine())
        pair()
        context.getSharedPreferences("airsense_vault", Context.MODE_PRIVATE).edit().clear().commit()
        val before = air.listened.size
        assertEquals(AirSenseTrouble.NOT_KEPT, read())
        assertFalse(goes(Duration.ofDays(1), opened = true))
        assertEquals(before, air.listened.size)
    }

    @Test
    fun `a night that the person deleted neither comes back nor is asked for`() = runTest {
        start(machine().apply { sleep(last.minusDays(1)); sleep(last) })
        pair()
        store.deleteCpapRange(last.atTime(20, 0).atZone(zone).toEpochSecond(), last.plusDays(1).atTime(4, 0).atZone(zone).toEpochSecond())
        assertNull(read())
        assertEquals(listOf(last.minusDays(1)), store.cpapSummaries().map { it.evening })
        assertEquals(emptyList<String>(), opened().filter { it.startsWith(AirSensePages.EVENTS) })
    }

    @Test
    fun `a log that it doesn't give is asked for once, and again when something else runs on it`() = runTest {
        start(machine().apply { sleep(last) })
        machine.mishap = { if (it.startsWith("open ${AirSensePages.MINUTES}")) Mishap.REFUSAL else null }
        pair()
        assertEquals("the finer ones have two of them", 10.2 to 12.0, store.cpapMinutes(last).first().let { it.pressure to it.leak })
        assertNull(store.cpapMinutes(last).first().breaths)
        assertTrue(reader.report().single(), "it doesn't give ${AirSensePages.MINUTES}" in reader.report().single())
        fun wanted() = opened().map { it.substringBefore(' ') }.filter { it == AirSensePages.MINUTES || it == AirSenseSignal.LEAK.log }
        val next = nextMorning()
        machine.sleep(next)
        assertNull(read())
        assertEquals(listOf(AirSenseSignal.LEAK.log), wanted())
        machine.software = "SW04600.19.8.8.0"
        machine.mishap = { null }
        nextMorning()
        machine.sleep(next.plusDays(1))
        assertNull(read())
        assertEquals(listOf(AirSensePages.MINUTES), wanted())
        assertEquals(12.0 to 14.5, store.cpapMinutes(next.plusDays(1)).first().let { it.leak to it.breaths })
    }

    @Test
    fun `one that meets with silence is taken as not given only while the machine answers the rest`() = runTest {
        start(machine().apply { sleep(last) })
        machine.mishap = { if (it.startsWith("open ${AirSensePages.MACHINE}")) Mishap.SILENCE else null }
        pair()
        assertNull(reader.state.value.trouble)
        assertEquals("to the minute", last.atTime(23, 0).atZone(zone).toEpochSecond(), nights().single().mask.first().start)
        assertTrue("it doesn't give ${AirSensePages.MACHINE}" in reader.report().single())
        // One that it gave before is late, and nothing more. The night waits for the next visit.
        val next = nextMorning()
        machine.sleep(next)
        machine.mishap = { if (it.startsWith("open ${AirSensePages.MINUTES}")) Mishap.SILENCE else null }
        assertEquals(AirSenseTrouble.SILENT, read())
        assertEquals(1, reader.state.value.left)
        machine.mishap = { null }
        assertNull(read())
        assertEquals(450, store.cpapMinutes(next).size)
    }

    @Test
    fun `without the list of events a night has all the rest, and proves nothing`() = runTest {
        start(machine().apply { sleep(last) })
        machine.mishap = { if (it.startsWith("open ${AirSensePages.EVENTS}")) Mishap.REFUSAL else null }
        pair()
        assertEquals(null to 0.9, nights().single().let { it.breathing to it.ahi })
        assertEquals(450, store.cpapMinutes(last).size)
        assertEquals(0, proofs)
        assertTrue(reader.report().single().endsWith("; the last reading: no events"))
    }

    @Test
    fun `minutes that don't add up to the day come from the finer log, and the diagnostic says so`() = runTest {
        start(machine().apply { sleep(last, doubtful = true) })
        pair()
        assertEquals(listOf(AirSenseSignal.LEAK.log), opened().map { it.substringBefore(' ') }.filter { log -> AirSenseSignal.entries.any { it.log == log } })
        assertEquals(12.0 to 14.5, store.cpapMinutes(last).first().let { it.leak to it.breaths })
        assertTrue(reader.report().single(), reader.report().single().endsWith("; the last reading: doubtful leak"))
    }

    @Test
    fun `the hours of the last nights are put right by how far its clock is off, and older ones are left as they were`() = runTest {
        start(machine().apply { sleep(last.minusDays(20)); sleep(last); clock = { time().plusSeconds(600) } })
        pair()
        assertEquals(600, reader.state.value.clockAhead)
        val (old, new) = nights().map { it.mask.first().start }
        assertEquals(last.minusDays(20).atTime(23, 0, 7).atZone(zone).toEpochSecond(), old)
        assertEquals(last.atTime(22, 50, 7).atZone(zone).toEpochSecond(), new)
    }

    @Test
    fun `with a clock that is days off nobody knows of which day a night is, and none is kept`() = runTest {
        start(machine().apply { sleep(last); clock = { time().minus(Duration.ofDays(200)) } })
        assertNull(reader.pair(Owner()) {})
        assertEquals(AirSenseTrouble.CLOCK, ended().trouble)
        assertEquals(-200 * 86_400, reader.state.value.clockAhead)
        assertEquals(emptyList<CpapNight>(), nights())
        // One that was set to the hour of the place, as if it were that of Greenwich, is only hours off.
        machine.clock = { time().minus(Duration.ofHours(3)) }
        assertNull(read())
        assertEquals(1, nights().size)
        machine.clock = { time().plus(Duration.ofHours(14)) }
        assertNull("the hour of the place that is furthest ahead", read())
        machine.clock = { time().plus(Duration.ofHours(16)) }
        assertEquals("the hour of no place", AirSenseTrouble.CLOCK, read())
    }

    @Test
    fun `a machine that calls from another address is known by its name, and from then on by that address too`() = runTest {
        val before = machine()
        start(before)
        pair()
        val moved = machine(mac = "C0:DE:52:35:41:12").apply { knows = before.knows }
        start(moved)
        assertNull(read())
        assertEquals(moved.mac, AirSenseVault.open(context)?.address)
        moved.airName = null
        assertNull(read())
    }

    @Test
    fun `what it doesn't say of itself is no reason to leave without the nights`() = runTest {
        start(machine().apply { sleep(last) })
        machine.mishap = { if (it == "about" || it == "time") Mishap.SILENCE else null }
        pair()
        assertEquals(AirSenseReader.State(paired = true, readAt = reader.state.value.readAt, brought = 1, toldFrom = last), reader.state.value)
        assertEquals(1, nights().size)
    }

    @Test
    fun `the app remembers it from one day to the next, and nothing here says which machine it is`() = runTest {
        start(machine().apply { sleep(last) })
        pair()
        val before = reader.state.value
        start()
        assertEquals("how many came is of the day that they did", before.copy(brought = null), reader.state.value)
        assertEquals(listOf("AirSense: AirSense 11 AutoSet, version 17.8.6.0, read 0 min ago, no trouble, its clock is 0 s off"), reader.report())
        assertNull(read())
        assertEquals(0, reader.state.value.brought)
    }

    @Test
    fun `a machine that is taken off the phone leaves its nights, and pairing it again brings only what isn't here`() = runTest {
        start(machine().apply { sleep(last.minusDays(1)); sleep(last) })
        pair()
        assertEquals(last.minusDays(1), AirSenseReader.readFrom(context))
        reader.forget()
        assertEquals(AirSenseReader.State(), reader.state.value)
        assertEquals(listOf("AirSense: not paired"), reader.report())
        assertNull(vaulted())
        assertNull(AirSenseReader.readFrom(context))
        assertEquals(2, nights().size)
        machine.asked.clear()
        pair()
        assertEquals("${AirSenseSummary.LOG} 2000-01-01T00:00:00.000Z", opened().first())
        assertEquals(emptyList<String>(), opened().filter { it.startsWith(AirSensePages.EVENTS) })
    }

    @Test
    fun `with an older history put back the nights since then come again`() = runTest {
        start(machine().apply { sleep(last.minusDays(30)); sleep(last.minusDays(9)); sleep(last) })
        pair()
        store.forgetCpap()
        AirSenseReader.historyReplaced(context)
        start()
        assertNull(read())
        assertEquals(3, nights().size)
        assertTrue(nights().all { it.breathing != null })
    }

    @Test
    fun `what a damaged history lost comes again, also when it is found in the middle of a reading`() = runTest {
        start(machine().apply { sleep(last.minusDays(30)); sleep(last.minusDays(9)); sleep(last); set(last.minusDays(50)); set(last.minusDays(5)) })
        pair()
        // The older of the two settings is gone, and so are all the nights.
        store.forgetCpap()
        val since = last.minusDays(5).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        store.putCpapSettings(AirSenseSettings.changes(PretendPages.settings(since, 1, mapOf(PretendPages.AUTOSET))))
        machine.asked.clear()
        reader.readNow()
        while (opened().size < 2) delay(5)
        reader.lost()
        ended()
        assertEquals(3, nights().size)
        assertTrue(nights().all { it.breathing != null })
        assertEquals(listOf(TherapyMode.AUTOSET, TherapyMode.AUTOSET), store.cpapSettings().map { it.mode })
        assertEquals(listOf("2000-01-01T00:00:00.000Z"), opened().filter { it.startsWith("Setting") }.map { it.substringAfter(' ') }.distinct().drop(1))
        reader.forget()
        reader.lost()
        assertEquals("with nothing paired there is nothing to ask", AirSenseReader.State(), reader.state.value)
    }

    // --- when ---

    /** Whether it looks for the machine by itself so long [after] the last thing that happened here. */
    private suspend fun goes(after: Duration, opened: Boolean = false): Boolean {
        began = began.plus(after)
        val before = air.listened.size
        reader.readIfDue(opened)
        ended()
        return air.listened.size > before
    }

    @Test
    fun `last night is read while it can still change, and then the machine is left alone until the next one`() = runTest {
        start(machine().apply { sleep(last) })
        pair()
        assertFalse("7:29", goes(Duration.ofMinutes(29), opened = true))
        assertTrue("7:30", goes(Duration.ofMinutes(1), opened = true))
        assertFalse("10:29", goes(Duration.ofMinutes(179)))
        assertTrue("10:30", goes(Duration.ofMinutes(1)))
        assertTrue("13:30, after the noon that ends its day", goes(Duration.ofHours(3)))
        assertFalse("19:30", goes(Duration.ofHours(6), opened = true))
        assertFalse("1:30, while the next night goes on", goes(Duration.ofHours(6)))
        assertFalse("4:59", goes(Duration.ofMinutes(209), opened = true))
        assertTrue("5:00, when it can be over", goes(Duration.ofMinutes(1)))
    }

    /** The minutes after the band said that the person is up when the machine was looked for. */
    private suspend fun TestScope.whenUp(meanwhile: suspend () -> Unit): List<Long> {
        val up = currentTime
        val looked = mutableListOf<Long>()
        val watching = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { reader.state.collect { if (it.step == AirSenseStep.Looking) looked += (currentTime - up) / 60_000 } }
        val looking = launch { reader.lookForNight() }
        meanwhile()
        looking.join()
        ended()
        watching.cancel()
        return looked
    }

    @Test
    fun `whoever wakes up has the machine looked for until last night is here`() = runTest {
        start(machine().apply { sleep(last) })
        pair()
        machine.sleep(nextMorning())
        assertEquals("it was there, and may have lacked its end", listOf(0L, 6L), whenUp {})
        assertEquals(2, nights().size)

        val after = last.plusDays(2)
        began = began.plus(Duration.ofDays(1))
        machine.sleep(after)
        machine.treating = true
        assertEquals("the mask was still on, and then it was silent for a while", listOf(0L, 6L, 16L, 32L, 62L), whenUp {
            delay(20 * 60_000)
            machine.treating = false
            air.near.clear()
            delay(20 * 60_000)
            air.near += machine
        })
        assertEquals(after, nights().last().evening)

        began = began.plus(Duration.ofDays(1))
        air.near.clear()
        assertEquals("whoever falls asleep again is left alone", listOf(0L, 6L), whenUp {
            delay(10 * 60_000)
            reader.asleep = { true }
        })
    }

    /** The machine takes about a minute to add the night up, and nothing tells that it hasn't yet. */
    @Test
    fun `what it hasn't written down yet when the person wakes up comes a few minutes later`() = runTest {
        start(machine().apply { sleep(last) })
        pair()
        val night = nextMorning()
        assertEquals("there was nothing of it", listOf(0L, 6L), whenUp {
            delay(60_000)
            machine.sleep(night)
        })
        assertEquals(night to 450, nights().last().let { it.evening to it.usageMinutes })

        began = began.plus(Duration.ofDays(1))
        val after = night.plusDays(1)
        machine.sleep(after, LocalTime.of(23, 0) to 240)
        assertEquals("it had only the part before they got up at three", listOf(0L, 6L), whenUp {
            delay(60_000)
            machine.sleep(after, LocalTime.of(23, 0) to 240, LocalTime.of(3, 30) to 180)
        })
        assertEquals(after to 420, nights().last().let { it.evening to it.usageMinutes })
    }

    /** The band says that they are up, asleep, and up once more, all within minutes. */
    @Test
    fun `whoever dozes off again has the end of the night a few minutes after the second time up`() = runTest {
        start(machine().apply { sleep(last) })
        pair()
        val night = nextMorning()
        machine.sleep(night, LocalTime.of(23, 0) to 440)
        val first = launch { reader.lookForNight() }
        delay(60_000)
        assertEquals(440, nights().last().usageMinutes)
        first.cancelAndJoin()
        delay(3 * 60_000)
        machine.sleep(night, LocalTime.of(23, 0) to 440, LocalTime.of(6, 32) to 20)
        assertEquals("four minutes after the first time there is nothing new yet", listOf(6L), whenUp {})
        assertEquals(460, nights().last().usageMinutes)
    }

    /** For the band whoever lies still is asleep only after a quarter of an hour. By then the search after the first time up is over, and it ended well. */
    @Test
    fun `whoever slept a while longer has the end of the night as soon as they are up again`() = runTest {
        start(machine().apply { sleep(last) })
        pair()
        val night = nextMorning()
        machine.sleep(night, LocalTime.of(23, 0) to 440)
        assertEquals(listOf(0L, 6L), whenUp {})
        assertFalse(reader.state.value.early)
        delay(9 * 60_000)
        machine.sleep(night, LocalTime.of(23, 0) to 440, LocalTime.of(6, 40) to 30)
        assertEquals("25 minutes after the first time", listOf(0L, 6L), whenUp {})
        assertEquals(470, nights().last().usageMinutes)
    }

    /** The first thing that it tells is what it had written down by then. How long the rest takes changes nothing about that. */
    @Test
    fun `however long a reading takes, it came too soon if it began too soon`() = runTest {
        start(machine().apply { sleep(last) })
        pair()
        machine.sleep(nextMorning())
        air.near.clear()
        val up = currentTime
        val looking = launch { reader.lookForNight() }
        delay(4 * 60_000)
        air.near += machine
        machine.takes = 9_000
        assertNull(read())
        assertTrue("it has to go on for longer than the machine may take to write a night down", currentTime - up > 5 * 60_000)
        assertEquals(2, nights().size)
        assertTrue(reader.state.value.early)
        looking.cancelAndJoin()
    }

    @Test
    fun `a night that may lack its end is read again within the hour also by an app that Android closed meanwhile`() = runTest {
        start(machine().apply { sleep(last) })
        pair()
        val night = nextMorning()
        machine.sleep(night, LocalTime.of(23, 0) to 400)
        val looking = launch { reader.lookForNight() }
        delay(60_000)
        assertEquals(400, nights().last().usageMinutes)
        looking.cancelAndJoin()
        start()
        assertTrue(reader.state.value.early)
        machine.sleep(night, LocalTime.of(23, 0) to 400, LocalTime.of(6, 0) to 45)
        assertFalse(goes(Duration.ofMinutes(58)))
        assertTrue("within the hour, and not in three", goes(Duration.ofMinutes(1)))
        assertEquals(445, nights().last().usageMinutes)
        assertFalse(reader.state.value.early)
    }

    /** The day of the machine ends at noon, and what was read after that is taken as whole. */
    @Test
    fun `whoever gets up after noon has the whole night too`() = runTest {
        start(machine().apply { sleep(last) })
        pair()
        val night = nextMorning()
        began = began.plus(Duration.ofMinutes(330))
        machine.sleep(night, LocalTime.of(3, 0) to 300)
        assertEquals("12:30, with only the first part written down", listOf(0L, 6L), whenUp {
            delay(60_000)
            assertTrue(reader.state.value.early)
            machine.sleep(night, LocalTime.of(3, 0) to 300, LocalTime.of(8, 10) to 200)
        })
        assertEquals(500, nights().last().usageMinutes)
        assertFalse(reader.state.value.early)
        assertFalse("there is nothing new until the next one", goes(Duration.ofHours(4), opened = true))
    }

    /** Up for a moment in the middle of the night, with the last one read long since. */
    @Test
    fun `whoever gets up at three finds the machine left alone`() = runTest {
        began = Instant.parse("2026-12-29T17:00:00Z")
        start(machine().apply { sleep(last) })
        pair()
        began = began.plus(Duration.ofHours(13))
        assertEquals("3:00", emptyList<Long>(), whenUp {})
    }

    @Test
    fun `whoever opens the app and doesn't find last night has it looked for again soon`() = runTest {
        start(machine().apply { sleep(last) })
        pair()
        val night = nextMorning()
        assertTrue("7:00", goes(Duration.ZERO, opened = true))
        machine.sleep(night)
        assertFalse("7:04", goes(Duration.ofMinutes(4), opened = true))
        assertTrue("7:05", goes(Duration.ofMinutes(1), opened = true))
        assertEquals(night, nights().last().evening)
        assertFalse("7:34, with last night here", goes(Duration.ofMinutes(29), opened = true))
        assertTrue("7:35", goes(Duration.ofMinutes(1), opened = true))
    }

    @Test
    fun `a day on which nobody used the machine is not last night`() = runTest {
        start(machine().apply { sleep(last) })
        pair()
        machine.sleep(nextMorning(), *emptyArray())
        assertTrue("7:00", goes(Duration.ZERO, opened = true))
        assertTrue("7:05", goes(Duration.ofMinutes(5), opened = true))
        assertEquals(listOf(last), nights().map { it.evening })
    }

    @Test
    fun `also when the machine was never read to the end`() = runTest {
        start(machine().apply { sleep(last) })
        machine.mishap = { if (it.startsWith("open ")) Mishap.GONE else null }
        pair()
        assertNull(reader.state.value.readAt)
        machine.mishap = { null }
        nextMorning()
        machine.treating = true
        assertEquals("the first time without the mask may have come too soon after it", listOf(0L, 6L, 16L, 32L), whenUp {
            delay(10 * 60_000)
            machine.treating = false
        })
        assertEquals(1, nights().size)
    }

    @Test
    fun `a machine that isn't near is looked for less and less, and somebody who opens the app sooner`() = runTest {
        start(machine())
        pair()
        air.near.clear()
        assertEquals(AirSenseTrouble.NOT_FOUND, read())
        assertFalse(goes(Duration.ofMinutes(58)))
        assertTrue("after an hour", goes(Duration.ofMinutes(2)))
        assertFalse(goes(Duration.ofMinutes(118)))
        assertTrue("then after two", goes(Duration.ofMinutes(2)))
        assertFalse(goes(Duration.ofMinutes(358)))
        assertTrue("then after six", goes(Duration.ofMinutes(2)))
        assertFalse(goes(Duration.ofMinutes(28), opened = true))
        assertTrue(goes(Duration.ofMinutes(2), opened = true))
        air.near += machine
        assertNull(read())
        nextMorning()
        air.near.clear()
        read()
        assertFalse(goes(Duration.ofMinutes(3), opened = true))
        assertTrue("the first times", goes(Duration.ofMinutes(2), opened = true))
    }

    /** Whoever opens the app at work left the CPAP at home, and there is nothing to do about it. */
    @Test
    fun `with last night already here, only whoever asked is told that the machine wasn't found`() = runTest {
        start(machine().apply { sleep(last) })
        pair()
        air.near.clear()
        assertTrue("nobody looked for it", goes(Duration.ofMinutes(31), opened = true))
        assertNull(reader.state.value.trouble)
        assertFalse("it wasn't found, and is looked for again right away", goes(Duration.ofMinutes(3), opened = true))
        assertEquals(AirSenseTrouble.NOT_FOUND, read())
        assertTrue(goes(Duration.ofMinutes(31), opened = true))
        assertNull("what the person was told an hour ago is still told", reader.state.value.trouble)

        began = began.plus(Duration.ofMinutes(31))
        reader.readIfDue(opened = true)
        delay(5_000)
        assertEquals("they asked while the app was looking by itself", AirSenseTrouble.NOT_FOUND, read())

        nextMorning()
        assertTrue(goes(Duration.ZERO, opened = true))
        assertEquals("last night is missing", AirSenseTrouble.NOT_FOUND, reader.state.value.trouble)
    }

    @Test
    fun `nobody looks for it while the person sleeps, unless they open the app`() = runTest {
        start(machine())
        pair()
        reader.asleep = { true }
        assertFalse(goes(Duration.ofHours(4)))
        assertTrue(goes(Duration.ZERO, opened = true))
    }

    @Test
    fun `with trouble that may pass it is tried again within the hour`() = runTest {
        start(machine())
        pair()
        air.trouble = AirSenseTrouble.BLUETOOTH_OFF
        assertEquals(AirSenseTrouble.BLUETOOTH_OFF, read())
        assertFalse(goes(Duration.ofMinutes(4), opened = true))
        assertTrue(goes(Duration.ofMinutes(1), opened = true))
        assertFalse(goes(Duration.ofMinutes(59)))
        assertTrue(goes(Duration.ofMinutes(1)))
    }

    /** The day of the machine is over at noon: a nap after that is of the next one, and may be half read with last night long since whole. */
    @Test
    fun `what a link that fell left behind comes within the hour, whatever the hour is`() = runTest {
        began = Instant.parse("2026-12-29T16:30:00Z")
        start(machine().apply { sleep(last) })
        pair()
        assertFalse("16:30, with nothing left to come", goes(Duration.ofHours(3), opened = true))
        machine.sleep(last.plusDays(1), LocalTime.of(14, 0) to 60)
        machine.mishap = { if (it == "pieces of ${AirSensePages.EVENTS}") Mishap.GONE else null }
        assertEquals(AirSenseTrouble.LOST, read())
        assertEquals(1, reader.state.value.left)
        machine.mishap = { null }
        air.near.clear()
        assertTrue(goes(Duration.ofMinutes(5), opened = true))
        assertEquals("why there is still something to come", AirSenseTrouble.NOT_FOUND, reader.state.value.trouble)
        air.near += machine
        assertFalse(goes(Duration.ofMinutes(58)))
        assertTrue(goes(Duration.ofMinutes(2)))
        assertEquals(0, reader.state.value.left)
        assertFalse(goes(Duration.ofHours(3), opened = true))
    }

    @Test
    fun `whoever asks during a reading gets that one, and one that is stopped writes nothing more`() = runTest {
        start(machine().apply { sleep(last) })
        pair()
        val next = nextMorning()
        machine.sleep(next)
        machine.asked.clear()
        reader.readNow()
        advanceTimeBy(1_000)
        reader.readNow()
        reader.readIfDue(opened = true)
        assertEquals(2, machine.visits)
        while (opened().none { it.startsWith(AirSensePages.EVENTS) }) delay(5)
        reader.stop()
        assertNull(reader.state.value.step)
        runCurrent()
        assertTrue(air.links.none { it.second.up })
        val before = nights()
        advanceTimeBy(60_000)
        assertEquals(before, nights())
        assertNull("the days came, and the rest didn't", nights().last().breathing)
        assertNull(read())
        assertNotNull(nights().last().breathing)
    }

    /** Asleep, the phone would listen for hours instead of a minute, and leave the machine without an answer. */
    @Test
    fun `the phone stays awake for as long as it reads, and no longer`() = runTest {
        start(machine().apply { repeat(12) { sleep(last.minusDays(30L * it)) } })
        val lock = ShadowPowerManager.getLatestWakeLock()
        val held = mutableListOf<Boolean>()
        machine.mishap = {
            // A minute for each question, which makes the whole much longer than any of its steps.
            ShadowSystemClock.advanceBy(Duration.ofMinutes(1))
            if (it.startsWith("open ") || held.isNotEmpty()) held += lock.isHeld
            null
        }
        pair()
        assertTrue("$held", held.size > 20 && held.all { it })
        assertFalse("it was read", lock.isHeld)

        machine.mishap = { null }
        air.near.clear()
        reader.readNow()
        assertTrue("while nobody calls", lock.isHeld)
        reader.stop()
        assertFalse("it was stopped", lock.isHeld)
        read()
        assertFalse("nobody called", lock.isHeld)
    }
}
