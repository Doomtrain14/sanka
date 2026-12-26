import AuthenticationServices
import SwiftUI
import UIKit

struct OnboardingView: View {
    @ObservedObject var vm: SankaViewModel
    @Environment(\.colorScheme) private var colorScheme

    @State private var serverInput: String = ""
    @State private var showAdvanced: Bool = false
    @State private var showCustomServer: Bool = false
    @State private var authMode: AuthMode = .signIn
    @State private var inviteToken: String = ""
    @State private var username: String = ""
    @State private var displayName: String = ""
    @State private var password: String = ""
    @State private var appleNonce: String = ""
    @State private var animOrigin = Date()
    @State private var iconCenter: CGPoint? = nil

    enum AuthMode {
        case signIn, signUp, invite
    }

    private var isOpenRegistration: Bool {
        vm.registrationMode == "open"
    }

    private var canSignUpWithUsername: Bool {
        isOpenRegistration && vm.passwordSignupEnabled
    }

    private var supportsAppleOAuth: Bool {
        vm.oauthProviders.contains("apple")
    }

    private var supportsGoogleOAuth: Bool {
        vm.oauthProviders.contains("google") && !GoogleOAuthSession.configuredIOSClientID.isEmpty
    }

    private var serverLabel: String {
        let active = vm.serverURL.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let cloud = SankaViewModel.defaultCloudURL.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        if active.isEmpty || active.caseInsensitiveCompare(cloud) == .orderedSame {
            return "Sanka Cloud"
        }
        let withScheme = (active.hasPrefix("http://") || active.hasPrefix("https://")) ? active : "https://\(active)"
        return URL(string: withScheme)?.host ?? active
    }

    private func isCloudURL(_ url: String) -> Bool {
        let clean = url.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let cloud = SankaViewModel.defaultCloudURL.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        return clean.isEmpty || clean.caseInsensitiveCompare(cloud) == .orderedSame
    }

    var body: some View {
        let isDark = colorScheme == .dark
        let reduceMotion = UIAccessibility.isReduceMotionEnabled

        ZStack {
            SankaColors.bgCanvas.ignoresSafeArea()

            TimelineView(.animation(minimumInterval: 1.0 / 30.0, paused: reduceMotion)) { timeline in
                let seconds = reduceMotion ? 0.0 : timeline.date.timeIntervalSince(animOrigin)
                OnboardingRadarBackdrop(seconds: seconds, isDark: isDark, focalCenter: iconCenter)
                    .ignoresSafeArea()
            }
            .allowsHitTesting(false)

            ScrollView {
                VStack(spacing: 18) {
                    TimelineView(.animation(minimumInterval: 1.0 / 30.0, paused: reduceMotion)) { timeline in
                        let seconds = reduceMotion ? 0.0 : timeline.date.timeIntervalSince(animOrigin)
                        OnboardingHeroHeader(
                            seconds: seconds,
                            isDark: isDark,
                            isSelfHosted: !isCloudURL(vm.serverURL),
                            serverHost: serverLabel
                        )
                    }

                    if vm.serverChecked {
                        SankaCard {
                            if !vm.serverInitialized && !isOpenRegistration {
                                Text("Create Admin Account")
                                    .font(.headline)
                                Text("The first account becomes server Admin to generate friend invite links. Locations remain private unless explicitly shared in a group.")
                                    .font(.footnote)
                                    .foregroundStyle(.secondary)
                                styledField("Admin Username", text: $username)
                                styledField("Display Name", text: $displayName)
                                styledSecureField("Password (min 8 chars)", text: $password)
                                Button {
                                    Task { await vm.bootstrapAdmin(username: username, displayName: displayName, password: password) }
                                } label: {
                                    Label("Create Admin Account", systemImage: "shield.checkered")
                                }
                                .buttonStyle(SankaPrimaryButtonStyle())
                            } else {
                                if supportsAppleOAuth || supportsGoogleOAuth {
                                    VStack(spacing: 10) {
                                        if supportsAppleOAuth {
                                            SignInWithAppleButton(.continue) { request in
                                                let nonce = OAuthCrypto.randomURLSafeString(byteCount: 32)
                                                appleNonce = nonce
                                                request.requestedScopes = [.fullName, .email]
                                                request.nonce = OAuthCrypto.sha256Hex(nonce)
                                            } onCompletion: { result in
                                                switch result {
                                                case .success(let auth):
                                                    guard let credential = auth.credential as? ASAuthorizationAppleIDCredential,
                                                          let tokenData = credential.identityToken,
                                                          let idToken = String(data: tokenData, encoding: .utf8) else {
                                                        vm.errorMessage = "Apple Sign-In did not return an identity token."
                                                        return
                                                    }
                                                    let formattedName = PersonNameComponentsFormatter().string(from: credential.fullName ?? PersonNameComponents()).trimmingCharacters(in: .whitespacesAndNewlines)
                                                    let nonce = appleNonce
                                                    appleNonce = ""
                                                    Task {
                                                        await vm.signInWithOAuth(
                                                            provider: "apple",
                                                            idToken: idToken,
                                                            nonce: nonce,
                                                            displayName: formattedName.isEmpty ? nil : formattedName,
                                                            inviteToken: authMode == .invite ? inviteToken : nil
                                                        )
                                                    }
                                                case .failure(let error):
                                                    if (error as? ASAuthorizationError)?.code != .canceled {
                                                        vm.errorMessage = error.localizedDescription
                                                    }
                                                }
                                            }
                                            .signInWithAppleButtonStyle(isDark ? .white : .black)
                                            .frame(height: SankaButtonMetrics.height)
                                            .clipShape(RoundedRectangle(cornerRadius: SankaButtonMetrics.cornerRadius))
                                        }

                                        if supportsGoogleOAuth {
                                            Button {
                                                Task {
                                                    await vm.signInWithGoogle(inviteToken: authMode == .invite ? inviteToken : nil)
                                                }
                                            } label: {
                                                HStack(spacing: 10) {
                                                    GoogleGMarkView(size: 19)
                                                    Text("Continue with Google")
                                                        .font(.sanka(.subheadline, weight: .semibold))
                                                }
                                                .foregroundStyle(isDark ? Color.white : Color(red: 0.06, green: 0.09, blue: 0.16))
                                                .padding(.horizontal, 14)
                                                .padding(.vertical, 10)
                                                .frame(maxWidth: .infinity, minHeight: SankaButtonMetrics.height)
                                                .background(
                                                    RoundedRectangle(cornerRadius: SankaButtonMetrics.cornerRadius, style: .continuous)
                                                        .fill(isDark ? Color(.secondarySystemBackground) : Color.white)
                                                )
                                                .overlay(
                                                    RoundedRectangle(cornerRadius: SankaButtonMetrics.cornerRadius, style: .continuous)
                                                        .stroke(Color(.separator), lineWidth: 1)
                                                )
                                            }
                                            .buttonStyle(.plain)
                                            .disabled(vm.isLoading)
                                        }

                                        HStack(spacing: 10) {
                                            Rectangle().fill(Color(.separator)).frame(height: 1)
                                            Text("or with username")
                                                .font(.caption)
                                                .foregroundStyle(.secondary)
                                            Rectangle().fill(Color(.separator)).frame(height: 1)
                                        }
                                        .padding(.vertical, 2)
                                    }
                                }

                                if canSignUpWithUsername || !isOpenRegistration {
                                    HStack(spacing: 10) {
                                        Button("Sign In") { withAnimation { authMode = .signIn } }
                                            .buttonStyle(authMode == .signIn ? AnyButtonStyle(SankaPrimaryButtonStyle()) : AnyButtonStyle(SankaSecondaryButtonStyle()))
                                        if canSignUpWithUsername {
                                            Button("Create Account") { withAnimation { authMode = .signUp } }
                                                .buttonStyle(authMode == .signUp ? AnyButtonStyle(SankaPrimaryButtonStyle()) : AnyButtonStyle(SankaSecondaryButtonStyle()))
                                        } else {
                                            Button("Use Invite") { withAnimation { authMode = .invite } }
                                                .buttonStyle(authMode == .invite ? AnyButtonStyle(SankaPrimaryButtonStyle()) : AnyButtonStyle(SankaSecondaryButtonStyle()))
                                        }
                                    }
                                }

                                let effectiveMode: AuthMode = (authMode == .signUp && !canSignUpWithUsername) ? .signIn : authMode

                                if effectiveMode == .invite {
                                    SankaCodeField(text: $inviteToken, placeholder: "SNK-XXXX-XXXX or paste link", allowLinks: true)
                                        .frame(height: 22)
                                        .padding(12)
                                        .background(Color(.systemBackground), in: RoundedRectangle(cornerRadius: 12))
                                        .overlay(RoundedRectangle(cornerRadius: 12).stroke(Color(.separator), lineWidth: 1))
                                }
                                if effectiveMode == .signUp || effectiveMode == .invite {
                                    styledField("Display Name", text: $displayName)
                                }
                                styledField("Username", text: $username)
                                styledSecureField(effectiveMode == .signIn ? "Password" : "Password (min 8 chars)", text: $password)

                                switch effectiveMode {
                                case .signIn:
                                    Button {
                                        Task { await vm.login(username: username, password: password) }
                                    } label: {
                                        Label("Sign In", systemImage: "arrow.right.circle.fill")
                                    }
                                    .buttonStyle(SankaPrimaryButtonStyle())
                                case .signUp:
                                    Button {
                                        Task { await vm.registerOpen(username: username, displayName: displayName, password: password) }
                                    } label: {
                                        Label("Create Account", systemImage: "person.badge.plus.fill")
                                    }
                                    .buttonStyle(SankaPrimaryButtonStyle())
                                case .invite:
                                    Button {
                                        Task { await vm.registerWithInvite(token: inviteToken, username: username, displayName: displayName, password: password) }
                                    } label: {
                                        Label("Create Account", systemImage: "key.fill")
                                    }
                                    .buttonStyle(SankaPrimaryButtonStyle())
                                }

                                if effectiveMode == .signUp || effectiveMode == .invite || supportsAppleOAuth || supportsGoogleOAuth {
                                    HStack(spacing: 12) {
                                        if let url = URL(string: vm.privacyURL) {
                                            Link("Privacy Policy", destination: url)
                                        }
                                        if let url = URL(string: vm.termsURL) {
                                            Link("Terms of Service", destination: url)
                                        }
                                    }
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .frame(maxWidth: .infinity, alignment: .center)
                                }
                            }
                        }
                    } else if !showCustomServer {
                        SankaCard {
                            if vm.isLoading {
                                SankaStagedLoader(
                                    label: "Connecting to Sanka…",
                                    stillTryingLabel: "Still trying…",
                                    timeoutReason: "Couldn't reach Sanka right now. Check your connection and try again.",
                                    style: .centered,
                                    onRetry: {
                                        Task { await vm.checkServer(serverInput.isEmpty ? SankaViewModel.defaultCloudURL : serverInput) }
                                    }
                                )
                            } else {
                                Button {
                                    Task { await vm.checkServer(serverInput.isEmpty ? SankaViewModel.defaultCloudURL : serverInput) }
                                } label: {
                                    Label("Retry Connection", systemImage: "arrow.clockwise")
                                }
                                .buttonStyle(SankaPrimaryButtonStyle())
                            }
                        }
                    }

                    if let err = vm.errorMessage {
                        Text(err)
                            .font(.footnote.weight(.medium))
                            .foregroundStyle(.red)
                            .multilineTextAlignment(.center)
                            .frame(maxWidth: .infinity)
                    }

                    // Advanced → Self-hosted (hidden from consumer sign-in by default)
                    VStack(spacing: 10) {
                        Button {
                            SankaHaptics.tap()
                            withAnimation(.spring(response: 0.32, dampingFraction: 0.86)) {
                                showAdvanced.toggle()
                                if !showAdvanced { showCustomServer = false }
                            }
                        } label: {
                            HStack(spacing: 5) {
                                Text("Advanced")
                                Image(systemName: showAdvanced ? "chevron.up" : "chevron.down")
                                    .font(.caption2.weight(.bold))
                            }
                            .font(.footnote.weight(.medium))
                            .foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)

                        if showAdvanced {
                            SankaCard {
                                VStack(alignment: .leading, spacing: 10) {
                                    Text("Server Mode")
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(SankaColors.ink)

                                    HStack(spacing: 8) {
                                        let cloudActive = !showCustomServer && isCloudURL(vm.serverURL)
                                        Button {
                                            SankaHaptics.tap()
                                            withAnimation(.spring(response: 0.30, dampingFraction: 0.86)) {
                                                showCustomServer = false
                                                serverInput = ""
                                                if authMode == .invite { authMode = .signIn }
                                            }
                                            if !isCloudURL(vm.serverURL) || !vm.serverChecked {
                                                Task { await vm.checkServer(SankaViewModel.defaultCloudURL) }
                                            }
                                        } label: {
                                            Label("Sanka Cloud", systemImage: cloudActive ? "checkmark.circle.fill" : "icloud.fill")
                                        }
                                        .buttonStyle(cloudActive ? AnyButtonStyle(SankaPrimaryButtonStyle()) : AnyButtonStyle(SankaSecondaryButtonStyle()))

                                        Button {
                                            SankaHaptics.tap()
                                            withAnimation(.spring(response: 0.30, dampingFraction: 0.86)) {
                                                showCustomServer = true
                                                if isCloudURL(serverInput) { serverInput = "" }
                                            }
                                        } label: {
                                            Label("Self-hosted", systemImage: (!cloudActive) ? "checkmark.circle.fill" : "server.rack")
                                        }
                                        .buttonStyle((!cloudActive) ? AnyButtonStyle(SankaPrimaryButtonStyle()) : AnyButtonStyle(SankaSecondaryButtonStyle()))
                                    }

                                    Text(
                                        isCloudURL(vm.serverURL)
                                            ? "Currently using Sanka Cloud."
                                            : "Currently using Self-hosted (\(serverLabel))."
                                    )
                                    .font(.caption)
                                    .foregroundStyle(.secondary)

                                    if showCustomServer || !isCloudURL(vm.serverURL) {
                                        TextField("https://sanka.yourdomain.com", text: $serverInput)
                                            .textInputAutocapitalization(.never)
                                            .autocorrectionDisabled()
                                            .keyboardType(.URL)
                                            .padding(12)
                                            .background(Color(.systemBackground), in: RoundedRectangle(cornerRadius: 12))
                                            .overlay(RoundedRectangle(cornerRadius: 12).stroke(Color(.separator), lineWidth: 1))

                                        Button("Connect to Self-hosted Server") {
                                            Task { await vm.checkServer(serverInput) }
                                        }
                                        .buttonStyle(SankaPrimaryButtonStyle())

                                        if vm.serverChecked && !isCloudURL(vm.serverURL) {
                                            Text(vm.serverInitialized ? "Connected to \(serverLabel)" : "Fresh server • First user becomes Admin")
                                                .font(.caption.weight(.medium))
                                                .foregroundStyle(SankaColors.brandPrimary)
                                        }
                                    }
                                }
                            }
                            .transition(.opacity.combined(with: .move(edge: .top)))
                        }
                    }
                    .padding(.top, 4)
                }
                .frame(maxWidth: 460)
                .padding(.horizontal, 24)
                .padding(.vertical, 30)
                .frame(maxWidth: .infinity)
            }
        }
        .coordinateSpace(name: "onboardingRoot")
        .onPreferenceChange(OnboardingIconCenterKey.self) { pt in
            guard let pt else { return }
            if let cur = iconCenter, hypot(pt.x - cur.x, pt.y - cur.y) < 0.5 { return }
            iconCenter = pt
        }
        .onAppear {
            let initial = vm.serverURL.isEmpty ? SankaViewModel.defaultCloudURL : vm.serverURL
            if isCloudURL(initial) {
                serverInput = ""
            } else {
                serverInput = initial
            }
            if !vm.pendingInviteToken.isEmpty {
                inviteToken = vm.pendingInviteToken
                authMode = .invite
            }
            if !vm.serverChecked {
                Task {
                    await vm.checkServer(initial)
                    if vm.registrationMode == "open" && authMode == .invite && inviteToken.isEmpty {
                        authMode = vm.passwordSignupEnabled ? .signUp : .signIn
                    }
                }
            }
        }
        .onChange(of: vm.pendingInviteToken) { _, newValue in
            if !newValue.isEmpty {
                inviteToken = newValue
                authMode = .invite
            }
        }
    }

    private func styledField(_ placeholder: String, text: Binding<String>) -> some View {
        TextField(placeholder, text: text)
            .textInputAutocapitalization(.never)
            .autocorrectionDisabled()
            .padding(12)
            .background(Color(.systemBackground), in: RoundedRectangle(cornerRadius: 12))
            .overlay(RoundedRectangle(cornerRadius: 12).stroke(Color(.separator), lineWidth: 1))
    }

    private func styledSecureField(_ placeholder: String, text: Binding<String>) -> some View {
        SecureField(placeholder, text: text)
            .padding(12)
            .background(Color(.systemBackground), in: RoundedRectangle(cornerRadius: 12))
            .overlay(RoundedRectangle(cornerRadius: 12).stroke(Color(.separator), lineWidth: 1))
    }
}

/// Official 4-color Google "G" vector logo rendered natively via SwiftUI Canvas.
private struct GoogleGMarkView: View {
    let size: CGFloat

    var body: some View {
            Canvas { ctx, sz in
                let s = min(sz.width, sz.height)
                let center = CGPoint(x: sz.width / 2, y: sz.height / 2)
                let strokeW = s * 0.21
                let r = (s - strokeW) / 2

                func arc(from startDeg: Double, to endDeg: Double, color: Color) {
                    var p = Path()
                    p.addArc(center: center, radius: r, startAngle: .degrees(startDeg), endAngle: .degrees(endDeg), clockwise: false)
                    ctx.stroke(p, with: .color(color), style: StrokeStyle(lineWidth: strokeW, lineCap: .butt))
                }

                // Red (top-left to top-right), Yellow (left), Green (bottom), Blue (right + horizontal bar)
                arc(from: -145, to: -42, color: Color(red: 0.918, green: 0.263, blue: 0.208))
                arc(from: 138, to: 218, color: Color(red: 0.984, green: 0.737, blue: 0.020))
                arc(from: 36, to: 142, color: Color(red: 0.204, green: 0.659, blue: 0.325))
                arc(from: -6, to: 42, color: Color(red: 0.259, green: 0.522, blue: 0.957))

                let barRect = CGRect(
                    x: center.x - s * 0.01,
                    y: center.y - strokeW * 0.48,
                    width: r + strokeW * 0.48,
                    height: strokeW * 0.96
                )
                ctx.fill(Path(barRect), with: .color(Color(red: 0.259, green: 0.522, blue: 0.957)))
            }
            .frame(width: size, height: size)
            .accessibilityHidden(true)
    }
}

private struct OnboardingIconCenterKey: PreferenceKey {
    static var defaultValue: CGPoint? = nil
    static func reduce(value: inout CGPoint?, nextValue: () -> CGPoint?) {
        if let next = nextValue() { value = next }
    }
}

/// Ambient radar rings, sonar ripples, and orbiting friend beacons behind Login and Server Selection.
private struct OnboardingRadarBackdrop: View {
    let seconds: Double
    let isDark: Bool
    var focalCenter: CGPoint? = nil

    private static let blue = Color(hex: "#448AFF")
    private static let coral = Color(hex: "#EA4335")
    private static let amber = Color(hex: "#F59E0B")
    private static let green = SankaColors.activityWalking

    private func circle(_ cx: Double, _ cy: Double, _ r: Double) -> Path {
        Path(ellipseIn: CGRect(x: cx - r, y: cy - r, width: r * 2, height: r * 2))
    }

    var body: some View {
        Canvas { ctx, size in
            let cx: Double = focalCenter.map { Double($0.x) } ?? Double(size.width * 0.5)
            let cy: Double = focalCenter.map { Double($0.y) } ?? Double(min(size.height * 0.28, 138.0))
            let center = CGPoint(x: cx, y: cy)

            let glowRadius = 290.0
            ctx.fill(
                circle(cx, cy, glowRadius),
                with: .radialGradient(
                    Gradient(stops: [
                        .init(color: Self.blue.opacity(isDark ? 0.15 : 0.10), location: 0),
                        .init(color: Self.coral.opacity(isDark ? 0.08 : 0.05), location: 0.48),
                        .init(color: .clear, location: 1)
                    ]),
                    center: center,
                    startRadius: 0,
                    endRadius: glowRadius
                )
            )

            // Subtle map crosshair lines
            let axisAlpha = isDark ? 0.06 : 0.05
            let axisLen = 270.0
            var hLine = Path()
            hLine.move(to: CGPoint(x: cx - axisLen, y: cy))
            hLine.addLine(to: CGPoint(x: cx + axisLen, y: cy))
            ctx.stroke(hLine, with: .color(Self.blue.opacity(axisAlpha)), lineWidth: 1)

            var vLine = Path()
            vLine.move(to: CGPoint(x: cx, y: max(0, cy - axisLen)))
            vLine.addLine(to: CGPoint(x: cx, y: cy + axisLen))
            ctx.stroke(vLine, with: .color(Self.blue.opacity(axisAlpha)), lineWidth: 1)

            // Three concentric radar rings
            let r1 = 82.0
            let r2 = 148.0
            let r3 = 222.0
            let ringAlpha = isDark ? 0.18 : 0.13
            ctx.stroke(circle(cx, cy, r1), with: .color(Self.blue.opacity(ringAlpha)), lineWidth: 1.2)
            ctx.stroke(circle(cx, cy, r2), with: .color(Self.coral.opacity(ringAlpha * 0.85)), style: StrokeStyle(lineWidth: 1.1, dash: [8, 8]))
            ctx.stroke(circle(cx, cy, r3), with: .color(Self.blue.opacity(ringAlpha * 0.65)), lineWidth: 1.0)

            // Two staggered sonar waves expanding outward
            let period = 4.8
            for waveIdx in 0...1 {
                let phase = ((seconds / period) + Double(waveIdx) * 0.5).truncatingRemainder(dividingBy: 1.0)
                let waveR = 46.0 + (r3 - 34.0) * phase
                let waveAlpha = (1 - phase) * (1 - phase) * (isDark ? 0.28 : 0.22)
                let tint = waveIdx == 0 ? Self.blue : Self.coral
                ctx.stroke(circle(cx, cy, waveR), with: .color(tint.opacity(waveAlpha)), lineWidth: 1.8 - 0.9 * phase)
            }

            // Orbiting friend beacons along the radar rings
            let beacons: [(Double, Double, Double, Color)] = [
                (r1, seconds * 0.38 - 0.55, 4.5, Self.blue),
                (r2, -seconds * 0.24 + 2.35, 4.0, Self.amber),
                (r3, seconds * 0.16 + 0.85, 4.2, Self.green)
            ]
            for (radius, angle, dotR, color) in beacons {
                let bx = cx + radius * cos(angle)
                let by = cy + radius * sin(angle)
                let south = max(0, sin(angle))
                let vis = min(1, max(0.25, 1 - 0.72 * south * south))
                ctx.fill(circle(bx, by, dotR * 2.4), with: .color(color.opacity((isDark ? 0.26 : 0.20) * vis)))
                ctx.fill(circle(bx, by, dotR + 1.4), with: .color(.white.opacity(0.92 * vis)))
                ctx.fill(circle(bx, by, dotR), with: .color(color.opacity(vis)))
            }
        }
    }
}

/// Centered Sanka icon badge + title + clear Sanka Cloud / Self-hosted indicator.
private struct OnboardingHeroHeader: View {
    let seconds: Double
    let isDark: Bool
    let isSelfHosted: Bool
    let serverHost: String

    var body: some View {
        let tileBg = isDark ? Color(hex: "#21252B") : Color.white
        let border = isDark ? Color.white.opacity(0.14) : Color(hex: "#0F131A").opacity(0.10)
        let modeTint = isSelfHosted ? SankaColors.ghostViolet : SankaColors.activityWalking

        VStack(spacing: 10) {
            Canvas { ctx, size in
                let unit = min(size.width, size.height) / 108.0
                let floatY = sin(seconds * 1.8) * 1.2

                var g = ctx
                g.scaleBy(x: unit, y: unit)
                g.translateBy(x: 54, y: 54)
                g.scaleBy(x: 1.24, y: 1.24)
                g.translateBy(x: -54, y: -54)
                g.translateBy(x: 0, y: floatY)
                g.draw(Image("SankaMark"), in: SankaSplashOverlay.markBounds)
            }
            .frame(width: 88, height: 88)
            .background(
                GeometryReader { geo in
                    let f = geo.frame(in: .named("onboardingRoot"))
                    Color.clear.preference(key: OnboardingIconCenterKey.self, value: CGPoint(x: f.midX, y: f.midY))
                }
            )
            .background(tileBg, in: RoundedRectangle(cornerRadius: 24, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 24, style: .continuous).stroke(border, lineWidth: 1))
            .shadow(color: .black.opacity(isDark ? 0 : 0.08), radius: 12, y: 4)
            .accessibilityLabel("Sanka Icon")

            VStack(spacing: 4) {
                Text("Sanka")
                    .font(.sanka(30, weight: .bold))
                    .foregroundStyle(SankaColors.ink)
                Text("\"Saan ka?\" — Private friend location sharing")
                    .font(.subheadline)
                    .foregroundStyle(SankaColors.muted)
                    .multilineTextAlignment(.center)
            }

            HStack(spacing: 6) {
                Image(systemName: isSelfHosted ? "server.rack" : "icloud.fill")
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(modeTint)
                Text(isSelfHosted ? "Self-hosted · \(serverHost)" : "Sanka Cloud")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(SankaColors.ink)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 5)
            .background(modeTint.opacity(isDark ? 0.18 : 0.12), in: Capsule())
            .overlay(Capsule().stroke(modeTint.opacity(0.32), lineWidth: 1))
        }
        .frame(maxWidth: .infinity)
        .padding(.bottom, 4)
    }
}

private struct AnyButtonStyle: ButtonStyle {
    private let bodyBuilder: (Configuration) -> AnyView
    init<S: ButtonStyle>(_ style: S) {
        self.bodyBuilder = { AnyView(style.makeBody(configuration: $0)) }
    }
    func makeBody(configuration: Configuration) -> AnyView {
        bodyBuilder(configuration)
    }
}
