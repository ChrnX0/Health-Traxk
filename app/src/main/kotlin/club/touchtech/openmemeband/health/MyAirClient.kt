package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.diagnostics.LogBook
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

/**
 * [until]: when a maintenance ends, Unix seconds. [at], for whoever has to repair this, is the step that it went wrong on, with the status and the word
 * of the answer, such as "token 400 invalid_grant". It says nothing else of what was asked or answered, which has the password or the nights in it.
 */
internal class MyAirError(val trouble: MyAirTrouble, val until: Long? = null, val at: String? = null) : IOException(listOfNotNull(trouble, at).joinToString(" at "))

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
        if (device == null) send("device", cookies, Request.Builder().url(oauth("authorize")))
        val question = JSONObject().put("username", email).put("password", password)
        val answer = send("authn", cookies, Request.Builder().url(identity("api/v1/authn")).post(question.body()))
        return when (answer.status()) {
            "SUCCESS" -> SignIn.Done(session(answer, cookies))
            "MFA_REQUIRED" -> SignIn.Code(answer.text("stateToken"), factor(answer), cookies.device)
            "LOCKED_OUT" -> throw answer.error(MyAirTrouble.LOCKED)
            "PASSWORD_EXPIRED", "PASSWORD_RESET" -> throw answer.error(MyAirTrouble.NEW_PASSWORD)
            "MFA_ENROLL" -> throw answer.error(MyAirTrouble.UNFINISHED)
            else -> throw if (answer.code == 401) answer.error(MyAirTrouble.REFUSED) else answer.error()
        }
    }

    /** Has myAir send the code to the person's email. */
    fun sendCode(step: SignIn.Code) {
        val answer = verify(step, "", Cookies(step.device))
        if (answer.status() != "MFA_CHALLENGE") throw notTaken(answer)
    }

    /** Ends the sign-in with the [code] that came by email. */
    fun confirm(step: SignIn.Code, code: String): MyAirSession {
        val cookies = Cookies(step.device)
        val answer = verify(step, code.trim(), cookies)
        if (answer.status() != "SUCCESS") throw notTaken(answer)
        return session(answer, cookies)
    }

    private fun notTaken(answer: Answer) = if (answer.code in REFUSALS) answer.error(MyAirTrouble.WRONG_CODE) else answer.error()

    /** The nights with use that began on the evenings [from] to [to], oldest first. myAir answers up to 90 of them at a time. */
    fun nights(session: MyAirSession, from: LocalDate, to: LocalDate): List<CpapNight> {
        val summaries = ifReadable { summaries(session, from, to) }
        val timelines = ifReadable {
            ask(session, "GetDailyTherapyData", TIMELINES, JSONObject().put("startDate", "$from").put("endDate", "$to"), MyAirAnswers::timelines)
        }
        if (summaries == null && timelines == null) throw MyAirError(MyAirTrouble.UNREADABLE, at = "both questions")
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
        LogBook.w("myAir: one answer not read (${e.message})")
        null
    }

    private class NewFields : Exception()

    private fun <T> ask(session: MyAirSession, name: String, query: String, variables: JSONObject = JSONObject(), read: (String) -> T): T {
        val question = JSONObject().put("operationName", name).put("variables", variables).put("query", query)
        val request = Request.Builder().url(session.graph).post(question.body())
            .header("x-api-key", session.key).header("Authorization", "Bearer ${session.token}")
            .header("rmdhandsetid", handset).header("rmdcountry", session.country)
        BROWSER.forEach { (header, value) -> request.header(header, value) }
        val answer = send(name, null, request)
        return try {
            read(answer.body)
        } catch (e: MyAirException) {
            val trouble = when (e.fault) {
                MyAirFault.STALE -> MyAirTrouble.STALE
                MyAirFault.UNFINISHED -> MyAirTrouble.UNFINISHED
                MyAirFault.DOWN -> MyAirTrouble.DOWN
                MyAirFault.NEW_FIELDS -> throw NewFields()
                MyAirFault.UNREADABLE -> if (answer.code in REFUSALS) MyAirTrouble.STALE else answer.trouble
            }
            throw answer.error(trouble, e.until, e.word)
        }
    }

    /** From the word of Okta, who guards ResMed's door, to a sign-in: OAuth's authorization code, with its proof (PKCE). */
    private fun session(entered: Answer, cookies: Cookies): MyAirSession {
        val proof = random()
        val mark = random()
        val asked = oauth("authorize").newBuilder()
            .addQueryParameter("client_id", CLIENT).addQueryParameter("code_challenge", base64(MessageDigest.getInstance("SHA-256").digest(proof.encodeToByteArray())))
            .addQueryParameter("code_challenge_method", "S256").addQueryParameter("prompt", "none").addQueryParameter("redirect_uri", HOME)
            .addQueryParameter("response_mode", "fragment").addQueryParameter("response_type", "code").addQueryParameter("sessionToken", entered.text("sessionToken"))
            .addQueryParameter("scope", "openid profile email").addQueryParameter("state", mark).build()
        // What a browser would be sent to has the answer after its #, in the shape of a query.
        val answer = send("authorize", cookies, Request.Builder().url(asked))
        val result = answer.location?.toHttpUrlOrNull()?.encodedFragment?.let { "$HOME/?$it".toHttpUrlOrNull() } ?: throw answer.error()
        val error = MyAirAnswers.word(result.queryParameter("error"))
        // The terms and whatever else myAir asks of the person are theirs to read and accept, in myAir.
        if (error in WAITING) throw answer.error(MyAirTrouble.UNFINISHED, word = error)
        val code = result.queryParameter("code") ?: throw answer.error(word = error, why = "without a code")
        if (result.queryParameter("state") != mark) throw answer.error(why = "for another sign-in")
        val form = FormBody.Builder().add("client_id", CLIENT).add("redirect_uri", HOME).add("grant_type", "authorization_code")
            .add("code_verifier", proof).add("code", code).build()
        val tokens = send("token", cookies, Request.Builder().url(oauth("token")).post(form))
        val access = tokens.text("access_token")
        val lasts = (tokens.said?.get("expires_in") as? Double)?.toLong() ?: 0
        val (graph, key) = server()
        return MyAirSession(access, now().epochSecond + lasts, country(tokens), cookies.device, graph, key)
    }

    /** Where myAir takes its questions, and the key its page asks them with. Its page reads both from here too, and they change. */
    private fun server(): Pair<HttpUrl, String> {
        val answer = send("metadata", null, Request.Builder().url(PLACES))
        val info = answer.said?.get("instanceInfo") as? Map<*, *> ?: throw answer.error(why = "without instanceInfo")
        val graph = (info["appSyncUrl"] as? String)?.toHttpUrlOrNull()?.takeIf { url -> url.isHttps && RESMED.any { url.host.endsWith(it) } }
        return (graph ?: throw answer.error(why = "without appSyncUrl")) to (info["appSyncApiKey"] as? String ?: throw answer.error(why = "without appSyncApiKey"))
    }

    /** The account's country, out of the middle part of its token. */
    private fun country(tokens: Answer): String {
        val token = tokens.text("id_token")
        val claims = runCatching { Base64.getUrlDecoder().decode(token.split('.')[1]).decodeToString() }.getOrNull()?.let(Json::obj)
        return claims?.get("myAirCountryId") as? String ?: throw tokens.error(why = "without myAirCountryId")
    }

    /** Which of the account's second steps is the one by email. The address it brings isn't used: this one is put together here. */
    private fun factor(entered: Answer): String {
        val all = ((entered.said?.get("_embedded") as? Map<*, *>)?.get("factors") as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
        val id = (all.firstOrNull { it["factorType"] == "email" } ?: all.firstOrNull())?.get("id") as? String
        return id?.takeIf { it.matches(Regex("[A-Za-z0-9_-]+")) } ?: throw entered.error(why = "without a factor")
    }

    private fun verify(step: SignIn.Code, code: String, cookies: Cookies): Answer {
        val url = identity("api/v1/authn/factors/${step.factor}/verify").newBuilder().addQueryParameter("rememberDevice", "true").build()
        return send("code", cookies, Request.Builder().url(url).post(JSONObject().put("passCode", code).put("stateToken", step.state).body()))
    }

    /** What came back from a [step], whole. */
    private class Answer(val step: String, val code: Int, val body: String, val location: String?) {
        /** What it says, when it is JSON. */
        val said: Map<String, Any?>? by lazy { Json.obj(body) }

        /** How Okta says that the step went. */
        fun status() = said?.get("status")

        fun text(name: String): String = said?.get(name) as? String ?: throw error(why = "without $name")

        /** What went wrong, for an answer without what was asked for. */
        val trouble get() = if (code == 429 || code >= 500) MyAirTrouble.DOWN else MyAirTrouble.UNREADABLE

        private val word get() = MyAirAnswers.word(said?.let { it["errorCode"] ?: it["error"] ?: it["status"] })

        /** [word]: what the answer itself calls it. [why]: what is wrong with one that says that all went well. */
        fun error(trouble: MyAirTrouble = this.trouble, until: Long? = null, word: String? = this.word, why: String? = null) =
            MyAirError(trouble, until, listOfNotNull(listOfNotNull(step, code, word).joinToString(" "), why).joinToString())
    }

    /** The two marks that Okta keeps in a browser: of the phone and of the sign-in under way. */
    private class Cookies(var device: String?) {
        var visit: String? = null
        val header get() = listOfNotNull(device?.let { "DT=$it" }, visit?.let { "sid=$it" }).joinToString("; ")

        /** A mark that comes already over is one that Okta takes back, and a browser would no longer have it. */
        fun keep(all: List<Cookie>) = all.forEach {
            val value = if (it.expiresAt > System.currentTimeMillis()) it.value else null
            if (it.name.equals("DT", ignoreCase = true)) device = value
            if (it.name.equals("sid", ignoreCase = true)) visit = value
        }
    }

    private fun send(step: String, cookies: Cookies?, question: Request.Builder): Answer {
        question.header("Accept", "application/json")
        if (!cookies?.header.isNullOrEmpty()) question.header("Cookie", cookies.header)
        val request = question.build()
        try {
            http.newCall(request).execute().use { response ->
                cookies?.keep(Cookie.parseAll(request.url, response.headers))
                val source = response.body?.source()
                if (source?.request(MOST_BYTES + 1) == true) throw MyAirError(MyAirTrouble.UNREADABLE, at = "$step ${response.code}, too long")
                return Answer(step, response.code, source?.readUtf8().orEmpty(), response.header("Location"))
            }
        } catch (e: MyAirError) {
            throw e
        } catch (e: IOException) {
            throw MyAirError(MyAirTrouble.OFFLINE, at = "$step ${e.javaClass.simpleName}")
        }
    }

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
