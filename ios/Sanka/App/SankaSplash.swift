import SwiftUI
import UIKit

/// The Sanka logo coming together over the app as it opens: the radar rings grow, the pin drops in
/// and bounces, the friends orbit into place and a pulse goes out, then it all
/// zooms away. It is drawn from the app icon's shapes (a 108-unit square, like the Android icon).
struct SankaSplashOverlay: View {
    var iconPreset: SankaAppIconPreset = .coral
    var onFinished: () -> Void

    static let introMs = 1300.0
    static let outroMs = 380.0

    @Environment(\.colorScheme) private var colorScheme
    @State private var start = Date()

    var body: some View {
        let isDark = colorScheme == .dark
        TimelineView(.animation) { timeline in
            let t = timeline.date.timeIntervalSince(start) * 1000
            Canvas { ctx, size in
                draw(in: ctx, size: size, t: t, isDark: isDark)
            }
        }
        .ignoresSafeArea()
        // Taps wait until the map is showing.
        .contentShape(Rectangle())
        .onTapGesture {}
        .task {
            try? await Task.sleep(nanoseconds: UInt64((Self.introMs + Self.outroMs) * 1_000_000))
            onFinished()
        }
        .accessibilityHidden(true)
    }

    // MARK: - Timing

    private static func window(_ t: Double, _ a: Double, _ b: Double) -> Double { min(max((t - a) / (b - a), 0), 1) }
    private static func easeOutCubic(_ x: Double) -> Double { 1 - pow(1 - x, 3) }
    private static func easeInCubic(_ x: Double) -> Double { x * x * x }
    private static func easeOutBack(_ x: Double, _ s: Double = 1.9) -> Double {
        let p = x - 1
        return 1 + (s + 1) * p * p * p + s * p * p
    }

    // MARK: - Drawing

    private static let blue = Color(hex: "#448AFF")
    private static let red = Color(hex: "#EA4335")
    private static let lightGray = Color(hex: "#CBD5E1")

    private func circle(_ cx: Double, _ cy: Double, _ r: Double) -> Path {
        Path(ellipseIn: CGRect(x: cx - r, y: cy - r, width: r * 2, height: r * 2))
    }

    private func draw(in ctx: GraphicsContext, size: CGSize, t: Double, isDark: Bool) {
        let out = Self.easeInCubic(Self.window(t, Self.introMs, Self.introMs + Self.outroMs))
        ctx.fill(Path(CGRect(origin: .zero, size: size)), with: .color(SankaColors.bgCanvas.opacity(1 - out)))

        let pair = isDark ? iconPreset.darkGradientHex : iconPreset.lightGradientHex
        let ringPrimary = Color(hex: pair.start)
        let ringSecondary = Color(hex: pair.end)

        var g = ctx
        g.opacity = 1 - out
        let unit = 200.0 / 108.0 * (1 + 0.25 * out)
        g.translateBy(x: size.width / 2, y: size.height / 2)
        g.scaleBy(x: unit, y: unit)
        g.translateBy(x: -54, y: -54)

        // Radar rings grow out of the center.
        let rings = Self.window(t, 0, 480)
        if rings > 0 {
            let k = Self.easeOutBack(rings, 1.4)
            g.stroke(circle(54, 54, 22 * k), with: .color(ringPrimary.opacity(0.28 * rings)), lineWidth: 1.2)
            g.stroke(circle(54, 54, 15.5 * k), with: .color(ringSecondary.opacity(0.22 * rings)), lineWidth: 1.0)
        }

        // A pulse goes out once the pin has landed.
        let pulse = Self.window(t, 720, 1300)
        if pulse > 0 && pulse < 1 {
            let e = Self.easeOutCubic(pulse)
            g.stroke(circle(54, 54, 22 + 20 * e), with: .color(ringPrimary.opacity(0.45 * (1 - e))), lineWidth: 1.6 * (1 - e) + 0.4)
        }

        // Friends orbit in along the outer ring.
        let orbit = Self.window(t, 180, 1150)
        if orbit > 0 {
            let turn = (1 - Self.easeOutCubic(orbit)) * .pi * 1.1
            let fade = Self.window(t, 180, 420)
            for (angle, r, color) in [(-0.250, 1.7, ringPrimary), (2.698, 1.3, Self.lightGray)] {
                let a = angle - turn
                g.fill(circle(54 + 22.1 * cos(a), 54 + 22.1 * sin(a), r), with: .color(color.opacity(fade)))
            }
        }

        // The icon tile drops in, overshoots a touch and settles.
        let drop = Self.window(t, 120, 700)
        if drop > 0 {
            let settle = Self.easeOutBack(drop, 1.6)
            var p = g
            p.opacity = (1 - out) * Self.window(t, 120, 260)
            let s = 0.7 + 0.3 * settle
            p.translateBy(x: 0, y: -26 * (1 - settle))
            p.translateBy(x: 54, y: 80)
            p.scaleBy(x: s, y: s)
            p.translateBy(x: -54, y: -80)
            let platePath = Path(roundedRect: Self.markBounds, cornerRadius: 14, style: .continuous)
            p.fill(
                platePath,
                with: .linearGradient(
                    Gradient(colors: [ringPrimary, ringSecondary]),
                    startPoint: CGPoint(x: Self.markBounds.minX + Self.markBounds.width * 0.2, y: Self.markBounds.minY),
                    endPoint: CGPoint(x: Self.markBounds.minX + Self.markBounds.width * 0.8, y: Self.markBounds.maxY)
                )
            )
            let innerBounds = Self.markBounds.insetBy(dx: 7, dy: 7)
            p.draw(Image(isDark ? "SankaMarkDark" : "SankaMarkWhite"), in: innerBounds)
        }
    }

    static let markBounds = CGRect(x: 23, y: 23, width: 62, height: 62)
}
