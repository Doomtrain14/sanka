import SwiftUI

struct BubblesView: View {
    @ObservedObject var vm: SankaViewModel
    let isTablet: Bool
    @Environment(\.colorScheme) private var colorScheme
    @State private var showEventsTab: Bool = false

    private let palette = ["#0D9488", "#4F46E5", "#10B981", "#F59E0B", "#E11D48", "#06B6D4"]

    var body: some View {
        if vm.bubbleDraft.active {
            bubbleStudio
        } else {
            VStack(alignment: .leading, spacing: 14) {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Bubble Map Spaces").font(.title2.bold())
                        Text("Personal & group geofence triggers")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                    Button {
                        vm.startBubbleStudio()
                    } label: {
                        Label("New", systemImage: "plus.circle.fill")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 14)
                            .frame(height: 44)
                            .background(SankaColors.brandPrimary, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    }
                }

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
                                    SankaCard(padding: 14) {
                                        HStack(spacing: 12) {
                                            Image(systemName: "dot.radiowaves.left.and.right")
                                                .foregroundStyle(tint)
                                                .frame(width: 42, height: 42)
                                                .background(tint.opacity(0.14), in: Circle())
                                            VStack(alignment: .leading, spacing: 2) {
                                                Text(b.name).font(.headline)
                                                Text("\(b.scope == "personal" ? "Personal Private" : "Shared Group") • \(Int(b.radiusM))m radius")
                                                    .font(.caption)
                                                    .foregroundStyle(.secondary)
                                            }
                                            Spacer()
                                            Button {
                                                Task { await vm.toggleBubbleMute(b) }
                                            } label: {
                                                Image(systemName: b.muted ? "bell.slash.fill" : "bell.badge.fill")
                                                    .foregroundStyle(b.muted ? .secondary : tint)
                                            }
                                            Button(role: .destructive) {
                                                Task { await vm.deleteBubble(b.id) }
                                            } label: {
                                                Image(systemName: "trash")
                                            }
                                        }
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
            .background(Color(.systemGroupedBackground))
        }
    }

    private var bubbleStudio: some View {
        let mapPane = ZStack {
            MapLibreView(
                serverURL: vm.serverURL,
                members: vm.liveMembers,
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
            Image(systemName: "scope")
                .font(.title2.weight(.bold))
                .foregroundStyle(Color(hex: vm.bubbleDraft.color))
        }

        let formPane = ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                HStack {
                    Text("Place Bubble on Map").font(.title3.bold())
                    Spacer()
                    Button { vm.bubbleDraft.active = false } label: {
                        Image(systemName: "xmark.circle.fill").font(.title3).foregroundStyle(.secondary)
                    }
                }
                Text("Pan the map to center your bubble, then adjust the radius slider.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)

                TextField("Bubble Name (Home, Office…)", text: $vm.bubbleDraft.name)
                    .padding(12)
                    .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 12))

                VStack(alignment: .leading, spacing: 4) {
                    HStack {
                        Text("Bubble Radius").font(.subheadline.weight(.semibold))
                        Spacer()
                        Text(SankaFormatting.distance(vm.bubbleDraft.radiusM))
                            .font(.subheadline.weight(.bold))
                            .foregroundStyle(SankaColors.brandPrimary)
                    }
                    Slider(value: $vm.bubbleDraft.radiusM, in: 50...5000, step: 25)
                        .tint(SankaColors.brandPrimary)
                }

                Picker("Scope", selection: $vm.bubbleDraft.scope) {
                    Text("Personal Private").tag("personal")
                    Text("Shared Group").tag("group")
                }
                .pickerStyle(.segmented)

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
                        Label("Save Bubble", systemImage: "checkmark")
                    }
                    .buttonStyle(SankaPrimaryButtonStyle())
                }
            }
            .padding(16)
        }
        .background(Color(.systemGroupedBackground))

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
