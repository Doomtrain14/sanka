import SwiftUI
import UIKit

struct AdminView: View {
    @ObservedObject var vm: SankaViewModel
    @State private var section: AdminSection = .overview
    @State private var label: String = ""
    @State private var ttlHours: Int = 72
    @State private var userSearch: String = ""
    @State private var confirmDeleteAll = false
    @State private var confirmClearLogs = false
    @State private var confirmDeleteActive: AdminInviteDto?

    // User management sheets/alerts
    @State private var showCreateUser = false
    @State private var newUsername = ""
    @State private var newDisplayName = ""
    @State private var newPassword = ""
    @State private var newRole = "member"

    @State private var resetPwUser: AdminUserDto?
    @State private var resetPwText = ""
    @State private var editNameUser: AdminUserDto?
    @State private var editNameText = ""
    @State private var deleteUserTarget: AdminUserDto?
    @State private var suspendUserTarget: AdminUserDto?
    @State private var roleChangeTarget: AdminUserDto?
    @State private var revokePlanTarget: AdminUserDto?
    @State private var revokeInviteTarget: AdminInviteDto?

    enum AdminSection: String, CaseIterable, Identifiable {
        case overview = "Overview"
        case users = "Users"
        case invites = "Invites"
        case config = "Logs & Config"
        var id: String { rawValue }
    }

    private var inactiveCount: Int { vm.adminInvites.filter { Self.status(of: $0) != "Active" }.count }

    private var filteredUsers: [AdminUserDto] {
        let q = userSearch.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !q.isEmpty else { return vm.adminUsers }
        return vm.adminUsers.filter {
            $0.username.lowercased().contains(q) || $0.displayName.lowercased().contains(q)
        }
    }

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
                    subtitle: "Zero-trust server health, accounts, plans & audit logs — zero GPS visibility",
                    symbol: "shield.checkered",
                    badge: vm.adminOverview.map { "v\($0.version)" } ?? "\(vm.adminUsers.count) users"
                )

                Picker("Admin Section", selection: $section) {
                    ForEach(AdminSection.allCases) { sec in
                        Text(sec.rawValue).tag(sec)
                    }
                }
                .pickerStyle(.segmented)

                switch section {
                case .overview:
                    overviewSection
                case .users:
                    usersSection
                case .invites:
                    invitesSection
                case .config:
                    configAndLogsSection
                }
            }
            .padding(16)
            .animation(.spring(response: 0.32, dampingFraction: 0.86), value: section)
        }
        .background(SankaColors.bgCanvas.ignoresSafeArea())
        .refreshable { await vm.loadAdminData() }
        .sheet(isPresented: $showCreateUser) { createUserSheet }
        .modifier(userAccountDialogsModifier)
        .modifier(inviteAndLogDialogsModifier)
        .task { await vm.loadAdminData() }
    }

    private var userAccountDialogsModifier: some ViewModifier {
        AdminUserDialogsModifier(
            vm: vm,
            editNameUser: $editNameUser,
            editNameText: $editNameText,
            resetPwUser: $resetPwUser,
            resetPwText: $resetPwText,
            deleteUserTarget: $deleteUserTarget,
            suspendUserTarget: $suspendUserTarget,
            roleChangeTarget: $roleChangeTarget,
            revokePlanTarget: $revokePlanTarget
        )
    }

    private var inviteAndLogDialogsModifier: some ViewModifier {
        AdminInviteDialogsModifier(
            vm: vm,
            confirmDeleteAll: $confirmDeleteAll,
            confirmClearLogs: $confirmClearLogs,
            confirmDeleteActive: $confirmDeleteActive,
            revokeInviteTarget: $revokeInviteTarget
        )
    }

    @ViewBuilder
    private var overviewSection: some View {
        myFakeLocationCard
        myFakeJourneyCard

        let stats = vm.adminOverview?.stats
        LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
            adminStatTile("Users", value: "\(stats?.totalUsers ?? vm.adminUsers.count)", subtitle: "+\(stats?.newUsers7d ?? 0) last 7d", symbol: "person.3.fill", tint: SankaColors.brandPrimary)
            adminStatTile("Online Now", value: "\(vm.adminOverview?.onlineWsUsers ?? 0)", subtitle: "Live WebSockets", symbol: "dot.radiowaves.left.and.right", tint: SankaColors.activityWalking)
            adminStatTile("Pro & Circle", value: "\(stats?.totalActiveSubs ?? 0)", subtitle: "\(stats?.proIndividualSubs ?? 0) Pro • \(stats?.proCircleSubs ?? 0) Circle", symbol: "star.fill", tint: Color(red: 0.31, green: 0.27, blue: 0.90))
            adminStatTile("Groups & Places", value: "\(stats?.totalGroups ?? 0) / \(stats?.totalBubbles ?? 0)", subtitle: "\(stats?.activeInvites ?? 0) active invites", symbol: "mappin.and.ellipse", tint: Color(red: 0.55, green: 0.36, blue: 0.96))
        }

        if let ov = vm.adminOverview {
            SankaCard {
                Text("Live Services & Gateways").font(.headline)
                VStack(spacing: 8) {
                    serviceStatusRow("APNs iOS Push", active: ov.apnsEnabled, activeLabel: "Active", inactiveLabel: "Not Configured")
                    serviceStatusRow("FCM Android Push", active: ov.fcmEnabled, activeLabel: "Active", inactiveLabel: "WS Only")
                    serviceStatusRow("Redis Pub/Sub", active: ov.redisConnected, activeLabel: "Connected", inactiveLabel: "Local")
                    serviceStatusRow("Sign in with Apple", active: ov.oauthProviders.contains("apple"), activeLabel: "Enabled", inactiveLabel: "Disabled")
                    serviceStatusRow("Sign in with Google", active: ov.oauthProviders.contains("google"), activeLabel: "Enabled", inactiveLabel: "Disabled")
                    serviceStatusRow("Cloud Billing", active: ov.billingEnabled, activeLabel: "Enabled", inactiveLabel: "Unlimited")
                }
            }
        }

        HStack(spacing: 10) {
            Button {
                showCreateUser = true
            } label: {
                Label("Create User", systemImage: "person.badge.plus")
            }
            .buttonStyle(SankaPrimaryButtonStyle())

            Button {
                section = .invites
            } label: {
                Label("New Invite", systemImage: "link.badge.plus")
            }
            .buttonStyle(SankaSecondaryButtonStyle())
        }
    }

    @ViewBuilder
    private var myFakeLocationCard: some View {
        let fl = vm.adminFakeLocation
        let active = vm.isFakeLocationActive
        SankaCard(accent: active ? SankaColors.brandPrimary : nil) {
            HStack(spacing: 10) {
                SankaSectionHeader(
                    title: "My Fake Location",
                    symbol: "mappin.and.ellipse",
                    tint: active ? SankaColors.brandPrimary : SankaColors.muted,
                    subtitle: active
                        ? String(format: "%.5f, %.5f • %@", fl?.latitude ?? 0, fl?.longitude ?? 0, (fl?.activityType ?? "stationary").capitalized)
                        : "Off — sharing your real GPS when enabled"
                )
                badgeChip(active ? "Active" : "Off", color: active ? SankaColors.brandPrimary : SankaColors.muted)
            }
            if active, let note = fl?.label, !note.isEmpty {
                Text(note)
                    .font(.caption)
                    .foregroundStyle(SankaColors.muted)
            }
            if active, let exp = fl?.expiresAt, let date = SankaFormatting.parseISO(exp) {
                Text("Auto-stops \(date.formatted(date: .abbreviated, time: .shortened))")
                    .font(.caption2)
                    .foregroundStyle(SankaColors.muted)
            }
            HStack(spacing: 10) {
                Button {
                    SankaHaptics.tap()
                    vm.startFakeLocationPicker()
                } label: {
                    Label(active ? "Move on Map" : "Pick on Map", systemImage: "map.fill")
                }
                .buttonStyle(SankaPrimaryButtonStyle())

                if active {
                    Button {
                        SankaHaptics.tap()
                        Task { await vm.disableFakeLocation() }
                    } label: {
                        Label("Turn Off", systemImage: "location.slash.fill")
                    }
                    .buttonStyle(SankaSecondaryButtonStyle(tint: .red))
                } else if fl?.hasSavedCoordinates == true {
                    Button {
                        SankaHaptics.tap()
                        Task { await vm.reEnableLastFakeLocation() }
                    } label: {
                        Label("Last Spot", systemImage: "arrow.counterclockwise")
                    }
                    .buttonStyle(SankaSecondaryButtonStyle(tint: SankaColors.brandPrimary))
                }
            }
        }
    }

    @ViewBuilder
    private var myFakeJourneyCard: some View {
        let fj = vm.adminFakeJourney
        let active = vm.isFakeJourneyActive
        let routeLabel: String = {
            guard let fj, fj.status != "none" else { return "Simulate a natural road-following trip" }
            let from = (fj.fromLabel?.isEmpty == false ? fj.fromLabel! : "Start")
            let to = (fj.toLabel?.isEmpty == false ? fj.toLabel! : "Destination")
            return "\(from) → \(to)"
        }()

        SankaCard(accent: active ? SankaColors.brandPrimary : nil) {
            HStack(spacing: 10) {
                SankaSectionHeader(
                    title: "My Fake Journey",
                    symbol: "point.topleft.down.to.point.bottomright.curvepath.fill",
                    tint: active ? SankaColors.brandPrimary : SankaColors.muted,
                    subtitle: active
                        ? "\(routeLabel) • \(Int((fj?.avgSpeedKMH ?? 0).rounded())) km/h"
                        : (fj?.status == "completed" ? "Arrived: \(routeLabel)" : "Simulate a natural road-following trip")
                )
                badgeChip(
                    active ? "\(Int(((fj?.progress ?? 0) * 100).rounded()))%" : (fj?.status == "completed" ? "Arrived" : "Off"),
                    color: active || fj?.status == "completed" ? SankaColors.brandPrimary : SankaColors.muted
                )
            }

            if active, let fj {
                ProgressView(value: min(max(fj.progress, 0), 1))
                    .tint(SankaColors.brandPrimary)
                HStack(spacing: 8) {
                    Text("\(FakeJourneyPickerView.formatDistance(fj.distanceM)) • \(FakeJourneyPickerView.formatDuration(fj.remainingSec)) left")
                        .font(.caption)
                        .foregroundStyle(SankaColors.muted)
                    Spacer()
                    if let curSpd = fj.currentSpeedMPS {
                        Text(String(format: "%.0f km/h now", curSpd * 3.6))
                            .font(.sanka(.caption, weight: .semibold))
                            .foregroundStyle(SankaColors.brandPrimary)
                    }
                }
            }

            HStack(spacing: 10) {
                Button {
                    SankaHaptics.tap()
                    vm.startFakeJourneyPicker()
                } label: {
                    Label(active ? "New Route" : "Plan Journey", systemImage: "map.fill")
                }
                .buttonStyle(SankaPrimaryButtonStyle())

                if active {
                    Button {
                        SankaHaptics.tap()
                        Task { await vm.stopFakeJourney(resumeRealGPS: false) }
                    } label: {
                        Label("Stop & Stay", systemImage: "pause.circle.fill")
                    }
                    .buttonStyle(SankaSecondaryButtonStyle(tint: SankaColors.brandPrimary))
                }
            }

            if active {
                Button {
                    SankaHaptics.tap()
                    Task { await vm.stopFakeJourney(resumeRealGPS: true) }
                } label: {
                    Label("Stop & Resume Real GPS", systemImage: "location.slash.fill")
                }
                .buttonStyle(SankaSecondaryButtonStyle(tint: .red))
            }
        }
        .task(id: active) {
            guard active else { return }
            while !Task.isCancelled && vm.isFakeJourneyActive {
                try? await Task.sleep(nanoseconds: 10_000_000_000)
                guard !Task.isCancelled else { break }
                await vm.refreshFakeJourneyStatus()
            }
        }
    }

    @ViewBuilder
    private var usersSection: some View {
        HStack(spacing: 10) {
            TextField("Search users...", text: $userSearch)
                .padding(11)
                .background(Color(.systemBackground), in: RoundedRectangle(cornerRadius: 12))
                .overlay(RoundedRectangle(cornerRadius: 12).stroke(Color(.separator), lineWidth: 1))
            Button {
                showCreateUser = true
            } label: {
                Image(systemName: "person.badge.plus")
                    .font(.body.weight(.semibold))
                    .foregroundStyle(.white)
                    .frame(width: 44, height: 44)
                    .background(SankaColors.brandPrimary, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            }
            .accessibilityLabel("Create User")
        }

        ForEach(filteredUsers) { u in
            let isSelf = u.id == vm.currentUser?.id
            let tier = u.subscriptionTier ?? "free"
            SankaCard(padding: 13) {
                HStack(spacing: 12) {
                    MemberAvatarView(
                        displayName: u.displayName,
                        colorHex: u.avatarColor,
                        avatarURL: AvatarImageCache.resolveFullURL(serverURL: vm.serverURL, avatarURL: u.avatarURL),
                        size: 40
                    )
                    VStack(alignment: .leading, spacing: 3) {
                        HStack(spacing: 6) {
                            Text(u.displayName).font(.subheadline.weight(.semibold)).lineLimit(1)
                            if u.role == "admin" {
                                badgeChip("Admin", color: SankaColors.brandPrimary)
                            }
                            if !u.isActive {
                                badgeChip("Suspended", color: .red)
                            }
                        }
                        HStack(spacing: 6) {
                            Text("@\(u.username)").font(.caption).foregroundStyle(.secondary)
                            if tier == "pro_circle" {
                                badgeChip("Circle", color: .purple)
                            } else if tier == "pro_individual" {
                                badgeChip("Pro", color: .indigo)
                            }
                        }
                    }
                    Spacer()
                    Menu {
                        Button {
                            editNameText = u.displayName
                            editNameUser = u
                        } label: {
                            Label("Change Display Name", systemImage: "pencil")
                        }
                        Menu("Manage Plan") {
                            Button("Grant Pro (30 days)") { Task { await vm.adminSetSubscription(id: u.id, tier: "pro_individual", durationDays: 30) } }
                            Button("Grant Pro (1 year)") { Task { await vm.adminSetSubscription(id: u.id, tier: "pro_individual", durationDays: 365) } }
                            Button("Grant Family Plan (30 days)") { Task { await vm.adminSetSubscription(id: u.id, tier: "pro_circle", durationDays: 30) } }
                            Button("Grant Lifetime Pro") { Task { await vm.adminSetSubscription(id: u.id, tier: "pro_individual", durationDays: 0) } }
                            Button("Revoke Manual Plan", role: .destructive) { revokePlanTarget = u }
                        }
                        Button {
                            resetPwText = ""
                            resetPwUser = u
                        } label: {
                            Label("Reset Password", systemImage: "key")
                        }
                        if !isSelf {
                            Button {
                                roleChangeTarget = u
                            } label: {
                                Label(u.role == "admin" ? "Remove Admin" : "Promote to Admin", systemImage: "shield")
                            }
                            Button {
                                if u.isActive {
                                    suspendUserTarget = u
                                } else {
                                    Task { await vm.setUserActive(id: u.id, active: true) }
                                }
                            } label: {
                                Label(u.isActive ? "Suspend Account" : "Reactivate Account", systemImage: u.isActive ? "nosign" : "checkmark.circle")
                            }
                            Divider()
                            Button(role: .destructive) {
                                deleteUserTarget = u
                            } label: {
                                Label("Delete Account", systemImage: "trash")
                            }
                        }
                    } label: {
                        Image(systemName: "ellipsis.circle.fill")
                            .font(.title2)
                            .foregroundStyle(SankaColors.muted)
                            .frame(width: 36, height: 36)
                    }
                }
            }
        }
    }

    @ViewBuilder
    private var invitesSection: some View {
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
                            badgeChip(status, color: statusColor)
                            Text("Used \(inv.useCount)/\(inv.maxUses)")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    Spacer()
                    if status == "Active" {
                        Button {
                            revokeInviteTarget = inv
                        } label: {
                            Image(systemName: "nosign")
                                .font(.body.weight(.semibold))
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
                            .font(.body.weight(.semibold))
                            .foregroundStyle(SankaColors.photoPinRed)
                            .frame(width: 36, height: 36)
                    }
                    .accessibilityLabel("Delete invite")
                }
            }
        }
    }

    @ViewBuilder
    private var configAndLogsSection: some View {
        if let ov = vm.adminOverview {
            SankaCard {
                Text("Server Controls").font(.headline)
                Toggle("Allow Username Sign-Up on Cloud", isOn: Binding(
                    get: { ov.allowPasswordSignup },
                    set: { val in Task { await vm.adminUpdateSettings(allowPasswordSignup: val) } }
                ))
                .tint(SankaColors.brandPrimary)

                Toggle("Allow One-Time Username Change", isOn: Binding(
                    get: { ov.allowUsernameChange },
                    set: { val in Task { await vm.adminUpdateSettings(allowUsernameChange: val) } }
                ))
                .tint(SankaColors.brandPrimary)

                VStack(alignment: .leading, spacing: 6) {
                    Text("Auto-Clear Activity Logs").font(.subheadline.weight(.semibold))
                    Picker("Auto-Clear", selection: Binding(
                        get: { ov.auditLogRetentionDays },
                        set: { days in Task { await vm.adminUpdateSettings(auditLogRetentionDays: days) } }
                    )) {
                        Text("7d").tag(7)
                        Text("30d").tag(30)
                        Text("90d").tag(90)
                        Text("Never").tag(0)
                    }
                    .pickerStyle(.segmented)
                }
            }
        }

        HStack {
            Text("Activity Logs (\(vm.adminLogs.count))").font(.headline)
            Spacer()
            if !vm.adminLogs.isEmpty {
                Button(role: .destructive) {
                    confirmClearLogs = true
                } label: {
                    Label("Clear All", systemImage: "trash")
                        .font(.caption.weight(.semibold))
                }
            }
        }
        if vm.adminLogs.isEmpty {
            Text("No activity logs recorded yet.")
                .font(.caption)
                .foregroundStyle(.secondary)
        }
        ForEach(vm.adminLogs) { log in
            SankaCard(padding: 12) {
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 6) {
                        badgeChip(log.action, color: SankaColors.brandPrimary)
                        Text("@\(log.actorUsername)").font(.caption.weight(.semibold))
                        if let tgt = log.targetLabel, !tgt.isEmpty {
                            Text("→ \(tgt)").font(.caption).foregroundStyle(.secondary).lineLimit(1)
                        }
                    }
                    if let det = log.details, !det.isEmpty {
                        Text(det).font(.caption).foregroundStyle(.secondary)
                    }
                }
            }
        }
    }

    private var createUserSheet: some View {
        NavigationStack {
            Form {
                TextField("Username", text: $newUsername)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                TextField("Display Name", text: $newDisplayName)
                SecureField("Password (min 8 chars)", text: $newPassword)
                Picker("Role", selection: $newRole) {
                    Text("Member").tag("member")
                    Text("Admin").tag("admin")
                }
            }
            .navigationTitle("Create User")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { showCreateUser = false }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Create") {
                        let u = newUsername, d = newDisplayName, p = newPassword, r = newRole
                        newUsername = ""; newDisplayName = ""; newPassword = ""; newRole = "member"
                        showCreateUser = false
                        Task { await vm.adminCreateUser(username: u, displayName: d, password: p, role: r) }
                    }
                    .disabled(newUsername.count < 3 || newDisplayName.isEmpty || newPassword.count < 8)
                }
            }
        }
    }

    private func adminStatTile(_ title: String, value: String, subtitle: String, symbol: String, tint: Color) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 6) {
                Image(systemName: symbol).font(.caption.weight(.bold)).foregroundStyle(tint)
                Text(title).font(.caption.weight(.semibold)).foregroundStyle(tint)
            }
            Text(value).font(.title2.bold())
            Text(subtitle).font(.caption2).foregroundStyle(.secondary).lineLimit(1)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(13)
        .background(tint.opacity(0.11), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).stroke(tint.opacity(0.22), lineWidth: 1))
    }

    private func serviceStatusRow(_ name: String, active: Bool, activeLabel: String, inactiveLabel: String) -> some View {
        HStack {
            Text(name).font(.subheadline.weight(.medium))
            Spacer()
            badgeChip(active ? activeLabel : inactiveLabel, color: active ? SankaColors.activityWalking : SankaColors.muted)
        }
    }

    private func badgeChip(_ text: String, color: Color) -> some View {
        Text(text)
            .font(.sanka(.caption, weight: .semibold))
            .foregroundStyle(color)
            .padding(.horizontal, 7)
            .padding(.vertical, 2)
            .background(color.opacity(0.14), in: RoundedRectangle(cornerRadius: 6, style: .continuous))
    }
}

private struct AdminUserDialogsModifier: ViewModifier {
    @ObservedObject var vm: SankaViewModel
    @Binding var editNameUser: AdminUserDto?
    @Binding var editNameText: String
    @Binding var resetPwUser: AdminUserDto?
    @Binding var resetPwText: String
    @Binding var deleteUserTarget: AdminUserDto?
    @Binding var suspendUserTarget: AdminUserDto?
    @Binding var roleChangeTarget: AdminUserDto?
    @Binding var revokePlanTarget: AdminUserDto?

    private var editNamePresented: Binding<Bool> {
        Binding(get: { editNameUser != nil }, set: { if !$0 { editNameUser = nil; editNameText = "" } })
    }

    private var resetPwPresented: Binding<Bool> {
        Binding(get: { resetPwUser != nil }, set: { if !$0 { resetPwUser = nil; resetPwText = "" } })
    }

    private var deletePresented: Binding<Bool> {
        Binding(get: { deleteUserTarget != nil }, set: { if !$0 { deleteUserTarget = nil } })
    }

    private var suspendPresented: Binding<Bool> {
        Binding(get: { suspendUserTarget != nil }, set: { if !$0 { suspendUserTarget = nil } })
    }

    private var rolePresented: Binding<Bool> {
        Binding(get: { roleChangeTarget != nil }, set: { if !$0 { roleChangeTarget = nil } })
    }

    private var revokePlanPresented: Binding<Bool> {
        Binding(get: { revokePlanTarget != nil }, set: { if !$0 { revokePlanTarget = nil } })
    }

    func body(content: Content) -> some View {
        let withAlerts = content
            .alert("Change Display Name", isPresented: editNamePresented, presenting: editNameUser) { u in
                TextField("New display name", text: $editNameText)
                Button("Cancel", role: .cancel) { editNameText = "" }
                Button("Save") {
                    let name = editNameText
                    editNameText = ""
                    Task { await vm.adminSetDisplayName(id: u.id, displayName: name) }
                }
            } message: { u in
                Text("Update the display name shown for @\(u.username).")
            }
            .alert("Reset Password", isPresented: resetPwPresented, presenting: resetPwUser) { u in
                SecureField("New password (min 8 chars)", text: $resetPwText)
                Button("Cancel", role: .cancel) { resetPwText = "" }
                Button("Reset") {
                    let pw = resetPwText
                    resetPwText = ""
                    Task { await vm.adminResetPassword(id: u.id, password: pw) }
                }
            } message: { u in
                Text("Reset password for @\(u.username). Their active sessions will be signed out.")
            }

        let withAccountDialogs = withAlerts
            .confirmationDialog("Delete account?", isPresented: deletePresented, titleVisibility: .visible, presenting: deleteUserTarget) { u in
                Button("Delete @\(u.username)", role: .destructive) {
                    Task { await vm.adminDeleteUser(id: u.id) }
                }
                Button("Cancel", role: .cancel) {}
            } message: { u in
                Text("@\(u.username) will be signed out immediately and their account data permanently erased.")
            }
            .confirmationDialog("Suspend account?", isPresented: suspendPresented, titleVisibility: .visible, presenting: suspendUserTarget) { u in
                Button("Suspend @\(u.username)", role: .destructive) {
                    Task { await vm.setUserActive(id: u.id, active: false) }
                }
                Button("Cancel", role: .cancel) {}
            } message: { u in
                Text("@\(u.username) will be signed out immediately and blocked from signing in until reactivated.")
            }

        return withAccountDialogs
            .confirmationDialog(
                roleChangeTarget?.role == "admin" ? "Remove Admin access?" : "Promote to Admin?",
                isPresented: rolePresented,
                titleVisibility: .visible,
                presenting: roleChangeTarget
            ) { u in
                let nextRole = u.role == "admin" ? "member" : "admin"
                Button(u.role == "admin" ? "Remove Admin" : "Promote to Admin", role: u.role == "admin" ? .destructive : nil) {
                    Task { await vm.adminSetUserRole(id: u.id, role: nextRole) }
                }
                Button("Cancel", role: .cancel) {}
            } message: { u in
                Text(u.role == "admin"
                     ? "@\(u.username) will lose access to the server admin console."
                     : "@\(u.username) will be able to manage user accounts, invite links, and server settings.")
            }
            .confirmationDialog("Revoke manual plan?", isPresented: revokePlanPresented, titleVisibility: .visible, presenting: revokePlanTarget) { u in
                Button("Revoke Plan", role: .destructive) {
                    Task { await vm.adminSetSubscription(id: u.id, tier: "free", durationDays: 0) }
                }
                Button("Cancel", role: .cancel) {}
            } message: { u in
                Text("@\(u.username) will immediately revert to the Free plan.")
            }
    }
}

private struct AdminInviteDialogsModifier: ViewModifier {
    @ObservedObject var vm: SankaViewModel
    @Binding var confirmDeleteAll: Bool
    @Binding var confirmClearLogs: Bool
    @Binding var confirmDeleteActive: AdminInviteDto?
    @Binding var revokeInviteTarget: AdminInviteDto?

    private var deleteActivePresented: Binding<Bool> {
        Binding(get: { confirmDeleteActive != nil }, set: { if !$0 { confirmDeleteActive = nil } })
    }

    private var revokeInvitePresented: Binding<Bool> {
        Binding(get: { revokeInviteTarget != nil }, set: { if !$0 { revokeInviteTarget = nil } })
    }

    func body(content: Content) -> some View {
        let withBulk = content
            .confirmationDialog("Delete all invite links?", isPresented: $confirmDeleteAll, titleVisibility: .visible) {
                Button("Delete all", role: .destructive) {
                    Task { await vm.clearAdminInvites(onlyInactive: false) }
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("Every user creation link and code is removed, including active ones.")
            }
            .confirmationDialog("Clear all activity logs?", isPresented: $confirmClearLogs, titleVisibility: .visible) {
                Button("Clear All Logs", role: .destructive) {
                    Task { await vm.adminClearLogs() }
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("This removes all recorded admin audit logs from the server.")
            }

        return withBulk
            .confirmationDialog("Delete active link?", isPresented: deleteActivePresented, titleVisibility: .visible, presenting: confirmDeleteActive) { inv in
                Button("Delete \(inv.shortCode)", role: .destructive) {
                    Task { await vm.deleteAdminInvite(inv.id) }
                }
                Button("Cancel", role: .cancel) {}
            } message: { _ in
                Text("This link still works. Deleting it stops anyone from using it to create an account.")
            }
            .confirmationDialog("Revoke invite link?", isPresented: revokeInvitePresented, titleVisibility: .visible, presenting: revokeInviteTarget) { inv in
                Button("Revoke \(inv.shortCode)", role: .destructive) {
                    Task { await vm.revokeAdminInvite(inv.id) }
                }
                Button("Cancel", role: .cancel) {}
            } message: { _ in
                Text("Anyone with this link will no longer be able to use it to create an account.")
            }
    }
}
