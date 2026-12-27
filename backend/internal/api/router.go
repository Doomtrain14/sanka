package api

import (
	"context"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"

	"github.com/Doomtrain14/sanka/backend/internal/auth"
	"github.com/Doomtrain14/sanka/backend/internal/billing"
	"github.com/Doomtrain14/sanka/backend/internal/bubbles"
	"github.com/Doomtrain14/sanka/backend/internal/chat"
	"github.com/Doomtrain14/sanka/backend/internal/devices"
	"github.com/Doomtrain14/sanka/backend/internal/groups"
	"github.com/Doomtrain14/sanka/backend/internal/inbox"
	"github.com/Doomtrain14/sanka/backend/internal/locations"
	"github.com/Doomtrain14/sanka/backend/internal/notify"
	"github.com/Doomtrain14/sanka/backend/internal/places"
	"github.com/Doomtrain14/sanka/backend/internal/privacy"
	"github.com/Doomtrain14/sanka/backend/internal/realtime"
	"github.com/Doomtrain14/sanka/backend/internal/routing"
	"github.com/Doomtrain14/sanka/backend/internal/version"
	"github.com/Doomtrain14/sanka/backend/internal/web"
	"github.com/go-chi/chi/v5"
	"github.com/go-chi/chi/v5/middleware"
	"github.com/go-chi/cors"
	"github.com/google/uuid"
	"github.com/redis/go-redis/v9"
)

type ServerOptions struct {
	RegistrationMode                 string
	LegalPrivacyURL                  string
	LegalTermsURL                    string
	SupportURL                       string
	SupportEmail                     string
	AppStoreURL                      string
	PlayStoreURL                     string
	AppleTeamID                      string
	AppleBundleID                    string
	AndroidPackageName               string
	AndroidAppSHA256CertFingerprints []string
}

type Server struct {
	auth      *auth.Service
	oauth     *auth.OAuthVerifier
	privacy   *privacy.Service
	groups    *groups.Service
	locations *locations.Service
	bubbles   *bubbles.Service
	devices   *devices.Service
	hub       *realtime.Hub
	notifier  *notify.Dispatcher
	inbox     *inbox.Service
	chat      *chat.Service
	routing   *routing.Service
	places    *places.Service
	billing   *billing.Service
	rdb       *redis.Client
	opts      ServerOptions
}

// SetOAuth attaches optional Apple / Google OIDC sign-in verification.
func (s *Server) SetOAuth(v *auth.OAuthVerifier) {
	s.oauth = v
}

// SetRouting enables travel times (optional).
func (s *Server) SetRouting(r *routing.Service) {
	s.routing = r
}

// SetPlaces enables forward place/address search (optional).
func (s *Server) SetPlaces(p *places.Service) {
	s.places = p
}

// SetBilling attaches optional Sanka Cloud subscription & tier enforcement.
func (s *Server) SetBilling(b *billing.Service) {
	s.billing = b
}

// SetRedis attaches Redis for distributed auth rate limiting.
func (s *Server) SetRedis(rdb *redis.Client) {
	s.rdb = rdb
}

// SetOptions sets cloud registration mode and legal page metadata.
func (s *Server) SetOptions(opts ServerOptions) {
	s.opts = opts
}

func NewServer(
	authSvc *auth.Service,
	privSvc *privacy.Service,
	grpSvc *groups.Service,
	locSvc *locations.Service,
	bubSvc *bubbles.Service,
	devSvc *devices.Service,
	hub *realtime.Hub,
	notifier *notify.Dispatcher,
	inboxSvc *inbox.Service,
	chatSvc *chat.Service,
) *Server {
	return &Server{
		auth:      authSvc,
		privacy:   privSvc,
		groups:    grpSvc,
		locations: locSvc,
		bubbles:   bubSvc,
		devices:   devSvc,
		hub:       hub,
		notifier:  notifier,
		inbox:     inboxSvc,
		chat:      chatSvc,
	}
}

func (s *Server) Router() http.Handler {
	r := chi.NewRouter()
	r.Use(middleware.RequestID)
	r.Use(middleware.RealIP)
	r.Use(middleware.Logger)
	r.Use(middleware.Recoverer)
	r.Use(cors.Handler(cors.Options{
		AllowedOrigins:   []string{"*"},
		AllowedMethods:   []string{"GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"},
		AllowedHeaders:   []string{"Accept", "Authorization", "Content-Type"},
		AllowCredentials: false,
		MaxAge:           300,
	}))

	r.Get("/healthz", func(w http.ResponseWriter, r *http.Request) {
		writeJSON(w, http.StatusOK, map[string]string{"status": "ok", "version": version.Version})
	})

	// Embedded public landing page, admin console, invite signup, legal pages & static assets
	web.RegisterRoutes(r, web.Options{
		SupportEmail:                     s.opts.SupportEmail,
		AppStoreURL:                      s.opts.AppStoreURL,
		PlayStoreURL:                     s.opts.PlayStoreURL,
		AppleTeamID:                      s.opts.AppleTeamID,
		AppleBundleID:                    s.opts.AppleBundleID,
		AndroidPackageName:               s.opts.AndroidPackageName,
		AndroidAppSHA256CertFingerprints: s.opts.AndroidAppSHA256CertFingerprints,
		LookupInvite: func(ctx context.Context, token string) web.InviteMeta {
			if s.auth == nil {
				return web.InviteMeta{}
			}
			preview, err := s.auth.PreviewInvite(ctx, token)
			if err != nil || preview == nil || !preview.Valid {
				return web.InviteMeta{}
			}
			return web.InviteMeta{
				Valid:     true,
				InvitedBy: preview.InvitedBy,
				Label:     preview.Label,
			}
		},
	})

	authLimiter := newRateLimiter(s.rdb, "auth", 30, time.Minute)

	r.Route("/api/v1", func(r chi.Router) {
		// Public endpoints
		r.Get("/system/status", s.handleSystemStatus)
		r.With(authLimiter.middleware).Post("/auth/bootstrap-admin", s.handleBootstrapAdmin)
		r.With(authLimiter.middleware).Post("/auth/register", s.handleRegisterOpen)
		r.With(authLimiter.middleware).Post("/auth/register-invite", s.handleRegisterInvite)
		r.With(authLimiter.middleware).Post("/auth/oauth", s.handleOAuthSignIn)
		r.With(authLimiter.middleware).Post("/auth/login", s.handleLogin)
		r.With(authLimiter.middleware).Post("/auth/refresh", s.handleRefresh)
		r.Post("/auth/logout", s.handleLogout)
		// Uses an installation credential and a pending query, never an account refresh token.
		r.Post("/location-refresh/check", s.handleLocationRefreshResponse)
		r.Post("/location-refresh/respond", s.handleLocationRefreshResponse)
		r.Get("/invites/{token}/preview", s.handlePreviewInvite)
		r.Get("/users/{userId}/avatar", s.handleGetUserAvatar)
		r.Post("/billing/apple/webhook", s.handleAppleWebhook)

		// Authenticated endpoints
		r.Group(func(r chi.Router) {
			r.Use(s.auth.AuthenticateMiddleware)

			r.Get("/me", s.handleGetMe)
			r.Delete("/me", s.handleDeleteMe)
			r.Get("/me/entitlements", s.handleGetEntitlements)
			r.Post("/billing/apple/verify", s.handleVerifyApplePurchase)
			r.Put("/billing/circle-pass/group", s.handleSetCircleGroup)
			r.Patch("/me/profile", s.handleUpdateProfile)
			r.Patch("/me/username", s.handleChangeUsernameOnce)
			r.Put("/me/avatar", s.handleUploadAvatar)
			r.Delete("/me/avatar", s.handleDeleteAvatar)
			r.Patch("/me/sharing", s.handleUpdateGlobalSharing)
			r.Put("/me/device", s.handleUpdateDevice)
			r.Put("/me/push-token", s.handleUpsertPushToken)
			r.Delete("/me/push-token", s.handleDeletePushToken)
			r.Put("/me/location-refresh", s.handleLocationRefreshRegistration)
			r.Delete("/me/location-refresh", s.handleLocationRefreshRegistration)
			r.Delete("/me/history", s.handleDeleteOwnHistory)
			r.Get("/me/group-invites", s.handleListIncomingGroupInvites)

			// Strictly Private Groups
			r.Post("/groups", s.handleCreateGroup)
			r.Get("/groups", s.handleListGroups)
			r.Get("/groups/{groupId}", s.handleGetGroup)
			r.Patch("/groups/{groupId}", s.handleUpdateGroup)
			r.Delete("/groups/{groupId}", s.handleDeleteGroup)
			r.Post("/groups/{groupId}/invites", s.handleInviteGroupMember)
			r.Patch("/groups/{groupId}/my-settings", s.handleUpdateMyGroupSharing)
			r.Delete("/groups/{groupId}/members/{userId}", s.handleRemoveGroupMember)
			r.Post("/groups/join-code", s.handleJoinGroupByCode)
			r.Post("/group-invites/{inviteId}/respond", s.handleRespondGroupInvite)

			// Locations & Activity Paths
			r.Post("/locations/batch", s.handleLocationBatch)
			r.Get("/groups/{groupId}/live", s.handleGroupLive)
			r.With(newRateLimiter(s.rdb, "location-refresh", 60, time.Minute).middleware).Post("/groups/{groupId}/refresh", s.handleRequestLocationRefresh)
			// A month of paths is a large JSON document; it shrinks several times over gzipped.
			r.With(middleware.Compress(5, "application/json")).Get("/groups/{groupId}/members/{userId}/history", s.handleMemberHistory)
			r.Get("/groups/{groupId}/members/{userId}/encounters", s.handleMemberEncounters)
			r.Post("/places/lookup", s.handleLookupPlaces)
			r.Get("/places/search", s.handleSearchPlaces)
			r.Get("/routes/eta", s.handleRouteETA)

			// Bubble Map Spaces (Geofences)
			r.Post("/bubbles", s.handleCreateBubble)
			r.Get("/bubbles", s.handleListBubbles)
			r.Patch("/bubbles/{bubbleId}", s.handleUpdateBubble)
			r.Delete("/bubbles/{bubbleId}", s.handleDeleteBubble)
			r.Put("/bubbles/{bubbleId}/subscription", s.handleUpsertBubbleSubscription)
			r.Get("/bubbles/events", s.handleListBubbleEvents)

			// Notification inbox (persisted so nothing is missed while offline)
			r.Get("/notifications", s.handleListNotifications)
			r.Post("/notifications/read", s.handleMarkNotificationsRead)
			r.Delete("/notifications", s.handleClearNotifications)
			r.Delete("/notifications/{notificationId}", s.handleDeleteNotification)

			// Direct and private group chat
			r.Get("/chats", s.handleListChats)
			r.Post("/chats", s.handleOpenChat)
			r.Get("/chats/contacts", s.handleListChatContacts)
			r.Get("/chats/{threadId}", s.handleGetChat)
			r.Delete("/chats/{threadId}", s.handleClearChat)
			r.Get("/chats/{threadId}/messages", s.handleListChatMessages)
			r.Post("/chats/{threadId}/messages", s.handleSendChatMessage)
			r.Put("/chats/{threadId}/messages/{messageId}/reaction", s.handleChatReaction)
			r.Delete("/chats/{threadId}/messages/{messageId}", s.handleDeleteChatMessage)
			r.Put("/chats/{threadId}/mute", s.handleMuteChat)
			r.Post("/chats/{threadId}/read", s.handleMarkChatRead)
			r.Post("/chats/{threadId}/typing", s.handleChatTyping)

			// Real-time WebSocket stream
			r.Get("/ws", s.handleWS)

			// Admin-only account, subscription, audit log & invite management (ZERO location/device access)
			r.Route("/admin", func(r chi.Router) {
				r.Use(auth.RequireAdminMiddleware)
				r.Get("/overview", s.handleAdminOverview)
				r.Get("/logs", s.handleAdminListLogs)
				r.Delete("/logs", s.handleAdminClearLogs)
				r.Get("/settings", s.handleAdminGetSettings)
				r.Patch("/settings", s.handleAdminUpdateSettings)
				r.Post("/invites", s.handleAdminCreateInvite)
				r.Get("/invites", s.handleAdminListInvites)
				r.Delete("/invites", s.handleAdminClearInvites)
				r.Delete("/invites/{inviteId}", s.handleAdminDeleteInvite)
				r.Post("/invites/{inviteId}/revoke", s.handleAdminRevokeInvite)
				r.Get("/users", s.handleAdminListUsers)
				r.Post("/users", s.handleAdminCreateUser)
				r.Patch("/users/{userId}", s.handleAdminSetUserActive)
				r.Post("/users/{userId}/password", s.handleAdminResetUserPassword)
				r.Post("/users/{userId}/subscription", s.handleAdminSetUserSubscription)
				r.Delete("/users/{userId}", s.handleAdminDeleteUser)
				r.Get("/my-location", s.handleAdminGetMyLocation)
				r.Put("/my-location", s.handleAdminSetMyLocation)
				r.Delete("/my-location", s.handleAdminDeleteMyLocation)
			})
		})
	})

	return r
}

func (s *Server) registrationMode() string {
	if s.opts.RegistrationMode == "open" {
		return "open"
	}
	return "invite_only"
}

type runtimeServerConfig struct {
	RegistrationMode      string `json:"registration_mode"`
	AllowPasswordSignup   bool   `json:"allow_password_signup"`
	AllowUsernameChange   bool   `json:"allow_username_change"`
	AuditLogRetentionDays int    `json:"audit_log_retention_days"`
	SupportEmail          string `json:"support_email"`
	FreeHistoryDays       int    `json:"free_history_days"`
	ProHistoryDays        int    `json:"pro_history_days"`
	FreeMaxGroups         int    `json:"free_max_groups"`
	FreeMaxBubbles        int    `json:"free_max_bubbles"`
	CircleMaxMembers      int    `json:"circle_max_members"`
}

func (s *Server) loadRuntimeConfig(r *http.Request) runtimeServerConfig {
	regMode := s.registrationMode()
	// Sanka Cloud (open registration) disables username/password signup by default so cloud users
	// sign in with Apple or Google, while admins can still toggle it live in /admin.
	cfg := runtimeServerConfig{
		RegistrationMode:      regMode,
		AllowPasswordSignup:   regMode != "open",
		AllowUsernameChange:   true,
		AuditLogRetentionDays: 30,
		SupportEmail:          s.opts.SupportEmail,
		FreeHistoryDays:       3,
		ProHistoryDays:        30,
		FreeMaxGroups:         2,
		FreeMaxBubbles:        2,
		CircleMaxMembers:      6,
	}
	if s.billing != nil {
		b := s.billing.Settings()
		cfg.FreeHistoryDays = b.FreeHistoryDays
		cfg.ProHistoryDays = b.ProHistoryDays
		cfg.FreeMaxGroups = b.FreeMaxGroups
		cfg.FreeMaxBubbles = b.FreeMaxBubbles
		cfg.CircleMaxMembers = b.CircleMaxMembers
	}
	saved, err := s.auth.GetAllServerSettings(r.Context())
	if err != nil {
		return cfg
	}
	if v := strings.TrimSpace(saved["registration_mode"]); v == "open" || v == "invite_only" {
		cfg.RegistrationMode = v
		if _, explicit := saved["allow_password_signup"]; !explicit {
			cfg.AllowPasswordSignup = v != "open"
		}
	}
	if v, ok := saved["allow_password_signup"]; ok {
		cfg.AllowPasswordSignup = strings.EqualFold(strings.TrimSpace(v), "true")
	}
	if v, ok := saved["allow_username_change"]; ok {
		cfg.AllowUsernameChange = strings.EqualFold(strings.TrimSpace(v), "true")
	}
	if v, ok := saved["audit_log_retention_days"]; ok {
		if n, err := strconv.Atoi(strings.TrimSpace(v)); err == nil && n >= 0 {
			cfg.AuditLogRetentionDays = n
		}
	}
	if v := strings.TrimSpace(saved["support_email"]); v != "" {
		cfg.SupportEmail = v
	}
	if v, ok := saved["free_history_days"]; ok {
		if n, err := strconv.Atoi(strings.TrimSpace(v)); err == nil && n >= 1 {
			cfg.FreeHistoryDays = n
		}
	}
	if v, ok := saved["pro_history_days"]; ok {
		if n, err := strconv.Atoi(strings.TrimSpace(v)); err == nil && n >= 1 {
			cfg.ProHistoryDays = n
		}
	}
	if v, ok := saved["free_max_groups"]; ok {
		if n, err := strconv.Atoi(strings.TrimSpace(v)); err == nil && n >= 1 {
			cfg.FreeMaxGroups = n
		}
	}
	if v, ok := saved["free_max_bubbles"]; ok {
		if n, err := strconv.Atoi(strings.TrimSpace(v)); err == nil && n >= 1 {
			cfg.FreeMaxBubbles = n
		}
	}
	if v, ok := saved["circle_max_members"]; ok {
		if n, err := strconv.Atoi(strings.TrimSpace(v)); err == nil && n >= 2 {
			cfg.CircleMaxMembers = n
		}
	}
	return cfg
}

func (s *Server) handleSystemStatus(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")
	initialized, err := s.auth.IsInitialized(r.Context())
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to query system status")
		return
	}
	rcfg := s.loadRuntimeConfig(r)
	billingEnabled := s.billing != nil && s.billing.Enabled()
	oauthProviders := []string{}
	googleClientID := ""
	if s.oauth != nil {
		oauthProviders = s.oauth.EnabledProviders()
		googleClientID = s.oauth.GoogleWebClientID()
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"initialized":             initialized,
		"version":                 version.Version,
		"registration_mode":       rcfg.RegistrationMode,
		"password_signup_enabled": rcfg.AllowPasswordSignup,
		"billing_enabled":         billingEnabled,
		"oauth_providers":         oauthProviders,
		"google_client_id":        googleClientID,
		"privacy_url":             s.opts.LegalPrivacyURL,
		"terms_url":               s.opts.LegalTermsURL,
		"support_url":             s.opts.SupportURL,
	})
}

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
			BillingEnabled:   false,
			Tier:             billing.TierUnlimited,
			IsPro:            true,
			HistoryDays:      30,
			MaxGroups:        0,
			MaxBubbles:       0,
			CircleMaxMembers: 6,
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
		"free_history_days":  rcfg.FreeHistoryDays,
		"pro_history_days":   rcfg.ProHistoryDays,
		"free_max_groups":    rcfg.FreeMaxGroups,
		"free_max_bubbles":   rcfg.FreeMaxBubbles,
		"circle_max_members": rcfg.CircleMaxMembers,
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
		ProHistoryDays        *int    `json:"pro_history_days"`
		FreeMaxGroups         *int    `json:"free_max_groups"`
		FreeMaxBubbles        *int    `json:"free_max_bubbles"`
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
		!saveIntSetting("pro_history_days", body.ProHistoryDays, 1, 365) ||
		!saveIntSetting("free_max_groups", body.FreeMaxGroups, 1, 100) ||
		!saveIntSetting("free_max_bubbles", body.FreeMaxBubbles, 1, 100) ||
		!saveIntSetting("circle_max_members", body.CircleMaxMembers, 2, 50) {
		return
	}
	if s.billing != nil {
		s.billing.UpdateLimits(body.FreeHistoryDays, body.ProHistoryDays, body.FreeMaxGroups, body.FreeMaxBubbles, body.CircleMaxMembers)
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

func (s *Server) handleCreateGroup(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	if s.billing != nil {
		if err := s.billing.CanCreateGroup(r.Context(), claims.UserID); err != nil {
			if errors.Is(err, billing.ErrUpgradeRequired) {
				writeJSON(w, http.StatusPaymentRequired, map[string]string{
					"error": err.Error(),
					"code":  "upgrade_required",
				})
				return
			}
			writeErr(w, http.StatusInternalServerError, "failed to verify subscription limits")
			return
		}
	}
	var body struct {
		Name        string `json:"name"`
		Icon        string `json:"icon"`
		AccentColor string `json:"accent_color"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	g, err := s.groups.Create(r.Context(), claims.UserID, body.Name, body.Icon, body.AccentColor)
	if err != nil {
		if errors.Is(err, groups.ErrInvalidInput) {
			writeErr(w, http.StatusBadRequest, err.Error())
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to create group")
		return
	}
	writeJSON(w, http.StatusCreated, g)
}

func (s *Server) handleListGroups(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	list, err := s.groups.ListForUser(r.Context(), claims.UserID)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to list groups")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"groups": list})
}

func (s *Server) handleGetGroup(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	gid, err := uuid.Parse(chi.URLParam(r, "groupId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid group id")
		return
	}
	detail, err := s.groups.GetForMember(r.Context(), claims.UserID, gid)
	if err != nil {
		if errors.Is(err, groups.ErrNotFound) {
			writeErr(w, http.StatusNotFound, "group not found")
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to load group")
		return
	}
	writeJSON(w, http.StatusOK, detail)
}

func (s *Server) handleUpdateGroup(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	gid, err := uuid.Parse(chi.URLParam(r, "groupId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid group id")
		return
	}
	var body struct {
		Name        *string `json:"name"`
		Icon        *string `json:"icon"`
		AccentColor *string `json:"accent_color"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	detail, err := s.groups.Update(r.Context(), claims.UserID, gid, body.Name, body.Icon, body.AccentColor)
	if err != nil {
		switch {
		case errors.Is(err, groups.ErrNotFound):
			writeErr(w, http.StatusNotFound, "group not found")
		case errors.Is(err, groups.ErrForbidden):
			writeErr(w, http.StatusForbidden, "insufficient group permissions")
		case errors.Is(err, groups.ErrInvalidInput):
			writeErr(w, http.StatusBadRequest, err.Error())
		default:
			writeErr(w, http.StatusInternalServerError, "failed to update group")
		}
		return
	}
	writeJSON(w, http.StatusOK, detail)
}

func (s *Server) handleDeleteGroup(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	gid, err := uuid.Parse(chi.URLParam(r, "groupId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid group id")
		return
	}
	if err := s.groups.Delete(r.Context(), claims.UserID, gid); err != nil {
		switch {
		case errors.Is(err, groups.ErrNotFound):
			writeErr(w, http.StatusNotFound, "group not found")
		case errors.Is(err, groups.ErrForbidden):
			writeErr(w, http.StatusForbidden, "only the group owner can delete this group")
		default:
			writeErr(w, http.StatusInternalServerError, "failed to delete group")
		}
		return
	}
	writeJSON(w, http.StatusOK, map[string]string{"status": "deleted"})
}

func (s *Server) handleInviteGroupMember(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	gid, err := uuid.Parse(chi.URLParam(r, "groupId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid group id")
		return
	}
	var body struct {
		Username string `json:"username"`
		TTLHours int    `json:"ttl_hours"`
		MaxUses  int    `json:"max_uses"`
	}
	_ = decodeJSON(r, &body)
	inv, err := s.groups.InviteMember(r.Context(), claims.UserID, gid, body.Username, body.TTLHours, body.MaxUses)
	if err != nil {
		switch {
		case errors.Is(err, groups.ErrNotFound):
			writeErr(w, http.StatusNotFound, err.Error())
		case errors.Is(err, groups.ErrForbidden):
			writeErr(w, http.StatusForbidden, "insufficient group permissions")
		case errors.Is(err, groups.ErrAlreadyIn):
			writeErr(w, http.StatusConflict, err.Error())
		default:
			writeErr(w, http.StatusInternalServerError, "failed to create group invite")
		}
		return
	}
	if inv.TargetUserID != uuid.Nil {
		s.notifyGroupInvite(r.Context(), claims.UserID, inv)
	}
	writeJSON(w, http.StatusCreated, inv)
}

func (s *Server) handleListIncomingGroupInvites(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	invites, err := s.groups.ListIncomingInvites(r.Context(), claims.UserID)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to list invitations")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"invites": invites})
}

func (s *Server) handleRespondGroupInvite(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	invID, err := uuid.Parse(chi.URLParam(r, "inviteId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid invite id")
		return
	}
	var body struct {
		Accept         bool  `json:"accept"`
		SharingEnabled *bool `json:"sharing_enabled"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	initialSharing := true
	if body.SharingEnabled != nil {
		initialSharing = *body.SharingEnabled
	}
	detail, err := s.groups.RespondToInvite(r.Context(), claims.UserID, invID, body.Accept, initialSharing)
	if err != nil {
		if errors.Is(err, groups.ErrNotFound) {
			writeErr(w, http.StatusNotFound, "invitation not found or expired")
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to respond to invitation")
		return
	}
	status := "declined"
	if body.Accept {
		status = "accepted"
	}
	_ = s.inbox.ResolveGroupInvite(r.Context(), claims.UserID, invID, status)
	if body.Accept && detail != nil {
		s.notifyMemberJoined(r.Context(), claims.UserID, detail)
	}
	if !body.Accept {
		writeJSON(w, http.StatusOK, map[string]string{"status": "declined"})
		return
	}
	writeJSON(w, http.StatusOK, detail)
}

func (s *Server) handleJoinGroupByCode(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	var body struct {
		JoinCode       string `json:"join_code"`
		SharingEnabled *bool  `json:"sharing_enabled"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	initialSharing := true
	if body.SharingEnabled != nil {
		initialSharing = *body.SharingEnabled
	}
	detail, joined, err := s.groups.JoinByCode(r.Context(), claims.UserID, body.JoinCode, initialSharing)
	if err != nil {
		var codeErr *groups.CodeError
		if errors.As(err, &codeErr) {
			writeErr(w, codeErr.Status, codeErr.Message)
			return
		}
		if errors.Is(err, groups.ErrInvalidCode) {
			writeErr(w, http.StatusForbidden, err.Error())
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to join group")
		return
	}
	if joined {
		s.notifyMemberJoined(r.Context(), claims.UserID, detail)
	}
	writeJSON(w, http.StatusOK, detail)
}

func (s *Server) handleUpdateMyGroupSharing(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	gid, err := uuid.Parse(chi.URLParam(r, "groupId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid group id")
		return
	}
	var body struct {
		SharingEnabled bool `json:"sharing_enabled"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	if err := s.groups.UpdateMySharing(r.Context(), claims.UserID, gid, body.SharingEnabled); err != nil {
		if errors.Is(err, groups.ErrNotFound) {
			writeErr(w, http.StatusNotFound, "group membership not found")
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to update group sharing")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"group_id": gid, "sharing_enabled": body.SharingEnabled})
}

func (s *Server) handleRemoveGroupMember(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	gid, err := uuid.Parse(chi.URLParam(r, "groupId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid group id")
		return
	}
	targetID, err := uuid.Parse(chi.URLParam(r, "userId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid user id")
		return
	}
	var before *groups.GroupDetail
	if targetID != claims.UserID {
		before, _ = s.groups.GetForMember(r.Context(), claims.UserID, gid)
	}
	if err := s.groups.RemoveMember(r.Context(), claims.UserID, gid, targetID); err != nil {
		switch {
		case errors.Is(err, groups.ErrNotFound):
			writeErr(w, http.StatusNotFound, "membership not found")
		case errors.Is(err, groups.ErrForbidden):
			writeErr(w, http.StatusForbidden, "not allowed to remove this member")
		default:
			writeErr(w, http.StatusInternalServerError, "failed to remove member")
		}
		return
	}
	if before != nil {
		s.notifyRemovedFromGroup(r.Context(), claims.UserID, targetID, before)
	}
	writeJSON(w, http.StatusOK, map[string]string{"status": "removed"})
}

func (s *Server) handleLocationBatch(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	var body struct {
		Points []locations.PointInput `json:"points"`
		Device *DeviceStatusInput     `json:"device"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid location batch payload")
		return
	}

	var savedDevice *devices.DeviceStatus
	if body.Device != nil {
		if d, err := s.devices.UpsertDeviceStatus(r.Context(), claims.UserID, body.Device.ToStatus()); err == nil {
			savedDevice = d
		}
	}

	// If this admin has an active fake location, drop incoming real GPS coordinates and emit a
	// fresh synthetic check-in at the fake spot instead so real GPS never leaks to other members.
	if fake, fErr := s.locations.ActiveFakeLocation(r.Context(), claims.UserID); fErr == nil && fake != nil {
		latest, histWrote, err := s.locations.RefreshFakeLocation(r.Context(), claims.UserID, fake, true)
		if err != nil {
			writeErr(w, http.StatusInternalServerError, "failed to ingest locations")
			return
		}
		if histWrote {
			s.bumpHistoryCacheVersion(r.Context(), claims.UserID)
		}
		if latest != nil {
			s.publishLiveLocation(r.Context(), claims.UserID, latest, savedDevice)
		}
		writeJSON(w, http.StatusOK, map[string]any{
			"accepted":         len(body.Points),
			"bubbles_notified": 0,
		})
		return
	}

	latest, accepted, err := s.locations.IngestBatch(r.Context(), claims.UserID, body.Points)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to ingest locations")
		return
	}
	if accepted > 0 {
		s.bumpHistoryCacheVersion(r.Context(), claims.UserID)
	}

	triggeredCount := 0
	if latest != nil {
		s.publishLiveLocation(r.Context(), claims.UserID, latest, savedDevice)

		alerts, err := s.bubbles.EvaluateLocationUpdate(
			r.Context(), claims.UserID, latest.Latitude, latest.Longitude, latest.AccuracyM, latest.RecordedAt,
		)
		if err == nil && len(alerts) > 0 {
			triggeredCount = len(alerts)
			for _, al := range alerts {
				s.hub.Publish(r.Context(), al.RecipientIDs, "bubble.triggered", al)
				verb := "arrived at"
				if al.EventType == "exit" {
					verb = "left"
				}
				s.recordBubbleAlert(r.Context(), al, verb)
				s.notifier.SendToUsers(r.Context(), al.RecipientIDs, notify.PushMessage{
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

	writeJSON(w, http.StatusOK, map[string]any{
		"accepted":         accepted,
		"bubbles_notified": triggeredCount,
	})
}

func (s *Server) handleGroupLive(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	gid, err := uuid.Parse(chi.URLParam(r, "groupId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid group id")
		return
	}
	members, err := s.locations.GetGroupLive(r.Context(), claims.UserID, gid)
	if err != nil {
		if errors.Is(err, locations.ErrForbidden) {
			writeErr(w, http.StatusForbidden, "not a member of this private group")
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to load live group locations")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"group_id": gid, "members": members, "supports_location_refresh": true})
}

// handleLookupPlaces names up to 40 points (public map data only: nothing about any member).
func (s *Server) handleLookupPlaces(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Points []struct {
			Lat float64 `json:"lat"`
			Lng float64 `json:"lng"`
		} `json:"points"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request body")
		return
	}
	if len(body.Points) > locations.MaxPlaceLookups {
		writeErr(w, http.StatusBadRequest, fmt.Sprintf("at most %d points per request", locations.MaxPlaceLookups))
		return
	}
	coords := make([]places.LatLng, 0, len(body.Points))
	for _, p := range body.Points {
		if p.Lat < -90 || p.Lat > 90 || p.Lng < -180 || p.Lng > 180 {
			writeErr(w, http.StatusBadRequest, "invalid coordinates")
			return
		}
		coords = append(coords, places.LatLng{Lat: p.Lat, Lng: p.Lng})
	}
	found, pending := s.locations.LookupPlaces(r.Context(), coords)
	writeJSON(w, http.StatusOK, map[string]any{"places": found, "pending": pending})
}

// handleSearchPlaces forward-geocodes a place name or address (public map data only).
func (s *Server) handleSearchPlaces(w http.ResponseWriter, r *http.Request) {
	q := strings.TrimSpace(r.URL.Query().Get("q"))
	if len([]rune(q)) < 2 || s.places == nil || !s.places.Enabled() {
		writeJSON(w, http.StatusOK, map[string]any{"results": []places.SearchResult{}})
		return
	}
	var biasLat, biasLng float64
	hasBias := false
	if latStr, lngStr := strings.TrimSpace(r.URL.Query().Get("lat")), strings.TrimSpace(r.URL.Query().Get("lng")); latStr != "" && lngStr != "" {
		if la, err1 := strconv.ParseFloat(latStr, 64); err1 == nil && la >= -90 && la <= 90 {
			if ln, err2 := strconv.ParseFloat(lngStr, 64); err2 == nil && ln >= -180 && ln <= 180 {
				biasLat, biasLng, hasBias = la, ln, true
			}
		}
	}
	limit := 6
	if raw := strings.TrimSpace(r.URL.Query().Get("limit")); raw != "" {
		if n, err := strconv.Atoi(raw); err == nil && n >= 1 && n <= 10 {
			limit = n
		}
	}
	results, err := s.places.Search(r.Context(), q, biasLat, biasLng, hasBias, limit)
	if err != nil && len(results) == 0 {
		writeJSON(w, http.StatusOK, map[string]any{"results": []places.SearchResult{}})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"results": results})
}

func (s *Server) handleMemberHistory(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	gid, err := uuid.Parse(chi.URLParam(r, "groupId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid group id")
		return
	}
	subjectID, err := uuid.Parse(chi.URLParam(r, "userId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid user id")
		return
	}

	var from, to time.Time
	if f := r.URL.Query().Get("from"); f != "" {
		parsed, err := time.Parse(time.RFC3339, f)
		if err != nil {
			writeErr(w, http.StatusBadRequest, "invalid from parameter (RFC3339)")
			return
		}
		from = parsed
	}
	if t := r.URL.Query().Get("to"); t != "" {
		parsed, err := time.Parse(time.RFC3339, t)
		if err != nil {
			writeErr(w, http.StatusBadRequest, "invalid to parameter (RFC3339)")
			return
		}
		to = parsed
	}

	var hist *locations.MemberHistoryResponse
	historyDays := 0
	if s.billing != nil && s.billing.Enabled() {
		ent, entErr := s.billing.GetEntitlements(r.Context(), claims.UserID)
		if entErr != nil {
			writeErr(w, http.StatusInternalServerError, "failed to check subscription entitlements")
			return
		}
		historyDays = ent.HistoryDays
	}

	// Serve unchanged 30-day histories from Redis (invalidated immediately when subject ingests new points)
	// and honor HTTP ETag / If-None-Match so mobile clients avoid re-downloading unchanged journeys.
	cacheKey := ""
	if s.rdb != nil && claims.UserID != uuid.Nil {
		ver, _ := s.rdb.Get(r.Context(), "sanka:histver:"+subjectID.String()).Result()
		cacheKey = fmt.Sprintf("sanka:hist:%s:%s:%d:%s", gid.String(), subjectID.String(), historyDays, ver)
		if cachedBytes, cErr := s.rdb.Get(r.Context(), cacheKey).Bytes(); cErr == nil && len(cachedBytes) > 0 {
			// Verify viewer still has privacy access before serving cached payload.
			canView := claims.UserID == subjectID
			if !canView {
				canView, _ = s.privacy.CanViewUserTelemetry(r.Context(), claims.UserID, subjectID, &gid)
			}
			if canView {
				writeCachedRawJSON(w, r, cachedBytes)
				return
			}
		}
	}

	if historyDays > 0 {
		hist, err = s.locations.GetMemberHistoryForDays(r.Context(), claims.UserID, gid, subjectID, from, to, historyDays)
	} else {
		hist, err = s.locations.GetMemberHistory(r.Context(), claims.UserID, gid, subjectID, from, to)
	}
	if err != nil {
		if errors.Is(err, locations.ErrForbidden) {
			writeErr(w, http.StatusForbidden, "location history is private or sharing is paused")
			return
		}
		writeErr(w, http.StatusInternalServerError, "failed to load location history")
		return
	}
	encoded, err := json.Marshal(hist)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to encode location history")
		return
	}
	if cacheKey != "" && s.rdb != nil && !hist.PlacesPending {
		_ = s.rdb.Set(r.Context(), cacheKey, encoded, 30*time.Second).Err()
	}
	writeCachedRawJSON(w, r, encoded)
}

// handleMemberEncounters says how often the caller and a member were together, or nearly.
func (s *Server) handleMemberEncounters(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	gid, err := uuid.Parse(chi.URLParam(r, "groupId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid group id")
		return
	}
	subjectID, err := uuid.Parse(chi.URLParam(r, "userId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid user id")
		return
	}
	stats, err := s.locations.GetEncounters(r.Context(), claims.UserID, gid, subjectID)
	if err != nil {
		switch {
		case errors.Is(err, locations.ErrInvalid):
			writeErr(w, http.StatusBadRequest, "pick someone other than yourself")
		case errors.Is(err, locations.ErrForbidden):
			writeErr(w, http.StatusForbidden, "location history is private or sharing is paused")
		default:
			writeErr(w, http.StatusInternalServerError, "failed to compare histories")
		}
		return
	}
	writeCachedJSON(w, r, stats)
}

// handleRouteETA estimates the drive between two points (?from=lat,lng&to=lat,lng). Only the
// two points reach the router; nothing says whose they are.
func (s *Server) handleRouteETA(w http.ResponseWriter, r *http.Request) {
	parse := func(v string) (float64, float64, bool) {
		parts := strings.Split(v, ",")
		if len(parts) != 2 {
			return 0, 0, false
		}
		lat, err1 := strconv.ParseFloat(strings.TrimSpace(parts[0]), 64)
		lng, err2 := strconv.ParseFloat(strings.TrimSpace(parts[1]), 64)
		if err1 != nil || err2 != nil || lat < -90 || lat > 90 || lng < -180 || lng > 180 {
			return 0, 0, false
		}
		return lat, lng, true
	}
	fromLat, fromLng, ok1 := parse(r.URL.Query().Get("from"))
	toLat, toLng, ok2 := parse(r.URL.Query().Get("to"))
	if !ok1 || !ok2 {
		writeErr(w, http.StatusBadRequest, "from and to must be lat,lng")
		return
	}
	eta, err := s.routing.Drive(r.Context(), fromLat, fromLng, toLat, toLng)
	if err != nil {
		switch {
		case errors.Is(err, routing.ErrDisabled):
			writeErr(w, http.StatusNotImplemented, "travel times are turned off on this server")
		case errors.Is(err, routing.ErrNoRoute):
			writeErr(w, http.StatusNotFound, "no route between these points")
		default:
			writeErr(w, http.StatusBadGateway, "the router is unavailable")
		}
		return
	}
	writeJSON(w, http.StatusOK, eta)
}

func (s *Server) handleCreateBubble(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	if s.billing != nil {
		if err := s.billing.CanCreateBubble(r.Context(), claims.UserID); err != nil {
			if errors.Is(err, billing.ErrUpgradeRequired) {
				writeJSON(w, http.StatusPaymentRequired, map[string]string{
					"error": err.Error(),
					"code":  "upgrade_required",
				})
				return
			}
			writeErr(w, http.StatusInternalServerError, "failed to verify subscription limits")
			return
		}
	}
	var body bubbles.CreateBubbleInput
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid bubble payload")
		return
	}
	b, err := s.bubbles.Create(r.Context(), claims.UserID, body)
	if err != nil {
		switch {
		case errors.Is(err, bubbles.ErrInvalidInput):
			writeErr(w, http.StatusBadRequest, err.Error())
		case errors.Is(err, bubbles.ErrForbidden):
			writeErr(w, http.StatusForbidden, "not allowed to create bubble in this group")
		default:
			writeErr(w, http.StatusInternalServerError, "failed to create bubble")
		}
		return
	}
	s.notifyBubblesUpdated(r, claims.UserID, b.GroupID)
	writeJSON(w, http.StatusCreated, b)
}

func (s *Server) handleListBubbles(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	list, err := s.bubbles.ListForUser(r.Context(), claims.UserID)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to list bubbles")
		return
	}
	writeCachedJSON(w, r, map[string]any{"bubbles": list})
}

func (s *Server) handleUpdateBubble(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	bid, err := uuid.Parse(chi.URLParam(r, "bubbleId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid bubble id")
		return
	}
	var body bubbles.UpdateBubbleInput
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid update payload")
		return
	}
	b, err := s.bubbles.Update(r.Context(), claims.UserID, bid, body)
	if err != nil {
		switch {
		case errors.Is(err, bubbles.ErrNotFound):
			writeErr(w, http.StatusNotFound, "bubble not found")
		case errors.Is(err, bubbles.ErrForbidden):
			writeErr(w, http.StatusForbidden, "not allowed to edit this bubble")
		case errors.Is(err, bubbles.ErrInvalidInput):
			writeErr(w, http.StatusBadRequest, err.Error())
		default:
			writeErr(w, http.StatusInternalServerError, "failed to update bubble")
		}
		return
	}
	s.notifyBubblesUpdated(r, claims.UserID, b.GroupID)
	writeJSON(w, http.StatusOK, b)
}

func (s *Server) handleDeleteBubble(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	bid, err := uuid.Parse(chi.URLParam(r, "bubbleId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid bubble id")
		return
	}
	if err := s.bubbles.Delete(r.Context(), claims.UserID, bid); err != nil {
		switch {
		case errors.Is(err, bubbles.ErrNotFound):
			writeErr(w, http.StatusNotFound, "bubble not found")
		case errors.Is(err, bubbles.ErrForbidden):
			writeErr(w, http.StatusForbidden, "not allowed to delete this bubble")
		default:
			writeErr(w, http.StatusInternalServerError, "failed to delete bubble")
		}
		return
	}
	s.notifyBubblesUpdated(r, claims.UserID, nil)
	writeJSON(w, http.StatusOK, map[string]string{"status": "deleted"})
}

func (s *Server) notifyBubblesUpdated(r *http.Request, actorID uuid.UUID, groupID *uuid.UUID) {
	if s.hub == nil {
		return
	}
	seen := map[uuid.UUID]struct{}{actorID: {}}
	if groupID != nil && s.groups != nil {
		if detail, err := s.groups.GetForMember(r.Context(), actorID, *groupID); err == nil {
			for _, m := range detail.Members {
				seen[m.UserID] = struct{}{}
			}
		}
	} else if s.privacy != nil {
		if viewers, err := s.privacy.EligibleViewersForSubject(r.Context(), actorID); err == nil {
			for vid := range viewers {
				seen[vid] = struct{}{}
			}
		}
	}
	ids := make([]uuid.UUID, 0, len(seen))
	for id := range seen {
		ids = append(ids, id)
	}
	s.hub.Publish(r.Context(), ids, "bubbles.updated", map[string]any{"actor_id": actorID})
}

func (s *Server) bumpHistoryCacheVersion(ctx context.Context, userID uuid.UUID) {
	if s.rdb == nil {
		return
	}
	_ = s.rdb.Incr(ctx, "sanka:histver:"+userID.String()).Err()
}

func writeCachedJSON(w http.ResponseWriter, r *http.Request, payload any) {
	encoded, err := json.Marshal(payload)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to encode response")
		return
	}
	writeCachedRawJSON(w, r, encoded)
}

func writeCachedRawJSON(w http.ResponseWriter, r *http.Request, encoded []byte) {
	sum := sha256.Sum256(encoded)
	etag := `W/"` + hex.EncodeToString(sum[:8]) + `"`
	w.Header().Set("ETag", etag)
	w.Header().Set("Cache-Control", "private, max-age=0, must-revalidate")
	if r.Header.Get("If-None-Match") == etag {
		w.WriteHeader(http.StatusNotModified)
		return
	}
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(http.StatusOK)
	_, _ = w.Write(encoded)
}

func (s *Server) handleUpsertBubbleSubscription(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	bid, err := uuid.Parse(chi.URLParam(r, "bubbleId"))
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid bubble id")
		return
	}
	var body struct {
		NotifyOnEnter bool `json:"notify_on_enter"`
		NotifyOnExit  bool `json:"notify_on_exit"`
		Muted         bool `json:"muted"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid subscription payload")
		return
	}
	if err := s.bubbles.UpsertSubscription(r.Context(), claims.UserID, bid, body.NotifyOnEnter, body.NotifyOnExit, body.Muted); err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to save bubble preference")
		return
	}
	writeJSON(w, http.StatusOK, map[string]string{"status": "saved"})
}

func (s *Server) handleListBubbleEvents(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	limit := 50
	if raw := r.URL.Query().Get("limit"); raw != "" {
		if n, err := strconv.Atoi(raw); err == nil {
			limit = n
		}
	}
	events, err := s.bubbles.ListEventsForUser(r.Context(), claims.UserID, limit)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "failed to load bubble events")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"events": events})
}

func (s *Server) handleWS(w http.ResponseWriter, r *http.Request) {
	claims, _ := auth.ClaimsFromContext(r.Context())
	s.hub.HandleWebSocket(w, r, claims.UserID)
}

func decodeJSON(r *http.Request, dst any) error {
	dec := json.NewDecoder(http.MaxBytesReader(nil, r.Body, 2<<20))
	return dec.Decode(dst)
}

func writeJSON(w http.ResponseWriter, status int, payload any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(payload)
}

func writeErr(w http.ResponseWriter, status int, message string) {
	writeJSON(w, status, map[string]string{"error": message})
}
