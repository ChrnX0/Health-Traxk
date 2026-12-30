package club.touchtech.openmemeband.protocol.activity

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NightRecordingTest {
    /** 23:40 of 23 December 2026, 3 hours west of UTC. */
    private val start = 1_798_080_000L
    private val startMs = start * 1000
    private val awake = start + 7 * 3600

    private fun content(build: ByteArrayOutputStream.() -> Unit) = ByteArrayOutputStream().apply(build).toByteArray()
    private fun recording(build: ByteArrayOutputStream.() -> Unit): NightRecording =
        assertNotNull(NightRecording.parse(studyFile(recordingId(start), content(build))))

    /** A recording with no heart rate, then [packets]. */
    private fun recordingOf(packets: ByteArrayOutputStream.() -> Unit) = recording { recordingHead(true, start, awake); packets() }

    private val version = hexBytes("02 00 00 01")

    @Test
    fun `the head says whether it is finished and when the sleep was`() {
        val whole = studyFile(recordingId(start), content { recordingHead(true, start, awake) })
        assertEquals(RecordingHead(finished = true, asleep = start, awake = awake), RecordingHead.of(whole.raw))
        val soFar = studyFile(recordingId(start), content { recordingHead(false, start, 0) })
        assertEquals(RecordingHead(finished = false, asleep = start, awake = null), RecordingHead.of(soFar.raw))
    }

    @Test
    fun `files of another study, another part or another version are not read`() {
        val content = content { recordingHead(true, start, awake) }
        val id = recordingId(start)
        for (other in listOf(id.copy(type = 3), id.copy(part = 2), id.copy(version = 2))) {
            assertNull(RecordingHead.of(studyFile(other, content).raw))
            assertNull(NightRecording.parse(studyFile(other, content)))
        }
    }

    @Test
    fun `heart rate comes once a minute, without the minutes that have none`() {
        val r = recording { recordingHead(true, start, awake, heart = listOf(61, 0, 59, 255), slept = 24_000) }
        assertEquals(SleepReadingSeries(60, listOf(SleepReading(start, 61), SleepReading(start + 120, 59))), r.heartRate)
        assertEquals(24_000, r.secondsAsleep)
    }

    @Test
    fun `no heart rate and no sleep count are unknown, not zero`() {
        val r = recording { recordingHead(true, start, awake) }
        assertNull(r.heartRate)
        assertNull(r.secondsAsleep)
        assertTrue(r.whole)
    }

    @Test
    fun `marks say when the band took the person for asleep`() {
        val r = recordingOf {
            recordingPacket(0x65, startMs, version)
            recordingPacket(4, startMs)
            recordingPacket(5, startMs + 60_000)
            recordingPacket(1, startMs + 120_500)
            recordingPacket(2, startMs + 900_000)
        }
        assertEquals(
            listOf(
                RecordingMark(startMs, RecordingMark.Kind.MAYBE_ASLEEP),
                RecordingMark(startMs + 60_000, RecordingMark.Kind.NOT_ASLEEP),
                RecordingMark(startMs + 120_500, RecordingMark.Kind.ASLEEP),
                RecordingMark(startMs + 900_000, RecordingMark.Kind.AWAKE),
            ),
            r.marks,
        )
    }

    @Test
    fun `the lists that share the rows are read each on its own`() {
        val r = recordingOf {
            recordingPacket(0x65, startMs, version)
            recordingPacket(
                0, startMs + 8_000,
                recordingBlock(
                    green = listOf(GreenRow(20, rise = 6, height = 300), GreenRow(25, rise = 7, height = 310)),
                    red = listOf(DeepRow(22, height = 1000, swing = 500, level = 40_000)),
                    infrared = listOf(DeepRow(21, height = 2, swing = 3, level = 4), DeepRow(24, 5, 6, 7), DeepRow(26, 8, 9, 65_535)),
                    wrist = listOf(90 to 12, 180 to 255),
                ),
            )
        }
        assertEquals(listOf(RecordedBeat(20, 20, height = 300, rise = 6), RecordedBeat(45, 25, height = 310, rise = 7)), r.green)
        assertEquals(listOf(RecordedBeat(22, 22, height = 1000, swing = 500, level = 40_000)), r.red)
        assertEquals(
            listOf(
                RecordedBeat(21, 21, height = 2, swing = 3, level = 4),
                RecordedBeat(45, 24, height = 5, swing = 6, level = 7),
                RecordedBeat(71, 26, height = 8, swing = 9, level = 65_535),
            ),
            r.infrared,
        )
        assertEquals(600, r.wrist.size)
        assertEquals(listOf(WristSecond(0, 90, 12), WristSecond(25, 180, 255), WristSecond(50, 0, 0)), r.wrist.take(3))
    }

    @Test
    fun `the count of readings goes on from one block to the next`() {
        // The last beats of a block come out only with the next one: the first beat of block 1 fell before its first second.
        val r = recordingOf {
            recordingPacket(0x65, startMs, version)
            recordingPacket(0, startMs + 8_000, recordingBlock(green = List(590) { GreenRow(25, 5, 100) }, wrist = List(600) { 10 to 1 }))
            recordingPacket(3, startMs + 8_000, ByteArray(22))
            recordingPacket(0, startMs + 608_000, recordingBlock(green = List(3) { GreenRow(25, 5, 100) }, wrist = List(600) { 20 to 2 }))
        }
        assertEquals(593, r.green.size)
        assertEquals(14_775, r.green[590].reading)
        assertEquals(1200, r.wrist.size)
        assertEquals(WristSecond(15_000, 20, 2), r.wrist[600])
    }

    @Test
    fun `an empty block is ten minutes too`() {
        val r = recordingOf {
            recordingPacket(0x65, startMs, version)
            recordingPacket(0, 0)
            recordingPacket(3, 0, ByteArray(22))
            recordingPacket(0, startMs + 608_000, recordingBlock(wrist = listOf(30 to 3)))
        }
        assertEquals(WristSecond(15_000, 30, 3), r.wrist.first())
        assertEquals(30_000, r.readings)
    }

    @Test
    fun `a block with more beats than seconds has no more than its 600 seconds`() {
        val r = recordingOf {
            recordingPacket(0x65, startMs, version)
            recordingPacket(0, startMs + 5_000, recordingBlock(green = List(1_000) { GreenRow(15, 5, 100) }, wrist = List(600) { 10 to 1 }))
        }
        assertEquals(1_000, r.green.size)
        assertEquals(600, r.wrist.size)
        assertEquals(WristSecond(14_975, 10, 1), r.wrist.last())
    }

    @Test
    fun `255 readings without a beat are not a beat, and the one that ends a hole has no measures`() {
        val r = recordingOf {
            recordingPacket(0x65, startMs, version)
            recordingPacket(
                0, startMs,
                recordingBlock(
                    green = listOf(GreenRow(25, 5, 100), GreenRow(255), GreenRow(255), GreenRow(40), GreenRow(255, 9, 90)),
                    red = listOf(DeepRow(255), DeepRow(1), DeepRow(30, 1, 2, 3)),
                ),
            )
        }
        assertEquals(
            listOf(RecordedBeat(25, 25, height = 100, rise = 5), RecordedBeat(575, 550, height = null), RecordedBeat(830, 255, height = 90, rise = 9)),
            r.green,
        )
        assertEquals(listOf(RecordedBeat(256, 256, height = null), RecordedBeat(286, 30, height = 1, swing = 2, level = 3)), r.red)
    }

    @Test
    fun `a beat that ends a hole of whole 255s is told by the one after it`() {
        // Its row looks like one more stretch without a beat. But a beat with measures never comes right after a hole, so there was one before it.
        val r = recordingOf {
            recordingPacket(0x65, startMs, version)
            recordingPacket(0, startMs, recordingBlock(green = listOf(GreenRow(25, 5, 100), GreenRow(255), GreenRow(255), GreenRow(30, 6, 110))))
        }
        assertEquals(listOf(RecordedBeat(25, 25, 100, 5), RecordedBeat(535, 510, null), RecordedBeat(565, 30, 110, 6)), r.green)
    }

    @Test
    fun `a hole goes on from one block to the next`() {
        val r = recordingOf {
            recordingPacket(0x65, startMs, version)
            recordingPacket(0, startMs, recordingBlock(green = listOf(GreenRow(25, 5, 100), GreenRow(255))))
            recordingPacket(0, startMs, recordingBlock(green = listOf(GreenRow(10), GreenRow(25, 5, 100))))
        }
        assertEquals(listOf(RecordedBeat(25, 25, 100, 5), RecordedBeat(290, 265, null), RecordedBeat(315, 25, 100, 5)), r.green)
    }

    @Test
    fun `tells for how much of the time each light had the pulse in sight`() {
        val r = recordingOf {
            recordingPacket(0x65, startMs, version)
            // The red light loses it for 5 of the 10 minutes, and for good 50 seconds later.
            val beat = DeepRow(25, 1, 2, 3)
            recordingPacket(0, startMs, recordingBlock(green = List(600) { GreenRow(25, 5, 100) }, red = List(100) { beat } + List(29) { DeepRow(255) } + DeepRow(105) + List(50) { beat }))
        }
        assertEquals(10, r.minutes)
        assertEquals(listOf(100, 25, 0), r.inSight())
        assertEquals(listOf(100, 0, 0), recordingOf { recordingPacket(0, startMs, recordingBlock(green = List(600) { GreenRow(26, 5, 100) })) }.inSight(), "more beats than fit in the time")
        assertNull(recordingOf { recordingPacket(0x65, startMs, version) }.inSight())
    }

    @Test
    fun `the pulse of a stretch is the green light's beats, each as beats a minute, without what no heart does`() {
        val r = recordingOf {
            recordingPacket(0x65, startMs, version)
            // A beat a second; one came far too early, as noise does.
            val intervals = listOf(25, 25, 25, 25, 25, 10, 25, 25, 25, 25, 25, 25)
            recordingPacket(0, startMs + 7_400, recordingBlock(green = intervals.map { GreenRow(it, rise = 6, height = 300) }))
        }
        // The block's time is that of its eighth beat, 7.4 s in, so beat n fell n seconds in, but for the early one and those after it.
        val pulse = r.pulse(startMs + 4_000, startMs + 7_400)
        assertEquals(listOf(startMs + 4_000, startMs + 5_000, startMs + 5_400, startMs + 6_400, startMs + 7_400), pulse.map { it.atMs })
        assertEquals(listOf(60, 60, 60, 60, 60), pulse.map { it.bpm })
        assertEquals(emptyList(), r.pulse(startMs + 3_600_000, startMs + 3_660_000))
    }

    @Test
    fun `a reading's time follows the times the band wrote along the way`() {
        val r = recordingOf {
            recordingPacket(0x65, startMs, version)
            // The 8th green beat of each block falls on readings 200 and 15,200. The band's clock and its readings drift apart.
            recordingPacket(0, startMs + 8_400, recordingBlock(green = List(600) { GreenRow(25, 5, 100) }))
            recordingPacket(0, startMs + 614_400, recordingBlock(green = List(9) { GreenRow(25, 5, 100) }))
        }
        assertEquals(startMs, r.timeOf(0))
        assertEquals(startMs + 4_200, r.timeOf(100))
        assertEquals(startMs + 8_400, r.timeOf(200))
        assertEquals(startMs + 311_400, r.timeOf(7_700))
        assertEquals(startMs + 614_400, r.timeOf(15_200))
        assertEquals(startMs + 615_400, r.timeOf(15_225), "after the last time, 40 ms a reading")
    }

    @Test
    fun `a block with fewer than eight green beats is timed by the last, and one with none by the others`() {
        val r = recordingOf {
            recordingPacket(0x65, startMs, version)
            recordingPacket(0, startMs + 5_000, recordingBlock(green = List(4) { GreenRow(25, 5, 100) }))
            recordingPacket(0, 0, recordingBlock(red = List(600) { DeepRow(25, 1, 2, 3) }))
        }
        assertEquals(startMs + 5_000, r.timeOf(100))
        assertEquals(startMs + 9_000, r.timeOf(200))
    }

    @Test
    fun `a time that goes back is not believed`() {
        val r = recordingOf {
            recordingPacket(0x65, startMs, version)
            recordingPacket(0, startMs + 8_000, recordingBlock(green = List(600) { GreenRow(25, 5, 100) }))
            recordingPacket(0, startMs + 7_000, recordingBlock(green = List(600) { GreenRow(25, 5, 100) }))
            recordingPacket(0, startMs + 1_208_000, recordingBlock(green = List(600) { GreenRow(25, 5, 100) }))
        }
        assertEquals(startMs + 608_000, r.timeOf(15_200))
    }

    @Test
    fun `without a time written anywhere there is none to give`() {
        val r = recordingOf { recordingPacket(0, 0, recordingBlock(green = listOf(GreenRow(25, 5, 100)))) }
        assertEquals(listOf(RecordedBeat(25, 25, 100, 5)), r.green)
        assertNull(r.timeOf(25))
        assertNull(recordingOf { }.timeOf(0))
    }

    @Test
    fun `when the count begins again, places and times go on after the blocks that came before`() {
        val later = startMs + 3_600_000
        val r = recordingOf {
            recordingPacket(0x65, startMs, version)
            recordingPacket(0, startMs + 8_000, recordingBlock(green = List(599) { GreenRow(25, 5, 100) }))
            recordingPacket(0x65, later, version)
            recordingPacket(0, later + 8_000, recordingBlock(green = listOf(GreenRow(30, 5, 100)), wrist = listOf(45 to 4)))
        }
        assertEquals(RecordedBeat(15_030, 30, 100, 5), r.green.last())
        assertEquals(WristSecond(15_000, 45, 4), r.wrist[600])
        assertEquals(startMs + 599_000, r.timeOf(14_975), "the hour in between isn't spread over the beats before it")
        assertEquals(later, r.timeOf(15_000))
    }

    @Test
    fun `a packet of a kind we don't know is stepped over`() {
        val r = recordingOf {
            recordingPacket(0x65, startMs, version)
            recordingPacket(0x40, startMs, ByteArray(300) { 7 })
            recordingPacket(1, startMs + 1_000)
        }
        assertEquals(listOf(RecordingMark(startMs + 1_000, RecordingMark.Kind.ASLEEP)), r.marks)
        assertTrue(r.whole)
    }

    @Test
    fun `bytes that belong to no packet are skipped, and make it known`() {
        val r = recordingOf {
            recordingPacket(0x65, startMs, version)
            write(hexBytes("FB FA 00 11 22"))
            recordingPacket(1, startMs + 1_000)
        }
        assertEquals(1, r.marks.size)
        assertFalse(r.whole)
    }

    private fun beats(count: Int, interval: Int) = List(count) { GreenRow(interval, 5, 100) }

    /** What a recording that begins at [from] says when it holds these [green] beats and this [heart] rate, one every so many [seconds] since [start]. */
    private fun compared(green: List<GreenRow>, heart: List<Int>, seconds: Int = 60, from: Long = startMs) = recording {
        recordingHead(true, start, awake, heart, seconds = seconds)
        recordingPacket(0x65, from, version)
        recordingPacket(0, from + green.take(8).sumOf { it.interval } * 40L, recordingBlock(green = green))
    }.againstHeartRate()

    @Test
    fun `the beats are held against the heart rate that the band wrote down by itself`() {
        // At 25 readings a second, a beat every 20 of them makes 75 a minute.
        assertEquals(listOf(0.0, 15.0, -45.0), compared(beats(225, 20), heart = listOf(75, 60, 120)))
        assertEquals(listOf(0.0), compared(beats(59, 25) + beats(76, 20), heart = listOf(75), from = startMs - 60_000), "slower a minute before the first")
        assertEquals(listOf(0.0, 0.0), compared(beats(37, 20) + beats(30, 25), heart = listOf(75, 60), seconds = 30))
    }

    @Test
    fun `a minute without both, or in which the light hardly saw the pulse, is not compared`() {
        assertEquals(listOf(0.0), compared(beats(80, 25), heart = List(10) { 60 }), "20 seconds of the second minute")
        assertEquals(listOf(0.0), compared(beats(120, 25), heart = listOf(60, 0)), "no heart rate in the second")
        // Two minutes in which the light sees nothing, and the beat that ends them.
        val hole = List(11) { GreenRow(255) } + GreenRow(195)
        assertEquals(listOf(0.0, 0.0), compared(beats(60, 25) + hole + beats(60, 25), heart = List(4) { 60 }))
        assertEquals(emptyList(), compared(beats(60, 25), heart = emptyList()))
        assertEquals(emptyList(), compared(beats(60, 20), heart = listOf(75), seconds = 0), "a damaged file")
    }

    @Test
    fun `a file cut anywhere is read up to there`() {
        val ends = ArrayList<Int>()
        val content = content {
            recordingHead(false, start, awake, heart = listOf(60, 61, 62), slept = 24_000); ends += size()
            recordingPacket(0x65, startMs, version); ends += size()
            recordingPacket(1, startMs + 500); ends += size()
            recordingPacket(0, startMs + 8_000, recordingBlock(green = List(600) { GreenRow(25, 5, 100) })); ends += size()
            recordingPacket(3, startMs + 8_000, ByteArray(22)); ends += size()
            recordingPacket(2, startMs + 700_000); ends += size()
        }
        for (size in 0..content.size) {
            val r = NightRecording.parse(studyFile(recordingId(start), content.copyOf(size)))
            assertEquals(size >= 10, r != null, "$size bytes")
            if (r == null) continue
            assertEquals(RecordingHead(false, start, awake), r.head)
            assertEquals(size in ends, r.whole, "$size bytes")
            assertEquals(if (size >= ends[3]) 600 else 0, r.green.size)
            assertEquals(listOf(ends[2], ends[5]).count { size >= it }, r.marks.size)
        }
    }

    @Test
    fun `damaged bytes never stop the reading`() {
        val random = kotlin.random.Random(7)
        val content = content {
            recordingHead(true, start, awake, heart = List(30) { 60 }, slept = 24_000)
            recordingPacket(0x65, startMs, version)
            recordingPacket(0, startMs + 8_000, recordingBlock(green = List(600) { GreenRow(25, 5, 100) }).copyOf(900))
            recordingPacket(3, startMs + 8_000, ByteArray(22))
        }
        repeat(20_000) {
            val damaged = content.clone()
            repeat(random.nextInt(1, 6)) { damaged[random.nextInt(damaged.size)] = random.nextInt().toByte() }
            val r = NightRecording.parse(studyFile(recordingId(start), damaged)) ?: return@repeat
            r.green.lastOrNull()?.let { r.timeOf(it.reading) }
            r.againstHeartRate()
        }
        for (odd in 1..41) recordingOf { recordingPacket(0, startMs, ByteArray(odd) { 1 }) }
    }
}
