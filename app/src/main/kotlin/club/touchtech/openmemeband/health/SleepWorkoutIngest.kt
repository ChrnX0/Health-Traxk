package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityKind
import club.touchtech.openmemeband.protocol.activity.NightBreathing
import club.touchtech.openmemeband.protocol.activity.NightMotion
import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.protocol.activity.Parsed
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
                file.id.key(),
            )
            if (s.nap) store.dropNightFigures(s.start, file.id.key())
        }
        hrv(store, file, parsed.value)
        motion(store, file, parsed.value)
        return parsed
    }

    /**
     * Computes and stores the nightly HRV of each main sleep (not naps) from the file's RR intervals.
     * Logs counts only, never the value. Returns how many nights got a value.
     */
    fun hrv(store: HealthStore, file: ActivityFile, sessions: List<SleepSession>): Int = runCatching {
        val rr = SleepParsers.rrIntervals(file)?.takeIf { it.size > 0 } ?: return@runCatching 0
        sessions.filter { !it.nap }.count { s ->
            val night = NightlyHrv.compute(rr, s.start, s.end, s.segments)
            LogBook.i("HRV: night beats ${night.beats} of ${rr.size}, clean ${night.clean}; windows ${night.windows} used ${night.used}")
            val value = night.rmssdMs ?: return@count false
            store.putHrv(HealthStore.Hrv(s.start, s.end, s.zoneOffsetSeconds, value, night.windows, night.used), file.id.key())
            true
        }
    }.getOrElse {
        LogBook.w("HRV: computing failed", it)
        0
    }

    /**
     * Stores how each main sleep (not naps) moved, and the breathing counted while it was still. Logs counts only, so a log says whether
     * this band keeps such a record. [newer] is as for [putMotion]. Returns how many nights were stored.
     */
    fun motion(store: HealthStore, file: ActivityFile, sessions: List<SleepSession>, newer: Boolean = true): Int = runCatching {
        val motion = SleepParsers.motion(file) ?: return@runCatching 0
        LogBook.i(
            "Sleep: movement on record for ${motion.stretches.sumOf { it.seconds } / 60} minutes, " +
                "${motion.breathing.count { it.counts }} of ${motion.breathing.size} breathing readings long enough",
        )
        sessions.filter { !it.nap }.count { s ->
            val night = NightMotion.compute(motion.stretches, s.start, s.end) ?: return@count false
            store.putMotion(
                HealthStore.Motion(s.start, s.end, s.zoneOffsetSeconds, night, NightBreathing.compute(motion.breathing, s.start, s.end)),
                file.id.key(), newer,
            )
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
                store.putBandWorkout(w.toStore(key), file.id.key())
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
