package club.touchtech.openmemeband.health

import java.net.UnknownHostException
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentSkipListMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * ResMed's myAir for a test: the sign-in, the code by email and the questions about the nights, with one account that nobody has. It answers as
 * docs/myair-api.md of resmed_myair_sensors and Okta's documentation (developer.okta.com/docs/reference/api/authn, read on 2026-12-24) say that
 * the real one does, and what the app gets wrong it refuses as they say. The real one was never seen with an account.
 */
internal class PretendMyAir(private val now: () -> Instant = Instant::now) : Interceptor {
    @Volatile var email = "pessoa@example.com"
    @Volatile var password = "S3nha\"com\\aspas é ç"

    /** With no internet nobody answers. */
    @Volatile var offline = false

    /** It lets nobody in before they type the code that it sends to their email. */
    @Volatile var wantsCode = false

    /** What the sign-in says of the account instead of letting it in, such as LOCKED_OUT. */
    @Volatile var standing: String? = null

    /** What it answers to everything about the sign-in, such as 429. */
    @Volatile var signInStatus: Int? = null

    /** With what it refuses every question about the nights, such as 403, and no word of why. */
    @Volatile var questionStatus: Int? = null

    /** The errorInfo it answers to every question about the nights. */
    @Volatile var fault: String? = null

    /** What it answers to every question for a timeline, when it isn't the timeline. */
    @Volatile var timelineFault: String? = null

    /** Whether its record of a night has the two newest fields. */
    @Volatile var knowsIndexes = true

    /** Where it says that the questions are to be sent. */
    @Volatile var graph = "https://graphql.prd.hyperdrive.myair.resmed.com/graphql"
    @Volatile var factor = "emfTest123"

    /** What it answers to the browser's part of the sign-in, when it isn't a code. */
    @Volatile var authorizeError: String? = null

    /** The mark it gives back in place of the one it was given. */
    @Volatile var authorizeState: String? = null
    @Volatile var country: String? = "BR"

    /** Runs as a request comes in, on the thread that waits for the answer. */
    @Volatile var onAsked: (Request) -> Unit = {}

    /** One pause or other event: myAir's word, when it began, and how long it was. */
    class Event(val kind: String, val start: Instant, val seconds: Long)

    class Night(
        val minutes: Int,
        val events: List<Event>,
        /** When the mask went on and came off, each time. */
        val mask: List<Pair<Instant, Instant>>,
        val ahi: Double,
        val leak: Double = 4.8,
        val score: Int = 96,
    )

    /** Its nights, by the evening each began. */
    val nights = ConcurrentSkipListMap<LocalDate, Night>()

    /** The codes it sent by email, oldest first. */
    val mailed = CopyOnWriteArrayList<String>()

    /** What it was asked, in short, oldest first: the step of the sign-in, or the question and its days. */
    val asked = CopyOnWriteArrayList<String>()

    /** Every token it gave out. */
    val tokensGiven = CopyOnWriteArrayList<String>()

    /** How many emails and passwords it was given. */
    val tries get() = asked.count { it == "authn" }

    /** When the CPAP last sent it a night. */
    @Volatile var sent: Instant? = null

    val http: OkHttpClient = OkHttpClient.Builder().followRedirects(false).addInterceptor(this).build()

    private val count = AtomicInteger()
    private val devices = ConcurrentHashMap.newKeySet<String>()
    /** The sign-ins that wait for a code, and the code each waits for: none until it is sent. */
    private val states = ConcurrentHashMap<String, String>()
    private val sessionTokens = ConcurrentHashMap.newKeySet<String>()
    private val challenges = ConcurrentHashMap<String, String>()
    private val tokens = ConcurrentHashMap<String, Instant>()

    /** From now on no sign-in made before holds. */
    fun forgetSignIns() = tokens.clear()

    /** From now on it doesn't know the phones that a code was typed on. */
    fun forgetPhones() = devices.clear()

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        onAsked(request)
        if (offline) throw UnknownHostException(request.url.host)
        val url = request.url
        check(url.isHttps) { "asked without encryption: ${url.host}" }
        return when {
            url.host == "static.myair-prd.dht.live" -> metadata(request)
            url.host == IDENTITY && signInStatus != null -> answer(request, """{"errorCode":"E0000047"}""", signInStatus!!)
            url.host == IDENTITY && url.encodedPath == "$OAUTH/authorize" -> authorize(request)
            url.host == IDENTITY && url.encodedPath == "$OAUTH/token" -> token(request)
            url.host == IDENTITY && url.encodedPath == "/api/v1/authn" -> signIn(request)
            url.host == IDENTITY && url.encodedPath == "/api/v1/authn/factors/$factor/verify" -> verify(request)
            url == graph.toHttpUrl() -> question(request)
            else -> throw AssertionError("asked a stranger: ${url.host}${url.encodedPath}")
        }
    }

    private fun metadata(request: Request): Response {
        asked += "metadata"
        return answer(request, JSONObject().put("instanceInfo", JSONObject().put("appSyncUrl", graph).put("appSyncApiKey", KEY)).toString())
    }

    private fun signIn(request: Request): Response {
        asked += "authn"
        val said = json(request)
        val standing = standing
        return when {
            said.getString("username") != email || said.getString("password") != password ->
                answer(request, """{"errorCode":"E0000004","errorSummary":"Authentication failed","errorCauses":[]}""", 401)
            standing != null -> answer(request, """{"status":"$standing"}""")
            wantsCode && cookies(request)["DT"] !in devices -> {
                val state = "state${count.incrementAndGet()}"
                states[state] = ""
                val factors = JSONArray().put(JSONObject().put("id", "smsOther").put("factorType", "sms")).put(JSONObject().put("id", factor).put("factorType", "email"))
                answer(request, JSONObject().put("status", "MFA_REQUIRED").put("stateToken", state).put("_embedded", JSONObject().put("factors", factors)).toString())
            }
            else -> letIn(request)
        }
    }

    private fun letIn(request: Request): Response {
        val token = "session${count.incrementAndGet()}".also(sessionTokens::add).also(tokensGiven::add)
        return answer(request, """{"status":"SUCCESS","sessionToken":"$token"}""")
    }

    private fun verify(request: Request): Response {
        val said = json(request)
        val state = said.getString("stateToken")
        if (state !in states.keys) return answer(request, """{"errorCode":"E0000011","errorSummary":"Invalid token provided"}""", 401)
        val typed = said.getString("passCode")
        if (typed.isEmpty()) {
            asked += "send code"
            val code = "%06d".format(100_000 + count.incrementAndGet()).also(mailed::add)
            states[state] = code
            return answer(request, """{"status":"MFA_CHALLENGE","stateToken":"$state"}""")
        }
        asked += "check code"
        if (typed != states[state]) return answer(request, """{"errorCode":"E0000068","errorSummary":"Invalid Passcode/Answer"}""", 403)
        states.remove(state)
        if (request.url.queryParameter("rememberDevice") == "true") cookies(request)["DT"]?.let(devices::add)
        return letIn(request)
    }

    private fun authorize(request: Request): Response {
        val q = request.url
        if (q.querySize == 0) {
            asked += "device"
            // As the real one answered on 2026-12-24: the mark of the phone, and the marks of a sign-in taken back.
            return answer(
                request, "<html>Bad request</html>", 400, "Set-Cookie" to "sid=\"\";Version=1;Path=/;Max-Age=0", "Set-Cookie" to "JSESSIONID=x; Path=/; Secure; HttpOnly",
                "Set-Cookie" to "DT=dev${count.incrementAndGet()};Version=1;Path=/;Max-Age=63072000;Secure;HttpOnly",
            )
        }
        asked += "authorize"
        val wrong = q.queryParameter("client_id") != CLIENT || q.queryParameter("redirect_uri") != HOME || q.queryParameter("response_type") != "code" ||
            q.queryParameter("code_challenge_method") != "S256" || q.queryParameter("response_mode") != "fragment" || q.queryParameter("prompt") != "none" ||
            q.queryParameter("scope") != "openid profile email" || q.queryParameter("state").isNullOrEmpty()
        if (wrong) return answer(request, "<html>Bad request</html>", 400)
        val error = authorizeError ?: "login_required".takeIf { !sessionTokens.remove(q.queryParameter("sessionToken")) }
        val state = authorizeState ?: q.queryParameter("state")
        if (error != null) return answer(request, "", 302, "Location" to "$HOME#error=$error&error_description=no&state=$state")
        val code = "code${count.incrementAndGet()}"
        challenges[code] = q.queryParameter("code_challenge")!!
        return answer(request, "", 302, "Location" to "$HOME#code=$code&state=$state", "Set-Cookie" to "sid=sid1; Path=/; Secure; HttpOnly")
    }

    private fun token(request: Request): Response {
        asked += "token"
        val form = "https://x/?${body(request)}".toHttpUrl()
        val verifier = form.queryParameter("code_verifier").orEmpty()
        val challenge = challenges.remove(form.queryParameter("code").orEmpty())
        val right = form.queryParameter("client_id") == CLIENT && form.queryParameter("redirect_uri") == HOME && form.queryParameter("grant_type") == "authorization_code" &&
            verifier.matches(Regex("[A-Za-z0-9._~-]{43,128}")) && challenge == base64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray())) &&
            request.body?.contentType()?.subtype == "x-www-form-urlencoded"
        if (!right) return answer(request, """{"error":"invalid_grant","error_description":"PKCE verification failed."}""", 400)
        val token = "access${count.incrementAndGet()}".also { tokens[it] = now().plusSeconds(3_600) }.also(tokensGiven::add)
        val claims = JSONObject().put("sub", "x").apply { country?.let { put("myAirCountryId", it) } }
        val id = listOf("""{"alg":"RS256"}""", claims.toString(), "signature").joinToString(".") { base64(it.toByteArray()) }
        return answer(request, JSONObject().put("token_type", "Bearer").put("expires_in", 3_600).put("access_token", token).put("id_token", id).toString())
    }

    private fun question(request: Request): Response {
        val said = json(request)
        val query = said.getString("query")
        val name = said.getString("operationName")
        check(Regex("query $name\\b").containsMatchIn(query)) { "the question isn't called $name" }
        val days = when (name) {
            "GetDailyTherapyData" -> listOf("startDate", "endDate").map { said.getJSONObject("variables").getString(it) }
            "GetPatientSleepRecords" -> listOf("startMonth", "endMonth").map { Regex("$it: \"([^\"]*)\"").find(query)!!.groupValues[1] }
            else -> emptyList()
        }.map(LocalDate::parse)
        asked += (listOf(name) + days).joinToString(" ")
        fun error(info: String) = answer(request, """{"data":{"getPatientWrapper":null},"errors":[{"path":["getPatientWrapper"],"data":null,"errorInfo":$info,"message":"x"}]}""")
        questionStatus?.let { return answer(request, "<html>Request blocked</html>", it) }
        val token = request.header("Authorization").orEmpty().removePrefix("Bearer ")
        if (request.header("x-api-key") != KEY) return answer(request, """{"errors":[{"errorType":"UnauthorizedException","message":"You are not authorized to make this call."}]}""", 401)
        if (tokens[token]?.isAfter(now()) != true) return error("""{"errorType":"unauthorized","errorCode":"tokenExpired"}""")
        if (HEADERS.any { request.header(it).isNullOrEmpty() } || request.header("rmdproduct") != "myAir" || request.header("rmdcountry") != country) {
            return error("""{"errorType":"badRequest","errorCode":"invalidHeaders"}""")
        }
        fault?.let { return error(it) }
        val inside = when (name) {
            "GetDailyTherapyData" -> {
                timelineFault?.let { return answer(request, it) }
                """"dailyTherapyData":[${timelines(days[0], days[1])}]"""
            }
            "GetPatientSleepRecords" -> {
                val unknown = listOf("apneaIndex", "hypopneaIndex").filter { !knowsIndexes && it in query }
                if (unknown.isNotEmpty()) {
                    return answer(request, unknown.joinToString(",", """{"data":null,"errors":[""", "]}") {
                        """{"path":null,"locations":[],"message":"Validation error of type FieldUndefined: Field '$it' in type 'SleepRecord' is undefined","errorType":"ValidationError"}"""
                    }, 400)
                }
                """"sleepRecords":{"items":[${records(days[0], days[1])}]}"""
            }
            "getPatientWrapper" -> """"fgDevices":[{"localizedName":"AirSense 11 AutoSet","lastSleepDataReportTime":${sent?.let { "\"$it\"" }}}]"""
            else -> throw AssertionError("asked for $name")
        }
        return answer(request, """{"data":{"getPatientWrapper":{$inside}}}""")
    }

    /** One for each day of the calendar, all empty but the date for the nights without use. */
    private fun timelines(from: LocalDate, to: LocalDate) = (0..ChronoUnit.DAYS.between(from, to)).joinToString(",") { i ->
        val evening = from.plusDays(i)
        val night = nights[evening]
        if (night == null) {
            """{"date":"$evening","ahi":null,"totalUsageHours":null,"totalSecondsInApnea":null,"respiratoryEvents":null,"therapyStatusEvents":null}"""
        } else {
            val events = night.events.joinToString(",") { event ->
                val end = event.start.plusSeconds(event.seconds)
                """{"eventType":"${event.kind}","startDate":"${event.start.atOffset(ZoneOffset.ofHours(-3))}","endDate":"$end","durationSeconds":${event.seconds}}"""
            }
            val mask = night.mask.joinToString(",") { (on, off) -> """{"eventType":"maskOn","date":"$on"},{"eventType":"maskOff","date":"$off"}""" }
            """{"date":"$evening","ahi":${night.ahi},"totalUsageHours":${night.minutes / 60.0},"totalSecondsInApnea":${night.events.sumOf { it.seconds }},"respiratoryEvents":[$events],"therapyStatusEvents":[$mask]}"""
        }
    }

    private fun records(from: LocalDate, to: LocalDate) = nights.subMap(from, true, to, true).entries.joinToString(",") { (evening, night) ->
        val indexes = if (knowsIndexes) """"apneaIndex":0.4,"hypopneaIndex":${night.ahi - 0.4},""" else ""
        """{"startDate":"$evening","totalUsage":${night.minutes},"sleepScore":${night.score},"usageScore":70,"ahiScore":5,"maskScore":5,"leakScore":16,"ahi":${night.ahi},
            $indexes"maskPairCount":${night.mask.size},"leakPercentile":${night.leak}}"""
    }

    private fun answer(request: Request, body: String, code: Int = 200, vararg headers: Pair<String, String>) = Response.Builder().request(request)
        .protocol(Protocol.HTTP_2).code(code).message("").apply { headers.forEach { (name, value) -> addHeader(name, value) } }
        .body(body.toResponseBody("application/json".toMediaType())).build()

    private fun body(request: Request) = okio.Buffer().also { request.body!!.writeTo(it) }.readUtf8()

    private fun json(request: Request): JSONObject {
        check(request.body?.contentType()?.subtype == "json") { "not sent as JSON" }
        return JSONObject(body(request))
    }

    private fun cookies(request: Request) = request.header("Cookie").orEmpty().split("; ").filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }

    private fun base64(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    companion object {
        const val IDENTITY = "resmed-ext-1.okta.com"
        private const val OAUTH = "/oauth2/aus4ccsxvnidQgLmA297/v1"
        private const val CLIENT = "0oa4ccq1v413ypROi297"
        private const val HOME = "https://myair.resmed.com"
        const val KEY = "da2-test"
        private val HEADERS = listOf("rmdhandsetid", "rmdlanguage", "rmdhandsetmodel", "rmdhandsetosversion", "rmdproduct", "rmdappversion", "rmdhandsetplatform", "rmdcountry", "accept-language")
    }
}
