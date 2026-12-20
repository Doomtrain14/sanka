import Foundation
import Security

final class SessionStore {
    private let defaults = UserDefaults.standard
    private let keychainService = "com.sanka.app.auth"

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

    var accentColorHex: String {
        get { defaults.string(forKey: "sanka_accent_hex") ?? "#448AFF" }
        set { defaults.set(newValue, forKey: "sanka_accent_hex") }
    }

    var deviceID: String {
        if let existing = defaults.string(forKey: "sanka_device_id"), !existing.isEmpty {
            return existing
        }
        let created = "ios-\(UUID().uuidString)"
        defaults.set(created, forKey: "sanka_device_id")
        return created
    }

    var accessToken: String? {
        get { readKeychain(account: "access_token") }
        set { writeKeychain(account: "access_token", value: newValue) }
    }

    var refreshToken: String? {
        get { readKeychain(account: "refresh_token") }
        set { writeKeychain(account: "refresh_token", value: newValue) }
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
        accessToken = nil
        refreshToken = nil
        defaults.removeObject(forKey: "sanka_user_dto")
        trackingEnabled = false
        pendingLocationOptOut = false
    }

    private func writeKeychain(account: String, value: String?) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keychainService,
            kSecAttrAccount as String: account
        ]
        SecItemDelete(query as CFDictionary)
        guard let value, let data = value.data(using: .utf8) else { return }
        var insert = query
        insert[kSecValueData as String] = data
        insert[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlock
        SecItemAdd(insert as CFDictionary, nil)
    }

    private func readKeychain(account: String) -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keychainService,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]
        var result: AnyObject?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess,
              let data = result as? Data else {
            return nil
        }
        return String(data: data, encoding: .utf8)
    }
}
