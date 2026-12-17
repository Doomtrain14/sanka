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
        val modeChange: Mode?
    )

    var mode: Mode = Mode.MOVING
        private set

    private var lastGood: Fix? = null
    private var lastUploaded: Fix? = null
    private var lastUploadActivity: String? = null
    private var moveAnchor: Fix? = null
    private var lastMovementMs = 0L
    private var stillAnchor: Fix? = null

    /** Longest gap between uploads while still. */
    val heartbeatMs: Long get() = if (highPrecision) 120_000L else 300_000L
    private val movingRefreshMs: Long get() = if (highPrecision) 15_000L else 30_000L
    private val minMoveM: Double get() = if (highPrecision) 5.0 else 10.0

    fun onFix(fix: Fix, motion: String?): Decision {
        val good = fix.accuracyM <= GOOD_ACCURACY_M
        val speed = effectiveSpeed(fix)
        val activity = classify(motion, speed)
        var change: Mode? = null

        if (mode == Mode.STILL) {
            val anchor = stillAnchor ?: lastGood
            val displaced = good && anchor != null &&
                distanceMeters(anchor, fix) > max(STILL_EXIT_M, (fix.accuracyM + anchor.accuracyM) * 1.2)
            if (displaced || isMoving(motion) || (good && speed >= 1.5)) {
                mode = Mode.MOVING
                change = Mode.MOVING
                moveAnchor = fix
                lastMovementMs = fix.timeMs
            }
        } else {
            val anchor = moveAnchor
            if (anchor == null || (good && distanceMeters(anchor, fix) >= MOVE_STEP_M)) {
                moveAnchor = fix
                lastMovementMs = fix.timeMs
            } else if ((good && speed >= 1.0) || isMoving(motion)) {
                // A car waiting at a light is still "driving" according to activity recognition.
                lastMovementMs = fix.timeMs
            }
            val stillFor = fix.timeMs - lastMovementMs
            if (stillFor >= STILL_ENTER_MS || (motion == "stationary" && stillFor >= STILL_ENTER_CONFIRMED_MS)) {
                mode = Mode.STILL
                change = Mode.STILL
                stillAnchor = if (good) fix else lastGood
            }
        }
        if (good) lastGood = fix

        // Any real movement switches to MOVING first, so a still phone always reports "stationary".
        val reported = if (mode == Mode.STILL) "stationary" else activity
        val candidate: Fix = when {
            good -> fix.copy(speedMps = speed)
            // Indoors the fix can be off by hundreds of metres; while still, report the place we
            // know instead so other members don't see "last updated 40 min ago".
            mode == Mode.STILL && lastGood != null && distanceMeters(lastGood!!, fix) <= fix.accuracyM + 150 ->
                lastGood!!.copy(timeMs = fix.timeMs, speedMps = 0.0)
            else -> null
        } ?: return Decision(null, reported, speed, change)

        val prev = lastUploaded
        if (prev != null && candidate.timeMs <= prev.timeMs) return Decision(null, reported, speed, change)
        val due = prev == null ||
            change != null ||
            reported != lastUploadActivity ||
            (mode == Mode.MOVING && distanceMeters(prev, candidate) >= minMoveM) ||
            candidate.timeMs - prev.timeMs >= (if (mode == Mode.MOVING) movingRefreshMs else heartbeatMs)
        if (!due) return Decision(null, reported, speed, change)

        lastUploaded = candidate
        lastUploadActivity = reported
        return Decision(candidate, reported, speed, change)
    }

    /**
     * A rough Wi-Fi/cell fix while still is normally good enough: it is uploaded as the known still
     * place. Only when it can't vouch for that place (no place yet, or it points far away) is a
     * short burst of GPS worth its battery.
     */
    fun needsPreciseFix(fix: Fix): Boolean {
        if (mode != Mode.STILL || fix.accuracyM <= GOOD_ACCURACY_M) return false
        val known = lastGood ?: return true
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
        val last = lastGood ?: return null
        val prev = lastUploaded
        if (prev != null && nowMs - prev.timeMs < heartbeatMs) return null
        val beat = last.copy(timeMs = nowMs, speedMps = 0.0)
        lastUploaded = beat
        lastUploadActivity = "stationary"
        return beat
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
        /** Fixes worse than this are noise (the server also drops anything over 120 m). */
        const val GOOD_ACCURACY_M = 100.0
        private const val STILL_EXIT_M = 60.0
        private const val MOVE_STEP_M = 25.0
        private const val STILL_ENTER_MS = 180_000L
        private const val STILL_ENTER_CONFIRMED_MS = 90_000L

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
