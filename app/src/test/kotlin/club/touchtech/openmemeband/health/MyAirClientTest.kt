package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.cpap.BreathingEvent
import club.touchtech.openmemeband.protocol.cpap.CpapMachine
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.protocol.cpap.MachineEvent
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MyAirClientTest {
    private var now = Instant.parse("2026-01-09T12:00:00Z")
    private val myAir = PretendMyAir { now }
    private val client = MyAirClient("0b0f1a8e-0000-4000-8000-000000000001", myAir.http) { now }
    private val evening = LocalDate.of(2026, 1, 8)

    private fun at(time: String): Instant = OffsetDateTime.parse("2026-01-${time}:00-03:00").toInstant()

    private fun aNight() {
        myAir.nights[evening] = PretendMyAir.Night(
            minutes = 412, ahi = 1.3,
            events = listOf(PretendMyAir.Event("obstructiveApnea", at("09T01:00"), 12), PretendMyAir.Event("hypopnea", at("09T04:30"), 20)),
            mask = listOf(at("08T23:00") to at("09T05:52")),
        )
    }

    /** The one night above, as the app is to have it. */
    private val whole = CpapNight(
        evening, usageMinutes = 412, ahi = 1.3, apneas = 0.4, hypopneas = 0.9, leak = 4.8, maskTimes = 1, apneaSeconds = 32,
        score = 96, usageScore = 70, leakScore = 16, ahiScore = 5, maskScore = 5,
        breathing = listOf(
            BreathingEvent("obstructiveApnea", at("09T01:00").epochSecond, at("09T01:00").epochSecond + 12, 12),
            BreathingEvent("hypopnea", at("09T04:30").epochSecond, at("09T04:30").epochSecond + 20, 20),
        ),
        machine = listOf(MachineEvent("maskOn", at("08T23:00").epochSecond), MachineEvent("maskOff", at("09T05:52").epochSecond)),
    )

    private fun signIn(password: String = myAir.password, device: String? = null) = client.signIn(myAir.email, password, device)

    private fun session(device: String? = null) = (signIn(device = device) as SignIn.Done).session

    private fun trouble(what: () -> Unit): Pair<MyAirTrouble, Long?> = assertThrows(MyAirError::class.java) { what() }.let { it.trouble to it.until }

    @Test
    fun `the right email and password bring the nights, each with its summary and its events`() {
        aNight()
        val session = session()
        assertEquals(listOf(whole), client.nights(session, evening.minusDays(13), evening.plusDays(1)))
        assertEquals(
            listOf("device", "authn", "authorize", "token", "metadata", "GetPatientSleepRecords 2025-12-26 2026-01-09", "GetDailyTherapyData 2025-12-26 2026-01-09"),
            myAir.asked,
        )
        assertEquals(now.epochSecond + 3_600, session.until)
    }

    @Test
    fun `myAir knows the phone again by the mark it gave on the first time`() {
        val first = session()
        myAir.asked.clear()
        assertEquals(first.device, session(first.device).device)
        assertFalse("device" in myAir.asked, "${myAir.asked}")
    }

    @Test
    fun `a mark that myAir takes back isn't sent to it again, as in a browser`() {
        val marks = mutableListOf<String?>()
        myAir.onAsked = { if (it.url.host == PretendMyAir.IDENTITY) marks += it.header("Cookie") }
        val session = session()
        assertEquals(listOf(null, "DT=dev1", "DT=dev1", "DT=dev1; sid=sid1"), marks)
        assertEquals("dev1", session.device)
    }

    @Test
    fun `with a code by email, nothing is sent before it is asked for, and the phone isn't asked for one again`() {
        myAir.wantsCode = true
        val step = signIn() as SignIn.Code
        assertEquals(emptyList<String>(), myAir.mailed)
        client.sendCode(step)
        val code = myAir.mailed.single()
        assertEquals(MyAirTrouble.WRONG_CODE to null, trouble { client.confirm(step, "000000") })
        val session = client.confirm(step, " $code ")
        aNight()
        assertEquals(listOf(whole), client.nights(session, evening, evening))
        assertTrue(signIn(device = session.device) is SignIn.Done)
    }

    @Test
    fun `a sign-in that waited too long for its code says that it no longer serves`() {
        myAir.wantsCode = true
        val step = signIn() as SignIn.Code
        assertEquals(MyAirTrouble.WRONG_CODE to null, trouble { client.confirm(SignIn.Code("state-gone", step.factor, step.device), "123456") })
    }

    @Test
    fun `what the account is waiting for is told apart`() {
        assertEquals(MyAirTrouble.REFUSED to null, trouble { signIn("outra") })
        val told = listOf("LOCKED_OUT", "PASSWORD_EXPIRED", "PASSWORD_RESET", "MFA_ENROLL", "SOMETHING_NEW").associateWith { standing ->
            myAir.standing = standing
            trouble { signIn() }.first
        }
        assertEquals(
            mapOf(
                "LOCKED_OUT" to MyAirTrouble.LOCKED, "PASSWORD_EXPIRED" to MyAirTrouble.NEW_PASSWORD, "PASSWORD_RESET" to MyAirTrouble.NEW_PASSWORD,
                "MFA_ENROLL" to MyAirTrouble.UNFINISHED, "SOMETHING_NEW" to MyAirTrouble.UNREADABLE,
            ),
            told,
        )
    }

    @Test
    fun `terms that wait for the person stop the sign-in, and are left for them to read in myAir`() {
        myAir.authorizeError = "consent_required"
        assertEquals(MyAirTrouble.UNFINISHED to null, trouble { signIn() })
        assertEquals("authorize", myAir.asked.last())
        myAir.authorizeError = "server_error"
        assertEquals(MyAirTrouble.UNREADABLE to null, trouble { signIn() })
    }

    @Test
    fun `no internet, a server out of order and one that asks to wait are told apart from a wrong password`() {
        myAir.offline = true
        assertEquals(MyAirTrouble.OFFLINE to null, trouble { signIn() })
        myAir.offline = false
        for (status in listOf(429, 500, 503)) {
            myAir.signInStatus = status
            assertEquals(MyAirTrouble.DOWN to null, trouble { signIn(device = "dev") }, "$status")
        }
    }

    @Test
    fun `a maintenance says when it ends, and brings nothing in part`() {
        aNight()
        val session = session()
        myAir.fault = """{"errorType":"serviceUnavailable","errorCode":"x","additionalInfo":{"serverOutage":{"endTime":1767970800}}}"""
        assertEquals(MyAirTrouble.DOWN to 1_767_970_800L, trouble { client.nights(session, evening, evening) })
        myAir.fault = null
        myAir.timelineFault = """{"data":null,"errors":[{"errorInfo":{"errorType":"serviceUnavailable"}}]}"""
        assertEquals(MyAirTrouble.DOWN to null, trouble { client.nights(session, evening, evening) })
    }

    @Test
    fun `an account without a CPAP is one to finish in myAir`() {
        val session = session()
        myAir.fault = """{"errorType":"badRequest","errorCode":"equipmentNotAssigned"}"""
        assertEquals(MyAirTrouble.UNFINISHED to null, trouble { client.nights(session, evening, evening) })
    }

    @Test
    fun `a sign-in that no longer holds says so`() {
        val session = session()
        myAir.forgetSignIns()
        assertEquals(MyAirTrouble.STALE to null, trouble { client.nights(session, evening, evening) })
    }

    @Test
    fun `a question that is refused without a word of why is one of a sign-in that no longer holds`() {
        val session = session()
        val told = listOf(401, 403, 429, 502, 404).associateWith { status ->
            myAir.questionStatus = status
            trouble { client.machine(session) }.first
        }
        val expected = listOf(MyAirTrouble.STALE, MyAirTrouble.STALE, MyAirTrouble.DOWN, MyAirTrouble.DOWN, MyAirTrouble.UNREADABLE)
        assertEquals(told.keys.zip(expected).toMap(), told)
    }

    @Test
    fun `a server without the two newest fields still brings the night, without them`() {
        aNight()
        myAir.knowsIndexes = false
        assertEquals(listOf(whole.copy(apneas = null, hypopneas = null)), client.nights(session(), evening, evening))
    }

    @Test
    fun `with no timeline the summary stays, and the night says that its events never came`() {
        aNight()
        myAir.timelineFault = """{"data":null,"errors":[{"message":"Validation error of type FieldUndefined: Field 'dailyTherapyData'","errorType":"ValidationError"}]}"""
        val night = client.nights(session(), evening, evening).single()
        assertEquals(whole.copy(apneaSeconds = null, breathing = null, machine = null), night)
        assertFalse(night.timed)
    }

    @Test
    fun `an answer that is neither is one that can't be read`() {
        val session = session()
        myAir.fault = """{"errorType":"badRequest","errorCode":"invalidHeaders"}"""
        myAir.timelineFault = "<html>nginx</html>"
        assertEquals(MyAirTrouble.UNREADABLE to null, trouble { client.nights(session, evening, evening) })
    }

    @Test
    fun `the CPAP says its name and when it last sent a night`() {
        myAir.sent = at("09T06:10")
        assertEquals(CpapMachine("AirSense 11 AutoSet", at("09T06:10").epochSecond), client.machine(session()))
    }

    @Test
    fun `nothing about the person goes to a server that isn't ResMed's`() {
        aNight()
        for (stranger in listOf("https://resmed.com.example.net/graphql", "http://graphql.myair.resmed.com/graphql", "ftp://x", "")) {
            myAir.graph = stranger
            assertEquals(MyAirTrouble.UNREADABLE to null, trouble { signIn() }, stranger)
        }
        myAir.wantsCode = true
        myAir.factor = "../../../outro"
        assertEquals(MyAirTrouble.UNREADABLE to null, trouble { signIn() })
        assertTrue(myAir.asked.none { it.startsWith("Get") }, "${myAir.asked}")
    }

    @Test
    fun `an answer to another sign-in isn't taken for this one`() {
        myAir.authorizeState = "other"
        assertEquals(MyAirTrouble.UNREADABLE to null, trouble { signIn() })
    }

    @Test
    fun `without the country of the account no question is sent, as all of them would be refused`() {
        myAir.country = null
        assertEquals(MyAirTrouble.UNREADABLE to null, trouble { signIn() })
    }

    @Test
    fun `an error tells the step that it went wrong on, and the status and the word of the answer`() {
        fun at(what: () -> Unit) = assertThrows(MyAirError::class.java) { what() }.at
        assertEquals("authn 401 E0000004", at { signIn("outra") })
        myAir.standing = "PASSWORD_WARN"
        assertEquals("authn 200 PASSWORD_WARN", at { signIn() })
        myAir.standing = null
        myAir.authorizeError = "consent_required"
        assertEquals("authorize 302 consent_required", at { signIn() })
        myAir.authorizeError = null
        myAir.authorizeState = "other"
        assertEquals("authorize 302, for another sign-in", at { signIn() })
        myAir.authorizeState = null
        myAir.country = null
        assertEquals("token 200, without myAirCountryId", at { signIn() })
        myAir.country = "BR"
        myAir.graph = "https://resmed.com.example.net/graphql"
        assertEquals("metadata 200, without appSyncUrl", at { signIn() })
        myAir.offline = true
        assertEquals("device UnknownHostException", at { signIn() })
        assertEquals("authn UnknownHostException", at { signIn(device = "dev") })
    }

    @Test
    fun `a text where a word should be stays out of the error, as it could be about the person`() {
        fun at(what: () -> Unit) = assertThrows(MyAirError::class.java) { what() }.at
        myAir.standing = "Maria, call us"
        assertEquals("authn 200", at { signIn() })
        myAir.standing = null
        myAir.authorizeError = "maria@example.com"
        assertEquals("authorize 302, without a code", at { signIn() })
        myAir.authorizeError = null
        val session = session()
        myAir.fault = """{"errorType":"badRequest","errorCode":"maria@example.com"}"""
        assertEquals("getPatientWrapper 200 badRequest", at { client.machine(session) })
    }

    @Test
    fun `an error of a code tells it too`() {
        myAir.wantsCode = true
        val step = signIn() as SignIn.Code
        client.sendCode(step)
        assertEquals("code 403 E0000068", assertThrows(MyAirError::class.java) { client.confirm(step, "000000") }.at)
        val gone = SignIn.Code("state-gone", step.factor, step.device)
        assertEquals("code 401 E0000011", assertThrows(MyAirError::class.java) { client.sendCode(gone) }.at)
        myAir.factor = "../../../outro"
        assertEquals("authn 200 MFA_REQUIRED, without a factor", assertThrows(MyAirError::class.java) { signIn() }.at)
    }

    @Test
    fun `an error of a question tells which one it was`() {
        val session = session()
        myAir.fault = """{"errorType":"badRequest","errorCode":"equipmentNotAssigned"}"""
        assertEquals("GetPatientSleepRecords 200 badRequest equipmentNotAssigned", assertThrows(MyAirError::class.java) { client.nights(session, evening, evening) }.at)
        assertEquals("getPatientWrapper 200 badRequest equipmentNotAssigned", assertThrows(MyAirError::class.java) { client.machine(session) }.at)
    }

    @Test
    fun `the log tells when only one of the two questions about the nights was answered`() {
        aNight()
        val session = session()
        myAir.timelineFault = """{"data":null,"errors":[{"message":"Validation error of type FieldUndefined: Field 'date' in type 'X' is undefined","errorType":"ValidationError"}]}"""
        assertEquals(1, client.nights(session, evening, evening).size)
        assertTrue("myAir: one answer not read (UNREADABLE at GetDailyTherapyData 200 ValidationError date)" in LogBook.tail.value.last(), "${LogBook.tail.value}")
    }

    @Test
    fun `no text of an error or of a step shows the email, the password, a code or a token`() {
        myAir.wantsCode = true
        val step = signIn() as SignIn.Code
        client.sendCode(step)
        val session = client.confirm(step, myAir.mailed.single())
        val error = assertThrows(MyAirError::class.java) { signIn("outra-senha") }
        val shown = listOf("$step", "$session", "$error", error.stackTraceToString(), "${SignIn.Done(session)}")
        for (secret in listOf(myAir.email, myAir.password, "outra-senha", myAir.mailed.single(), step.state, session.token, step.device!!)) {
            assertTrue(shown.none { secret in it }, "$secret in $shown")
        }
    }
}
