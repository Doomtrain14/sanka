package config

import (
	"fmt"
	"os"
	"strconv"
	"strings"
	"time"
)

type Config struct {
	Port                   string
	PublicBaseURL          string
	DatabaseURL            string
	RedisURL               string
	JWTSecret              string
	AccessTokenTTL         time.Duration
	RefreshTokenTTL        time.Duration
	LocationRetentionDays  int
	RetentionSweepInterval time.Duration
	RegistrationMode       string
	BillingEnabled         bool
	FreeHistoryDays        int
	ProHistoryDays         int
	FreeMaxGroups          int
	FreeMaxBubbles         int
	CircleMaxMembers       int
	AppleBundleID          string
	AppleAllowSandbox      bool
	LegalPrivacyURL        string
	LegalTermsURL          string
	SupportURL             string
	SupportEmail           string
	APNsTeamID             string
	APNsKeyID              string
	APNsBundleID           string
	APNsKeyFile            string
	APNsProduction         bool
	FCMProjectID           string
	FCMCredentialsFile     string
	GeocoderEnabled        bool
	GeocoderPhotonURL      string
	GeocoderOverpassURL    string
	GeocoderNominatimURL   string
	GeocoderUserAgent      string
	RouterEnabled          bool
	RouterOSRMURL          string
}

func Load() (*Config, error) {
	publicBase := strings.TrimRight(getEnv("PUBLIC_BASE_URL", "http://localhost:8080"), "/")
	retentionDays := getEnvInt("LOCATION_RETENTION_DAYS", 30)
	if retentionDays < 1 {
		retentionDays = 30
	}
	regMode := strings.ToLower(getEnv("REGISTRATION_MODE", "invite_only"))
	if regMode != "open" && regMode != "invite_only" {
		regMode = "invite_only"
	}
	apnsBundle := getEnv("APNS_BUNDLE_ID", "com.sanka.app")

	cfg := &Config{
		Port:                   getEnv("PORT", "8080"),
		PublicBaseURL:          publicBase,
		DatabaseURL:            getEnv("DATABASE_URL", "postgres://sanka:sanka_dev_password@localhost:5432/sanka?sslmode=disable"),
		RedisURL:               getEnv("REDIS_URL", "redis://localhost:6379/0"),
		JWTSecret:              getEnv("JWT_SECRET", "dev-insecure-change-me-before-production-00000000"),
		AccessTokenTTL:         time.Duration(getEnvInt("ACCESS_TOKEN_TTL_MIN", 30)) * time.Minute,
		RefreshTokenTTL:        time.Duration(getEnvInt("REFRESH_TOKEN_TTL_DAYS", 30)) * 24 * time.Hour,
		LocationRetentionDays:  retentionDays,
		RetentionSweepInterval: time.Duration(getEnvInt("RETENTION_SWEEP_INTERVAL_MIN", 60)) * time.Minute,
		RegistrationMode:       regMode,
		BillingEnabled:         getEnvBool("BILLING_ENABLED", false),
		FreeHistoryDays:        getEnvInt("FREE_HISTORY_DAYS", 3),
		ProHistoryDays:         getEnvInt("PRO_HISTORY_DAYS", retentionDays),
		FreeMaxGroups:          getEnvInt("FREE_MAX_GROUPS", 2),
		FreeMaxBubbles:         getEnvInt("FREE_MAX_BUBBLES", 2),
		CircleMaxMembers:       getEnvInt("CIRCLE_MAX_MEMBERS", 6),
		AppleBundleID:          getEnv("APPLE_BUNDLE_ID", apnsBundle),
		AppleAllowSandbox:      getEnvBool("APPLE_ALLOW_SANDBOX", true),
		LegalPrivacyURL:        getEnv("LEGAL_PRIVACY_URL", publicBase+"/privacy"),
		LegalTermsURL:          getEnv("LEGAL_TERMS_URL", publicBase+"/terms"),
		SupportURL:             getEnv("SUPPORT_URL", publicBase+"/support"),
		SupportEmail:           getEnv("SUPPORT_EMAIL", "support@sanka.app"),
		APNsTeamID:             getEnv("APNS_TEAM_ID", ""),
		APNsKeyID:              getEnv("APNS_KEY_ID", ""),
		APNsBundleID:           apnsBundle,
		APNsKeyFile:            getEnv("APNS_KEY_FILE", ""),
		APNsProduction:         getEnvBool("APNS_PRODUCTION", true),
		FCMProjectID:           getEnv("FCM_PROJECT_ID", ""),
		FCMCredentialsFile:     getEnv("FCM_CREDENTIALS_FILE", ""),
		GeocoderEnabled:        getEnvBool("GEOCODER_ENABLED", true),
		GeocoderPhotonURL:      getEnv("GEOCODER_PHOTON_URL", "https://photon.komoot.io"),
		GeocoderOverpassURL:    getEnv("GEOCODER_OVERPASS_URL", ""),
		GeocoderNominatimURL:   getEnv("GEOCODER_NOMINATIM_URL", "https://nominatim.openstreetmap.org"),
		GeocoderUserAgent:      getEnv("GEOCODER_USER_AGENT", ""),
		RouterEnabled:          getEnvBool("ROUTER_ENABLED", true),
		RouterOSRMURL:          getEnv("ROUTER_OSRM_URL", "https://router.project-osrm.org"),
	}

	if len(cfg.JWTSecret) < 16 {
		return nil, fmt.Errorf("JWT_SECRET must be at least 16 characters")
	}
	if cfg.FreeHistoryDays < 1 {
		cfg.FreeHistoryDays = 3
	}
	if cfg.ProHistoryDays < cfg.FreeHistoryDays {
		cfg.ProHistoryDays = cfg.FreeHistoryDays
	}
	if cfg.FreeMaxGroups < 1 {
		cfg.FreeMaxGroups = 2
	}
	if cfg.FreeMaxBubbles < 1 {
		cfg.FreeMaxBubbles = 2
	}
	if cfg.CircleMaxMembers < 2 {
		cfg.CircleMaxMembers = 6
	}
	return cfg, nil
}

func getEnv(key, fallback string) string {
	if v := strings.TrimSpace(os.Getenv(key)); v != "" {
		return v
	}
	return fallback
}

func getEnvInt(key string, fallback int) int {
	v := strings.TrimSpace(os.Getenv(key))
	if v == "" {
		return fallback
	}
	parsed, err := strconv.Atoi(v)
	if err != nil {
		return fallback
	}
	return parsed
}

func getEnvBool(key string, fallback bool) bool {
	v := strings.ToLower(strings.TrimSpace(os.Getenv(key)))
	switch v {
	case "true", "1", "yes", "on":
		return true
	case "false", "0", "no", "off":
		return false
	default:
		return fallback
	}
}
