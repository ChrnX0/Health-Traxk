package club.touchtech.openmemeband.protocol.airsense

import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is asked is written out as hms-cpap (MIT, see NOTICE) sends it, which a real machine answers. */
class AirSenseMessagesTest {
    private val from = "2026-10-01T15:00:00.000Z"

    @Test
    fun `a question is written with the version that the machine takes for it`() {
        assertEquals("""{"id":1,"jsonrpc":"2.0","method":"StartKeyExchange","params":{"clientPk":"AB12"}}""", AirSenseAsk.pair("AB12"))
        assertEquals("""{"id":1,"jsonrpc":"2.0","method":"ConfirmKeyExchange","params":{"clientConfirmation":"CD"}}""", AirSenseAsk.prove("CD"))
        assertEquals("""{"id":1,"jsonrpc":"2.0","method":"RequestSession","params":{"clientId":"client-0001"}}""", AirSenseAsk.visit("client-0001"))
        assertEquals("""{"id":1,"jsonrpc":"2.0","method":"CheckSessionIntegrity","params":{"response":"EF"}}""", AirSenseAsk.proveVisit("EF"))
        assertEquals("""{"id":2,"jsonrpc":"1.0","method":"Get","params":["SerialNumber","FGState"]}""", AirSenseAsk.state(2))
        assertEquals("""{"id":3,"jsonrpc":"1.0","method":"Get","params":["IdentificationProfiles"]}""", AirSenseAsk.about(3))
        assertEquals("""{"id":4,"jsonrpc":"1.0","method":"GetDateTime"}""", AirSenseAsk.time(4))
        assertEquals(
            """{"id":5,"jsonrpc":"1.0","method":"StartSpool","params":{"maxSpoolSize":65535,"spoolAddress":{"Summary":{"fromDateTime":"$from"}}}}""",
            AirSenseAsk.log(5, "Summary", from),
        )
        assertEquals("""{"id":6,"jsonrpc":"1.0","method":"PullSpoolFragments","params":{"maxFragmentSize":2808,"maxNotifications":0,"spoolId":7}}""", AirSenseAsk.pieces(6, 7))
    }

    /** It is a medical device. The app reads what it keeps, and nothing else. */
    @Test
    fun `nothing that the app asks for changes anything on the machine`() {
        val asked = listOf(
            AirSenseAsk.pair(""), AirSenseAsk.prove(""), AirSenseAsk.visit(""), AirSenseAsk.proveVisit(""),
            AirSenseAsk.state(2), AirSenseAsk.about(2), AirSenseAsk.time(2), AirSenseAsk.log(2, "Summary", from), AirSenseAsk.pieces(2, 1),
        ).map { Regex(""""method":"(\w+)"""").find(it)!!.groupValues[1] }
        assertEquals(
            setOf("StartKeyExchange", "ConfirmKeyExchange", "RequestSession", "CheckSessionIntegrity", "Get", "GetDateTime", "StartSpool", "PullSpoolFragments"),
            asked.toSet(),
        )
        // Whoever adds a question has to come by here.
        assertEquals(asked.size, AirSenseAsk::class.java.declaredMethods.count { java.lang.reflect.Modifier.isPublic(it.modifiers) })
    }

    // --- what it answers ---

    private fun answer(result: String, id: Int = 2) = assertIs<AirSenseSaid.Answer>(AirSenseSaid.of("""{"jsonrpc":"2.0","id":$id,"result":$result}"""))

    @Test
    fun `an answer says to which question it is`() {
        val said = answer("""{"spoolId":12}""", id = 9)
        assertEquals(9, said.id)
        assertEquals(12, said.spool)
        assertNull(answer("true").spool)
        assertNull(answer("""{"spoolId":-1}""").spool)
        assertNull(answer("""{"spoolId":0}""").spool)
    }

    @Test
    fun `the numbers of a pairing and of a visit are told`() {
        assertEquals("AB" to "CD", answer("""{"serverPk":"AB","salt":"CD"}""").exchange)
        assertNull(answer("""{"serverPk":"AB"}""").exchange)
        val paired = answer("""{"clientId":"client-0001","serverConfirmation":"EF","nonce":"22"}""")
        assertEquals("client-0001" to "EF", paired.paired)
        assertEquals("22", paired.drawn)
        assertNull(answer("""{"clientId":"client-0001","serverConfirmation":"EF"}""").drawn)
        assertNull(answer("""{"clientId":"","serverConfirmation":"EF"}""").paired)
        assertNull(answer("""{"clientId":"${"c".repeat(33)}","serverConfirmation":"EF"}""").paired)
        assertEquals("11" to "22", answer("""{"challenge":"11","nonce":"22"}""").challenge)
        assertTrue(answer("""{"confirmation":true}""").confirmed)
        for (no in listOf("""{"confirmation":false}""", """{"confirmation":"true"}""", "{}", "true")) assertEquals(false, answer(no).confirmed, no)
    }

    @Test
    fun `it says who it is and whether it is at work`() {
        val state = answer("""{"SerialNumber":"23000000001","FGState":"Standby"}""")
        assertEquals("23000000001", state.serial)
        assertEquals(false, state.treating)
        assertEquals(true, answer("""{"SerialNumber":"23000000001","FGState":"Therapy"}""").treating)
        // Not told isn't a no.
        assertNull(answer("""{"SerialNumber":"23000000001"}""").treating)
        val about = answer("""{"IdentificationProfiles":{"Product":{"SerialNumber":"23000000001","ProductName":"AirSense 11 AutoSet"},"Software":{"ApplicationIdentifier":"SW04600.17.8.6.0.26a4ea1c2"}}}""")
        assertEquals("AirSense 11 AutoSet", about.product)
        assertEquals("17.8.6.0", about.version)
        assertNull(answer("{}").version)
        assertNull(answer("""{"IdentificationProfiles":{"Software":{"ApplicationIdentifier":"another thing"}}}""").version)
        assertEquals(Instant.parse("2026-08-12T14:25:31Z"), answer("""{"dateTime":"2026-08-12T14:25:31.000Z"}""").time)
        assertNull(answer("""{"dateTime":"soon"}""").time)
    }

    @Test
    fun `a no says why, and keeps what it answered all the same`() {
        val no = assertIs<AirSenseSaid.No>(AirSenseSaid.of("""{"jsonrpc":"2.0","id":2,"error":{"code":-11201,"message":"InvalidObject","data":{"SerialNumber":"23000000001","InvalidObjects":["FGState"]}}}"""))
        assertEquals(2, no.id)
        assertEquals(-11201, no.code)
        assertEquals("InvalidObject", no.why)
        assertEquals("23000000001", no.known?.serial)
        val refused = assertIs<AirSenseSaid.No>(AirSenseSaid.of("""{"jsonrpc":"2.0","id":1,"error":{"code":-11005,"message":"VerificationFailure"}}"""))
        assertTrue(refused.unknown)
        assertNull(refused.known)
        // A name that this app gives to a refusal goes into the log, so it is one word and nothing else.
        assertEquals("?", assertIs<AirSenseSaid.No>(AirSenseSaid.of("""{"id":1,"error":{"code":-1,"message":"key AB12 of client-0001"}}""")).why)
        assertEquals(0, assertIs<AirSenseSaid.No>(AirSenseSaid.of("""{"id":1,"error":"broken"}""")).code)
    }

    @Test
    fun `what it says by itself, or what can't be read, is no answer`() {
        for (text in listOf("not json", "", "[]", "7", """{"id":2}""", """{"jsonrpc":"2.0","method":"HeartBeat"}""", """{"id":2,"method":"Get","result":{}}""", """{"id":"2","result":{}}""", """{"method":"StreamData","params":{"streamId":1}}""", """{"method":"SpoolFragment"}""")) {
            assertNull(AirSenseSaid.of(text), text)
        }
    }

    // --- a log, piece by piece ---

    private val content = Random(9).nextBytes(5_000)

    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

    private fun piece(place: Int, bytes: ByteArray?, status: String, more: String = "", spool: Int = 7): AirSenseSaid.Piece {
        val data = bytes?.let { ""","data":"${Base64.getEncoder().encodeToString(it)}"""" }.orEmpty()
        return assertIs(AirSenseSaid.of("""{"jsonrpc":"2.0","method":"SpoolFragment","params":{"spoolId":$spool,"seq":$place$data,"status":"$status"$more}}"""))
    }

    private fun round() = AirSenseRound("Summary", 7)

    private fun assertLost(why: String, round: AirSenseRound) {
        assertEquals(AirSenseRound.State.LOST, round.state)
        assertEquals(why, round.reason)
    }

    @Test
    fun `a log comes together from its pieces`() {
        val round = round()
        assertEquals(AirSenseRound.State.COMING, round.state)
        round.add(piece(0, content.copyOf(2_808), "SPOOL_INCOMPLETE"))
        assertEquals(AirSenseRound.State.COMING, round.state)
        round.add(piece(1, content.copyOfRange(2_808, 5_000), "SPOOL_COMPLETE_NO_MORE_DATA", ""","spoolHash":"${hash(content)}""""))
        assertEquals(AirSenseRound.State.WHOLE, round.state)
        assertContentEquals(content, round.bytes)
        assertNull(round.next)
    }

    @Test
    fun `where the log goes on is said with the last piece, or with the answer`() {
        val on = ""","nextSpoolAddress":{"Summary":{"fromDateTime":"$from"}}"""
        assertEquals(from, round().apply { add(piece(0, content, "SPOOL_COMPLETE_MORE_DATA_PENDING", on)) }.next)
        val told = round()
        told.answered(answer("""{"spoolId":7,"nextSpoolAddress":{"Summary":{"fromDateTime":"$from"}}}"""))
        assertNull(told.next)
        told.add(piece(0, content, "SPOOL_COMPLETE_MORE_DATA_PENDING"))
        assertEquals(from, told.next)
        // The pieces don't wait for the answer to be here.
        val late = round().apply { add(piece(0, content, "SPOOL_COMPLETE_MORE_DATA_PENDING")) }
        late.answered(answer("""{"nextSpoolAddress":{"Summary":{"fromDateTime":"$from"}}}"""))
        assertEquals(from, late.next)
        // Of another log, or when it says that this was all, there is nothing to go on with.
        assertNull(round().apply { add(piece(0, content, "SPOOL_COMPLETE_MORE_DATA_PENDING", on.replace("Summary", "Other"))) }.next)
        assertNull(round().apply { add(piece(0, content, "SPOOL_COMPLETE_NO_MORE_DATA", on)) }.next)
    }

    @Test
    fun `a log with nothing in it is whole too`() {
        for (nothing in listOf(piece(0, null, "ERROR_DATA_UNAVAILABLE"), piece(0, null, "SPOOL_COMPLETE_NO_MORE_DATA"), piece(0, ByteArray(0), "SPOOL_COMPLETE", ""","spoolHash":"${hash(ByteArray(0))}""""))) {
            val round = round().apply { add(nothing) }
            assertEquals(AirSenseRound.State.WHOLE, round.state)
            assertEquals(0, round.bytes.size)
        }
    }

    @Test
    fun `a piece that is missing loses the round`() {
        val round = round()
        round.add(piece(0, content, "SPOOL_INCOMPLETE"))
        round.add(piece(2, content, "SPOOL_COMPLETE_NO_MORE_DATA"))
        assertLost("piece 1 of Summary didn't come", round)
        assertEquals(0, round.bytes.size)
        // Whatever comes after it changes nothing.
        round.add(piece(1, content, "SPOOL_COMPLETE_NO_MORE_DATA"))
        assertEquals(AirSenseRound.State.LOST, round.state)
    }

    @Test
    fun `a round that isn't what the machine sent is lost`() {
        assertLost("Summary isn't what it was", round().apply { add(piece(0, content, "SPOOL_COMPLETE_NO_MORE_DATA", ""","spoolHash":"${hash(ByteArray(1))}"""")) })
        val broken = assertIs<AirSenseSaid.Piece>(AirSenseSaid.of("""{"method":"SpoolFragment","params":{"spoolId":7,"seq":0,"data":"!!not base64!!","status":"SPOOL_INCOMPLETE"}}"""))
        assertLost("piece 0 of Summary can't be read", round().apply { add(broken) })
        assertLost("Summary ended with SPOOL_ERROR", round().apply { add(piece(0, content, "SPOOL_ERROR")) })
    }

    @Test
    fun `the hash may be written in either case`() {
        val round = round().apply { add(piece(0, content, "SPOOL_COMPLETE_NO_MORE_DATA", ""","spoolHash":"${hash(content).uppercase()}"""")) }
        assertEquals(AirSenseRound.State.WHOLE, round.state)
    }

    /** Taken for all that there was, a night would lack its end without anyone being told. */
    @Test
    fun `a round that is whole may still have to be told where the log goes on`() {
        val round = round()
        assertFalse(round.unfinished)
        round.add(piece(0, content, "SPOOL_COMPLETE_MORE_DATA_PENDING"))
        assertTrue(round.unfinished)
        round.answered(answer("""{"nextSpoolAddress":{"Summary":{"fromDateTime":"$from"}}}"""))
        assertFalse(round.unfinished)
        assertFalse(round().apply { add(piece(0, content, "SPOOL_COMPLETE_NO_MORE_DATA")) }.unfinished)
    }

    /** They may be left over from a round that was given up. */
    @Test
    fun `pieces of another round are passed over`() {
        val round = round()
        round.add(piece(5, content, "SPOOL_COMPLETE_NO_MORE_DATA", spool = 6))
        assertEquals(AirSenseRound.State.COMING, round.state)
        round.add(piece(0, content, "SPOOL_COMPLETE_NO_MORE_DATA"))
        assertContentEquals(content, round.bytes)
    }

    @Test
    fun `a machine that never ends fills no memory`() {
        val round = round()
        var place = 0
        while (round.state == AirSenseRound.State.COMING && place < 1_000) round.add(piece(place++, content, "SPOOL_INCOMPLETE"))
        assertLost("Summary is longer than what was asked for", round)
        assertTrue(place < 40)
    }
}
