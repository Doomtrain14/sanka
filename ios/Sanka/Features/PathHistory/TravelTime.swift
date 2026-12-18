import CoreLocation
import Foundation
import MapKit

/// How long it takes to reach someone, and the links that start navigating there.
enum TravelTime {
    /// Closer than this (in a straight line) it's a walk.
    static let walkUnderM = 1_000.0

    /// Walking: streets wind (x1.3) at about 4.9 km/h.
    static func walkSeconds(_ straightM: Double) -> Double { straightM * 1.3 / 1.35 }

    /// A guess at a drive until a router answers: winding roads at about 30 km/h.
    static func guessDriveSeconds(_ straightM: Double) -> Double { straightM * 1.4 / 8.3 }

    /// "1 min", "12 min", "1 h 5 min".
    static func label(_ seconds: Double) -> String {
        let mins = max(1, Int((seconds / 60).rounded()))
        if mins < 60 { return "\(mins) min" }
        return mins % 60 == 0 ? "\(mins / 60) h" : "\(mins / 60) h \(mins % 60) min"
    }

    static func coords(_ lat: Double, _ lng: Double) -> String {
        String(format: "%.6f,%.6f", locale: Locale(identifier: "en_US_POSIX"), lat, lng)
    }

    /// Google Maps directions (the app when installed, else the web).
    static func googleMapsURL(lat: Double, lng: Double, walking: Bool) -> URL {
        URL(string: "https://www.google.com/maps/dir/?api=1&destination=\(coords(lat, lng))&travelmode=\(walking ? "walking" : "driving")")!
    }

    /// Waze, navigating straight away (the app when installed, else the web).
    static func wazeURL(lat: Double, lng: Double) -> URL {
        URL(string: "https://waze.com/ul?ll=\(coords(lat, lng))&navigate=yes")!
    }

    /// Apple Maps' estimate, with today's traffic for drives; nil when it can't route.
    static func appleETA(from: CLLocationCoordinate2D, to: CLLocationCoordinate2D, walking: Bool) async -> TimeInterval? {
        let request = MKDirections.Request()
        request.source = MKMapItem(placemark: MKPlacemark(coordinate: from))
        request.destination = MKMapItem(placemark: MKPlacemark(coordinate: to))
        request.transportType = walking ? .walking : .automobile
        request.departureDate = Date()
        return try? await MKDirections(request: request).calculateETA().expectedTravelTime
    }
}

/// Travel time to the member whose page is open, from where you were when it was worked out.
struct MemberEta: Equatable {
    let userId: String
    let seconds: Double
    let walking: Bool
    /// A guess while no router has answered (or none can).
    let estimated: Bool
    let fromLat: Double
    let fromLng: Double
    let toLat: Double
    let toLng: Double
    let at: Date

    var short: String { (estimated ? "~" : "") + TravelTime.label(seconds) }
    var label: String { short + (walking ? " walk" : " drive") }
}
