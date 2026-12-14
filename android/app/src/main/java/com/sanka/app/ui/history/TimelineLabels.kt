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
import com.sanka.app.ui.maphub.bubbleContaining

/** How a place reads in the timeline: a bubble name wins, then an establishment, then the area. */
data class PlaceLabel(
    val title: String,
    val subtitle: String? = null,
    val bubble: BubbleDto? = null,
    val kind: String? = null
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
        name != null -> PlaceLabel(name, listOfNotNull(area ?: street, city).distinct().joinToString(", ").ifBlank { null }, kind = place.kind)
        area != null -> PlaceLabel(area, city)
        street != null -> PlaceLabel(street, city)
        city != null -> PlaceLabel(city)
        !fallbackName.isNullOrBlank() -> PlaceLabel(fallbackName)
        else -> null
    }
}

/** "Home → SM North EDSA", "Home → now near Katipunan" while still travelling. */
fun journeyTitle(start: PlaceLabel?, end: PlaceLabel?, ongoing: Boolean): String {
    val from = start?.title
    val to = end?.title
    return when {
        ongoing && from != null -> if (to != null && to != from) "$from → now near $to" else "Left $from"
        from != null && to != null -> "$from → $to"
        from != null -> "From $from"
        to != null -> "To $to"
        ongoing -> "On the move"
        else -> "Journey"
    }
}

/** Icon for an OpenStreetMap place kind (amenity / shop value). */
fun placeKindIcon(kind: String?): ImageVector = when (kind?.lowercase()) {
    "cafe", "coffee", "tea" -> Icons.Rounded.LocalCafe
    "restaurant", "fast_food", "food_court", "bar", "pub", "bakery", "ice_cream" -> Icons.Rounded.Restaurant
    "mall", "supermarket", "convenience", "department_store", "marketplace", "clothes", "hardware" -> Icons.Rounded.LocalMall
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
