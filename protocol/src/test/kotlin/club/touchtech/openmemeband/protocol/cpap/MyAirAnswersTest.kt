package club.touchtech.openmemeband.protocol.cpap

import java.time.LocalDate
import java.time.OffsetDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class MyAirAnswersTest {
    private fun time(text: String): Long = OffsetDateTime.parse(text).toEpochSecond()

    private fun wrapped(inside: String) = """{"data":{"getPatientWrapper":{$inside,"__typename":"PatientWrapper"}}}"""

    private fun records(vararg items: String) = wrapped(""""sleepRecords":{"items":[${items.joinToString(",")}],"__typename":"SleepRecordConnection"}""")

    private fun timelines(vararg items: String) = wrapped(""""dailyTherapyData":[${items.joinToString(",")}]""")

    private val night = """{"startDate":"2026-01-08","totalUsage":412,"sleepScore":96,"usageScore":70,"ahiScore":5,"maskScore":5,"leakScore":16,"ahi":1.3,
        "apneaIndex":0.4,"hypopneaIndex":0.9,"maskPairCount":2,"leakPercentile":4.8,"sleepRecordPatientId":"x","__typename":"SleepRecord"}"""

    private val timeline = """{"date":"2026-01-08","ahi":1.3,"totalUsageHours":6.87,"totalSecondsInApnea":48,
        "respiratoryEvents":[
          {"eventType":"hypopnea","endDate":"2026-01-09T05:30:00Z"},
          {"eventType":"obstructiveApnea","startDate":"2026-01-09T01:00:00-03:00","endDate":"2026-01-09T01:00:12-03:00","durationSeconds":12}],
        "therapyStatusEvents":[
          {"eventType":"maskOn","date":"2026-01-08T23:00:00-03:00"},
          {"eventType":"powerOff","date":"2026-01-09T08:30:00.000Z"}]}"""

    @Test
    fun `a night's record gives its use, its events an hour, the leak and the scores`() {
        assertEquals(
            listOf(
                CpapNight(
                    LocalDate.of(2026, 1, 8), usageMinutes = 412, ahi = 1.3, apneas = 0.4, hypopneas = 0.9, leak = 4.8, maskTimes = 2,
                    score = 96, usageScore = 70, leakScore = 16, ahiScore = 5, maskScore = 5,
                ),
            ),
            MyAirAnswers.records(records(night)),
        )
    }

    @Test
    fun `a night's timeline gives every event with its hour, its length and its kind`() {
        assertEquals(
            listOf(
                CpapNight(
                    LocalDate.of(2026, 1, 8), usageMinutes = 412, ahi = 1.3, apneaSeconds = 48,
                    breathing = listOf(
                        BreathingEvent("obstructiveApnea", time("2026-01-09T01:00:00-03:00"), time("2026-01-09T01:00:12-03:00"), 12),
                        BreathingEvent("hypopnea", null, time("2026-01-09T02:30:00-03:00"), null),
                    ),
                    machine = listOf(MachineEvent("maskOn", time("2026-01-08T23:00:00-03:00")), MachineEvent("powerOff", time("2026-01-09T05:30:00-03:00"))),
                ),
            ),
            MyAirAnswers.timelines(timelines(timeline)),
        )
    }

    @Test
    fun `of the start, the end and the length of an event, two give the third`() {
        fun read(fields: String) = MyAirAnswers.timelines(timelines("""{"date":"2026-01-08","respiratoryEvents":[{"eventType":"hypopnea",$fields}],"therapyStatusEvents":[]}""")).single().breathing!!.single()
        val whole = BreathingEvent("hypopnea", time("2026-01-09T01:00:00Z"), time("2026-01-09T01:00:20Z"), 20)
        assertEquals(whole, read(""""startDate":"2026-01-09T01:00:00Z","endDate":"2026-01-09T01:00:20Z""""))
        assertEquals(whole, read(""""startDate":"2026-01-09T01:00:00Z","durationSeconds":20"""))
        assertEquals(whole, read(""""endDate":"2026-01-09T01:00:20Z","durationSeconds":20"""))
    }

    @Test
    fun `an event keeps what it has, and what can't be read is missing, never made up`() {
        val events = MyAirAnswers.timelines(
            timelines(
                """{"date":"2026-01-08","respiratoryEvents":[
                    {"eventType":"rera","startDate":"not-a-date","endDate":null,"durationSeconds":-4},
                    {"startDate":"2026-01-09T02:00:00Z"},
                    {"eventType":"hypopnea","startDate":"2026-01-09T03:00:20Z","endDate":"2026-01-09T03:00:00Z"},
                    null],
                    "therapyStatusEvents":[{"eventType":"maskOn","date":"soon"},{"eventType":"maskOff","date":"2026-01-09T06:00:00Z"}]}""",
            ),
        ).single()
        assertEquals(
            listOf(
                BreathingEvent("", time("2026-01-09T02:00:00Z"), null, null),
                BreathingEvent("hypopnea", time("2026-01-09T03:00:20Z"), null, null),
                BreathingEvent("rera", null, null, null),
            ),
            events.breathing,
        )
        assertEquals(listOf(MachineEvent("maskOff", time("2026-01-09T06:00:00Z"))), events.machine)
    }

    @Test
    fun `a night without use has nothing in it, and a night without events has an empty list of them`() {
        val (unused, quiet) = MyAirAnswers.timelines(
            timelines(
                """{"date":"2026-01-07","ahi":null,"totalUsageHours":null,"totalSecondsInApnea":null,"respiratoryEvents":null,"therapyStatusEvents":null}""",
                """{"date":"2026-01-08","ahi":0,"totalUsageHours":7,"totalSecondsInApnea":0,"respiratoryEvents":[],"therapyStatusEvents":[]}""",
            ),
        )
        assertEquals(CpapNight(LocalDate.of(2026, 1, 7)), unused)
        assertEquals(CpapNight(LocalDate.of(2026, 1, 8), usageMinutes = 420, ahi = 0.0, apneaSeconds = 0, breathing = emptyList(), machine = emptyList()), quiet)
    }

    @Test
    fun `a number that can't be one is missing`() {
        val odd = """{"startDate":"2026-01-08","totalUsage":"412.0","ahi":-1,"apneaIndex":true,"hypopneaIndex":"many","leakPercentile":null,"sleepScore":180,"maskPairCount":1.5}"""
        assertEquals(listOf(CpapNight(LocalDate.of(2026, 1, 8), usageMinutes = 412)), MyAirAnswers.records(records(odd)))
        assertNull(MyAirAnswers.records(records("""{"startDate":"2026-01-08","totalUsage":9000}""")).single().usageMinutes)
    }

    @Test
    fun `a night without a date is left out`() {
        assertEquals(emptyList(), MyAirAnswers.records(records("""{"startDate":"8/1/2026","totalUsage":412}""", """{"totalUsage":412}""", "null")))
    }

    @Test
    fun `the CPAP says its name and when it last sent a night`() {
        val answer = wrapped(""""fgDevices":[{"localizedName":"AirSense 11 AutoSet","lastSleepDataReportTime":"2026-01-09T10:41:07.000Z"}]""")
        assertEquals(CpapMachine("AirSense 11 AutoSet", time("2026-01-09T07:41:07-03:00")), MyAirAnswers.machine(answer))
        assertNull(MyAirAnswers.machine(wrapped(""""fgDevices":[]""")))
    }

    // --- when there is no night in the answer ---

    private fun error(info: String) = """{"data":{"getPatientWrapper":null},"errors":[{"path":["getPatientWrapper"],"data":null,"errorInfo":{$info},"message":"x"}]}"""

    private fun fault(text: String) = assertFailsWith<MyAirException> { MyAirAnswers.records(text) }.let { it.fault to it.until }

    @Test
    fun `an answer without nights says what is in the way`() {
        assertEquals(MyAirFault.STALE to null, fault(error(""""errorType":"unauthorized","errorCode":"tokenExpired"""")))
        assertEquals(MyAirFault.UNFINISHED to null, fault(error(""""errorType":"badRequest","errorCode":"onboardingFlowInProgress"""")))
        assertEquals(MyAirFault.UNFINISHED to null, fault(error(""""errorType":"badRequest","errorCode":"equipmentNotAssigned"""")))
        assertEquals(MyAirFault.DOWN to null, fault(error(""""errorType":"serviceUnavailable","errorCode":"x"""")))
        assertEquals(MyAirFault.DOWN to 1_766_620_800L, fault(error(""""errorType":"serviceUnavailable","additionalInfo":{"serverOutage":{"startTime":1766610000,"endTime":1766620800}}""")))
        assertEquals(MyAirFault.UNREADABLE to null, fault(error(""""errorType":"badRequest","errorCode":"invalidHeaders"""")))
    }

    @Test
    fun `a server that doesn't know the two newest fields is asked again without them`() {
        fun undefined(field: String) = """{"path":null,"locations":[],"message":"Validation error of type FieldUndefined: Field '$field' in type 'SleepRecord' is undefined","errorType":"ValidationError"}"""
        assertEquals(MyAirFault.NEW_FIELDS to null, fault("""{"data":null,"errors":[${undefined("apneaIndex")},${undefined("hypopneaIndex")}]}"""))
        assertEquals(MyAirFault.UNREADABLE to null, fault("""{"data":null,"errors":[${undefined("apneaIndex")},${undefined("ahi")}]}"""))
    }

    @Test
    fun `an answer without nights is known by its own words, and by nothing that could be about the person`() {
        fun word(text: String) = assertFailsWith<MyAirException> { MyAirAnswers.records(text) }.word
        assertEquals("unauthorized tokenExpired", word(error(""""errorType":"unauthorized","errorCode":"tokenExpired"""")))
        assertEquals("badRequest", word(error(""""errorType":"badRequest"""")))
        assertEquals("UnauthorizedException", word("""{"errors":[{"errorType":"UnauthorizedException","message":"You are not authorized to make this call."}]}"""))
        val undefined = "Validation error of type FieldUndefined: Field 'ahi' in type 'SleepRecord' is undefined @ 'getPatientWrapper/sleepRecords/items/ahi'"
        assertEquals("ValidationError ahi", word("""{"data":null,"errors":[{"message":"$undefined","errorType":"ValidationError"}]}"""))
        assertNull(word(error(""""errorType":"Maria didn't sleep","errorCode":"maria@example.com"""")))
        for (text in listOf("<html>Forbidden</html>", """{"data":null}""", """{"errors":["maria"]}""", """{"errors":[{"message":"Field 'maria'"}]}""")) assertNull(word(text), text)
    }

    @Test
    fun `an answer whose patient is missing means that the sign-in no longer holds`() {
        assertEquals(MyAirFault.STALE to null, fault("""{"data":{"getPatientWrapper":null}}"""))
        assertEquals(MyAirFault.STALE to null, fault("""{"data":null}"""))
    }

    @Test
    fun `what isn't an answer of myAir is one that can't be read`() {
        for (text in listOf("", "<html>Forbidden</html>", "[]", """{"errors":["x"]}""", wrapped(""""sleepRecords":"soon""""), wrapped(""""sleepRecords":{"items":7}"""))) {
            assertEquals(MyAirFault.UNREADABLE to null, fault(text), text)
        }
        assertEquals(MyAirFault.UNREADABLE, assertFailsWith<MyAirException> { MyAirAnswers.timelines(wrapped(""""dailyTherapyData":{}""")) }.fault)
        assertEquals(emptyList(), MyAirAnswers.timelines(wrapped(""""dailyTherapyData":null""")))
    }
}
