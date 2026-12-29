import SwiftUI

struct BubblesView: View {
    @ObservedObject var vm: SankaViewModel
    let isTablet: Bool
    @Environment(\.colorScheme) private var colorScheme
    @State private var showEventsTab: Bool = false
    @State private var confirmDelete: BubbleDto?

    private let palette = ["#0D9488", "#4F46E5", "#10B981", "#F59E0B", "#E11D48", "#06B6D4"]
    private let bubbleIcons = ["home", "work", "school", "cafe", "gym", "pin"]
    @State private var studioPulse = false

    var body: some View {
        if vm.bubbleDraft.active {
            bubbleStudio
        } else {
            VStack(alignment: .leading, spacing: 14) {
                SankaRadarHeroCard(
                    title: "Place Alerts",
                    subtitle: "Mark places like Home or Work for instant arrival & departure alerts",
                    symbol: "dot.radiowaves.left.and.right",
                    badge: "\(vm.bubbles.count) active"
                )

                Button {
                    vm.startBubbleStudio()
                } label: {
                    HStack(spacing: 8) {
                        Label("Create Place Alert", systemImage: "plus.circle.fill")
                        if !vm.canCreateMoreBubbles {
                            SankaPaidBadge(tier: vm.requiredTierForMoreBubbles, compact: true)
                        }
                    }
                }
                .buttonStyle(SankaPrimaryButtonStyle())

                Picker("View", selection: $showEventsTab) {
                    Text("My Places (\(vm.bubbles.count))").tag(false)
                    Text("Alert History (\(vm.bubbleEvents.count))").tag(true)
                }
                .pickerStyle(.segmented)

                ScrollView {
                    LazyVStack(spacing: 10) {
                        if !showEventsTab {
                            if vm.bubbles.isEmpty {
                                SankaCard {
                                    Text("Create your first place alert").font(.headline)
                                    Text("Mark a place on the map (Home, Office, School) to receive arrival and departure notifications.")
                                        .font(.subheadline)
                                        .foregroundStyle(.secondary)
                                    Button {
                                        vm.startBubbleStudio()
                                    } label: {
                                        Label("Choose a Place on Map", systemImage: "dot.radiowaves.left.and.right")
                                    }
                                    .buttonStyle(SankaPrimaryButtonStyle())
                                }
                            } else {
                                ForEach(vm.bubbles) { b in
                                    let tint = Color(hex: b.color)
                                    SankaCard(padding: 12) {
                                        HStack(spacing: 10) {
                                            Image(systemName: SankaIconCatalog.bubbleSymbol(b.icon))
                                                .foregroundStyle(tint)
                                                .frame(width: 40, height: 40)
                                                .background(tint.opacity(0.14), in: Circle())
                                            VStack(alignment: .leading, spacing: 2) {
                                                Text(b.name).font(.sanka(.body, weight: .semibold))
                                                Text("\(b.scope == "personal" ? "Only you" : "Shared with \(groupName(b.groupId))") • \(Int(b.radiusM))m radius")
                                                    .font(.sanka(.caption))
                                                    .foregroundStyle(SankaColors.muted)
                                            }
                                            Spacer()
                                            Button {
                                                SankaHaptics.tap()
                                                vm.editBubble(b)
                                            } label: {
                                                Image(systemName: "pencil.circle.fill")
                                                    .font(.title3)
                                                    .foregroundStyle(SankaColors.brandPrimary)
                                            }
                                            Button {
                                                SankaHaptics.tap()
                                                Task { await vm.toggleBubbleMute(b) }
                                            } label: {
                                                Image(systemName: b.muted ? "bell.slash.fill" : "bell.badge.fill")
                                                    .foregroundStyle(b.muted ? .secondary : tint)
                                            }
                                            Button(role: .destructive) {
                                                SankaHaptics.tap()
                                                confirmDelete = b
                                            } label: {
                                                Image(systemName: "trash")
                                            }
                                        }
                                    }
                                    .onTapGesture {
                                        SankaHaptics.tap()
                                        vm.editBubble(b)
                                    }
                                }
                            }
                        } else {
                            if vm.bubbleEvents.isEmpty {
                                SankaCard {
                                    Text("No alerts yet").font(.headline)
                                    Text("Arrival and departure events will show here in real time.")
                                        .font(.subheadline)
                                        .foregroundStyle(.secondary)
                                }
                            } else {
                                ForEach(vm.bubbleEvents) { ev in
                                    let verb = ev.eventType == "exit" ? "left" : "arrived at"
                                    SankaCard(padding: 14) {
                                        HStack(spacing: 12) {
                                            Image(systemName: ev.eventType == "exit" ? "arrow.up.right.circle.fill" : "arrow.down.left.circle.fill")
                                                .font(.title3)
                                                .foregroundStyle(Color(hex: ev.bubbleColor))
                                            VStack(alignment: .leading, spacing: 2) {
                                                Text("\(ev.subjectName) \(verb) \(ev.bubbleName)").font(.subheadline.weight(.semibold))
                                                Text(SankaFormatting.relativeTime(ev.triggeredAt))
                                                    .font(.caption)
                                                    .foregroundStyle(.secondary)
                                            }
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
            .alert(
                "Delete \(confirmDelete?.name ?? "place alert")?",
                isPresented: Binding(get: { confirmDelete != nil }, set: { if !$0 { confirmDelete = nil } }),
                presenting: confirmDelete
            ) { doomed in
                Button("Delete", role: .destructive) {
                    SankaHaptics.tap()
                    Task { await vm.deleteBubble(doomed.id) }
                }
                Button("Cancel", role: .cancel) {}
            } message: { doomed in
                Text(doomed.scope == "group"
                     ? "It disappears for everyone in \(groupName(doomed.groupId)) and its alerts stop. This can't be undone."
                     : "Its arrival and departure alerts stop. This can't be undone.")
            }
        }
    }

    private func groupName(_ id: String?) -> String {
        vm.groups.first { $0.id == id }?.name ?? "your group"
    }

    /// Who sees a bubble: only you, or exactly one of your groups (its members only). Only the
    /// bubble's owner can change it; group admins editing someone's bubble see who it's shared with.
    private var sharingPicker: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Who sees it").font(.subheadline.weight(.semibold))
            if !vm.bubbleDraft.canChangeSharing {
                Text("Shared with \(groupName(vm.bubbleDraft.groupId)). Only the person who made it can change this.")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        sharingChip("Only me", symbol: "lock.fill", selected: vm.bubbleDraft.scope == "personal") {
                            vm.bubbleDraft.scope = "personal"
                            vm.bubbleDraft.groupId = nil
                        }
                        ForEach(vm.groups) { g in
                            sharingChip(g.name, symbol: "person.3.fill", selected: vm.bubbleDraft.scope == "group" && vm.bubbleDraft.groupId == g.id) {
                                vm.bubbleDraft.scope = "group"
                                vm.bubbleDraft.groupId = g.id
                            }
                        }
                    }
                }
                Text(vm.bubbleDraft.scope == "group"
                     ? "Everyone in \(groupName(vm.bubbleDraft.groupId)) sees this place alert and can get its notifications. Nobody outside the group does."
                     : "Only you see this place alert and get its notifications.")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
    }

    private func sharingChip(_ title: String, symbol: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button {
            SankaHaptics.tick()
            withAnimation(.spring(response: 0.3, dampingFraction: 0.85)) { action() }
        } label: {
            HStack(spacing: 5) {
                Image(systemName: symbol).font(.caption2.weight(.semibold))
                Text(title).font(.sanka(.footnote, weight: .semibold)).lineLimit(1)
            }
            .padding(.horizontal, 12)
            .frame(height: 32)
            .foregroundStyle(selected ? .white : SankaColors.ink)
            .background(selected ? SankaColors.brandPrimary : SankaColors.bgElevated, in: Capsule())
        }
        .buttonStyle(.plain)
    }

    private var bubbleStudio: some View {
        let draftTint = Color(hex: vm.bubbleDraft.color)
        let mapPane = ZStack {
            MapLibreView(
                serverURL: vm.serverURL,
                currentUserId: vm.currentUser?.id,
                members: vm.displayMembers,
                bubbles: vm.bubbles,
                showBubbles: true,
                historySegments: [],
                bubbleDraft: vm.bubbleDraft,
                cameraTarget: vm.cameraTarget,
                isDark: colorScheme == .dark,
                onCameraIdleCenter: { lat, lng in
                    vm.bubbleDraft.centerLat = lat
                    vm.bubbleDraft.centerLng = lng
                }
            )
            Circle()
                .stroke(draftTint.opacity(studioPulse ? 0.0 : 0.6), lineWidth: 2.5)
                .frame(width: 58, height: 58)
                .scaleEffect(studioPulse ? 1.7 : 0.8)
                .animation(.easeOut(duration: 1.5).repeatForever(autoreverses: false), value: studioPulse)
            Image(systemName: SankaIconCatalog.bubbleSymbol(vm.bubbleDraft.icon))
                .font(.body.weight(.bold))
                .foregroundStyle(.white)
                .frame(width: 36, height: 36)
                .background(draftTint, in: Circle())
                .overlay(Circle().stroke(.white, lineWidth: 2.5))
                .shadow(color: .black.opacity(0.24), radius: 5, y: 2)
        }
        .onAppear { studioPulse = true }

        let isEditing = vm.bubbleDraft.editingBubbleId != nil
        let formPane = ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                HStack {
                    Text(isEditing ? "Edit Place Alert" : "Place Alert on Map").font(.sanka(18, weight: .bold))
                    Spacer()
                    Button { vm.bubbleDraft.active = false } label: {
                        Image(systemName: "xmark.circle.fill").font(.title3).foregroundStyle(.secondary)
                    }
                }

                TextField("Place Name (Home, Office…)", text: $vm.bubbleDraft.name)
                    .padding(12)
                    .background(SankaColors.bgSurface, in: RoundedRectangle(cornerRadius: 12))
                    .overlay(RoundedRectangle(cornerRadius: 12).stroke(SankaColors.borderSubtle, lineWidth: 1))

                // Bubble Icon Picker
                HStack(spacing: 8) {
                    ForEach(bubbleIcons, id: \.self) { ic in
                        let sel = vm.bubbleDraft.icon == ic
                        Button {
                            vm.bubbleDraft.icon = ic
                        } label: {
                            Image(systemName: SankaIconCatalog.bubbleSymbol(ic))
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(sel ? .white : .secondary)
                                .frame(maxWidth: .infinity)
                                .frame(height: 38)
                                .background(sel ? draftTint : Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 11, style: .continuous))
                        }
                    }
                }

                VStack(alignment: .leading, spacing: 6) {
                    HStack {
                        Text("Alert Radius").font(.subheadline.weight(.semibold))
                        Spacer()
                        Text(SankaFormatting.distance(vm.bubbleDraft.radiusM))
                            .font(.subheadline.weight(.bold))
                            .foregroundStyle(SankaColors.brandPrimary)
                    }
                    Slider(value: $vm.bubbleDraft.radiusM, in: 50...5000, step: 25)
                        .tint(SankaColors.brandPrimary)
                    HStack(spacing: 6) {
                        ForEach([(100.0, "100m"), (250.0, "250m"), (500.0, "500m"), (1000.0, "1km")], id: \.0) { val, lbl in
                            let active = abs(vm.bubbleDraft.radiusM - val) < 20
                            Button(lbl) { vm.bubbleDraft.radiusM = val }
                                .font(.caption.weight(.semibold))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 6)
                                .background(active ? draftTint : Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
                                .foregroundStyle(active ? .white : .primary)
                        }
                    }
                }

                sharingPicker

                HStack(spacing: 12) {
                    ForEach(palette, id: \.self) { hex in
                        Circle()
                            .fill(Color(hex: hex))
                            .frame(width: 30, height: 30)
                            .overlay(
                                Circle().stroke(Color.primary, lineWidth: vm.bubbleDraft.color == hex ? 3 : 0)
                            )
                            .onTapGesture { vm.bubbleDraft.color = hex }
                    }
                }

                Toggle("Notify on Arrive", isOn: $vm.bubbleDraft.triggerOnEnter)
                Toggle("Notify on Leave", isOn: $vm.bubbleDraft.triggerOnExit)

                HStack(spacing: 10) {
                    Button("Cancel") { vm.bubbleDraft.active = false }
                        .buttonStyle(SankaSecondaryButtonStyle())
                    Button {
                        Task { await vm.saveBubbleDraft() }
                    } label: {
                        Label(isEditing ? "Save Changes" : "Save Place Alert", systemImage: "checkmark")
                    }
                    .buttonStyle(SankaPrimaryButtonStyle())
                }
            }
            .padding(16)
        }
        .background(SankaColors.bgCanvas)

        return Group {
            if isTablet {
                HStack(spacing: 0) {
                    formPane.frame(width: 370)
                    Divider()
                    mapPane
                }
            } else {
                VStack(spacing: 0) {
                    mapPane.frame(height: 300)
                    formPane
                }
            }
        }
    }
}

/// Standalone full-screen Place Alert (Bubble) editor presented over any tab (via Map long-press,
/// Map tool rail, Group detail, or Personal Place Alerts in Me).
struct PlaceAlertEditorSheet: View {
    @ObservedObject var vm: SankaViewModel
    let isTablet: Bool

    var body: some View {
        ZStack(alignment: .top) {
            BubblesView(vm: vm, isTablet: isTablet)
            if let err = vm.errorMessage {
                HStack(spacing: 10) {
                    Image(systemName: "exclamationmark.triangle.fill")
                        .font(.subheadline.weight(.bold))
                    Text(err)
                        .font(.sanka(.footnote, weight: .semibold))
                        .fixedSize(horizontal: false, vertical: true)
                    Spacer(minLength: 4)
                    Button {
                        SankaHaptics.tap()
                        vm.errorMessage = nil
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.title3.weight(.semibold))
                            .foregroundStyle(.white.opacity(0.92))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Dismiss error")
                }
                .foregroundStyle(.white)
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .frame(maxWidth: 460)
                .background(Color(hex: "#EA4335"), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                .shadow(color: .black.opacity(0.24), radius: 10, y: 4)
                .padding(.horizontal, 14)
                .padding(.top, 12)
                .transition(.move(edge: .top).combined(with: .opacity))
            }
        }
        .animation(.spring(response: 0.30, dampingFraction: 0.85), value: vm.errorMessage)
    }
}
