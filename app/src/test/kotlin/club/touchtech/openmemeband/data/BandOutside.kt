package club.touchtech.openmemeband.data

import club.touchtech.openmemeband.OpenMemeBandApp
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.time.LocalTime
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject

/**
 * The [SimulatedBand] out of the tests, for an app on a real Android (tools/phone/README.md). radio.py puts it on the emulator's Bluetooth and
 * brings here, to the first port, what the phone sends. On the second port whoever runs the emulator gives it orders, one a line.
 */
object BandOutside {
    private const val ADDRESS = "D4:F0:EA:10:BB:01"
    private val band = SimulatedBand(OpenMemeBandApp(), ADDRESS).outside()

    @JvmStatic
    fun main(ports: Array<String>) {
        val (radio, orders) = ports.map { ServerSocket(it.toInt(), 5, InetAddress.getLoopbackAddress()) }
        thread {
            while (true) orders.accept().let { who -> thread { runCatching { who.use(::obey) } } }
        }
        say("ready")
        while (true) radio.accept().use(::connection)
    }

    /** One connection, from the login to its end. */
    private fun connection(phone: Socket) {
        phone.tcpNoDelay = true
        val line = band.pickUp()
        say("the phone is here")
        val answers = thread {
            runCatching { line.fromBand.pass { bytes, n -> phone.getOutputStream().write(bytes, 0, n) } }
            runCatching { phone.close() }
        }
        runCatching { phone.getInputStream().pass { bytes, n -> line.toBand.write(bytes, 0, n) } }
        line.hangUp()
        answers.join(2_000)
        say("the phone is gone")
    }

    private fun java.io.InputStream.pass(to: (ByteArray, Int) -> Unit) {
        val bytes = ByteArray(32 * 1024)
        while (true) {
            val n = read(bytes)
            if (n < 0) return
            to(bytes, n)
        }
    }

    private fun obey(who: Socket) = who.getInputStream().bufferedReader().forEachLine { asked ->
        val answer = runCatching { order(asked.trim().split(' ')) }.getOrElse { "failed: $it" }
        who.getOutputStream().write("$answer\n".toByteArray())
    }

    private fun order(words: List<String>): String {
        fun number(i: Int) = words[i].toInt()

        /** In seconds, so many minutes ago. */
        fun ago(i: Int) = System.currentTimeMillis() / 1000 - 60L * number(i)
        when (words[0]) {
            "state" -> return state().toString()
            // since N: what the phone sent after the first N commands
            "since" -> return JSONArray(band.commands.drop(number(1))).toString()
            // counts STEPS KCAL PULSE HOURS_STANDING
            "counts" -> band.counters = SimulatedBand.Counters(number(1), number(2), number(3), number(4))
            // minutes BEGUN_MINUTES_AGO HOW_MANY STEPS KCAL METERS PULSE, all of them alike. Answers with the second in which they began.
            "minutes" -> return ago(1).also { begun ->
                repeat(number(2)) { band.memory.add(begun + 60L * it, BandMinute(number(3), number(4), number(5), number(6), energy = 60)) }
            }.toString()
            // night BEGUN_MINUTES_AGO STAGE:MINUTES... Answers likewise.
            "night" -> return ago(1).also { begun ->
                band.memory.sleep = listOf(BandSleep(begun, words.drop(2).map { it.split(':').let { (stage, minutes) -> stage.toInt() to minutes.toInt() } }))
            }.toString()
            "workout" -> band.startWorkout(number(1))
            "finish" -> band.finishWorkout()
            else -> return "no such order: ${words[0]}"
        }
        return "ok"
    }

    private fun state() = JSONObject().apply {
        put("connected", band.onLine)
        put("commands", band.commands.size)
        put("kinds", JSONArray(band.commands.distinct().sorted()))
        put("inVain", JSONArray(band.inVain.sorted()))
        put("unreadable", JSONArray(band.unreadable.sorted()))
        put("impossible", JSONArray(band.impossible.sorted()))
        put("notices", band.notices.size)
        put("apps", JSONArray(band.apps.map { "${it.id} ${it.version}" }))
        put("broke", band.failure?.stackTraceToString() ?: JSONObject.NULL)
    }

    private fun say(what: String) = println("${LocalTime.now()} $what")
}
