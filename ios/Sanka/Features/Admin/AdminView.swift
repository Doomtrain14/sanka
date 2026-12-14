import SwiftUI
import UIKit

struct AdminView: View {
    @ObservedObject var vm: SankaViewModel
    @State private var label: String = ""
    @State private var ttlHours: Int = 72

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

                Text("Invite Links (\(vm.adminInvites.count))").font(.headline)
                ForEach(vm.adminInvites) { inv in
                    let revoked = inv.revokedAt != nil
                    let usedUp = inv.useCount >= inv.maxUses
                    SankaCard(padding: 14) {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(inv.label.isEmpty ? inv.shortCode : "\(inv.shortCode) • \(inv.label)")
                                    .font(.subheadline.weight(.semibold))
                                Text("Used \(inv.useCount)/\(inv.maxUses) • \(revoked ? "Revoked" : (usedUp ? "Redeemed" : "Active"))")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                            if !revoked && !usedUp {
                                Button(role: .destructive) {
                                    Task { await vm.revokeAdminInvite(inv.id) }
                                } label: {
                                    Image(systemName: "nosign")
                                }
                            }
                        }
                    }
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
        }
        .background(SankaColors.bgCanvas.ignoresSafeArea())
    }
}
