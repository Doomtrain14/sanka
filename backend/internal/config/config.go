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
	cfg := &Config{
		Port:                   getEnv("PORT", "8080"),
		PublicBaseURL:          strings.TrimRight(getEnv("PUBLIC_BASE_URL", "http://localhost:8080"), "/"),
		DatabaseURL:            getEnv("DATABASE_URL", "postgres://sanka:sanka_dev_password@localhost:5432/sanka?sslmode=disable"),
		RedisURL:               getEnv("REDIS_URL", "redis://localhost:6379/0"),
		JWTSecret:              getEnv("JWT_SECRET", "dev-insecure-change-me-before-production-00000000"),
		AccessTokenTTL:         time.Duration(getEnvInt("ACCESS_TOKEN_TTL_MIN", 30)) * time.Minute,
		RefreshTokenTTL:        time.Duration(getEnvInt("REFRESH_TOKEN_TTL_DAYS", 30)) * 24 * time.Hour,
		LocationRetentionDays:  getEnvInt("LOCATION_RETENTION_DAYS", 30),
		RetentionSweepInterval: time.Duration(getEnvInt("RETENTION_SWEEP_INTERVAL_MIN", 60)) * time.Minute,
		APNsTeamID:             getEnv("APNS_TEAM_ID", ""),
		APNsKeyID:              getEnv("APNS_KEY_ID", ""),
		APNsBundleID:           getEnv("APNS_BUNDLE_ID", "com.sanka.app"),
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
	if cfg.LocationRetentionDays < 1 {
		cfg.LocationRetentionDays = 30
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
