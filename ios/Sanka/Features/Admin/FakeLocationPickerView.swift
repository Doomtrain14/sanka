import SwiftUI

/// Interactive full-screen map picker for an admin's self-only server-side fake location.
/// Pan the map to place the crosshair anywhere, pin your current real GPS before leaving,
/// or jump directly to pasted "lat, lng" coordinates.
struct FakeLocationPickerView: View {
    @ObservedObject var vm: SankaViewModel
    let isTablet: Bool
    @Environment(\.colorScheme) private var colorScheme
    @ObservedObject private var placeCache = PlaceNameCache.shared

    @State private var pulse = false
    @State private var coordInput = ""
    @State private var coordError: String?
    @State private var pickerCamera: CameraTarget?
    @State private var saving = false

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
                    vm.fakeLocationDraft.latitude = lat
                    vm.fakeLocationDraft.longitude = lng
                }
            )
            Circle()
                .stroke(SankaColors.brandPrimary.opacity(pulse ? 0.0 : 0.6), lineWidth: 2.5)
                .frame(width: 58, height: 58)
                .scaleEffect(pulse ? 1.7 : 0.8)
                .animation(.easeOut(duration: 1.5).repeatForever(autoreverses: false), value: pulse)
            Image(systemName: "mappin.and.ellipse")
                .font(.body.weight(.bold))
                .foregroundStyle(.white)
                .frame(width: 38, height: 38)
                .background(SankaColors.brandPrimary, in: Circle())
                .overlay(Circle().stroke(.white, lineWidth: 2.5))
                .shadow(color: .black.opacity(0.24), radius: 5, y: 2)

            VStack {
                HStack {
                    if let place = placeCache.name(latitude: vm.fakeLocationDraft.latitude, longitude: vm.fakeLocationDraft.longitude) {
                        Label(place, systemImage: "mappin.circle.fill")
                            .font(.sanka(.caption, weight: .semibold))
                            .foregroundStyle(SankaColors.ink)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 7)
                            .background(.ultraThinMaterial, in: Capsule())
                            .shadow(color: .black.opacity(0.14), radius: 6, y: 2)
                    }
                    Spacer()
                    if let real = vm.ownLocation {
                        Button {
                            SankaHaptics.tap()
                            vm.fakeLocationDraft.latitude = real.latitude
                            vm.fakeLocationDraft.longitude = real.longitude
                            pickerCamera = CameraTarget(latitude: real.latitude, longitude: real.longitude, zoom: 16.0)
                        } label: {
                            Label("Pin Real GPS", systemImage: "location.fill")
                                .font(.sanka(.caption, weight: .semibold))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 7)
                                .background(SankaColors.brandPrimary, in: Capsule())
                                .shadow(color: .black.opacity(0.2), radius: 6, y: 2)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 14)
                .padding(.top, 54)
                Spacer()
            }
        }
        .onAppear {
            pulse = true
            pickerCamera = CameraTarget(
                latitude: vm.fakeLocationDraft.latitude,
                longitude: vm.fakeLocationDraft.longitude,
                zoom: 15.2
            )
        }

        let formPane = ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(vm.isFakeLocationActive ? "Update Fake Location" : "Set Fake Location")
                            .font(.sanka(.headline, weight: .bold))
                        Text(String(format: "%.5f, %.5f", vm.fakeLocationDraft.latitude, vm.fakeLocationDraft.longitude))
                            .font(.sanka(.caption, weight: .medium).monospacedDigit())
                            .foregroundStyle(SankaColors.muted)
                    }
                    Spacer()
                    Button { vm.fakeLocationDraft.active = false } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.title3)
                            .foregroundStyle(.secondary)
                    }
                    .accessibilityLabel("Close fake location picker")
                }

                // Optional direct coordinate jump
                VStack(alignment: .leading, spacing: 6) {
                    HStack(spacing: 8) {
                        TextField("Jump to lat, lng (e.g. 35.6812, 139.7671)", text: $coordInput)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .keyboardType(.numbersAndPunctuation)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 10)
                            .background(Color(.systemBackground), in: RoundedRectangle(cornerRadius: 11, style: .continuous))
                            .overlay(RoundedRectangle(cornerRadius: 11, style: .continuous).stroke(Color(.separator), lineWidth: 1))
                        Button("Jump") {
                            SankaHaptics.tap()
                            if let (lat, lng) = Self.parseCoordinates(coordInput) {
                                coordError = nil
                                vm.fakeLocationDraft.latitude = lat
                                vm.fakeLocationDraft.longitude = lng
                                pickerCamera = CameraTarget(latitude: lat, longitude: lng, zoom: 15.5)
                            } else {
                                coordError = "Enter valid coordinates as lat, lng"
                            }
                        }
                        .font(.sanka(.footnote, weight: .semibold))
                        .foregroundStyle(SankaColors.brandPrimary)
                        .padding(.horizontal, 12)
                        .frame(height: 40)
                        .background(SankaColors.brandPrimary.opacity(0.12), in: RoundedRectangle(cornerRadius: 11, style: .continuous))
                        .buttonStyle(.plain)
                    }
                    if let err = coordError {
                        Text(err)
                            .font(.caption)
                            .foregroundStyle(.red)
                    }
                }

                VStack(alignment: .leading, spacing: 6) {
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
                                        .padding(.horizontal, 12)
                                        .frame(height: 34)
                                        .foregroundStyle(sel ? .white : SankaColors.ink)
                                        .background(sel ? SankaColors.brandPrimary : SankaColors.bgElevated, in: Capsule())
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }

                VStack(alignment: .leading, spacing: 6) {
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
                                    .frame(height: 32)
                                    .foregroundStyle(sel ? .white : SankaColors.ink)
                                    .background(sel ? SankaColors.brandPrimary : SankaColors.bgElevated, in: RoundedRectangle(cornerRadius: 9, style: .continuous))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }

                TextField("Private note (optional, only visible to you)", text: $vm.fakeLocationDraft.label)
                    .padding(11)
                    .background(Color(.systemBackground), in: RoundedRectangle(cornerRadius: 11, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 11, style: .continuous).stroke(Color(.separator), lineWidth: 1))

                Text("Runs server-side so other members—including older app versions—see this spot naturally while your real GPS is ignored.")
                    .font(.caption)
                    .foregroundStyle(SankaColors.muted)
                    .fixedSize(horizontal: false, vertical: true)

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
            .padding(16)
        }
        .background(SankaColors.bgCanvas)

        return Group {
            if isTablet {
                HStack(spacing: 0) {
                    formPane.frame(width: 370)
                    Divider()
                    mapPane.ignoresSafeArea()
                }
            } else {
                VStack(spacing: 0) {
                    mapPane.frame(maxHeight: .infinity).ignoresSafeArea(edges: .top)
                    formPane.frame(height: 365)
                }
            }
        }
    }
}
