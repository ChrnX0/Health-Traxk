package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.cpap.CpapMachine
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.protocol.cpap.MyAirAnswers
import club.touchtech.openmemeband.protocol.cpap.MyAirException
import club.touchtech.openmemeband.protocol.cpap.MyAirFault
import club.touchtech.openmemeband.protocol.cpap.joined
import club.touchtech.openmemeband.protocol.mifitness.Json
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.LocalDate
import java.util.Base64
import java.util.concurrent.TimeUnit
import okhttp3.Cookie
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/** What stands between the app and the nights of the CPAP. */
internal enum class MyAirTrouble(
    /** Asking again by itself gets nowhere, and with a wrong password it could lock the account: only the person moves it on. */
    val stops: Boolean = false,
) {
    /** No internet, or nobody answered. */
    OFFLINE,

    /** The server is out of order, closed for maintenance, or asks to wait. */
    DOWN,

    /** The email or the password is wrong. A locked account may say the same. */
    REFUSED(stops = true),
    LOCKED(stops = true),

    /** myAir wants another password before it lets anybody in. */
    NEW_PASSWORD(stops = true),

    /** myAir wants to send a code to the person's email. */
    CODE(stops = true),
    WRONG_CODE(stops = true),

    /** myAir waits for something only the person may do there: read and accept its terms, or add the CPAP. */
    UNFINISHED,

    /** The sign-in no longer holds. */
    STALE,

    /** Not an answer this version can read. */
    UNREADABLE,

    /** The phone couldn't seal the password, or lost the key it was sealed with. */
    NOT_KEPT(stops = true),

    /** The nights that are here came from another account. */
    ANOTHER(stops = true),

    /** They came, and the phone couldn't store them. */
    NOT_STORED,
}

/** [until]: when a maintenance ends, Unix seconds. Says nothing of what was asked or answered, which has the password or the nights in it. */
internal class MyAirError(val trouble: MyAirTrouble, val until: Long? = null) : IOException("myAir: $trouble")

/** A sign-in, good [until] that moment, Unix seconds. It is never written down; only the [device], myAir's mark for this phone, may be. */
internal class MyAirSession(val token: String, val until: Long, val country: String, val device: String?, val graph: HttpUrl, val key: String)

internal sealed interface SignIn {
    class Done(val session: MyAirSession) : SignIn

    /** The email and the password are right, and myAir wants a code that it sends by email once told to. */
    class Code(val state: String, val factor: String, val device: String?) : SignIn
}

/**
 * Talks to ResMed's myAir as its own web page does. ResMed publishes none of this: the steps and the questions come from resmed_myair_sensors
 * (MIT, see NOTICE), for the server of the Americas, which is Brazil's as well. It can stop working on any day.
 *
 * Every call waits for the network, and says what went wrong with a [MyAirError] and nothing else. [handset] is a number made up once for this
 * installation: myAir refuses a question without one.
 */
internal class MyAirClient(
    private val handset: String,
    private val http: OkHttpClient = internet,
    private val now: () -> Instant = Instant::now,
) {
    /** [device] is the mark that myAir gave this phone, if it did: without it, an account with codes asks for one every time. */
    fun signIn(email: String, password: String, device: String?): SignIn {
        val cookies = Cookies(device)
        // A question with nothing in it is refused, and the answer brings the mark.
        if (device == null) send(cookies, Request.Builder().url(oauth("authorize")))
        val answer = send(cookies, Request.Builder().url(identity("api/v1/authn")).post(JSONObject().put("username", email).put("password", password).body()))
        val said = Json.obj(answer.text)
        return when (said?.get("status")) {
            "SUCCESS" -> SignIn.Done(session(said, cookies))
            "MFA_REQUIRED" -> SignIn.Code(said.text("stateToken"), factor(said), cookies.device)
            "LOCKED_OUT" -> throw MyAirError(MyAirTrouble.LOCKED)
            "PASSWORD_EXPIRED", "PASSWORD_RESET" -> throw MyAirError(MyAirTrouble.NEW_PASSWORD)
            "MFA_ENROLL" -> throw MyAirError(MyAirTrouble.UNFINISHED)
            else -> throw MyAirError(if (answer.status == 401) MyAirTrouble.REFUSED else answer.trouble)
        }
    }

    /** Has myAir send the code to the person's email. */
    fun sendCode(step: SignIn.Code) {
        val answer = verify(step, "", Cookies(step.device))
        if (Json.obj(answer.text)?.get("status") != "MFA_CHALLENGE") throw MyAirError(if (answer.status in REFUSALS) MyAirTrouble.WRONG_CODE else answer.trouble)
    }

    /** Ends the sign-in with the [code] that came by email. */
    fun confirm(step: SignIn.Code, code: String): MyAirSession {
        val cookies = Cookies(step.device)
        val answer = verify(step, code.trim(), cookies)
        val said = Json.obj(answer.text)
        if (said?.get("status") != "SUCCESS") throw MyAirError(if (answer.status in REFUSALS) MyAirTrouble.WRONG_CODE else answer.trouble)
        return session(said, cookies)
    }

    /** The nights with use that began on the evenings [from] to [to], oldest first. myAir answers up to 90 of them at a time. */
    fun nights(session: MyAirSession, from: LocalDate, to: LocalDate): List<CpapNight> {
        val summaries = ifReadable { summaries(session, from, to) }
        val timelines = ifReadable {
            ask(session, "GetDailyTherapyData", TIMELINES, JSONObject().put("startDate", "$from").put("endDate", "$to"), MyAirAnswers::timelines)
        }
        if (summaries == null && timelines == null) throw MyAirError(MyAirTrouble.UNREADABLE)
        return summaries.orEmpty().joined(timelines.orEmpty())
    }

    /** The CPAP of the account, or null when it says nothing of one. */
    fun machine(session: MyAirSession): CpapMachine? = ask(session, "getPatientWrapper", MACHINE, read = MyAirAnswers::machine)

    private fun summaries(session: MyAirSession, from: LocalDate, to: LocalDate): List<CpapNight> {
        fun ask(fields: List<String>) = ask(session, "GetPatientSleepRecords", summaries(from, to, fields), read = MyAirAnswers::records)
        return try {
            ask(SUMMARY + MyAirAnswers.NEW_FIELDS)
        } catch (_: NewFields) {
            ask(SUMMARY)
        }
    }

    /** One of the two questions about the nights may change without the other. What they have in common, such as no internet, still stops both. */
    private fun <T> ifReadable(ask: () -> T): T? = try {
        ask()
    } catch (e: MyAirError) {
        if (e.trouble != MyAirTrouble.UNREADABLE) throw e
        null
    }

    private class NewFields : Exception()

    private fun <T> ask(session: MyAirSession, name: String, query: String, variables: JSONObject = JSONObject(), read: (String) -> T): T {
        val question = JSONObject().put("operationName", name).put("variables", variables).put("query", query)
        val request = Request.Builder().url(session.graph).post(question.body())
            .header("x-api-key", session.key).header("Authorization", "Bearer ${session.token}")
            .header("rmdhandsetid", handset).header("rmdcountry", session.country)
        BROWSER.forEach { (header, value) -> request.header(header, value) }
        val answer = send(null, request)
        return try {
            read(answer.text)
        } catch (e: MyAirException) {
            throw when (e.fault) {
                MyAirFault.STALE -> MyAirError(MyAirTrouble.STALE)
                MyAirFault.UNFINISHED -> MyAirError(MyAirTrouble.UNFINISHED)
                MyAirFault.DOWN -> MyAirError(MyAirTrouble.DOWN, e.until)
                MyAirFault.NEW_FIELDS -> NewFields()
                MyAirFault.UNREADABLE -> MyAirError(if (answer.status in REFUSALS) MyAirTrouble.STALE else answer.trouble)
            }
        }
    }

    /** From the word of Okta, who guards ResMed's door, to a sign-in: OAuth's authorization code, with its proof (PKCE). */
    private fun session(said: Map<String, Any?>, cookies: Cookies): MyAirSession {
        val proof = random()
        val mark = random()
        val asked = oauth("authorize").newBuilder()
            .addQueryParameter("client_id", CLIENT).addQueryParameter("code_challenge", base64(MessageDigest.getInstance("SHA-256").digest(proof.encodeToByteArray())))
            .addQueryParameter("code_challenge_method", "S256").addQueryParameter("prompt", "none").addQueryParameter("redirect_uri", HOME)
            .addQueryParameter("response_mode", "fragment").addQueryParameter("response_type", "code").addQueryParameter("sessionToken", said.text("sessionToken"))
            .addQueryParameter("scope", "openid profile email").addQueryParameter("state", mark).build()
        // What a browser would be sent to has the answer after its #, in the shape of a query.
        val answer = send(cookies, Request.Builder().url(asked))
        val result = answer.location?.toHttpUrlOrNull()?.encodedFragment?.let { "$HOME/?$it".toHttpUrlOrNull() } ?: throw MyAirError(answer.trouble)
        // The terms and whatever else myAir asks of the person are theirs to read and accept, in myAir.
        if (result.queryParameter("error") in WAITING) throw MyAirError(MyAirTrouble.UNFINISHED)
        val code = result.queryParameter("code")
        if (code == null || result.queryParameter("state") != mark) throw MyAirError(MyAirTrouble.UNREADABLE)
        val form = FormBody.Builder().add("client_id", CLIENT).add("redirect_uri", HOME).add("grant_type", "authorization_code")
            .add("code_verifier", proof).add("code", code).build()
        val told = send(cookies, Request.Builder().url(oauth("token")).post(form))
        val tokens = Json.obj(told.text)
        val access = tokens?.get("access_token") as? String ?: throw MyAirError(told.trouble)
        val lasts = (tokens["expires_in"] as? Double)?.toLong() ?: 0
        val (graph, key) = server()
        return MyAirSession(access, now().epochSecond + lasts, country(tokens.text("id_token")), cookies.device, graph, key)
    }

    /** Where myAir takes its questions, and the key its page asks them with. Its page reads both from here too, and they change. */
    private fun server(): Pair<HttpUrl, String> {
        val answer = send(null, Request.Builder().url(PLACES))
        val info = Json.obj(answer.text)?.get("instanceInfo") as? Map<*, *> ?: throw MyAirError(answer.trouble)
        val graph = (info["appSyncUrl"] as? String)?.toHttpUrlOrNull()?.takeIf { url -> url.isHttps && RESMED.any { url.host.endsWith(it) } }
        return (graph ?: throw MyAirError(MyAirTrouble.UNREADABLE)) to (info["appSyncApiKey"] as? String ?: throw MyAirError(MyAirTrouble.UNREADABLE))
    }

    /** The account's country, out of the middle part of its token. */
    private fun country(token: String): String {
        val claims = runCatching { Base64.getUrlDecoder().decode(token.split('.')[1]).decodeToString() }.getOrNull()?.let(Json::obj)
        return claims?.text("myAirCountryId") ?: throw MyAirError(MyAirTrouble.UNREADABLE)
    }

    /** Which of the account's second steps is the one by email. The address it brings isn't used: this one is put together here. */
    private fun factor(said: Map<String, Any?>): String {
        val all = ((said["_embedded"] as? Map<*, *>)?.get("factors") as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
        val id = (all.firstOrNull { it["factorType"] == "email" } ?: all.firstOrNull())?.get("id") as? String
        return id?.takeIf { it.matches(Regex("[A-Za-z0-9_-]+")) } ?: throw MyAirError(MyAirTrouble.UNREADABLE)
    }

    private fun verify(step: SignIn.Code, code: String, cookies: Cookies): Answer {
        val url = identity("api/v1/authn/factors/${step.factor}/verify").newBuilder().addQueryParameter("rememberDevice", "true").build()
        return send(cookies, Request.Builder().url(url).post(JSONObject().put("passCode", code).put("stateToken", step.state).body()))
    }

    /** What came back, whole. */
    private class Answer(val status: Int, val text: String, val location: String?) {
        /** What went wrong, for an answer without what was asked for. */
        val trouble get() = if (status == 429 || status >= 500) MyAirTrouble.DOWN else MyAirTrouble.UNREADABLE
    }

    /** The two marks that Okta keeps in a browser: of the phone and of the sign-in under way. */
    private class Cookies(var device: String?) {
        var visit: String? = null
        val header get() = listOfNotNull(device?.let { "DT=$it" }, visit?.let { "sid=$it" }).joinToString("; ")

        fun keep(all: List<Cookie>) = all.forEach {
            if (it.name.equals("DT", ignoreCase = true)) device = it.value
            if (it.name.equals("sid", ignoreCase = true)) visit = it.value
        }
    }

    private fun send(cookies: Cookies?, question: Request.Builder): Answer {
        question.header("Accept", "application/json")
        if (!cookies?.header.isNullOrEmpty()) question.header("Cookie", cookies.header)
        val request = question.build()
        try {
            http.newCall(request).execute().use { response ->
                cookies?.keep(Cookie.parseAll(request.url, response.headers))
                val source = response.body?.source()
                if (source?.request(MOST_BYTES + 1) == true) throw MyAirError(MyAirTrouble.UNREADABLE)
                return Answer(response.code, source?.readUtf8().orEmpty(), response.header("Location"))
            }
        } catch (e: MyAirError) {
            throw e
        } catch (_: IOException) {
            throw MyAirError(MyAirTrouble.OFFLINE)
        }
    }

    private fun Map<String, Any?>.text(name: String): String = this[name] as? String ?: throw MyAirError(MyAirTrouble.UNREADABLE)

    private fun JSONObject.body() = toString().toRequestBody(JSON)

    private fun random() = ByteArray(48).also(SecureRandom()::nextBytes).let(::base64)

    private fun base64(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    companion object {
        /** A minute for each question, all told. It follows no address by itself: where myAir sends a browser is part of the answer. */
        internal var internet: OkHttpClient = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .connectTimeout(20, TimeUnit.SECONDS).callTimeout(1, TimeUnit.MINUTES).build()

        /** 90 nights are some 140 KB. */
        private const val MOST_BYTES = 8L * 1024 * 1024
        private val JSON = "application/json".toMediaType()
        private val REFUSALS = setOf(401, 403)

        /** What stops a sign-in until the person does something in myAir. */
        private val WAITING = setOf("consent_required", "interaction_required", "access_denied")

        // myAir's page in the Americas: none of this is about a person, and it is the same for everybody.
        private const val HOME = "https://myair.resmed.com"
        private const val CLIENT = "0oa4ccq1v413ypROi297"
        private const val PLACES = "https://static.myair-prd.dht.live/v2/metadata.json?platform=Web&locale=en&product=myAir"
        private val RESMED = listOf(".resmed.com", ".dht.live")

        private fun identity(path: String) = "https://resmed-ext-1.okta.com/$path".toHttpUrl()
        private fun oauth(step: String) = identity("oauth2/aus4ccsxvnidQgLmA297/v1/$step")

        /** What myAir's page says of the browser. Without them every question is refused. */
        private val BROWSER = mapOf(
            "rmdlanguage" to "en", "rmdhandsetmodel" to "Chrome", "rmdhandsetosversion" to "127.0.6533.119", "rmdproduct" to "myAir",
            "rmdappversion" to "1.0.0", "rmdhandsetplatform" to "Web", "accept-language" to "en-US,en;q=0.9",
        )

        private val SUMMARY = listOf(
            "startDate", "totalUsage", "sleepScore", "usageScore", "ahiScore", "maskScore", "leakScore", "ahi", "maskPairCount", "leakPercentile",
        )

        private fun summaries(from: LocalDate, to: LocalDate, fields: List<String>) =
            """query GetPatientSleepRecords { getPatientWrapper { sleepRecords(startMonth: "$from", endMonth: "$to") { items { ${fields.joinToString(" ")} } } } }"""

        private const val TIMELINES = "query GetDailyTherapyData(\$startDate: AWSDate!, \$endDate: AWSDate!) { getPatientWrapper { " +
            "dailyTherapyData(startDate: \$startDate, endDate: \$endDate) { date ahi totalUsageHours totalSecondsInApnea " +
            "respiratoryEvents { startDate endDate durationSeconds eventType } therapyStatusEvents { date eventType } } } }"

        /** The serial number would come too, if asked for. Nothing here needs it. */
        private const val MACHINE = "query getPatientWrapper { getPatientWrapper { fgDevices { localizedName lastSleepDataReportTime } } }"
    }
}
