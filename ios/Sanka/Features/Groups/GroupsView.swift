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
    @State private var joinError: String?
    @State private var joining = false
    @State private var showRowScanner = false
    @State private var showSheetScanner = false
    @State private var inviteGroup: GroupDto?
    @State private var inviteUsername = ""
    @State private var manageGroup: GroupDto?
    @State private var messageUserId: String?
    @State private var pendingPlaceAlertGroupId: String?
    @State private var pendingEditBubble: BubbleDto?
    @State private var confirmDeleteBubble: BubbleDto?
    @State private var editGroupName = ""
    @State private var editGroupIcon = "people"
    @State private var editGroupColor = "#0D9488"
    @State private var confirmLeaveGroup: GroupDto?
    @State private var confirmDeleteGroup: GroupDto?
    @State private var confirmRemoveMember: GroupMemberDto?

    private let groupIcons = ["people", "family", "car", "work", "heart", "flight"]
    private let groupColors = ["#0D9488", "#4F46E5", "#10B981", "#F59E0B", "#E11D48", "#06B6D4"]

    private func submitJoin() {
        let code = joinCodeInput.trimmingCharacters(in: .whitespacesAndNewlines)
        guard code.filter({ $0.isLetter || $0.isNumber }).count >= 8, !joining else { return }
        joining = true
        joinError = nil
        Task {
            let err = await vm.joinGroupByCode(code)
            joining = false
            if let err {
                SankaHaptics.tap()
                joinError = err
            } else {
                showJoinSheet = false
            }
        }
    }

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
                    if vm.canCreateMoreGroups {
                        showCreateSheet = true
                    } else {
                        vm.presentPaywall(
                            for: "Free plan includes 1 private group. Upgrade to Sanka Plus or Pro for unlimited groups.",
                            preferred: .plus
                        )
                    }
                } label: {
                    HStack(spacing: 6) {
                        Label("Create", systemImage: "person.badge.plus")
                        if !vm.canCreateMoreGroups {
                            SankaPaidBadge(tier: .plus, compact: true)
                        }
                    }
                }
                .buttonStyle(SankaPrimaryButtonStyle())

                Button {
                    showJoinSheet = true
                } label: {
                    Label("Join Code", systemImage: "key.fill")
                }
                .buttonStyle(SankaSecondaryButtonStyle())

                Button {
                    SankaHaptics.tap()
                    showRowScanner = true
                } label: {
                    Image(systemName: "qrcode.viewfinder")
                        .font(.title3.weight(.semibold))
                        .foregroundStyle(SankaColors.brandPrimary)
                        .frame(width: SankaButtonMetrics.height, height: SankaButtonMetrics.height)
                        .background(SankaColors.brandPrimary.opacity(0.14), in: RoundedRectangle(cornerRadius: SankaButtonMetrics.cornerRadius, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: SankaButtonMetrics.cornerRadius, style: .continuous).stroke(SankaColors.brandPrimary.opacity(0.35), lineWidth: 1))
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Scan group QR code")
            }

            ScrollView {
                LazyVStack(spacing: 12) {
                    globalPauseBanner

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
                            let alertCount = vm.bubbles.filter { $0.scope == "group" && $0.groupId == grp.id }.count
                            let globallyPaused = SharingStatusHelper.resolve(
                                user: vm.currentUser,
                                trackingEnabled: vm.trackingEnabled,
                                groups: vm.groups
                            ).isGloballyPaused
                            SankaCard(accent: accent) {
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
                                        Text("\(grp.memberCount) \(grp.memberCount == 1 ? "member" : "members") • \(alertCount) place \(alertCount == 1 ? "alert" : "alerts") • \(grp.myRole.capitalized)")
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

                                Text(
                                    !grp.mySharingEnabled
                                        ? "Sharing paused in this group"
                                        : (globallyPaused
                                           ? "On for this group · hidden while global pause is active"
                                           : "Sharing live location & device info in this group")
                                )
                                .font(.caption)
                                .foregroundStyle(globallyPaused && grp.mySharingEnabled ? SankaColors.ghostViolet : .secondary)

                                Button {
                                    SankaHaptics.tap()
                                    Task { await vm.openGroupChat(groupId: grp.id) }
                                } label: {
                                    Label("Group Chat", systemImage: "bubble.left.and.bubble.right.fill")
                                }
                                .buttonStyle(SankaSecondaryButtonStyle(tint: accent))

                                HStack(spacing: 8) {
                                    Button {
                                        SankaHaptics.tap()
                                        vm.selectGroup(grp.id)
                                        vm.activeTab = .map
                                    } label: {
                                        Label("Map", systemImage: "map.fill")
                                    }
                                    .buttonStyle(SankaSecondaryButtonStyle())

                                    Button {
                                        SankaHaptics.tap()
                                        editGroupName = grp.name
                                        editGroupIcon = grp.icon
                                        editGroupColor = grp.accentColor
                                        vm.managingGroupDetail = nil
                                        manageGroup = grp
                                        Task { await vm.loadGroupDetail(grp.id) }
                                    } label: {
                                        Label("Manage", systemImage: "slider.horizontal.3")
                                    }
                                    .buttonStyle(SankaSecondaryButtonStyle())

                                    if grp.myRole == "owner" || grp.myRole == "admin" {
                                        Button {
                                            SankaHaptics.tap()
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
        .background { SankaScreenBackground() }
        .onChange(of: vm.groups.map(\.id)) { _, ids in
            if let group = manageGroup, !ids.contains(group.id) { manageGroup = nil }
            if let group = inviteGroup, !ids.contains(group.id) { inviteGroup = nil }
        }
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
                VStack(alignment: .leading, spacing: 12) {
                    Text("Enter the code shared by a group owner. Hyphens are added for you.")
                        .font(.sanka(13))
                        .foregroundStyle(SankaColors.muted)

                    SankaCodeField(
                        text: $joinCodeInput,
                        placeholder: "GRP-XXXX-XXXX",
                        allowLinks: false,
                        onSubmit: { submitJoin() }
                    )
                    .frame(height: 24)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 12)
                    .background(SankaColors.bgSurface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .stroke(joinError == nil ? SankaColors.borderStrong : Color(hex: "#EA4335"), lineWidth: joinError == nil ? 1 : 1.5)
                    )
                    .onChange(of: joinCodeInput) { _, _ in joinError = nil }

                    if let joinError {
                        Label(joinError, systemImage: "exclamationmark.circle.fill")
                            .font(.sanka(12.5, weight: .medium))
                            .foregroundStyle(Color(hex: "#EA4335"))
                            .transition(.opacity.combined(with: .move(edge: .top)))
                    }

                    HStack(spacing: 18) {
                        Button {
                            SankaHaptics.tap()
                            showSheetScanner = true
                        } label: {
                            Label("Scan QR", systemImage: "qrcode.viewfinder")
                                .font(.sanka(13, weight: .semibold))
                        }
                        .buttonStyle(.plain)
                        .foregroundStyle(SankaColors.brandPrimary)

                        Button {
                            if let pasted = UIPasteboard.general.string {
                                joinCodeInput = SankaFormatting.formatAutoHyphenCode(pasted, allowLinks: false)
                            }
                        } label: {
                            Label("Paste", systemImage: "doc.on.clipboard")
                                .font(.sanka(13, weight: .semibold))
                        }
                        .buttonStyle(.plain)
                        .foregroundStyle(SankaColors.brandPrimary)
                    }

                    Button {
                        submitJoin()
                    } label: {
                        Label(joining ? "Joining…" : "Join Group", systemImage: "person.badge.plus")
                    }
                    .buttonStyle(SankaPrimaryButtonStyle())
                    .disabled(joinCodeInput.filter { $0.isLetter || $0.isNumber }.count < 8 || joining)
                    .opacity(joinCodeInput.filter { $0.isLetter || $0.isNumber }.count < 8 ? 0.55 : 1)

                    if joining {
                        SankaStagedLoader(
                            label: "Joining group…",
                            stillTryingLabel: "Still trying…",
                            timeoutReason: "Couldn't reach the server to join this group.",
                            style: .inline,
                            retryKey: joinCodeInput,
                            onRetry: {
                                joining = false
                                submitJoin()
                            }
                        )
                    }

                    Spacer()
                }
                .padding(20)
                .animation(.easeOut(duration: 0.2), value: joinError)
                .navigationTitle("Join Private Group")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { showJoinSheet = false } } }
            }
            .presentationDetents([.medium])
            .onDisappear {
                joinCodeInput = ""
                joinError = nil
            }
            .fullScreenCover(isPresented: $showSheetScanner) {
                QRScannerSheet { raw in
                    if let code = SankaFormatting.extractGroupJoinCode(raw) {
                        joinCodeInput = code
                        submitJoin()
                    } else {
                        joinError = "That QR code isn't a Sanka group code"
                    }
                }
            }
        }
        .fullScreenCover(isPresented: $showRowScanner) {
            QRScannerSheet { raw in
                Task { await vm.joinGroupFromScan(raw) }
            }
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
                        QrCodeView(content: SankaFormatting.groupJoinDeepLink(code), size: 164)
                        Text(code).font(.title3.monospaced().bold())
                        Text("Scan in Sanka (Groups › QR) or with the iPhone camera · up to \(SankaFormatting.joinCodeMaxUses) people · 3 days")
                            .font(.sanka(12))
                            .foregroundStyle(SankaColors.muted)
                            .multilineTextAlignment(.center)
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
        .sheet(item: $manageGroup, onDismiss: {
            if let target = messageUserId {
                messageUserId = nil
                Task { await vm.openChatWith(userId: target) }
            } else if let bubble = pendingEditBubble {
                pendingEditBubble = nil
                vm.editBubble(bubble)
            } else if let gid = pendingPlaceAlertGroupId {
                pendingPlaceAlertGroupId = nil
                vm.startBubbleStudio(scope: "group", groupId: gid)
            }
        }) { grp in
            let canEdit = grp.myRole == "owner" || grp.myRole == "admin"
            let isOwner = grp.myRole == "owner"
            NavigationStack {
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        if canEdit {
                            SankaCard {
                                Text("Group Details").font(.sanka(14, weight: .semibold))
                                TextField("Group Name", text: $editGroupName)
                                    .padding(12)
                                    .background(SankaColors.bgElevated, in: RoundedRectangle(cornerRadius: 10))

                                HStack(spacing: 8) {
                                    ForEach(groupIcons, id: \.self) { ic in
                                        let sel = editGroupIcon == ic
                                        Button { editGroupIcon = ic } label: {
                                            Image(systemName: SankaIconCatalog.groupSymbol(ic))
                                                .font(.subheadline.weight(.semibold))
                                                .foregroundStyle(sel ? .white : .secondary)
                                                .frame(maxWidth: .infinity)
                                                .frame(height: 36)
                                                .background(sel ? Color(hex: editGroupColor) : SankaColors.bgElevated, in: RoundedRectangle(cornerRadius: 10))
                                        }
                                    }
                                }

                                HStack(spacing: 12) {
                                    ForEach(groupColors, id: \.self) { hex in
                                        Circle()
                                            .fill(Color(hex: hex))
                                            .frame(width: 26, height: 26)
                                            .overlay(Circle().stroke(SankaColors.ink, lineWidth: editGroupColor.caseInsensitiveCompare(hex) == .orderedSame ? 2.5 : 0))
                                            .onTapGesture { editGroupColor = hex }
                                    }
                                    Spacer()
                                }

                                Button("Save Changes") {
                                    let trimmed = editGroupName.trimmingCharacters(in: .whitespacesAndNewlines)
                                    guard !trimmed.isEmpty else { return }
                                    Task {
                                        _ = await vm.updateGroup(groupId: grp.id, name: trimmed, icon: editGroupIcon, accentColor: editGroupColor)
                                    }
                                }
                                .buttonStyle(SankaPrimaryButtonStyle())
                            }
                        }

                        SankaCard {
                            HStack {
                                Text("Members").font(.sanka(14, weight: .semibold))
                                Spacer()
                                if let detail = vm.managingGroupDetail, detail.id == grp.id {
                                    Text("\(detail.members.count)").font(.caption.weight(.semibold)).foregroundStyle(SankaColors.muted)
                                }
                            }
                            if let detail = vm.managingGroupDetail, detail.id == grp.id {
                                ForEach(detail.members) { member in
                                    let isSelf = member.userId == vm.currentUser?.id
                                    let avatarURL = AvatarImageCache.resolveFullURL(serverURL: vm.serverURL, avatarURL: member.avatarURL)
                                    HStack(spacing: 10) {
                                        MemberAvatarView(
                                            displayName: member.displayName,
                                            colorHex: member.avatarColor,
                                            avatarURL: avatarURL,
                                            size: 36
                                        )
                                        VStack(alignment: .leading, spacing: 2) {
                                            HStack(spacing: 6) {
                                                Text(isSelf ? "\(member.displayName) (You)" : member.displayName)
                                                    .font(.sanka(13.5, weight: .semibold))
                                                    .lineLimit(1)
                                                Text(member.role.capitalized)
                                                    .font(.sanka(.caption2, weight: .semibold))
                                                    .foregroundStyle(SankaColors.brandPrimary)
                                                    .fixedSize()
                                                    .padding(.horizontal, 6)
                                                    .padding(.vertical, 2)
                                                    .background(SankaColors.brandPrimary.opacity(0.14), in: Capsule())
                                            }
                                            Text("@\(member.username) • \(member.sharingEnabled ? "Sharing on" : "Sharing paused")")
                                                .font(.caption)
                                                .foregroundStyle(SankaColors.muted)
                                        }
                                        Spacer()
                                        if !isSelf {
                                            Button {
                                                SankaHaptics.tap()
                                                messageUserId = member.userId
                                                manageGroup = nil
                                            } label: {
                                                Image(systemName: "bubble.left.fill")
                                                    .font(.footnote.weight(.semibold))
                                                    .foregroundStyle(SankaColors.brandPrimary)
                                                    .frame(width: 34, height: 34)
                                                    .background(SankaColors.brandPrimary.opacity(0.12), in: Circle())
                                            }
                                            .buttonStyle(.plain)
                                            .accessibilityLabel("Message \(member.displayName)")
                                        }
                                        if canEdit && !isSelf && member.role != "owner" {
                                            Button {
                                                SankaHaptics.tap()
                                                confirmRemoveMember = member
                                            } label: {
                                                Image(systemName: "person.badge.minus")
                                                    .font(.subheadline.weight(.semibold))
                                                    .foregroundStyle(Color(hex: "#EA4335"))
                                                    .frame(width: 34, height: 34)
                                                    .background(Color(hex: "#EA4335").opacity(0.12), in: Circle())
                                            }
                                            .buttonStyle(.plain)
                                        }
                                    }
                                    if member.id != detail.members.last?.id {
                                        Divider()
                                    }
                                }
                            } else {
                                SankaStagedLoader(
                                    label: "Loading members…",
                                    stillTryingLabel: "Still trying…",
                                    timeoutReason: "Couldn't load group members right now.",
                                    explicitError: vm.managingGroupDetailError,
                                    style: .inline,
                                    retryKey: grp.id,
                                    onRetry: { Task { await vm.loadGroupDetail(grp.id) } }
                                )
                                .padding(.vertical, 8)
                            }
                        }

                        groupPlaceAlertsCard(for: grp)

                        SankaCard {
                            Text("Membership").font(.sanka(14, weight: .semibold))
                            Button {
                                SankaHaptics.tap()
                                confirmLeaveGroup = grp
                            } label: {
                                Label("Leave Group", systemImage: "rectangle.portrait.and.arrow.right")
                            }
                            .buttonStyle(SankaSecondaryButtonStyle(tint: Color(hex: "#EA4335")))

                            if isOwner {
                                Button {
                                    SankaHaptics.tap()
                                    confirmDeleteGroup = grp
                                } label: {
                                    Label("Delete Group for Everyone", systemImage: "trash.fill")
                                }
                                .buttonStyle(SankaSecondaryButtonStyle(tint: Color(hex: "#EA4335")))
                            }
                        }
                    }
                    .padding(16)
                }
                .background(SankaColors.bgCanvas.ignoresSafeArea())
                .navigationTitle("Manage \(grp.name)")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { manageGroup = nil } } }
                .modifier(GroupManageAlertsModifier(
                    vm: vm,
                    group: grp,
                    isOwner: isOwner,
                    manageGroup: $manageGroup,
                    confirmRemoveMember: $confirmRemoveMember,
                    confirmLeaveGroup: $confirmLeaveGroup,
                    confirmDeleteGroup: $confirmDeleteGroup,
                    confirmDeleteBubble: $confirmDeleteBubble
                ))
            }
            .presentationDetents([.large])
        }
    }

    @ViewBuilder
    private var globalPauseBanner: some View {
        let hasTimer = vm.currentUser?.sharingPausedUntil != nil
        if hasTimer {
            TimelineView(.periodic(from: .now, by: 1)) { ctx in
                globalPauseBannerContent(now: ctx.date)
            }
        } else {
            globalPauseBannerContent(now: Date())
        }
    }

    @ViewBuilder
    private func globalPauseBannerContent(now: Date) -> some View {
        let eff = SharingStatusHelper.resolve(
            user: vm.currentUser,
            trackingEnabled: vm.trackingEnabled,
            groups: vm.groups,
            now: now
        )
        if eff.isGloballyPaused {
            let summary = SharingStatusHelper.statusSummary(for: eff)
            SankaCard {
                HStack(alignment: .center, spacing: 10) {
                    Image(systemName: eff.timedPauseUntil != nil ? "timer" : "eye.slash.fill")
                        .font(.body.weight(.bold))
                        .foregroundStyle(SankaColors.ghostViolet)
                        .frame(width: 36, height: 36)
                        .background(SankaColors.ghostViolet.opacity(0.14), in: Circle())
                    VStack(alignment: .leading, spacing: 2) {
                        Text(summary.title)
                            .font(.sanka(14, weight: .bold))
                            .foregroundStyle(SankaColors.ink)
                            .monospacedDigit()
                        Text(summary.detail)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    Spacer(minLength: 4)
                    Button("Resume") {
                        SankaHaptics.tap()
                        Task { await vm.updateGlobalSharing(enabled: true, pauseMinutes: 0) }
                    }
                    .font(.sanka(12.5, weight: .semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 7)
                    .background(SankaColors.ghostViolet, in: Capsule())
                    .buttonStyle(.plain)
                }
            }
        }
    }

    private func groupPlaceAlertsCard(for grp: GroupDto) -> some View {
        let groupBubbles = vm.bubbles.filter { $0.scope == "group" && $0.groupId == grp.id }
        return SankaCard {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Place Alerts").font(.sanka(.subheadline, weight: .semibold))
                    Text("Arrival & departure alerts shared with \(grp.name)")
                        .font(.caption)
                        .foregroundStyle(SankaColors.muted)
                }
                Spacer()
                Button {
                    SankaHaptics.tap()
                    pendingPlaceAlertGroupId = grp.id
                    manageGroup = nil
                } label: {
                    HStack(spacing: 5) {
                        Label("Add", systemImage: "plus")
                            .font(.sanka(12.5, weight: .semibold))
                            .foregroundStyle(SankaColors.brandPrimary)
                        if !vm.canCreateMoreBubbles {
                            SankaPaidBadge(tier: vm.requiredTierForMoreBubbles, compact: true)
                        }
                    }
                        .padding(.horizontal, 10)
                        .padding(.vertical, 6)
                        .background(SankaColors.brandPrimary.opacity(0.14), in: Capsule())
                }
                .buttonStyle(.plain)
            }

            if groupBubbles.isEmpty {
                Text("No place alerts for this group yet. Long-press anywhere on the map or tap Add.")
                    .font(.caption)
                    .foregroundStyle(SankaColors.muted)
                    .fixedSize(horizontal: false, vertical: true)
            } else {
                ForEach(groupBubbles) { b in
                    let tint = Color(hex: b.color)
                    HStack(spacing: 10) {
                        Image(systemName: SankaIconCatalog.bubbleSymbol(b.icon))
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(tint)
                            .frame(width: 34, height: 34)
                            .background(tint.opacity(0.14), in: Circle())
                        VStack(alignment: .leading, spacing: 2) {
                            Text(b.name).font(.sanka(.footnote, weight: .semibold)).lineLimit(2)
                            Text("\(Int(b.radiusM)) m radius\(b.muted ? " • Muted" : "")")
                                .font(.caption)
                                .foregroundStyle(SankaColors.muted)
                        }
                        Spacer()
                        Button {
                            SankaHaptics.tap()
                            Task { await vm.toggleBubbleMute(b) }
                        } label: {
                            Image(systemName: b.muted ? "bell.slash.fill" : "bell.badge.fill")
                                .foregroundStyle(b.muted ? SankaColors.muted : tint)
                                .frame(width: 30, height: 30)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(b.muted ? "Unmute \(b.name)" : "Mute \(b.name)")

                        Button {
                            SankaHaptics.tap()
                            pendingEditBubble = b
                            manageGroup = nil
                        } label: {
                            Image(systemName: "pencil")
                                .font(.footnote.weight(.semibold))
                                .foregroundStyle(SankaColors.brandPrimary)
                                .frame(width: 30, height: 30)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Edit \(b.name)")

                        Button {
                            SankaHaptics.tap()
                            confirmDeleteBubble = b
                        } label: {
                            Image(systemName: "trash")
                                .font(.footnote.weight(.semibold))
                                .foregroundStyle(Color(hex: "#EA4335"))
                                .frame(width: 30, height: 30)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Delete \(b.name)")
                    }
                    if b.id != groupBubbles.last?.id {
                        Divider()
                    }
                }
            }
        }
    }
}

private struct GroupManageAlertsModifier: ViewModifier {
    @ObservedObject var vm: SankaViewModel
    let group: GroupDto
    let isOwner: Bool
    @Binding var manageGroup: GroupDto?
    @Binding var confirmRemoveMember: GroupMemberDto?
    @Binding var confirmLeaveGroup: GroupDto?
    @Binding var confirmDeleteGroup: GroupDto?
    @Binding var confirmDeleteBubble: BubbleDto?

    private var removeMemberPresented: Binding<Bool> {
        Binding(get: { confirmRemoveMember != nil }, set: { if !$0 { confirmRemoveMember = nil } })
    }

    private var leaveGroupPresented: Binding<Bool> {
        Binding(get: { confirmLeaveGroup != nil }, set: { if !$0 { confirmLeaveGroup = nil } })
    }

    private var deleteGroupPresented: Binding<Bool> {
        Binding(get: { confirmDeleteGroup != nil }, set: { if !$0 { confirmDeleteGroup = nil } })
    }

    private var deleteBubblePresented: Binding<Bool> {
        Binding(get: { confirmDeleteBubble != nil }, set: { if !$0 { confirmDeleteBubble = nil } })
    }

    func body(content: Content) -> some View {
        let step1 = content
            .alert("Remove Member?", isPresented: removeMemberPresented) {
                Button("Cancel", role: .cancel) { confirmRemoveMember = nil }
                Button("Remove", role: .destructive) {
                    if let m = confirmRemoveMember {
                        confirmRemoveMember = nil
                        Task { await vm.removeGroupMember(groupId: group.id, userId: m.userId) }
                    }
                }
            } message: {
                Text("Remove \(confirmRemoveMember?.displayName ?? "this member") from \(group.name)? They will no longer see group locations.")
            }
            .alert("Leave \(group.name)?", isPresented: leaveGroupPresented) {
                Button("Cancel", role: .cancel) { confirmLeaveGroup = nil }
                Button("Leave", role: .destructive) {
                    confirmLeaveGroup = nil
                    Task {
                        if await vm.leaveGroup(group.id) {
                            manageGroup = nil
                        }
                    }
                }
            } message: {
                Text(isOwner
                     ? "You are the owner. Leaving will transfer ownership to the earliest member (or delete the group if you are the only member)."
                     : "You will stop sharing your location with this group and lose access to its map.")
            }

        return step1
            .alert("Delete \(group.name)?", isPresented: deleteGroupPresented) {
                Button("Cancel", role: .cancel) { confirmDeleteGroup = nil }
                Button("Delete Group", role: .destructive) {
                    confirmDeleteGroup = nil
                    Task {
                        if await vm.deleteGroup(group.id) {
                            manageGroup = nil
                        }
                    }
                }
            } message: {
                Text("This permanently deletes the group and removes all members.")
            }
            .alert(
                "Delete \(confirmDeleteBubble?.name ?? "place alert")?",
                isPresented: deleteBubblePresented,
                presenting: confirmDeleteBubble
            ) { doomed in
                Button("Cancel", role: .cancel) {}
                Button("Delete", role: .destructive) {
                    SankaHaptics.tap()
                    Task { await vm.deleteBubble(doomed.id) }
                }
            } message: { _ in
                Text("It disappears for everyone in \(group.name) and its alerts stop. This can't be undone.")
            }
    }
}
