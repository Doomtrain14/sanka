package api

import (
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"strings"
	"time"

	"github.com/Doomtrain14/sanka/backend/internal/auth"
	"github.com/Doomtrain14/sanka/backend/internal/billing"
	"github.com/Doomtrain14/sanka/backend/internal/devices"
	"github.com/go-chi/chi/v5"
	"github.com/google/uuid"
)

func (s *Server) handleOAuthSignIn(w http.ResponseWriter, r *http.Request) {
	if s.oauth == nil {
		writeErr(w, http.StatusNotImplemented, auth.ErrOAuthDisabled.Error())
		return
	}
	var body struct {
		Provider    string `json:"provider"`
		IDToken     string `json:"id_token"`
		Nonce       string `json:"nonce"`
		DisplayName string `json:"display_name"`
		InviteToken string `json:"invite_token"`
		DeviceID    string `json:"device_id"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	rcfg := s.loadRuntimeConfig(r)
	pair, created, err := s.auth.LoginOrRegisterOAuth(
		r.Context(),
		s.oauth,
		body.Provider,
		body.IDToken,
		body.Nonce,
		body.DisplayName,
		body.InviteToken,
		body.DeviceID,
		rcfg.RegistrationMode == "open",
	)
	if err != nil {
		switch {
		case errors.Is(err, auth.ErrOAuthDisabled):
			writeErr(w, http.StatusNotImplemented, err.Error())
		case errors.Is(err, auth.ErrInvalidOAuthToken):
			writeErr(w, http.StatusUnauthorized, err.Error())
		case errors.Is(err, auth.ErrAccountDisabled):
			writeErr(w, http.StatusForbidden, err.Error())
		case errors.Is(err, auth.ErrRegistrationClosed):
			writeErr(w, http.StatusForbidden, err.Error())
		case errors.Is(err, auth.ErrInvalidInvite):
			writeErr(w, http.StatusBadRequest, err.Error())
		case errors.Is(err, auth.ErrInvalidInput):
			writeErr(w, http.StatusBadRequest, err.Error())
		default:
			writeErr(w, http.StatusInternalServerError, "oauth sign-in failed")
		}
		return
	}
	status := http.StatusOK
	if created {
		status = http.StatusCreated
		uid := pair.User.ID
		s.auth.RecordAuditLog(r.Context(), &uid, pair.User.Username, "user.oauth_registered", "@"+pair.User.Username, fmt.Sprintf("Signed up via %s", strings.ToLower(strings.TrimSpace(body.Provider))))
	}
	writeJSON(w, status, pair)
}

func (s *Server) handleRegisterOpen(w http.ResponseWriter, r *http.Request) {
	rcfg := s.loadRuntimeConfig(r)
	if rcfg.RegistrationMode != "open" {
		writeErr(w, http.StatusForbidden, auth.ErrRegistrationClosed.Error())
		return
	}
	if !rcfg.AllowPasswordSignup {
		writeErr(w, http.StatusForbidden, "username registration is disabled on Sanka Cloud; please continue with Apple or Google")
		return
	}
	var body struct {
		Username    string `json:"username"`
		DisplayName string `json:"display_name"`
		Password    string `json:"password"`
		DeviceID    string `json:"device_id"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	pair, err := s.auth.RegisterOpen(r.Context(), body.Username, body.DisplayName, body.Password, body.DeviceID)
	if err != nil {
		switch {
		case errors.Is(err, auth.ErrUsernameTaken):
			writeErr(w, http.StatusConflict, err.Error())
		case errors.Is(err, auth.ErrInvalidInput):
			writeErr(w, http.StatusBadRequest, err.Error())
		default:
			writeErr(w, http.StatusInternalServerError, "registration failed")
		}
		return
	}
	uid := pair.User.ID
	s.auth.RecordAuditLog(r.Context(), &uid, pair.User.Username, "user.registered", "@"+pair.User.Username, "Open cloud signup")
	writeJSON(w, http.StatusCreated, pair)
}

func (s *Server) handleChangeUsernameOnce(w http.ResponseWriter, r *http.Request) {
	if !s.loadRuntimeConfig(r).AllowUsernameChange {
		writeErr(w, http.StatusForbidden, "username changes are disabled by the server administrator")
		return
	}
	claims, _ := auth.ClaimsFromContext(r.Context())
	var body struct {
		Username string `json:"username"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	user, oldUsername, err := s.auth.ChangeUsernameOnce(r.Context(), claims.UserID, body.Username)
	if err != nil {
		switch {
		case errors.Is(err, auth.ErrUsernameAlreadyChanged):
			writeErr(w, http.StatusForbidden, err.Error())
		case errors.Is(err, auth.ErrUsernameTaken):
			writeErr(w, http.StatusConflict, err.Error())
		case errors.Is(err, auth.ErrInvalidInput):
			writeErr(w, http.StatusBadRequest, err.Error())
		case errors.Is(err, auth.ErrNotFound):
			writeErr(w, http.StatusNotFound, "account not found")
		default:
			writeErr(w, http.StatusInternalServerError, "failed to change username")
		}
		return
	}
	uid := user.ID
	s.auth.RecordAuditLog(r.Context(), &uid, user.Username, "user.username_changed", "@"+user.Username, fmt.Sprintf("Changed from @%s to @%s", oldUsername, user.Username))
	writeJSON(w, http.StatusOK, user)
}

func (s *Server) handleDeleteMe(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	var body struct {
		Password string `json:"password"`
		Confirm  string `json:"confirm"`
	}
	if err := decodeJSON(r, &body); err != nil || (strings.TrimSpace(body.Password) == "" && strings.TrimSpace(body.Confirm) == "") {
		writeErr(w, http.StatusBadRequest, "password or confirmation is required")
		return
	}
	if err := s.auth.DeleteAccount(r.Context(), claims.UserID, body.Password, body.Confirm); err != nil {
		switch {
		case errors.Is(err, auth.ErrInvalidCredentials):
			writeErr(w, http.StatusUnauthorized, "incorrect password")
		case errors.Is(err, auth.ErrInvalidInput):
			writeErr(w, http.StatusBadRequest, err.Error())
		case errors.Is(err, auth.ErrNotFound):
			writeErr(w, http.StatusNotFound, "account not found")
		default:
			writeErr(w, http.StatusInternalServerError, "failed to delete account")
		}
		return
	}
	if s.hub != nil {
		s.hub.RevokeUser(r.Context(), claims.UserID, "account_deleted")
	}
	writeJSON(w, http.StatusOK, map[string]string{"status": "deleted"})
}

func (s *Server) handleGetEntitlements(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	if s.billing == nil {
		writeJSON(w, http.StatusOK, billing.Entitlements{
			BillingEnabled:    false,
			Tier:              billing.TierUnlimited,
			TierDisplayName:   "Unlimited",
			IsPro:             true,
			IsPlus:            true,
			IsFamilyPro:       true,
			HistoryDays:       90,
			FriendHistoryDays: 90,
			MaxGroups:         0,
			MaxBubbles:        0,
			CircleMaxMembers:  10,
			CanReplayOwn:      true,
			CanReplayFriends:  true,
			ReplayDays:        30,
			CanBatteryAlerts:  true,
			CanDrivingReports: true,
			CanPrioritySOS:    true,
			CanCustomIcons:    true,
		})
		return
	}
	ent, err := s.billing.GetEntitlements(r.Context(), claims.UserID)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to load entitlements")
		return
	}
	writeJSON(w, http.StatusOK, ent)
}

func (s *Server) handleVerifyGooglePurchase(w http.ResponseWriter, r *http.Request) {
	if s.billing == nil || !s.billing.Enabled() {
		writeErr(w, http.StatusNotImplemented, billing.ErrBillingDisabled.Error())
		return
	}
	claims, _ := auth.ClaimsFromContext(r.Context())
	var body struct {
		ProductID     string `json:"product_id"`
		PurchaseToken string `json:"purchase_token"`
	}
	if err := decodeJSON(r, &body); err != nil || strings.TrimSpace(body.PurchaseToken) == "" {
		writeErr(w, http.StatusBadRequest, "purchase_token is required")
		return
	}
	ent, err := s.billing.VerifyAndRecordGooglePurchase(r.Context(), claims.UserID, body.ProductID, body.PurchaseToken)
	if err != nil {
		if errors.Is(err, billing.ErrInvalidReceipt) {
			writeErr(w, http.StatusBadRequest, err.Error())
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to verify Google Play purchase")
		return
	}
	writeJSON(w, http.StatusOK, ent)
}

func (s *Server) handleGoogleWebhook(w http.ResponseWriter, r *http.Request) {
	if s.billing == nil || !s.billing.Enabled() {
		writeJSON(w, http.StatusOK, map[string]string{"status": "ignored"})
		return
	}
	if !s.billing.GoogleRTDNTokenValid(r.URL.Query().Get("token")) {
		writeErr(w, http.StatusUnauthorized, "invalid webhook token")
		return
	}
	var env billing.GooglePubSubEnvelope
	if err := decodeJSON(r, &env); err != nil || strings.TrimSpace(env.Message.Data) == "" {
		writeErr(w, http.StatusBadRequest, "invalid pubsub envelope")
		return
	}
	if err := s.billing.HandleGoogleWebhook(r.Context(), env); err != nil {
		if errors.Is(err, billing.ErrInvalidReceipt) {
			writeErr(w, http.StatusBadRequest, err.Error())
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to process Google Play notification")
		return
	}
	writeJSON(w, http.StatusOK, map[string]string{"status": "ok"})
}

func (s *Server) handleVerifyApplePurchase(w http.ResponseWriter, r *http.Request) {
	if s.billing == nil || !s.billing.Enabled() {
		writeErr(w, http.StatusNotImplemented, billing.ErrBillingDisabled.Error())
		return
	}
	claims, _ := auth.ClaimsFromContext(r.Context())
	var body struct {
		SignedTransaction string `json:"signed_transaction"`
	}
	if err := decodeJSON(r, &body); err != nil || strings.TrimSpace(body.SignedTransaction) == "" {
		writeErr(w, http.StatusBadRequest, "signed_transaction is required")
		return
	}
	ent, err := s.billing.VerifyAndRecordAppleTransaction(r.Context(), claims.UserID, body.SignedTransaction)
	if err != nil {
		if errors.Is(err, billing.ErrInvalidReceipt) {
			writeErr(w, http.StatusBadRequest, err.Error())
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to verify purchase")
		return
	}
	writeJSON(w, http.StatusOK, ent)
}

func (s *Server) handleAppleWebhook(w http.ResponseWriter, r *http.Request) {
	if s.billing == nil || !s.billing.Enabled() {
		writeJSON(w, http.StatusOK, map[string]string{"status": "ignored"})
		return
	}
	var body struct {
		SignedPayload string `json:"signedPayload"`
	}
	if err := decodeJSON(r, &body); err != nil || strings.TrimSpace(body.SignedPayload) == "" {
		writeErr(w, http.StatusBadRequest, "signedPayload is required")
		return
	}
	if err := s.billing.HandleAppleWebhook(r.Context(), body.SignedPayload); err != nil {
		if errors.Is(err, billing.ErrInvalidReceipt) {
			writeErr(w, http.StatusBadRequest, err.Error())
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to process notification")
		return
	}
	writeJSON(w, http.StatusOK, map[string]string{"status": "ok"})
}

func (s *Server) handleSetCircleGroup(w http.ResponseWriter, r *http.Request) {
	if s.billing == nil || !s.billing.Enabled() {
		writeErr(w, http.StatusNotImplemented, billing.ErrBillingDisabled.Error())
		return
	}
	claims, _ := auth.ClaimsFromContext(r.Context())
	var body struct {
		GroupID string `json:"group_id"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	gid, err := uuid.Parse(body.GroupID)
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid group_id")
		return
	}
	ent, err := s.billing.SetCircleGroup(r.Context(), claims.UserID, gid)
	if err != nil {
		switch {
		case errors.Is(err, billing.ErrNoCirclePass):
			writeErr(w, http.StatusPaymentRequired, err.Error())
		case errors.Is(err, billing.ErrGroupNotMember):
			writeErr(w, http.StatusForbidden, err.Error())
		case errors.Is(err, billing.ErrCircleGroupTooBig):
			writeErr(w, http.StatusBadRequest, err.Error())
		default:
			writeErr(w, http.StatusInternalServerError, "failed to update circle pass group")
		}
		return
	}
	writeJSON(w, http.StatusOK, ent)
}

func (s *Server) handleBootstrapAdmin(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Username    string `json:"username"`
		DisplayName string `json:"display_name"`
		Password    string `json:"password"`
		DeviceID    string `json:"device_id"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	pair, err := s.auth.BootstrapAdmin(r.Context(), body.Username, body.DisplayName, body.Password, body.DeviceID)
	if err != nil {
		switch {
		case errors.Is(err, auth.ErrAlreadyInitialized):
			writeErr(w, http.StatusForbidden, err.Error())
		case errors.Is(err, auth.ErrInvalidInput):
			writeErr(w, http.StatusBadRequest, err.Error())
		default:
			writeErr(w, http.StatusInternalServerError, "failed to create admin account")
		}
		return
	}
	uid := pair.User.ID
	s.auth.RecordAuditLog(r.Context(), &uid, pair.User.Username, "admin.bootstrapped", "@"+pair.User.Username, "Initial server Admin created")
	writeJSON(w, http.StatusCreated, pair)
}

func (s *Server) handlePreviewInvite(w http.ResponseWriter, r *http.Request) {
	token := chi.URLParam(r, "token")
	preview, err := s.auth.PreviewInvite(r.Context(), token)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to validate invite")
		return
	}
	writeJSON(w, http.StatusOK, preview)
}

func (s *Server) handleRegisterInvite(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Token       string `json:"token"`
		Username    string `json:"username"`
		DisplayName string `json:"display_name"`
		Password    string `json:"password"`
		DeviceID    string `json:"device_id"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	pair, err := s.auth.RegisterWithInvite(r.Context(), body.Token, body.Username, body.DisplayName, body.Password, body.DeviceID)
	if err != nil {
		switch {
		case errors.Is(err, auth.ErrInvalidInvite):
			writeErr(w, http.StatusForbidden, err.Error())
		case errors.Is(err, auth.ErrUsernameTaken):
			writeErr(w, http.StatusConflict, err.Error())
		case errors.Is(err, auth.ErrInvalidInput):
			writeErr(w, http.StatusBadRequest, err.Error())
		default:
			writeErr(w, http.StatusInternalServerError, "registration failed")
		}
		return
	}
	uid := pair.User.ID
	s.auth.RecordAuditLog(r.Context(), &uid, pair.User.Username, "user.registered", "@"+pair.User.Username, "Registered via invite link")
	writeJSON(w, http.StatusCreated, pair)
}

func (s *Server) handleLogin(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Username string `json:"username"`
		Password string `json:"password"`
		DeviceID string `json:"device_id"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	pair, err := s.auth.Login(r.Context(), body.Username, body.Password, body.DeviceID)
	if err != nil {
		switch {
		case errors.Is(err, auth.ErrInvalidCredentials):
			writeErr(w, http.StatusUnauthorized, err.Error())
		case errors.Is(err, auth.ErrAccountDisabled):
			writeErr(w, http.StatusForbidden, err.Error())
		default:
			writeErr(w, http.StatusInternalServerError, "login failed")
		}
		return
	}
	writeJSON(w, http.StatusOK, pair)
}

func (s *Server) handleRefresh(w http.ResponseWriter, r *http.Request) {
	var body struct {
		RefreshToken string `json:"refresh_token"`
		DeviceID     string `json:"device_id"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	pair, err := s.auth.Refresh(r.Context(), body.RefreshToken, body.DeviceID)
	if err != nil {
		switch {
		case errors.Is(err, auth.ErrAccountDisabled):
			writeErr(w, http.StatusForbidden, err.Error())
		case errors.Is(err, auth.ErrInvalidToken):
			writeErr(w, http.StatusUnauthorized, "invalid or expired refresh token")
		default:
			// Transient failures must not look like a revoked session, or clients would sign the user out.
			writeErr(w, http.StatusInternalServerError, "failed to refresh session")
		}
		return
	}
	writeJSON(w, http.StatusOK, pair)
}

func (s *Server) handleLogout(w http.ResponseWriter, r *http.Request) {
	var body struct {
		RefreshToken string `json:"refresh_token"`
	}
	_ = decodeJSON(r, &body)
	if body.RefreshToken != "" {
		_ = s.auth.Logout(r.Context(), body.RefreshToken)
	}
	writeJSON(w, http.StatusOK, map[string]string{"status": "logged_out"})
}

func (s *Server) handleGetMe(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	user, err := s.auth.GetUser(r.Context(), claims.UserID)
	if err != nil {
		writeErr(w, http.StatusNotFound, "user not found")
		return
	}
	writeJSON(w, http.StatusOK, user)
}

func (s *Server) handleUpdateProfile(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	var body struct {
		DisplayName *string `json:"display_name"`
		AvatarColor *string `json:"avatar_color"`
		NewPassword *string `json:"new_password"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	user, err := s.auth.UpdateProfile(r.Context(), claims.UserID, body.DisplayName, body.AvatarColor, body.NewPassword)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, user)
}

func (s *Server) handleUploadAvatar(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	ct := strings.ToLower(strings.TrimSpace(r.Header.Get("Content-Type")))

	var rawBytes []byte
	if strings.HasPrefix(ct, "application/json") {
		var body struct {
			DataBase64 string `json:"data_base64"`
		}
		if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 4<<20)).Decode(&body); err != nil {
			writeErr(w, http.StatusBadRequest, "invalid avatar JSON payload")
			return
		}
		cleaned := body.DataBase64
		if idx := strings.Index(cleaned, ","); idx >= 0 && strings.HasPrefix(cleaned, "data:") {
			cleaned = cleaned[idx+1:]
		}
		decoded, err := base64.StdEncoding.DecodeString(strings.TrimSpace(cleaned))
		if err != nil {
			writeErr(w, http.StatusBadRequest, "invalid base64 image data")
			return
		}
		rawBytes = decoded
	} else {
		data, err := io.ReadAll(http.MaxBytesReader(w, r.Body, (2<<20)+1024))
		if err != nil {
			writeErr(w, http.StatusBadRequest, "avatar image exceeds 2 MB limit")
			return
		}
		rawBytes = data
	}

	user, err := s.auth.SetAvatar(r.Context(), claims.UserID, rawBytes)
	if err != nil {
		if errors.Is(err, auth.ErrInvalidInput) {
			writeErr(w, http.StatusBadRequest, err.Error())
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to save profile picture")
		return
	}

	s.notifyProfileUpdated(r, user)
	writeJSON(w, http.StatusOK, user)
}

func (s *Server) handleDeleteAvatar(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	user, err := s.auth.DeleteAvatar(r.Context(), claims.UserID)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to remove profile picture")
		return
	}
	s.notifyProfileUpdated(r, user)
	writeJSON(w, http.StatusOK, user)
}

func (s *Server) handleGetUserAvatar(w http.ResponseWriter, r *http.Request) {
	uid, err := uuid.Parse(chi.URLParam(r, "userId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid user id")
		return
	}
	av, err := s.auth.GetAvatar(r.Context(), uid)
	if err != nil {
		if errors.Is(err, auth.ErrNotFound) {
			http.NotFound(w, r)
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to load avatar")
		return
	}
	etag := fmt.Sprintf(`"%d"`, av.UpdatedAt.UnixNano())
	if r.Header.Get("If-None-Match") == etag {
		w.WriteHeader(http.StatusNotModified)
		return
	}
	w.Header().Set("Content-Type", av.ContentType)
	if r.URL.Query().Get("v") != "" {
		w.Header().Set("Cache-Control", "public, max-age=31536000, immutable")
	} else {
		w.Header().Set("Cache-Control", "public, max-age=86400")
	}
	w.Header().Set("ETag", etag)
	w.WriteHeader(http.StatusOK)
	_, _ = w.Write(av.Data)
}

func (s *Server) notifyProfileUpdated(r *http.Request, user *auth.User) {
	viewers, err := s.privacy.EligibleViewersForSubject(r.Context(), user.ID)
	if err != nil || len(viewers) == 0 {
		return
	}
	ids := make([]uuid.UUID, 0, len(viewers))
	for vid := range viewers {
		ids = append(ids, vid)
	}
	s.hub.Publish(r.Context(), ids, "member.profile", map[string]any{
		"user_id":      user.ID,
		"display_name": user.DisplayName,
		"avatar_color": user.AvatarColor,
		"avatar_url":   user.AvatarURL,
	})
}

func (s *Server) handleUpdateGlobalSharing(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	var body struct {
		GlobalSharingEnabled bool `json:"global_sharing_enabled"`
		PauseMinutes         *int `json:"pause_minutes"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	user, err := s.auth.UpdateGlobalSharing(r.Context(), claims.UserID, body.GlobalSharingEnabled, body.PauseMinutes)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to update sharing settings")
		return
	}
	writeJSON(w, http.StatusOK, user)
}

// DeviceStatusInput tolerates empty/omitted client-side user_id and updated_at fields.
type DeviceStatusInput struct {
	DeviceID           string `json:"device_id"`
	DeviceModel        string `json:"device_model"`
	OSName             string `json:"os_name"`
	OSVersion          string `json:"os_version"`
	AppVersion         string `json:"app_version"`
	BatteryLevel       int    `json:"battery_level"`
	IsCharging         bool   `json:"is_charging"`
	LowPowerMode       bool   `json:"low_power_mode"`
	NetworkType        string `json:"network_type"`
	LocationPermission string `json:"location_permission"`
}

func (in DeviceStatusInput) ToStatus() devices.DeviceStatus {
	return devices.DeviceStatus{
		DeviceID:           in.DeviceID,
		DeviceModel:        in.DeviceModel,
		OSName:             in.OSName,
		OSVersion:          in.OSVersion,
		AppVersion:         in.AppVersion,
		BatteryLevel:       in.BatteryLevel,
		IsCharging:         in.IsCharging,
		LowPowerMode:       in.LowPowerMode,
		NetworkType:        in.NetworkType,
		LocationPermission: in.LocationPermission,
	}
}

func (s *Server) handleUpdateDevice(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	var body DeviceStatusInput
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid device payload")
		return
	}
	saved, err := s.devices.UpsertDeviceStatus(r.Context(), claims.UserID, body.ToStatus())
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to save device status")
		return
	}

	viewers, err := s.privacy.EligibleViewersForSubject(r.Context(), claims.UserID)
	if err == nil && len(viewers) > 0 {
		ids := make([]uuid.UUID, 0, len(viewers))
		for vid := range viewers {
			ids = append(ids, vid)
		}
		s.hub.Publish(r.Context(), ids, "member.device", saved)
	}
	if s.safety != nil && saved != nil {
		if alerts := s.safety.EvaluateBattery(r.Context(), claims.UserID, saved.BatteryLevel, saved.IsCharging); len(alerts) > 0 {
			s.DispatchSafetyAlerts(r.Context(), alerts)
		}
	}
	writeJSON(w, http.StatusOK, saved)
}

func (s *Server) handleUpsertPushToken(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	var body struct {
		DeviceID string `json:"device_id"`
		Platform string `json:"platform"`
		Token    string `json:"token"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid push token payload")
		return
	}
	if err := s.devices.UpsertPushToken(r.Context(), claims.UserID, body.DeviceID, body.Platform, body.Token); err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to register push token")
		return
	}
	writeJSON(w, http.StatusOK, map[string]string{"status": "registered"})
}

func (s *Server) handleDeletePushToken(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	deviceID := r.URL.Query().Get("device_id")
	_ = s.devices.DeletePushToken(r.Context(), claims.UserID, deviceID)
	writeJSON(w, http.StatusOK, map[string]string{"status": "deleted"})
}

func (s *Server) handleDeleteOwnHistory(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	var before *time.Time
	if raw := r.URL.Query().Get("before"); raw != "" {
		parsed, err := time.Parse(time.RFC3339, raw)
		if err != nil {
			writeErr(w, http.StatusBadRequest, "invalid before timestamp (use RFC3339)")
			return
		}
		before = &parsed
	}
	deleted, err := s.locations.DeleteOwnHistory(r.Context(), claims.UserID, before)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to clear history")
		return
	}
	s.bumpHistoryCacheVersion(r.Context(), claims.UserID)
	writeJSON(w, http.StatusOK, map[string]any{"deleted_points": deleted})
}

