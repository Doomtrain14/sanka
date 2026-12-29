package locations

import (
	"context"
	"errors"
	"time"

	"github.com/Doomtrain14/sanka/backend/internal/privacy"
	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
)

type RefreshTarget struct {
	UserID    uuid.UUID
	DeviceID  string
	Token     string
	PushToken string
	Platform  string
	RequestID uuid.UUID
}

func (s *Service) SetRefreshDevice(ctx context.Context, userID uuid.UUID, deviceID, hash, token string) error {
	if hash == "" {
		// Retain the cooldown across re-registration.
		_, err := s.pool.Exec(ctx, `
			UPDATE location_refresh_devices SET credential_hash=NULL, location_token=NULL,
				request_id=NULL, viewer_id=NULL, group_id=NULL WHERE user_id=$1 AND device_id=$2`, userID, deviceID)
		return err
	}
	tag, err := s.pool.Exec(ctx, `
		INSERT INTO location_refresh_devices AS old (user_id, device_id, credential_hash, location_token)
		SELECT $1, $2, $3, NULLIF($4, '') WHERE EXISTS (
			SELECT 1 FROM refresh_tokens WHERE user_id=$1 AND device_id=$2
			  AND (revoked_at IS NULL OR revoked_at > NOW() - INTERVAL '60 seconds') AND expires_at>NOW()
		)
		ON CONFLICT (user_id, device_id) DO UPDATE SET credential_hash=EXCLUDED.credential_hash,
			location_token=EXCLUDED.location_token,
			request_id=CASE WHEN old.credential_hash=EXCLUDED.credential_hash THEN old.request_id END`,
		userID, deviceID, hash, token)
	if err == nil && tag.RowsAffected() == 0 {
		return ErrForbidden
	}
	return err
}

func (s *Service) InvalidateLocationToken(ctx context.Context, target RefreshTarget) error {
	_, err := s.pool.Exec(ctx, `UPDATE location_refresh_devices SET location_token=NULL
		WHERE user_id=$1 AND device_id=$2 AND location_token=$3`, target.UserID, target.DeviceID, target.Token)
	return err
}

func (s *Service) InvalidatePushToken(ctx context.Context, target RefreshTarget) error {
	_, err := s.pool.Exec(ctx, `DELETE FROM push_tokens WHERE user_id=$1 AND token=$2`, target.UserID, target.PushToken)
	return err
}

func (s *Service) RequestRefresh(ctx context.Context, viewer, group uuid.UUID, member *uuid.UUID, minAge time.Duration, manual bool) ([]RefreshTarget, error) {
	ok, err := s.privacy.IsGroupMember(ctx, viewer, group)
	if err != nil {
		return nil, err
	}
	if !ok {
		return nil, ErrForbidden
	}
	unansweredCooldown := 2 * time.Minute
	answeredCooldown := 3 * time.Minute
	if manual {
		unansweredCooldown = 45 * time.Second
		answeredCooldown = 90 * time.Second
	}
	// A single conditional update coalesces viewers across nodes and reserves
	// only the installation currently reporting each member's device status.
	rows, err := s.pool.Query(ctx, `
		UPDATE location_refresh_devices r
		SET requested_at=NOW(), request_id=gen_random_uuid(), viewer_id=$1, group_id=$2
		FROM device_status d
		LEFT JOIN LATERAL (
			SELECT p.token, p.platform
			FROM push_tokens p
			WHERE p.user_id = d.user_id
			  AND lower(p.platform) = CASE WHEN lower(d.os_name) = 'android' THEN 'android' ELSE 'ios' END
			ORDER BY (p.device_id = d.device_id) DESC, p.updated_at DESC
			LIMIT 1
		) pt ON TRUE
		WHERE r.user_id IN (`+privacy.SharingSubjectsSQL+`)
		  AND r.user_id<>$1 AND ($3::uuid IS NULL OR r.user_id=$3)
		  AND d.user_id=r.user_id AND d.device_id=r.device_id
		  AND lower(d.os_name) IN ('ios','ipados','iphone os','android')
		  AND r.credential_hash IS NOT NULL AND d.location_permission='always'
		  AND (
		    r.requested_at IS NULL
		    OR (r.request_id IS NOT NULL AND r.requested_at<=NOW()-$5::interval)
		    OR r.requested_at<=NOW()-$6::interval
		  )
		  AND NOT EXISTS (SELECT 1 FROM user_latest_locations WHERE user_id=r.user_id AND recorded_at>NOW()-$4::interval)
		  AND NOT EXISTS (
		    SELECT 1 FROM user_fake_locations fl JOIN users fu ON fu.id=fl.user_id
		    WHERE fl.user_id=r.user_id AND fu.role='admin' AND fu.is_active=TRUE
		      AND fl.enabled=TRUE AND (fl.expires_at IS NULL OR fl.expires_at>NOW())
		  )
		  AND EXISTS (SELECT 1 FROM refresh_tokens WHERE user_id=r.user_id AND device_id=r.device_id AND revoked_at IS NULL AND expires_at>NOW())
		RETURNING r.user_id, r.device_id, COALESCE(r.location_token,''), COALESCE(pt.token,''), COALESCE(pt.platform,''), r.request_id`,
		viewer, group, member, minAge, unansweredCooldown, answeredCooldown)
	if err != nil {
		return nil, err
	}
	return pgx.CollectRows(rows, pgx.RowToStructByPos[RefreshTarget])
}

// RefreshFakeGroupSubjects touches any eligible sharing admin in group whose fake location is
// active and older than minAge, so manual/map refreshes update cleanly without waking real GPS.
func (s *Service) RefreshFakeGroupSubjects(ctx context.Context, viewer, group uuid.UUID, member *uuid.UUID, minAge time.Duration) ([]uuid.UUID, bool, error) {
	ok, err := s.privacy.IsGroupMember(ctx, viewer, group)
	if err != nil {
		return nil, false, err
	}
	if !ok {
		return nil, false, ErrForbidden
	}
	rows, err := s.pool.Query(ctx, `
		SELECT fl.user_id, fl.enabled, fl.latitude, fl.longitude, fl.accuracy_m, fl.altitude_m,
		       fl.activity_type, fl.label, fl.started_at, fl.expires_at, fl.updated_at
		FROM user_fake_locations fl
		JOIN users u ON u.id = fl.user_id
		WHERE fl.user_id IN (`+privacy.SharingSubjectsSQL+`)
		  AND fl.user_id <> $1
		  AND ($3::uuid IS NULL OR fl.user_id = $3)
		  AND u.role = 'admin' AND u.is_active = TRUE
		  AND fl.enabled = TRUE
		  AND (fl.expires_at IS NULL OR fl.expires_at > NOW())
		  AND NOT EXISTS (SELECT 1 FROM user_latest_locations WHERE user_id = fl.user_id AND recorded_at > NOW() - $4::interval)
	`, viewer, group, member, minAge)
	if err != nil {
		return nil, false, err
	}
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
			rows.Close()
			return nil, false, err
		}
		it.fl.StartedAt = &startedAt
		it.fl.UpdatedAt = &updatedAt
		todo = append(todo, it)
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return nil, false, err
	}

	refreshed := make([]uuid.UUID, 0, len(todo))
	anyHist := false
	for _, it := range todo {
		live, histWrote, rErr := s.RefreshFakeLocation(ctx, it.uid, &it.fl, true)
		if rErr == nil && live != nil {
			refreshed = append(refreshed, it.uid)
			if histWrote {
				anyHist = true
			}
		}
	}
	return refreshed, anyHist, nil
}

type BatterySample struct {
	Level      *int      `json:"battery_level"`
	Charging   *bool     `json:"is_charging"`
	RecordedAt time.Time `json:"recorded_at"`
}

type RefreshReport struct {
	RequestID uuid.UUID
	Point     *PointInput
	Battery   *BatterySample
}

// Allow coalesced APNs priority-5 background wakes plus GNSS/Wi-Fi lock time.
const refreshTTL = 2 * time.Minute

func (report RefreshReport) validate(requested, now time.Time) error {
	// Allow minor device clock drift and recent CoreLocation timestamps while still rejecting stale fixes.
	fresh := func(at time.Time) bool {
		return !at.Before(requested.Add(-15*time.Second)) && !at.After(now.Add(10*time.Second))
	}
	if report.Point == nil && report.Battery == nil {
		return ErrInvalid
	}
	if p := report.Point; p != nil {
		switch p.ActivityType {
		case "stationary", "walking", "running", "driving", "unknown":
			p.ActivityConfidence = NormalizeConfidence(p.ActivityConfidence)
		default:
			return ErrInvalid
		}
		maxAcc := 120.0
		if p.ActivityType == "stationary" || p.ActivityType == "unknown" {
			maxAcc = 200.0
		}
		if !fresh(p.RecordedAt) || p.AccuracyM <= 0 || p.AccuracyM > maxAcc || p.SpeedMPS < 0 || p.SpeedMPS > 110 {
			return ErrInvalid
		}
		checkPt := *p
		if checkPt.ActivityType == "unknown" {
			checkPt.ActivityType = "stationary"
		}
		if len(FilterLocationBatch([]PointInput{checkPt})) != 1 {
			return ErrInvalid
		}
	}
	if b := report.Battery; b != nil && (!fresh(b.RecordedAt) || b.Level == nil || *b.Level < 0 || *b.Level > 100 || b.Charging == nil) {
		return ErrInvalid
	}
	return nil
}

// AnswerRefresh authorizes both the preflight before sampling and the single-use submission.
func (s *Service) AnswerRefresh(ctx context.Context, hash string, report RefreshReport, check bool) (uuid.UUID, string, error) {
	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return uuid.Nil, "", err
	}
	defer tx.Rollback(ctx)
	var subject, viewer, group uuid.UUID
	var device string
	var requested time.Time
	err = tx.QueryRow(ctx, `
		SELECT r.user_id, r.device_id, r.viewer_id, r.group_id, r.requested_at
		FROM location_refresh_devices r JOIN device_status d ON d.user_id=r.user_id AND d.device_id=r.device_id
		WHERE r.request_id=$1 AND r.credential_hash=$2 AND r.requested_at>NOW()-INTERVAL '2 minutes'
		  AND r.viewer_id IS NOT NULL AND r.group_id IS NOT NULL AND d.location_permission='always'
		  AND lower(d.os_name) IN ('ios','ipados','iphone os','android')
		  AND EXISTS (SELECT 1 FROM refresh_tokens WHERE user_id=r.user_id AND device_id=r.device_id AND revoked_at IS NULL AND expires_at>NOW() FOR SHARE)
		FOR UPDATE OF r,d`, report.RequestID, hash).Scan(&subject, &device, &viewer, &group, &requested)
	if errors.Is(err, pgx.ErrNoRows) {
		return uuid.Nil, "", ErrForbidden
	}
	if err != nil {
		return uuid.Nil, "", err
	}
	allowed, err := privacy.LockSharing(ctx, tx, viewer, subject, group)
	if err != nil {
		return uuid.Nil, "", err
	}
	if !allowed || time.Since(requested) >= refreshTTL {
		return uuid.Nil, "", ErrForbidden
	}
	if check {
		return subject, "", nil
	}
	if err := report.validate(requested, time.Now()); err != nil {
		return uuid.Nil, "", err
	}
	var event string
	if b := report.Battery; b != nil {
		tag, err := tx.Exec(ctx, `UPDATE device_status SET battery_level=$3, is_charging=$4, battery_recorded_at=$5
			WHERE user_id=$1 AND device_id=$2 AND COALESCE(battery_recorded_at,updated_at)<$5`,
			subject, device, *b.Level, *b.Charging, b.RecordedAt)
		if err != nil {
			return uuid.Nil, "", err
		}
		if tag.RowsAffected() > 0 {
			event = "member.device"
		}
	}
	if p := report.Point; p != nil {
		if _, _, found, jErr := advanceFakeJourneyTx(ctx, tx, subject, time.Now().UTC()); jErr == nil && found {
			event = "member.location"
		} else if fake, fErr := queryActiveFakeLocation(ctx, tx, subject); fErr == nil && fake != nil {
			fakePt := SynthesizeFakePoint(*fake, time.Now().UTC())
			if err := upsertLatestForce(ctx, tx, subject, fakePt); err != nil {
				return uuid.Nil, "", err
			}
			event = "member.location"
		} else {
			var impossible bool
			err := tx.QueryRow(ctx, `SELECT EXISTS (SELECT 1 FROM user_latest_locations WHERE user_id=$1 AND
				recorded_at<$2 AND NOT ST_DWithin(geom,ST_SetSRID(ST_MakePoint($4,$3),4326)::geography,
					GREATEST(150,110*EXTRACT(EPOCH FROM ($2::timestamptz-recorded_at)))::float8))`,
				subject, p.RecordedAt, p.Latitude, p.Longitude).Scan(&impossible)
			if err != nil {
				return uuid.Nil, "", err
			}
			if impossible {
				return uuid.Nil, "", ErrInvalid
			}
			changed, err := upsertLatest(ctx, tx, subject, *p, true)
			if err != nil {
				return uuid.Nil, "", err
			}
			if changed {
				event = "member.location"
			}
		}
	}
	if _, err = tx.Exec(ctx, `UPDATE location_refresh_devices SET request_id=NULL, viewer_id=NULL, group_id=NULL WHERE request_id=$1`, report.RequestID); err != nil {
		return uuid.Nil, "", err
	}
	return subject, event, tx.Commit(ctx)
}
