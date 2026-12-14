import SwiftUI

struct BubblesView: View {
    @ObservedObject var vm: SankaViewModel
    let isTablet: Bool
    @Environment(\.colorScheme) private var colorScheme
    @State private var showEventsTab: Bool = false

    private let palette = ["#0D9488", "#4F46E5", "#10B981", "#F59E0B", "#E11D48", "#06B6D4"]
    private let bubbleIcons = ["home", "work", "school", "cafe", "gym", "pin"]
    @State private var studioPulse = false

    var body: some View {
        if vm.bubbleDraft.active {
            bubbleStudio
        } else {
            VStack(alignment: .leading, spacing: 14) {
                SankaRadarHeroCard(
                    title: "Bubble Map Spaces",
                    subtitle: "Draw personal or group geofence zones for instant arrival & departure alerts",
                    symbol: "dot.radiowaves.left.and.right",
                    badge: "\(vm.bubbles.count) active"
                )

                Button {
                    vm.startBubbleStudio()
                } label: {
                    Label("Create New Bubble Space", systemImage: "plus.circle.fill")
                }
                .buttonStyle(SankaPrimaryButtonStyle())

                Picker("View", selection: $showEventsTab) {
                    Text("My Bubbles (\(vm.bubbles.count))").tag(false)
                    Text("Alerts (\(vm.bubbleEvents.count))").tag(true)
                }
                .pickerStyle(.segmented)

                ScrollView {
                    LazyVStack(spacing: 10) {
                        if !showEventsTab {
                            if vm.bubbles.isEmpty {
                                SankaCard {
                                    Text("Create your first Bubble Space").font(.headline)
                                    Text("Draw circular geofences on the map (Home, Office, Campus) to receive arrival and departure notifications.")
                                        .font(.subheadline)
                                        .foregroundStyle(.secondary)
                                    Button {
                                        vm.startBubbleStudio()
                                    } label: {
                                        Label("Open Map Studio", systemImage: "dot.radiowaves.left.and.right")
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
                                                Text(b.name).font(.sanka(15, weight: .semibold))
                                                Text("\(b.scope == "personal" ? "Personal Private" : "Shared Group") • \(Int(b.radiusM))m radius")
                                                    .font(.sanka(11.5))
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
                                                Task { await vm.deleteBubble(b.id) }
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
        }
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
                scrubberPoint: nil,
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
                .font(.system(size: 16, weight: .bold))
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
                    Text(isEditing ? "Edit Bubble Space" : "Place Bubble on Map").font(.sanka(18, weight: .bold))
                    Spacer()
                    Button { vm.bubbleDraft.active = false } label: {
                        Image(systemName: "xmark.circle.fill").font(.title3).foregroundStyle(.secondary)
                    }
                }

                TextField("Bubble Name (Home, Office…)", text: $vm.bubbleDraft.name)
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
                        Text("Bubble Radius").font(.subheadline.weight(.semibold))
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

                if !isEditing {
                    Picker("Scope", selection: $vm.bubbleDraft.scope) {
                        Text("Personal Private").tag("personal")
                        Text("Shared Group").tag("group")
                    }
                    .pickerStyle(.segmented)
                }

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
                        Label(isEditing ? "Save Changes" : "Save Bubble", systemImage: "checkmark")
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
