import SwiftUI

/// Interactive full-screen planner for an admin's self-only server-side road-following fake journey.
/// Pick Start (A) and Destination (B) via place search, saved Place Alerts, current spot, or map tap,
/// tune activity & average speed, preview the real road route, and start live movement.
struct FakeJourneyPickerView: View {
    @ObservedObject var vm: SankaViewModel
    let isTablet: Bool
    @Environment(\.colorScheme) private var colorScheme
    @ObservedObject private var placeCache = PlaceNameCache.shared

    enum Endpoint: String, CaseIterable {
        case from = "Start (A)"
        case to = "Destination (B)"
    }

    @State private var editingEndpoint: Endpoint = .to
    @State private var pulse = false
    @State private var searchQuery = ""
    @State private var searchResults: [PlaceSearchResultDto] = []
    @State private var searching = false
    @State private var searchAttempt = 0
    @State private var searchTask: Task<Void, Never>?
    @State private var previewTask: Task<Void, Never>?
    @State private var preview: FakeJourneyPreviewDto?
    @State private var previewError: String?
    @State private var loadingPreview = false
    @State private var previewAttempt = 0
    @State private var pickerCamera: CameraTarget?
    @State private var starting = false
    @FocusState private var searchFocused: Bool

    private let activities: [(id: String, label: String, symbol: String, defaultKMH: Double)] = [
        ("driving", "Driving", "car.fill", 40),
        ("walking", "Walking", "figure.walk", 5),
        ("running", "Running", "figure.run", 10)
    ]

    private var speedPresets: [Double] {
        switch vm.fakeJourneyDraft.activityType {
        case "walking": return [3, 5, 6, 8]
        case "running": return [8, 10, 12, 15]
        default: return [25, 40, 60, 80, 100]
        }
    }

    private var speedRange: ClosedRange<Double> {
        switch vm.fakeJourneyDraft.activityType {
        case "walking": return 1...12
        case "running": return 4...25
        default: return 5...160
        }
    }

    private var activeEndpointTint: Color {
        editingEndpoint == .from ? Color(hex: "#16A34A") : Color(hex: "#DC2626")
    }

    private var previewSegments: [ActivitySegmentDto] {
        let d = vm.fakeJourneyDraft
        var segs: [ActivitySegmentDto] = []
        if let prev = preview, prev.points.count >= 2 {
            let coords = prev.points.map {
                PathCoordinateDto(latitude: $0.latitude, longitude: $0.longitude, speedMPS: prev.avgSpeedKMH / 3.6, recordedAt: "")
            }
            segs.append(ActivitySegmentDto(
                activityType: prev.activityType,
                startedAt: "preview-route",
                endedAt: "preview-route",
                durationSec: Int64(prev.durationSec),
                distanceM: prev.distanceM,
                avgSpeedMPS: prev.avgSpeedKMH / 3.6,
                maxSpeedMPS: prev.avgSpeedKMH / 3.6,
                isStop: false,
                centerLat: (d.fromLatitude + d.toLatitude) / 2,
                centerLng: (d.fromLongitude + d.toLongitude) / 2,
                points: coords,
                place: nil
            ))
        }
        return segs
    }

    private func labelFor(lat: Double, lng: Double, stored: String, fallback: String) -> String {
        let trimmed = stored.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmed.isEmpty { return trimmed }
        if let b = MemberPresence.bubbleContaining(latitude: lat, longitude: lng, bubbles: vm.bubbles) {
            return b.name
        }
        if let cached = placeCache.name(latitude: lat, longitude: lng), !cached.isEmpty {
            return cached
        }
        return fallback
    }

    private var fromTitle: String {
        labelFor(
            lat: vm.fakeJourneyDraft.fromLatitude,
            lng: vm.fakeJourneyDraft.fromLongitude,
            stored: vm.fakeJourneyDraft.fromLabel,
            fallback: String(format: "%.4f, %.4f", vm.fakeJourneyDraft.fromLatitude, vm.fakeJourneyDraft.fromLongitude)
        )
    }

    private var toTitle: String {
        guard vm.fakeJourneyDraft.toPicked else { return "Tap map or search destination" }
        return labelFor(
            lat: vm.fakeJourneyDraft.toLatitude,
            lng: vm.fakeJourneyDraft.toLongitude,
            stored: vm.fakeJourneyDraft.toLabel,
            fallback: String(format: "%.4f, %.4f", vm.fakeJourneyDraft.toLatitude, vm.fakeJourneyDraft.toLongitude)
        )
    }

    private func assignEndpoint(lat: Double, lng: Double, name: String?, moveCamera: Bool = true) {
        if editingEndpoint == .from {
            vm.fakeJourneyDraft.fromLatitude = lat
            vm.fakeJourneyDraft.fromLongitude = lng
            vm.fakeJourneyDraft.fromLabel = name.map { String($0.prefix(80)) } ?? ""
        } else {
            vm.fakeJourneyDraft.toLatitude = lat
            vm.fakeJourneyDraft.toLongitude = lng
            vm.fakeJourneyDraft.toLabel = name.map { String($0.prefix(80)) } ?? ""
            vm.fakeJourneyDraft.toPicked = true
        }
        searchResults = []
        searchFocused = false
        if moveCamera {
            pickerCamera = CameraTarget(latitude: lat, longitude: lng, zoom: 15.2)
        }
        schedulePreview(fitRoute: moveCamera && vm.fakeJourneyDraft.toPicked)
    }

    private func swapEndpoints() {
        SankaHaptics.tap()
        let d = vm.fakeJourneyDraft
        vm.fakeJourneyDraft.fromLatitude = d.toLatitude
        vm.fakeJourneyDraft.fromLongitude = d.toLongitude
        vm.fakeJourneyDraft.fromLabel = d.toLabel
        vm.fakeJourneyDraft.toLatitude = d.fromLatitude
        vm.fakeJourneyDraft.toLongitude = d.fromLongitude
        vm.fakeJourneyDraft.toLabel = d.fromLabel
        vm.fakeJourneyDraft.toPicked = true
        schedulePreview(fitRoute: true)
    }

    private func scheduleSearch(_ query: String, immediate: Bool = false) {
        searchTask?.cancel()
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.count < 2 {
            searching = false
            searchResults = []
            return
        }
        if let (lat, lng) = FakeLocationPickerView.parseCoordinates(trimmed) {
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
        let biasLat = editingEndpoint == .from ? vm.fakeJourneyDraft.fromLatitude : vm.fakeJourneyDraft.toLatitude
        let biasLng = editingEndpoint == .from ? vm.fakeJourneyDraft.fromLongitude : vm.fakeJourneyDraft.toLongitude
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

    private func schedulePreview(fitRoute: Bool = false) {
        previewTask?.cancel()
        guard vm.fakeJourneyDraft.toPicked else {
            preview = nil
            previewError = nil
            loadingPreview = false
            return
        }
        loadingPreview = true
        previewError = nil
        previewAttempt += 1
        let snapshot = vm.fakeJourneyDraft
        previewTask = Task {
            try? await Task.sleep(nanoseconds: 280_000_000)
            guard !Task.isCancelled else { return }
            let res = await vm.previewFakeJourney(draft: snapshot)
            guard !Task.isCancelled else { return }
            await MainActor.run {
                self.loadingPreview = false
                switch res {
                case .success(let p):
                    self.preview = p
                    self.previewError = nil
                    if fitRoute, p.points.count >= 2 {
                        let fit = SankaGeoMath.cameraToFit(p.points.map { ($0.latitude, $0.longitude) })
                        self.pickerCamera = CameraTarget(latitude: fit.latitude, longitude: fit.longitude, zoom: min(fit.zoom, 15.5))
                    }
                case .failure(let err):
                    self.preview = nil
                    self.previewError = err.localizedDescription
                }
            }
        }
    }

    static func formatDistance(_ meters: Double) -> String {
        if meters >= 1000 {
            return String(format: "%.2f km", meters / 1000.0)
        }
        return "\(Int(meters.rounded())) m"
    }

    static func formatDuration(_ sec: Int) -> String {
        let clamped = max(0, sec)
        if clamped < 60 { return "\(clamped)s" }
        let h = clamped / 3600
        let m = Int(ceil(Double(clamped % 3600) / 60.0))
        return h > 0 ? "\(h)h \(m)m" : "\(m) min"
    }

    var body: some View {
        let mapPane = ZStack {
            MapLibreView(
                serverURL: vm.serverURL,
                currentUserId: vm.currentUser?.id,
                members: vm.displayMembers,
                bubbles: vm.bubbles,
                showBubbles: true,
                historySegments: previewSegments,
                bubbleDraft: nil,
                cameraTarget: pickerCamera,
                isDark: colorScheme == .dark,
                onMapTap: { lat, lng in
                    SankaHaptics.tick()
                    assignEndpoint(lat: lat, lng: lng, name: nil, moveCamera: false)
                },
                highlightedSegments: previewSegments.isEmpty ? nil : Set([0])
            )

            // Center targeting badge (tap "Pin Center" or simply tap any point on the map)
            Circle()
                .stroke(activeEndpointTint.opacity(pulse ? 0.0 : 0.45), lineWidth: 2)
                .frame(width: 44, height: 44)
                .scaleEffect(pulse ? 1.55 : 0.85)
                .animation(.easeOut(duration: 1.5).repeatForever(autoreverses: false), value: pulse)
                .allowsHitTesting(false)

            VStack(spacing: 8) {
                HStack(spacing: 8) {
                    HStack(spacing: 8) {
                        Image(systemName: "magnifyingglass")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(SankaColors.muted)
                        TextField(
                            editingEndpoint == .from ? "Search start place (A)…" : "Search destination (B)…",
                            text: $searchQuery
                        )
                        .focused($searchFocused)
                        .submitLabel(.search)
                        .autocorrectionDisabled()
                        .onChange(of: searchQuery) { _, val in scheduleSearch(val) }
                        .onSubmit { scheduleSearch(searchQuery, immediate: true) }

                        if !searchQuery.isEmpty {
                            Button {
                                searchQuery = ""
                                searchResults = []
                            } label: {
                                Image(systemName: "xmark.circle.fill")
                                    .foregroundStyle(SankaColors.muted)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 12)
                    .frame(height: 44)
                    .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(Color.primary.opacity(0.08), lineWidth: 1))
                    .shadow(color: .black.opacity(0.14), radius: 8, y: 3)

                    Button {
                        vm.fakeJourneyDraft.active = false
                    } label: {
                        Image(systemName: "xmark")
                            .font(.subheadline.weight(.bold))
                            .foregroundStyle(SankaColors.ink)
                            .frame(width: 44, height: 44)
                            .background(.ultraThinMaterial, in: Circle())
                            .overlay(Circle().stroke(Color.primary.opacity(0.08), lineWidth: 1))
                            .shadow(color: .black.opacity(0.14), radius: 8, y: 3)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Close journey planner")
                }

                if searching && searchResults.isEmpty {
                    SankaStagedLoader(
                        label: "Searching places…",
                        stillTryingLabel: "Still searching…",
                        timeoutReason: "Place search took too long.",
                        style: .inline,
                        retryKey: "\(searchQuery)-\(searchAttempt)",
                        onRetry: { scheduleSearch(searchQuery, immediate: true) }
                    )
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                }

                if !searchResults.isEmpty {
                    VStack(spacing: 0) {
                        ForEach(Array(searchResults.prefix(5).enumerated()), id: \.element.id) { idx, item in
                            Button {
                                SankaHaptics.tap()
                                searchQuery = item.name
                                assignEndpoint(lat: item.latitude, lng: item.longitude, name: item.name, moveCamera: true)
                            } label: {
                                HStack(spacing: 10) {
                                    Image(systemName: "mappin.circle.fill")
                                        .foregroundStyle(activeEndpointTint)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(item.name)
                                            .font(.subheadline.weight(.semibold))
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
                                .padding(.horizontal, 12)
                                .padding(.vertical, 10)
                            }
                            .buttonStyle(.plain)
                            if idx < min(searchResults.count, 5) - 1 {
                                Divider().padding(.leading, 38)
                            }
                        }
                    }
                    .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(Color.primary.opacity(0.08), lineWidth: 1))
                    .shadow(color: .black.opacity(0.16), radius: 10, y: 4)
                }

                Spacer()

                Text(editingEndpoint == .from ? "Tap anywhere on the map to set Start (A)" : "Tap anywhere on the map to set Destination (B)")
                    .font(.sanka(.caption, weight: .semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 6)
                    .background(activeEndpointTint.opacity(0.92), in: Capsule())
                    .shadow(color: .black.opacity(0.18), radius: 6, y: 2)
                    .padding(.bottom, 10)
            }
            .padding(.horizontal, 14)
            .padding(.top, 54)
        }
        .onAppear {
            pulse = true
            pickerCamera = CameraTarget(
                latitude: vm.fakeJourneyDraft.fromLatitude,
                longitude: vm.fakeJourneyDraft.fromLongitude,
                zoom: 14.0
            )
            if vm.fakeJourneyDraft.toPicked {
                schedulePreview(fitRoute: true)
            }
        }
        .onDisappear {
            searchTask?.cancel()
            previewTask?.cancel()
        }

        let quickPickBubbles = vm.bubbles.filter(\.isActive)
        let controlsBody = VStack(alignment: .leading, spacing: 11) {
            // A -> B endpoint selector + Swap
            HStack(spacing: 8) {
                VStack(spacing: 6) {
                    endpointRow(
                        badge: "A",
                        badgeColor: Color(hex: "#16A34A"),
                        caption: "Start",
                        title: fromTitle,
                        selected: editingEndpoint == .from
                    ) {
                        SankaHaptics.tick()
                        editingEndpoint = .from
                        searchQuery = ""
                        searchResults = []
                    }

                    endpointRow(
                        badge: "B",
                        badgeColor: Color(hex: "#DC2626"),
                        caption: "Destination",
                        title: toTitle,
                        selected: editingEndpoint == .to
                    ) {
                        SankaHaptics.tick()
                        editingEndpoint = .to
                        searchQuery = ""
                        searchResults = []
                    }
                }

                Button {
                    swapEndpoints()
                } label: {
                    Image(systemName: "arrow.up.arrow.down")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(SankaColors.brandPrimary)
                        .frame(width: 38, height: 68)
                        .background(SankaColors.brandPrimary.opacity(0.12), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Swap start and destination")
            }

            // Quick-pick chips for currently selected endpoint
            if vm.effectiveOwnLocation != nil || !quickPickBubbles.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        if let cur = vm.effectiveOwnLocation {
                            Button {
                                SankaHaptics.tap()
                                assignEndpoint(lat: cur.latitude, lng: cur.longitude, name: "Current spot", moveCamera: true)
                            } label: {
                                Label("Current Spot", systemImage: "location.fill")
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
                                assignEndpoint(lat: b.centerLat, lng: b.centerLng, name: b.name, moveCamera: true)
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

            // Route preview summary banner
            if loadingPreview {
                SankaStagedLoader(
                    label: "Calculating road route…",
                    stillTryingLabel: "Still finding roads…",
                    timeoutReason: "Couldn't load road route.",
                    style: .inline,
                    retryKey: "fj-prev-\(previewAttempt)",
                    onRetry: { schedulePreview(fitRoute: true) }
                )
            } else if let prev = preview {
                HStack(spacing: 8) {
                    Image(systemName: prev.routeSource == "osrm" ? "road.lanes" : "point.topleft.down.curvedto.point.bottomright.up")
                        .foregroundStyle(SankaColors.brandPrimary)
                    Text("\(prev.routeSource == "osrm" ? "Road route" : "Direct route") • \(Self.formatDistance(prev.distanceM)) • ~\(Self.formatDuration(prev.durationSec))")
                        .font(.sanka(.caption, weight: .semibold))
                        .foregroundStyle(SankaColors.ink)
                    Spacer(minLength: 4)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(SankaColors.brandPrimary.opacity(0.10), in: RoundedRectangle(cornerRadius: 11, style: .continuous))
            } else if let err = previewError {
                Text(err)
                    .font(.caption)
                    .foregroundStyle(.red)
            }

            // Activity selector
            VStack(alignment: .leading, spacing: 5) {
                Text("Activity").font(.sanka(.caption, weight: .semibold)).foregroundStyle(SankaColors.muted)
                HStack(spacing: 8) {
                    ForEach(activities, id: \.id) { item in
                        let sel = vm.fakeJourneyDraft.activityType == item.id
                        Button {
                            SankaHaptics.tick()
                            vm.fakeJourneyDraft.activityType = item.id
                            vm.fakeJourneyDraft.avgSpeedKMH = item.defaultKMH
                            schedulePreview(fitRoute: false)
                        } label: {
                            Label(item.label, systemImage: item.symbol)
                                .font(.sanka(.caption, weight: .semibold))
                                .frame(maxWidth: .infinity)
                                .frame(height: 32)
                                .foregroundStyle(sel ? .white : SankaColors.ink)
                                .background(sel ? SankaColors.brandPrimary : SankaColors.bgElevated, in: Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }
            }

            // Average speed slider + quick presets
            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    Text("Average Speed")
                        .font(.sanka(.caption, weight: .semibold))
                        .foregroundStyle(SankaColors.muted)
                    Spacer()
                    Text("\(Int(vm.fakeJourneyDraft.avgSpeedKMH.rounded())) km/h")
                        .font(.sanka(.subheadline, weight: .bold))
                        .foregroundStyle(SankaColors.brandPrimary)
                }
                Slider(
                    value: Binding(
                        get: { min(max(vm.fakeJourneyDraft.avgSpeedKMH, speedRange.lowerBound), speedRange.upperBound) },
                        set: { newVal in
                            vm.fakeJourneyDraft.avgSpeedKMH = newVal.rounded()
                            schedulePreview(fitRoute: false)
                        }
                    ),
                    in: speedRange,
                    step: 1
                )
                .tint(SankaColors.brandPrimary)

                HStack(spacing: 6) {
                    ForEach(speedPresets, id: \.self) { spd in
                        let sel = abs(vm.fakeJourneyDraft.avgSpeedKMH - spd) < 0.5
                        Button {
                            SankaHaptics.tick()
                            vm.fakeJourneyDraft.avgSpeedKMH = spd
                            schedulePreview(fitRoute: false)
                        } label: {
                            Text("\(Int(spd)) km/h")
                                .font(.sanka(.caption2, weight: .semibold))
                                .frame(maxWidth: .infinity)
                                .frame(height: 28)
                                .foregroundStyle(sel ? .white : SankaColors.ink)
                                .background(sel ? SankaColors.brandPrimary : SankaColors.bgElevated, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                        }
                        .buttonStyle(.plain)
                    }
                }
            }

            Toggle(isOn: $vm.fakeJourneyDraft.holdAtDestination) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Stay at destination on arrival")
                        .font(.sanka(.subheadline, weight: .semibold))
                    Text("Holds a stationary pin at B so real GPS won't jump back")
                        .font(.caption)
                        .foregroundStyle(SankaColors.muted)
                }
            }
            .tint(SankaColors.brandPrimary)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)

        let actionBar = HStack(spacing: 10) {
            Button("Cancel") {
                vm.fakeJourneyDraft.active = false
            }
            .buttonStyle(SankaSecondaryButtonStyle())
            .disabled(starting)

            Button {
                SankaHaptics.medium()
                starting = true
                Task {
                    await vm.startFakeJourney()
                    starting = false
                }
            } label: {
                Label("Start Journey", systemImage: "play.fill")
            }
            .buttonStyle(SankaPrimaryButtonStyle())
            .disabled(starting || !vm.fakeJourneyDraft.toPicked || previewError != nil)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .background(SankaColors.bgCanvas)
        .overlay(alignment: .top) { Divider() }

        return Group {
            if isTablet {
                HStack(spacing: 0) {
                    VStack(spacing: 0) {
                        ScrollView { controlsBody }
                        actionBar
                    }
                    .background(SankaColors.bgCanvas)
                    .frame(width: 400)
                    Divider()
                    mapPane.ignoresSafeArea()
                }
            } else {
                VStack(spacing: 0) {
                    mapPane
                        .frame(maxHeight: .infinity)
                        .ignoresSafeArea(edges: .top)
                    VStack(spacing: 0) {
                        ScrollView { controlsBody }
                            .frame(maxHeight: 340)
                        actionBar
                    }
                    .background(SankaColors.bgCanvas)
                }
            }
        }
    }

    @ViewBuilder
    private func endpointRow(
        badge: String,
        badgeColor: Color,
        caption: String,
        title: String,
        selected: Bool,
        onTap: @escaping () -> Void
    ) -> some View {
        Button(action: onTap) {
            HStack(spacing: 9) {
                Text(badge)
                    .font(.sanka(.caption2, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(width: 22, height: 22)
                    .background(badgeColor, in: Circle())
                VStack(alignment: .leading, spacing: 1) {
                    Text(caption)
                        .font(.caption2)
                        .foregroundStyle(SankaColors.muted)
                    Text(title)
                        .font(.sanka(.caption, weight: .semibold))
                        .foregroundStyle(SankaColors.ink)
                        .lineLimit(1)
                }
                Spacer(minLength: 4)
                if selected {
                    Text("Picking")
                        .font(.sanka(.caption2, weight: .bold))
                        .foregroundStyle(badgeColor)
                }
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 7)
            .background(selected ? badgeColor.opacity(0.10) : SankaColors.bgElevated, in: RoundedRectangle(cornerRadius: 11, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 11, style: .continuous)
                    .stroke(selected ? badgeColor : Color.clear, lineWidth: 1.5)
            )
        }
        .buttonStyle(.plain)
    }
}
