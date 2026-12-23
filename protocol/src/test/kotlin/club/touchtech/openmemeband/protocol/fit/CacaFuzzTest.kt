package club.touchtech.openmemeband.protocol.fit

import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.DailyDetailsParser
import club.touchtech.openmemeband.protocol.activity.DailySummaryParser
import club.touchtech.openmemeband.protocol.activity.ManualSamplesParser
import club.touchtech.openmemeband.protocol.activity.SleepParsers
import club.touchtech.openmemeband.protocol.activity.WorkoutParsers
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessExport
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CacaFuzzTest {
    private val start = 1_795_300_000L
    private fun fit() = FitActivity.encode(
        FitActivity.Summary(start, start + 600, 0, sport = 1, timerSeconds = 590, distanceM = 1500.0, kcal = 90, avgHr = 130, maxHr = 150),
        List(60) { FitActivity.Point(start + it, 28.0 + it / 1e4, 77.0, 216.0, 120, it * 3.0, 3.0, 160) },
    )
    private fun fixCrc(b: ByteArray): ByteArray {
        val n = b.size - 2
        val c = FitWriter.crc(b, 0, n)
        b[n] = c.toByte(); b[n + 1] = (c shr 8).toByte()
        return b
    }

    @Test fun fitFuzz() {
        val r = Random(7); val bad = HashMap<String, Int>(); val insane = HashMap<String, Int>()
        repeat(60_000) {
            val b = fit()
            repeat(1 + r.nextInt(6)) { b[12 + r.nextInt(b.size - 14)] = r.nextInt().toByte() }
            try {
                TrackFiles.parse(fixCrc(b)).forEach { a ->
                    if (a.end < a.start) insane.merge("end<start", 1, Int::plus)
                    if (a.points.any { p -> (p.lat != null && p.lat!! !in -90.0..90.0) || (p.lon != null && p.lon!! !in -180.0..180.0) }) insane.merge("latlon", 1, Int::plus)
                    if ((a.distanceM ?: 0) > 5_000_000) insane.merge("dist", 1, Int::plus)
                    if (a.end - a.start > 7 * 86400) insane.merge("longa", 1, Int::plus)
                }
            } catch (_: TrackFileException) {
            } catch (e: Throwable) { bad.merge(e.javaClass.simpleName + "@" + e.stackTrace.firstOrNull { "openmemeband" in it.className }, 1, Int::plus) }
        }
        println("FIT exceptions: $bad insane: $insane")
        assertEquals(emptyMap<String, Int>(), bad)
    }

    @Test fun xmlFuzz() {
        val gpx = """<?xml version="1.0"?><gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1"><trk><type>9</type><trkseg>""" +
            (0 until 20).joinToString("") { """<trkpt lat="1.0$it" lon="2.0"><ele>5</ele><time>2026-01-01T00:00:${"%02d".format(it)}Z</time><extensions><hr>12$it</hr><cad>85</cad></extensions></trkpt>""" } + "</trkseg></trk></gpx>"
        val tokens = listOf("NaN", "Infinity", "-1", "1e400", "99999999999999999999", "", "abc", "2026-13-99T00:00:00Z", "+1000000000-12-31T23:59:59Z", "0", "<", "&#0;", "2026-01-01T00:00:00")
        val r = Random(3); val bad = HashMap<String, Int>(); val odd = HashMap<String, Int>()
        repeat(60_000) {
            var s = gpx
            repeat(1 + r.nextInt(3)) {
                val a = r.nextInt(100, s.length - 5); val e = minOf(s.length, a + r.nextInt(1, 12))
                s = if (r.nextBoolean()) s.substring(0, a) + tokens[r.nextInt(tokens.size)] + s.substring(e)
                else { val nums = Regex("[0-9][0-9.T:Z-]*").findAll(s, 60).toList(); val m = nums[r.nextInt(nums.size)]; s.replaceRange(m.range, tokens[r.nextInt(tokens.size)]) }
            }
            try {
                TrackFiles.parse(s.toByteArray()).forEach { a ->
                    if (a.end < a.start) odd.merge("end<start", 1, Int::plus)
                    if (a.points.any { p -> p.lat?.let { !it.isFinite() || it !in -90.0..90.0 } == true || p.lon?.let { !it.isFinite() || it !in -180.0..180.0 } == true }) odd.merge("latlon", 1, Int::plus)
                    if (a.points.any { p -> p.altitudeM?.isFinite() == false }) odd.merge("alt", 1, Int::plus)
                    if (a.end - a.start > 7 * 86400) odd.merge("longa", 1, Int::plus)
                    if (a.points.any { p -> (p.heartRate ?: 60) !in 20..250 }) odd.merge("hr", 1, Int::plus)
                }
            } catch (_: TrackFileException) {
            } catch (e: Throwable) { bad.merge(e.javaClass.simpleName + "@" + e.stackTrace.firstOrNull { "openmemeband" in it.className }, 1, Int::plus) }
        }
        println("XML exceptions: $bad odd: $odd")
        assertEquals(emptyMap<String, Int>(), bad)
    }

    @Test fun miFitnessFuzz() {
        val line = "123,abc,%s,%d,\"{\"\"steps\"\":%s,\"\"bpm\"\":%s,\"\"time\"\":%s,\"\"bedtime\"\":%s,\"\"wake_up_time\"\":%s,\"\"items\"\":[{\"\"start_time\"\":%s,\"\"end_time\"\":%s,\"\"state\"\":3}],\"\"start_time\"\":%s,\"\"end_time\"\":%s,\"\"duration\"\":%s,\"\"sid\"\":\"\"x\"\"}\",0"
        val keys = listOf("steps", "heart_rate", "sleep", "watch_night_sleep", "spo2", "stress", "calories", "resting_heart_rate", "outdoor_running", "single_heart_rate", "watch_daytime_sleep")
        val vals = listOf("1", "-1", "null", "\"\"x\"\"", "1795300000", "1795290000", "99999999999", "1e999", "{}", "[]", "true", "0.5")
        val r = Random(5); val bad = HashMap<String, Int>()
        repeat(40_000) {
            val v = Array(10) { vals[r.nextInt(vals.size)] }
            var row = String.format(line, keys[r.nextInt(keys.size)], 1_795_300_000L, *v)
            if (r.nextInt(4) == 0) row = row.substring(0, r.nextInt(1, row.length))
            MiFitnessExport.Table.entries.forEach { t ->
                try { MiFitnessExport.read(t, ("uid,sid,key,time,value,updatetime\n$row\n").byteInputStream(), 1_795_400_000L, MiFitnessExport.Stats()) {} }
                catch (e: Throwable) { bad.merge("$t " + e.javaClass.simpleName + "@" + e.stackTrace.firstOrNull { "openmemeband" in it.className }, 1, Int::plus) }
            }
        }
        println("MIFIT exceptions: $bad")
        assertEquals(emptyMap<String, Int>(), bad)
    }

    @Test fun incomingFuzz() {
        val r = Random(9); val bad = HashMap<String, Int>()
        repeat(300_000) {
            val b = r.nextBytes(r.nextInt(0, 60))
            try { Incoming.parse(r.nextInt(0, 30), r.nextInt(0, 60), b) } catch (e: Throwable) { bad.merge(e.javaClass.simpleName, 1, Int::plus) }
        }
        println("INCOMING exceptions: $bad"); assertEquals(emptyMap<String, Int>(), bad)
    }

    /** Leitores de arquivos da pulseira: só interessa laço sem fim ou memória, pois HealthIngest engole exceções. */
    @Test fun bandFilesFuzz() {
        val r = Random(11); val kinds = HashMap<String, Int>(); var slow = 0L
        repeat(150_000) {
            val b = r.nextBytes(r.nextInt(12, 600))
            val f = ActivityFile.parse(b); val t = System.nanoTime()
            listOf({ DailyDetailsParser.parse(f) }, { DailySummaryParser.parse(f) }, { ManualSamplesParser.parse(f) }, { SleepParsers.parse(f) }, { SleepParsers.rrIntervals(f) }, { SleepParsers.breathing(f) },
                { WorkoutParsers.summary(f) }, { WorkoutParsers.details(f) }, { WorkoutParsers.gps(f) }).forEach { p ->
                try { p() } catch (e: Throwable) { kinds.merge(e.javaClass.simpleName + "@" + e.stackTrace.firstOrNull { "openmemeband" in it.className && "Reader" !in it.className }?.let { it.fileName + ":" + it.lineNumber }, 1, Int::plus) }
            }
            slow = maxOf(slow, System.nanoTime() - t)
        }
        println("BANDFILES exceptions (engolidas pelo ingest): $kinds; pior tempo ${slow / 1_000_000} ms")
    }

    /** FIT: em corrida, record.cadence é em passadas (strides)/min; 160 passos/min = 80. */
    @Test fun fitRunCadence() {
        val a = TrackFiles.parse(fit()).single()
        println("FIT lido de volta: cadência ${a.points.first().cadence}, esporte ${a.sport}")
    }
}
