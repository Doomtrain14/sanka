import SwiftUI
import UIKit

/// Animated 4-slide Quick Tour of Sanka (accessible from Me → App Tour; never blocks first-time
/// map entry, never asks for permissions upfront, and omits the redundant Theme Picker).
struct SetupWizardView: View {
    @ObservedObject var vm: SankaViewModel
    @Environment(\.colorScheme) private var colorScheme

    @State private var tourPage: Int = 0
    @State private var animOrigin = Date()

    private struct TourItem: Identifiable {
        let id: Int
        let badge: String
        let title: String
        let description: String
        let accent: Color
        let highlights: [String]
    }

    private var tourItems: [TourItem] {
        [
            TourItem(
                id: 0,
                badge: "Live Group Map",
                title: "See your circle in real time",
                description: "PhotoPins follow real streets with live walking and driving speed. Pins merge smoothly when friends are together, and edge chips point to anyone off-screen.",
                accent: Color(hex: "#448AFF"),
                highlights: ["Merging PhotoPins", "Live Speed Badges", "Off-Screen Arrows"]
            ),
            TourItem(
                id: 1,
                badge: "Journeys & Replay",
                title: "Replay trips on the map",
                description: "Every walk, stop, and drive groups automatically into labeled journeys (like Home → Mall). Tap any trip to see its real road path and watch the animated replay.",
                accent: SankaColors.activityDriving,
                highlights: ["Walk / Stop / Drive", "Real Street Paths", "Time-Lapse Player"]
            ),
            TourItem(
                id: 2,
                badge: "Member Insights",
                title: "Stats, ETA & Hangouts",
                description: "Tap any friend to see battery, 5G/Wi-Fi, phone model, and live travel time (tap for Google Maps or Waze), plus Today & 30-day totals, Hangouts, and Near Misses.",
                accent: SankaColors.activityWalking,
                highlights: ["Live ETA & Maps", "Hangouts & Near Misses", "Private Chat"]
            ),
            TourItem(
                id: 3,
                badge: "Place Alerts & Privacy",
                title: "Long-press the map for alerts",
                description: "Long-press anywhere on the map to create a place alert (Bubble) for arrival & departure notifications. Manage group alerts in Groups, or pause sharing anytime.",
                accent: SankaColors.photoPinRed,
                highlights: ["Long-Press Map", "Group Place Alerts", "Timed Pause"]
            )
        ]
    }

    var body: some View {
        let isDark = colorScheme == .dark
        let reduceMotion = UIAccessibility.isReduceMotionEnabled

        ZStack {
            SankaColors.bgCanvas.ignoresSafeArea()

            VStack(spacing: 14) {
                // Top progress bar (non-tappable indicators) + Close
                HStack(spacing: 8) {
                    Text("Quick Tour · \(tourPage + 1) of \(tourItems.count)")
                        .font(.sanka(13, weight: .semibold))
                        .foregroundStyle(SankaColors.brandPrimary)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6)
                        .background(SankaColors.brandPrimary.opacity(0.14), in: Capsule())

                    Spacer()

                    Button("Close") {
                        SankaHaptics.tap()
                        vm.completeSetupWizard()
                    }
                    .font(.sanka(13.5, weight: .semibold))
                    .foregroundStyle(SankaColors.muted)
                }
                .frame(maxWidth: 520)

                // Swipeable animated tour slides
                TabView(selection: $tourPage) {
                    ForEach(tourItems) { item in
                        ScrollView {
                            VStack(spacing: 14) {
                                TimelineView(.animation(minimumInterval: 1.0 / 30.0, paused: reduceMotion)) { timeline in
                                    let seconds = reduceMotion ? 2.4 : timeline.date.timeIntervalSince(animOrigin)
                                    TourAnimatedCard(page: item.id, seconds: seconds, isDark: isDark, accent: item.accent)
                                }

                                Text(item.badge)
                                    .font(.sanka(12, weight: .semibold))
                                    .foregroundStyle(item.accent)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 5)
                                    .background(item.accent.opacity(0.14), in: Capsule())

                                Text(item.title)
                                    .font(.sanka(22, weight: .bold))
                                    .foregroundStyle(SankaColors.ink)
                                    .multilineTextAlignment(.center)

                                Text(item.description)
                                    .font(.sanka(14))
                                    .foregroundStyle(SankaColors.muted)
                                    .multilineTextAlignment(.center)
                                    .padding(.horizontal, 6)

                                HStack(spacing: 8) {
                                    ForEach(item.highlights, id: \.self) { chip in
                                        Text(chip)
                                            .font(.sanka(11.5, weight: .semibold))
                                            .foregroundStyle(SankaColors.ink)
                                            .padding(.horizontal, 10)
                                            .padding(.vertical, 6)
                                            .background(SankaColors.bgElevated, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                                    }
                                }
                            }
                            .padding(.vertical, 4)
                        }
                        .tag(item.id)
                    }
                }
                .tabViewStyle(.page(indexDisplayMode: .never))
                .frame(maxWidth: 520, maxHeight: .infinity)

                // Non-tappable animated page indicator dots
                HStack(spacing: 8) {
                    ForEach(0..<tourItems.count, id: \.self) { idx in
                        Capsule()
                            .fill(idx == tourPage ? SankaColors.brandPrimary : SankaColors.borderSubtle)
                            .frame(width: idx == tourPage ? 24 : 8, height: 8)
                            .animation(.spring(response: 0.25, dampingFraction: 0.8), value: tourPage)
                    }
                }

                // Bottom navigation bar
                HStack(spacing: 10) {
                    if tourPage > 0 {
                        Button {
                            SankaHaptics.tap()
                            withAnimation(.spring(response: 0.30, dampingFraction: 0.86)) {
                                tourPage -= 1
                            }
                        } label: {
                            Label("Back", systemImage: "arrow.left")
                        }
                        .buttonStyle(SankaSecondaryButtonStyle())
                        .frame(maxWidth: 120)
                    }

                    let isLast = tourPage == tourItems.count - 1
                    Button {
                        SankaHaptics.tap()
                        withAnimation(.spring(response: 0.30, dampingFraction: 0.86)) {
                            if tourPage < tourItems.count - 1 {
                                tourPage += 1
                            } else {
                                vm.completeSetupWizard()
                            }
                        }
                    } label: {
                        Label(
                            isLast ? "Back to Map" : "Next Feature",
                            systemImage: isLast ? "checkmark.circle.fill" : "arrow.right"
                        )
                    }
                    .buttonStyle(SankaPrimaryButtonStyle())
                }
                .frame(maxWidth: 520)
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 16)
        }
    }
}

// MARK: - Animated Street Map Illustrations

private struct TourStreetMapPalette {
    let land: Color
    let park: Color
    let block: Color
    let water: Color
    let roadEdge: Color
    let road: Color
    let arterialEdge: Color
    let arterial: Color
    let routeCasing: Color

    static func forScheme(isDark: Bool) -> TourStreetMapPalette {
        if isDark {
            return TourStreetMapPalette(
                land: Color(hex: "#1E2430"),
                park: Color(hex: "#1F332B"),
                block: Color(hex: "#272F3D"),
                water: Color(hex: "#1B334B"),
                roadEdge: Color(hex: "#171C26"),
                road: Color(hex: "#2F394A"),
                arterialEdge: Color(hex: "#141923"),
                arterial: Color(hex: "#3B475C"),
                routeCasing: Color(hex: "#141923")
            )
        }
        return TourStreetMapPalette(
            land: Color(hex: "#F2F4F8"),
            park: Color(hex: "#DDF0E4"),
            block: Color(hex: "#E6EAF1"),
            water: Color(hex: "#CFE5FA"),
            roadEdge: Color(hex: "#D4DCE8"),
            road: Color.white,
            arterialEdge: Color(hex: "#C5D0E0"),
            arterial: Color.white,
            routeCasing: Color.white
        )
    }
}

/// Shared street map base rendered directly into a Canvas (parks, urban blocks, creek, and road network).
private enum TourStreetMapRenderer {
    /// Normalized (0...1) polyline for the walk segment (Ayala park footpath -> Paseo intersection).
    static let walkPoints: [CGPoint] = [
        CGPoint(x: 0.08, y: 0.77),
        CGPoint(x: 0.18, y: 0.77),
        CGPoint(x: 0.22, y: 0.70),
        CGPoint(x: 0.27, y: 0.51)
    ]

    /// Normalized (0...1) polyline for the drive segment (Paseo -> Ayala Ave -> Kalayaan -> High Street).
    static let drivePoints: [CGPoint] = [
        CGPoint(x: 0.27, y: 0.51),
        CGPoint(x: 0.42, y: 0.36),
        CGPoint(x: 0.62, y: 0.60),
        CGPoint(x: 0.80, y: 0.30),
        CGPoint(x: 0.90, y: 0.30)
    ]

    static func pt(_ norm: CGPoint, in size: CGSize) -> CGPoint {
        CGPoint(x: norm.x * size.width, y: norm.y * size.height)
    }

    static func polyline(_ norms: [CGPoint], in size: CGSize) -> Path {
        var path = Path()
        for (i, n) in norms.enumerated() {
            let p = pt(n, in: size)
            if i == 0 { path.move(to: p) } else { path.addLine(to: p) }
        }
        return path
    }

    static func interpolate(_ norms: [CGPoint], progress t: Double, in size: CGSize) -> CGPoint {
        let clamped = min(max(t, 0), 1)
        guard norms.count >= 2 else { return norms.first.map { pt($0, in: size) } ?? .zero }
        let pts = norms.map { pt($0, in: size) }
        var segLengths: [Double] = []
        var total = 0.0
        for i in 0..<(pts.count - 1) {
            let d = hypot(Double(pts[i + 1].x - pts[i].x), Double(pts[i + 1].y - pts[i].y))
            segLengths.append(d)
            total += d
        }
        guard total > 0 else { return pts[0] }
        var target = clamped * total
        for i in 0..<segLengths.count {
            if target <= segLengths[i] || i == segLengths.count - 1 {
                let frac = segLengths[i] > 0 ? target / segLengths[i] : 0
                return CGPoint(
                    x: pts[i].x + (pts[i + 1].x - pts[i].x) * CGFloat(frac),
                    y: pts[i].y + (pts[i + 1].y - pts[i].y) * CGFloat(frac)
                )
            }
            target -= segLengths[i]
        }
        return pts.last ?? .zero
    }

    static func drawBaseMap(ctx: inout GraphicsContext, size: CGSize, isDark: Bool) {
        let p = TourStreetMapPalette.forScheme(isDark: isDark)
        ctx.fill(Path(CGRect(origin: .zero, size: size)), with: .color(p.land))

        // Parks
        let parks: [[CGPoint]] = [
            [CGPoint(x: 0.03, y: 0.58), CGPoint(x: 0.17, y: 0.64), CGPoint(x: 0.19, y: 0.86), CGPoint(x: 0.04, y: 0.90)],
            [CGPoint(x: 0.54, y: 0.10), CGPoint(x: 0.72, y: 0.06), CGPoint(x: 0.76, y: 0.28), CGPoint(x: 0.61, y: 0.36)],
            [CGPoint(x: 0.82, y: 0.18), CGPoint(x: 0.97, y: 0.18), CGPoint(x: 0.98, y: 0.41), CGPoint(x: 0.82, y: 0.41)]
        ]
        for poly in parks {
            var path = polyline(poly, in: size)
            path.closeSubpath()
            ctx.fill(path, with: .color(p.park))
        }

        // Building blocks
        let rects: [CGRect] = [
            CGRect(x: 0.12, y: 0.10, width: 0.10, height: 0.13),
            CGRect(x: 0.25, y: 0.12, width: 0.08, height: 0.11),
            CGRect(x: 0.44, y: 0.12, width: 0.09, height: 0.12),
            CGRect(x: 0.32, y: 0.62, width: 0.11, height: 0.13),
            CGRect(x: 0.67, y: 0.65, width: 0.11, height: 0.13),
            CGRect(x: 0.84, y: 0.50, width: 0.10, height: 0.14)
        ]
        for r in rects {
            let scaled = CGRect(x: r.minX * size.width, y: r.minY * size.height, width: r.width * size.width, height: r.height * size.height)
            ctx.fill(Path(roundedRect: scaled, cornerRadius: 4), with: .color(p.block))
        }

        // Creek
        var creek = Path()
        creek.move(to: pt(CGPoint(x: 0.49, y: -0.05), in: size))
        creek.addCurve(
            to: pt(CGPoint(x: 0.58, y: 1.05), in: size),
            control1: pt(CGPoint(x: 0.55, y: 0.35), in: size),
            control2: pt(CGPoint(x: 0.49, y: 0.68), in: size)
        )
        ctx.stroke(creek, with: .color(p.water), style: StrokeStyle(lineWidth: 14, lineCap: .round))

        // Secondary streets
        let secondaries: [[CGPoint]] = [
            [CGPoint(x: 0.08, y: -0.04), CGPoint(x: 0.18, y: 0.77), CGPoint(x: 0.21, y: 1.04)],
            [CGPoint(x: 0.36, y: -0.04), CGPoint(x: 0.42, y: 0.36), CGPoint(x: 0.50, y: 1.04)],
            [CGPoint(x: -0.03, y: 0.35), CGPoint(x: 0.27, y: 0.51), CGPoint(x: 0.58, y: 1.02)],
            [CGPoint(x: 0.74, y: -0.04), CGPoint(x: 0.80, y: 0.30), CGPoint(x: 0.88, y: 1.04)]
        ]
        for seg in secondaries {
            let path = polyline(seg, in: size)
            ctx.stroke(path, with: .color(p.roadEdge), style: StrokeStyle(lineWidth: 8, lineCap: .round, lineJoin: .round))
            ctx.stroke(path, with: .color(p.road), style: StrokeStyle(lineWidth: 5.5, lineCap: .round, lineJoin: .round))
        }

        // Walk road + Main arterial road
        let walkRoad = polyline(walkPoints + [CGPoint(x: 0.33, y: 0.16)], in: size)
        ctx.stroke(walkRoad, with: .color(p.roadEdge), style: StrokeStyle(lineWidth: 9.5, lineCap: .round, lineJoin: .round))
        ctx.stroke(walkRoad, with: .color(p.road), style: StrokeStyle(lineWidth: 7, lineCap: .round, lineJoin: .round))

        let arterial = polyline([CGPoint(x: -0.02, y: 0.76)] + drivePoints + [CGPoint(x: 1.02, y: 0.30)], in: size)
        ctx.stroke(arterial, with: .color(p.arterialEdge), style: StrokeStyle(lineWidth: 12.5, lineCap: .round, lineJoin: .round))
        ctx.stroke(arterial, with: .color(p.arterial), style: StrokeStyle(lineWidth: 9.5, lineCap: .round, lineJoin: .round))
    }
}

private struct TourAnimatedCard: View {
    let page: Int
    let seconds: Double
    let isDark: Bool
    let accent: Color

    var body: some View {
        Group {
            switch page {
            case 0:
                TourLiveMapIllustration(seconds: seconds, isDark: isDark)
            case 1:
                TourJourneyPathIllustration(seconds: seconds, isDark: isDark)
            case 2:
                TourInsightsIllustration(seconds: seconds, isDark: isDark)
            default:
                TourPlaceAlertIllustration(seconds: seconds, isDark: isDark)
            }
        }
        .frame(height: 214)
        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).stroke(SankaColors.borderSubtle, lineWidth: 1))
    }
}

private struct TourLiveMapIllustration: View {
    let seconds: Double
    let isDark: Bool

    var body: some View {
        let wave = (seconds * 0.45).truncatingRemainder(dividingBy: 1.0)
        let bob = sin(seconds * 2.8) * 3.0
        let walkT = (sin(seconds * 0.65) + 1) * 0.5

        GeometryReader { geo in
            let walkerPos = TourStreetMapRenderer.interpolate(TourStreetMapRenderer.walkPoints, progress: 0.15 + walkT * 0.7, in: geo.size)
            let clusterPos = TourStreetMapRenderer.pt(CGPoint(x: 0.74, y: 0.56), in: geo.size)

            ZStack {
                Canvas { ctx, size in
                    TourStreetMapRenderer.drawBaseMap(ctx: &ctx, size: size, isDark: isDark)

                    // Subtle walked trail behind the live pin
                    let trail = TourStreetMapRenderer.polyline(TourStreetMapRenderer.walkPoints, in: size)
                    ctx.stroke(trail, with: .color(SankaColors.activityWalking.opacity(0.45)), style: StrokeStyle(lineWidth: 3.5, lineCap: .round, dash: [6, 5]))

                    // Expanding sonar ring around the live pin
                    let r = 18.0 + 44.0 * wave
                    let alpha = (1.0 - wave) * (1.0 - wave) * 0.45
                    ctx.stroke(
                        Path(ellipseIn: CGRect(x: walkerPos.x - r, y: walkerPos.y - r, width: r * 2, height: r * 2)),
                        with: .color(SankaColors.activityWalking.opacity(alpha)),
                        lineWidth: 2
                    )
                }

                // Animated moving PhotoPin on the road
                ZStack(alignment: .topTrailing) {
                    Circle()
                        .fill(SankaColors.photoPinRed)
                        .frame(width: 42, height: 42)
                        .overlay(Text("YE").font(.sanka(13, weight: .bold)).foregroundStyle(.white))
                        .padding(3)
                        .background(.white, in: Circle())
                        .overlay(Circle().stroke(SankaColors.activityWalking, lineWidth: 2.5))
                        .shadow(color: .black.opacity(0.20), radius: 6, y: 3)
                    Text("4.8 km/h")
                        .font(.sanka(9.5, weight: .bold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(Color(hex: "#0F172A"), in: Capsule())
                        .offset(x: 20, y: -6)
                }
                .position(x: walkerPos.x, y: walkerPos.y - 4 + bob * 0.4)

                // Gently floating merged cluster pin
                HStack(spacing: -8) {
                    Circle().fill(Color(hex: "#F97316")).frame(width: 28, height: 28)
                        .overlay(Text("MK").font(.sanka(9.5, weight: .bold)).foregroundStyle(.white))
                        .overlay(Circle().stroke(.white, lineWidth: 2))
                    Circle().fill(Color(hex: "#448AFF")).frame(width: 28, height: 28)
                        .overlay(Text("JL").font(.sanka(9.5, weight: .bold)).foregroundStyle(.white))
                        .overlay(Circle().stroke(.white, lineWidth: 2))
                    Text("+2")
                        .font(.sanka(10, weight: .bold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 3)
                        .background(Color(hex: "#0F172A"), in: Capsule())
                        .padding(.leading, 12)
                }
                .padding(.horizontal, 9)
                .padding(.vertical, 5)
                .background(SankaColors.bgSurface, in: Capsule())
                .overlay(Capsule().stroke(SankaColors.activityWalking, lineWidth: 2))
                .shadow(color: .black.opacity(0.16), radius: 6, y: 3)
                .position(x: clusterPos.x, y: clusterPos.y - bob * 0.5)

                // Off-screen indicator chip on top-right edge
                HStack(spacing: 4) {
                    Circle().fill(Color(hex: "#EC4899")).frame(width: 18, height: 18)
                        .overlay(Text("AN").font(.sanka(8, weight: .bold)).foregroundStyle(.white))
                    Text("1.2 km").font(.sanka(10, weight: .bold)).foregroundStyle(SankaColors.ink)
                    Image(systemName: "arrow.up.right").font(.system(size: 9, weight: .bold)).foregroundStyle(SankaColors.brandPrimary)
                }
                .padding(.horizontal, 8)
                .padding(.vertical, 5)
                .background(SankaColors.bgSurface.opacity(0.95), in: Capsule())
                .overlay(Capsule().stroke(SankaColors.borderSubtle, lineWidth: 1))
                .shadow(color: .black.opacity(0.12), radius: 4, y: 2)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing)
                .padding(10)
            }
        }
    }
}

private struct TourJourneyPathIllustration: View {
    let seconds: Double
    let isDark: Bool

    var body: some View {
        // 7.2s cycle: 0..0.30 walking -> 0.30..0.44 stopped -> 0.44..0.92 driving -> 0.92..1.0 arrived
        let cycle = (seconds / 7.2).truncatingRemainder(dividingBy: 1.0)
        let isWalking = cycle < 0.30
        let isStopped = cycle >= 0.30 && cycle < 0.44
        let driveFrac = min(max((cycle - 0.44) / 0.48, 0), 1)
        let walkFrac = min(max(cycle / 0.30, 0), 1)
        let statusText: String = {
            if isWalking { return "Walking · 4.6 km/h" }
            if isStopped { return "Stopped · 3 min at Cafe" }
            if cycle < 0.92 { return "Driving · 44 km/h" }
            return "Arrived at SM Aura"
        }()
        let statusTint: Color = isWalking ? SankaColors.activityWalking : (isStopped ? SankaColors.activityStationary : SankaColors.activityDriving)

        ZStack {
            Canvas { ctx, size in
                let p = TourStreetMapPalette.forScheme(isDark: isDark)
                TourStreetMapRenderer.drawBaseMap(ctx: &ctx, size: size, isDark: isDark)

                let walkPath = TourStreetMapRenderer.polyline(TourStreetMapRenderer.walkPoints, in: size)
                let drivePath = TourStreetMapRenderer.polyline(TourStreetMapRenderer.drivePoints, in: size)

                // Drive glow + white/dark casing
                ctx.stroke(drivePath, with: .color(SankaColors.activityDriving.opacity(0.24)), style: StrokeStyle(lineWidth: 13, lineCap: .round, lineJoin: .round))
                ctx.stroke(walkPath, with: .color(p.routeCasing), style: StrokeStyle(lineWidth: 7.5, lineCap: .round, lineJoin: .round))
                ctx.stroke(drivePath, with: .color(p.routeCasing), style: StrokeStyle(lineWidth: 7.5, lineCap: .round, lineJoin: .round))

                // Animated dashed walk path + solid drive path
                ctx.stroke(
                    walkPath,
                    with: .color(SankaColors.activityWalking),
                    style: StrokeStyle(lineWidth: 4, lineCap: .round, lineJoin: .round, dash: [7, 6], dashPhase: CGFloat(-seconds * 22))
                )
                ctx.stroke(drivePath, with: .color(SankaColors.activityDriving), style: StrokeStyle(lineWidth: 4.5, lineCap: .round, lineJoin: .round))

                // Start, Stop, and Destination markers
                let start = TourStreetMapRenderer.pt(TourStreetMapRenderer.walkPoints[0], in: size)
                let stop = TourStreetMapRenderer.pt(TourStreetMapRenderer.drivePoints[0], in: size)
                let end = TourStreetMapRenderer.pt(TourStreetMapRenderer.drivePoints.last!, in: size)

                ctx.fill(Path(ellipseIn: CGRect(x: start.x - 6, y: start.y - 6, width: 12, height: 12)), with: .color(.white))
                ctx.fill(Path(ellipseIn: CGRect(x: start.x - 4.5, y: start.y - 4.5, width: 9, height: 9)), with: .color(SankaColors.activityWalking))

                ctx.fill(Path(ellipseIn: CGRect(x: stop.x - 8, y: stop.y - 8, width: 16, height: 16)), with: .color(.white))
                ctx.fill(Path(ellipseIn: CGRect(x: stop.x - 6.5, y: stop.y - 6.5, width: 13, height: 13)), with: .color(SankaColors.activityStationary))

                ctx.fill(Path(ellipseIn: CGRect(x: end.x - 16, y: end.y - 16, width: 32, height: 32)), with: .color(SankaColors.photoPinRed.opacity(0.16)))
                ctx.stroke(Path(ellipseIn: CGRect(x: end.x - 16, y: end.y - 16, width: 32, height: 32)), with: .color(SankaColors.photoPinRed.opacity(0.6)), style: StrokeStyle(lineWidth: 1.5, dash: [4, 3]))
                ctx.fill(Path(ellipseIn: CGRect(x: end.x - 6, y: end.y - 6, width: 12, height: 12)), with: .color(.white))
                ctx.fill(Path(ellipseIn: CGRect(x: end.x - 4.5, y: end.y - 4.5, width: 9, height: 9)), with: .color(SankaColors.photoPinRed))

                // Live animated traveler beacon gliding along the road geometry
                let traveler: CGPoint
                if isWalking {
                    traveler = TourStreetMapRenderer.interpolate(TourStreetMapRenderer.walkPoints, progress: walkFrac, in: size)
                } else if isStopped {
                    traveler = stop
                } else {
                    traveler = TourStreetMapRenderer.interpolate(TourStreetMapRenderer.drivePoints, progress: driveFrac, in: size)
                }
                let pulse = 11.0 + sin(seconds * 5.0) * 2.5
                ctx.fill(Path(ellipseIn: CGRect(x: traveler.x - pulse, y: traveler.y - pulse, width: pulse * 2, height: pulse * 2)), with: .color(statusTint.opacity(0.28)))
                ctx.fill(Path(ellipseIn: CGRect(x: traveler.x - 6.5, y: traveler.y - 6.5, width: 13, height: 13)), with: .color(.white))
                ctx.fill(Path(ellipseIn: CGRect(x: traveler.x - 4.8, y: traveler.y - 4.8, width: 9.6, height: 9.6)), with: .color(statusTint))
            }

            VStack {
                Spacer()
                HStack(spacing: 10) {
                    Image(systemName: "play.circle.fill")
                        .font(.system(size: 22))
                        .foregroundStyle(SankaColors.photoPinRed)
                    VStack(alignment: .leading, spacing: 1) {
                        Text("Home → SM Aura")
                            .font(.sanka(12.5, weight: .bold))
                            .foregroundStyle(SankaColors.ink)
                        Text(statusText)
                            .font(.sanka(11, weight: .semibold))
                            .foregroundStyle(statusTint)
                    }
                    Spacer(minLength: 4)
                    Text("\(Int(cycle * 100))%")
                        .font(.sanka(10.5, weight: .bold))
                        .foregroundStyle(SankaColors.muted)
                        .monospacedDigit()
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(SankaColors.bgSurface.opacity(0.95), in: RoundedRectangle(cornerRadius: 13, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 13, style: .continuous).stroke(SankaColors.borderSubtle, lineWidth: 1))
                .padding(.horizontal, 14)
                .padding(.bottom, 10)
            }
        }
    }
}

private struct TourInsightsIllustration: View {
    let seconds: Double
    let isDark: Bool

    var body: some View {
        let pulse = 1.0 + sin(seconds * 2.4) * 0.03

        ZStack {
            Canvas { ctx, size in
                TourStreetMapRenderer.drawBaseMap(ctx: &ctx, size: size, isDark: isDark)
            }
            .opacity(0.35)

            VStack(spacing: 10) {
                HStack(spacing: 6) {
                    miniStatTile("84%", "Battery", SankaColors.activityWalking)
                    miniStatTile("5G", "Network", Color(hex: "#448AFF"))
                    miniStatTile("6 min", "1.8 km", SankaColors.activityDriving)
                    miniStatTile("Just now", "Updated", SankaColors.activityWalking)
                }
                HStack(spacing: 8) {
                    HStack(spacing: 6) {
                        Image(systemName: "heart.fill").foregroundStyle(Color(hex: "#EC4899"))
                        Text("14 Hangouts").font(.sanka(12.5, weight: .bold)).foregroundStyle(SankaColors.ink)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 10)
                    .background(SankaColors.bgSurface.opacity(0.94), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(Color(hex: "#EC4899").opacity(0.40), lineWidth: 1.2))
                    .scaleEffect(pulse)

                    HStack(spacing: 6) {
                        Image(systemName: "location.north.fill").foregroundStyle(SankaColors.activityRunning)
                        Text("3 Near Misses").font(.sanka(12.5, weight: .bold)).foregroundStyle(SankaColors.ink)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 10)
                    .background(SankaColors.bgSurface.opacity(0.94), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(SankaColors.activityRunning.opacity(0.40), lineWidth: 1.2))
                }
            }
            .padding(.horizontal, 14)
        }
    }

    private func miniStatTile(_ value: String, _ label: String, _ color: Color) -> some View {
        VStack(spacing: 2) {
            Text(value).font(.sanka(13, weight: .bold)).foregroundStyle(color).lineLimit(1).minimumScaleFactor(0.8)
            Text(label).font(.sanka(10)).foregroundStyle(SankaColors.muted)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 10)
        .background(SankaColors.bgSurface.opacity(0.94), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(color.opacity(0.35), lineWidth: 1))
    }
}

private struct TourPlaceAlertIllustration: View {
    let seconds: Double
    let isDark: Bool

    var body: some View {
        let cycle = (seconds / 5.2).truncatingRemainder(dividingBy: 1.0)
        let approach = min(cycle / 0.58, 1.0)
        let arrived = cycle >= 0.52
        let sonar = (seconds * 0.6).truncatingRemainder(dividingBy: 1.0)

        ZStack {
            Canvas { ctx, size in
                TourStreetMapRenderer.drawBaseMap(ctx: &ctx, size: size, isDark: isDark)

                let homeCenter = CGPoint(x: size.width * 0.30, y: size.height * 0.52)
                let radius: CGFloat = 52

                // Pulsing place-alert geofence circle
                let pulseR = radius * (0.75 + 0.45 * sonar)
                ctx.stroke(
                    Path(ellipseIn: CGRect(x: homeCenter.x - pulseR, y: homeCenter.y - pulseR, width: pulseR * 2, height: pulseR * 2)),
                    with: .color(SankaColors.photoPinRed.opacity((1 - sonar) * 0.40)),
                    lineWidth: 2
                )
                ctx.fill(
                    Path(ellipseIn: CGRect(x: homeCenter.x - radius, y: homeCenter.y - radius, width: radius * 2, height: radius * 2)),
                    with: .color(SankaColors.photoPinRed.opacity(arrived ? 0.22 : 0.13))
                )
                ctx.stroke(
                    Path(ellipseIn: CGRect(x: homeCenter.x - radius, y: homeCenter.y - radius, width: radius * 2, height: radius * 2)),
                    with: .color(SankaColors.photoPinRed.opacity(0.68)),
                    style: StrokeStyle(lineWidth: 2, dash: [7, 5])
                )
                ctx.fill(Path(ellipseIn: CGRect(x: homeCenter.x - 8, y: homeCenter.y - 8, width: 16, height: 16)), with: .color(.white))
                ctx.fill(Path(ellipseIn: CGRect(x: homeCenter.x - 6, y: homeCenter.y - 6, width: 12, height: 12)), with: .color(SankaColors.photoPinRed))

                // Approaching friend entering the place alert zone
                let friendX = size.width * (0.06 + 0.24 * approach)
                let friendY = size.height * (0.80 - 0.28 * approach)
                ctx.fill(Path(ellipseIn: CGRect(x: friendX - 7, y: friendY - 7, width: 14, height: 14)), with: .color(.white))
                ctx.fill(Path(ellipseIn: CGRect(x: friendX - 5, y: friendY - 5, width: 10, height: 10)), with: .color(SankaColors.activityWalking))
            }

            HStack {
                Spacer()
                VStack(alignment: .trailing, spacing: 8) {
                    HStack(spacing: 6) {
                        Image(systemName: arrived ? "bell.badge.fill" : "house.fill")
                            .foregroundStyle(arrived ? SankaColors.activityWalking : SankaColors.photoPinRed)
                        Text(arrived ? "Ana arrived at Home" : "Home · 150 m")
                            .font(.sanka(12, weight: .bold))
                            .foregroundStyle(SankaColors.ink)
                    }
                    .padding(.horizontal, 11)
                    .padding(.vertical, 8)
                    .background(SankaColors.bgSurface.opacity(0.96), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke((arrived ? SankaColors.activityWalking : SankaColors.borderSubtle), lineWidth: 1.2))
                    .shadow(color: .black.opacity(0.10), radius: 5, y: 2)

                    HStack(spacing: 6) {
                        Image(systemName: "timer").foregroundStyle(SankaColors.ghostViolet)
                        Text("Pause Sharing Anytime").font(.sanka(12, weight: .bold)).foregroundStyle(SankaColors.ghostViolet)
                    }
                    .padding(.horizontal, 11)
                    .padding(.vertical, 8)
                    .background(SankaColors.bgSurface.opacity(0.95), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(SankaColors.ghostViolet.opacity(0.38), lineWidth: 1))
                }
                .padding(.trailing, 14)
            }
        }
    }
}
