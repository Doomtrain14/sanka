import SwiftUI

struct OnboardingView: View {
    @ObservedObject var vm: SankaViewModel

    @State private var serverInput: String = ""
    @State private var showCustomServer: Bool = false
    @State private var authMode: AuthMode = .signIn
    @State private var inviteToken: String = ""
    @State private var username: String = ""
    @State private var displayName: String = ""
    @State private var password: String = ""

    enum AuthMode {
        case signIn, signUp, invite
    }

    private var isOpenRegistration: Bool {
        vm.registrationMode == "open"
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                HStack(spacing: 14) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 16, style: .continuous)
                            .fill(LinearGradient(colors: [SankaColors.brandPrimary, SankaColors.brandSecondary], startPoint: .topLeading, endPoint: .bottomTrailing))
                            .frame(width: 60, height: 60)
                        Image(systemName: "location.circle.fill")
                            .font(.system(size: 30))
                            .foregroundStyle(.white)
                    }
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Sanka")
                            .font(.title.bold())
                        Text("\"Saan ka?\" — Private friend tracking")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                }

                if showCustomServer {
                    SankaCard {
                        HStack {
                            Text("Self-Hosted Server").font(.headline)
                            Spacer()
                            Button("Use Sanka Cloud") {
                                withAnimation {
                                    showCustomServer = false
                                    serverInput = SankaViewModel.defaultCloudURL
                                }
                                Task { await vm.checkServer(SankaViewModel.defaultCloudURL) }
                            }
                            .font(.caption.weight(.semibold))
                        }

                        TextField("https://sanka.yourdomain.com", text: $serverInput)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .keyboardType(.URL)
                            .padding(12)
                            .background(Color(.systemBackground), in: RoundedRectangle(cornerRadius: 12))
                            .overlay(RoundedRectangle(cornerRadius: 12).stroke(Color(.separator), lineWidth: 1))

                        Button {
                            Task { await vm.checkServer(serverInput) }
                        } label: {
                            Label(vm.serverChecked ? "Reconnect Server" : "Connect to Server", systemImage: "checkmark.icloud.fill")
                        }
                        .buttonStyle(SankaPrimaryButtonStyle())

                        if vm.serverChecked {
                            Text(vm.serverInitialized ? "Connected • Server v\(vm.serverVersion)" : "Fresh server detected • First user becomes Admin")
                                .font(.caption.weight(.medium))
                                .foregroundStyle(SankaColors.brandPrimary)
                        }
                    }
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
                            HStack(spacing: 10) {
                                Button("Sign In") { withAnimation { authMode = .signIn } }
                                    .buttonStyle(authMode == .signIn ? AnyButtonStyle(SankaPrimaryButtonStyle()) : AnyButtonStyle(SankaSecondaryButtonStyle()))
                                if isOpenRegistration {
                                    Button("Create Account") { withAnimation { authMode = .signUp } }
                                        .buttonStyle(authMode == .signUp ? AnyButtonStyle(SankaPrimaryButtonStyle()) : AnyButtonStyle(SankaSecondaryButtonStyle()))
                                } else {
                                    Button("Use Invite") { withAnimation { authMode = .invite } }
                                        .buttonStyle(authMode == .invite ? AnyButtonStyle(SankaPrimaryButtonStyle()) : AnyButtonStyle(SankaSecondaryButtonStyle()))
                                }
                            }

                            if authMode == .invite {
                                SankaCodeField(text: $inviteToken, placeholder: "SNK-XXXX-XXXX or paste link", allowLinks: true)
                                    .frame(height: 22)
                                    .padding(12)
                                    .background(Color(.systemBackground), in: RoundedRectangle(cornerRadius: 12))
                                    .overlay(RoundedRectangle(cornerRadius: 12).stroke(Color(.separator), lineWidth: 1))
                            }
                            if authMode == .signUp || authMode == .invite {
                                styledField("Display Name", text: $displayName)
                            }
                            styledField("Username", text: $username)
                            styledSecureField(authMode == .signIn ? "Password" : "Password (min 8 chars)", text: $password)

                            switch authMode {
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

                            if authMode == .signUp || authMode == .invite {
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
                            HStack(spacing: 10) {
                                ProgressView()
                                Text("Connecting to Sanka Cloud...")
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                            }
                            .frame(maxWidth: .infinity, alignment: .center)
                            .padding(.vertical, 8)
                        } else {
                            Button {
                                Task { await vm.checkServer(serverInput) }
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
                        .frame(maxWidth: .infinity, alignment: .leading)
                }

                if !showCustomServer {
                    Button {
                        withAnimation { showCustomServer = true }
                    } label: {
                        Label("Self-hosting? Connect to a custom server", systemImage: "server.rack")
                            .font(.footnote.weight(.medium))
                            .foregroundStyle(.secondary)
                    }
                    .padding(.top, 4)
                }
            }
            .frame(maxWidth: 460)
            .padding(24)
            .frame(maxWidth: .infinity)
        }
        .background(SankaColors.bgCanvas.ignoresSafeArea())
        .onAppear {
            let initial = vm.serverURL.isEmpty ? SankaViewModel.defaultCloudURL : vm.serverURL
            serverInput = initial
            if initial != SankaViewModel.defaultCloudURL {
                showCustomServer = true
            }
            if !vm.pendingInviteToken.isEmpty {
                inviteToken = vm.pendingInviteToken
                authMode = .invite
                showCustomServer = true
            }
            if !vm.serverChecked {
                Task {
                    await vm.checkServer(initial)
                    if vm.registrationMode == "open" && authMode == .invite && inviteToken.isEmpty {
                        authMode = .signUp
                    }
                }
            }
        }
        .onChange(of: vm.pendingInviteToken) { _, newValue in
            if !newValue.isEmpty {
                inviteToken = newValue
                authMode = .invite
                showCustomServer = true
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

private struct AnyButtonStyle: ButtonStyle {
    private let bodyBuilder: (Configuration) -> AnyView
    init<S: ButtonStyle>(_ style: S) {
        self.bodyBuilder = { AnyView(style.makeBody(configuration: $0)) }
    }
    func makeBody(configuration: Configuration) -> AnyView {
        bodyBuilder(configuration)
    }
}
