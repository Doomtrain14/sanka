import SwiftUI
import UIKit

struct AdminView: View {
    @ObservedObject var vm: SankaViewModel
    @State private var label: String = ""
    @State private var ttlHours: Int = 72
    @State private var confirmDeleteAll = false
    @State private var confirmDeleteActive: AdminInviteDto?

    private var inactiveCount: Int { vm.adminInvites.filter { Self.status(of: $0) != "Active" }.count }

    static func status(of inv: AdminInviteDto) -> String {
        if inv.revokedAt != nil { return "Revoked" }
        if inv.useCount >= inv.maxUses { return "Redeemed" }
        if let exp = SankaFormatting.parseISO(inv.expiresAt), exp < Date() { return "Expired" }
        return "Active"
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                SankaRadarHeroCard(
                    title: "Admin Console",
                    subtitle: "Zero-trust user invites & accounts — locations stay strictly private unless shared in a group",
                    symbol: "shield.checkered",
                    badge: "\(vm.adminUsers.count) users"
                )

                SankaCard {
                    Text("Generate User Creation Link").font(.headline)
                    TextField("Note / Recipient (optional)", text: $label)
                        .padding(12)
                        .background(Color(.systemBackground), in: RoundedRectangle(cornerRadius: 12))

                    Picker("Expiry", selection: $ttlHours) {
                        Text("24h").tag(24)
                        Text("3 days").tag(72)
                        Text("7 days").tag(168)
                    }
                    .pickerStyle(.segmented)

                    Button {
                        let note = label
                        label = ""
                        Task { await vm.createAdminInvite(label: note, ttlHours: ttlHours) }
                    } label: {
                        Label("Create User Creation Link", systemImage: "link.badge.plus")
                    }
                    .buttonStyle(SankaPrimaryButtonStyle())

                    if let inv = vm.latestCreatedInvite {
                        let resolvedURL: String = {
                            let base = SankaAPIClient.normalizeServerURL(vm.serverURL)
                            if let tok = inv.token, !tok.isEmpty, !base.isEmpty {
                                return "\(base)/invite/\(tok)"
                            }
                            if let raw = inv.inviteURL, !raw.isEmpty {
                                let extracted = SankaFormatting.extractInviteToken(raw)
                                if !extracted.isEmpty, !base.isEmpty {
                                    return "\(base)/invite/\(extracted)"
                                }
                                return raw
                            }
                            return ""
                        }()
                        if !resolvedURL.isEmpty {
                            Divider().padding(.vertical, 6)
                            VStack(spacing: 10) {
                                QrCodeView(content: resolvedURL, size: 170)
                                Text(inv.shortCode).font(.headline.monospaced())
                                Text(resolvedURL)
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                                    .multilineTextAlignment(.center)
                                HStack(spacing: 10) {
                                    Button {
                                        UIPasteboard.general.string = resolvedURL
                                        vm.bannerMessage = "Invite link copied"
                                    } label: {
                                        Label("Copy Link", systemImage: "doc.on.doc")
                                    }
                                    .buttonStyle(SankaSecondaryButtonStyle())

                                    ShareLink(item: "Create your Sanka account:\n\(resolvedURL)\n\nOr enter code: \(inv.shortCode)") {
                                        Label("Share", systemImage: "square.and.arrow.up")
                                    }
                                    .buttonStyle(SankaPrimaryButtonStyle())
                                }
                            }
                            .frame(maxWidth: .infinity)
                        }
                    }
                }

                HStack {
                    Text("Invite Links (\(vm.adminInvites.count))").font(.headline)
                    Spacer()
                    if !vm.adminInvites.isEmpty {
                        Menu {
                            Button {
                                Task { await vm.clearAdminInvites(onlyInactive: true) }
                            } label: {
                                Label("Clear used & expired (\(inactiveCount))", systemImage: "clock.arrow.circlepath")
                            }
                            .disabled(inactiveCount == 0)
                            Button(role: .destructive) {
                                confirmDeleteAll = true
                            } label: {
                                Label("Delete all links", systemImage: "trash")
                            }
                        } label: {
                            Label("Clear", systemImage: "sparkles")
                                .font(.sanka(14, weight: .semibold))
                        }
                    }
                }
                if vm.adminInvites.isEmpty {
                    Text("No invite links. Create one above to add someone to Sanka.")
                        .font(.sanka(13))
                        .foregroundStyle(SankaColors.muted)
                }
                ForEach(vm.adminInvites) { inv in
                    let status = Self.status(of: inv)
                    let statusColor: Color = status == "Active" ? SankaColors.activityWalking : (status == "Redeemed" ? SankaColors.brandPrimary : SankaColors.muted)
                    SankaCard(padding: 12) {
                        HStack(spacing: 8) {
                            VStack(alignment: .leading, spacing: 4) {
                                Text(inv.label.isEmpty ? inv.shortCode : "\(inv.shortCode) • \(inv.label)")
                                    .font(.subheadline.weight(.semibold))
                                    .lineLimit(1)
                                HStack(spacing: 6) {
                                    Text(status)
                                        .font(.sanka(11, weight: .semibold))
                                        .foregroundStyle(statusColor)
                                        .padding(.horizontal, 6)
                                        .padding(.vertical, 1)
                                        .background(statusColor.opacity(0.14), in: RoundedRectangle(cornerRadius: 6, style: .continuous))
                                        .overlay(RoundedRectangle(cornerRadius: 6, style: .continuous).stroke(statusColor.opacity(0.30), lineWidth: 1))
                                    Text("Used \(inv.useCount)/\(inv.maxUses)")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                            }
                            Spacer()
                            if status == "Active" {
                                Button {
                                    Task { await vm.revokeAdminInvite(inv.id) }
                                } label: {
                                    Image(systemName: "nosign")
                                        .font(.system(size: 16, weight: .semibold))
                                        .foregroundStyle(SankaColors.muted)
                                        .frame(width: 36, height: 36)
                                }
                                .accessibilityLabel("Revoke invite")
                            }
                            Button {
                                if status == "Active" {
                                    confirmDeleteActive = inv
                                } else {
                                    Task { await vm.deleteAdminInvite(inv.id) }
                                }
                            } label: {
                                Image(systemName: "trash")
                                    .font(.system(size: 16, weight: .semibold))
                                    .foregroundStyle(SankaColors.photoPinRed)
                                    .frame(width: 36, height: 36)
                            }
                            .accessibilityLabel("Delete invite")
                        }
                    }
                    .transition(.asymmetric(insertion: .opacity, removal: .move(edge: .trailing).combined(with: .opacity)))
                }

                Text("Accounts (\(vm.adminUsers.count))").font(.headline)
                ForEach(vm.adminUsers) { u in
                    SankaCard(padding: 14) {
                        HStack(spacing: 12) {
                            MemberAvatarView(
                                displayName: u.displayName,
                                colorHex: u.avatarColor,
                                avatarURL: AvatarImageCache.resolveFullURL(serverURL: vm.serverURL, avatarURL: u.avatarURL),
                                size: 38
                            )
                            VStack(alignment: .leading, spacing: 2) {
                                Text(u.displayName).font(.subheadline.weight(.semibold))
                                Text("@\(u.username) • \(u.role)")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                            if u.id != vm.currentUser?.id {
                                Toggle("", isOn: Binding(
                                    get: { u.isActive },
                                    set: { val in Task { await vm.setUserActive(id: u.id, active: val) } }
                                ))
                                .labelsHidden()
                                .tint(SankaColors.brandPrimary)
                            }
                        }
                    }
                }
            }
            .padding(16)
            .animation(.spring(response: 0.32, dampingFraction: 0.86), value: vm.adminInvites.map(\.id))
        }
        .background(SankaColors.bgCanvas.ignoresSafeArea())
        .confirmationDialog("Delete all invite links?", isPresented: $confirmDeleteAll, titleVisibility: .visible) {
            Button("Delete all", role: .destructive) {
                Task { await vm.clearAdminInvites(onlyInactive: false) }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Every user creation link and code is removed, including active ones.")
        }
        .confirmationDialog(
            "Delete active link?",
            isPresented: Binding(get: { confirmDeleteActive != nil }, set: { if !$0 { confirmDeleteActive = nil } }),
            titleVisibility: .visible,
            presenting: confirmDeleteActive
        ) { inv in
            Button("Delete \(inv.shortCode)", role: .destructive) {
                Task { await vm.deleteAdminInvite(inv.id) }
            }
            Button("Cancel", role: .cancel) {}
        } message: { _ in
            Text("This link still works. Deleting it stops anyone from using it to create an account.")
        }
        .task { await vm.loadAdminData() }
    }
}
