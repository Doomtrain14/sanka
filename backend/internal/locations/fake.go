package locations

import (
	"context"
	"errors"
	"hash/fnv"
	"math"
	"strings"
	"time"

	"github.com/Doomtrain14/sanka/backend/internal/places"
	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
)

const (
	fakeHistoryHeartbeatInterval = 5 * time.Minute
	fakeAutoHeartbeatInterval    = 8 * time.Minute
	maxFakeDurationMinutes       = 30 * 24 * 60
)

// FakeLocation describes an admin's private self-only location override.
// DEBUGGING / TESTING ONLY: Server-side fake location support is retained for
// debugging, QA testing, and backward compatibility with earlier debug app builds
// (<= v0.1.71); consumer iOS and Android apps no longer expose fake location UI.
// It is returned exclusively to the owning admin on /api/v1/admin/my-location.
type FakeLocation struct {
	Enabled      bool       `json:"enabled"`
	Latitude     float64    `json:"latitude"`
	Longitude    float64    `json:"longitude"`
	AccuracyM    float64    `json:"accuracy_m"`
	AltitudeM    float64    `json:"altitude_m"`
	ActivityType string     `json:"activity_type"`
	Label        string     `json:"label,omitempty"`
	StartedAt    *time.Time `json:"started_at,omitempty"`
	ExpiresAt    *time.Time `json:"expires_at,omitempty"`
	UpdatedAt    *time.Time `json:"updated_at,omitempty"`
}

// SetFakeLocationInput updates the calling admin's own fake location override.
type SetFakeLocationInput struct {
	Enabled         *bool    `json:"enabled"`
	Latitude        float64  `json:"latitude"`
	Longitude       float64  `json:"longitude"`
	AccuracyM       *float64 `json:"accuracy_m"`
	AltitudeM       *float64 `json:"altitude_m"`
	ActivityType    string   `json:"activity_type"`
	Label           string   `json:"label"`
	DurationMinutes *int     `json:"duration_minutes"`
}

// IsActiveAt reports whether the override is enabled and has not expired at t.
func (f *FakeLocation) IsActiveAt(t time.Time) bool {
	if f == nil || !f.Enabled {
		return false
	}
	if f.ExpiresAt != nil && !f.ExpiresAt.After(t) {
		return false
	}
	return true
}

func normalizeFakeActivity(raw string) string {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "", "stationary", "still":
		return "stationary"
	case "walking", "on_foot":
		return "walking"
	case "running":
		return "running"
	case "driving", "automotive", "in_vehicle", "cycling", "transit":
		return "driving"
	default:
		return ""
	}
}

func fakeActivitySpeed(act string) float64 {
	switch act {
	case "walking":
		return 1.3
	case "running":
		return 2.9
	case "driving":
		return 9.5
	default:
		return 0.0
	}
}

// SynthesizeFakePoint produces a realistic GNSS point for an active fake location:
// natural sub-meter coordinate micro-drift (kept inside the same reverse-geocode cell so the
// resolved place name never flickers) and natural accuracy variation.
func SynthesizeFakePoint(fl FakeLocation, now time.Time) PointInput {
	now = now.UTC()
	act := normalizeFakeActivity(fl.ActivityType)
	if act == "" {
		act = "stationary"
	}

	// Deterministic pseudo-random variation per timestamp so repeated samples look organic.
	h := fnv.New64a()
	var buf [24]byte
	uNow := uint64(now.UnixNano())
	uLat := math.Float64bits(fl.Latitude)
	uLng := math.Float64bits(fl.Longitude)
	for i := 0; i < 8; i++ {
		buf[i] = byte(uNow >> (i * 8))
		buf[8+i] = byte(uLat >> (i * 8))
		buf[16+i] = byte(uLng >> (i * 8))
	}
	_, _ = h.Write(buf[:])
	hv := h.Sum64()

	// Micro-jitter within ±0.0000045° (~0.5 m) clamped to the same 55 m place geocoder cell.
	unitA := (float64(hv&0xFFFF)/65535.0)*2.0 - 1.0
	unitB := (float64((hv>>16)&0xFFFF)/65535.0)*2.0 - 1.0
	unitC := (float64((hv>>32)&0xFFFF)/65535.0)*2.0 - 1.0

	const maxDriftDeg = 0.0000045
	baseCell := places.CellKey(fl.Latitude, fl.Longitude)
	lat := math.Max(-90, math.Min(90, fl.Latitude+unitA*maxDriftDeg))
	lng := math.Max(-180, math.Min(180, fl.Longitude+unitB*maxDriftDeg))
	if places.CellKey(lat, lng) != baseCell {
		lat = fl.Latitude
		lng = fl.Longitude
	}

	baseAcc := fl.AccuracyM
	if baseAcc < 5 || baseAcc > 50 || math.IsNaN(baseAcc) || math.IsInf(baseAcc, 0) {
		baseAcc = 10.0
	}
	acc := math.Round(math.Max(5.5, math.Min(25.0, baseAcc+unitC*3.2))*10) / 10

	alt := fl.AltitudeM
	if math.IsNaN(alt) || math.IsInf(alt, 0) {
		alt = 0
	}

	return PointInput{
		Latitude:           lat,
		Longitude:          lng,
		AccuracyM:          acc,
		AltitudeM:          alt,
		SpeedMPS:           fakeActivitySpeed(act),
		HeadingDeg:         0,
		ActivityType:       act,
		ActivityConfidence: "high",
		RecordedAt:         now,
	}
}

func (s *Service) invalidateEncounterCache(userID uuid.UUID) {
	prefix := userID.String()
	s.encMu.Lock()
	for k := range s.encCache {
		if strings.Contains(k, prefix) {
			delete(s.encCache, k)
		}
	}
	s.encMu.Unlock()
}

// GetFakeLocation returns the admin's current fake-location configuration (or disabled default).
func (s *Service) GetFakeLocation(ctx context.Context, userID uuid.UUID) (*FakeLocation, error) {
	var fl FakeLocation
	var startedAt, updatedAt time.Time
	err := s.pool.QueryRow(ctx, `
		SELECT enabled, latitude, longitude, accuracy_m, altitude_m, activity_type, label, started_at, expires_at, updated_at
		FROM user_fake_locations
		WHERE user_id = $1
	`, userID).Scan(
		&fl.Enabled, &fl.Latitude, &fl.Longitude, &fl.AccuracyM, &fl.AltitudeM,
		&fl.ActivityType, &fl.Label, &startedAt, &fl.ExpiresAt, &updatedAt,
	)
	if errors.Is(err, pgx.ErrNoRows) {
		return &FakeLocation{Enabled: false, AccuracyM: 10.0, ActivityType: "stationary"}, nil
	}
	if err != nil {
		return nil, err
	}
	fl.StartedAt = &startedAt
	fl.UpdatedAt = &updatedAt

	if fl.Enabled && fl.ExpiresAt != nil && !fl.ExpiresAt.After(time.Now().UTC()) {
		fl.Enabled = false
		fl.ExpiresAt = nil
		_, _ = s.pool.Exec(ctx, `UPDATE user_fake_locations SET enabled = FALSE, expires_at = NULL, updated_at = NOW() WHERE user_id = $1`, userID)
	}
	return &fl, nil
}

// ActiveFakeLocation returns the active override for userID only when the user is an active admin
// with an enabled, unexpired fake location. Returns (nil, nil) for all other users.
func (s *Service) ActiveFakeLocation(ctx context.Context, userID uuid.UUID) (*FakeLocation, error) {
	return queryActiveFakeLocation(ctx, s.pool, userID)
}

type rowQuerier interface {
	QueryRow(ctx context.Context, sql string, args ...any) pgx.Row
}

func queryActiveFakeLocation(ctx context.Context, q rowQuerier, userID uuid.UUID) (*FakeLocation, error) {
	var fl FakeLocation
	var startedAt, updatedAt time.Time
	err := q.QueryRow(ctx, `
		SELECT fl.enabled, fl.latitude, fl.longitude, fl.accuracy_m, fl.altitude_m, fl.activity_type, fl.label, fl.started_at, fl.expires_at, fl.updated_at
		FROM user_fake_locations fl
		JOIN users u ON u.id = fl.user_id
		WHERE fl.user_id = $1
		  AND u.role = 'admin'
		  AND u.is_active = TRUE
		  AND fl.enabled = TRUE
		  AND (fl.expires_at IS NULL OR fl.expires_at > NOW())
	`, userID).Scan(
		&fl.Enabled, &fl.Latitude, &fl.Longitude, &fl.AccuracyM, &fl.AltitudeM,
		&fl.ActivityType, &fl.Label, &startedAt, &fl.ExpiresAt, &updatedAt,
	)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	fl.StartedAt = &startedAt
	fl.UpdatedAt = &updatedAt
	return &fl, nil
}

// SetFakeLocation enables or updates the admin's fake location override, immediately updating
// user_latest_locations and appending a realistic point in location_points.
func (s *Service) SetFakeLocation(ctx context.Context, userID uuid.UUID, in SetFakeLocationInput) (*FakeLocation, *LiveLocation, error) {
	enabled := true
	if in.Enabled != nil {
		enabled = *in.Enabled
	}
	if !enabled {
		fl, err := s.DisableFakeLocation(ctx, userID)
		return fl, nil, err
	}

	if math.IsNaN(in.Latitude) || math.IsInf(in.Latitude, 0) || in.Latitude < -90 || in.Latitude > 90 ||
		math.IsNaN(in.Longitude) || math.IsInf(in.Longitude, 0) || in.Longitude < -180 || in.Longitude > 180 {
		return nil, nil, ErrInvalid
	}

	act := normalizeFakeActivity(in.ActivityType)
	if act == "" {
		return nil, nil, ErrInvalid
	}

	acc := 10.0
	if in.AccuracyM != nil && !math.IsNaN(*in.AccuracyM) && !math.IsInf(*in.AccuracyM, 0) {
		acc = math.Max(5.0, math.Min(50.0, *in.AccuracyM))
	}
	alt := 0.0
	if in.AltitudeM != nil && !math.IsNaN(*in.AltitudeM) && !math.IsInf(*in.AltitudeM, 0) {
		alt = *in.AltitudeM
	}

	label := strings.TrimSpace(in.Label)
	if len(label) > 80 {
		label = label[:80]
	}

	now := time.Now().UTC()
	var expiresAt *time.Time
	if in.DurationMinutes != nil && *in.DurationMinutes > 0 {
		mins := *in.DurationMinutes
		if mins > maxFakeDurationMinutes {
			mins = maxFakeDurationMinutes
		}
		exp := now.Add(time.Duration(mins) * time.Minute)
		expiresAt = &exp
	}

	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return nil, nil, err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	var fl FakeLocation
	var startedAt, updatedAt time.Time
	err = tx.QueryRow(ctx, `
		INSERT INTO user_fake_locations AS old (
			user_id, enabled, latitude, longitude, accuracy_m, altitude_m,
			activity_type, label, started_at, expires_at, updated_at
		) VALUES ($1, TRUE, $2, $3, $4, $5, $6, $7, $8, $9, $8)
		ON CONFLICT (user_id) DO UPDATE SET
			enabled = TRUE,
			latitude = EXCLUDED.latitude,
			longitude = EXCLUDED.longitude,
			accuracy_m = EXCLUDED.accuracy_m,
			altitude_m = EXCLUDED.altitude_m,
			activity_type = EXCLUDED.activity_type,
			label = EXCLUDED.label,
			started_at = CASE WHEN old.enabled THEN old.started_at ELSE EXCLUDED.started_at END,
			expires_at = EXCLUDED.expires_at,
			updated_at = EXCLUDED.updated_at
		RETURNING enabled, latitude, longitude, accuracy_m, altitude_m, activity_type, label, started_at, expires_at, updated_at
	`, userID, in.Latitude, in.Longitude, acc, alt, act, label, now, expiresAt).Scan(
		&fl.Enabled, &fl.Latitude, &fl.Longitude, &fl.AccuracyM, &fl.AltitudeM,
		&fl.ActivityType, &fl.Label, &startedAt, &fl.ExpiresAt, &updatedAt,
	)
	if err != nil {
		return nil, nil, err
	}
	fl.StartedAt = &startedAt
	fl.UpdatedAt = &updatedAt

	pt := SynthesizeFakePoint(fl, now)
	if _, err := tx.Exec(ctx, `
		INSERT INTO location_points (
			user_id, geom, latitude, longitude, accuracy_m, altitude_m,
			speed_mps, heading_deg, activity_type, activity_confidence, recorded_at
		) VALUES (
			$1, ST_SetSRID(ST_MakePoint($3, $2), 4326)::geography, $2, $3, $4, $5, $6, $7, $8, $9, $10
		)
	`, userID, pt.Latitude, pt.Longitude, pt.AccuracyM, pt.AltitudeM, pt.SpeedMPS, pt.HeadingDeg, pt.ActivityType, pt.ActivityConfidence, pt.RecordedAt); err != nil {
		return nil, nil, err
	}

	if err := upsertLatestForce(ctx, tx, userID, pt); err != nil {
		return nil, nil, err
	}

	// Cancel any active fake journey and in-flight live-refresh request so nothing races this spot.
	_, _ = tx.Exec(ctx, `UPDATE user_fake_journeys SET status = 'cancelled', completed_at = $2, updated_at = $2 WHERE user_id = $1 AND status = 'active'`, userID, now)
	_, _ = tx.Exec(ctx, `UPDATE location_refresh_devices SET request_id = NULL, viewer_id = NULL, group_id = NULL WHERE user_id = $1`, userID)

	if err := tx.Commit(ctx); err != nil {
		return nil, nil, err
	}

	s.invalidateEncounterCache(userID)
	live := s.pointToLiveWithPlace(ctx, pt)
	return &fl, live, nil
}

// DisableFakeLocation turns off the admin's fake location override while keeping the saved
// coordinates so they can quickly reuse them later. Also cancels any active fake journey.
func (s *Service) DisableFakeLocation(ctx context.Context, userID uuid.UUID) (*FakeLocation, error) {
	_, _ = s.pool.Exec(ctx, `
		UPDATE user_fake_journeys
		SET status = 'cancelled', completed_at = NOW(), updated_at = NOW()
		WHERE user_id = $1 AND status = 'active'
	`, userID)
	_, err := s.pool.Exec(ctx, `
		UPDATE user_fake_locations
		SET enabled = FALSE, expires_at = NULL, updated_at = NOW()
		WHERE user_id = $1
	`, userID)
	if err != nil {
		return nil, err
	}
	s.invalidateEncounterCache(userID)
	return s.GetFakeLocation(ctx, userID)
}

// RefreshFakeLocation emits a fresh synthetic check-in for an active fake location (or advances
// an active fake journey if one is currently running) and optionally appends a throttled heartbeat
// point to location_points so 30-day history stays continuous.
func (s *Service) RefreshFakeLocation(ctx context.Context, userID uuid.UUID, fl *FakeLocation, writeHistoryIfDue bool) (*LiveLocation, bool, error) {
	if live, histWrote, found, err := s.AdvanceFakeJourney(ctx, userID); err == nil && found {
		return live, histWrote, nil
	}
	if fl == nil {
		return nil, false, nil
	}
	now := time.Now().UTC()
	pt := SynthesizeFakePoint(*fl, now)

	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return nil, false, err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	historyWritten := false
	if writeHistoryIfDue {
		var lastAt *time.Time
		var lastLat, lastLng *float64
		_ = tx.QueryRow(ctx, `
			SELECT recorded_at, latitude, longitude
			FROM location_points
			WHERE user_id = $1
			ORDER BY recorded_at DESC
			LIMIT 1
		`, userID).Scan(&lastAt, &lastLat, &lastLng)

		needPoint := lastAt == nil || now.Sub(*lastAt) >= fakeHistoryHeartbeatInterval
		if !needPoint && lastLat != nil && lastLng != nil && HaversineMeters(*lastLat, *lastLng, pt.Latitude, pt.Longitude) > 40 {
			needPoint = true
		}
		if needPoint {
			if _, err := tx.Exec(ctx, `
				INSERT INTO location_points (
					user_id, geom, latitude, longitude, accuracy_m, altitude_m,
					speed_mps, heading_deg, activity_type, activity_confidence, recorded_at
				) VALUES (
					$1, ST_SetSRID(ST_MakePoint($3, $2), 4326)::geography, $2, $3, $4, $5, $6, $7, $8, $9, $10
				)
			`, userID, pt.Latitude, pt.Longitude, pt.AccuracyM, pt.AltitudeM, pt.SpeedMPS, pt.HeadingDeg, pt.ActivityType, pt.ActivityConfidence, pt.RecordedAt); err != nil {
				return nil, false, err
			}
			historyWritten = true
		}
	}

	if err := upsertLatestForce(ctx, tx, userID, pt); err != nil {
		return nil, false, err
	}
	if err := tx.Commit(ctx); err != nil {
		return nil, false, err
	}

	if historyWritten {
		s.invalidateEncounterCache(userID)
	}
	return s.pointToLiveWithPlace(ctx, pt), historyWritten, nil
}

// RefreshStaleFakeLocations touches active fake locations whose latest fix is older than maxAge.
// Returns the refreshed user IDs paired with their fresh LiveLocation for WebSocket broadcasting.
func (s *Service) RefreshStaleFakeLocations(ctx context.Context, maxAge time.Duration) (map[uuid.UUID]*LiveLocation, error) {
	rows, err := s.pool.Query(ctx, `
		SELECT fl.user_id, fl.enabled, fl.latitude, fl.longitude, fl.accuracy_m, fl.altitude_m, fl.activity_type, fl.label, fl.started_at, fl.expires_at, fl.updated_at
		FROM user_fake_locations fl
		JOIN users u ON u.id = fl.user_id
		LEFT JOIN user_latest_locations l ON l.user_id = fl.user_id
		WHERE u.role = 'admin'
		  AND u.is_active = TRUE
		  AND fl.enabled = TRUE
		  AND (fl.expires_at IS NULL OR fl.expires_at > NOW())
		  AND NOT EXISTS (SELECT 1 FROM user_fake_journeys fj WHERE fj.user_id = fl.user_id AND fj.status = 'active')
		  AND (l.recorded_at IS NULL OR l.recorded_at <= NOW() - $1::interval)
	`, maxAge)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	type item struct {
		uid uuid.UUID
		fl  FakeLocation
	}
	var todo []item
	for rows.Next() {
		var it item
		var startedAt, updatedAt time.Time
		if err := rows.Scan(
			&it.uid, &it.fl.Enabled, &it.fl.Latitude, &it.fl.Longitude, &it.fl.AccuracyM,
			&it.fl.AltitudeM, &it.fl.ActivityType, &it.fl.Label, &startedAt, &it.fl.ExpiresAt, &updatedAt,
		); err != nil {
			return nil, err
		}
		it.fl.StartedAt = &startedAt
		it.fl.UpdatedAt = &updatedAt
		todo = append(todo, it)
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}

	refreshed := make(map[uuid.UUID]*LiveLocation, len(todo))
	for _, it := range todo {
		live, _, err := s.RefreshFakeLocation(ctx, it.uid, &it.fl, true)
		if err == nil && live != nil {
			refreshed[it.uid] = live
		}
	}
	return refreshed, nil
}

// StartFakeHeartbeatWorker periodically refreshes active fake locations whose latest check-in has
// aged past fakeAutoHeartbeatInterval so faked accounts stay naturally fresh even if the admin's
// phone is asleep or offline.
func (s *Service) StartFakeHeartbeatWorker(ctx context.Context, interval time.Duration, onRefreshed func(context.Context, uuid.UUID, *LiveLocation)) {
	if interval <= 0 {
		interval = 5 * time.Minute
	}
	go func() {
		ticker := time.NewTicker(interval)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
				refreshed, err := s.RefreshStaleFakeLocations(ctx, fakeAutoHeartbeatInterval)
				if err != nil {
					continue
				}
				if onRefreshed != nil {
					for uid, live := range refreshed {
						onRefreshed(ctx, uid, live)
					}
				}
			}
		}
	}()
}

func upsertLatestForce(ctx context.Context, tx pgx.Tx, userID uuid.UUID, p PointInput) error {
	_, err := tx.Exec(ctx, `
		INSERT INTO user_latest_locations (
			user_id, geom, latitude, longitude, accuracy_m, altitude_m,
			speed_mps, heading_deg, activity_type, activity_confidence, activity_recorded_at, recorded_at, updated_at
		) VALUES (
			$1, ST_SetSRID(ST_MakePoint($3, $2), 4326)::geography, $2, $3, $4, $5, $6, $7, $8, $9, NULL, $10, NOW()
		)
		ON CONFLICT (user_id) DO UPDATE SET
			geom = EXCLUDED.geom,
			latitude = EXCLUDED.latitude,
			longitude = EXCLUDED.longitude,
			accuracy_m = EXCLUDED.accuracy_m,
			altitude_m = EXCLUDED.altitude_m,
			speed_mps = EXCLUDED.speed_mps,
			heading_deg = EXCLUDED.heading_deg,
			activity_type = EXCLUDED.activity_type,
			activity_confidence = EXCLUDED.activity_confidence,
			activity_recorded_at = NULL,
			recorded_at = EXCLUDED.recorded_at,
			updated_at = NOW()
	`, userID, p.Latitude, p.Longitude, p.AccuracyM, p.AltitudeM, p.SpeedMPS, p.HeadingDeg, p.ActivityType, p.ActivityConfidence, p.RecordedAt)
	return err
}

func (s *Service) pointToLiveWithPlace(ctx context.Context, pt PointInput) *LiveLocation {
	live := &LiveLocation{
		Latitude:           pt.Latitude,
		Longitude:          pt.Longitude,
		AccuracyM:          pt.AccuracyM,
		AltitudeM:          pt.AltitudeM,
		SpeedMPS:           pt.SpeedMPS,
		HeadingDeg:         pt.HeadingDeg,
		ActivityType:       pt.ActivityType,
		ActivityConfidence: pt.ActivityConfidence,
		RecordedAt:         pt.RecordedAt,
	}
	if s.places != nil && live.ActivityType != "driving" && live.ActivityType != "transit" {
		found, _ := s.places.Resolve(ctx, []places.LatLng{{Lat: live.Latitude, Lng: live.Longitude}}, liveLookupBudget)
		live.Place = found[places.CellKey(live.Latitude, live.Longitude)]
	}
	return live
}
