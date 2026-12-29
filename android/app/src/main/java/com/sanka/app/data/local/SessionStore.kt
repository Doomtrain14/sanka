package com.sanka.app.data.local

import android.content.Context
import android.content.SharedPreferences
import com.sanka.app.data.model.UserDto
import com.sanka.app.ui.theme.SankaAppIconPreset
import com.sanka.app.ui.theme.TextSizePreference
import com.sanka.app.ui.theme.ThemeMode
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

class SessionStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("sanka_session_prefs", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    var serverUrl: String
        get() = prefs.getString("server_url", "") ?: ""
        set(value) = prefs.edit().putString("server_url", value.trim().trimEnd('/')).apply()

    var accessToken: String?
        get() = prefs.getString("access_token", null)
        set(value) = prefs.edit().putString("access_token", value).apply()

    var refreshToken: String?
        get() = prefs.getString("refresh_token", null)
        set(value) = prefs.edit().putString("refresh_token", value).apply()

    var trackingEnabled: Boolean
        get() = prefs.getBoolean("tracking_enabled", false)
        set(value) = prefs.edit().putBoolean("tracking_enabled", value).apply()

    /** Map preference: draw bubble radius circles (icons always show). */
    var showBubbleRadius: Boolean
        get() = prefs.getBoolean("show_bubble_radius", true)
        set(value) = prefs.edit().putBoolean("show_bubble_radius", value).apply()

    var highPrecisionTracking: Boolean
        get() = prefs.getBoolean("high_precision_tracking", false)
        set(value) = prefs.edit().putBoolean("high_precision_tracking", value).apply()

    var allowLocationRequests: Boolean
        get() = prefs.getBoolean("allow_location_requests", false)
        set(value) = prefs.edit().putBoolean("allow_location_requests", value).apply()

    var locationRequestsOptedOut: Boolean
        get() = prefs.getBoolean("location_requests_opted_out", false)
        set(value) = prefs.edit().putBoolean("location_requests_opted_out", value).apply()

    var locationRefreshCredential: String?
        get() = prefs.getString("location_refresh_credential", null)
        set(value) = prefs.edit().putString("location_refresh_credential", value).apply()

    var themeMode: ThemeMode
        get() = runCatching { ThemeMode.valueOf(prefs.getString("theme_mode", "LIGHT") ?: "LIGHT") }
            .getOrDefault(ThemeMode.LIGHT)
        set(value) = prefs.edit().putString("theme_mode", value.name).apply()

    var setupWizardCompleted: Boolean
        get() = prefs.getBoolean("setup_wizard_completed", false)
        set(value) = prefs.edit().putBoolean("setup_wizard_completed", value).apply()

    fun hasCompletedSetupWizard(userId: String): Boolean {
        val ids = prefs.getStringSet("setup_wizard_users", emptySet()).orEmpty()
        if (userId in ids) return true
        return ids.isEmpty() && setupWizardCompleted
    }

    fun markSetupWizardCompleted(userId: String?) {
        val editor = prefs.edit().putBoolean("setup_wizard_completed", true)
        if (!userId.isNullOrBlank()) {
            val next = prefs.getStringSet("setup_wizard_users", emptySet()).orEmpty().toMutableSet()
            next.add(userId)
            editor.putStringSet("setup_wizard_users", next)
        }
        editor.apply()
    }

    var askedMapForegroundLocation: Boolean
        get() = prefs.getBoolean("asked_map_foreground_location", false)
        set(value) = prefs.edit().putBoolean("asked_map_foreground_location", value).apply()

    var askedPlaceAlertNotifications: Boolean
        get() = prefs.getBoolean("asked_place_alert_notifications", false)
        set(value) = prefs.edit().putBoolean("asked_place_alert_notifications", value).apply()

    var accentColorHex: String
        get() = prefs.getString("accent_color_hex", "#448AFF") ?: "#448AFF"
        set(value) = prefs.edit().putString("accent_color_hex", value).apply()

    var appIconPreset: SankaAppIconPreset
        get() = SankaAppIconPreset.fromId(prefs.getString("app_icon_preset", null))
        set(value) = prefs.edit().putString("app_icon_preset", value.id).apply()

    var appIconAppearance: com.sanka.app.ui.theme.SankaAppIconAppearance
        get() = com.sanka.app.ui.theme.SankaAppIconAppearance.fromId(prefs.getString("app_icon_appearance", null))
        set(value) = prefs.edit().putString("app_icon_appearance", value.id).apply()

    /** When true, uses frosted iOS-style Liquid Glass floating bar & controls; when false, pure Android Material 3. */
    var liquidGlassEnabled: Boolean
        get() = prefs.getBoolean("liquid_glass_enabled", true)
        set(value) = prefs.edit().putBoolean("liquid_glass_enabled", value).apply()

    /** Preferred text sizing mode (`SYSTEM` follows Android Font Size; `DEFAULT`/`LARGE`/`EXTRA_LARGE` lock or preview size). */
    var textSizePreference: TextSizePreference
        get() {
            val saved = prefs.getString("text_size_preference", null)
            if (saved != null) {
                return runCatching { TextSizePreference.valueOf(saved) }.getOrDefault(TextSizePreference.SYSTEM)
            }
            return if (prefs.getBoolean("dynamic_type_enabled", true)) TextSizePreference.SYSTEM else TextSizePreference.DEFAULT
        }
        set(value) {
            prefs.edit()
                .putString("text_size_preference", value.name)
                .putBoolean("dynamic_type_enabled", value == TextSizePreference.SYSTEM)
                .apply()
        }

    val deviceId: String
        get() {
            val existing = prefs.getString("device_id", null)
            if (!existing.isNullOrBlank()) return existing
            val created = "android-" + UUID.randomUUID().toString()
            prefs.edit().putString("device_id", created).apply()
            return created
        }

    fun saveUser(user: UserDto) {
        prefs.edit().putString("user_json", json.encodeToString(user)).apply()
    }

    fun loadUser(): UserDto? {
        val raw = prefs.getString("user_json", null) ?: return null
        return runCatching { json.decodeFromString<UserDto>(raw) }.getOrNull()
    }

    fun clearSession() {
        prefs.edit()
            .remove("access_token")
            .remove("refresh_token")
            .remove("user_json")
            .remove("location_refresh_credential")
            .putBoolean("tracking_enabled", false)
            .putBoolean("allow_location_requests", false)
            .putBoolean("location_requests_opted_out", false)
            .apply()
    }
}
