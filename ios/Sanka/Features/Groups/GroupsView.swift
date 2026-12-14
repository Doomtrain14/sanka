import SwiftUI
import UIKit

struct GroupsView: View {
    @ObservedObject var vm: SankaViewModel

    @State private var showCreateSheet = false
    @State private var showJoinSheet = false
    @State private var newGroupName = ""
    @State private var newGroupIcon = "people"
    @State private var newGroupColor = "#0D9488"
    @State private var joinCodeInput = ""
    @State private var inviteGroup: GroupDto?
    @State private var inviteUsername = ""

    private let groupIcons = ["people", "family", "car", "work", "heart", "flight"]
    private let groupColors = ["#0D9488", "#4F46E5", "#10B981", "#F59E0B", "#E11D48", "#06B6D4"]

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            SankaRadarHeroCard(
                title: "Private Groups",
                subtitle: "Invite-only circles with independent location & device sharing controls",
                symbol: "person.3.fill",
                badge: "\(vm.groups.count) groups"
            )

            HStack(spacing: 10) {
                Button {
                    showCreateSheet = true
                } label: {
                    Label("Create Group", systemImage: "person.badge.plus")
                }
                .buttonStyle(SankaPrimaryButtonStyle())

                Button {
                    showJoinSheet = true
                } label: {
                    Label("Join Code", systemImage: "key.fill")
                }
                .buttonStyle(SankaSecondaryButtonStyle())
            }

            ScrollView {
                LazyVStack(spacing: 12) {
                    if !vm.incomingGroupInvites.isEmpty {
                        Text("Pending Invitations")
                            .font(.headline)
                            .frame(maxWidth: .infinity, alignment: .leading)
                        ForEach(vm.incomingGroupInvites) { inv in
                            SankaCard {
                                Text(inv.groupName ?? "Private Group").font(.headline)
                                Text("Invited by \(inv.invitedByName ?? "Member")")
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                                HStack(spacing: 10) {
                                    Button("Decline") {
                                        Task { await vm.respondGroupInvite(id: inv.id, accept: false, sharingEnabled: false) }
                                    }
                                    .buttonStyle(SankaSecondaryButtonStyle())
                                    Button {
                                        Task { await vm.respondGroupInvite(id: inv.id, accept: true, sharingEnabled: true) }
                                    } label: {
                                        Label("Accept & Share", systemImage: "checkmark")
                                    }
                                    .buttonStyle(SankaPrimaryButtonStyle())
                                }
                            }
                        }
                    }

                    if vm.groups.isEmpty {
                        SankaCard {
                            Text("No private groups yet").font(.headline)
                            Text("Create a private group for friends, family, or trips and invite members by username or expiring join code.")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                        }
                    } else {
                        ForEach(vm.groups) { grp in
                            let accent = Color(hex: grp.accentColor)
                            SankaCard {
                                HStack(spacing: 12) {
                                    Image(systemName: SankaIconCatalog.groupSymbol(grp.icon))
                                        .font(.body.weight(.semibold))
                                        .foregroundStyle(accent)
                                        .frame(width: 44, height: 44)
                                        .background(accent.opacity(0.15), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                                    VStack(alignment: .leading, spacing: 3) {
                                        HStack(spacing: 5) {
                                            Text(grp.name).font(.headline)
                                            Image(systemName: "lock.fill")
                                                .font(.caption2)
                                                .foregroundStyle(.secondary)
                                        }
                                        Text("\(grp.memberCount) member(s) • \(grp.myRole.capitalized)")
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                    }
                                    Spacer()
                                    Toggle("", isOn: Binding(
                                        get: { grp.mySharingEnabled },
                                        set: { val in Task { await vm.toggleGroupSharing(groupId: grp.id, enabled: val) } }
                                    ))
                                    .labelsHidden()
                                    .tint(SankaColors.brandPrimary)
                                }

                                Text(grp.mySharingEnabled ? "Sharing live location & device info in this group" : "Sharing paused in this group")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)

                                HStack(spacing: 10) {
                                    Button {
                                        vm.selectGroup(grp.id)
                                        vm.activeTab = .map
                                    } label: {
                                        Label("View Map", systemImage: "map.fill")
                                    }
                                    .buttonStyle(SankaSecondaryButtonStyle())

                                    if grp.myRole == "owner" || grp.myRole == "admin" {
                                        Button {
                                            vm.latestGroupJoinCode = nil
                                            inviteUsername = ""
                                            inviteGroup = grp
                                        } label: {
                                            Label("Invite", systemImage: "person.badge.plus")
                                        }
                                        .buttonStyle(SankaPrimaryButtonStyle())
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        .padding(16)
        .background(SankaColors.bgCanvas.ignoresSafeArea())
        .sheet(isPresented: $showCreateSheet) {
            NavigationStack {
                VStack(spacing: 16) {
                    TextField("Group Name (Family, Squad…)", text: $newGroupName)
                        .padding(12)
                        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 12))

                    HStack(spacing: 8) {
                        ForEach(groupIcons, id: \.self) { ic in
                            let sel = newGroupIcon == ic
                            Button { newGroupIcon = ic } label: {
                                Image(systemName: SankaIconCatalog.groupSymbol(ic))
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(sel ? .white : .secondary)
                                    .frame(maxWidth: .infinity)
                                    .frame(height: 38)
                                    .background(sel ? Color(hex: newGroupColor) : Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 10))
                            }
                        }
                    }

                    HStack(spacing: 12) {
                        ForEach(groupColors, id: \.self) { hex in
                            Circle()
                                .fill(Color(hex: hex))
                                .frame(width: 28, height: 28)
                                .overlay(Circle().stroke(Color.primary, lineWidth: newGroupColor == hex ? 2.5 : 0))
                                .onTapGesture { newGroupColor = hex }
                        }
                        Spacer()
                    }

                    Button("Create Private Group") {
                        let name = newGroupName.trimmingCharacters(in: .whitespacesAndNewlines)
                        guard !name.isEmpty else { return }
                        Task {
                            await vm.createGroup(name: name, icon: newGroupIcon, accentColor: newGroupColor)
                            newGroupName = ""
                            showCreateSheet = false
                        }
                    }
                    .buttonStyle(SankaPrimaryButtonStyle())
                    Spacer()
                }
                .padding(20)
                .navigationTitle("New Private Group")
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { showCreateSheet = false } } }
            }
            .presentationDetents([.medium])
        }
        .sheet(isPresented: $showJoinSheet) {
            NavigationStack {
                VStack(spacing: 16) {
                    TextField("Private Join Code (GRP-XXXX-XXXX)", text: Binding(
                        get: { joinCodeInput },
                        set: { joinCodeInput = SankaFormatting.formatAutoHyphenCode($0, allowLinks: false) }
                    ))
                        .textInputAutocapitalization(.characters)
                        .autocorrectionDisabled()
                        .padding(12)
                        .background(SankaColors.bgSurface, in: RoundedRectangle(cornerRadius: 10))
                        .overlay(RoundedRectangle(cornerRadius: 10).stroke(SankaColors.borderStrong, lineWidth: 1))
                    Button("Join Group") {
                        let code = joinCodeInput.trimmingCharacters(in: .whitespacesAndNewlines)
                        guard !code.isEmpty else { return }
                        Task {
                            await vm.joinGroupByCode(code)
                            joinCodeInput = ""
                            showJoinSheet = false
                        }
                    }
                    .buttonStyle(SankaPrimaryButtonStyle())
                    Spacer()
                }
                .padding(20)
                .navigationTitle("Join Private Group")
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { showJoinSheet = false } } }
            }
            .presentationDetents([.medium])
        }
        .sheet(item: $inviteGroup) { grp in
            NavigationStack {
                VStack(spacing: 16) {
                    TextField("Friend's username (leave blank for join code)", text: $inviteUsername)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .padding(12)
                        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 12))

                    Button(inviteUsername.trimmingCharacters(in: .whitespaces).isEmpty ? "Generate Private Join Code" : "Send Invitation") {
                        Task { await vm.inviteToGroup(groupId: grp.id, username: inviteUsername) }
                    }
                    .buttonStyle(SankaPrimaryButtonStyle())

                    if let code = vm.latestGroupJoinCode {
                        QrCodeView(content: code, size: 164)
                        Text(code).font(.title3.monospaced().bold())
                        HStack(spacing: 10) {
                            Button {
                                UIPasteboard.general.string = code
                            } label: {
                                Label("Copy", systemImage: "doc.on.doc")
                            }
                            .buttonStyle(SankaSecondaryButtonStyle())

                            ShareLink(item: "Join my private Sanka group '\(grp.name)' using code: \(code)") {
                                Label("Share", systemImage: "square.and.arrow.up")
                            }
                            .buttonStyle(SankaPrimaryButtonStyle())
                        }
                    }
                    Spacer()
                }
                .padding(20)
                .navigationTitle("Invite to \(grp.name)")
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { inviteGroup = nil } } }
            }
            .presentationDetents([.large])
        }
    }
}
