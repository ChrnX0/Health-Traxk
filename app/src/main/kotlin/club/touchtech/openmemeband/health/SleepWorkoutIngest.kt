package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityKind
import club.touchtech.openmemeband.protocol.activity.BreathingNight
import club.touchtech.openmemeband.protocol.activity.NightBreathing
import club.touchtech.openmemeband.protocol.activity.NightMotion
import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.protocol.activity.Parsed
import club.touchtech.openmemeband.protocol.activity.RrIntervals
import club.touchtech.openmemeband.protocol.activity.SleepParsers
import club.touchtech.openmemeband.protocol.activity.SleepSession
import club.touchtech.openmemeband.protocol.activity.WorkoutParsers
import club.touchtech.openmemeband.protocol.activity.WorkoutSpeed
import club.touchtech.openmemeband.protocol.activity.WorkoutSummary

internal object SleepIngest {
    fun ingest(store: HealthStore, file: ActivityFile): Parsed<*>? {
        val parsed = SleepParsers.parse(file) ?: return null
        parsed.value.forEach { s ->
            store.putSleep(
                HealthStore.Sleep(
                    start = s.start,
                    end = s.end,
                    tz = s.zoneOffsetSeconds,
                    deepMin = s.deepMin,
                    lightMin = s.lightMin,
                    remMin = s.remMin,
                    awakeMin = s.awakeMin,
                    score = s.score,
                    avgHr = s.avgHr,
                    avgSpo2 = s.avgSpo2,
                    nap = s.nap,
                    source = s.source,
                    inBed = s.inBed,
                ),
                s.segments.map { HealthStore.Stage(it.start, it.end, it.stage) },
                file.key,
            )
            if (s.nap) store.dropNightFigures(s.start, file.key)
        }
        store.putHrv(hrv(file, parsed.value), file.key)
        breathing(store, file, parsed.value)
        motion(store, file, parsed.value)
        return parsed
    }

    /**
     * The nightly HRV of each main sleep (not naps) of [file], from its RR intervals: a number, or that the heart varied less than the band can tell.
     * Logs counts only, never the value.
     */
    fun hrv(
        file: ActivityFile,
        sessions: List<SleepSession> = runCatching { SleepParsers.parse(file)?.value }.getOrNull().orEmpty(),
    ): List<HealthStore.Hrv> = buildList {
        fromBeats("HRV", file, sessions) { rr, s ->
            val night = NightlyHrv.compute(rr, s.start, s.end, s.segments)
            LogBook.i("HRV: night beats ${night.beats} of ${rr.size}, clean ${night.clean}; windows ${night.windows} used ${night.used}")
            if (night.rmssdMs == null && !night.tooSteady) false else add(HealthStore.Hrv(s.start, s.end, s.zoneOffsetSeconds, night.rmssdMs, night.windows, night.used))
        }
    }

    /**
     * Computes and stores how fast the person breathed in each main sleep (not naps), from the file's RR intervals. Logs counts only, never
     * the value. [newer] is as for [putBreathing]. Returns how many nights were stored.
     */
    fun breathing(store: HealthStore, file: ActivityFile, sessions: List<SleepSession>, newer: Boolean = true): Int =
        fromBeats("Breathing", file, sessions) { rr, s ->
            val night = NightBreathing.compute(rr, s.start, s.end, s.segments)
            LogBook.i("Breathing: clear in ${night.used} of ${night.windows} windows")
            val (rate, low, high) = night
            if (rate == null || low == null || high == null) return@fromBeats false
            store.putBreathing(HealthStore.Breathing(s.start, s.end, s.zoneOffsetSeconds, rate, low, high, night.windows, night.used), file.key, newer)
        }

    /** The breathing of the sleep in [file] that began at [start], worked out anew: only the night's figures are stored. */
    fun breathing(file: ActivityFile, start: Long): BreathingNight? {
        val session = SleepParsers.parse(file)?.value?.firstOrNull { it.start == start } ?: return null
        return NightBreathing.compute(SleepParsers.rrIntervals(file) ?: return null, session.start, session.end, session.segments)
    }

    /** Of how many main sleeps of a file with RR intervals [measure] stored a figure. */
    private inline fun fromBeats(what: String, file: ActivityFile, sessions: List<SleepSession>, measure: (RrIntervals, SleepSession) -> Boolean): Int =
        runCatching {
            val rr = SleepParsers.rrIntervals(file)?.takeIf { it.size > 0 } ?: return@runCatching 0
            sessions.filter { !it.nap }.count { measure(rr, it) }
        }.getOrElse {
            LogBook.w("$what: computing failed", it)
            0
        }

    /**
     * Stores how each main sleep (not naps) moved. Logs counts only, so a log says whether this band keeps such a record. [newer] is as for
     * [putMotion]. Returns how many nights were stored.
     */
    fun motion(store: HealthStore, file: ActivityFile, sessions: List<SleepSession>, newer: Boolean = true): Int = runCatching {
        val stretches = SleepParsers.motion(file) ?: return@runCatching 0
        LogBook.i("Sleep: movement on record for ${stretches.sumOf { it.seconds } / 60} minutes")
        sessions.filter { !it.nap }.count { s ->
            val night = NightMotion.compute(stretches, s.start, s.end) ?: return@count false
            store.putMotion(HealthStore.Motion(s.start, s.end, s.zoneOffsetSeconds, night), file.key, newer)
        }
    }.getOrElse {
        LogBook.w("Sleep: reading the movement failed", it)
        0
    }
}

/** Workout files are keyed by the file timestamp, which the summary, details and GPS files share. */
internal object WorkoutIngest {
    /** The table row for a parsed summary; [start] is the file timestamp the workout's files share. */
    fun WorkoutSummary.toStore(start: Long) = HealthStore.Workout(
        start = start,
        end = end,
        tz = zoneOffsetSeconds,
        sport = sport,
        fileSubtype = fileSubtype,
        durationS = durationS,
        distanceM = distanceM,
        kcal = totalKcal ?: activeKcal,
        avgHr = avgHr,
        maxHr = maxHr,
        minHr = minHr,
        steps = steps,
        avgPaceS = avgPaceS,
        avgCadence = avgCadence,
        ascentM = ascentM?.toInt(),
        descentM = descentM?.toInt(),
        load = trainingLoad,
        effect = aerobicEffect?.toDouble(),
        vo2max = vo2max,
        vo2maxLevel = vo2maxLevel,
        recoveryHours = recoveryHours,
        anaerobicEffect = anaerobicEffect?.toDouble(),
        aerobicLevel = aerobicLevel,
        anaerobicLevel = anaerobicLevel,
        loadLevel = trainingLoadLevel,
        vitalityGain = vitalityGain,
    )

    fun ingest(store: HealthStore, file: ActivityFile): Parsed<*>? {
        val key = file.id.timestamp
        // The band can send a workout again after the user deleted it here.
        val deleted = store.isWorkoutDeleted(key)
        return when (file.id.kind) {
            ActivityKind.WORKOUT_SUMMARY -> WorkoutParsers.summary(file)?.also { (w, _) ->
                if (deleted) return@also
                store.putBandWorkout(w.toStore(key), file.key)
                store.putWorkoutFields(key, w.fields)
                // A phone-recorded route made while the band ran this workout belongs to it, but
                // only if it is a GPS sport: a strength workout overlapping a walk gets nothing.
                if (Sports.hasRoute(w.fileSubtype, w.sport)) store.attachPhoneRoute(key, w.end)
            }
            ActivityKind.WORKOUT_DETAILS -> WorkoutParsers.details(file)?.also { (d, _) ->
                if (deleted) return@also
                store.putBandSamples(
                    key,
                    WorkoutSpeed.fill(d).segments.flatten().map { HealthStore.Sample(it.time, it.heartRate, it.speed, it.cadence) },
                )
            }
            ActivityKind.WORKOUT_GPS -> WorkoutParsers.gps(file)?.also { (points, _) ->
                if (deleted) return@also
                store.putRoute(
                    key,
                    points.map { HealthStore.Point(it.time, it.lat, it.lon, it.altitudeM?.toDouble(), it.accuracyM?.toDouble()) },
                    source = 0,
                )
            }
            else -> null
        }
    }
}
