import SwiftUI

struct OnboardingView: View {
    @ObservedObject var vm: SankaViewModel

    @State private var serverInput: String = ""
    @State private var useInviteTab: Bool = false
    @State private var inviteToken: String = ""
    @State private var username: String = ""
    @State private var displayName: String = ""
    @State private var password: String = ""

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

                SankaCard {
                    Text("1. Your Sanka Server")
                        .font(.headline)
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

                if vm.serverChecked {
                    SankaCard {
                        if !vm.serverInitialized {
                            Text("2. Create Admin Account")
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
                                Button("Sign In") { withAnimation { useInviteTab = false } }
                                    .buttonStyle(useInviteTab ? AnyButtonStyle(SankaSecondaryButtonStyle()) : AnyButtonStyle(SankaPrimaryButtonStyle()))
                                Button("Use Invite") { withAnimation { useInviteTab = true } }
                                    .buttonStyle(useInviteTab ? AnyButtonStyle(SankaPrimaryButtonStyle()) : AnyButtonStyle(SankaSecondaryButtonStyle()))
                            }

                            if useInviteTab {
                                SankaCodeField(text: $inviteToken, placeholder: "SNK-XXXX-XXXX or paste link", allowLinks: true)
                                    .frame(height: 22)
                                    .padding(12)
                                    .background(Color(.systemBackground), in: RoundedRectangle(cornerRadius: 12))
                                    .overlay(RoundedRectangle(cornerRadius: 12).stroke(Color(.separator), lineWidth: 1))
                                styledField("Display Name", text: $displayName)
                            }
                            styledField("Username", text: $username)
                            styledSecureField("Password", text: $password)

                            if useInviteTab {
                                Button {
                                    Task { await vm.registerWithInvite(token: inviteToken, username: username, displayName: displayName, password: password) }
                                } label: {
                                    Label("Create Account", systemImage: "key.fill")
                                }
                                .buttonStyle(SankaPrimaryButtonStyle())
                            } else {
                                Button {
                                    Task { await vm.login(username: username, password: password) }
                                } label: {
                                    Label("Sign In", systemImage: "arrow.right.circle.fill")
                                }
                                .buttonStyle(SankaPrimaryButtonStyle())
                            }
                        }
                    }
                }

                if let err = vm.errorMessage {
                    Text(err)
                        .font(.footnote.weight(.medium))
                        .foregroundStyle(.red)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
            .frame(maxWidth: 460)
            .padding(24)
            .frame(maxWidth: .infinity)
        }
        .background(SankaColors.bgCanvas.ignoresSafeArea())
        .onAppear {
            serverInput = vm.serverURL.isEmpty ? "https://" : vm.serverURL
            if !vm.pendingInviteToken.isEmpty {
                inviteToken = vm.pendingInviteToken
                useInviteTab = true
            }
        }
        .onChange(of: vm.pendingInviteToken) { _, newValue in
            if !newValue.isEmpty {
                inviteToken = newValue
                useInviteTab = true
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
