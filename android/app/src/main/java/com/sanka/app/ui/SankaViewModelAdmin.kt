package com.sanka.app.ui

import androidx.lifecycle.viewModelScope
import com.sanka.app.data.model.*
import com.sanka.app.data.repo.apiMessage
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// ---- Admin Console (Account & Invite Management Only) ----

internal fun SankaViewModel.loadAdminDataImpl() {
    if (_state.value.currentUser?.role != "admin") return
    viewModelScope.launch {
        launch { runCatching { repo.apiFor().adminOverview() }.onSuccess { ov -> _state.update { it.copy(adminOverview = ov) } } }
        launch { runCatching { repo.apiFor().adminListInvites().invites }.onSuccess { list -> _state.update { it.copy(adminInvites = list) } } }
        launch { runCatching { repo.apiFor().adminListUsers().users }.onSuccess { list -> _state.update { it.copy(adminUsers = list) } } }
        launch { runCatching { repo.apiFor().adminListLogs(60).logs }.onSuccess { list -> _state.update { it.copy(adminLogs = list) } } }
        launch { runCatching { repo.apiFor().adminGetMyLocation() }.onSuccess { fl -> _state.update { it.copy(adminFakeLocation = fl) } } }
    }
}

internal fun SankaViewModel.startFakeLocationPickerImpl(lat: Double?, lng: Double?) {
    val cur = _state.value
    if (cur.currentUser?.role != "admin") return
    val saved = cur.adminFakeLocation
    val fallback = cur.effectiveOwnLocation ?: cur.liveMembers.firstOrNull { it.location != null }?.location
    val cLat = lat ?: saved?.takeIf { it.hasSavedCoordinates }?.latitude ?: fallback?.latitude ?: 14.5995
    val cLng = lng ?: saved?.takeIf { it.hasSavedCoordinates }?.longitude ?: fallback?.longitude ?: 120.9842
    _state.update {
        it.copy(
            showAdminConsole = false,
            fakeLocationDraft = FakeLocationDraft(
                active = true,
                latitude = cLat,
                longitude = cLng,
                activityType = saved?.activityType?.takeIf { a -> a.isNotBlank() } ?: "stationary",
                label = saved?.label ?: "",
                durationMinutes = 0
            ),
            cameraTarget = CameraTarget(cLat, cLng, 15.2)
        )
    }
}

internal fun SankaViewModel.updateFakeLocationDraftImpl(transform: (FakeLocationDraft) -> FakeLocationDraft) {
    _state.update { it.copy(fakeLocationDraft = transform(it.fakeLocationDraft)) }
}

internal fun SankaViewModel.saveFakeLocationImpl() {
    val cur = _state.value
    if (cur.currentUser?.role != "admin") return
    val d = cur.fakeLocationDraft
    viewModelScope.launch {
        runCatching {
            repo.apiFor().adminSetMyLocation(
                SetAdminFakeLocationRequest(
                    enabled = true,
                    latitude = d.latitude,
                    longitude = d.longitude,
                    activityType = d.activityType,
                    label = d.label.trim(),
                    durationMinutes = d.durationMinutes.takeIf { it > 0 }
                )
            )
        }.onSuccess { saved ->
            _state.update {
                it.copy(
                    adminFakeLocation = saved,
                    fakeLocationDraft = it.fakeLocationDraft.copy(active = false),
                    cameraTarget = CameraTarget(saved.latitude, saved.longitude, 15.4),
                    bannerMessage = "Fake location active"
                )
            }
            refreshLiveNow()
        }.onFailure { err ->
            _state.update { it.copy(errorMessage = err.apiMessage()) }
        }
    }
}

internal fun SankaViewModel.reEnableLastFakeLocationImpl() {
    val saved = _state.value.adminFakeLocation
    if (saved == null || !saved.hasSavedCoordinates) {
        startFakeLocationPicker()
        return
    }
    _state.update {
        it.copy(
            fakeLocationDraft = FakeLocationDraft(
                active = false,
                latitude = saved.latitude,
                longitude = saved.longitude,
                activityType = saved.activityType.ifBlank { "stationary" },
                label = saved.label,
                durationMinutes = 0
            )
        )
    }
    saveFakeLocation()
}

internal fun SankaViewModel.disableFakeLocationImpl() {
    if (_state.value.currentUser?.role != "admin") return
    viewModelScope.launch {
        runCatching { repo.apiFor().adminDeleteMyLocation() }
            .onSuccess { res ->
                _state.update {
                    it.copy(
                        adminFakeLocation = res,
                        fakeLocationDraft = it.fakeLocationDraft.copy(active = false),
                        bannerMessage = "Fake location turned off"
                    )
                }
                fetchOwnLocationOnce(centerCamera = false, uploadToServer = true)
                refreshLiveNow()
            }
            .onFailure { err ->
                _state.update { it.copy(errorMessage = err.apiMessage()) }
            }
    }
}

internal suspend fun SankaViewModel.searchPlacesImpl(query: String, biasLat: Double?, biasLng: Double?): List<PlaceSearchResultDto> {
    val trimmed = query.trim()
    if (trimmed.length < 2) return emptyList()
    return runCatching {
        repo.apiFor().searchPlaces(query = trimmed, lat = biasLat, lng = biasLng, limit = 6).results
    }.getOrDefault(emptyList())
}

internal fun SankaViewModel.adminSetDisplayNameImpl(userId: String, displayName: String) {
    viewModelScope.launch {
        runCatching { repo.apiFor().adminSetUserActive(userId, SetUserActiveRequest(displayName = displayName.trim())) }
            .onSuccess {
                _state.update { it.copy(bannerMessage = "Display name updated") }
                loadAdminData()
            }
            .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
    }
}

internal fun SankaViewModel.adminCreateUserImpl(username: String, displayName: String, password: String, role: String) {
    viewModelScope.launch {
        runCatching {
            repo.apiFor().adminCreateUser(AdminCreateUserRequest(username.trim(), displayName.trim(), password, role))
        }.onSuccess { u ->
            _state.update { it.copy(bannerMessage = "User @${u.username} created") }
            loadAdminData()
        }.onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
    }
}

internal fun SankaViewModel.adminSetUserRoleImpl(userId: String, role: String) {
    viewModelScope.launch {
        runCatching { repo.apiFor().adminSetUserActive(userId, SetUserActiveRequest(role = role)) }
            .onSuccess {
                _state.update { it.copy(bannerMessage = if (role == "admin") "Promoted to Admin" else "Changed to Member") }
                loadAdminData()
            }
            .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
    }
}

internal fun SankaViewModel.adminResetPasswordImpl(userId: String, newPassword: String) {
    viewModelScope.launch {
        runCatching { repo.apiFor().adminResetUserPassword(userId, AdminResetPasswordRequest(newPassword)) }
            .onSuccess {
                _state.update { it.copy(bannerMessage = "Password reset; active sessions signed out") }
                loadAdminData()
            }
            .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
    }
}

internal fun SankaViewModel.adminSetSubscriptionImpl(userId: String, tier: String, durationDays: Int) {
    viewModelScope.launch {
        runCatching { repo.apiFor().adminSetUserSubscription(userId, AdminSetSubscriptionRequest(tier, durationDays)) }
            .onSuccess {
                _state.update { it.copy(bannerMessage = if (tier == "free") "Manual plan revoked" else "Plan updated") }
                loadAdminData()
            }
            .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
    }
}

internal fun SankaViewModel.adminDeleteUserImpl(userId: String) {
    viewModelScope.launch {
        runCatching { repo.apiFor().adminDeleteUser(userId) }
            .onSuccess {
                _state.update { it.copy(bannerMessage = "User deleted and signed out") }
                loadAdminData()
            }
            .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
    }
}

internal fun SankaViewModel.adminUpdateSettingsImpl(
    allowPasswordSignup: Boolean?,
    allowUsernameChange: Boolean?,
    auditLogRetentionDays: Int?
) {
    viewModelScope.launch {
        runCatching {
            repo.apiFor().adminUpdateSettings(
                AdminUpdateSettingsRequest(allowPasswordSignup, allowUsernameChange, auditLogRetentionDays)
            )
        }.onSuccess {
            _state.update { it.copy(bannerMessage = "Server setting updated") }
            loadAdminData()
        }.onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
    }
}

internal fun SankaViewModel.adminClearLogsImpl() {
    viewModelScope.launch {
        runCatching { repo.apiFor().adminClearLogs() }
            .onSuccess {
                _state.update { it.copy(bannerMessage = "Activity logs cleared") }
                loadAdminData()
            }
            .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
    }
}

internal fun SankaViewModel.createAdminInviteImpl(label: String, ttlHours: Int, maxUses: Int) {
    viewModelScope.launch {
        runCatching { repo.apiFor().adminCreateInvite(CreateAdminInviteRequest(label.trim(), ttlHours, maxUses)) }
            .onSuccess { inv ->
                _state.update { it.copy(latestCreatedInvite = inv, bannerMessage = "User creation link generated") }
                loadAdminData()
            }
            .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
    }
}

internal fun SankaViewModel.revokeAdminInviteImpl(inviteId: String) {
    viewModelScope.launch {
        runCatching { repo.apiFor().adminRevokeInvite(inviteId) }
            .onSuccess {
                loadAdminData()
                _state.update { it.copy(bannerMessage = "Invite link revoked") }
            }
            .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
    }
}

internal fun SankaViewModel.deleteAdminInviteImpl(inviteId: String) {
    val before = _state.value.adminInvites
    _state.update { s -> s.copy(adminInvites = s.adminInvites.filterNot { it.id == inviteId }) }
    viewModelScope.launch {
        runCatching { repo.apiFor().adminDeleteInvite(inviteId) }
            .onSuccess {
                _state.update { s ->
                    s.copy(
                        bannerMessage = "Invite deleted",
                        latestCreatedInvite = s.latestCreatedInvite?.takeIf { it.id != inviteId }
                    )
                }
            }
            .onFailure { err -> _state.update { it.copy(adminInvites = before, errorMessage = err.apiMessage("Couldn't delete invite")) } }
    }
}

/** onlyInactive=true removes used, expired and revoked links; false removes every link. */
internal fun SankaViewModel.clearAdminInvitesImpl(onlyInactive: Boolean) {
    viewModelScope.launch {
        runCatching { repo.apiFor().adminClearInvites(if (onlyInactive) "inactive" else "all") }
            .onSuccess { res ->
                val noun = if (res.deleted == 1) "invite" else "invites"
                _state.update { s ->
                    s.copy(
                        bannerMessage = if (res.deleted == 0) "Nothing to clear" else "Cleared ${res.deleted} $noun",
                        latestCreatedInvite = if (onlyInactive) s.latestCreatedInvite else null
                    )
                }
                loadAdminData()
            }
            .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage("Couldn't clear invites")) } }
    }
}

internal fun SankaViewModel.setUserActiveImpl(userId: String, isActive: Boolean) {
    viewModelScope.launch {
        runCatching { repo.apiFor().adminSetUserActive(userId, SetUserActiveRequest(isActive)) }
            .onSuccess { loadAdminData() }
            .onFailure { err -> _state.update { it.copy(errorMessage = err.apiMessage()) } }
    }
}
