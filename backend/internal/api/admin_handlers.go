package api

import (
	"context"
	"errors"
	"fmt"
	"net/http"
	"net/url"
	"strconv"
	"strings"

	"github.com/Doomtrain14/sanka/backend/internal/auth"
	"github.com/Doomtrain14/sanka/backend/internal/billing"
	"github.com/Doomtrain14/sanka/backend/internal/devices"
	"github.com/Doomtrain14/sanka/backend/internal/locations"
	"github.com/Doomtrain14/sanka/backend/internal/notify"
	"github.com/Doomtrain14/sanka/backend/internal/version"
	"github.com/go-chi/chi/v5"
	"github.com/google/uuid"
)

func requestExternalOrigin(r *http.Request) string {
	host := strings.TrimSpace(r.Header.Get("X-Forwarded-Host"))
	if host == "" {
		host = strings.TrimSpace(r.Host)
	}
	if host == "" || strings.HasPrefix(host, "127.0.0.1") || strings.HasPrefix(host, "localhost") || strings.HasPrefix(host, "[::1]") {
		return ""
	}
	scheme := strings.ToLower(strings.TrimSpace(strings.Split(r.Header.Get("X-Forwarded-Proto"), ",")[0]))
	if scheme != "http" && scheme != "https" {
		if r.TLS != nil || !strings.Contains(host, ":") {
			scheme = "https"
		} else {
			scheme = "http"
		}
	}
	return scheme + "://" + strings.TrimRight(host, "/")
}

func (s *Server) handleAdminCreateInvite(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	var body struct {
		Label    string `json:"label"`
		TTLHours int    `json:"ttl_hours"`
		MaxUses  int    `json:"max_uses"`
	}
	_ = decodeJSON(r, &body)
	inv, err := s.auth.CreateInvite(r.Context(), claims.UserID, body.Label, body.TTLHours, body.MaxUses)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to create invite link")
		return
	}
	if origin := requestExternalOrigin(r); origin != "" && inv.Token != "" {
		inv.InviteURL = fmt.Sprintf("%s/invite/%s", origin, inv.Token)
		inv.DeepLink = fmt.Sprintf("sanka://invite/%s?server=%s", url.PathEscape(inv.Token), url.QueryEscape(origin))
	}
	aid := claims.UserID
	s.auth.RecordAuditLog(r.Context(), &aid, "", "invite.created", inv.ShortCode, fmt.Sprintf("Label: %s, max_uses: %d", inv.Label, inv.MaxUses))
	writeJSON(w, http.StatusCreated, inv)
}

func (s *Server) handleAdminListInvites(w http.ResponseWriter, r *http.Request) {
	invites, err := s.auth.ListInvites(r.Context())
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to list invites")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"invites": invites})
}

func (s *Server) handleAdminRevokeInvite(w http.ResponseWriter, r *http.Request) {
	id, err := uuid.Parse(chi.URLParam(r, "inviteId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid invite id")
		return
	}
	if err := s.auth.RevokeInvite(r.Context(), id); err != nil {
		if errors.Is(err, auth.ErrNotFound) {
			writeErr(w, http.StatusNotFound, "invite not found")
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to revoke invite")
		return
	}
	if claims, ok := auth.ClaimsFromContext(r.Context()); ok {
		aid := claims.UserID
		s.auth.RecordAuditLog(r.Context(), &aid, "", "invite.revoked", id.String(), "Invite link revoked")
	}
	writeJSON(w, http.StatusOK, map[string]string{"status": "revoked"})
}

func (s *Server) handleAdminDeleteInvite(w http.ResponseWriter, r *http.Request) {
	id, err := uuid.Parse(chi.URLParam(r, "inviteId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid invite id")
		return
	}
	if err := s.auth.DeleteInvite(r.Context(), id); err != nil {
		if errors.Is(err, auth.ErrNotFound) {
			writeErr(w, http.StatusNotFound, "invite not found")
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to delete invite")
		return
	}
	if claims, ok := auth.ClaimsFromContext(r.Context()); ok {
		aid := claims.UserID
		s.auth.RecordAuditLog(r.Context(), &aid, "", "invite.deleted", id.String(), "Invite link deleted")
	}
	writeJSON(w, http.StatusOK, map[string]string{"status": "deleted"})
}

// handleAdminClearInvites deletes invite links in bulk: ?scope=inactive (default) or ?scope=all.
func (s *Server) handleAdminClearInvites(w http.ResponseWriter, r *http.Request) {
	scope := strings.ToLower(strings.TrimSpace(r.URL.Query().Get("scope")))
	if scope == "" {
		scope = "inactive"
	}
	if scope != "inactive" && scope != "all" {
		writeErr(w, http.StatusBadRequest, "scope must be 'inactive' or 'all'")
		return
	}
	deleted, err := s.auth.ClearInvites(r.Context(), scope == "inactive")
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to clear invites")
		return
	}
	if claims, ok := auth.ClaimsFromContext(r.Context()); ok {
		aid := claims.UserID
		s.auth.RecordAuditLog(r.Context(), &aid, "", "invites.cleared", scope, fmt.Sprintf("Cleared %d invite(s)", deleted))
	}
	writeJSON(w, http.StatusOK, map[string]any{"deleted": deleted})
}

func (s *Server) handleAdminOverview(w http.ResponseWriter, r *http.Request) {
	stats, err := s.auth.GetAdminOverviewStats(r.Context())
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to query admin overview")
		return
	}
	rcfg := s.loadRuntimeConfig(r)
	oauthProviders := []string{}
	if s.oauth != nil {
		oauthProviders = s.oauth.EnabledProviders()
	}
	billingEnabled := s.billing != nil && s.billing.Enabled()
	limits := map[string]any{
		"free_history_days":        rcfg.FreeHistoryDays,
		"free_friend_history_days": rcfg.FreeFriendHistoryDays,
		"plus_history_days":        rcfg.PlusHistoryDays,
		"pro_history_days":         rcfg.ProHistoryDays,
		"free_max_groups":          rcfg.FreeMaxGroups,
		"free_max_bubbles":         rcfg.FreeMaxBubbles,
		"plus_max_bubbles":         rcfg.PlusMaxBubbles,
		"circle_max_members":       rcfg.CircleMaxMembers,
	}
	redisConnected := false
	if s.rdb != nil {
		redisConnected = s.rdb.Ping(r.Context()).Err() == nil
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"version":                  version.Version,
		"registration_mode":        rcfg.RegistrationMode,
		"allow_password_signup":    rcfg.AllowPasswordSignup,
		"allow_username_change":    rcfg.AllowUsernameChange,
		"billing_enabled":          billingEnabled,
		"oauth_providers":          oauthProviders,
		"apns_enabled":             s.notifier.APNsEnabled(),
		"fcm_enabled":              s.notifier.FCMEnabled(),
		"redis_connected":          redisConnected,
		"online_ws_users":          s.hub.OnlineUserCount(),
		"support_email":            rcfg.SupportEmail,
		"audit_log_retention_days": rcfg.AuditLogRetentionDays,
		"stats":                    stats,
		"limits":                   limits,
	})
}

func (s *Server) handleAdminListUsers(w http.ResponseWriter, r *http.Request) {
	users, err := s.auth.ListUsersAdmin(r.Context())
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to list users")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"users": users})
}

func (s *Server) handleAdminCreateUser(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	var body struct {
		Username    string `json:"username"`
		DisplayName string `json:"display_name"`
		Password    string `json:"password"`
		Role        string `json:"role"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	u, err := s.auth.CreateUserAdmin(r.Context(), body.Username, body.DisplayName, body.Password, body.Role)
	if err != nil {
		switch {
		case errors.Is(err, auth.ErrUsernameTaken):
			writeErr(w, http.StatusConflict, err.Error())
		case errors.Is(err, auth.ErrInvalidInput):
			writeErr(w, http.StatusBadRequest, err.Error())
		default:
			writeErr(w, http.StatusInternalServerError, "failed to create user")
		}
		return
	}
	aid := claims.UserID
	s.auth.RecordAuditLog(r.Context(), &aid, "", "user.created", "@"+u.Username, fmt.Sprintf("Role: %s, Name: %s", u.Role, u.DisplayName))
	writeJSON(w, http.StatusCreated, u)
}

func (s *Server) handleAdminSetUserActive(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	targetID, err := uuid.Parse(chi.URLParam(r, "userId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid user id")
		return
	}
	var body struct {
		IsActive    *bool   `json:"is_active"`
		Role        *string `json:"role"`
		DisplayName *string `json:"display_name"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	if body.IsActive == nil && body.Role == nil && body.DisplayName == nil {
		writeErr(w, http.StatusBadRequest, "provide is_active, role, or display_name to update")
		return
	}
	u, err := s.auth.UpdateUserAdmin(r.Context(), claims.UserID, targetID, body.IsActive, body.Role, body.DisplayName)
	if err != nil {
		switch {
		case errors.Is(err, auth.ErrInvalidInput):
			writeErr(w, http.StatusBadRequest, err.Error())
		case errors.Is(err, auth.ErrNotFound):
			writeErr(w, http.StatusNotFound, "user not found")
		default:
			writeErr(w, http.StatusInternalServerError, "failed to update user")
		}
		return
	}
	aid := claims.UserID
	if body.IsActive != nil {
		if !*body.IsActive {
			if s.hub != nil {
				s.hub.RevokeUser(r.Context(), targetID, "account_suspended")
			}
			s.auth.RecordAuditLog(r.Context(), &aid, "", "user.suspended", "@"+u.Username, "Account suspended and tokens revoked")
		} else {
			s.auth.RecordAuditLog(r.Context(), &aid, "", "user.reactivated", "@"+u.Username, "Account reactivated")
		}
	}
	if body.Role != nil {
		s.auth.RecordAuditLog(r.Context(), &aid, "", "user.role_changed", "@"+u.Username, fmt.Sprintf("Role set to %s", u.Role))
	}
	if body.DisplayName != nil {
		s.auth.RecordAuditLog(r.Context(), &aid, "", "user.display_name_changed", "@"+u.Username, fmt.Sprintf("Display name set to %q", u.DisplayName))
		if full, err := s.auth.GetUser(r.Context(), targetID); err == nil {
			s.notifyProfileUpdated(r, full)
		}
	}
	writeJSON(w, http.StatusOK, u)
}

func (s *Server) handleAdminResetUserPassword(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	targetID, err := uuid.Parse(chi.URLParam(r, "userId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid user id")
		return
	}
	var body struct {
		Password string `json:"password"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	username, err := s.auth.ResetUserPasswordAdmin(r.Context(), targetID, body.Password)
	if err != nil {
		switch {
		case errors.Is(err, auth.ErrInvalidInput):
			writeErr(w, http.StatusBadRequest, err.Error())
		case errors.Is(err, auth.ErrNotFound):
			writeErr(w, http.StatusNotFound, "user not found")
		default:
			writeErr(w, http.StatusInternalServerError, "failed to reset password")
		}
		return
	}
	aid := claims.UserID
	s.auth.RecordAuditLog(r.Context(), &aid, "", "user.password_reset", "@"+username, "Password reset by admin; active sessions revoked")
	writeJSON(w, http.StatusOK, map[string]string{"status": "password_reset"})
}

func (s *Server) handleAdminSetUserSubscription(w http.ResponseWriter, r *http.Request) {
	if s.billing == nil {
		writeErr(w, http.StatusNotImplemented, billing.ErrBillingDisabled.Error())
		return
	}
	claims, _ := auth.ClaimsFromContext(r.Context())
	targetID, err := uuid.Parse(chi.URLParam(r, "userId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid user id")
		return
	}
	var body struct {
		Tier         string `json:"tier"`
		DurationDays int    `json:"duration_days"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	ent, err := s.billing.SetManualSubscription(r.Context(), targetID, body.Tier, body.DurationDays)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	targetLabel := targetID.String()
	if u, err := s.auth.GetUser(r.Context(), targetID); err == nil {
		targetLabel = "@" + u.Username
	}
	aid := claims.UserID
	s.auth.RecordAuditLog(r.Context(), &aid, "", "user.plan_updated", targetLabel, fmt.Sprintf("Tier: %s, duration_days: %d", body.Tier, body.DurationDays))
	writeJSON(w, http.StatusOK, ent)
}

func (s *Server) handleAdminDeleteUser(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	targetID, err := uuid.Parse(chi.URLParam(r, "userId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid user id")
		return
	}
	targetLabel := targetID.String()
	if u, err := s.auth.GetUser(r.Context(), targetID); err == nil {
		targetLabel = "@" + u.Username
	}
	if err := s.auth.DeleteUserAdmin(r.Context(), claims.UserID, targetID); err != nil {
		switch {
		case errors.Is(err, auth.ErrInvalidInput):
			writeErr(w, http.StatusBadRequest, err.Error())
		case errors.Is(err, auth.ErrNotFound):
			writeErr(w, http.StatusNotFound, "user not found")
		default:
			writeErr(w, http.StatusInternalServerError, "failed to delete user")
		}
		return
	}
	if s.hub != nil {
		s.hub.RevokeUser(r.Context(), targetID, "account_deleted")
	}
	aid := claims.UserID
	s.auth.RecordAuditLog(r.Context(), &aid, "", "user.deleted", targetLabel, "User deleted by admin")
	writeJSON(w, http.StatusOK, map[string]string{"status": "deleted"})
}

func (s *Server) handleAdminListLogs(w http.ResponseWriter, r *http.Request) {
	limit := 150
	if raw := strings.TrimSpace(r.URL.Query().Get("limit")); raw != "" {
		if n, err := strconv.Atoi(raw); err == nil && n > 0 && n <= 500 {
			limit = n
		}
	}
	action := strings.TrimSpace(r.URL.Query().Get("action"))
	logs, err := s.auth.ListAuditLogs(r.Context(), action, limit)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to load activity logs")
		return
	}
	retentionDays, _ := s.auth.GetAuditLogRetentionDays(r.Context())
	writeJSON(w, http.StatusOK, map[string]any{
		"logs":                     logs,
		"audit_log_retention_days": retentionDays,
	})
}

func (s *Server) handleAdminClearLogs(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	olderThan := 0
	if raw := strings.TrimSpace(r.URL.Query().Get("older_than_days")); raw != "" {
		n, err := strconv.Atoi(raw)
		if err != nil || n < 0 {
			writeErr(w, http.StatusBadRequest, "older_than_days must be a non-negative integer")
			return
		}
		olderThan = n
	}
	deleted, err := s.auth.ClearAuditLogs(r.Context(), olderThan)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to clear activity logs")
		return
	}
	if olderThan > 0 {
		aid := claims.UserID
		s.auth.RecordAuditLog(r.Context(), &aid, "", "logs.cleared", fmt.Sprintf(">%dd", olderThan), fmt.Sprintf("Cleared %d log(s) older than %d days", deleted, olderThan))
	}
	writeJSON(w, http.StatusOK, map[string]any{"deleted": deleted})
}

func (s *Server) handleAdminGetSettings(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, s.loadRuntimeConfig(r))
}

func (s *Server) handleAdminUpdateSettings(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	var body struct {
		RegistrationMode      *string `json:"registration_mode"`
		AllowPasswordSignup   *bool   `json:"allow_password_signup"`
		AllowUsernameChange   *bool   `json:"allow_username_change"`
		AuditLogRetentionDays *int    `json:"audit_log_retention_days"`
		SupportEmail          *string `json:"support_email"`
		FreeHistoryDays       *int    `json:"free_history_days"`
		FreeFriendHistoryDays *int    `json:"free_friend_history_days"`
		PlusHistoryDays       *int    `json:"plus_history_days"`
		ProHistoryDays        *int    `json:"pro_history_days"`
		FreeMaxGroups         *int    `json:"free_max_groups"`
		FreeMaxBubbles        *int    `json:"free_max_bubbles"`
		PlusMaxBubbles        *int    `json:"plus_max_bubbles"`
		CircleMaxMembers      *int    `json:"circle_max_members"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	changes := make([]string, 0)
	if body.RegistrationMode != nil {
		m := strings.ToLower(strings.TrimSpace(*body.RegistrationMode))
		if m != "open" && m != "invite_only" {
			writeErr(w, http.StatusBadRequest, "registration_mode must be 'open' or 'invite_only'")
			return
		}
		if err := s.auth.SetServerSetting(r.Context(), "registration_mode", m); err != nil {
			writeErr(w, http.StatusInternalServerError, "failed to save registration_mode")
			return
		}
		changes = append(changes, "registration_mode="+m)
	}
	if body.AllowPasswordSignup != nil {
		v := "false"
		if *body.AllowPasswordSignup {
			v = "true"
		}
		if err := s.auth.SetServerSetting(r.Context(), "allow_password_signup", v); err != nil {
			writeErr(w, http.StatusInternalServerError, "failed to save allow_password_signup")
			return
		}
		changes = append(changes, "allow_password_signup="+v)
	}
	if body.AllowUsernameChange != nil {
		v := "false"
		if *body.AllowUsernameChange {
			v = "true"
		}
		if err := s.auth.SetServerSetting(r.Context(), "allow_username_change", v); err != nil {
			writeErr(w, http.StatusInternalServerError, "failed to save allow_username_change")
			return
		}
		changes = append(changes, "allow_username_change="+v)
	}
	var pruned int64
	if body.AuditLogRetentionDays != nil {
		if err := s.auth.SetAuditLogRetentionDays(r.Context(), *body.AuditLogRetentionDays); err != nil {
			writeErr(w, http.StatusBadRequest, err.Error())
			return
		}
		if *body.AuditLogRetentionDays > 0 {
			pruned, _ = s.auth.ClearAuditLogs(r.Context(), *body.AuditLogRetentionDays)
		}
		changes = append(changes, fmt.Sprintf("audit_log_retention_days=%d", *body.AuditLogRetentionDays))
	}
	if body.SupportEmail != nil {
		em := strings.TrimSpace(*body.SupportEmail)
		if em != "" {
			if err := s.auth.SetServerSetting(r.Context(), "support_email", em); err != nil {
				writeErr(w, http.StatusInternalServerError, "failed to save support_email")
				return
			}
			changes = append(changes, "support_email="+em)
		}
	}
	saveIntSetting := func(key string, ptr *int, minVal, maxVal int) bool {
		if ptr == nil {
			return true
		}
		if *ptr < minVal || *ptr > maxVal {
			writeErr(w, http.StatusBadRequest, fmt.Sprintf("%s must be between %d and %d", key, minVal, maxVal))
			return false
		}
		if err := s.auth.SetServerSetting(r.Context(), key, strconv.Itoa(*ptr)); err != nil {
			writeErr(w, http.StatusInternalServerError, "failed to save "+key)
			return false
		}
		changes = append(changes, fmt.Sprintf("%s=%d", key, *ptr))
		return true
	}
	if !saveIntSetting("free_history_days", body.FreeHistoryDays, 1, 365) ||
		!saveIntSetting("free_friend_history_days", body.FreeFriendHistoryDays, 1, 365) ||
		!saveIntSetting("plus_history_days", body.PlusHistoryDays, 1, 365) ||
		!saveIntSetting("pro_history_days", body.ProHistoryDays, 1, 365) ||
		!saveIntSetting("free_max_groups", body.FreeMaxGroups, 1, 100) ||
		!saveIntSetting("free_max_bubbles", body.FreeMaxBubbles, 1, 100) ||
		!saveIntSetting("plus_max_bubbles", body.PlusMaxBubbles, 1, 100) ||
		!saveIntSetting("circle_max_members", body.CircleMaxMembers, 2, 50) {
		return
	}
	if s.billing != nil {
		s.billing.UpdateAllLimits(
			body.FreeHistoryDays, body.FreeFriendHistoryDays, body.PlusHistoryDays, body.ProHistoryDays,
			body.FreeMaxGroups, body.FreeMaxBubbles, body.PlusMaxBubbles, body.CircleMaxMembers,
		)
	}
	if len(changes) > 0 {
		aid := claims.UserID
		s.auth.RecordAuditLog(r.Context(), &aid, "", "settings.updated", "server_config", strings.Join(changes, ", "))
	}
	updated := s.loadRuntimeConfig(r)
	writeJSON(w, http.StatusOK, map[string]any{
		"settings":                 updated,
		"audit_log_retention_days": updated.AuditLogRetentionDays,
		"pruned":                   pruned,
	})
}

func (s *Server) publishLiveLocation(ctx context.Context, subjectID uuid.UUID, live *locations.LiveLocation, dev *devices.DeviceStatus) {
	if live == nil || s.hub == nil {
		return
	}
	viewers, err := s.privacy.EligibleViewersForSubject(ctx, subjectID)
	if err != nil || len(viewers) == 0 {
		return
	}
	ids := make([]uuid.UUID, 0, len(viewers))
	for vid := range viewers {
		ids = append(ids, vid)
	}
	s.hub.Publish(ctx, ids, "member.location", map[string]any{
		"user_id":  subjectID,
		"location": live,
		"device":   dev,
	})
}

// DEBUGGING / TESTING ONLY: Admin fake location override handlers. Kept on the
// server for debugging, QA testing, Web Admin, and backward compatibility with
// earlier debug app builds (<= v0.1.71); removed from consumer mobile apps.
func (s *Server) handleAdminGetMyLocation(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	fl, err := s.locations.GetFakeLocation(r.Context(), claims.UserID)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to load location override")
		return
	}
	writeJSON(w, http.StatusOK, fl)
}

func (s *Server) handleAdminSetMyLocation(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	var body locations.SetFakeLocationInput
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid location override payload")
		return
	}
	fl, live, err := s.locations.SetFakeLocation(r.Context(), claims.UserID, body)
	if err != nil {
		if errors.Is(err, locations.ErrInvalid) {
			writeErr(w, http.StatusBadRequest, "invalid coordinates or activity")
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to update location override")
		return
	}
	s.bumpHistoryCacheVersion(r.Context(), claims.UserID)
	if live != nil {
		_ = s.bubbles.SyncStatesSilent(r.Context(), claims.UserID, live.Latitude, live.Longitude)
		s.publishLiveLocation(r.Context(), claims.UserID, live, nil)
	}
	writeJSON(w, http.StatusOK, fl)
}

func (s *Server) handleAdminDeleteMyLocation(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	fl, err := s.locations.DisableFakeLocation(r.Context(), claims.UserID)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to disable location override")
		return
	}
	s.bumpHistoryCacheVersion(r.Context(), claims.UserID)
	writeJSON(w, http.StatusOK, fl)
}

// HandleFakeJourneyUpdate broadcasts a simulated journey's latest road position and evaluates
// normal Place Alerts (enter/exit) so the journey behaves identically to a real trip.
func (s *Server) HandleFakeJourneyUpdate(ctx context.Context, subjectID uuid.UUID, live *locations.LiveLocation) {
	if live == nil {
		return
	}
	s.bumpHistoryCacheVersion(ctx, subjectID)
	s.publishLiveLocation(ctx, subjectID, live, nil)
	if s.bubbles == nil {
		return
	}
	alerts, err := s.bubbles.EvaluateLocationUpdate(ctx, subjectID, live.Latitude, live.Longitude, live.AccuracyM, live.RecordedAt)
	if err != nil || len(alerts) == 0 {
		return
	}
	for _, al := range alerts {
		if s.hub != nil {
			s.hub.Publish(ctx, al.RecipientIDs, "bubble.triggered", al)
		}
		verb := "arrived at"
		if al.EventType == "exit" {
			verb = "left"
		}
		s.recordBubbleAlert(ctx, al, verb)
		if s.notifier != nil {
			s.notifier.SendToUsers(ctx, al.RecipientIDs, notify.PushMessage{
				Title: fmt.Sprintf("Sanka • %s", al.BubbleName),
				Body:  fmt.Sprintf("%s %s %s", al.SubjectName, verb, al.BubbleName),
				Data: map[string]string{
					"type":            "bubble.triggered",
					"bubble_id":       al.BubbleID.String(),
					"subject_user_id": al.SubjectUserID.String(),
					"event_type":      al.EventType,
				},
			})
		}
	}
}

// DEBUGGING / TESTING ONLY: Admin fake journey simulation handlers. Kept on the
// server for debugging, QA testing, Web Admin, and backward compatibility with
// earlier debug app builds (<= v0.1.71); removed from consumer mobile apps.
func (s *Server) handleAdminGetMyJourney(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	st, err := s.locations.GetFakeJourney(r.Context(), claims.UserID)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to load fake journey")
		return
	}
	writeJSON(w, http.StatusOK, st)
}

func (s *Server) handleAdminPreviewMyJourney(w http.ResponseWriter, r *http.Request) {
	var body locations.StartFakeJourneyInput
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid fake journey payload")
		return
	}
	prev, err := s.locations.PreviewFakeJourney(r.Context(), body)
	if err != nil {
		if errors.Is(err, locations.ErrInvalid) {
			writeErr(w, http.StatusBadRequest, "choose two distinct places (50 m to 2,000 km) and a valid average speed (1–180 km/h, max 24h trip)")
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to preview fake journey")
		return
	}
	writeJSON(w, http.StatusOK, prev)
}

func (s *Server) handleAdminStartMyJourney(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	var body locations.StartFakeJourneyInput
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid fake journey payload")
		return
	}
	st, live, jumped, err := s.locations.StartFakeJourney(r.Context(), claims.UserID, body)
	if err != nil {
		if errors.Is(err, locations.ErrInvalid) {
			writeErr(w, http.StatusBadRequest, "choose two distinct places (50 m to 2,000 km) and a valid average speed (1–180 km/h, max 24h trip)")
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to start fake journey")
		return
	}
	s.bumpHistoryCacheVersion(r.Context(), claims.UserID)
	if live != nil {
		if jumped && s.bubbles != nil {
			_ = s.bubbles.SyncStatesSilent(r.Context(), claims.UserID, live.Latitude, live.Longitude)
		}
		s.publishLiveLocation(r.Context(), claims.UserID, live, nil)
	}
	writeJSON(w, http.StatusOK, st)
}

func (s *Server) handleAdminStopMyJourney(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	resumeReal := strings.EqualFold(strings.TrimSpace(r.URL.Query().Get("resume_real_gps")), "true") ||
		strings.TrimSpace(r.URL.Query().Get("resume_real_gps")) == "1"
	st, live, err := s.locations.CancelFakeJourney(r.Context(), claims.UserID, resumeReal)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to stop fake journey")
		return
	}
	s.bumpHistoryCacheVersion(r.Context(), claims.UserID)
	if live != nil {
		s.publishLiveLocation(r.Context(), claims.UserID, live, nil)
	}
	writeJSON(w, http.StatusOK, st)
}

