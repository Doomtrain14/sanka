package com.sanka.app.service

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Decision logic for the location service, free of Android types so it can be unit tested.
 *
 * The service runs GPS-grade updates while the phone is MOVING and cheap Wi-Fi/cell updates while
 * it is STILL. This class decides when to switch, which fixes are worth uploading, and keeps
 * "last updated" fresh with heartbeats even when the phone sits still indoors with poor accuracy.
 *
 * It also cleans fixes up for free (no extra GPS time): late or repeated fixes and jumps nobody
 * could travel are dropped, a rough fix right after sharp ones isn't drawn into the path, and while
 * still the spot is the accuracy-weighted average of the fixes there, so the pin doesn't wander.
 */
class TrackingPolicy(private val highPrecision: Boolean) {

    enum class Mode { MOVING, STILL }

    data class Fix(
        val lat: Double,
        val lng: Double,
        val accuracyM: Double,
        val speedMps: Double,
        val hasSpeed: Boolean,
        val timeMs: Long
    )

    data class Decision(
        /** Point to upload (may be the last good position re-stamped as a heartbeat), or null. */
        val upload: Fix?,
        val activity: String,
        /** Effective speed: reported by the GPS, or derived from the previous fix. */
        val speedMps: Double,
        val modeChange: Mode?,
        /** Where to show you now (the averaged spot while still), or null to leave the pin alone. */
        val position: Fix? = null
    )

    var mode: Mode = Mode.MOVING
        private set

    private var lastGood: Fix? = null
    private var lastUploaded: Fix? = null
    private var lastUploadActivity: String? = null
    private var moveAnchor: Fix? = null
    private var lastMovementMs = 0L
    private var stillAnchor: Fix? = null
    private var lastPreciseMs = Long.MIN_VALUE / 2
    private var jumpStreak = 0
    private var stillLat = 0.0
    private var stillLng = 0.0
    private var stillWeight = 0.0
    private var lastDrivingMs = Long.MIN_VALUE / 2
    private var footMotionSinceMs = Long.MIN_VALUE / 2

    /** Longest gap between uploads while still. */
    val heartbeatMs: Long get() = if (highPrecision) 120_000L else 300_000L
    private val movingRefreshMs: Long get() = if (highPrecision) 15_000L else 30_000L
    private val minMoveM: Double get() = if (highPrecision) 5.0 else 10.0

    fun onFix(
        fix: Fix,
        motion: String?,
        stepsInWindow: Int = 0,
        stepCadenceSps: Double = 0.0,
        stepSensorAvailable: Boolean = false
    ): Decision {
        val previous = lastGood
        val ignored = Decision(null, lastUploadActivity ?: "stationary", 0.0, null)
        // A fix no newer than one already used (cached fixes arrive late) is history, not news.
        if (previous != null && fix.timeMs <= previous.timeMs) return ignored
        // A jump nobody could travel is noise, unless the next fixes agree (then the old one was off).
        if (isJump(previous, fix)) {
            if (++jumpStreak < 3) return ignored
        }
        jumpStreak = 0
        if (fix.accuracyM <= PRECISE_M) lastPreciseMs = fix.timeMs
        // While moving, a rough fix right after sharp ones adds zigzags rather than information.
        val roughAmongSharp = mode == Mode.MOVING && fix.accuracyM > PRECISE_M && fix.timeMs - lastPreciseMs < PRECISE_WINDOW_MS
        val good = fix.accuracyM <= GOOD_ACCURACY_M && !roughAmongSharp
        val indoorStillOk = fix.accuracyM <= STILL_INDOOR_ACCURACY_M
        val speed = effectiveSpeed(fix)
        val activity = resolveActivity(fix.timeMs, motion, speed, stepsInWindow, stepCadenceSps, stepSensorAvailable)
        var change: Mode? = null

        if (mode == Mode.STILL) {
            val anchor = stillSpot(fix.timeMs) ?: stillAnchor ?: lastGood
            val displaced = good && anchor != null &&
                distanceMeters(anchor, fix) > max(STILL_EXIT_M, (fix.accuracyM + anchor.accuracyM) * 1.2)
            if (displaced || isMoving(motion) || stepsInWindow >= MIN_CONFIRMED_STEPS || (good && speed >= 1.5)) {
                mode = Mode.MOVING
                change = Mode.MOVING
                moveAnchor = fix
                lastMovementMs = fix.timeMs
                clearStillSpot()
            } else if (indoorStillOk && (anchor == null || distanceMeters(anchor, fix) <= max(60.0, fix.accuracyM + anchor.accuracyM))) {
                addToStillSpot(fix)
            }
        } else {
            val anchor = moveAnchor
            if (anchor == null || (good && distanceMeters(anchor, fix) >= MOVE_STEP_M)) {
                moveAnchor = fix
                lastMovementMs = fix.timeMs
            } else if ((good && speed >= 1.0) || isMoving(motion) || stepsInWindow >= MIN_CONFIRMED_STEPS) {
                // A car waiting at a light is still "driving" according to activity recognition.
                lastMovementMs = fix.timeMs
            }
            val stillFor = fix.timeMs - lastMovementMs
            if (stillFor >= STILL_ENTER_MS || (motion == "stationary" && stillFor >= STILL_ENTER_CONFIRMED_MS)) {
                mode = Mode.STILL
                change = Mode.STILL
                stillAnchor = when {
                    indoorStillOk -> fix
                    else -> lastGood
                }
                clearStillSpot()
                stillAnchor?.let(::addToStillSpot)
            }
        }
        if (good) lastGood = fix

        // Any real movement switches to MOVING first, so a still phone always reports "stationary".
        val reported = if (mode == Mode.STILL) "stationary" else activity
        val spot = if (mode == Mode.STILL) stillSpot(fix.timeMs) ?: lastGood?.copy(timeMs = fix.timeMs) else null
        val candidate: Fix = when {
            spot != null && indoorStillOk -> spot.copy(speedMps = 0.0)
            good -> fix.copy(speedMps = speed)
            // Indoors the fix can be off by hundreds of metres; while still, report the place we
            // know instead so other members don't see "last updated 40 min ago".
            spot != null && distanceMeters(spot, fix) <= fix.accuracyM + 150 -> spot.copy(speedMps = 0.0)
            else -> null
        } ?: return Decision(null, reported, speed, change)

        val prev = lastUploaded
        if (prev != null && candidate.timeMs <= prev.timeMs) return Decision(null, reported, speed, change)
        val due = prev == null ||
            change != null ||
            reported != lastUploadActivity ||
            (mode == Mode.MOVING && distanceMeters(prev, candidate) >= minMoveM) ||
            candidate.timeMs - prev.timeMs >= (if (mode == Mode.MOVING) movingRefreshMs else heartbeatMs)
        if (!due) return Decision(null, reported, speed, change, candidate)

        lastUploaded = candidate
        lastUploadActivity = reported
        return Decision(candidate, reported, speed, change, candidate)
    }

    private fun isJump(prev: Fix?, fix: Fix): Boolean {
        if (prev == null || fix.accuracyM > GOOD_ACCURACY_M) return false
        val dtSec = (fix.timeMs - prev.timeMs) / 1000.0
        if (dtSec <= 0 || dtSec > 120) return false
        val gap = distanceMeters(prev, fix) - (fix.accuracyM + prev.accuracyM)
        return gap > 0 && gap / dtSec > MAX_SPEED_MPS
    }

    /** The accuracy-weighted average of the fixes since the phone settled. */
    private fun stillSpot(timeMs: Long): Fix? {
        if (stillWeight <= 0) return null
        return Fix(
            lat = stillLat / stillWeight,
            lng = stillLng / stillWeight,
            accuracyM = sqrt(1 / stillWeight).coerceAtLeast(3.0),
            speedMps = 0.0,
            hasSpeed = true,
            timeMs = timeMs
        )
    }

    private fun addToStillSpot(fix: Fix) {
        val w = 1 / fix.accuracyM.coerceAtLeast(3.0).pow(2)
        stillLat += fix.lat * w
        stillLng += fix.lng * w
        stillWeight += w
    }

    private fun clearStillSpot() {
        stillLat = 0.0
        stillLng = 0.0
        stillWeight = 0.0
    }

    /**
     * A rough Wi-Fi/cell fix while still is normally good enough: it is uploaded as the known still
     * place. Only when it can't vouch for that place (no place yet, or it points far away) is a
     * short burst of GPS worth its battery.
     */
    fun needsPreciseFix(fix: Fix): Boolean {
        if (mode != Mode.STILL || fix.accuracyM <= GOOD_ACCURACY_M) return false
        val known = stillSpot(fix.timeMs) ?: lastGood ?: return true
        return distanceMeters(known, fix) > fix.accuracyM + 150
    }

    /** Activity recognition saw the phone start moving: switch to GPS right away. */
    fun onMotionStarted(nowMs: Long): Boolean {
        if (mode == Mode.MOVING) return false
        mode = Mode.MOVING
        moveAnchor = lastGood
        lastMovementMs = nowMs
        return true
    }

    /**
     * Heartbeat used when no fix arrived at all for a while (deep sleep, no signal): re-sends the
     * last known still position so the phone keeps showing as recently updated.
     */
    fun keepAlive(nowMs: Long): Fix? {
        if (mode != Mode.STILL) return null
        val last = stillSpot(nowMs) ?: lastGood ?: return null
        val prev = lastUploaded
        if (prev != null && nowMs - prev.timeMs < heartbeatMs) return null
        val beat = last.copy(timeMs = nowMs, speedMps = 0.0)
        lastUploaded = beat
        lastUploadActivity = "stationary"
        return beat
    }

    /**
     * Distinguishes real walking/running (physical footsteps or sustained on-foot recognition) from
     * a car slowing down in traffic, turning a corner, or pulling away from a red light.
     */
    private fun resolveActivity(
        nowMs: Long,
        motion: String?,
        speedMps: Double,
        stepsInWindow: Int,
        stepCadenceSps: Double,
        stepSensorAvailable: Boolean
    ): String {
        val hasSteps = stepsInWindow >= MIN_CONFIRMED_STEPS
        if (motion == "walking" || motion == "running") {
            if (footMotionSinceMs < 0) footMotionSinceMs = nowMs
        } else {
            footMotionSinceMs = Long.MIN_VALUE / 2
        }

        // Physical footsteps at human speed prove the person is on foot, even right after parking.
        if (hasSteps && speedMps <= 6.2) {
            lastDrivingMs = Long.MIN_VALUE / 2
            return if (motion == "running" || stepCadenceSps >= 2.2 || (motion != "walking" && speedMps >= 2.6)) {
                "running"
            } else {
                "walking"
            }
        }

        if (motion == "driving" || motion == "cycling" || speedMps >= 5.5) {
            lastDrivingMs = nowMs
            footMotionSinceMs = Long.MIN_VALUE / 2
            return "driving"
        }

        // Recently driving (within 3 min): slowing down in traffic or accelerating from a stop stays
        // "driving" unless activity recognition has consistently reported on-foot for >= 20 s.
        if (nowMs - lastDrivingMs <= DRIVING_HOLD_MS) {
            val sustainedFoot = (motion == "walking" || motion == "running") &&
                footMotionSinceMs >= 0 && nowMs - footMotionSinceMs >= FOOT_CONFIRM_AFTER_DRIVE_MS &&
                speedMps <= 4.2
            if (sustainedFoot) {
                lastDrivingMs = Long.MIN_VALUE / 2
                return motion!!
            }
            return if (speedMps < 0.4 && motion == "stationary") "stationary" else "driving"
        }

        // Without footsteps, moving >= 2.4 m/s while AR says "stationary" (or with an active step
        // sensor reporting zero steps) is a vehicle starting up, not a sudden sprint.
        if (!hasSteps && speedMps >= 2.4 && (motion == "stationary" || (motion == null && stepSensorAvailable))) {
            lastDrivingMs = nowMs
            return "driving"
        }

        return classify(motion, speedMps)
    }

    private fun effectiveSpeed(fix: Fix): Double {
        if (fix.hasSpeed) return fix.speedMps.coerceAtLeast(0.0)
        val prev = lastGood ?: return 0.0
        val dtSec = (fix.timeMs - prev.timeMs) / 1000.0
        if (dtSec < 3 || dtSec > 300 || fix.accuracyM > GOOD_ACCURACY_M) return 0.0
        val dist = distanceMeters(prev, fix) - (fix.accuracyM + prev.accuracyM) / 2
        return (dist / dtSec).coerceAtLeast(0.0)
    }

    companion object {
        /** Fixes worse than this are noise while moving. */
        const val GOOD_ACCURACY_M = 100.0
        /** Indoor Wi-Fi fixes inside malls/buildings while settled can be up to ~180 m. */
        const val STILL_INDOOR_ACCURACY_M = 180.0
        /** Fixes this sharp come from GPS; rougher ones are skipped while sharp ones keep coming. */
        const val PRECISE_M = 35.0
        private const val PRECISE_WINDOW_MS = 20_000L
        /** About 250 km/h: faster than anyone in a group is likely to travel on the ground. */
        private const val MAX_SPEED_MPS = 70.0
        private const val STILL_EXIT_M = 60.0
        private const val MOVE_STEP_M = 25.0
        private const val STILL_ENTER_MS = 180_000L
        private const val STILL_ENTER_CONFIRMED_MS = 90_000L
        private const val DRIVING_HOLD_MS = 180_000L
        private const val FOOT_CONFIRM_AFTER_DRIVE_MS = 20_000L
        private const val MIN_CONFIRMED_STEPS = 4

        private val movingActivities = setOf("walking", "running", "cycling", "driving")

        fun isMoving(motion: String?): Boolean = motion in movingActivities

        fun classifyFromSpeed(speedMps: Double): String = when {
            speedMps < 0.4 -> "stationary"
            speedMps < 2.4 -> "walking"
            speedMps < 4.8 -> "running"
            else -> "driving"
        }

        /**
         * Combines activity recognition (reliable about *how* you move, but a little late) with GPS
         * speed (reliable about *how fast*), e.g. stuck in traffic is still driving.
         */
        fun classify(motion: String?, speedMps: Double): String {
            val bySpeed = classifyFromSpeed(speedMps)
            return when (motion) {
                "driving" -> "driving"
                "cycling" -> "driving"
                "running" -> if (speedMps > 6.5) bySpeed else "running"
                "walking" -> if (speedMps > 4.0) bySpeed else "walking"
                "stationary" -> if (speedMps >= 2.4) bySpeed else "stationary"
                else -> bySpeed
            }
        }

        fun distanceMeters(a: Fix, b: Fix): Double = distanceMeters(a.lat, a.lng, b.lat, b.lng)

        fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
            val r = 6_371_000.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLng = Math.toRadians(lng2 - lng1)
            val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2).pow(2)
            return 2 * r * asin(sqrt(h))
        }
    }
}
