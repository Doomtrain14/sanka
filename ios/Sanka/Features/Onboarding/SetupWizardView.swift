import CoreLocation
import CoreMotion
import SwiftUI
import UIKit
import UserNotifications

/// First-install Setup Wizard & Quick Tour:
/// 1) Theme & Accent (starts in Light theme by default)
/// 2) Interactive Permissions (Location Always, Motion & Fitness, Notifications / APNs)
/// 3) Swipeable 4-slide Quick Tour of Sanka's key features
struct SetupWizardView: View {
    @ObservedObject var vm: SankaViewModel
    @Environment(\.scenePhase) private var scenePhase

    @State private var step: Int = 0
    @State private var tourPage: Int = 0
    @State private var notificationStatus: UNAuthorizationStatus = .notDetermined
    @State private var motionStatus: CMAuthorizationStatus = CMMotionActivityManager.authorizationStatus()

    private let stepTitles = ["Theme", "Permissions", "Quick Tour"]
    private let motionProbe = CMMotionActivityManager()

    var body: some View {
        ZStack {
            SankaColors.bgCanvas.ignoresSafeArea()

            VStack(spacing: 14) {
                // Top step pills + Skip
                HStack(spacing: 8) {
                    HStack(spacing: 6) {
                        ForEach(0..<stepTitles.count, id: \.self) { idx in
                            let active = idx == step
                            let done = idx < step
                            Button {
                                SankaHaptics.tick()
                                withAnimation(.spring(response: 0.30, dampingFraction: 0.86)) {
                                    step = idx
                                }
                            } label: {
                                HStack(spacing: 4) {
                                    if done {
                                        Image(systemName: "checkmark")
                                            .font(.system(size: 10, weight: .bold))
                                    }
                                    Text("\(idx + 1). \(stepTitles[idx])")
                                        .font(.sanka(12, weight: .semibold))
                                }
                                .foregroundStyle(active ? .white : (done ? SankaColors.brandPrimary : SankaColors.muted))
                                .padding(.horizontal, 10)
                                .padding(.vertical, 6)
                                .background(
                                    active
                                        ? SankaColors.brandPrimary
                                        : (done ? SankaColors.brandPrimary.opacity(0.15) : SankaColors.bgElevated),
                                    in: Capsule()
                                )
                            }
                            .buttonStyle(.plain)
                        }
                    }

                    Spacer()

                    Button("Skip") {
                        SankaHaptics.tap()
                        vm.completeSetupWizard()
                    }
                    .font(.sanka(13.5, weight: .semibold))
                    .foregroundStyle(SankaColors.muted)
                }
                .frame(maxWidth: 520)

                // Step content
                Group {
                    switch step {
                    case 0:
                        themeStep
                    case 1:
                        permissionsStep
                    default:
                        tourStep
                    }
                }
                .frame(maxWidth: 520, maxHeight: .infinity)
                .transition(.opacity.combined(with: .move(edge: .trailing)))

                // Bottom navigation bar
                HStack(spacing: 10) {
                    if step > 0 {
                        Button {
                            SankaHaptics.tap()
                            withAnimation(.spring(response: 0.30, dampingFraction: 0.86)) {
                                if step == 2 && tourPage > 0 {
                                    tourPage -= 1
                                } else {
                                    step = max(0, step - 1)
                                }
                            }
                        } label: {
                            Label("Back", systemImage: "arrow.left")
                        }
                        .buttonStyle(SankaSecondaryButtonStyle())
                        .frame(maxWidth: 120)
                    }

                    let isLastTour = step == 2 && tourPage == 3
                    Button {
                        SankaHaptics.tap()
                        withAnimation(.spring(response: 0.30, dampingFraction: 0.86)) {
                            if step < 2 {
                                step += 1
                            } else if tourPage < 3 {
                                tourPage += 1
                            } else {
                                vm.completeSetupWizard()
                            }
                        }
                    } label: {
                        Label(
                            step == 0 ? "Continue to Permissions" :
                            step == 1 ? "Continue to Quick Tour" :
                            isLastTour ? "Start Exploring Sanka" : "Next Feature",
                            systemImage: isLastTour ? "checkmark.circle.fill" : "arrow.right"
                        )
                    }
                    .buttonStyle(SankaPrimaryButtonStyle())
                }
                .frame(maxWidth: 520)
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 16)
        }
        .onAppear {
            step = min(max(vm.setupWizardInitialStep, 0), 2)
            refreshPermissionStates()
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active {
                refreshPermissionStates()
            }
        }
    }

    // MARK: - Step 1: Theme & Accent

    private var themeStep: some View {
        ScrollView {
            VStack(spacing: 18) {
                VStack(spacing: 8) {
                    Image(systemName: "paintpalette.fill")
                        .font(.system(size: 26, weight: .semibold))
                        .foregroundStyle(SankaColors.brandPrimary)
                        .frame(width: 56, height: 56)
                        .background(SankaColors.brandPrimary.opacity(0.14), in: RoundedRectangle(cornerRadius: 16, style: .continuous))

                    Text("Choose your look")
                        .font(.sanka(25, weight: .bold))
                        .foregroundStyle(SankaColors.ink)

                    Text("Sanka starts in crisp Light theme. Pick Light, Dark, or match your iPhone anytime.")
                        .font(.sanka(14))
                        .foregroundStyle(SankaColors.muted)
                        .multilineTextAlignment(.center)
                }
                .padding(.top, 8)

                // 3 visual preview theme cards
                HStack(spacing: 10) {
                    themePreviewCard(
                        mode: .light,
                        subtitle: "Default",
                        canvas: Color(hex: "#F6F7F9"),
                        card: .white,
                        ink: Color(hex: "#0F131A"),
                        splitDark: false
                    )
                    themePreviewCard(
                        mode: .dark,
                        subtitle: "Night map",
                        canvas: Color(hex: "#282C34"),
                        card: Color(hex: "#2C313A"),
                        ink: Color(hex: "#DCDFE4"),
                        splitDark: false
                    )
                    themePreviewCard(
                        mode: .system,
                        subtitle: "Auto",
                        canvas: Color(hex: "#F6F7F9"),
                        card: .white,
                        ink: Color(hex: "#0F131A"),
                        splitDark: true
                    )
                }

                // Accent color picker
                SankaCard {
                    HStack {
                        Text("Accent Color")
                            .font(.sanka(15, weight: .semibold))
                            .foregroundStyle(SankaColors.ink)
                        Spacer()
                        let presetName = SANKA_ACCENT_PRESETS.first {
                            $0.hex.caseInsensitiveCompare(vm.accentColorHex) == .orderedSame
                        }?.name ?? "Custom"
                        Text(presetName)
                            .font(.sanka(12, weight: .semibold))
                            .foregroundStyle(SankaColors.brandPrimary)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 4)
                            .background(SankaColors.brandPrimary.opacity(0.14), in: Capsule())
                    }

                    HStack(spacing: 0) {
                        ForEach(Array(SANKA_ACCENT_PRESETS.enumerated()), id: \.element.id) { idx, preset in
                            let selected = vm.accentColorHex.caseInsensitiveCompare(preset.hex) == .orderedSame
                            Button {
                                SankaHaptics.tick()
                                vm.setAccentColor(preset.hex)
                            } label: {
                                Circle()
                                    .fill(Color(hex: preset.hex))
                                    .frame(width: 28, height: 28)
                                    .overlay(
                                        Image(systemName: "checkmark")
                                            .font(.system(size: 11, weight: .bold))
                                            .foregroundStyle(.white)
                                            .opacity(selected ? 1 : 0)
                                    )
                                    .overlay(
                                        Circle()
                                            .stroke(SankaColors.ink, lineWidth: selected ? 2 : 0)
                                            .padding(-3)
                                    )
                            }
                            .buttonStyle(.plain)
                            if idx < SANKA_ACCENT_PRESETS.count - 1 {
                                Spacer(minLength: 4)
                            }
                        }
                    }
                    .padding(.vertical, 6)
                }
            }
            .padding(.vertical, 4)
        }
    }

    private func themePreviewCard(
        mode: SankaThemeMode,
        subtitle: String,
        canvas: Color,
        card: Color,
        ink: Color,
        splitDark: Bool
    ) -> some View {
        let selected = vm.themeMode == mode
        return Button {
            SankaHaptics.tick()
            withAnimation(.spring(response: 0.28, dampingFraction: 0.85)) {
                vm.setTheme(mode)
            }
        } label: {
            VStack(spacing: 8) {
                ZStack {
                    canvas
                    if splitDark {
                        HStack(spacing: 0) {
                            Color.clear
                            Color(hex: "#282C34")
                        }
                    }
                    VStack(alignment: .leading) {
                        Capsule()
                            .fill(SankaColors.brandPrimary)
                            .frame(width: 34, height: 10)
                        Spacer()
                        HStack(spacing: 6) {
                            Circle()
                                .fill(SankaColors.photoPinRed)
                                .frame(width: 12, height: 12)
                            Capsule()
                                .fill(ink.opacity(0.25))
                                .frame(height: 6)
                        }
                        .padding(.horizontal, 6)
                        .frame(maxWidth: .infinity)
                        .frame(height: 26)
                        .background(card.opacity(0.95), in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                    }
                    .padding(8)
                }
                .frame(height: 76)
                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))

                VStack(spacing: 2) {
                    Text(mode.rawValue)
                        .font(.sanka(14, weight: .bold))
                        .foregroundStyle(SankaColors.ink)
                    Text(subtitle)
                        .font(.sanka(11, weight: .medium))
                        .foregroundStyle(selected ? SankaColors.brandPrimary : SankaColors.muted)
                }
            }
            .padding(10)
            .frame(maxWidth: .infinity)
            .background(SankaColors.bgSurface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .stroke(selected ? SankaColors.brandPrimary : SankaColors.borderSubtle, lineWidth: selected ? 2 : 1)
            )
        }
        .buttonStyle(.plain)
    }

    // MARK: - Step 2: Permissions

    private var permissionsStep: some View {
        ScrollView {
            VStack(spacing: 12) {
                VStack(spacing: 8) {
                    Image(systemName: "checkmark.shield.fill")
                        .font(.system(size: 26, weight: .semibold))
                        .foregroundStyle(SankaColors.brandPrimary)
                        .frame(width: 56, height: 56)
                        .background(SankaColors.brandPrimary.opacity(0.14), in: RoundedRectangle(cornerRadius: 16, style: .continuous))

                    Text("Enable Permissions")
                        .font(.sanka(25, weight: .bold))
                        .foregroundStyle(SankaColors.ink)

                    Text("Grant what you want to share — you stay in control with per-group toggles and Ghost Mode.")
                        .font(.sanka(14))
                        .foregroundStyle(SankaColors.muted)
                        .multilineTextAlignment(.center)
                }
                .padding(.vertical, 6)

                // 1. Location (Always)
                let locAlways = vm.locationAuthStatus == .authorizedAlways
                let locWhenInUse = vm.locationAuthStatus == .authorizedWhenInUse
                let locDenied = vm.locationAuthStatus == .denied || vm.locationAuthStatus == .restricted
                permissionCard(
                    symbol: "location.fill",
                    tint: SankaColors.photoPinRed,
                    title: locWhenInUse ? "Upgrade to \"Always\" Location" : "Location (\"Always\")",
                    description: locAlways
                        ? "Allowed Always — live paths and Bubble alerts work even when Sanka is closed."
                        : locWhenInUse
                            ? "Currently While Using. Tap to allow Always so updates continue when Sanka is closed."
                            : locDenied
                                ? "Location is off in iOS Settings. Open Settings to turn on Always + Precise Location."
                                : "Shows your live PhotoPin to private groups and records walking & driving trips.",
                    granted: locAlways,
                    actionLabel: locAlways ? "Allowed" : (locWhenInUse ? "Allow Always" : (locDenied ? "Settings" : "Allow"))
                ) {
                    vm.requestLocationFromWizard()
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) {
                        refreshPermissionStates()
                    }
                }

                // 2. Motion & Fitness
                let motionGranted = motionStatus == .authorized
                let motionDenied = motionStatus == .denied || motionStatus == .restricted
                permissionCard(
                    symbol: "figure.walk",
                    tint: SankaColors.activityWalking,
                    title: "Motion & Fitness",
                    description: motionGranted
                        ? "Enabled — separates real walking & running from driving slowdowns."
                        : "Distinguishes walking, running, and driving accurately while conserving battery.",
                    granted: motionGranted,
                    actionLabel: motionDenied ? "Settings" : "Allow"
                ) {
                    if motionDenied {
                        if let url = URL(string: UIApplication.openSettingsURLString) {
                            UIApplication.shared.open(url)
                        }
                    } else {
                        let now = Date()
                        motionProbe.queryActivityStarting(from: now.addingTimeInterval(-60), to: now, to: .main) { _, _ in
                            motionStatus = CMMotionActivityManager.authorizationStatus()
                        }
                    }
                }

                // 3. Notifications (APNs)
                let notifGranted = notificationStatus == .authorized || notificationStatus == .provisional
                let notifDenied = notificationStatus == .denied
                permissionCard(
                    symbol: "bell.badge.fill",
                    tint: SankaColors.activityDriving,
                    title: "Notifications",
                    description: notifGranted
                        ? "Enabled — instant Bubble arrival/departure alerts and private chats."
                        : "Delivers real-time Bubble arrival/departure alerts, chat messages, and invites.",
                    granted: notifGranted,
                    actionLabel: notifDenied ? "Settings" : "Allow"
                ) {
                    if notifDenied {
                        if let url = URL(string: UIApplication.openSettingsURLString) {
                            UIApplication.shared.open(url)
                        }
                    } else {
                        SankaNotificationManager.shared.requestAuthorization { _ in
                            refreshPermissionStates()
                        }
                    }
                }
            }
            .padding(.vertical, 4)
        }
    }

    private func permissionCard(
        symbol: String,
        tint: Color,
        title: String,
        description: String,
        granted: Bool,
        actionLabel: String,
        action: @escaping () -> Void
    ) -> some View {
        SankaCard {
            HStack(spacing: 12) {
                Image(systemName: granted ? "checkmark.circle.fill" : symbol)
                    .font(.system(size: 20, weight: .semibold))
                    .foregroundStyle(granted ? SankaColors.activityWalking : tint)
                    .frame(width: 44, height: 44)
                    .background((granted ? SankaColors.activityWalking : tint).opacity(0.14), in: RoundedRectangle(cornerRadius: 12, style: .continuous))

                VStack(alignment: .leading, spacing: 3) {
                    Text(title)
                        .font(.sanka(14.5, weight: .bold))
                        .foregroundStyle(SankaColors.ink)
                    Text(description)
                        .font(.sanka(12.5))
                        .foregroundStyle(SankaColors.muted)
                        .fixedSize(horizontal: false, vertical: true)
                }

                Spacer(minLength: 4)

                if granted {
                    Text("Allowed")
                        .font(.sanka(12, weight: .semibold))
                        .foregroundStyle(SankaColors.activityWalking)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 6)
                        .background(SankaColors.activityWalking.opacity(0.14), in: Capsule())
                } else {
                    Button(actionLabel) {
                        SankaHaptics.tap()
                        action()
                    }
                    .font(.sanka(12.5, weight: .semibold))
                    .foregroundStyle(SankaColors.brandPrimary)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(SankaColors.brandPrimary.opacity(0.14), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                    .buttonStyle(.plain)
                }
            }
        }
    }

    private func refreshPermissionStates() {
        vm.syncLocationAuthState()
        motionStatus = CMMotionActivityManager.authorizationStatus()
        UNUserNotificationCenter.current().getNotificationSettings { settings in
            DispatchQueue.main.async {
                notificationStatus = settings.authorizationStatus
            }
        }
    }

    // MARK: - Step 3: Quick Tour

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
                description: "PhotoPins show who is walking, running, or driving with live speed. Pins merge with a recoil bounce when friends are together, and edge arrows point to anyone off-screen.",
                accent: Color(hex: "#448AFF"),
                highlights: ["Merging PhotoPins", "Live Speed Badges", "Off-Screen Arrows"]
            ),
            TourItem(
                id: 1,
                badge: "Journeys & Replay",
                title: "Replay trips like a time-lapse",
                description: "Every walk, run, and drive groups automatically into labeled trips (like Home → Mall) with top speed. Tap any journey to highlight its route and watch the PhotoPin replay.",
                accent: SankaColors.activityDriving,
                highlights: ["Walk / Run / Drive", "Place & Mall Names", "Time-Lapse Player"]
            ),
            TourItem(
                id: 2,
                badge: "Member Insights",
                title: "Stats, ETA & Hangouts",
                description: "Tap any friend to see battery, 5G/Wi-Fi, phone model, and live travel time (tap for Google Maps or Waze), plus Today & 30-day totals, Hangouts, and Near Misses.",
                accent: SankaColors.activityWalking,
                highlights: ["Live ETA & Maps", "Hangouts & Near Misses", "Private Chat FAB"]
            ),
            TourItem(
                id: 3,
                badge: "Bubbles & Privacy",
                title: "Smart Alerts, Zero-Trust Control",
                description: "Draw personal or group-shared Bubbles on the map for instant arrival and departure notifications. Toggle sharing per group or pause globally anytime with Ghost Mode.",
                accent: SankaColors.photoPinRed,
                highlights: ["Bubble Radar", "Per-Group Sharing", "Ghost Mode"]
            )
        ]
    }

    private var tourStep: some View {
        VStack(spacing: 12) {
            TabView(selection: $tourPage) {
                ForEach(tourItems) { item in
                    ScrollView {
                        VStack(spacing: 14) {
                            tourIllustration(page: item.id, accent: item.accent)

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

            // Custom animated page dots
            HStack(spacing: 8) {
                ForEach(0..<4, id: \.self) { idx in
                    Capsule()
                        .fill(idx == tourPage ? SankaColors.brandPrimary : SankaColors.borderSubtle)
                        .frame(width: idx == tourPage ? 24 : 8, height: 8)
                        .animation(.spring(response: 0.25, dampingFraction: 0.8), value: tourPage)
                }
            }
            .padding(.bottom, 4)
        }
    }

    @ViewBuilder
    private func tourIllustration(page: Int, accent: Color) -> some View {
        ZStack {
            LinearGradient(
                colors: [accent.opacity(0.15), SankaColors.bgSurface, SankaColors.photoPinRed.opacity(0.08)],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )

            switch page {
            case 0:
                // Live Map + Merging PhotoPins
                Canvas { ctx, size in
                    let grid = accent.opacity(0.12)
                    for i in 1...4 {
                        let x = size.width * CGFloat(i) / 5
                        var p = Path()
                        p.move(to: CGPoint(x: x, y: 0))
                        p.addLine(to: CGPoint(x: x, y: size.height))
                        ctx.stroke(p, with: .color(grid), lineWidth: 1)
                    }
                    for j in 1...3 {
                        let y = size.height * CGFloat(j) / 4
                        var p = Path()
                        p.move(to: CGPoint(x: 0, y: y))
                        p.addLine(to: CGPoint(x: size.width, y: y))
                        ctx.stroke(p, with: .color(grid), lineWidth: 1)
                    }
                    let ringCenter = CGPoint(x: size.width * 0.30, y: size.height * 0.50)
                    ctx.stroke(
                        Path(ellipseIn: CGRect(x: ringCenter.x - 56, y: ringCenter.y - 56, width: 112, height: 112)),
                        with: .color(accent.opacity(0.20)),
                        lineWidth: 1.5
                    )
                }
                HStack {
                    ZStack(alignment: .topTrailing) {
                        Circle()
                            .fill(SankaColors.photoPinRed)
                            .frame(width: 48, height: 48)
                            .overlay(Text("YE").font(.sanka(15, weight: .bold)).foregroundStyle(.white))
                            .padding(3)
                            .background(.white, in: Circle())
                            .overlay(Circle().stroke(SankaColors.activityWalking, lineWidth: 2.5))
                            .shadow(color: .black.opacity(0.14), radius: 6, y: 3)
                        Text("4.8 km/h")
                            .font(.sanka(10, weight: .bold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(Color(hex: "#0F172A"), in: Capsule())
                            .offset(x: 18, y: -6)
                    }
                    .padding(.leading, 44)
                    Spacer()
                    HStack(spacing: -8) {
                        Circle().fill(Color(hex: "#F97316")).frame(width: 30, height: 30)
                            .overlay(Text("MK").font(.sanka(10, weight: .bold)).foregroundStyle(.white))
                            .overlay(Circle().stroke(.white, lineWidth: 2))
                        Circle().fill(Color(hex: "#448AFF")).frame(width: 30, height: 30)
                            .overlay(Text("JL").font(.sanka(10, weight: .bold)).foregroundStyle(.white))
                            .overlay(Circle().stroke(.white, lineWidth: 2))
                        Text("+2")
                            .font(.sanka(10.5, weight: .bold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 3)
                            .background(Color(hex: "#0F172A"), in: Capsule())
                            .padding(.leading, 12)
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(SankaColors.bgSurface, in: Capsule())
                    .overlay(Capsule().stroke(SankaColors.activityWalking, lineWidth: 2))
                    .shadow(color: .black.opacity(0.12), radius: 6, y: 3)
                    .padding(.trailing, 32)
                    .offset(y: 18)
                }

            case 1:
                // Journey Path + Replay Player
                Canvas { ctx, size in
                    var walk = Path()
                    walk.move(to: CGPoint(x: size.width * 0.14, y: size.height * 0.70))
                    walk.addQuadCurve(
                        to: CGPoint(x: size.width * 0.40, y: size.height * 0.48),
                        control: CGPoint(x: size.width * 0.28, y: size.height * 0.54)
                    )
                    ctx.stroke(walk, with: .color(SankaColors.activityWalking), style: StrokeStyle(lineWidth: 5, lineCap: .round, dash: [8, 6]))

                    var drive = Path()
                    drive.move(to: CGPoint(x: size.width * 0.40, y: size.height * 0.48))
                    drive.addCurve(
                        to: CGPoint(x: size.width * 0.85, y: size.height * 0.26),
                        control1: CGPoint(x: size.width * 0.55, y: size.height * 0.44),
                        control2: CGPoint(x: size.width * 0.66, y: size.height * 0.24)
                    )
                    ctx.stroke(drive, with: .color(SankaColors.activityDriving.opacity(0.22)), style: StrokeStyle(lineWidth: 14, lineCap: .round))
                    ctx.stroke(drive, with: .color(SankaColors.activityDriving), style: StrokeStyle(lineWidth: 5, lineCap: .round))

                    let start = CGPoint(x: size.width * 0.14, y: size.height * 0.70)
                    let stop = CGPoint(x: size.width * 0.40, y: size.height * 0.48)
                    let end = CGPoint(x: size.width * 0.85, y: size.height * 0.26)
                    ctx.fill(Path(ellipseIn: CGRect(x: start.x - 6, y: start.y - 6, width: 12, height: 12)), with: .color(SankaColors.activityWalking))
                    ctx.fill(Path(ellipseIn: CGRect(x: stop.x - 7, y: stop.y - 7, width: 14, height: 14)), with: .color(SankaColors.activityStationary))
                    ctx.fill(Path(ellipseIn: CGRect(x: end.x - 6, y: end.y - 6, width: 12, height: 12)), with: .color(SankaColors.photoPinRed))
                }
                VStack {
                    Spacer()
                    HStack(spacing: 10) {
                        Image(systemName: "play.circle.fill")
                            .font(.system(size: 24))
                            .foregroundStyle(SankaColors.photoPinRed)
                        VStack(alignment: .leading, spacing: 1) {
                            Text("Home → SM North EDSA")
                                .font(.sanka(13, weight: .bold))
                                .foregroundStyle(SankaColors.ink)
                            Text("48 km/h · Replaying time-lapse")
                                .font(.sanka(11))
                                .foregroundStyle(SankaColors.muted)
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 9)
                    .background(SankaColors.bgSurface.opacity(0.95), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(SankaColors.borderSubtle, lineWidth: 1))
                    .padding(.bottom, 14)
                }

            case 2:
                // Member Stats + Hangouts
                VStack(spacing: 10) {
                    HStack(spacing: 6) {
                        miniStatTile("84%", "Battery", SankaColors.activityWalking)
                        miniStatTile("5G", "Net", Color(hex: "#448AFF"))
                        miniStatTile("6 min", "1.8 km", SankaColors.activityDriving)
                        miniStatTile("Now", "Live", SankaColors.activityWalking)
                    }
                    HStack(spacing: 8) {
                        HStack(spacing: 6) {
                            Image(systemName: "heart.fill").foregroundStyle(Color(hex: "#EC4899"))
                            Text("14 Hangouts").font(.sanka(12.5, weight: .bold)).foregroundStyle(SankaColors.ink)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10)
                        .background(Color(hex: "#EC4899").opacity(0.12), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(Color(hex: "#EC4899").opacity(0.26), lineWidth: 1))

                        HStack(spacing: 6) {
                            Image(systemName: "location.north.fill").foregroundStyle(SankaColors.activityRunning)
                            Text("3 Near Misses").font(.sanka(12.5, weight: .bold)).foregroundStyle(SankaColors.ink)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10)
                        .background(SankaColors.activityRunning.opacity(0.12), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(SankaColors.activityRunning.opacity(0.26), lineWidth: 1))
                    }
                }
                .padding(.horizontal, 16)

            default:
                // Smart Bubbles + Ghost Mode
                Canvas { ctx, size in
                    let c = CGPoint(x: size.width * 0.32, y: size.height * 0.50)
                    ctx.fill(Path(ellipseIn: CGRect(x: c.x - 58, y: c.y - 58, width: 116, height: 116)), with: .color(SankaColors.photoPinRed.opacity(0.14)))
                    ctx.stroke(
                        Path(ellipseIn: CGRect(x: c.x - 58, y: c.y - 58, width: 116, height: 116)),
                        with: .color(SankaColors.photoPinRed.opacity(0.55)),
                        style: StrokeStyle(lineWidth: 2, dash: [8, 6])
                    )
                    ctx.fill(Path(ellipseIn: CGRect(x: c.x - 32, y: c.y - 32, width: 64, height: 64)), with: .color(Color(hex: "#448AFF").opacity(0.20)))
                    ctx.fill(Path(ellipseIn: CGRect(x: c.x - 8, y: c.y - 8, width: 16, height: 16)), with: .color(SankaColors.photoPinRed))
                }
                HStack {
                    Spacer()
                    VStack(alignment: .trailing, spacing: 8) {
                        HStack(spacing: 6) {
                            Image(systemName: "house.fill").foregroundStyle(SankaColors.photoPinRed)
                            Text("Home · 150 m").font(.sanka(12.5, weight: .bold)).foregroundStyle(SankaColors.ink)
                        }
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .background(SankaColors.bgSurface.opacity(0.95), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(SankaColors.borderSubtle, lineWidth: 1))

                        HStack(spacing: 6) {
                            Image(systemName: "eye.slash.fill").foregroundStyle(SankaColors.ghostViolet)
                            Text("Ghost Mode Ready").font(.sanka(12.5, weight: .bold)).foregroundStyle(SankaColors.ghostViolet)
                        }
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .background(SankaColors.ghostViolet.opacity(0.14), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(SankaColors.ghostViolet.opacity(0.32), lineWidth: 1))
                    }
                    .padding(.trailing, 18)
                }
            }
        }
        .frame(height: 205)
        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).stroke(SankaColors.borderSubtle, lineWidth: 1))
    }

    private func miniStatTile(_ value: String, _ label: String, _ color: Color) -> some View {
        VStack(spacing: 2) {
            Text(value).font(.sanka(14, weight: .bold)).foregroundStyle(color)
            Text(label).font(.sanka(10.5)).foregroundStyle(SankaColors.muted)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 10)
        .background(color.opacity(0.12), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(color.opacity(0.28), lineWidth: 1))
    }
}
