package club.touchtech.openmemeband.protocol.fit

import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrackFilesTest {
    @Test
    fun `the way between two segments isn't part of the distance`() {
        fun p(lat: Double, minute: Int) = """<trkpt lat="$lat" lon="-46.0"><time>2026-12-01T10:%02d:00Z</time></trkpt>""".format(minute)
        fun distance(vararg segments: String) =
            TrackFiles.parse("<gpx><trk>${segments.joinToString("") { "<trkseg>$it</trkseg>" }}</trk></gpx>".toByteArray()).single().distanceM!!
        // 1.1 km, a ride of 11 km with the recording stopped, 1.1 km more.
        val split = distance(p(-23.00, 0) + p(-23.01, 10), p(-23.11, 30) + p(-23.12, 40))
        assertEquals(2224, split)
        assertEquals(13_343, distance(p(-23.00, 0) + p(-23.01, 10) + p(-23.11, 30) + p(-23.12, 40)))
    }

    private val start = 1_790_000_000L

    private fun fit(): ByteArray = FitActivity.encode(
        FitActivity.Summary(start, start + 600, -10_800, sport = 1, timerSeconds = 580, distanceM = 1500.0, kcal = 120, avgHr = 140, maxHr = 160, ascentM = 12, descentM = 9),
        (0..600 step 60).map {
            FitActivity.Point(start + it, -23.5 + it / 100_000.0, -46.6, 760.0, 130 + it / 60, it * 2.5, 2.5, 80)
        },
    )

    @Test
    fun `a FIT file the app writes reads back the same`() {
        val a = TrackFiles.parse(fit()).single()
        assertEquals(TrackSport.RUN, a.sport)
        assertEquals(start to start + 600, a.start to a.end)
        assertEquals(-10_800, a.zoneOffsetSeconds)
        assertEquals(listOf(580, 1500, 120, 140, 160, 12, 9), listOf(a.movingSeconds, a.distanceM, a.kcal, a.avgHr, a.maxHr, a.ascentM, a.descentM))
        assertEquals(11, a.points.size)
        val p = a.points[1]
        assertTrue(abs(p.lat!! - (-23.4994)) < 1e-6 && abs(p.lon!! + 46.6) < 1e-6)
        assertEquals(131, p.heartRate)
        assertEquals(760.0, p.altitudeM)
        assertEquals(2.5, p.speedMs)
        assertTrue(a.hasRoute)
    }

    @Test
    fun `steps a minute survive the strides a FIT file counts on foot`() {
        fun cadences(sport: Int, vararg cadence: Int) = TrackFiles.parse(
            FitActivity.encode(FitActivity.Summary(start, start + 60, 0, sport), cadence.mapIndexed { i, c -> FitActivity.Point(start + i, cadence = c) }),
        ).single().points.map { it.cadence }
        assertEquals(listOf<Int?>(170, 171, 0), cadences(1, 170, 171, 0))
        assertEquals(listOf<Int?>(85, 90), cadences(2, 85, 90))
    }

    @Test
    fun `a distance no one covers is left out`() {
        val far = FitActivity.encode(FitActivity.Summary(start, start + 600, 0, sport = 2, distanceM = 9_000_000.0), listOf(FitActivity.Point(start)))
        assertNull(TrackFiles.parse(far).single().distanceM)
    }

    @Test
    fun `gzip is opened and damage is noticed`() {
        val zipped = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(fit()) } }.toByteArray()
        assertEquals(1, TrackFiles.parse(zipped).size)
        val broken = fit().also { it[40] = (it[40] + 1).toByte() }
        assertEquals(TrackFileException.Reason.DAMAGED, assertFailsWith<TrackFileException> { TrackFiles.parse(broken) }.reason)
        assertEquals(TrackFileException.Reason.DAMAGED, assertFailsWith<TrackFileException> { TrackFiles.parse(fit().copyOf(60)) }.reason)
    }

    @Test
    fun `cadence on foot counts one foot, unless no foot goes that fast`() {
        fun cadence(sport: String, vararg values: Int) = TrackFiles.parse(
            """<gpx><trk><type>$sport</type><trkseg>${
                values.mapIndexed { i, c -> """<trkpt lat="1.0" lon="2.0"><time>2026-09-21T10:00:0${i}Z</time><extensions><cad>$c</cad></extensions></trkpt>""" }.joinToString("")
            }</trkseg></trk></gpx>""".toByteArray(),
        ).single().points.map { it.cadence }
        assertEquals(listOf<Int?>(160, 170), cadence("running", 80, 85))
        assertEquals(listOf<Int?>(120, 170), cadence("running", 120, 170))
        assertEquals(listOf<Int?>(80, 85), cadence("cycling", 80, 85))
    }

    @Test
    fun `GPX tracks with extensions`() {
        val gpx = """<?xml version="1.0"?><gpx xmlns="http://www.topografix.com/GPX/1/1" xmlns:x="urn:x">
            <metadata><time>2026-09-21T00:00:00Z</time></metadata>
            <trk><name>Morning</name><type>cycling</type><trkseg>
            <trkpt lat="10.0" lon="20.0"><ele>5</ele><time>2026-09-21T10:00:00Z</time><extensions><x:TrackPointExtension><x:hr>100</x:hr><x:cad>70</x:cad></x:TrackPointExtension></extensions></trkpt>
            <trkpt lat="10.01" lon="20.0"><time>2026-09-21T07:05:00-03:00</time><extensions><x:hr>120</x:hr></extensions></trkpt>
            </trkseg></trk></gpx>"""
        val a = TrackFiles.parse(gpx.toByteArray()).single()
        assertEquals(TrackSport.RIDE, a.sport)
        assertEquals(300, a.end - a.start)
        assertEquals(listOf(100, 120), a.points.map { it.heartRate })
        assertEquals(70, a.points.first().cadence)
        assertEquals(110 to 120, a.avgHr to a.maxHr)
        assertTrue(a.distanceM!! in 1105..1119)
        assertNull(a.zoneOffsetSeconds)
    }

    @Test
    fun `TCX laps add up`() {
        fun lap(at: String, s: Int, m: Int, hr: Int) = """<Lap StartTime="$at"><TotalTimeSeconds>$s</TotalTimeSeconds><DistanceMeters>$m</DistanceMeters>
            <Calories>50</Calories><AverageHeartRateBpm><Value>$hr</Value></AverageHeartRateBpm><MaximumHeartRateBpm><Value>${hr + 20}</Value></MaximumHeartRateBpm>
            <Track><Trackpoint><Time>$at</Time><Position><LatitudeDegrees>1.5</LatitudeDegrees><LongitudeDegrees>2.5</LongitudeDegrees></Position>
            <DistanceMeters>3</DistanceMeters><HeartRateBpm><Value>$hr</Value></HeartRateBpm></Trackpoint></Track></Lap>"""
        val tcx = """<TrainingCenterDatabase xmlns="http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2"><Activities><Activity Sport="Running">
            <Id>x</Id>${lap("2026-09-21T10:00:00Z", 300, 1000, 120)}${lap("2026-09-21T10:05:00Z", 100, 400, 160)}</Activity></Activities></TrainingCenterDatabase>"""
        val a = TrackFiles.parse(tcx.toByteArray()).single()
        assertEquals(TrackSport.RUN, a.sport)
        assertEquals(400, a.end - a.start)
        assertEquals(listOf(400, 1400, 100, 130, 180), listOf(a.movingSeconds, a.distanceM, a.kcal, a.avgHr, a.maxHr))
        assertEquals(1.5, a.points.first().lat)
    }

    @Test
    fun `other files are refused with a reason`() {
        fun reason(text: String) = assertFailsWith<TrackFileException> { TrackFiles.parse(text.toByteArray()) }.reason
        assertEquals(TrackFileException.Reason.UNKNOWN_FORMAT, reason("hello"))
        assertEquals(TrackFileException.Reason.UNKNOWN_FORMAT, reason("<html><body/></html>"))
        assertEquals(TrackFileException.Reason.UNKNOWN_FORMAT, reason("<!DOCTYPE gpx [<!ENTITY a SYSTEM \"file:///etc/passwd\">]><gpx>&a;</gpx>"))
        assertEquals(TrackFileException.Reason.DAMAGED, reason("<gpx><trk>"))
        assertEquals(TrackFileException.Reason.NO_TIMES, reason("<gpx><trk><trkseg><trkpt lat=\"1\" lon=\"2\"/></trkseg></trk></gpx>"))
    }

    @Test
    fun `activity names carry no data in logs`() {
        assertEquals("TrackActivity(RUN, 11 points)", TrackFiles.parse(fit()).single().toString())
    }
}
