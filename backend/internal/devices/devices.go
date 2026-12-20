package devices

import (
	"context"
	"strings"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5/pgxpool"
)

type DeviceStatus struct {
	UserID             uuid.UUID  `json:"user_id,omitempty"`
	DeviceID           string     `json:"device_id"`
	DeviceModel        string     `json:"device_model"`
	OSName             string     `json:"os_name"`
	OSVersion          string     `json:"os_version"`
	AppVersion         string     `json:"app_version"`
	BatteryLevel       int        `json:"battery_level"`
	IsCharging         bool       `json:"is_charging"`
	LowPowerMode       bool       `json:"low_power_mode"`
	NetworkType        string     `json:"network_type"`
	LocationPermission string     `json:"location_permission"`
	UpdatedAt          time.Time  `json:"updated_at"`
	BatteryRecordedAt  *time.Time `json:"battery_recorded_at,omitempty"`
}

type PushToken struct {
	UserID   uuid.UUID
	DeviceID string
	Platform string
	Token    string
}

type Service struct {
	pool *pgxpool.Pool
}

func NewService(pool *pgxpool.Pool) *Service {
	return &Service{pool: pool}
}

func sanitizeNetworkType(v string) string {
	switch strings.ToLower(strings.TrimSpace(v)) {
	case "wifi", "cellular_5g", "cellular_lte", "cellular_3g", "cellular_2g", "cellular", "offline":
		return strings.ToLower(strings.TrimSpace(v))
	default:
		return "unknown"
	}
}

func sanitizeLocationPerm(v string) string {
	switch strings.ToLower(strings.TrimSpace(v)) {
	case "always", "when_in_use", "denied", "approximate":
		return strings.ToLower(strings.TrimSpace(v))
	default:
		return "unknown"
	}
}

func clampBattery(v int) int {
	if v < -1 {
		return -1
	}
	if v > 100 {
		return 100
	}
	return v
}

func (s *Service) UpsertDeviceStatus(ctx context.Context, userID uuid.UUID, in DeviceStatus) (*DeviceStatus, error) {
	in.UserID = userID
	in.BatteryLevel = clampBattery(in.BatteryLevel)
	in.NetworkType = sanitizeNetworkType(in.NetworkType)
	in.LocationPermission = sanitizeLocationPerm(in.LocationPermission)
	in.DeviceModel = FriendlyModel(in.DeviceModel)

	err := s.pool.QueryRow(ctx, `
		INSERT INTO device_status (
			user_id, device_id, device_model, os_name, os_version, app_version,
			battery_level, is_charging, low_power_mode, network_type, location_permission, updated_at
		) VALUES ($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,NOW())
		ON CONFLICT (user_id) DO UPDATE SET
			device_id = EXCLUDED.device_id,
			device_model = EXCLUDED.device_model,
			os_name = EXCLUDED.os_name,
			os_version = EXCLUDED.os_version,
			app_version = CASE WHEN EXCLUDED.app_version <> '' THEN EXCLUDED.app_version ELSE device_status.app_version END,
			battery_level = EXCLUDED.battery_level,
			is_charging = EXCLUDED.is_charging,
			battery_recorded_at = NULL,
			low_power_mode = EXCLUDED.low_power_mode,
			network_type = EXCLUDED.network_type,
			location_permission = EXCLUDED.location_permission,
			updated_at = NOW()
		RETURNING updated_at
	`,
		userID, strings.TrimSpace(in.DeviceID), strings.TrimSpace(in.DeviceModel),
		strings.TrimSpace(in.OSName), strings.TrimSpace(in.OSVersion), strings.TrimSpace(in.AppVersion),
		in.BatteryLevel, in.IsCharging, in.LowPowerMode, in.NetworkType, in.LocationPermission,
	).Scan(&in.UpdatedAt)
	if err != nil {
		return nil, err
	}
	return &in, nil
}

func (s *Service) UpsertPushToken(ctx context.Context, userID uuid.UUID, deviceID, platform, token string) error {
	p := strings.ToLower(strings.TrimSpace(platform))
	if p != "ios" && p != "android" {
		return nil
	}
	t := strings.TrimSpace(token)
	d := strings.TrimSpace(deviceID)
	if t == "" || d == "" {
		return nil
	}
	_, err := s.pool.Exec(ctx, `
		INSERT INTO push_tokens (user_id, device_id, platform, token, updated_at)
		VALUES ($1, $2, $3, $4, NOW())
		ON CONFLICT (user_id, device_id) DO UPDATE SET
			platform = EXCLUDED.platform,
			token = EXCLUDED.token,
			updated_at = NOW()
	`, userID, d, p, t)
	return err
}

func (s *Service) DeletePushToken(ctx context.Context, userID uuid.UUID, deviceID string) error {
	_, err := s.pool.Exec(ctx, `DELETE FROM push_tokens WHERE user_id = $1 AND device_id = $2`, userID, strings.TrimSpace(deviceID))
	return err
}

func (s *Service) GetPushTokensForUsers(ctx context.Context, userIDs []uuid.UUID) ([]PushToken, error) {
	if len(userIDs) == 0 {
		return nil, nil
	}
	rows, err := s.pool.Query(ctx, `
		SELECT user_id, device_id, platform, token
		FROM push_tokens
		WHERE user_id = ANY($1)
	`, userIDs)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	out := make([]PushToken, 0)
	for rows.Next() {
		var pt PushToken
		if err := rows.Scan(&pt.UserID, &pt.DeviceID, &pt.Platform, &pt.Token); err != nil {
			return nil, err
		}
		out = append(out, pt)
	}
	return out, rows.Err()
}
