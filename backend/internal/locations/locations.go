package locations

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"math"
	"sort"
	"strings"
	"sync"
	"time"

	"github.com/Doomtrain14/sanka/backend/internal/devices"
	"github.com/Doomtrain14/sanka/backend/internal/places"
	"github.com/Doomtrain14/sanka/backend/internal/privacy"
	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

var (
	ErrForbidden = errors.New("forbidden")
	ErrInvalid   = errors.New("invalid location input")
)

type PointInput struct {
	Latitude           float64   `json:"latitude"`
	Longitude          float64   `json:"longitude"`
	AccuracyM          float64   `json:"accuracy_m"`
	AltitudeM          float64   `json:"altitude_m"`
	SpeedMPS           float64   `json:"speed_mps"`
	HeadingDeg         float64   `json:"heading_deg"`
	ActivityType       string    `json:"activity_type"`
	ActivityConfidence string    `json:"activity_confidence"`
	RecordedAt         time.Time `json:"recorded_at"`
}

type PathCoordinate struct {
	Latitude   float64   `json:"latitude"`
	Longitude  float64   `json:"longitude"`
	SpeedMPS   float64   `json:"speed_mps"`
	RecordedAt time.Time `json:"recorded_at"`
}

type ActivitySegment struct {
	ActivityType string           `json:"activity_type"`
	StartedAt    time.Time        `json:"started_at"`
	EndedAt      time.Time        `json:"ended_at"`
	DurationSec  int64            `json:"duration_sec"`
	DistanceM    float64          `json:"distance_m"`
	AvgSpeedMPS  float64          `json:"avg_speed_mps"`
	MaxSpeedMPS  float64          `json:"max_speed_mps"`
	IsStop       bool             `json:"is_stop"`
	CenterLat    float64          `json:"center_lat"`
	CenterLng    float64          `json:"center_lng"`
	Points       []PathCoordinate `json:"points"`
	Place        *places.Place    `json:"place,omitempty"`
}

type HistorySummary struct {
	WalkingDistanceM float64 `json:"walking_distance_m"`
	RunningDistanceM float64 `json:"running_distance_m"`
	CyclingDistanceM float64 `json:"cycling_distance_m"`
	DrivingDistanceM float64 `json:"driving_distance_m"`
	TransitDistanceM float64 `json:"transit_distance_m"`
	TotalDistanceM   float64 `json:"total_distance_m"`
	StopCount        int     `json:"stop_count"`
}

type MemberHistoryResponse struct {
	UserID   uuid.UUID         `json:"user_id"`
	From     time.Time         `json:"from"`
	To       time.Time         `json:"to"`
	Summary  HistorySummary    `json:"summary"`
	Segments []ActivitySegment `json:"segments"`
	// Timeline groups Segments into stays and journeys (A → B); places may still be resolving.
	Timeline      []TimelineEntry `json:"timeline"`
	PlacesPending bool            `json:"places_pending,omitempty"`
	// HistoryDays is how far back history goes on this server (set by the admin).
	HistoryDays int `json:"history_days"`
}

type LiveLocation struct {
	Latitude           float64    `json:"latitude"`
	Longitude          float64    `json:"longitude"`
	AccuracyM          float64    `json:"accuracy_m"`
	AltitudeM          float64    `json:"altitude_m"`
	SpeedMPS           float64    `json:"speed_mps"`
	HeadingDeg         float64    `json:"heading_deg"`
	ActivityType       string     `json:"activity_type"`
	ActivityConfidence string     `json:"activity_confidence"`
	RecordedAt         time.Time  `json:"recorded_at"`
	ActivityRecordedAt *time.Time `json:"activity_recorded_at,omitempty"`
	// Place names where the member is now (not while driving), e.g. a nearby establishment.
	Place *places.Place `json:"place,omitempty"`
}

type GroupMemberLive struct {
	UserID         uuid.UUID             `json:"user_id"`
	Username       string                `json:"username"`
	DisplayName    string                `json:"display_name"`
	AvatarColor    string                `json:"avatar_color"`
	AvatarURL      string                `json:"avatar_url,omitempty"`
	AppVersion     string                `json:"app_version,omitempty"`
	Role           string                `json:"role"`
	SharingVisible bool                  `json:"sharing_visible"`
	Location       *LiveLocation         `json:"location,omitempty"`
	Device         *devices.DeviceStatus `json:"device,omitempty"`
}

type Service struct {
	pool        *pgxpool.Pool
	privacy     *privacy.Service
	places      PlaceResolver
	router      RouteProvider
	historyDays int

	encMu    sync.Mutex
	encCache map[string]cachedEncounters
}

// maxHistoryPoints bounds one history response; the newest points are kept.
const maxHistoryPoints = 50000

func NewService(pool *pgxpool.Pool, priv *privacy.Service) *Service {
	return &Service{pool: pool, privacy: priv, historyDays: 30, encCache: map[string]cachedEncounters{}}
}

// SetHistoryDays sets how many days of history members can look back on (the retention period).
func (s *Service) SetHistoryDays(days int) {
	if days >= 1 {
		s.historyDays = days
	}
}

// HistoryWindow clamps a requested history range to the days kept on this server. A missing
// start means the whole period.
func HistoryWindow(from, to, now time.Time, days int) (time.Time, time.Time) {
	if to.IsZero() || to.After(now) {
		to = now
	}
	window := time.Duration(days) * 24 * time.Hour
	if from.IsZero() || to.Sub(from) > window {
		from = to.Add(-window)
	}
	return from, to
}

// SetPlaceResolver enables place names in member history (optional).
func (s *Service) SetPlaceResolver(r PlaceResolver) {
	s.places = r
}

func HaversineMeters(lat1, lng1, lat2, lng2 float64) float64 {
	const earthRadiusM = 6371000.0
	dLat := (lat2 - lat1) * math.Pi / 180.0
	dLng := (lng2 - lng1) * math.Pi / 180.0
	rLat1 := lat1 * math.Pi / 180.0
	rLat2 := lat2 * math.Pi / 180.0

	a := math.Sin(dLat/2)*math.Sin(dLat/2) +
		math.Cos(rLat1)*math.Cos(rLat2)*math.Sin(dLng/2)*math.Sin(dLng/2)
	c := 2 * math.Atan2(math.Sqrt(a), math.Sqrt(1-a))
	return earthRadiusM * c
}

// NormalizeActivity buckets what phones report into the four activities the apps show:
// walking, running, driving (any vehicle, including bikes and transit) and stationary.
func NormalizeActivity(raw string, speedMPS float64) string {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "stationary", "still":
		return "stationary"
	case "walking", "on_foot":
		return "walking"
	case "running":
		return "running"
	case "driving", "automotive", "in_vehicle", "cycling", "on_bicycle", "transit":
		return "driving"
	}
	if speedMPS < 0.4 {
		return "stationary"
	}
	if speedMPS < 2.4 {
		return "walking"
	}
	if speedMPS < 4.8 {
		return "running"
	}
	return "driving"
}

func NormalizeConfidence(raw string) string {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "high", "medium", "low":
		return strings.ToLower(strings.TrimSpace(raw))
	default:
		return "low"
	}
}

// FilterLocationBatch removes invalid coordinates, extreme GPS accuracy spikes (>120m moving,
// >200m stationary indoors), and physically impossible teleport jumps (>110 m/s), sorted chronologically.
func FilterLocationBatch(points []PointInput) []PointInput {
	valid := make([]PointInput, 0, len(points))
	now := time.Now().UTC().Add(5 * time.Minute)
	for _, p := range points {
		if math.IsNaN(p.Latitude) || math.IsNaN(p.Longitude) ||
			p.Latitude < -90 || p.Latitude > 90 ||
			p.Longitude < -180 || p.Longitude > 180 {
			continue
		}
		if p.SpeedMPS < 0 {
			p.SpeedMPS = 0
		}
		p.ActivityType = NormalizeActivity(p.ActivityType, p.SpeedMPS)
		p.ActivityConfidence = NormalizeConfidence(p.ActivityConfidence)
		maxAcc := 120.0
		if p.ActivityType == "stationary" {
			maxAcc = 200.0
		}
		if p.AccuracyM > maxAcc {
			continue
		}
		if p.RecordedAt.IsZero() {
			p.RecordedAt = time.Now().UTC()
		}
		if p.RecordedAt.After(now) {
			continue
		}
		valid = append(valid, p)
	}

	sort.Slice(valid, func(i, j int) bool {
		return valid[i].RecordedAt.Before(valid[j].RecordedAt)
	})

	cleaned := make([]PointInput, 0, len(valid))
	for _, p := range valid {
		if len(cleaned) > 0 {
			prev := cleaned[len(cleaned)-1]
			dt := p.RecordedAt.Sub(prev.RecordedAt).Seconds()
			dist := HaversineMeters(prev.Latitude, prev.Longitude, p.Latitude, p.Longitude)
			if dt > 0 && dist/dt > 110.0 && dist > 150.0 {
				continue
			}
		}
		cleaned = append(cleaned, p)
	}
	return cleaned
}

// SimplifyPath applies Douglas-Peucker simplification with tolerance in meters.
func SimplifyPath(pts []PathCoordinate, toleranceMeters float64) []PathCoordinate {
	if len(pts) <= 2 || toleranceMeters <= 0 {
		return pts
	}
	first := pts[0]
	last := pts[len(pts)-1]
	maxDist := 0.0
	index := 0
	for i := 1; i < len(pts)-1; i++ {
		d := pointToSegmentDistanceMeters(pts[i], first, last)
		if d > maxDist {
			maxDist = d
			index = i
		}
	}
	if maxDist > toleranceMeters {
		left := SimplifyPath(pts[:index+1], toleranceMeters)
		right := SimplifyPath(pts[index:], toleranceMeters)
		out := make([]PathCoordinate, 0, len(left)+len(right)-1)
		out = append(out, left[:len(left)-1]...)
		out = append(out, right...)
		return out
	}
	return []PathCoordinate{first, last}
}

func pointToSegmentDistanceMeters(p, a, b PathCoordinate) float64 {
	// Local equirectangular projection around segment midpoint
	midLat := (a.Latitude + b.Latitude) * 0.5 * math.Pi / 180.0
	const degToM = 111320.0
	cosLat := math.Cos(midLat)

	ax, ay := a.Longitude*degToM*cosLat, a.Latitude*degToM
	bx, by := b.Longitude*degToM*cosLat, b.Latitude*degToM
	px, py := p.Longitude*degToM*cosLat, p.Latitude*degToM

	dx, dy := bx-ax, by-ay
	lenSq := dx*dx + dy*dy
	if lenSq == 0 {
		return math.Hypot(px-ax, py-ay)
	}
	t := ((px-ax)*dx + (py-ay)*dy) / lenSq
	if t < 0 {
		t = 0
	} else if t > 1 {
		t = 1
	}
	projX, projY := ax+t*dx, ay+t*dy
	return math.Hypot(px-projX, py-projY)
}

// BuildActivitySegments groups chronological points into clean walking, driving,
// running, and stationary stop segments for intuitive map display.
func BuildActivitySegments(points []PointInput) ([]ActivitySegment, HistorySummary) {
	return BuildActivitySegmentsAt(points, time.Time{})
}

// BuildActivitySegmentsAt is BuildActivitySegments with an optional reference "now" so a member
// currently resting at a place (one stationary check-in before GPS slept) shows their ongoing stay.
func BuildActivitySegmentsAt(points []PointInput, refNow time.Time) ([]ActivitySegment, HistorySummary) {
	var summary HistorySummary
	if len(points) == 0 {
		return []ActivitySegment{}, summary
	}

	const (
		maxGapSec       = 600.0       // Split segments if >10 min signal gap
		stopMinSec      = 180         // Stationary >= 3 min marks a stop pin
		flyGapSec       = 90.0        // Moving signal loss long enough to cut across blocks
		flyDistM        = 400.0       // Straight-line jump across that loss ("flying" off-road)
		stayHoldRadiusM = 250.0       // Same building / mall footprint while GPS sleeps
		stayLeaveM      = 300.0       // Geofence wake distance when leaving a settled spot
		maxStaySleepSec = 12 * 3600.0 // Longest indoor/sleeping stay bridged without fixes
	)

	rawSegments := make([][]PointInput, 0)
	current := []PointInput{points[0]}

	for i := 1; i < len(points); i++ {
		prev := current[len(current)-1]
		cur := points[i]
		gap := cur.RecordedAt.Sub(prev.RecordedAt).Seconds()
		dist := HaversineMeters(prev.Latitude, prev.Longitude, cur.Latitude, cur.Longitude)

		// Settled phone at the same place across sparse heartbeats or sleep: keep one stay.
		if prev.ActivityType == "stationary" && cur.ActivityType == "stationary" &&
			dist <= stayHoldRadiusM && gap >= 0 && gap <= maxStaySleepSec {
			current = append(current, cur)
			continue
		}

		// Settled phone sent one stationary point before sleeping, then woke as it left the fence:
		// close the stationary segment right before departure so the visit's duration is preserved.
		if prev.ActivityType == "stationary" && cur.ActivityType != "stationary" &&
			dist <= stayLeaveM && gap >= float64(stopMinSec) && gap <= maxStaySleepSec {
			leave := math.Min(45, gap*0.2)
			endPt := prev
			endPt.RecordedAt = cur.RecordedAt.Add(-time.Duration(leave * float64(time.Second)))
			if endPt.RecordedAt.After(prev.RecordedAt) {
				current = append(current, endPt)
			}
			rawSegments = append(rawSegments, current)
			current = []PointInput{cur}
			continue
		}

		// Entered an indoor venue (underground mall parking, concrete building) with zero indoor
		// fixes for >= 10 min and emerged at the same venue: record the stay between arrival and exit.
		if prev.ActivityType != "stationary" && cur.ActivityType != "stationary" &&
			dist <= stayHoldRadiusM && gap >= float64(stayMinSec) && gap <= maxStaySleepSec {
			rawSegments = append(rawSegments, current)
			midLat := (prev.Latitude + cur.Latitude) / 2
			midLng := (prev.Longitude + cur.Longitude) / 2
			rawSegments = append(rawSegments, []PointInput{
				{Latitude: midLat, Longitude: midLng, AccuracyM: prev.AccuracyM, ActivityType: "stationary", RecordedAt: prev.RecordedAt.Add(15 * time.Second)},
				{Latitude: midLat, Longitude: midLng, AccuracyM: cur.AccuracyM, ActivityType: "stationary", RecordedAt: cur.RecordedAt.Add(-15 * time.Second)},
			})
			current = []PointInput{cur}
			continue
		}

		flyingJump := cur.ActivityType != "stationary" && gap > flyGapSec && dist > flyDistM
		if cur.ActivityType != prev.ActivityType || gap > maxGapSec || flyingJump {
			rawSegments = append(rawSegments, current)
			current = []PointInput{cur}
		} else {
			current = append(current, cur)
		}
	}
	rawSegments = append(rawSegments, current)
	rawSegments = smoothRawSegments(rawSegments, maxGapSec)

	// If the person settled and their phone is now resting inside its geofence, extend the
	// trailing stationary segment up to refNow so their current visit appears right away.
	if !refNow.IsZero() && len(rawSegments) > 0 {
		last := rawSegments[len(rawSegments)-1]
		if last[0].ActivityType == "stationary" {
			tail := last[len(last)-1]
			since := refNow.Sub(tail.RecordedAt)
			if since > 15*time.Second && since <= holdLastStillSec*time.Second &&
				refNow.Sub(last[0].RecordedAt) >= stopMinSec*time.Second {
				endPt := tail
				endPt.RecordedAt = refNow
				rawSegments[len(rawSegments)-1] = append(last, endPt)
			}
		}
	}

	segments := make([]ActivitySegment, 0, len(rawSegments))
	for _, grp := range rawSegments {
		coords := make([]PathCoordinate, 0, len(grp))
		var distM, maxSpeed, sumLat, sumLng float64
		for i, p := range grp {
			coords = append(coords, PathCoordinate{
				Latitude:   p.Latitude,
				Longitude:  p.Longitude,
				SpeedMPS:   p.SpeedMPS,
				RecordedAt: p.RecordedAt,
			})
			sumLat += p.Latitude
			sumLng += p.Longitude
			if p.SpeedMPS > maxSpeed {
				maxSpeed = p.SpeedMPS
			}
			if i > 0 {
				distM += HaversineMeters(grp[i-1].Latitude, grp[i-1].Longitude, p.Latitude, p.Longitude)
			}
		}
		start := grp[0].RecordedAt
		end := grp[len(grp)-1].RecordedAt
		durSec := int64(end.Sub(start).Seconds())
		avgSpeed := 0.0
		if durSec > 0 {
			avgSpeed = distM / float64(durSec)
		}
		act := grp[0].ActivityType
		isStop := act == "stationary" && durSec >= stopMinSec

		simplified := coords
		if !isStop && len(coords) > 4 {
			simplified = SimplifyPath(coords, 6.0)
		} else if isStop {
			simplified = []PathCoordinate{{
				Latitude:   sumLat / float64(len(grp)),
				Longitude:  sumLng / float64(len(grp)),
				SpeedMPS:   0,
				RecordedAt: start,
			}}
		}

		seg := ActivitySegment{
			ActivityType: act,
			StartedAt:    start,
			EndedAt:      end,
			DurationSec:  durSec,
			DistanceM:    math.Round(distM*10) / 10,
			AvgSpeedMPS:  math.Round(avgSpeed*100) / 100,
			MaxSpeedMPS:  math.Round(maxSpeed*100) / 100,
			IsStop:       isStop,
			CenterLat:    sumLat / float64(len(grp)),
			CenterLng:    sumLng / float64(len(grp)),
			Points:       simplified,
		}
		segments = append(segments, seg)

		if isStop {
			summary.StopCount++
		} else {
			summary.TotalDistanceM += distM
			switch act {
			case "walking":
				summary.WalkingDistanceM += distM
			case "running":
				summary.RunningDistanceM += distM
			case "cycling":
				summary.CyclingDistanceM += distM
			case "driving":
				summary.DrivingDistanceM += distM
			case "transit":
				summary.TransitDistanceM += distM
			}
		}
	}

	summary.WalkingDistanceM = math.Round(summary.WalkingDistanceM*10) / 10
	summary.RunningDistanceM = math.Round(summary.RunningDistanceM*10) / 10
	summary.CyclingDistanceM = math.Round(summary.CyclingDistanceM*10) / 10
	summary.DrivingDistanceM = math.Round(summary.DrivingDistanceM*10) / 10
	summary.TransitDistanceM = math.Round(summary.TransitDistanceM*10) / 10
	summary.TotalDistanceM = math.Round(summary.TotalDistanceM*10) / 10

	return segments, summary
}

func (s *Service) IngestBatch(ctx context.Context, userID uuid.UUID, raw []PointInput) (*LiveLocation, int, error) {
	if fake, err := s.ActiveFakeLocation(ctx, userID); err == nil && fake != nil {
		live, _, rErr := s.RefreshFakeLocation(ctx, userID, fake, true)
		if rErr != nil {
			return nil, 0, rErr
		}
		return live, len(raw), nil
	}

	cleaned := FilterLocationBatch(raw)
	if len(cleaned) == 0 {
		return nil, 0, nil
	}
	if len(cleaned) > 500 {
		cleaned = cleaned[len(cleaned)-500:]
	}

	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return nil, 0, err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	for _, p := range cleaned {
		if _, err := tx.Exec(ctx, `
			INSERT INTO location_points (
				user_id, geom, latitude, longitude, accuracy_m, altitude_m,
				speed_mps, heading_deg, activity_type, activity_confidence, recorded_at
			) VALUES (
				$1, ST_SetSRID(ST_MakePoint($3, $2), 4326)::geography, $2, $3, $4, $5, $6, $7, $8, $9, $10
			)
		`, userID, p.Latitude, p.Longitude, p.AccuracyM, p.AltitudeM, p.SpeedMPS, p.HeadingDeg, p.ActivityType, p.ActivityConfidence, p.RecordedAt); err != nil {
			return nil, 0, err
		}
	}

	latest := cleaned[len(cleaned)-1]
	if _, err := upsertLatest(ctx, tx, userID, latest, false); err != nil {
		return nil, 0, err
	}

	if err := tx.Commit(ctx); err != nil {
		return nil, 0, err
	}

	return &LiveLocation{
		Latitude:           latest.Latitude,
		Longitude:          latest.Longitude,
		AccuracyM:          latest.AccuracyM,
		AltitudeM:          latest.AltitudeM,
		SpeedMPS:           latest.SpeedMPS,
		HeadingDeg:         latest.HeadingDeg,
		ActivityType:       latest.ActivityType,
		ActivityConfidence: latest.ActivityConfidence,
		RecordedAt:         latest.RecordedAt,
	}, len(cleaned), nil
}

func upsertLatest(ctx context.Context, tx pgx.Tx, userID uuid.UUID, p PointInput, requested bool) (bool, error) {
	tag, err := tx.Exec(ctx, `
			INSERT INTO user_latest_locations AS old (
				user_id, geom, latitude, longitude, accuracy_m, altitude_m,
				speed_mps, heading_deg, activity_type, activity_confidence, recorded_at
			) VALUES (
				$1, ST_SetSRID(ST_MakePoint($3, $2), 4326)::geography, $2, $3, $4, $5, $6, $7, $8, $9, $10
			)
			ON CONFLICT (user_id) DO UPDATE SET
				geom = EXCLUDED.geom, latitude = EXCLUDED.latitude, longitude = EXCLUDED.longitude,
				accuracy_m = EXCLUDED.accuracy_m, altitude_m = EXCLUDED.altitude_m,
				speed_mps = EXCLUDED.speed_mps, heading_deg = EXCLUDED.heading_deg,
				activity_type = CASE WHEN $11 THEN old.activity_type ELSE EXCLUDED.activity_type END,
				activity_confidence = CASE WHEN $11 THEN old.activity_confidence ELSE EXCLUDED.activity_confidence END,
				activity_recorded_at = CASE WHEN $11 THEN COALESCE(old.activity_recorded_at, old.recorded_at) END,
				recorded_at = EXCLUDED.recorded_at, updated_at = NOW()
			WHERE EXCLUDED.recorded_at > old.recorded_at OR (NOT $12 AND EXCLUDED.recorded_at = old.recorded_at)
		`, userID, p.Latitude, p.Longitude, p.AccuracyM, p.AltitudeM, p.SpeedMPS, p.HeadingDeg, p.ActivityType, p.ActivityConfidence, p.RecordedAt,
		requested && p.ActivityType == "unknown", requested)
	return tag.RowsAffected() > 0, err
}

// GetGroupLive returns live locations and basic device info for members of a private group.
// Members who paused sharing globally or in this group have nil Location and nil Device.
func (s *Service) GetGroupLive(ctx context.Context, viewerID, groupID uuid.UUID) ([]GroupMemberLive, error) {
	isMember, err := s.privacy.IsGroupMember(ctx, viewerID, groupID)
	if err != nil {
		return nil, err
	}
	if !isMember {
		return nil, ErrForbidden
	}

	rows, err := s.pool.Query(ctx, `
		SELECT
			u.id, u.username, u.display_name, u.avatar_color, u.avatar_updated_at, gm.role,
			(u.id = $1 OR (u.global_sharing_enabled = TRUE AND (u.sharing_paused_until IS NULL OR u.sharing_paused_until <= NOW()) AND gm.sharing_enabled = TRUE)) AS visible,
			l.latitude, l.longitude, l.accuracy_m, l.altitude_m, l.speed_mps, l.heading_deg, l.activity_type, l.activity_confidence, l.recorded_at,
			d.device_id, d.device_model, d.os_name, d.os_version, d.app_version, d.battery_level, d.is_charging, d.low_power_mode, d.network_type, d.location_permission, d.updated_at,
			l.activity_recorded_at, d.battery_recorded_at,
			fl.enabled, fl.latitude, fl.longitude, fl.accuracy_m, fl.altitude_m, fl.activity_type,
			(fj.user_id IS NOT NULL) AS has_active_journey
		FROM group_members gm
		JOIN users u ON u.id = gm.user_id
		LEFT JOIN user_latest_locations l ON l.user_id = u.id
		LEFT JOIN device_status d ON d.user_id = u.id
		LEFT JOIN user_fake_locations fl ON fl.user_id = u.id
			AND u.role = 'admin'
			AND fl.enabled = TRUE
			AND (fl.expires_at IS NULL OR fl.expires_at > NOW())
		LEFT JOIN user_fake_journeys fj ON fj.user_id = u.id
			AND u.role = 'admin'
			AND fj.status = 'active'
		WHERE gm.group_id = $2 AND u.is_active = TRUE
		ORDER BY u.display_name ASC
	`, viewerID, groupID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	type pendingFakeRefresh struct {
		idx int
		uid uuid.UUID
		fl  FakeLocation
	}
	var staleFakes []pendingFakeRefresh
	now := time.Now().UTC()

	members := make([]GroupMemberLive, 0)
	for rows.Next() {
		var m GroupMemberLive
		var avatarUpdatedAt *time.Time
		var lat, lng, acc, alt, spd, hdg *float64
		var act, conf *string
		var recAt *time.Time

		var devID, devModel, osName, osVer, appVer, netType, locPerm *string
		var batt *int
		var charging, lowPow *bool
		var devUpdated, activityAt, batteryAt *time.Time

		var flEnabled *bool
		var flLat, flLng, flAcc, flAlt *float64
		var flAct *string
		var hasActiveJourney bool

		if err := rows.Scan(
			&m.UserID, &m.Username, &m.DisplayName, &m.AvatarColor, &avatarUpdatedAt, &m.Role, &m.SharingVisible,
			&lat, &lng, &acc, &alt, &spd, &hdg, &act, &conf, &recAt,
			&devID, &devModel, &osName, &osVer, &appVer, &batt, &charging, &lowPow, &netType, &locPerm, &devUpdated,
			&activityAt, &batteryAt,
			&flEnabled, &flLat, &flLng, &flAcc, &flAlt, &flAct,
			&hasActiveJourney,
		); err != nil {
			return nil, err
		}
		if avatarUpdatedAt != nil {
			m.AvatarURL = fmt.Sprintf("/api/v1/users/%s/avatar?v=%d", m.UserID.String(), avatarUpdatedAt.Unix())
		}
		m.AppVersion = derefStr(appVer)

		if m.SharingVisible {
			if lat != nil && lng != nil && recAt != nil {
				m.Location = &LiveLocation{
					Latitude:           *lat,
					Longitude:          *lng,
					AccuracyM:          derefFloat(acc),
					AltitudeM:          derefFloat(alt),
					SpeedMPS:           derefFloat(spd),
					HeadingDeg:         derefFloat(hdg),
					ActivityType:       NormalizeActivity(derefStr(act), derefFloat(spd)),
					ActivityConfidence: derefStr(conf),
					RecordedAt:         *recAt,
					ActivityRecordedAt: activityAt,
				}
				if derefStr(act) == "unknown" {
					m.Location.ActivityType = "unknown"
				}
			}
			if hasActiveJourney {
				if m.Location == nil || now.Sub(m.Location.RecordedAt) > 12*time.Second {
					staleFakes = append(staleFakes, pendingFakeRefresh{idx: len(members), uid: m.UserID, fl: FakeLocation{Enabled: true}})
				}
			} else if flEnabled != nil && *flEnabled && flLat != nil && flLng != nil {
				fl := FakeLocation{
					Enabled:      true,
					Latitude:     *flLat,
					Longitude:    *flLng,
					AccuracyM:    derefFloat(flAcc),
					AltitudeM:    derefFloat(flAlt),
					ActivityType: derefStr(flAct),
				}
				needsRefresh := m.Location == nil ||
					now.Sub(m.Location.RecordedAt) > fakeAutoHeartbeatInterval ||
					HaversineMeters(m.Location.Latitude, m.Location.Longitude, fl.Latitude, fl.Longitude) > 25
				if needsRefresh {
					staleFakes = append(staleFakes, pendingFakeRefresh{idx: len(members), uid: m.UserID, fl: fl})
				}
			}
			if devUpdated != nil {
				m.Device = &devices.DeviceStatus{
					DeviceID:           derefStr(devID),
					DeviceModel:        devices.FriendlyModel(derefStr(devModel)),
					OSName:             derefStr(osName),
					OSVersion:          derefStr(osVer),
					AppVersion:         derefStr(appVer),
					BatteryLevel:       derefInt(batt, -1),
					IsCharging:         derefBool(charging),
					LowPowerMode:       derefBool(lowPow),
					NetworkType:        derefStr(netType),
					LocationPermission: derefStr(locPerm),
					UpdatedAt:          *devUpdated,
					BatteryRecordedAt:  batteryAt,
				}
			}
		}
		members = append(members, m)
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	rows.Close()

	for _, sf := range staleFakes {
		if live, _, rErr := s.RefreshFakeLocation(ctx, sf.uid, &sf.fl, true); rErr == nil && live != nil {
			members[sf.idx].Location = live
		}
	}

	s.annotateLivePlaces(ctx, members)
	return members, nil
}

// annotateLivePlaces names where each visible member is. Lookups that don't fit the short budget
// finish in the background and show up on the next refresh.
func (s *Service) annotateLivePlaces(ctx context.Context, members []GroupMemberLive) {
	if s.places == nil {
		return
	}
	wants := func(l *LiveLocation) bool {
		return l != nil && l.ActivityType != "driving" && l.ActivityType != "transit"
	}
	coords := make([]places.LatLng, 0, len(members))
	for _, m := range members {
		if wants(m.Location) {
			coords = append(coords, places.LatLng{Lat: m.Location.Latitude, Lng: m.Location.Longitude})
		}
	}
	if len(coords) == 0 {
		return
	}
	found, _ := s.places.Resolve(ctx, coords, liveLookupBudget)
	for i := range members {
		if l := members[i].Location; wants(l) {
			l.Place = found[places.CellKey(l.Latitude, l.Longitude)]
		}
	}
}

func (s *Service) GetMemberHistory(ctx context.Context, viewerID, groupID, subjectID uuid.UUID, from, to time.Time) (*MemberHistoryResponse, error) {
	return s.GetMemberHistoryForDays(ctx, viewerID, groupID, subjectID, from, to, s.historyDays)
}

func (s *Service) GetMemberHistoryForDays(ctx context.Context, viewerID, groupID, subjectID uuid.UUID, from, to time.Time, maxDays int) (*MemberHistoryResponse, error) {
	allowed, err := s.privacy.CanViewUserTelemetry(ctx, viewerID, subjectID, &groupID)
	if err != nil {
		return nil, err
	}
	if !allowed {
		return nil, ErrForbidden
	}

	if maxDays < 1 || maxDays > s.historyDays {
		maxDays = s.historyDays
	}
	from, to = HistoryWindow(from, to, time.Now().UTC(), maxDays)
	pts, err := s.loadPoints(ctx, subjectID, from, to)
	if err != nil {
		return nil, err
	}

	now := time.Now().UTC()
	refNow := time.Time{}
	if now.Sub(to).Abs() <= 5*time.Minute {
		refNow = to
	}
	segments, summary := BuildActivitySegmentsAt(pts, refNow)
	hist := &MemberHistoryResponse{
		UserID:      subjectID,
		From:        from,
		To:          to,
		Summary:     summary,
		Segments:    segments,
		Timeline:    BuildTimeline(segments, now),
		HistoryDays: maxDays,
	}
	s.annotatePlaces(ctx, hist)
	return hist, nil
}

// loadPoints reads someone's points between from and to in time order (the newest
// maxHistoryPoints of them).
// LoadPointsWindow exposes chronological stored points for a user in [from, to] (capped at maxHistoryPoints).
func (s *Service) LoadPointsWindow(ctx context.Context, userID uuid.UUID, from, to time.Time) ([]PointInput, error) {
	return s.loadPoints(ctx, userID, from, to)
}

func (s *Service) loadPoints(ctx context.Context, userID uuid.UUID, from, to time.Time) ([]PointInput, error) {
	// Newest first so a very active member loses their oldest days, not today.
	rows, err := s.pool.Query(ctx, `
		SELECT latitude, longitude, accuracy_m, altitude_m, speed_mps, heading_deg, activity_type, activity_confidence, recorded_at
		FROM (
			SELECT latitude, longitude, accuracy_m, altitude_m, speed_mps, heading_deg, activity_type, activity_confidence, recorded_at
			FROM location_points
			WHERE user_id = $1 AND recorded_at >= $2 AND recorded_at <= $3
			ORDER BY recorded_at DESC
			LIMIT $4
		) recent
		ORDER BY recorded_at ASC
	`, userID, from, to, maxHistoryPoints)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	pts := make([]PointInput, 0)
	for rows.Next() {
		var p PointInput
		if err := rows.Scan(&p.Latitude, &p.Longitude, &p.AccuracyM, &p.AltitudeM, &p.SpeedMPS, &p.HeadingDeg, &p.ActivityType, &p.ActivityConfidence, &p.RecordedAt); err != nil {
			return nil, err
		}
		// Older points may still say cycling/transit.
		p.ActivityType = NormalizeActivity(p.ActivityType, p.SpeedMPS)
		pts = append(pts, p)
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	return pts, nil
}

func (s *Service) DeleteOwnHistory(ctx context.Context, userID uuid.UUID, before *time.Time) (int64, error) {
	if before == nil {
		tag, err := s.pool.Exec(ctx, `DELETE FROM location_points WHERE user_id = $1`, userID)
		if err != nil {
			return 0, err
		}
		_, _ = s.pool.Exec(ctx, `DELETE FROM user_latest_locations WHERE user_id = $1`, userID)
		s.invalidateEncounterCache(userID)
		if fake, fErr := s.ActiveFakeLocation(ctx, userID); fErr == nil && fake != nil {
			_, _, _ = s.RefreshFakeLocation(ctx, userID, fake, true)
		}
		return tag.RowsAffected(), nil
	}
	tag, err := s.pool.Exec(ctx, `DELETE FROM location_points WHERE user_id = $1 AND recorded_at <= $2`, userID, *before)
	if err != nil {
		return 0, err
	}
	s.invalidateEncounterCache(userID)
	return tag.RowsAffected(), nil
}

func (s *Service) PurgeExpiredHistory(ctx context.Context, retentionDays int) (int64, error) {
	cutoff := time.Now().UTC().AddDate(0, 0, -retentionDays)
	tag, err := s.pool.Exec(ctx, `DELETE FROM location_points WHERE recorded_at < $1`, cutoff)
	if err != nil {
		return 0, fmt.Errorf("purge location_points: %w", err)
	}
	_, _ = s.pool.Exec(ctx, `DELETE FROM bubble_events WHERE triggered_at < $1`, cutoff)
	return tag.RowsAffected(), nil
}

// PurgeExpiredHistoryTiered purges points beyond proDays for everyone and beyond freeDays
// for users not in proUserIDs (used when Sanka Cloud billing is enabled).
func (s *Service) PurgeExpiredHistoryTiered(ctx context.Context, freeDays, proDays int, proUserIDs []uuid.UUID) (int64, error) {
	total, err := s.PurgeExpiredHistory(ctx, proDays)
	if err != nil {
		return 0, err
	}
	if freeDays >= proDays {
		return total, nil
	}
	freeCutoff := time.Now().UTC().AddDate(0, 0, -freeDays)
	var tagTotal int64
	if len(proUserIDs) == 0 {
		tag, err := s.pool.Exec(ctx, `DELETE FROM location_points WHERE recorded_at < $1`, freeCutoff)
		if err != nil {
			return total, fmt.Errorf("purge free location_points: %w", err)
		}
		tagTotal = tag.RowsAffected()
	} else {
		tag, err := s.pool.Exec(ctx, `DELETE FROM location_points WHERE recorded_at < $1 AND NOT (user_id = ANY($2))`, freeCutoff, proUserIDs)
		if err != nil {
			return total, fmt.Errorf("purge free location_points: %w", err)
		}
		tagTotal = tag.RowsAffected()
	}
	return total + tagTotal, nil
}

// PurgeExpiredHistoryThreeTier purges points beyond proDays (90d) for everyone, beyond plusDays
// (30d) for users not in proUserIDs, and beyond freeDays (2d) for users in neither proUserIDs
// nor plusUserIDs.
func (s *Service) PurgeExpiredHistoryThreeTier(ctx context.Context, freeDays, plusDays, proDays int, plusUserIDs, proUserIDs []uuid.UUID) (int64, error) {
	total, err := s.PurgeExpiredHistory(ctx, proDays)
	if err != nil {
		return 0, err
	}
	now := time.Now().UTC()

	if plusDays < proDays {
		plusCutoff := now.AddDate(0, 0, -plusDays)
		var tagTotal int64
		if len(proUserIDs) == 0 {
			tag, err := s.pool.Exec(ctx, `DELETE FROM location_points WHERE recorded_at < $1`, plusCutoff)
			if err != nil {
				return total, fmt.Errorf("purge plus location_points: %w", err)
			}
			tagTotal = tag.RowsAffected()
		} else {
			tag, err := s.pool.Exec(ctx, `DELETE FROM location_points WHERE recorded_at < $1 AND NOT (user_id = ANY($2))`, plusCutoff, proUserIDs)
			if err != nil {
				return total, fmt.Errorf("purge plus location_points: %w", err)
			}
			tagTotal = tag.RowsAffected()
		}
		total += tagTotal
	}

	if freeDays < plusDays {
		freeCutoff := now.AddDate(0, 0, -freeDays)
		keep := make([]uuid.UUID, 0, len(proUserIDs)+len(plusUserIDs))
		keep = append(keep, proUserIDs...)
		keep = append(keep, plusUserIDs...)
		var tagTotal int64
		if len(keep) == 0 {
			tag, err := s.pool.Exec(ctx, `DELETE FROM location_points WHERE recorded_at < $1`, freeCutoff)
			if err != nil {
				return total, fmt.Errorf("purge free location_points: %w", err)
			}
			tagTotal = tag.RowsAffected()
		} else {
			tag, err := s.pool.Exec(ctx, `DELETE FROM location_points WHERE recorded_at < $1 AND NOT (user_id = ANY($2))`, freeCutoff, keep)
			if err != nil {
				return total, fmt.Errorf("purge free location_points: %w", err)
			}
			tagTotal = tag.RowsAffected()
		}
		total += tagTotal
	}

	return total, nil
}

func (s *Service) StartThreeTierRetentionWorker(
	ctx context.Context,
	limitsFn func() (freeDays, plusDays, proDays int),
	interval time.Duration,
	bucketsFn func(context.Context) (proIDs []uuid.UUID, plusIDs []uuid.UUID, err error),
) {
	go func() {
		ticker := time.NewTicker(interval)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
				freeDays, plusDays, proDays := limitsFn()
				proIDs, plusIDs, err := bucketsFn(ctx)
				if err != nil {
					slog.Error("tiered retention lookup failed; falling back to pro retention", "error", err)
					_, _ = s.PurgeExpiredHistory(ctx, proDays)
					continue
				}
				deleted, err := s.PurgeExpiredHistoryThreeTier(ctx, freeDays, plusDays, proDays, plusIDs, proIDs)
				if err != nil {
					slog.Error("tiered retention purge failed", "error", err)
				} else if deleted > 0 {
					slog.Info("tiered retention purge completed", "deleted_points", deleted, "free_days", freeDays, "plus_days", plusDays, "pro_days", proDays)
				}
			}
		}
	}()
}

func (s *Service) StartTieredRetentionWorker(ctx context.Context, freeDays, proDays int, interval time.Duration, proIDsFn func(context.Context) ([]uuid.UUID, error)) {
	go func() {
		ticker := time.NewTicker(interval)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
				proIDs, err := proIDsFn(ctx)
				if err != nil {
					slog.Error("tiered retention pro lookup failed; falling back to pro retention", "error", err)
					_, _ = s.PurgeExpiredHistory(ctx, proDays)
					continue
				}
				deleted, err := s.PurgeExpiredHistoryTiered(ctx, freeDays, proDays, proIDs)
				if err != nil {
					slog.Error("tiered retention purge failed", "error", err)
				} else if deleted > 0 {
					slog.Info("tiered retention purge completed", "deleted_points", deleted, "free_days", freeDays, "pro_days", proDays)
				}
			}
		}
	}()
}

func (s *Service) StartRetentionWorker(ctx context.Context, retentionDays int, interval time.Duration) {
	go func() {
		ticker := time.NewTicker(interval)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
				deleted, err := s.PurgeExpiredHistory(ctx, retentionDays)
				if err != nil {
					slog.Error("retention purge failed", "error", err)
				} else if deleted > 0 {
					slog.Info("retention purge completed", "deleted_points", deleted, "retention_days", retentionDays)
				}
			}
		}
	}()
}

func derefFloat(v *float64) float64 {
	if v == nil {
		return 0
	}
	return *v
}

func derefStr(v *string) string {
	if v == nil {
		return ""
	}
	return *v
}

func derefInt(v *int, fallback int) int {
	if v == nil {
		return fallback
	}
	return *v
}

func derefBool(v *bool) bool {
	if v == nil {
		return false
	}
	return *v
}
