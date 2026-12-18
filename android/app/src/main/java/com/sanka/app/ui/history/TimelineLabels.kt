package com.sanka.app.ui.history

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.Church
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.Hotel
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material.icons.rounded.LocalGasStation
import androidx.compose.material.icons.rounded.LocalHospital
import androidx.compose.material.icons.rounded.LocalMall
import androidx.compose.material.icons.rounded.Park
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Train
import androidx.compose.material.icons.rounded.Work
import androidx.compose.ui.graphics.vector.ImageVector
import com.sanka.app.data.model.BubbleDto
import com.sanka.app.data.model.PlaceDto
import com.sanka.app.service.TrackingPolicy
import com.sanka.app.ui.maphub.bubbleContaining

/** How a place reads in the timeline: a bubble name wins, then an establishment, then the area. */
data class PlaceLabel(
    val title: String,
    val subtitle: String? = null,
    val bubble: BubbleDto? = null,
    val kind: String? = null,
    /** The point is within the establishment's area (a mall, campus, park). */
    val inside: Boolean = false
)

fun placeLabel(
    place: PlaceDto?,
    lat: Double,
    lng: Double,
    bubbles: List<BubbleDto>,
    fallbackName: String? = null
): PlaceLabel? {
    bubbleContaining(lat, lng, bubbles)?.let { return PlaceLabel(it.name, bubble = it) }
    val name = place?.name?.takeIf { it.isNotBlank() }
    val area = place?.area?.takeIf { it.isNotBlank() }
    val city = place?.city?.takeIf { it.isNotBlank() }
    val street = place?.street?.takeIf { it.isNotBlank() }
    return when {
        name != null -> PlaceLabel(
            if (place.isNear) "Near $name" else name,
            listOfNotNull(area ?: street, city).distinct().joinToString(", ").ifBlank { null },
            kind = place.kind,
            inside = place.inside
        )
        area != null -> PlaceLabel(area, city)
        street != null -> PlaceLabel(street, city)
        city != null -> PlaceLabel(city)
        !fallbackName.isNullOrBlank() -> PlaceLabel(fallbackName)
        else -> null
    }
}

/** An activity's place: "at Home", "in SM Aura" (walking inside it), "near Jollibee", then the area. */
fun segmentPlaceText(label: PlaceLabel, stopped: Boolean): String {
    val phrase = when {
        label.title.startsWith("Near ") -> "near " + label.title.removePrefix("Near ")
        label.inside -> (if (stopped) "at " else "in ") + label.title
        else -> (if (stopped) "at " else "near ") + label.title
    }
    return phrase + (label.subtitle?.let { " · $it" } ?: "")
}

/** "Home → SM North EDSA", "Home → now near Katipunan" while still travelling. */
fun journeyTitle(start: PlaceLabel?, end: PlaceLabel?, ongoing: Boolean): String {
    val from = start?.title
    val to = end?.title
    return when {
        ongoing && from != null -> if (to != null && to != from) "$from → now near ${to.removePrefix("Near ")}" else "Left $from"
        from != null && to != null -> "$from → $to"
        from != null -> "From $from"
        to != null -> "To $to"
        ongoing -> "On the move"
        else -> "Journey"
    }
}

/** A point sampled along a journey and what the server calls it (null until known). */
data class JourneyPlace(val lat: Double, val lng: Double, val timeMs: Long, val place: PlaceDto?)

/** Points about every [minSpacingM] (more apart on long journeys) along a time-ordered path, ends included, at most [max]. */
fun samplePath(points: List<JourneyPlace>, max: Int = 40, minSpacingM: Double = 200.0): List<JourneyPlace> {
    if (points.size <= 2) return points
    var total = 0.0
    for (i in 1 until points.size) total += TrackingPolicy.distanceMeters(points[i - 1].lat, points[i - 1].lng, points[i].lat, points[i].lng)
    val spacing = maxOf(minSpacingM, total / (max - 1))
    val out = arrayListOf(points.first())
    var since = 0.0
    for (i in 1 until points.lastIndex) {
        since += TrackingPolicy.distanceMeters(points[i - 1].lat, points[i - 1].lng, points[i].lat, points[i].lng)
        if (since >= spacing && out.size < max - 1) {
            out += points[i]
            since = 0.0
        }
    }
    out += points.last()
    return out
}

/** The known place nearest a replay position, among the samples just before and after [timeMs]. */
fun journeyPlaceAt(samples: List<JourneyPlace>, lat: Double, lng: Double, timeMs: Long): PlaceDto? {
    if (samples.isEmpty()) return null
    val k = samples.indexOfLast { it.timeMs <= timeMs }.coerceAtLeast(0)
    return (k - 1..k + 1).mapNotNull { samples.getOrNull(it) }
        .filter { it.place != null }
        .minByOrNull { TrackingPolicy.distanceMeters(it.lat, it.lng, lat, lng) }
        ?.place
}

/** Where a replay is right now: "At Home" (bubbles first), "Near Jollibee · Katipunan Avenue", or the street and area. */
fun replayLocationLabel(place: PlaceDto?, lat: Double, lng: Double, bubbles: List<BubbleDto>): String? {
    bubbleContaining(lat, lng, bubbles)?.let { return "At ${it.name}" }
    place ?: return null
    val name = place.name?.takeIf { it.isNotBlank() }
    val street = place.street?.takeIf { it.isNotBlank() }
    val area = place.area?.takeIf { it.isNotBlank() }
    val city = place.city?.takeIf { it.isNotBlank() }
    return when {
        name != null -> listOfNotNull((if (place.isNear) "Near " else "At ") + name, street ?: area).distinct().joinToString(" · ")
        street != null -> listOfNotNull(street, area ?: city).distinct().joinToString(", ")
        area != null -> listOfNotNull(area, city).distinct().joinToString(", ")
        else -> city
    }
}

/** Icon for an OpenStreetMap place kind (amenity / shop value). */
fun placeKindIcon(kind: String?): ImageVector = when (kind?.lowercase()) {
    "cafe", "coffee", "tea" -> Icons.Rounded.LocalCafe
    "restaurant", "fast_food", "food_court", "bar", "pub", "bakery", "ice_cream" -> Icons.Rounded.Restaurant
    "mall", "retail", "supermarket", "convenience", "department_store", "marketplace", "clothes", "hardware" -> Icons.Rounded.LocalMall
    "school", "university", "college", "kindergarten", "library" -> Icons.Rounded.School
    "hospital", "clinic", "pharmacy", "doctors", "dentist", "chemist" -> Icons.Rounded.LocalHospital
    "fuel", "charging_station" -> Icons.Rounded.LocalGasStation
    "place_of_worship", "church", "cathedral", "chapel", "mosque" -> Icons.Rounded.Church
    "bank", "townhall", "government", "courthouse" -> Icons.Rounded.AccountBalance
    "gym", "fitness_centre", "sports_centre", "stadium" -> Icons.Rounded.FitnessCenter
    "park", "garden", "playground", "nature_reserve" -> Icons.Rounded.Park
    "station", "halt", "tram_stop" -> Icons.Rounded.Train
    "aerodrome", "terminal" -> Icons.Rounded.Flight
    "hotel", "hostel", "guest_house", "motel" -> Icons.Rounded.Hotel
    "office", "company", "coworking", "commercial" -> Icons.Rounded.Work
    else -> Icons.Rounded.Place
}
