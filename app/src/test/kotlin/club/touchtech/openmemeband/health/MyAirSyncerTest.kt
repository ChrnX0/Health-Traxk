package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The account and the readings against a pretend myAir: when it is asked, what is kept, and what never leaves the vault. JUnit 4, for Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class MyAirSyncerTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var store: HealthStore

    /** 9:00 on Friday, 9 January 2026, in São Paulo. */
    private var clock = Instant.parse("2026-01-09T12:00:00Z")
    private val today = LocalDate.of(2026, 1, 9)
    private val lastNight = today.minusDays(1)
    private val myAir = PretendMyAir { clock }
    private lateinit var syncer: MyAirSyncer

    @Before
    fun open() {
        SoftwareKeyStore.install()
        SoftwareKeyStore.broken = false
        context.deleteDatabase("health.db")
        listOf("myair", "myair_vault").forEach { context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
        store = HealthStore(context)
    }

    @After
    fun close() {
        SoftwareKeyStore.broken = false
        store.close()
    }

    /** From 23:00 of [evening], with the mask on for [minutes] and one pause at 3:00. */
    private fun night(evening: LocalDate, minutes: Int = 420): PretendMyAir.Night {
        val on = evening.atTime(23, 0).toInstant(ZoneOffset.ofHours(-3))
        return PretendMyAir.Night(minutes, listOf(PretendMyAir.Event("hypopnea", on.plusSeconds(4 * 3_600), 12)), listOf(on to on.plusSeconds(minutes * 60L)), ahi = 1.4)
    }

    private fun slept(vararg evenings: LocalDate) = evenings.forEach { myAir.nights[it] = night(it) }

    private fun wait(time: Duration) {
        clock += time
    }

    /** The app opens, with whatever was kept from the last time. */
    private fun TestScope.start() {
        syncer = MyAirSyncer(context, store, backgroundScope, UnconfinedTestDispatcher(testScheduler), { clock }) { MyAirClient(it, myAir.http) { clock } }
        syncer.start()
        runCurrent()
    }

    private suspend fun TestScope.enter(email: String = myAir.email, password: String = myAir.password): MyAirEntry = syncer.signIn(email, password).also { runCurrent() }

    private fun TestScope.due(opened: Boolean = false) {
        syncer.readIfDue(opened)
        runCurrent()
    }

    private fun evenings() = store.cpapNights(LocalDate.MIN, LocalDate.MAX).map { it.evening }

    /** The days myAir was asked for, each time it was asked for the nights. */
    private fun windows() = myAir.asked.filter { it.startsWith("GetPatientSleepRecords") }.map { it.substringAfter(' ') }

    // --- the account ---

    @Test
    fun `with no account nothing is ever asked`() = runTest {
        start()
        due()
        wait(Duration.ofDays(3))
        due(opened = true)
        syncer.readNow()
        runCurrent()
        assertEquals(emptyList<String>(), myAir.asked)
        assertEquals(MyAirSyncer.State(), syncer.state.value)
    }

    @Test
    fun `a sign-in brings the nights at once, and is still there when the app opens again`() = runTest {
        slept(lastNight, lastNight.minusDays(1))
        start()
        assertEquals(MyAirEntry.In, enter(email = "  ${myAir.email} "))
        assertEquals(listOf(lastNight.minusDays(1), lastNight), evenings())
        val state = syncer.state.value
        assertEquals(listOf(true, myAir.email, false, null, clock.epochSecond), listOf(state.signedIn, state.email, state.running, state.trouble, state.readAt))
        assertEquals("AirSense 11 AutoSet", state.machine?.name)

        start()
        assertEquals(state, syncer.state.value)
        assertEquals("the sign-in of before isn't kept, the account is", 1, myAir.tries)
        wait(Duration.ofHours(13))
        slept(today)
        due()
        assertEquals(2, myAir.tries)
        assertEquals(today, evenings().last())
    }

    @Test
    fun `neither the email nor the password is written down in the clear, in a file, in the log or in the diagnostic`() = runTest {
        slept(lastNight)
        start()
        enter(password = "wrong")
        enter()
        wait(Duration.ofHours(13))
        myAir.offline = true
        due()
        myAir.offline = false
        myAir.password = "changed in myAir"
        wait(Duration.ofHours(13))
        due()
        assertEquals(MyAirTrouble.REFUSED, syncer.state.value.trouble)
        val written = context.dataDir.walk().filter(File::isFile).associate { it.name to it.readText(Charsets.ISO_8859_1) }
        assertTrue("the account is kept: ${written.keys}", "myair_vault.xml" in written)
        val said = written + ("the log" to LogBook.tail.value.joinToString("\n")) + ("the diagnostic" to syncer.report().joinToString("\n"))
        // As in the file, where a quote is written otherwise.
        val secrets = listOf(PASSWORD, myAir.email, myAir.email.substringBefore('@')) + myAir.tokensGiven
        assertEquals(2, myAir.tokensGiven.size)
        assertEquals(emptyList<String>(), said.flatMap { (name, text) -> secrets.filter { it in text }.map { "$it in $name" } })
    }

    @Test
    fun `an account that is refused isn't kept`() = runTest {
        start()
        assertEquals(MyAirTrouble.REFUSED, (enter(password = "wrong") as MyAirEntry.No).trouble)
        assertEquals(MyAirSyncer.State(), syncer.state.value)
        start()
        due(opened = true)
        assertEquals(1, myAir.tries)
    }

    @Test
    fun `a phone that can't seal the password doesn't keep it, and says so`() = runTest {
        start()
        SoftwareKeyStore.broken = true
        assertEquals(MyAirTrouble.NOT_KEPT, (enter() as MyAirEntry.No).trouble)
        assertFalse(syncer.state.value.signedIn)
        SoftwareKeyStore.broken = false
        start()
        assertFalse(syncer.state.value.signedIn)
    }

    @Test
    fun `a phone that lost its key says so and asks myAir nothing until somebody signs in again`() = runTest {
        slept(lastNight)
        start()
        enter()
        SoftwareKeyStore.broken = true
        val before = myAir.asked.size
        start()
        wait(Duration.ofDays(1))
        due(opened = true)
        assertEquals(listOf(true, MyAirTrouble.NOT_KEPT, before), listOf(syncer.state.value.signedIn, syncer.state.value.trouble, myAir.asked.size))
        SoftwareKeyStore.broken = false
        assertEquals(MyAirEntry.In, enter())
        assertNull(syncer.state.value.trouble)
    }

    @Test
    fun `a code by email ends the sign-in, a wrong one may be tried again, and the phone is known from then on`() = runTest {
        myAir.wantsCode = true
        slept(lastNight)
        start()
        val step = enter() as MyAirEntry.Code
        assertEquals(1, myAir.mailed.size)
        assertFalse(syncer.state.value.signedIn)
        assertEquals(MyAirTrouble.WRONG_CODE, (syncer.confirm(step, "000000") as MyAirEntry.No).trouble)
        assertEquals(MyAirEntry.In, syncer.confirm(step, " ${myAir.mailed.last()} "))
        runCurrent()
        assertEquals(listOf(lastNight), evenings())
        // The sign-in ends after an hour, and the next one needs no code.
        wait(Duration.ofHours(13))
        start()
        due()
        assertEquals(1, myAir.mailed.size)
        assertNull(syncer.state.value.trouble)
        assertEquals(clock.epochSecond, syncer.state.value.readAt)
        assertEquals("nor does the password typed again", MyAirEntry.In, enter())
    }

    @Test
    fun `another code comes with a new sign-in, and only it is good`() = runTest {
        myAir.wantsCode = true
        start()
        val first = enter() as MyAirEntry.Code
        val second = syncer.another(first) as MyAirEntry.Code
        assertEquals(2, myAir.mailed.size)
        assertEquals(MyAirTrouble.WRONG_CODE, (syncer.confirm(second, myAir.mailed.first()) as MyAirEntry.No).trouble)
        assertEquals(MyAirEntry.In, syncer.confirm(second, myAir.mailed.last()))
    }

    @Test
    fun `out of the account, all of it is gone but the nights, and nothing more is asked`() = runTest {
        slept(lastNight)
        start()
        enter()
        syncer.signOut()
        assertEquals(MyAirSyncer.State(), syncer.state.value)
        assertEquals(emptySet<String>(), context.getSharedPreferences("myair_vault", Context.MODE_PRIVATE).all.keys)
        val before = myAir.asked.size
        start()
        wait(Duration.ofDays(2))
        due(opened = true)
        assertEquals(before, myAir.asked.size)
        assertEquals(listOf(lastNight), evenings())
    }

    @Test
    fun `an answer that comes after the account went away is dropped`() = runTest {
        slept(lastNight)
        start()
        enter()
        slept(today)
        wait(Duration.ofHours(13))
        myAir.onAsked = { if (it.url.host.startsWith("graphql")) syncer.dropAccount() }
        due()
        assertEquals(listOf(lastNight), evenings())
        assertEquals(MyAirSyncer.State(), syncer.state.value)
    }

    @Test
    fun `nor is an answer written down that was already waiting to be`() {
        slept(lastNight)
        val scope = CoroutineScope(Dispatchers.Default)
        fun ended() = runBlocking { withTimeout(30_000) { scope.coroutineContext.job.children.toList().joinAll() } }
        syncer = MyAirSyncer(context, store, scope, now = { clock }) { MyAirClient(it, myAir.http) { clock } }
        runBlocking { syncer.signIn(myAir.email, myAir.password) }
        ended()
        slept(today)
        // The sign-out takes the account while myAir answers the last question, and the reading comes to a stand with the nights in its hands.
        val before = myAir.asked.size
        val asked = CountDownLatch(1)
        val taken = CountDownLatch(1)
        myAir.onAsked = {
            if (myAir.asked.size == before + 2) {
                asked.countDown()
                taken.await(30, TimeUnit.SECONDS)
            }
        }
        syncer.readNow()
        assertTrue(asked.await(30, TimeUnit.SECONDS))
        synchronized(syncer) {
            taken.countDown()
            val since = System.nanoTime()
            fun stands() = Thread.getAllStackTraces().any { (thread, trace) -> thread.state == Thread.State.BLOCKED && trace.any { "MyAirSyncer" in it.className } }
            while (!stands()) check(System.nanoTime() - since < 30_000_000_000) { "the reading never got there" }.also { Thread.sleep(5) }
            syncer.dropAccount()
        }
        ended()
        assertEquals(listOf(lastNight), evenings())
        assertEquals(MyAirSyncer.State(), syncer.state.value)
        scope.cancel()
    }

    @Test
    fun `the nights of two accounts never mix`() = runTest {
        slept(lastNight)
        start()
        enter()
        syncer.signOut()
        myAir.email = "someone.else@example.com"
        assertEquals(MyAirTrouble.ANOTHER, (enter() as MyAirEntry.No).trouble)
        assertFalse(syncer.state.value.signedIn)
        assertEquals(1, syncer.eraseNights())
        assertEquals(MyAirEntry.In, enter())
        syncer.signOut()
        assertEquals("the same account again", MyAirEntry.In, enter(email = "Someone.Else@example.com ".trim().also { myAir.email = it }))
    }

    // --- when it reads ---

    @Test
    fun `by itself it reads every 3 hours until last night is here for good, and then after 12`() = runTest {
        slept(lastNight)
        start()
        enter()
        fun asked() = windows().size
        val first = asked()
        wait(Duration.ofMinutes(179))
        due()
        assertEquals(first, asked())
        // 12:01: read before noon, last night could still have grown.
        wait(Duration.ofMinutes(2))
        due()
        assertEquals(first + 1, asked())
        wait(Duration.ofHours(11))
        due()
        due(opened = true)
        assertEquals("read after noon, it is over", first + 1, asked())
        wait(Duration.ofMinutes(61))
        due()
        assertEquals(first + 2, asked())

        // 5:01 of the 10th: from now on the night of the 9th is one that is missing.
        clock = Instant.parse("2026-01-10T08:01:00Z")
        due()
        assertEquals(first + 3, asked())
    }

    @Test
    fun `whoever opens the app is waiting for last night, so it is asked for again after half an hour`() = runTest {
        slept(lastNight.minusDays(1))
        start()
        enter()
        val first = windows().size
        wait(Duration.ofMinutes(29))
        due(opened = true)
        assertEquals(first, windows().size)
        wait(Duration.ofMinutes(2))
        due()
        assertEquals("nobody opened it", first, windows().size)
        due(opened = true)
        assertEquals(first + 1, windows().size)
    }

    @Test
    fun `opening the app before the vault is open counts too`() = runTest {
        start()
        enter()
        wait(Duration.ofMinutes(31))
        slept(lastNight)
        syncer = MyAirSyncer(context, store, backgroundScope, UnconfinedTestDispatcher(testScheduler), { clock }) { MyAirClient(it, myAir.http) { clock } }
        syncer.start()
        syncer.readIfDue(opened = true)
        runCurrent()
        assertEquals(listOf(lastNight), evenings())
    }

    @Test
    fun `before anyone has got up, the night in course isn't one that is missing`() = runTest {
        slept(lastNight)
        start()
        enter()
        val first = windows().size
        clock = Instant.parse("2026-01-09T23:30:00Z")
        due()
        assertEquals(first + 1, windows().size)
        // 3:00 of the 10th.
        clock = Instant.parse("2026-01-10T06:00:00Z")
        due(opened = true)
        assertEquals(first + 1, windows().size)
    }

    @Test
    fun `a clock set back doesn't stop the readings`() = runTest {
        slept(lastNight)
        start()
        enter()
        val first = windows().size
        clock = clock.minus(Duration.ofDays(400))
        due()
        assertEquals(first + 1, windows().size)
    }

    @Test
    fun `the person may read at any time, and one reading at a time is enough`() = runTest {
        slept(lastNight)
        start()
        enter()
        val first = windows().size
        syncer.readNow()
        syncer.readNow()
        runCurrent()
        assertEquals(first + 1, windows().size)
    }

    @Test
    fun `a revised night takes the place of the one before`() = runTest {
        slept(lastNight, lastNight.minusDays(9))
        start()
        enter()
        myAir.nights[lastNight.minusDays(9)] = night(lastNight.minusDays(9), minutes = 300)
        syncer.readNow()
        runCurrent()
        assertEquals(listOf(300, 420), store.cpapNights(LocalDate.MIN, LocalDate.MAX).map(CpapNight::usageMinutes))
    }

    // --- the nights of before ---

    @Test
    fun `the first reading goes back over a year, up to 90 nights at a time, and only once`() = runTest {
        slept(lastNight, lastNight.minusDays(60), lastNight.minusDays(200), lastNight.minusDays(390))
        start()
        enter()
        assertEquals(
            listOf(
                "2025-12-26 2026-01-09", "2025-09-27 2025-12-25", "2025-06-29 2025-09-26", "2025-03-31 2025-06-28", "2024-12-31 2025-03-30", "2024-12-05 2024-12-30",
            ),
            windows(),
        )
        assertEquals(4, evenings().size)
        assertFalse(syncer.state.value.older)
        wait(Duration.ofHours(13))
        due()
        assertEquals("2025-12-26 2026-01-09", windows()[6])
        assertEquals(7, windows().size)
    }

    @Test
    fun `cut short, the nights of before go on from where they were`() = runTest {
        slept(lastNight, lastNight.minusDays(60), lastNight.minusDays(200))
        start()
        myAir.onAsked = { if (windows().size == 3) myAir.offline = true }
        enter()
        assertEquals(listOf(lastNight.minusDays(60), lastNight), evenings())
        assertEquals("the last nights are here all the same", listOf(null, true), listOf(syncer.state.value.trouble, syncer.state.value.older))
        assertFalse(MyAirSyncer.readWhole(context))
        myAir.onAsked = {}
        myAir.offline = false
        wait(Duration.ofHours(13))
        due()
        assertEquals(listOf("2025-12-26 2026-01-09", "2025-06-29 2025-09-26"), windows().drop(3).take(2))
        assertEquals(3, evenings().size)
        assertFalse(syncer.state.value.older)
        assertTrue(MyAirSyncer.readWhole(context))
    }

    @Test
    fun `nights from so long ago that myAir can't answer for them are asked for only once`() = runTest {
        slept(lastNight, lastNight.minusDays(60))
        start()
        myAir.onAsked = { myAir.fault = if (windows().size >= 3) """{"errorType":"badRequest","errorCode":"tooFar"}""" else null }
        enter()
        assertEquals(listOf(null, false), listOf(syncer.state.value.trouble, syncer.state.value.older))
        myAir.onAsked = { myAir.fault = null }
        val before = windows().size
        wait(Duration.ofHours(13))
        due()
        assertEquals(listOf("2025-12-26 2026-01-09"), windows().drop(before))
        assertEquals(listOf(lastNight.minusDays(60), lastNight), evenings())
    }

    @Test
    fun `after a long time without the app, the nights in between come too`() = runTest {
        slept(lastNight)
        start()
        enter()
        val before = windows().size
        slept(today.plusDays(3), today.plusDays(150))
        wait(Duration.ofDays(200))
        due()
        assertEquals(listOf("2026-07-14 2026-07-28", "2026-04-15 2026-07-13", "2026-01-15 2026-04-14", "2025-12-26 2026-01-14"), windows().drop(before))
        assertEquals(listOf(lastNight, today.plusDays(3), today.plusDays(150)), evenings())
    }

    @Test
    fun `with an older history put back, or a part of it lost, all that myAir has is asked for again`() = runTest {
        slept(lastNight, lastNight.minusDays(60), lastNight.minusDays(200))
        start()
        enter()
        val year = windows()
        store.forgetCpap()
        MyAirSyncer.historyReplaced(context)
        assertFalse("nobody knows what that one has", MyAirSyncer.readWhole(context))
        start()
        assertEquals(year + year, windows())
        assertEquals(3, evenings().size)
        assertTrue(MyAirSyncer.readWhole(context))

        store.forgetCpap()
        syncer.lost()
        runCurrent()
        assertEquals(year + year + year, windows())
        assertEquals(3, evenings().size)
    }

    // --- what goes wrong ---

    @Test
    fun `a sign-in that no longer holds is made again by itself`() = runTest {
        slept(lastNight)
        start()
        enter()
        myAir.forgetSignIns()
        slept(today)
        syncer.readNow()
        runCurrent()
        assertEquals(listOf(2, null, today), listOf(myAir.tries, syncer.state.value.trouble, evenings().last()))
    }

    @Test
    fun `an account that myAir now refuses isn't tried again by itself, or it could be locked`() = runTest {
        slept(lastNight)
        start()
        enter()
        myAir.password = "changed in myAir"
        repeat(10) {
            wait(Duration.ofHours(13))
            due(opened = it % 2 == 0)
        }
        assertEquals(listOf(true, MyAirTrouble.REFUSED, 2), listOf(syncer.state.value.signedIn, syncer.state.value.trouble, myAir.tries))
        start()
        due(opened = true)
        assertEquals("nor after the app opens again", 2, myAir.tries)
        assertEquals(MyAirTrouble.REFUSED, syncer.state.value.trouble)

        assertEquals(MyAirEntry.In, enter())
        assertNull(syncer.state.value.trouble)
        assertEquals(clock.epochSecond, syncer.state.value.readAt)
    }

    @Test
    fun `a wrong password typed again keeps the account that was there, still in trouble`() = runTest {
        slept(lastNight)
        start()
        enter()
        myAir.password = "changed in myAir"
        wait(Duration.ofHours(13))
        due()
        assertEquals(MyAirTrouble.REFUSED, (enter(password = "wrong too") as MyAirEntry.No).trouble)
        assertEquals(listOf(true, MyAirTrouble.REFUSED), listOf(syncer.state.value.signedIn, syncer.state.value.trouble))
    }

    @Test
    fun `nobody gets an email that they didn't ask for`() = runTest {
        slept(lastNight)
        start()
        enter()
        myAir.wantsCode = true
        repeat(4) {
            wait(Duration.ofHours(13))
            due(opened = true)
        }
        assertEquals(emptyList<String>(), myAir.mailed)
        assertEquals(MyAirTrouble.CODE, syncer.state.value.trouble)
        val step = syncer.signInAgain() as MyAirEntry.Code
        assertEquals(1, myAir.mailed.size)
        assertEquals(MyAirEntry.In, syncer.confirm(step, myAir.mailed.single()))
        runCurrent()
        assertNull(syncer.state.value.trouble)
    }

    @Test
    fun `with no internet the nights stay, and it tries again soon after`() = runTest {
        slept(lastNight)
        start()
        enter()
        val read = clock.epochSecond
        wait(Duration.ofHours(13))
        myAir.offline = true
        due()
        assertEquals(listOf(MyAirTrouble.OFFLINE, read), listOf(syncer.state.value.trouble, syncer.state.value.readAt))
        assertEquals(listOf(lastNight), evenings())
        myAir.offline = false
        slept(today)
        wait(Duration.ofMinutes(6))
        due()
        assertEquals("not without anyone waiting for it", MyAirTrouble.OFFLINE, syncer.state.value.trouble)
        due(opened = true)
        assertNull(syncer.state.value.trouble)
        assertEquals(today, evenings().last())
    }

    @Test
    fun `during a maintenance nothing is asked before it ends`() = runTest {
        slept(lastNight)
        start()
        enter()
        wait(Duration.ofHours(13))
        val end = clock.plus(Duration.ofHours(30))
        myAir.fault = """{"errorType":"serviceUnavailable","errorCode":"x","additionalInfo":{"serverOutage":{"endTime":${end.epochSecond}}}}"""
        due()
        assertEquals(MyAirTrouble.DOWN to end.epochSecond, syncer.state.value.let { it.trouble to it.until })
        val before = myAir.asked.size
        wait(Duration.ofHours(29))
        due(opened = true)
        assertEquals(before, myAir.asked.size)
        myAir.fault = null
        wait(Duration.ofHours(2))
        due()
        assertEquals(null to null, syncer.state.value.let { it.trouble to it.until })
    }

    @Test
    fun `what the person has to do in myAir first is asked about twice a day, and not more`() = runTest {
        start()
        myAir.authorizeError = "consent_required"
        assertEquals(MyAirTrouble.UNFINISHED, (enter() as MyAirEntry.No).trouble)
        myAir.authorizeError = null
        enter()
        myAir.forgetSignIns()
        myAir.authorizeError = "consent_required"
        wait(Duration.ofHours(4))
        due()
        assertEquals(MyAirTrouble.UNFINISHED, syncer.state.value.trouble)
        val before = myAir.tries
        wait(Duration.ofHours(11))
        due(opened = true)
        assertEquals(before, myAir.tries)
        wait(Duration.ofHours(2))
        due()
        assertEquals(before + 1, myAir.tries)
    }

    @Test
    fun `an app that can't store what came says it wasn't read`() = runTest {
        slept(lastNight)
        start()
        store.writableDatabase.execSQL("DROP TABLE cpap_nights")
        assertEquals(MyAirEntry.In, enter())
        assertEquals(listOf(MyAirTrouble.NOT_STORED, null, false), syncer.state.value.let { listOf(it.trouble, it.readAt, it.running) })
    }

    @Test
    fun `whatever else goes wrong with a sign-in is an answer, and not the end of the app`() = runTest {
        start()
        enter()
        syncer.signOut()
        // To know whose nights are here it looks at the store, which fails.
        myAir.email = "outra@example.com"
        store.writableDatabase.execSQL("DROP TABLE cpap_nights")
        assertEquals(MyAirTrouble.NOT_STORED, (enter() as MyAirEntry.No).trouble)
        assertFalse(syncer.state.value.signedIn)
    }

    /** Whether the log has a line that ends so. */
    private fun logged(line: String) = LogBook.tail.value.any { it.endsWith(line) }

    @Test
    fun `the log tells on which step it went wrong`() = runTest {
        start()
        enter(password = "wrong")
        assertTrue("${LogBook.tail.value}", logged("myAir: not signed in (REFUSED at authn 401 E0000004)"))
        slept(lastNight)
        enter()
        wait(Duration.ofHours(13))
        myAir.signInStatus = 503
        due()
        assertEquals(MyAirTrouble.DOWN, syncer.state.value.trouble)
        assertTrue("${LogBook.tail.value}", logged("myAir: not read (DOWN at authn 503 E0000047)"))
    }

    @Test
    fun `with no answer about the machine, or about the nights of before, the last ones still come, and the log tells of both`() = runTest {
        slept(lastNight)
        start()
        // From the question that follows the first two about the nights.
        myAir.onAsked = { if (myAir.asked.lastOrNull().orEmpty().startsWith("GetDailyTherapyData")) myAir.fault = """{"errorType":"badRequest","errorCode":"invalidHeaders"}""" }
        assertEquals(MyAirEntry.In, enter())
        assertEquals(listOf(lastNight), evenings())
        assertNull(syncer.state.value.trouble)
        assertTrue("${LogBook.tail.value}", logged("myAir: nothing about the machine (UNREADABLE at getPatientWrapper 200 badRequest invalidHeaders)"))
        assertTrue("${LogBook.tail.value}", logged("myAir: one answer not read (UNREADABLE at GetPatientSleepRecords 200 badRequest invalidHeaders)"))
        assertTrue("${LogBook.tail.value}", logged("myAir: not the nights up to 2025-12-25 (UNREADABLE at both questions)"))
    }

    // --- what is proved ---

    @Test
    fun `it is proved once a night of the CPAP goes with a sleep that the band recorded`() = runTest {
        var proved = 0
        fun sleep(evening: LocalDate, from: Int, hours: Int) {
            val start = evening.atTime(from, 20).toEpochSecond(ZoneOffset.ofHours(-3))
            store.putSleep(HealthStore.Sleep(start, start + hours * 3_600L, -10_800, 60, 300, 40, 0, null, null, null, false), emptyList(), "file")
        }
        slept(lastNight, lastNight.minusDays(1))
        sleep(lastNight.minusDays(1), from = 20, hours = 7)
        start()
        syncer.onProof = { proved++ }
        enter()
        assertEquals("three hours off", 0, proved)
        sleep(lastNight, from = 23, hours = 6)
        syncer.readNow()
        runCurrent()
        assertEquals(1, proved)
    }

    @Test
    fun `the diagnostic tells whether it is read right, and nothing of how the person slept`() = runTest {
        assertEquals(listOf("myAir: nobody signed in"), run { start(); syncer.report() })
        slept(lastNight, lastNight.minusDays(1))
        myAir.nights[lastNight.minusDays(2)] = PretendMyAir.Night(100, listOf(PretendMyAir.Event("newWord", clock, 10)), emptyList(), ahi = 1.0)
        val start = lastNight.atTime(23, 12).toEpochSecond(ZoneOffset.ofHours(-3))
        store.putSleep(HealthStore.Sleep(start, start + 6 * 3_600L, -10_800, 60, 300, 40, 0, null, null, null, false), emptyList(), "file")
        enter()
        wait(Duration.ofMinutes(125))
        assertEquals(
            listOf("myAir: signed in, read 125 min ago, no trouble; last 30 evenings: 3 nights, 3 with their events, unknown words: newWord; mask on -12 min from the band's sleep"),
            syncer.report(),
        )
        myAir.offline = true
        syncer.readNow()
        runCurrent()
        assertTrue(syncer.report().single(), "read 125 min ago, trouble offline;" in syncer.report().single())
    }

    private companion object {
        const val PASSWORD = "S3nha"
    }
}
