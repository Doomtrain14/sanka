package safety

import (
	"context"
	"errors"
	"fmt"
	"math"
	"strings"
	"time"

	"github.com/Doomtrain14/sanka/backend/internal/billing"
	"github.com/Doomtrain14/sanka/backend/internal/inbox"
	"github.com/Doomtrain14/sanka/backend/internal/locations"
	"github.com/Doomtrain14/sanka/backend/internal/privacy"
	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

const (
	batteryAlertCooldown    = 3 * time.Hour
	inactivityAlertCooldown = 12 * time.Hour
	highSpeedAlertCooldown  = 30 * time.Minute

	defaultBatteryThreshold = 15
	defaultInactivityHours  = 12
	defaultHighSpeedKMH     = 120
)

type AlertPrefs struct {
	LowBatteryEnabled   bool `json:"low_battery_enabled"`
	LowBatteryThreshold int  `json:"low_battery_threshold"`
	InactivityEnabled   bool `json:"inactivity_enabled"`
	InactivityHours     int  `json:"inactivity_hours"`
	HighSpeedEnabled    bool `json:"high_speed_enabled"`
	HighSpeedKMH        int  `json:"high_speed_kmh"`
}

func DefaultAlertPrefs() AlertPrefs {
	return AlertPrefs{
		LowBatteryEnabled:   true,
		LowBatteryThreshold: defaultBatteryThreshold,
		InactivityEnabled:   true,
		InactivityHours:     defaultInactivityHours,
		HighSpeedEnabled:    true,
		HighSpeedKMH:        defaultHighSpeedKMH,
	}
}

func clampPrefs(p AlertPrefs) AlertPrefs {
	if p.LowBatteryThreshold < 5 {
		p.LowBatteryThreshold = 5
	} else if p.LowBatteryThreshold > 50 {
		p.LowBatteryThreshold = 50
	}
	if p.InactivityHours < 2 {
		p.InactivityHours = 2
	} else if p.InactivityHours > 72 {
		p.InactivityHours = 72
	}
	if p.HighSpeedKMH < 40 {
		p.HighSpeedKMH = 40
	} else if p.HighSpeedKMH > 200 {
		p.HighSpeedKMH = 200
	}
	return p
}

// DispatchedAlert is a single notification ready to store in Inbox and push over WS/APNs/FCM.
type DispatchedAlert struct {
	RecipientID uuid.UUID
	SubjectID   uuid.UUID
	Type        string
	Title       string
	Body        string
	Data        map[string]string
	Priority    bool
}

type SOSEvent struct {
	ID            uuid.UUID  `json:"id"`
	UserID        uuid.UUID  `json:"user_id"`
	GroupID       *uuid.UUID `json:"group_id,omitempty"`
	Latitude      *float64   `json:"latitude,omitempty"`
	Longitude     *float64   `json:"longitude,omitempty"`
	Message       string     `json:"message,omitempty"`
	Priority      bool       `json:"priority"`
	NotifiedCount int        `json:"notified_count"`
	CreatedAt     time.Time  `json:"created_at"`
}

type DrivingTripSummary struct {
	StartedAt    time.Time `json:"started_at"`
	EndedAt      time.Time `json:"ended_at"`
	DurationSec  int64     `json:"duration_sec"`
	DistanceM    float64   `json:"distance_m"`
	AvgSpeedKMH  float64   `json:"avg_speed_kmh"`
	TopSpeedKMH  float64   `json:"top_speed_kmh"`
	HighSpeedHit bool      `json:"high_speed_hit"`
	HardBrakes   int       `json:"hard_brakes"`
	HardAccels   int       `json:"hard_accels"`
}

type DrivingSummary struct {
	Days             int                  `json:"days"`
	SpeedLimitKMH    int                  `json:"speed_limit_kmh"`
	TripCount        int                  `json:"trip_count"`
	TotalDistanceM   float64              `json:"total_distance_m"`
	TotalDurationSec int64                `json:"total_duration_sec"`
	AvgSpeedKMH      float64              `json:"avg_speed_kmh"`
	TopSpeedKMH      float64              `json:"top_speed_kmh"`
	HighSpeedEvents  int                  `json:"high_speed_events"`
	HardBrakeEvents  int                  `json:"hard_brake_events"`
	HardAccelEvents  int                  `json:"hard_accel_events"`
	Score            int                  `json:"score"`
	RecentTrips      []DrivingTripSummary `json:"recent_trips"`
}

type Service struct {
	pool    *pgxpool.Pool
	privacy *privacy.Service
	billing *billing.Service
	locs    *locations.Service
}

func NewService(pool *pgxpool.Pool, priv *privacy.Service, bill *billing.Service, locs *locations.Service) *Service {
	return &Service{pool: pool, privacy: priv, billing: bill, locs: locs}
}

func (s *Service) GetPrefs(ctx context.Context, userID uuid.UUID) (AlertPrefs, error) {
	p := DefaultAlertPrefs()
	err := s.pool.QueryRow(ctx, `
		SELECT low_battery_enabled, low_battery_threshold, inactivity_enabled, inactivity_hours, high_speed_enabled, high_speed_kmh
		FROM user_safety_alert_prefs
		WHERE user_id = $1
	`, userID).Scan(
		&p.LowBatteryEnabled, &p.LowBatteryThreshold,
		&p.InactivityEnabled, &p.InactivityHours,
		&p.HighSpeedEnabled, &p.HighSpeedKMH,
	)
	if errors.Is(err, pgx.ErrNoRows) {
		return p, nil
	}
	return p, err
}

func (s *Service) UpdatePrefs(ctx context.Context, userID uuid.UUID, in AlertPrefs) (AlertPrefs, error) {
	p := clampPrefs(in)
	_, err := s.pool.Exec(ctx, `
		INSERT INTO user_safety_alert_prefs (
			user_id, low_battery_enabled, low_battery_threshold,
			inactivity_enabled, inactivity_hours,
			high_speed_enabled, high_speed_kmh, updated_at
		) VALUES ($1,$2,$3,$4,$5,$6,$7,NOW())
		ON CONFLICT (user_id) DO UPDATE SET
			low_battery_enabled   = EXCLUDED.low_battery_enabled,
			low_battery_threshold = EXCLUDED.low_battery_threshold,
			inactivity_enabled    = EXCLUDED.inactivity_enabled,
			inactivity_hours      = EXCLUDED.inactivity_hours,
			high_speed_enabled    = EXCLUDED.high_speed_enabled,
			high_speed_kmh        = EXCLUDED.high_speed_kmh,
			updated_at            = NOW()
	`, userID, p.LowBatteryEnabled, p.LowBatteryThreshold, p.InactivityEnabled, p.InactivityHours, p.HighSpeedEnabled, p.HighSpeedKMH)
	return p, err
}

func (s *Service) userDisplayName(ctx context.Context, userID uuid.UUID) string {
	var name string
	if err := s.pool.QueryRow(ctx, `SELECT display_name FROM users WHERE id = $1`, userID).Scan(&name); err == nil && strings.TrimSpace(name) != "" {
		return strings.TrimSpace(name)
	}
	return "A group member"
}

func (s *Service) claimCooldown(ctx context.Context, recipientID, subjectID uuid.UUID, alertType string, cooldown time.Duration) bool {
	var sent bool
	err := s.pool.QueryRow(ctx, `
		INSERT INTO safety_alert_cooldowns (recipient_user_id, subject_user_id, alert_type, last_sent_at)
		VALUES ($1, $2, $3, NOW())
		ON CONFLICT (recipient_user_id, subject_user_id, alert_type) DO UPDATE
			SET last_sent_at = NOW()
			WHERE safety_alert_cooldowns.last_sent_at <= NOW() - $4::interval
		RETURNING TRUE
	`, recipientID, subjectID, alertType, cooldown).Scan(&sent)
	return err == nil && sent
}

func (s *Service) viewerCanBatteryAlerts(ctx context.Context, viewerID uuid.UUID) bool {
	if s.billing == nil || !s.billing.Enabled() {
		return true
	}
	ent, err := s.billing.GetEntitlements(ctx, viewerID)
	return err == nil && ent.CanBatteryAlerts
}

func (s *Service) viewerCanDrivingReports(ctx context.Context, viewerID uuid.UUID) bool {
	if s.billing == nil || !s.billing.Enabled() {
		return true
	}
	ent, err := s.billing.GetEntitlements(ctx, viewerID)
	return err == nil && ent.CanDrivingReports
}

// EvaluateBattery checks if a member's phone battery dropped below any entitled groupmate's threshold.
func (s *Service) EvaluateBattery(ctx context.Context, subjectID uuid.UUID, batteryLevel int, isCharging bool) []DispatchedAlert {
	if batteryLevel < 0 {
		return nil
	}
	if isCharging || batteryLevel >= 35 {
		_, _ = s.pool.Exec(ctx, `DELETE FROM safety_alert_cooldowns WHERE subject_user_id = $1 AND alert_type = 'battery_low'`, subjectID)
		return nil
	}
	if batteryLevel > 50 {
		return nil
	}

	viewers, err := s.privacy.EligibleViewersForSubject(ctx, subjectID)
	if err != nil || len(viewers) == 0 {
		return nil
	}
	name := s.userDisplayName(ctx, subjectID)
	var out []DispatchedAlert
	for vid := range viewers {
		if vid == subjectID {
			continue
		}
		if !s.viewerCanBatteryAlerts(ctx, vid) {
			continue
		}
		prefs, err := s.GetPrefs(ctx, vid)
		if err != nil || !prefs.LowBatteryEnabled || batteryLevel > prefs.LowBatteryThreshold {
			continue
		}
		if !s.claimCooldown(ctx, vid, subjectID, "battery_low", batteryAlertCooldown) {
			continue
		}
		out = append(out, DispatchedAlert{
			RecipientID: vid,
			SubjectID:   subjectID,
			Type:        inbox.TypeBatteryAlert,
			Title:       fmt.Sprintf("%s's battery is low", name),
			Body:        fmt.Sprintf("%s's phone is at %d%% and not charging.", name, batteryLevel),
			Data: map[string]string{
				"subject_user_id": subjectID.String(),
				"battery_level":   fmt.Sprintf("%d", batteryLevel),
			},
		})
	}
	return out
}

// EvaluateHighSpeed inspects a freshly ingested batch for excessive driving speed and alerts
// Sanka Pro groupmates who enabled high-speed driving alerts.
func (s *Service) EvaluateHighSpeed(ctx context.Context, subjectID uuid.UUID, points []locations.PointInput) []DispatchedAlert {
	if len(points) == 0 {
		return nil
	}
	var peakKMH float64
	var peakPt locations.PointInput
	for _, p := range points {
		act := locations.NormalizeActivity(p.ActivityType, p.SpeedMPS)
		if act != "driving" || p.AccuracyM > 65 {
			continue
		}
		kmh := p.SpeedMPS * 3.6
		if kmh > peakKMH && kmh <= 260 {
			peakKMH = kmh
			peakPt = p
		}
	}
	if peakKMH < 40 {
		return nil
	}

	viewers, err := s.privacy.EligibleViewersForSubject(ctx, subjectID)
	if err != nil || len(viewers) == 0 {
		return nil
	}
	name := s.userDisplayName(ctx, subjectID)
	rounded := int(math.Round(peakKMH))
	var out []DispatchedAlert
	for vid := range viewers {
		if vid == subjectID {
			continue
		}
		if !s.viewerCanDrivingReports(ctx, vid) {
			continue
		}
		prefs, err := s.GetPrefs(ctx, vid)
		if err != nil || !prefs.HighSpeedEnabled || peakKMH < float64(prefs.HighSpeedKMH) {
			continue
		}
		if !s.claimCooldown(ctx, vid, subjectID, "high_speed", highSpeedAlertCooldown) {
			continue
		}
		out = append(out, DispatchedAlert{
			RecipientID: vid,
			SubjectID:   subjectID,
			Type:        inbox.TypeSpeedAlert,
			Title:       fmt.Sprintf("High speed alert • %s", name),
			Body:        fmt.Sprintf("%s reached %d km/h while driving.", name, rounded),
			Data: map[string]string{
				"subject_user_id": subjectID.String(),
				"speed_kmh":       fmt.Sprintf("%d", rounded),
				"latitude":        fmt.Sprintf("%.6f", peakPt.Latitude),
				"longitude":       fmt.Sprintf("%.6f", peakPt.Longitude),
			},
		})
	}
	return out
}

// EvaluateInactivity scans active sharing users whose phone has been silent for at least 2 hours
// (and at most 7 days) and notifies entitled groupmates whose inactivity_hours threshold elapsed.
func (s *Service) EvaluateInactivity(ctx context.Context) []DispatchedAlert {
	rows, err := s.pool.Query(ctx, `
		SELECT u.id, u.display_name, GREATEST(COALESCE(l.recorded_at, d.updated_at), COALESCE(d.updated_at, l.recorded_at)) AS last_seen
		FROM users u
		LEFT JOIN user_latest_locations l ON l.user_id = u.id
		LEFT JOIN device_status d ON d.user_id = u.id
		WHERE u.is_active = TRUE
		  AND u.global_sharing_enabled = TRUE
		  AND (u.sharing_paused_until IS NULL OR u.sharing_paused_until <= NOW())
		  AND COALESCE(l.recorded_at, d.updated_at) IS NOT NULL
		  AND GREATEST(COALESCE(l.recorded_at, d.updated_at), COALESCE(d.updated_at, l.recorded_at)) <= NOW() - INTERVAL '2 hours'
		  AND GREATEST(COALESCE(l.recorded_at, d.updated_at), COALESCE(d.updated_at, l.recorded_at)) >= NOW() - INTERVAL '7 days'
	`)
	if err != nil {
		return nil
	}
	type staleSubject struct {
		id       uuid.UUID
		name     string
		lastSeen time.Time
	}
	var subjects []staleSubject
	for rows.Next() {
		var sub staleSubject
		if err := rows.Scan(&sub.id, &sub.name, &sub.lastSeen); err == nil {
			subjects = append(subjects, sub)
		}
	}
	rows.Close()

	now := time.Now().UTC()
	var out []DispatchedAlert
	for _, sub := range subjects {
		silentHours := int(now.Sub(sub.lastSeen).Hours())
		viewers, err := s.privacy.EligibleViewersForSubject(ctx, sub.id)
		if err != nil || len(viewers) == 0 {
			continue
		}
		for vid := range viewers {
			if vid == sub.id {
				continue
			}
			if !s.viewerCanBatteryAlerts(ctx, vid) {
				continue
			}
			prefs, err := s.GetPrefs(ctx, vid)
			if err != nil || !prefs.InactivityEnabled || silentHours < prefs.InactivityHours {
				continue
			}
			if !s.claimCooldown(ctx, vid, sub.id, "inactivity", inactivityAlertCooldown) {
				continue
			}
			out = append(out, DispatchedAlert{
				RecipientID: vid,
				SubjectID:   sub.id,
				Type:        inbox.TypeInactivityAlert,
				Title:       fmt.Sprintf("No check-in from %s", sub.name),
				Body:        fmt.Sprintf("%s's phone hasn't checked in for %d hours.", sub.name, silentHours),
				Data: map[string]string{
					"subject_user_id": sub.id.String(),
					"silent_hours":    fmt.Sprintf("%d", silentHours),
				},
			})
		}
	}
	return out
}

// StartInactivityWorker periodically checks for silent devices and dispatches inactivity alerts.
func (s *Service) StartInactivityWorker(ctx context.Context, interval time.Duration, onAlerts func(context.Context, []DispatchedAlert)) {
	if interval <= 0 {
		interval = 15 * time.Minute
	}
	go func() {
		ticker := time.NewTicker(interval)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
				alerts := s.EvaluateInactivity(ctx)
				if len(alerts) > 0 && onAlerts != nil {
					onAlerts(ctx, alerts)
				}
			}
		}
	}()
}

// TriggerSOS sends an SOS emergency alert to the sender's selected circle (or all circles).
// Basic SOS is always available on Free; Sanka Plus / Pro send Priority SOS with live pin details.
func (s *Service) TriggerSOS(ctx context.Context, senderID uuid.UUID, groupID *uuid.UUID, lat, lng *float64, rawMessage string) (*SOSEvent, []DispatchedAlert, error) {
	if groupID != nil && *groupID != uuid.Nil {
		isMember, err := s.privacy.IsGroupMember(ctx, senderID, *groupID)
		if err != nil {
			return nil, nil, err
		}
		if !isMember {
			return nil, nil, locations.ErrForbidden
		}
	}

	priority := false
	if s.billing == nil || !s.billing.Enabled() {
		priority = true
	} else if ent, err := s.billing.GetEntitlements(ctx, senderID); err == nil {
		priority = ent.CanPrioritySOS
	}

	if lat == nil || lng == nil {
		var lLat, lLng float64
		if err := s.pool.QueryRow(ctx, `SELECT latitude, longitude FROM user_latest_locations WHERE user_id = $1`, senderID).Scan(&lLat, &lLng); err == nil {
			lat, lng = &lLat, &lLng
		}
	}

	msg := strings.TrimSpace(rawMessage)
	if len(msg) > 200 {
		msg = msg[:200]
	}

	var ev SOSEvent
	ev.UserID = senderID
	ev.GroupID = groupID
	ev.Latitude = lat
	ev.Longitude = lng
	ev.Message = msg
	ev.Priority = priority
	if err := s.pool.QueryRow(ctx, `
		INSERT INTO sos_events (user_id, group_id, latitude, longitude, message, priority)
		VALUES ($1, $2, $3, $4, $5, $6)
		RETURNING id, created_at
	`, senderID, groupID, lat, lng, msg, priority).Scan(&ev.ID, &ev.CreatedAt); err != nil {
		return nil, nil, err
	}

	var rows pgx.Rows
	var err error
	if groupID != nil && *groupID != uuid.Nil {
		rows, err = s.pool.Query(ctx, `
			SELECT DISTINCT gm.user_id
			FROM group_members gm
			JOIN users u ON u.id = gm.user_id
			WHERE gm.group_id = $1 AND gm.user_id <> $2 AND u.is_active = TRUE
		`, *groupID, senderID)
	} else {
		rows, err = s.pool.Query(ctx, `
			SELECT DISTINCT gm2.user_id
			FROM group_members gm1
			JOIN group_members gm2 ON gm2.group_id = gm1.group_id
			JOIN users u ON u.id = gm2.user_id
			WHERE gm1.user_id = $1 AND gm2.user_id <> $1 AND u.is_active = TRUE
		`, senderID)
	}
	if err != nil {
		return &ev, nil, err
	}
	defer rows.Close()

	var recipients []uuid.UUID
	for rows.Next() {
		var rid uuid.UUID
		if err := rows.Scan(&rid); err == nil {
			recipients = append(recipients, rid)
		}
	}
	ev.NotifiedCount = len(recipients)

	senderName := s.userDisplayName(ctx, senderID)
	title := fmt.Sprintf("SOS • %s needs help", senderName)
	if priority {
		title = fmt.Sprintf("PRIORITY SOS • %s needs help", senderName)
	}
	body := fmt.Sprintf("%s triggered an emergency SOS alert.", senderName)
	if msg != "" {
		body = fmt.Sprintf("%s: %s", senderName, msg)
	}

	data := map[string]string{
		"sos_id":          ev.ID.String(),
		"subject_user_id": senderID.String(),
		"priority":        fmt.Sprintf("%t", priority),
	}
	if groupID != nil && *groupID != uuid.Nil {
		data["group_id"] = groupID.String()
	}
	if lat != nil && lng != nil {
		data["latitude"] = fmt.Sprintf("%.6f", *lat)
		data["longitude"] = fmt.Sprintf("%.6f", *lng)
	}

	alerts := make([]DispatchedAlert, 0, len(recipients))
	for _, rid := range recipients {
		cp := make(map[string]string, len(data))
		for k, v := range data {
			cp[k] = v
		}
		alerts = append(alerts, DispatchedAlert{
			RecipientID: rid,
			SubjectID:   senderID,
			Type:        inbox.TypeSOSAlert,
			Title:       title,
			Body:        body,
			Data:        cp,
			Priority:    priority,
		})
	}
	return &ev, alerts, nil
}

// ComputeDrivingSummary analyzes chronological location points into a Driving Safety Score,
// top/average speeds, high-speed events, hard braking/acceleration counts, and recent drives.
func ComputeDrivingSummary(points []locations.PointInput, speedLimitKMH int, days int) DrivingSummary {
	if speedLimitKMH < 40 {
		speedLimitKMH = defaultHighSpeedKMH
	}
	summary := DrivingSummary{
		Days:          days,
		SpeedLimitKMH: speedLimitKMH,
		Score:         100,
		RecentTrips:   []DrivingTripSummary{},
	}
	if len(points) == 0 {
		return summary
	}

	segs, _ := locations.BuildActivitySegments(points)
	limitMPS := float64(speedLimitKMH) / 3.6
	var allTrips []DrivingTripSummary

	for _, seg := range segs {
		if seg.ActivityType != "driving" || seg.IsStop {
			continue
		}
		if seg.DistanceM < 150 && seg.DurationSec < 45 {
			continue
		}
		topMPS := seg.MaxSpeedMPS
		hardBrakes := 0
		hardAccels := 0
		var prev *locations.PointInput
		for i := range points {
			pt := &points[i]
			if pt.RecordedAt.Before(seg.StartedAt) {
				continue
			}
			if pt.RecordedAt.After(seg.EndedAt) {
				break
			}
			if pt.SpeedMPS > topMPS {
				topMPS = pt.SpeedMPS
			}
			if prev != nil {
				dt := pt.RecordedAt.Sub(prev.RecordedAt).Seconds()
				if dt >= 1.0 && dt <= 15.0 {
					accel := (pt.SpeedMPS - prev.SpeedMPS) / dt
					if accel <= -4.0 {
						hardBrakes++
					} else if accel >= 3.5 {
						hardAccels++
					}
				}
			}
			prev = pt
		}

		highSpeedHit := topMPS >= limitMPS
		if highSpeedHit {
			summary.HighSpeedEvents++
		}
		summary.HardBrakeEvents += hardBrakes
		summary.HardAccelEvents += hardAccels
		summary.TripCount++
		summary.TotalDistanceM += seg.DistanceM
		summary.TotalDurationSec += seg.DurationSec
		topKMH := math.Round(topMPS*3.6*10) / 10
		if topKMH > summary.TopSpeedKMH {
			summary.TopSpeedKMH = topKMH
		}

		allTrips = append(allTrips, DrivingTripSummary{
			StartedAt:    seg.StartedAt,
			EndedAt:      seg.EndedAt,
			DurationSec:  seg.DurationSec,
			DistanceM:    math.Round(seg.DistanceM*10) / 10,
			AvgSpeedKMH:  math.Round(seg.AvgSpeedMPS*3.6*10) / 10,
			TopSpeedKMH:  topKMH,
			HighSpeedHit: highSpeedHit,
			HardBrakes:   hardBrakes,
			HardAccels:   hardAccels,
		})
	}

	summary.TotalDistanceM = math.Round(summary.TotalDistanceM*10) / 10
	if summary.TotalDurationSec > 0 {
		summary.AvgSpeedKMH = math.Round((summary.TotalDistanceM/float64(summary.TotalDurationSec))*3.6*10) / 10
	}

	if summary.TripCount > 0 {
		penalty := summary.HighSpeedEvents*8 + summary.HardBrakeEvents*4 + summary.HardAccelEvents*3
		score := 100 - penalty
		if score < 40 {
			score = 40
		}
		summary.Score = score
	}

	for i := len(allTrips) - 1; i >= 0 && len(summary.RecentTrips) < 10; i-- {
		summary.RecentTrips = append(summary.RecentTrips, allTrips[i])
	}
	return summary
}

// GetDrivingSummary computes a member's driving report for an entitled Sanka Pro viewer.
func (s *Service) GetDrivingSummary(ctx context.Context, viewerID, groupID, subjectID uuid.UUID) (*DrivingSummary, error) {
	if viewerID != subjectID {
		allowed, err := s.privacy.CanViewUserTelemetry(ctx, viewerID, subjectID, &groupID)
		if err != nil {
			return nil, err
		}
		if !allowed {
			return nil, locations.ErrForbidden
		}
	}

	days := 30
	if s.billing != nil && s.billing.Enabled() {
		ent, err := s.billing.GetEntitlements(ctx, viewerID)
		if err != nil {
			return nil, err
		}
		if !ent.CanDrivingReports {
			return nil, fmt.Errorf("%w: Driving Reports require Sanka Pro", billing.ErrUpgradeRequired)
		}
		days = ent.HistoryDays
	}

	prefs, _ := s.GetPrefs(ctx, viewerID)
	now := time.Now().UTC()
	from, to := locations.HistoryWindow(time.Time{}, time.Time{}, now, days)
	pts, err := s.locs.LoadPointsWindow(ctx, subjectID, from, to)
	if err != nil {
		return nil, err
	}
	res := ComputeDrivingSummary(pts, prefs.HighSpeedKMH, days)
	return &res, nil
}
