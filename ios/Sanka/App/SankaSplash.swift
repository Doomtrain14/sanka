import SwiftUI
import UIKit

/// The Sanka logo coming together over the app as it opens: the radar rings grow, the pin drops in
/// and bounces, its eye lights up, the friends orbit into place and a pulse goes out, then it all
/// zooms away. It is drawn from the app icon's shapes (a 108-unit square, like the Android icon).
struct SankaSplashOverlay: View {
    var onFinished: () -> Void

    static let introMs = 1300.0
    static let outroMs = 380.0

    @State private var start = Date()
    private let pin = SankaSplashOverlay.sPin()

    var body: some View {
        TimelineView(.animation) { timeline in
            let t = timeline.date.timeIntervalSince(start) * 1000
            Canvas { ctx, size in
                draw(in: ctx, size: size, t: t)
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
    private static let amber = Color(hex: "#F59E0B")

    private func circle(_ cx: Double, _ cy: Double, _ r: Double) -> Path {
        Path(ellipseIn: CGRect(x: cx - r, y: cy - r, width: r * 2, height: r * 2))
    }

    private func draw(in ctx: GraphicsContext, size: CGSize, t: Double) {
        let out = Self.easeInCubic(Self.window(t, Self.introMs, Self.introMs + Self.outroMs))
        ctx.fill(Path(CGRect(origin: .zero, size: size)), with: .color(SankaColors.bgCanvas.opacity(1 - out)))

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
            g.stroke(circle(54, 54, 22 * k), with: .color(Self.blue.opacity(0.26 * rings)), lineWidth: 1.2)
            g.stroke(circle(54, 54, 15.5 * k), with: .color(Self.red.opacity(0.22 * rings)), lineWidth: 1.0)
        }

        // A pulse goes out once the pin has landed.
        let pulse = Self.window(t, 720, 1300)
        if pulse > 0 && pulse < 1 {
            let e = Self.easeOutCubic(pulse)
            g.stroke(circle(54, 54, 22 + 20 * e), with: .color(Self.blue.opacity(0.45 * (1 - e))), lineWidth: 1.6 * (1 - e) + 0.4)
        }

        // Friends orbit in along the outer ring to where they sit in the icon.
        let orbit = Self.window(t, 180, 1150)
        if orbit > 0 {
            let turn = (1 - Self.easeOutCubic(orbit)) * .pi * 1.1
            let fade = Self.window(t, 180, 420)
            for (angle, r, color) in [(-0.250, 1.7, Self.blue), (2.698, 1.3, Self.amber)] {
                let a = angle - turn
                g.fill(circle(54 + 22.1 * cos(a), 54 + 22.1 * sin(a), r), with: .color(color.opacity(fade)))
            }
        }

        // The pin drops in, overshoots a touch and settles; its shadow spreads as it lands.
        let drop = Self.window(t, 120, 700)
        if drop > 0 {
            let settle = Self.easeOutBack(drop, 1.6)
            let shadow = Self.easeOutCubic(Self.window(t, 300, 760))
            g.fill(Path(ellipseIn: CGRect(x: 54 - 7 * shadow, y: 80.7, width: 14 * shadow, height: 3.6)),
                   with: .color(Self.red.opacity(0.2 * shadow)))
            var p = g
            p.opacity = (1 - out) * Self.window(t, 120, 260)
            let s = 0.7 + 0.3 * settle
            p.translateBy(x: 0, y: -26 * (1 - settle))
            p.translateBy(x: 54, y: 80)
            p.scaleBy(x: s, y: s)
            p.translateBy(x: -54, y: -80)
            p.fill(pin, with: .linearGradient(
                Gradient(stops: [
                    .init(color: Color(hex: "#F25C50"), location: 0),
                    .init(color: Color(hex: "#EA4335"), location: 0.55),
                    .init(color: Color(hex: "#D13426"), location: 1)
                ]),
                startPoint: CGPoint(x: 38, y: 24), endPoint: CGPoint(x: 70, y: 81)))
        }

        // The eye of the S lights up with a pop.
        let eye = Self.window(t, 620, 900)
        if eye > 0 {
            g.fill(circle(54, 38.6, 3 * Self.easeOutBack(eye, 2.6)), with: .color(Self.blue))
        }
    }

    /// The icon's S-pin (ic_launcher_foreground's path); its two half-circle notches are drawn as
    /// pairs of quarter-circle curves.
    static func sPin() -> Path {
        let k = 0.5523
        var p = Path()
        p.move(to: CGPoint(x: 54, y: 24))
        p.addCurve(to: CGPoint(x: 33.8, y: 44.2), control1: CGPoint(x: 42.8, y: 24), control2: CGPoint(x: 33.8, y: 33.0))
        p.addCurve(to: CGPoint(x: 35.4, y: 53.0), control1: CGPoint(x: 33.8, y: 47.2), control2: CGPoint(x: 34.4, y: 50.2))
        p.addLine(to: CGPoint(x: 54, y: 53.0))
        // Lower notch: round end to the right, centered at (54, 57.5), radius 4.5.
        p.addCurve(to: CGPoint(x: 58.5, y: 57.5), control1: CGPoint(x: 54 + k * 4.5, y: 53), control2: CGPoint(x: 58.5, y: 57.5 - k * 4.5))
        p.addCurve(to: CGPoint(x: 54, y: 62), control1: CGPoint(x: 58.5, y: 57.5 + k * 4.5), control2: CGPoint(x: 54 + k * 4.5, y: 62))
        p.addLine(to: CGPoint(x: 39.2, y: 62.0))
        p.addCurve(to: CGPoint(x: 52.8, y: 80.2), control1: CGPoint(x: 43.4, y: 69.6), control2: CGPoint(x: 49.4, y: 76.8))
        p.addCurve(to: CGPoint(x: 55.2, y: 80.2), control1: CGPoint(x: 53.5, y: 80.9), control2: CGPoint(x: 54.5, y: 80.9))
        p.addCurve(to: CGPoint(x: 74.2, y: 44.2), control1: CGPoint(x: 62.6, y: 72.8), control2: CGPoint(x: 74.2, y: 57.6))
        p.addCurve(to: CGPoint(x: 74.2, y: 43.6), control1: CGPoint(x: 74.2, y: 44.0), control2: CGPoint(x: 74.2, y: 43.8))
        p.addLine(to: CGPoint(x: 54, y: 43.6))
        // Upper notch: round end to the left, centered at (54, 38.6), radius 5.
        p.addCurve(to: CGPoint(x: 49, y: 38.6), control1: CGPoint(x: 54 - k * 5, y: 43.6), control2: CGPoint(x: 49, y: 38.6 + k * 5))
        p.addCurve(to: CGPoint(x: 54, y: 33.6), control1: CGPoint(x: 49, y: 38.6 - k * 5), control2: CGPoint(x: 54 - k * 5, y: 33.6))
        p.addLine(to: CGPoint(x: 71.8, y: 33.6))
        p.addCurve(to: CGPoint(x: 54, y: 24), control1: CGPoint(x: 68.0, y: 27.8), control2: CGPoint(x: 61.5, y: 24))
        p.closeSubpath()
        return p
    }
}
