package main

import (
	"context"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"

	"github.com/Doomtrain14/sanka/backend/internal/api"
	"github.com/Doomtrain14/sanka/backend/internal/auth"
	"github.com/Doomtrain14/sanka/backend/internal/billing"
	"github.com/Doomtrain14/sanka/backend/internal/bubbles"
	"github.com/Doomtrain14/sanka/backend/internal/chat"
	"github.com/Doomtrain14/sanka/backend/internal/config"
	"github.com/Doomtrain14/sanka/backend/internal/db"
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
	"github.com/google/uuid"
	"github.com/redis/go-redis/v9"
)

func main() {
	slog.SetDefault(slog.New(slog.NewJSONHandler(os.Stdout, &slog.HandlerOptions{Level: slog.LevelInfo})))

	cfg, err := config.Load()
	if err != nil {
		slog.Error("invalid configuration", "error", err)
		os.Exit(1)
	}

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	pool, err := db.ConnectWithMaxConns(ctx, cfg.DatabaseURL, cfg.DBMaxConns)
	if err != nil {
		slog.Error("database connection failed", "error", err)
		os.Exit(1)
	}
	defer pool.Close()

	if err := db.RunMigrations(ctx, pool); err != nil {
		slog.Error("database migrations failed", "error", err)
		os.Exit(1)
	}

	var rdb *redis.Client
	if opt, err := redis.ParseURL(cfg.RedisURL); err == nil {
		c := redis.NewClient(opt)
		pingCtx, cancel := context.WithTimeout(ctx, 5*time.Second)
		if err := c.Ping(pingCtx).Err(); err != nil {
			slog.Warn("redis unavailable; running WebSocket hub in single-node local mode", "error", err)
			_ = c.Close()
		} else {
			rdb = c
			defer rdb.Close()
		}
		cancel()
	}

	privSvc := privacy.NewService(pool)
	authSvc := auth.NewService(pool, cfg.JWTSecret, cfg.AccessTokenTTL, cfg.RefreshTokenTTL, cfg.PublicBaseURL)
	authSvc.StartAuditRetentionWorker(ctx, cfg.RetentionSweepInterval)
	grpSvc := groups.NewService(pool)
	devSvc := devices.NewService(pool)
	locSvc := locations.NewService(pool, privSvc)
	locSvc.SetHistoryDays(cfg.LocationRetentionDays)
	bubSvc := bubbles.NewService(pool, privSvc)
	hub := realtime.NewHub(rdb)
	hub.StartRedisSubscriber(ctx)
	notifier := notify.NewDispatcher(cfg, devSvc)

	billingSvc := billing.NewService(pool, billing.Config{
		Enabled:                      cfg.BillingEnabled,
		FreeHistoryDays:              cfg.FreeHistoryDays,
		FreeFriendHistoryDays:        cfg.FreeFriendHistoryDays,
		PlusHistoryDays:              cfg.PlusHistoryDays,
		ProHistoryDays:               cfg.ProHistoryDays,
		FreeMaxGroups:                cfg.FreeMaxGroups,
		FreeMaxBubbles:               cfg.FreeMaxBubbles,
		PlusMaxBubbles:               cfg.PlusMaxBubbles,
		CircleMaxMembers:             cfg.CircleMaxMembers,
		AppleBundleID:                cfg.AppleBundleID,
		AllowSandbox:                 cfg.AppleAllowSandbox,
		GooglePlayPackageName:        cfg.GooglePlayPackageName,
		GooglePlayServiceAccountFile: cfg.GooglePlayServiceAccountFile,
		GooglePlayServiceAccountJSON: cfg.GooglePlayServiceAccountJSON,
		GooglePlayRTDNToken:          cfg.GooglePlayRTDNToken,
	})
	if savedSettings, err := authSvc.GetAllServerSettings(ctx); err == nil {
		billingSvc.ApplySavedSettings(savedSettings)
	}

	if cfg.BillingEnabled {
		locSvc.SetHistoryDays(billingSvc.ProHistoryDays())
		locSvc.StartThreeTierRetentionWorker(
			ctx,
			func() (int, int, int) {
				b := billingSvc.Settings()
				return b.FreeHistoryDays, b.PlusHistoryDays, b.ProHistoryDays
			},
			cfg.RetentionSweepInterval,
			billingSvc.RetentionUserBuckets,
		)
	} else {
		locSvc.StartRetentionWorker(ctx, cfg.LocationRetentionDays, cfg.RetentionSweepInterval)
	}

	placeSvc := places.NewService(pool, places.Config{
		Enabled:      cfg.GeocoderEnabled,
		PhotonURL:    cfg.GeocoderPhotonURL,
		OverpassURL:  cfg.GeocoderOverpassURL,
		NominatimURL: cfg.GeocoderNominatimURL,
		UserAgent:    geocoderUserAgent(cfg.GeocoderUserAgent),
	})
	placeSvc.Start(ctx)
	locSvc.SetPlaceResolver(placeSvc)
	// DEBUGGING / TESTING ONLY: Heartbeat worker for admin fake location overrides
	// (retained for debugging/QA and backward compatibility with <= v0.1.71 builds).
	locSvc.StartFakeHeartbeatWorker(ctx, 5*time.Minute, func(wCtx context.Context, uid uuid.UUID, live *locations.LiveLocation) {
		if rdb != nil {
			_ = rdb.Incr(wCtx, "sanka:histver:"+uid.String()).Err()
		}
		viewers, err := privSvc.EligibleViewersForSubject(wCtx, uid)
		if err != nil || len(viewers) == 0 {
			return
		}
		ids := make([]uuid.UUID, 0, len(viewers))
		for vid := range viewers {
			ids = append(ids, vid)
		}
		hub.Publish(wCtx, ids, "member.location", map[string]any{
			"user_id":  uid,
			"location": live,
			"device":   nil,
		})
	})

	srv := api.NewServer(authSvc, privSvc, grpSvc, locSvc, bubSvc, devSvc, hub, notifier, inbox.NewService(pool), chat.NewService(pool))
	srv.SetPlaces(placeSvc)
	srv.SetRouting(routing.NewService(cfg.RouterEnabled, cfg.RouterOSRMURL, geocoderUserAgent(cfg.GeocoderUserAgent)))
	// DEBUGGING / TESTING ONLY: Background worker advancing simulated admin fake journeys
	// (retained for debugging/QA and backward compatibility with <= v0.1.71 builds).
	locSvc.StartFakeJourneyWorker(ctx, 10*time.Second, srv.HandleFakeJourneyUpdate)
	srv.SetBilling(billingSvc)
	safetySvc := safety.NewService(pool, privSvc, billingSvc, locSvc)
	srv.SetSafety(safetySvc)
	safetySvc.StartInactivityWorker(ctx, 15*time.Minute, srv.DispatchSafetyAlerts)
	srv.SetOAuth(auth.NewOAuthVerifier(auth.OAuthConfig{
		AppleEnabled:    cfg.AppleOAuthEnabled,
		AppleClientIDs:  cfg.AppleOAuthClientIDs,
		GoogleClientIDs: cfg.GoogleOAuthClientIDs,
		GoogleWebID:     cfg.GoogleWebClientID,
	}))
	srv.SetRedis(rdb)
	srv.SetOptions(api.ServerOptions{
		RegistrationMode:                 cfg.RegistrationMode,
		LegalPrivacyURL:                  cfg.LegalPrivacyURL,
		LegalTermsURL:                    cfg.LegalTermsURL,
		SupportURL:                       cfg.SupportURL,
		SupportEmail:                     cfg.SupportEmail,
		AppStoreURL:                      cfg.AppStoreURL,
		PlayStoreURL:                     cfg.PlayStoreURL,
		AppleTeamID:                      cfg.AppleTeamID,
		AppleBundleID:                    cfg.AppleBundleID,
		AndroidPackageName:               cfg.AndroidPackageName,
		AndroidAppSHA256CertFingerprints: cfg.AndroidAppSHA256CertFingerprints,
	})
	httpSrv := &http.Server{
		Addr:              ":" + cfg.Port,
		Handler:           srv.Router(),
		ReadHeaderTimeout: 10 * time.Second,
	}

	go func() {
		slog.Info("Sanka backend listening", "port", cfg.Port, "version", version.Version, "retention_days", cfg.LocationRetentionDays)
		if err := httpSrv.ListenAndServe(); err != nil && err != http.ErrServerClosed {
			slog.Error("http server error", "error", err)
			stop()
		}
	}()

	<-ctx.Done()
	slog.Info("shutting down Sanka backend")
	shutCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	_ = httpSrv.Shutdown(shutCtx)
}

// geocoderUserAgent identifies the app to public OpenStreetMap geocoders, as their usage policies require.
func geocoderUserAgent(custom string) string {
	if custom != "" {
		return custom
	}
	return "Sanka/" + version.Version + " (self-hosted; https://github.com/Doomtrain14/sanka)"
}
