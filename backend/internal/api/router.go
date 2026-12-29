package api

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"net/http"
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
	"github.com/Doomtrain14/sanka/backend/internal/safety"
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
	safety    *safety.Service
	rdb       *redis.Client
	opts      ServerOptions
}

// SetOAuth attaches optional Apple / Google OIDC sign-in verification.
func (s *Server) SetOAuth(v *auth.OAuthVerifier) {
	s.oauth = v
}

// SetRouting enables travel times and road-following routes (optional).
func (s *Server) SetRouting(r *routing.Service) {
	s.routing = r
	if r != nil && s.locations != nil {
		s.locations.SetRouteProvider(r)
	}
}

// SetPlaces enables forward place/address search (optional).
func (s *Server) SetPlaces(p *places.Service) {
	s.places = p
}

// SetBilling attaches optional Sanka Cloud subscription & tier enforcement.
func (s *Server) SetBilling(b *billing.Service) {
	s.billing = b
}

// SetSafety attaches safety alerts (Low-Battery, Inactivity, High-Speed, SOS, Driving Reports).
func (s *Server) SetSafety(sf *safety.Service) {
	s.safety = sf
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
		r.Post("/billing/google/webhook", s.handleGoogleWebhook)

		// Authenticated endpoints
		r.Group(func(r chi.Router) {
			r.Use(s.auth.AuthenticateMiddleware)

			r.Get("/me", s.handleGetMe)
			r.Delete("/me", s.handleDeleteMe)
			r.Get("/me/entitlements", s.handleGetEntitlements)
			r.Get("/me/safety-alerts", s.handleGetSafetyAlertPrefs)
			r.Put("/me/safety-alerts", s.handleUpdateSafetyAlertPrefs)
			r.Post("/sos", s.handleTriggerSOS)
			r.Post("/billing/apple/verify", s.handleVerifyApplePurchase)
			r.Post("/billing/google/verify", s.handleVerifyGooglePurchase)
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
			r.Get("/groups/{groupId}/members/{userId}/driving-summary", s.handleMemberDrivingSummary)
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
				// DEBUGGING / TESTING ONLY: Fake location and fake journey endpoints are kept
				// server-side for debugging, QA testing, Web Admin, and backward compatibility
				// with earlier debug app builds (<= v0.1.71). Removed from consumer mobile apps.
				r.Get("/my-location", s.handleAdminGetMyLocation)
				r.Put("/my-location", s.handleAdminSetMyLocation)
				r.Delete("/my-location", s.handleAdminDeleteMyLocation)
				r.Get("/my-journey", s.handleAdminGetMyJourney)
				r.Post("/my-journey/preview", s.handleAdminPreviewMyJourney)
				r.Post("/my-journey", s.handleAdminStartMyJourney)
				r.Delete("/my-journey", s.handleAdminStopMyJourney)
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
	FreeFriendHistoryDays int    `json:"free_friend_history_days"`
	PlusHistoryDays       int    `json:"plus_history_days"`
	ProHistoryDays        int    `json:"pro_history_days"`
	FreeMaxGroups         int    `json:"free_max_groups"`
	FreeMaxBubbles        int    `json:"free_max_bubbles"`
	PlusMaxBubbles        int    `json:"plus_max_bubbles"`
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
		FreeHistoryDays:       2,
		FreeFriendHistoryDays: 1,
		PlusHistoryDays:       30,
		ProHistoryDays:        90,
		FreeMaxGroups:         1,
		FreeMaxBubbles:        1,
		PlusMaxBubbles:        5,
		CircleMaxMembers:      10,
	}
	if s.billing != nil {
		b := s.billing.Settings()
		cfg.FreeHistoryDays = b.FreeHistoryDays
		cfg.FreeFriendHistoryDays = b.FreeFriendHistoryDays
		cfg.PlusHistoryDays = b.PlusHistoryDays
		cfg.ProHistoryDays = b.ProHistoryDays
		cfg.FreeMaxGroups = b.FreeMaxGroups
		cfg.FreeMaxBubbles = b.FreeMaxBubbles
		cfg.PlusMaxBubbles = b.PlusMaxBubbles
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
	if v, ok := saved["free_friend_history_days"]; ok {
		if n, err := strconv.Atoi(strings.TrimSpace(v)); err == nil && n >= 1 {
			cfg.FreeFriendHistoryDays = n
		}
	}
	if v, ok := saved["plus_history_days"]; ok {
		if n, err := strconv.Atoi(strings.TrimSpace(v)); err == nil && n >= 1 {
			cfg.PlusHistoryDays = n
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
	if v, ok := saved["plus_max_bubbles"]; ok {
		if n, err := strconv.Atoi(strings.TrimSpace(v)); err == nil && n >= 1 {
			cfg.PlusMaxBubbles = n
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
