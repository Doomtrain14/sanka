import SwiftUI

/// Small photo chips on the edge of the map for people whose pins are off screen, each pointing
/// towards them; people in the same direction share a chip with a "+N". Follows the camera every
/// frame through `viewport`; only this view observes it.
struct OffscreenIndicatorsView: View {
    @ObservedObject var viewport: MapViewportModel
    let members: [GroupMemberLiveDto]
    let serverURL: String
    let selfId: String?
    /// The part of the map not covered by floating UI, in the map's (full screen) coordinates.
    let visible: CGRect
    let avoid: [CGRect]
    let onTap: ([GroupMemberLiveDto]) -> Void

    private let chipSize: CGFloat = 46

    var body: some View {
        let _ = viewport.version
        let located = members.filter { $0.sharingVisible && $0.location != nil }
        let points: [(id: String, point: CGPoint)] = located.compactMap { m in
            guard let loc = m.location, let p = viewport.point(latitude: loc.latitude, longitude: loc.longitude) else { return nil }
            return (m.userId, p)
        }
        let indicators = EdgeIndicators.place(points, visible: visible, inset: chipSize / 2 + 8,
                                              mergeDistance: chipSize * 0.95, avoid: avoid)
        ZStack(alignment: .topLeading) {
            Color.clear.allowsHitTesting(false)
            ForEach(indicators, id: \.key) { ind in
                let people = ind.memberIds
                    .compactMap { id in located.first { $0.userId == id } }
                    .sorted { ($0.userId == selfId ? 1 : 0) < ($1.userId == selfId ? 1 : 0) }
                if !people.isEmpty {
                    IndicatorChip(people: people, serverURL: serverURL, selfId: selfId, angle: ind.angle, size: chipSize) {
                        onTap(people)
                    }
                    .position(ind.point)
                    .transition(.scale(scale: 0.4).combined(with: .opacity))
                }
            }
        }
        .animation(.spring(response: 0.32, dampingFraction: 0.62), value: indicators.map(\.key))
    }
}

private struct IndicatorChip: View {
    let people: [GroupMemberLiveDto]
    let serverURL: String
    let selfId: String?
    let angle: Double
    let size: CGFloat
    let action: () -> Void

    var body: some View {
        let first = people[0]
        let red = Color(hex: PhotoPinRenderer.pinCoralRedHex)
        Button {
            SankaHaptics.tap()
            action()
        } label: {
            ZStack {
                // A red arrow sticking out of the rim points to where they are (0° = right, clockwise).
                EdgeNotch()
                    .stroke(.white, style: StrokeStyle(lineWidth: 3, lineJoin: .round))
                    .overlay(EdgeNotch().fill(red))
                    .frame(width: size, height: size)
                    .rotationEffect(.degrees(angle))
                MemberAvatarView(
                    displayName: first.userId == selfId ? "You" : first.displayName,
                    colorHex: first.avatarColor,
                    avatarURL: AvatarImageCache.resolveFullURL(serverURL: serverURL, avatarURL: first.avatarURL),
                    size: 30
                )
                .padding(3)
                .background(Circle().fill(.white))
                .overlay(Circle().stroke(red, lineWidth: 2))
                .shadow(color: .black.opacity(0.25), radius: 4, y: 1)
                if people.count > 1 {
                    Text("+\(people.count - 1)")
                        .font(.sanka(.caption2, weight: .bold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 4)
                        .padding(.vertical, 1)
                        .background(Color(hex: "#21252B").opacity(0.94), in: Capsule())
                        .offset(x: 15, y: -16)
                }
            }
            .frame(width: size, height: size)
            .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(people.count > 1 ? "\(people.count) people off screen" : "\(first.displayName) is off screen")
    }
}

/// Arrow pointing right from the photo's rim (radius 17) to just past the chip's edge.
private struct EdgeNotch: Shape {
    func path(in rect: CGRect) -> Path {
        var p = Path()
        p.move(to: CGPoint(x: rect.midX + EdgeNotch.tip, y: rect.midY))
        p.addLine(to: CGPoint(x: rect.midX + EdgeNotch.base, y: rect.midY - EdgeNotch.halfWidth))
        p.addLine(to: CGPoint(x: rect.midX + EdgeNotch.base, y: rect.midY + EdgeNotch.halfWidth))
        p.closeSubpath()
        return p
    }

    static let base: CGFloat = 16
    static let tip: CGFloat = 27
    static let halfWidth: CGFloat = 7.5
}
