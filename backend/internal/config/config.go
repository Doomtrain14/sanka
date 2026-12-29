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
	DBMaxConns             int32
	RedisURL               string
	JWTSecret              string
	AccessTokenTTL         time.Duration
	RefreshTokenTTL        time.Duration
	LocationRetentionDays  int
	RetentionSweepInterval time.Duration
	RegistrationMode             string
	BillingEnabled               bool
	FreeHistoryDays              int
	FreeFriendHistoryDays        int
	PlusHistoryDays              int
	ProHistoryDays               int
	FreeMaxGroups                int
	FreeMaxBubbles               int
	PlusMaxBubbles               int
	CircleMaxMembers             int
	AppleBundleID                string
	AppleAllowSandbox            bool
	GooglePlayPackageName        string
	GooglePlayServiceAccountFile string
	GooglePlayServiceAccountJSON string
	GooglePlayRTDNToken          string
	AppleOAuthEnabled      bool
	AppleOAuthClientIDs    []string
	GoogleOAuthClientIDs   []string
	GoogleWebClientID      string
	LegalPrivacyURL        string
	LegalTermsURL          string
	SupportURL             string
	SupportEmail           string
	AppStoreURL                      string
	PlayStoreURL                     string
	AppleTeamID                      string
	AndroidPackageName               string
	AndroidAppSHA256CertFingerprints []string
	APNsTeamID                       string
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
	appleBundle := getEnv("APPLE_BUNDLE_ID", apnsBundle)
	dbMaxConns := getEnvInt("DB_MAX_CONNS", 20)
	if dbMaxConns < 4 {
		dbMaxConns = 4
	}
	if dbMaxConns > 200 {
		dbMaxConns = 200
	}

	appleOAuthIDs := getEnvCSV("APPLE_OAUTH_CLIENT_IDS")
	appleOAuthEnabled := getEnvBool("APPLE_OAUTH_ENABLED", len(appleOAuthIDs) > 0)
	if appleOAuthEnabled && len(appleOAuthIDs) == 0 && appleBundle != "" {
		appleOAuthIDs = []string{appleBundle}
	}

	googleWebClientID := getEnv("GOOGLE_WEB_CLIENT_ID", "")
	googleOAuthIDs := getEnvCSV("GOOGLE_OAUTH_CLIENT_IDS")
	if googleWebClientID != "" {
		found := false
		for _, id := range googleOAuthIDs {
			if id == googleWebClientID {
				found = true
				break
			}
		}
		if !found {
			googleOAuthIDs = append([]string{googleWebClientID}, googleOAuthIDs...)
		}
	}

	cfg := &Config{
		Port:                   getEnv("PORT", "8080"),
		PublicBaseURL:          publicBase,
		DatabaseURL:            getEnv("DATABASE_URL", "postgres://sanka:sanka_dev_password@localhost:5432/sanka?sslmode=disable"),
		DBMaxConns:             int32(dbMaxConns),
		RedisURL:               getEnv("REDIS_URL", "redis://localhost:6379/0"),
		JWTSecret:              getEnv("JWT_SECRET", "dev-insecure-change-me-before-production-00000000"),
		AccessTokenTTL:         time.Duration(getEnvInt("ACCESS_TOKEN_TTL_MIN", 30)) * time.Minute,
		RefreshTokenTTL:        time.Duration(getEnvInt("REFRESH_TOKEN_TTL_DAYS", 30)) * 24 * time.Hour,
		LocationRetentionDays:  retentionDays,
		RetentionSweepInterval: time.Duration(getEnvInt("RETENTION_SWEEP_INTERVAL_MIN", 60)) * time.Minute,
		RegistrationMode:             regMode,
		BillingEnabled:               getEnvBool("BILLING_ENABLED", false),
		FreeHistoryDays:              getEnvInt("FREE_HISTORY_DAYS", 2),
		FreeFriendHistoryDays:        getEnvInt("FREE_FRIEND_HISTORY_DAYS", 1),
		PlusHistoryDays:              getEnvInt("PLUS_HISTORY_DAYS", 30),
		ProHistoryDays:               getEnvInt("PRO_HISTORY_DAYS", 90),
		FreeMaxGroups:                getEnvInt("FREE_MAX_GROUPS", 1),
		FreeMaxBubbles:               getEnvInt("FREE_MAX_BUBBLES", 1),
		PlusMaxBubbles:               getEnvInt("PLUS_MAX_BUBBLES", 5),
		CircleMaxMembers:             getEnvInt("CIRCLE_MAX_MEMBERS", 10),
		AppleBundleID:                appleBundle,
		AppleAllowSandbox:            getEnvBool("APPLE_ALLOW_SANDBOX", true),
		GooglePlayPackageName:        getEnv("GOOGLE_PLAY_PACKAGE_NAME", getEnv("ANDROID_PACKAGE_NAME", "com.sanka.app")),
		GooglePlayServiceAccountFile: getEnv("GOOGLE_PLAY_SERVICE_ACCOUNT_FILE", ""),
		GooglePlayServiceAccountJSON: getEnv("GOOGLE_PLAY_SERVICE_ACCOUNT_JSON", ""),
		GooglePlayRTDNToken:          getEnv("GOOGLE_PLAY_RTDN_TOKEN", ""),
		AppleOAuthEnabled:      appleOAuthEnabled && len(appleOAuthIDs) > 0,
		AppleOAuthClientIDs:    appleOAuthIDs,
		GoogleOAuthClientIDs:   googleOAuthIDs,
		GoogleWebClientID:      googleWebClientID,
		LegalPrivacyURL:        getEnv("LEGAL_PRIVACY_URL", publicBase+"/privacy"),
		LegalTermsURL:          getEnv("LEGAL_TERMS_URL", publicBase+"/terms"),
		SupportURL:             getEnv("SUPPORT_URL", publicBase+"/support"),
		SupportEmail:           getEnv("SUPPORT_EMAIL", "support@sanka.app"),
		AppStoreURL:                      getEnv("APP_STORE_URL", "https://testflight.apple.com/join/2hNzeQCY"),
		PlayStoreURL:                     getEnv("PLAY_STORE_URL", ""),
		AppleTeamID:                      getEnv("APPLE_TEAM_ID", getEnv("APNS_TEAM_ID", "")),
		AndroidPackageName:               getEnv("ANDROID_PACKAGE_NAME", "com.sanka.app"),
		AndroidAppSHA256CertFingerprints: getEnvCSV("ANDROID_APP_SHA256_CERT_FINGERPRINTS"),
		APNsTeamID:                       getEnv("APNS_TEAM_ID", ""),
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
		cfg.FreeHistoryDays = 2
	}
	if cfg.FreeFriendHistoryDays < 1 {
		cfg.FreeFriendHistoryDays = 1
	}
	if cfg.PlusHistoryDays < cfg.FreeHistoryDays {
		cfg.PlusHistoryDays = 30
	}
	if cfg.ProHistoryDays < cfg.PlusHistoryDays {
		cfg.ProHistoryDays = cfg.PlusHistoryDays
	}
	if cfg.FreeMaxGroups < 1 {
		cfg.FreeMaxGroups = 1
	}
	if cfg.FreeMaxBubbles < 1 {
		cfg.FreeMaxBubbles = 1
	}
	if cfg.PlusMaxBubbles < cfg.FreeMaxBubbles {
		cfg.PlusMaxBubbles = 5
	}
	if cfg.CircleMaxMembers < 2 {
		cfg.CircleMaxMembers = 10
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

func getEnvCSV(key string) []string {
	raw := strings.TrimSpace(os.Getenv(key))
	if raw == "" {
		return nil
	}
	parts := strings.Split(raw, ",")
	out := make([]string, 0, len(parts))
	for _, p := range parts {
		if trimmed := strings.TrimSpace(p); trimmed != "" {
			out = append(out, trimmed)
		}
	}
	return out
}
