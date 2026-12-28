import SwiftUI

/// Interactive full-screen map picker for an admin's self-only server-side fake location.
/// Search any place/address by name, tap a saved Place Alert chip, tap anywhere on the map,
/// pan the crosshair, or freeze your current real GPS with one tap — zero coordinate typing required.
struct FakeLocationPickerView: View {
    @ObservedObject var vm: SankaViewModel
    let isTablet: Bool
    @Environment(\.colorScheme) private var colorScheme
    @ObservedObject private var placeCache = PlaceNameCache.shared

    @State private var pulse = false
    @State private var searchQuery = ""
    @State private var searchResults: [PlaceSearchResultDto] = []
    @State private var searching = false
    @State private var searchAttempt = 0
    @State private var searchTask: Task<Void, Never>?
    @State private var pickedPlaceName: String?
    @State private var pickerCamera: CameraTarget?
    @State private var saving = false
    @FocusState private var searchFocused: Bool

    private let activities: [(id: String, label: String, symbol: String)] = [
        ("stationary", "Stationary", "figure.stand"),
        ("walking", "Walking", "figure.walk"),
        ("running", "Running", "figure.run"),
        ("driving", "Driving", "car.fill")
    ]

    private let durations: [(minutes: Int, label: String)] = [
        (0, "Manual"),
        (60, "1h"),
        (180, "3h"),
        (480, "8h"),
        (1440, "24h")
    ]

    static func parseCoordinates(_ raw: String) -> (Double, Double)? {
        let parts = raw
            .replacingOccurrences(of: "°", with: "")
            .split(whereSeparator: { $0 == "," || $0 == " " || $0 == "\t" })
            .map { String($0).trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        guard parts.count == 2,
              let lat = Double(parts[0]),
              let lng = Double(parts[1]),
              lat.isFinite, lng.isFinite,
              lat >= -90, lat <= 90,
              lng >= -180, lng <= 180 else {
            return nil
        }
        return (lat, lng)
    }

    private var displayPlaceTitle: String {
        if let picked = pickedPlaceName, !picked.isEmpty { return picked }
        if let bubble = MemberPresence.bubbleContaining(
            latitude: vm.fakeLocationDraft.latitude,
            longitude: vm.fakeLocationDraft.longitude,
            bubbles: vm.bubbles
        ) {
            return bubble.name
        }
        if let cached = placeCache.name(
            latitude: vm.fakeLocationDraft.latitude,
            longitude: vm.fakeLocationDraft.longitude
        ), !cached.isEmpty {
            return cached
        }
        return "Selected spot on map"
    }

    private func selectSpot(lat: Double, lng: Double, name: String? = nil, zoom: Double = 15.8) {
        vm.fakeLocationDraft.latitude = lat
        vm.fakeLocationDraft.longitude = lng
        pickedPlaceName = name
        if let name, !name.isEmpty, vm.fakeLocationDraft.label.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            vm.fakeLocationDraft.label = String(name.prefix(80))
        }
        pickerCamera = CameraTarget(latitude: lat, longitude: lng, zoom: zoom)
        searchResults = []
        searchFocused = false
    }

    private func scheduleSearch(_ query: String, immediate: Bool = false) {
        searchTask?.cancel()
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.count < 2 {
            searching = false
            searchResults = []
            return
        }
        if let (lat, lng) = Self.parseCoordinates(trimmed) {
            searching = false
            searchResults = [
                PlaceSearchResultDto(
                    name: String(format: "%.5f, %.5f", lat, lng),
                    subtitle: "Jump to coordinates",
                    latitude: lat,
                    longitude: lng
                )
            ]
            return
        }
        searching = true
        searchAttempt += 1
        let biasLat = vm.fakeLocationDraft.latitude
        let biasLng = vm.fakeLocationDraft.longitude
        searchTask = Task {
            if !immediate {
                try? await Task.sleep(nanoseconds: 280_000_000)
            }
            guard !Task.isCancelled else { return }
            let results = await vm.searchPlaces(query: trimmed, biasLat: biasLat, biasLng: biasLng)
            guard !Task.isCancelled else { return }
            await MainActor.run {
                self.searching = false
                self.searchResults = results
            }
        }
    }

    var body: some View {
        let mapPane = ZStack {
            MapLibreView(
                serverURL: vm.serverURL,
                currentUserId: vm.currentUser?.id,
                members: vm.displayMembers,
                bubbles: vm.bubbles,
                showBubbles: true,
                historySegments: [],
                bubbleDraft: nil,
                cameraTarget: pickerCamera,
                isDark: colorScheme == .dark,
                onCameraIdleCenter: { lat, lng in
                    if MemberPresence.distanceMeters(vm.fakeLocationDraft.latitude, vm.fakeLocationDraft.longitude, lat, lng) > 25 {
                        pickedPlaceName = nil
                    }
                    vm.fakeLocationDraft.latitude = lat
                    vm.fakeLocationDraft.longitude = lng
                },
                onMapTap: { lat, lng in
                    SankaHaptics.tick()
                    selectSpot(lat: lat, lng: lng, name: nil, zoom: 15.8)
                }
            )
            Circle()
                .stroke(SankaColors.brandPrimary.opacity(pulse ? 0.0 : 0.6), lineWidth: 2.5)
                .frame(width: 58, height: 58)
                .scaleEffect(pulse ? 1.7 : 0.8)
                .animation(.easeOut(duration: 1.5).repeatForever(autoreverses: false), value: pulse)
                .allowsHitTesting(false)
            Image(systemName: "mappin.and.ellipse")
                .font(.body.weight(.bold))
                .foregroundStyle(.white)
                .frame(width: 38, height: 38)
                .background(SankaColors.brandPrimary, in: Circle())
                .overlay(Circle().stroke(.white, lineWidth: 2.5))
                .shadow(color: .black.opacity(0.24), radius: 5, y: 2)
                .allowsHitTesting(false)

            // Floating Search Bar + Live Results Dropdown
            VStack(spacing: 8) {
                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(SankaColors.brandPrimary)
                    TextField("Search place, mall, cafe, or address…", text: $searchQuery)
                        .focused($searchFocused)
                        .textInputAutocapitalization(.words)
                        .autocorrectionDisabled()
                        .submitLabel(.search)
                        .onChange(of: searchQuery) { _, val in
                            scheduleSearch(val)
                        }
                        .onSubmit {
                            if let first = searchResults.first {
                                SankaHaptics.tap()
                                searchQuery = first.name
                                selectSpot(lat: first.latitude, lng: first.longitude, name: first.name)
                            } else {
                                scheduleSearch(searchQuery, immediate: true)
                            }
                        }
                    if !searchQuery.isEmpty {
                        Button {
                            searchTask?.cancel()
                            searching = false
                            searchQuery = ""
                            searchResults = []
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .foregroundStyle(SankaColors.muted)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Clear search")
                    }
                    Button {
                        vm.fakeLocationDraft.active = false
                    } label: {
                        Image(systemName: "xmark")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(SankaColors.ink)
                            .frame(width: 28, height: 28)
                            .background(Color(.secondarySystemBackground), in: Circle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Close fake location picker")
                }
                .padding(.horizontal, 13)
                .padding(.vertical, 10)
                .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 15, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 15, style: .continuous).stroke(Color.primary.opacity(0.08), lineWidth: 1))
                .shadow(color: .black.opacity(0.16), radius: 10, y: 4)

                if searching {
                    SankaStagedLoader(
                        label: "Searching places…",
                        stillTryingLabel: "Still searching…",
                        timeoutReason: "Place search is taking too long.",
                        style: .inline,
                        stillTryingAfter: 4,
                        timeoutAfter: 10,
                        retryKey: searchAttempt,
                        onRetry: { scheduleSearch(searchQuery, immediate: true) }
                    )
                    .padding(.horizontal, 13)
                    .padding(.vertical, 10)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(Color.primary.opacity(0.08), lineWidth: 1))
                    .shadow(color: .black.opacity(0.14), radius: 10, y: 4)
                } else if !searchResults.isEmpty {
                    VStack(spacing: 0) {
                        ForEach(Array(searchResults.enumerated()), id: \.element.id) { idx, item in
                            Button {
                                SankaHaptics.tap()
                                searchQuery = item.name
                                selectSpot(lat: item.latitude, lng: item.longitude, name: item.name)
                            } label: {
                                HStack(spacing: 10) {
                                    Image(systemName: "mappin.circle.fill")
                                        .font(.body)
                                        .foregroundStyle(SankaColors.brandPrimary)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(item.name)
                                            .font(.sanka(.subheadline, weight: .semibold))
                                            .foregroundStyle(SankaColors.ink)
                                            .lineLimit(1)
                                        if let sub = item.subtitle, !sub.isEmpty {
                                            Text(sub)
                                                .font(.caption)
                                                .foregroundStyle(SankaColors.muted)
                                                .lineLimit(1)
                                        }
                                    }
                                    Spacer(minLength: 4)
                                }
                                .padding(.horizontal, 13)
                                .padding(.vertical, 10)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            if idx < searchResults.count - 1 {
                                Divider().padding(.leading, 40)
                            }
                        }
                    }
                    .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(Color.primary.opacity(0.08), lineWidth: 1))
                    .shadow(color: .black.opacity(0.18), radius: 12, y: 6)
                }
                Spacer()
            }
            .padding(.horizontal, 14)
            .padding(.top, 54)
        }
        .onAppear {
            pulse = true
            pickerCamera = CameraTarget(
                latitude: vm.fakeLocationDraft.latitude,
                longitude: vm.fakeLocationDraft.longitude,
                zoom: 15.2
            )
        }
        .onDisappear { searchTask?.cancel() }

        let quickPickBubbles = vm.bubbles.filter(\.isActive)
        let formContent = VStack(alignment: .leading, spacing: 11) {
            HStack(alignment: .top, spacing: 10) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(displayPlaceTitle)
                        .font(.sanka(.headline, weight: .bold))
                        .foregroundStyle(SankaColors.ink)
                        .lineLimit(2)
                    Text("Tap or drag the map, or search any place above")
                        .font(.caption)
                        .foregroundStyle(SankaColors.muted)
                }
                Spacer(minLength: 4)
                if vm.isFakeLocationActive {
                    Text("Active")
                        .font(.sanka(.caption2, weight: .bold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(SankaColors.brandPrimary, in: Capsule())
                }
            }

            // One-tap Quick Picks: current real GPS + saved Place Alerts (Bubbles)
            if vm.ownLocation != nil || !quickPickBubbles.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        if let real = vm.ownLocation {
                            Button {
                                SankaHaptics.tap()
                                selectSpot(lat: real.latitude, lng: real.longitude, name: "My Current Spot", zoom: 16.0)
                            } label: {
                                Label("Pin Real GPS", systemImage: "location.fill")
                                    .font(.sanka(.caption, weight: .semibold))
                                    .padding(.horizontal, 11)
                                    .frame(height: 30)
                                    .foregroundStyle(SankaColors.brandPrimary)
                                    .background(SankaColors.brandPrimary.opacity(0.12), in: Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                        ForEach(quickPickBubbles) { b in
                            let tint = Color(hex: b.color)
                            Button {
                                SankaHaptics.tap()
                                selectSpot(lat: b.centerLat, lng: b.centerLng, name: b.name, zoom: 16.0)
                            } label: {
                                Label(b.name, systemImage: SankaIconCatalog.bubbleSymbol(b.icon))
                                    .font(.sanka(.caption, weight: .semibold))
                                    .padding(.horizontal, 11)
                                    .frame(height: 30)
                                    .foregroundStyle(tint)
                                    .background(tint.opacity(0.13), in: Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }

            VStack(alignment: .leading, spacing: 5) {
                Text("Activity").font(.sanka(.caption, weight: .semibold)).foregroundStyle(SankaColors.muted)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(activities, id: \.id) { item in
                            let sel = vm.fakeLocationDraft.activityType == item.id
                            Button {
                                SankaHaptics.tick()
                                vm.fakeLocationDraft.activityType = item.id
                            } label: {
                                Label(item.label, systemImage: item.symbol)
                                    .font(.sanka(.caption, weight: .semibold))
                                    .padding(.horizontal, 11)
                                    .frame(height: 32)
                                    .foregroundStyle(sel ? .white : SankaColors.ink)
                                    .background(sel ? SankaColors.brandPrimary : SankaColors.bgElevated, in: Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }

            VStack(alignment: .leading, spacing: 5) {
                Text("Auto-stop").font(.sanka(.caption, weight: .semibold)).foregroundStyle(SankaColors.muted)
                HStack(spacing: 6) {
                    ForEach(durations, id: \.minutes) { d in
                        let sel = vm.fakeLocationDraft.durationMinutes == d.minutes
                        Button {
                            SankaHaptics.tick()
                            vm.fakeLocationDraft.durationMinutes = d.minutes
                        } label: {
                            Text(d.label)
                                .font(.sanka(.caption, weight: .semibold))
                                .frame(maxWidth: .infinity)
                                .frame(height: 30)
                                .foregroundStyle(sel ? .white : SankaColors.ink)
                                .background(sel ? SankaColors.brandPrimary : SankaColors.bgElevated, in: RoundedRectangle(cornerRadius: 9, style: .continuous))
                        }
                        .buttonStyle(.plain)
                    }
                }
            }

            HStack(spacing: 10) {
                if vm.isFakeLocationActive {
                    Button("Turn Off") {
                        SankaHaptics.tap()
                        saving = true
                        Task {
                            await vm.disableFakeLocation()
                            saving = false
                        }
                    }
                    .buttonStyle(SankaSecondaryButtonStyle(tint: .red))
                    .disabled(saving)
                } else {
                    Button("Cancel") {
                        vm.fakeLocationDraft.active = false
                    }
                    .buttonStyle(SankaSecondaryButtonStyle())
                }

                Button {
                    SankaHaptics.medium()
                    saving = true
                    Task {
                        await vm.saveFakeLocation()
                        saving = false
                    }
                } label: {
                    Label(
                        vm.isFakeLocationActive ? "Update Spot" : "Set Fake Location",
                        systemImage: "checkmark.circle.fill"
                    )
                }
                .buttonStyle(SankaPrimaryButtonStyle())
                .disabled(saving)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 14)

        return Group {
            if isTablet {
                HStack(spacing: 0) {
                    ScrollView { formContent }
                        .background(SankaColors.bgCanvas)
                        .frame(width: 370)
                    Divider()
                    mapPane.ignoresSafeArea()
                }
            } else {
                VStack(spacing: 0) {
                    mapPane.frame(maxHeight: .infinity).ignoresSafeArea(edges: .top)
                    Divider()
                    formContent
                        .background(SankaColors.bgCanvas.ignoresSafeArea(edges: .bottom))
                }
            }
        }
    }
}
