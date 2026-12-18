package com.sanka.app.ui.history

import java.util.Locale
import kotlin.math.roundToInt

/** How long it takes to reach someone, and the links that start navigating there. */
object TravelTime {
    /** Closer than this (in a straight line) it's a walk. */
    const val WALK_UNDER_M = 1_000.0

    /** Walking: streets wind (x1.3) at about 4.9 km/h. */
    fun walkSeconds(straightM: Double): Double = straightM * 1.3 / 1.35

    /** A guess at a drive until the router answers: winding roads at about 30 km/h. */
    fun guessDriveSeconds(straightM: Double): Double = straightM * 1.4 / 8.3

    /** "1 min", "12 min", "1 h 5 min". */
    fun label(seconds: Double): String {
        val mins = (seconds / 60).roundToInt().coerceAtLeast(1)
        return if (mins < 60) "$mins min" else if (mins % 60 == 0) "${mins / 60} h" else "${mins / 60} h ${mins % 60} min"
    }

    private fun coords(lat: Double, lng: Double) = String.format(Locale.US, "%.6f,%.6f", lat, lng)

    /** Google Maps directions (the app when installed, else the web). */
    fun googleMapsUrl(lat: Double, lng: Double, walking: Boolean): String =
        "https://www.google.com/maps/dir/?api=1&destination=${coords(lat, lng)}&travelmode=${if (walking) "walking" else "driving"}"

    /** Waze, navigating straight away (the app when installed, else the web). */
    fun wazeUrl(lat: Double, lng: Double): String = "https://waze.com/ul?ll=${coords(lat, lng)}&navigate=yes"
}

/** Travel time to the member whose page is open, from where you were when it was worked out. */
data class MemberEta(
    val userId: String,
    val seconds: Double,
    val walking: Boolean,
    /** A guess while the router hasn't answered (or can't). */
    val estimated: Boolean,
    val fromLat: Double,
    val fromLng: Double,
    val toLat: Double,
    val toLng: Double,
    val atMs: Long
) {
    val label: String get() = (if (estimated) "~" else "") + TravelTime.label(seconds) + if (walking) " walk" else " drive"
}
