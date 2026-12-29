import Foundation
import Security

final class SessionStore: @unchecked Sendable {
    private let defaults = UserDefaults.standard
    private let keychainService: String
    private let lock = NSLock()
    private var cachedAccessToken: String?
    private var cachedRefreshToken: String?
    private var accessLoaded = false
    private var refreshLoaded = false
    private var lastKeychainLocked = false

    init(keychainService: String = "com.sanka.app.auth") {
        self.keychainService = keychainService
    }

    var serverURL: String {
        get { defaults.string(forKey: "sanka_server_url") ?? "" }
        set { defaults.set(newValue.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/")), forKey: "sanka_server_url") }
    }

    var trackingEnabled: Bool {
        get { defaults.bool(forKey: "sanka_tracking_enabled") }
        set { defaults.set(newValue, forKey: "sanka_tracking_enabled") }
    }

    var highPrecisionTracking: Bool {
        get { defaults.bool(forKey: "sanka_high_precision") }
        set { defaults.set(newValue, forKey: "sanka_high_precision") }
    }

    /// Opt-in: keep GPS and the realtime connection running while the app is in the background.
    /// Follow moves while Sanka is closed (on by default since 0.1.27, when it started resting
    /// while you stay put; the old opt-in setting is not carried over).
    var liveBackgroundUpdates: Bool {
        get { defaults.object(forKey: "sanka_follow_in_background") as? Bool ?? true }
        set { defaults.set(newValue, forKey: "sanka_follow_in_background") }
    }

    var pendingLocationOptOut: Bool {
        get { defaults.bool(forKey: "sanka_pending_location_opt_out") }
        set { defaults.set(newValue, forKey: "sanka_pending_location_opt_out") }
    }

    /// True only when the user explicitly turned "Allow one-time location requests" off in Settings.
    var locationRequestsOptedOut: Bool {
        get { defaults.bool(forKey: "sanka_location_requests_opted_out") }
        set { defaults.set(newValue, forKey: "sanka_location_requests_opted_out") }
    }

    /// Draw bubble circles on the map (default on); the bubble icons show either way.
    var showBubbleRadius: Bool {
        get { defaults.object(forKey: "sanka_show_bubble_radius") as? Bool ?? true }
        set { defaults.set(newValue, forKey: "sanka_show_bubble_radius") }
    }

    var themeMode: SankaThemeMode {
        get { SankaThemeMode(rawValue: defaults.string(forKey: "sanka_theme_mode") ?? "") ?? .light }
        set { defaults.set(newValue.rawValue, forKey: "sanka_theme_mode") }
    }

    var setupWizardCompleted: Bool {
        get { defaults.bool(forKey: "sanka_setup_wizard_completed") }
        set { defaults.set(newValue, forKey: "sanka_setup_wizard_completed") }
    }

    func hasCompletedSetupWizard(for userId: String) -> Bool {
        let ids = defaults.stringArray(forKey: "sanka_setup_wizard_users") ?? []
        if ids.contains(userId) { return true }
        return ids.isEmpty && setupWizardCompleted
    }

    func markSetupWizardCompleted(for userId: String?) {
        setupWizardCompleted = true
        guard let userId, !userId.isEmpty else { return }
        var ids = defaults.stringArray(forKey: "sanka_setup_wizard_users") ?? []
        if !ids.contains(userId) {
            ids.append(userId)
            defaults.set(ids, forKey: "sanka_setup_wizard_users")
        }
    }

    var askedMapWhenInUse: Bool {
        get { defaults.bool(forKey: "sanka_asked_map_when_in_use") }
        set { defaults.set(newValue, forKey: "sanka_asked_map_when_in_use") }
    }

    var askedPlaceAlertNotifications: Bool {
        get { defaults.bool(forKey: "sanka_asked_place_alert_notifications") }
        set { defaults.set(newValue, forKey: "sanka_asked_place_alert_notifications") }
    }

    var accentColorHex: String {
        get { defaults.string(forKey: "sanka_accent_hex") ?? "#448AFF" }
        set { defaults.set(newValue, forKey: "sanka_accent_hex") }
    }

    var appIconPreset: SankaAppIconPreset {
        get { SankaAppIconPreset(rawValue: defaults.string(forKey: "sanka_app_icon_preset") ?? "") ?? .coral }
        set { defaults.set(newValue.rawValue, forKey: "sanka_app_icon_preset") }
    }

    var appIconAppearance: SankaAppIconAppearance {
        get { SankaAppIconAppearance(rawValue: defaults.string(forKey: "sanka_app_icon_appearance") ?? "") ?? .auto }
        set { defaults.set(newValue.rawValue, forKey: "sanka_app_icon_appearance") }
    }

    /// Legacy boolean flag kept in sync with `textSizePreference`.
    var dynamicTypeEnabled: Bool {
        get { textSizePreference == .system }
        set { textSizePreference = newValue ? .system : .compact }
    }

    /// Preferred text sizing mode (`System` follows iOS Dynamic Type; `Default`/`Large`/`XL` preview or lock size).
    var textSizePreference: SankaTextSizePreference {
        get {
            if let raw = defaults.string(forKey: "sanka_text_size_preference"),
               let parsed = SankaTextSizePreference(rawValue: raw) {
                return parsed
            }
            if let legacy = defaults.object(forKey: "sanka_dynamic_type_enabled") as? Bool {
                return legacy ? .system : .compact
            }
            return .system
        }
        set {
            defaults.set(newValue.rawValue, forKey: "sanka_text_size_preference")
            defaults.set(newValue == .system, forKey: "sanka_dynamic_type_enabled")
        }
    }

    var deviceID: String {
        if let existing = defaults.string(forKey: "sanka_device_id"), !existing.isEmpty {
            return existing
        }
        let created = "ios-\(UUID().uuidString)"
        defaults.set(created, forKey: "sanka_device_id")
        return created
    }

    /// True when the last Keychain read failed because iOS protected data is still locked (e.g. headless launch before first unlock).
    var isKeychainTemporarilyUnavailable: Bool {
        lock.lock()
        defer { lock.unlock() }
        return lastKeychainLocked
    }

    var accessToken: String? {
        get {
            lock.lock()
            defer { lock.unlock() }
            if accessLoaded { return cachedAccessToken }
            let outcome = readKeychainLocked(account: "access_token")
            if !outcome.locked {
                cachedAccessToken = outcome.value
                accessLoaded = true
            }
            return outcome.value
        }
        set {
            lock.lock()
            defer { lock.unlock() }
            if writeKeychainLocked(account: "access_token", value: newValue) {
                cachedAccessToken = newValue
                accessLoaded = true
            }
        }
    }

    var refreshToken: String? {
        get {
            lock.lock()
            defer { lock.unlock() }
            if refreshLoaded { return cachedRefreshToken }
            let outcome = readKeychainLocked(account: "refresh_token")
            if !outcome.locked {
                cachedRefreshToken = outcome.value
                refreshLoaded = true
            }
            return outcome.value
        }
        set {
            lock.lock()
            defer { lock.unlock() }
            if writeKeychainLocked(account: "refresh_token", value: newValue) {
                cachedRefreshToken = newValue
                refreshLoaded = true
            }
        }
    }

    /// Atomically updates both access and refresh tokens together so readers never see a half-rotated pair.
    func saveTokens(access: String, refresh: String) {
        lock.lock()
        defer { lock.unlock() }
        if writeKeychainLocked(account: "access_token", value: access) {
            cachedAccessToken = access
            accessLoaded = true
        }
        if writeKeychainLocked(account: "refresh_token", value: refresh) {
            cachedRefreshToken = refresh
            refreshLoaded = true
        }
    }

    func saveUser(_ user: UserDto) {
        if let data = try? JSONEncoder().encode(user) {
            defaults.set(data, forKey: "sanka_user_dto")
        }
    }

    func loadUser() -> UserDto? {
        guard let data = defaults.data(forKey: "sanka_user_dto") else { return nil }
        return try? JSONDecoder().decode(UserDto.self, from: data)
    }

    func clearSession() {
        lock.lock()
        _ = writeKeychainLocked(account: "access_token", value: nil)
        _ = writeKeychainLocked(account: "refresh_token", value: nil)
        cachedAccessToken = nil
        cachedRefreshToken = nil
        accessLoaded = true
        refreshLoaded = true
        lock.unlock()
        defaults.removeObject(forKey: "sanka_user_dto")
        trackingEnabled = false
        pendingLocationOptOut = false
        locationRequestsOptedOut = false
    }

    @discardableResult
    private func writeKeychainLocked(account: String, value: String?) -> Bool {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keychainService,
            kSecAttrAccount as String: account
        ]
        guard let value, !value.isEmpty, let data = value.data(using: .utf8) else {
            let status = SecItemDelete(query as CFDictionary)
            return status == errSecSuccess || status == errSecItemNotFound
        }
        let updateAttrs: [String: Any] = [
            kSecValueData as String: data
        ]
        let updateStatus = SecItemUpdate(query as CFDictionary, updateAttrs as CFDictionary)
        if updateStatus == errSecSuccess {
            lastKeychainLocked = false
            return true
        }
        if updateStatus == errSecInteractionNotAllowed {
            lastKeychainLocked = true
            return false
        }
        var insert = query
        insert[kSecValueData as String] = data
        insert[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlock
        let addStatus = SecItemAdd(insert as CFDictionary, nil)
        if addStatus == errSecDuplicateItem {
            _ = SecItemDelete(query as CFDictionary)
            let retryStatus = SecItemAdd(insert as CFDictionary, nil)
            lastKeychainLocked = (retryStatus == errSecInteractionNotAllowed)
            return retryStatus == errSecSuccess
        }
        lastKeychainLocked = (addStatus == errSecInteractionNotAllowed)
        return addStatus == errSecSuccess
    }

    private func readKeychainLocked(account: String) -> (value: String?, locked: Bool) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keychainService,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]
        var result: AnyObject?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        if status == errSecInteractionNotAllowed {
            lastKeychainLocked = true
            return (nil, true)
        }
        lastKeychainLocked = false
        guard status == errSecSuccess, let data = result as? Data else {
            return (nil, false)
        }
        return (String(data: data, encoding: .utf8), false)
    }
}
