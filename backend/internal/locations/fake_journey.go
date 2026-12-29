package locations

import (
	"context"
	"encoding/json"
	"errors"
	"math"
	"strings"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
)

// DEBUGGING / TESTING ONLY: Server-side fake journey simulation is retained for
// debugging, QA testing, and backward compatibility with earlier debug app builds
// (<= v0.1.71); consumer iOS and Android apps no longer expose fake journey UI.

// SetRouteProvider wires an OSRM route provider for road-following fake journeys.
func (s *Service) SetRouteProvider(rp RouteProvider) {
	s.router = rp
}

func (s *Service) resolveJourneyRoute(ctx context.Context, activity string, fromLat, fromLng, toLat, toLng float64) ([]JourneyRoutePoint, string) {
	if s.router != nil {
		if rp, err := s.router.Route(ctx, activity, fromLat, fromLng, toLat, toLng); err == nil && rp != nil && len(rp.Points) >= 2 {
			pts := make([]JourneyRoutePoint, len(rp.Points))
			for i, p := range rp.Points {
				pts[i] = JourneyRoutePoint{Latitude: p.Latitude, Longitude: p.Longitude}
			}
			return pts, rp.Source
		}
	}
	return buildFallbackPolyline(fromLat, fromLng, toLat, toLng), "direct"
}

// PreviewFakeJourney resolves the road-following path and estimates distance/duration for the chosen speed.
func (s *Service) PreviewFakeJourney(ctx context.Context, in StartFakeJourneyInput) (*FakeJourneyPreview, error) {
	if !validLatLng(in.FromLatitude, in.FromLongitude) || !validLatLng(in.ToLatitude, in.ToLongitude) {
		return nil, ErrInvalid
	}
	speedKMH := 0.0
	if in.AvgSpeedKMH != nil && !math.IsNaN(*in.AvgSpeedKMH) && !math.IsInf(*in.AvgSpeedKMH, 0) {
		speedKMH = *in.AvgSpeedKMH
	}
	act := normalizeFakeJourneyActivity(in.ActivityType, speedKMH)
	if act == "" {
		return nil, ErrInvalid
	}
	if speedKMH <= 0 {
		speedKMH = defaultFakeJourneySpeedKMH(act)
	}
	if speedKMH < minFakeJourneySpeedKMH || speedKMH > maxFakeJourneySpeedKMH {
		return nil, ErrInvalid
	}

	rawPts, source := s.resolveJourneyRoute(ctx, act, in.FromLatitude, in.FromLongitude, in.ToLatitude, in.ToLongitude)
	waypoints, distM, durSec, err := BuildFakeJourneySchedule(rawPts, act, speedKMH, 0)
	if err != nil {
		return nil, err
	}
	return &FakeJourneyPreview{
		DistanceM:    distM,
		DurationSec:  durSec,
		AvgSpeedKMH:  math.Round(speedKMH*10) / 10,
		ActivityType: act,
		RouteSource:  source,
		Points:       downsampleJourneyPreview(waypoints, maxJourneyPreviewPoints),
	}, nil
}

func rowToFakeJourneyStatus(row *fakeJourneyRow, now time.Time) *FakeJourneyStatus {
	if row == nil {
		return &FakeJourneyStatus{Active: false, Status: "none"}
	}
	st := &FakeJourneyStatus{
		Active:            row.Status == "active",
		Status:            row.Status,
		FromLatitude:      row.FromLat,
		FromLongitude:     row.FromLng,
		FromLabel:         row.FromLabel,
		ToLatitude:        row.ToLat,
		ToLongitude:       row.ToLng,
		ToLabel:           row.ToLabel,
		ActivityType:      row.ActivityType,
		AvgSpeedKMH:       row.AvgSpeedKMH,
		DistanceM:         row.DistanceM,
		DurationSec:       row.DurationSec,
		HoldAtDestination: row.HoldAtDestination,
		StartedAt:         &row.StartedAt,
		ETAAt:             &row.ETAAt,
		CompletedAt:       row.CompletedAt,
		RoutePreview:      downsampleJourneyPreview(row.Waypoints, maxJourneyPreviewPoints),
	}

	seed := fakeJourneySeed(row.FromLat, row.FromLng, row.ToLat, row.ToLng, row.StartedAt)
	if row.Status == "active" {
		elapsed := now.UTC().Sub(row.StartedAt).Seconds()
		if elapsed < 0 {
			elapsed = 0
		}
		if row.DurationSec > 0 {
			st.Progress = math.Max(0, math.Min(1, elapsed/float64(row.DurationSec)))
		}
		rem := int(math.Ceil(float64(row.DurationSec) - elapsed))
		if rem < 0 {
			rem = 0
		}
		st.RemainingSec = rem
		pt := SampleFakeJourneyAt(row.Waypoints, row.ActivityType, row.StartedAt, elapsed, seed)
		st.CurrentLatitude = pt.Latitude
		st.CurrentLongitude = pt.Longitude
		st.CurrentSpeedMPS = pt.SpeedMPS
		st.CurrentHeadingDeg = pt.HeadingDeg
	} else if row.Status == "completed" {
		st.Progress = 1.0
		st.RemainingSec = 0
		st.CurrentLatitude = row.ToLat
		st.CurrentLongitude = row.ToLng
	} else if len(row.Waypoints) > 0 {
		elapsed := row.LastEmittedSec
		if elapsed < 0 {
			elapsed = 0
		}
		if row.DurationSec > 0 {
			st.Progress = math.Max(0, math.Min(1, elapsed/float64(row.DurationSec)))
		}
		pt := SampleFakeJourneyAt(row.Waypoints, row.ActivityType, row.StartedAt, elapsed, seed)
		st.CurrentLatitude = pt.Latitude
		st.CurrentLongitude = pt.Longitude
	}
	return st
}

func scanFakeJourneyRow(r pgx.Row) (*fakeJourneyRow, error) {
	var row fakeJourneyRow
	var rawPts []byte
	err := r.Scan(
		&row.Status,
		&row.FromLat, &row.FromLng, &row.FromLabel,
		&row.ToLat, &row.ToLng, &row.ToLabel,
		&row.ActivityType, &row.AvgSpeedKMH, &row.DistanceM, &row.DurationSec,
		&row.HoldAtDestination, &rawPts,
		&row.StartedAt, &row.ETAAt, &row.LastEmittedSec, &row.CompletedAt,
	)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	if err := json.Unmarshal(rawPts, &row.Waypoints); err != nil {
		return nil, err
	}
	return &row, nil
}

// GetFakeJourney returns the admin's current or most recent fake journey status, advancing an
// active journey if due.
func (s *Service) GetFakeJourney(ctx context.Context, userID uuid.UUID) (*FakeJourneyStatus, error) {
	_, _, _, _ = s.AdvanceFakeJourney(ctx, userID)
	row, err := scanFakeJourneyRow(s.pool.QueryRow(ctx, `
		SELECT status, from_latitude, from_longitude, from_label,
		       to_latitude, to_longitude, to_label,
		       activity_type, avg_speed_kmh, distance_m, duration_sec,
		       hold_at_destination, route_points,
		       started_at, eta_at, last_emitted_sec, completed_at
		FROM user_fake_journeys
		WHERE user_id = $1
	`, userID))
	if err != nil {
		return nil, err
	}
	return rowToFakeJourneyStatus(row, time.Now().UTC()), nil
}

// StartFakeJourney plans a road-following journey from origin to destination at avg_speed_kmh,
// begins moving immediately, and intercepts real GPS until completed (holding at destination by default).
// Returns (status, initialLivePoint, jumpedFromPreviousSpot, error).
func (s *Service) StartFakeJourney(ctx context.Context, userID uuid.UUID, in StartFakeJourneyInput) (*FakeJourneyStatus, *LiveLocation, bool, error) {
	if !validLatLng(in.FromLatitude, in.FromLongitude) || !validLatLng(in.ToLatitude, in.ToLongitude) {
		return nil, nil, false, ErrInvalid
	}

	speedKMH := 0.0
	if in.AvgSpeedKMH != nil && !math.IsNaN(*in.AvgSpeedKMH) && !math.IsInf(*in.AvgSpeedKMH, 0) {
		speedKMH = *in.AvgSpeedKMH
	}
	act := normalizeFakeJourneyActivity(in.ActivityType, speedKMH)
	if act == "" {
		return nil, nil, false, ErrInvalid
	}
	if speedKMH <= 0 {
		speedKMH = defaultFakeJourneySpeedKMH(act)
	}
	if speedKMH < minFakeJourneySpeedKMH || speedKMH > maxFakeJourneySpeedKMH {
		return nil, nil, false, ErrInvalid
	}
	speedKMH = math.Round(speedKMH*10) / 10

	holdAtDest := true
	if in.HoldAtDestination != nil {
		holdAtDest = *in.HoldAtDestination
	}

	fromLabel := strings.TrimSpace(in.FromLabel)
	if len(fromLabel) > 80 {
		fromLabel = fromLabel[:80]
	}
	toLabel := strings.TrimSpace(in.ToLabel)
	if len(toLabel) > 80 {
		toLabel = toLabel[:80]
	}

	rawPts, _ := s.resolveJourneyRoute(ctx, act, in.FromLatitude, in.FromLongitude, in.ToLatitude, in.ToLongitude)
	now := time.Now().UTC()
	seed := fakeJourneySeed(in.FromLatitude, in.FromLongitude, in.ToLatitude, in.ToLongitude, now)
	waypoints, distM, durSec, err := BuildFakeJourneySchedule(rawPts, act, speedKMH, seed)
	if err != nil {
		return nil, nil, false, err
	}
	rawJSON, err := json.Marshal(waypoints)
	if err != nil {
		return nil, nil, false, err
	}
	etaAt := now.Add(time.Duration(durSec) * time.Second)
	startPt := SampleFakeJourneyAt(waypoints, act, now, 0, seed)

	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return nil, nil, false, err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	// Detect whether origin is far from the user's last recorded spot so callers can silently sync
	// Place Alert state before departure instead of emitting a teleport alert.
	jumped := true
	var prevLat, prevLng float64
	if err := tx.QueryRow(ctx, `SELECT latitude, longitude FROM user_latest_locations WHERE user_id = $1`, userID).Scan(&prevLat, &prevLng); err == nil {
		if HaversineMeters(prevLat, prevLng, startPt.Latitude, startPt.Longitude) <= 250.0 {
			jumped = false
		}
	}

	if _, err := tx.Exec(ctx, `
		INSERT INTO user_fake_journeys (
			user_id, status, from_latitude, from_longitude, from_label,
			to_latitude, to_longitude, to_label,
			activity_type, avg_speed_kmh, distance_m, duration_sec,
			hold_at_destination, route_points, started_at, eta_at,
			last_emitted_sec, completed_at, updated_at
		) VALUES (
			$1, 'active', $2, $3, $4,
			$5, $6, $7,
			$8, $9, $10, $11,
			$12, $13, $14, $15,
			0, NULL, $14
		)
		ON CONFLICT (user_id) DO UPDATE SET
			status = 'active',
			from_latitude = EXCLUDED.from_latitude,
			from_longitude = EXCLUDED.from_longitude,
			from_label = EXCLUDED.from_label,
			to_latitude = EXCLUDED.to_latitude,
			to_longitude = EXCLUDED.to_longitude,
			to_label = EXCLUDED.to_label,
			activity_type = EXCLUDED.activity_type,
			avg_speed_kmh = EXCLUDED.avg_speed_kmh,
			distance_m = EXCLUDED.distance_m,
			duration_sec = EXCLUDED.duration_sec,
			hold_at_destination = EXCLUDED.hold_at_destination,
			route_points = EXCLUDED.route_points,
			started_at = EXCLUDED.started_at,
			eta_at = EXCLUDED.eta_at,
			last_emitted_sec = 0,
			completed_at = NULL,
			updated_at = EXCLUDED.updated_at
	`, userID, in.FromLatitude, in.FromLongitude, fromLabel,
		in.ToLatitude, in.ToLongitude, toLabel,
		act, speedKMH, distM, durSec,
		holdAtDest, rawJSON, now, etaAt); err != nil {
		return nil, nil, false, err
	}

	// Keep user_fake_locations active and synced so real-GPS interception and silent-push suppression
	// stay seamlessly armed throughout the journey.
	journeyLabel := toLabel
	if fromLabel != "" && toLabel != "" {
		journeyLabel = fromLabel + " → " + toLabel
		if len(journeyLabel) > 80 {
			journeyLabel = toLabel
		}
	}
	if _, err := tx.Exec(ctx, `
		INSERT INTO user_fake_locations (
			user_id, enabled, latitude, longitude, accuracy_m, altitude_m,
			activity_type, label, started_at, expires_at, updated_at
		) VALUES ($1, TRUE, $2, $3, $4, 0, $5, $6, $7, NULL, $7)
		ON CONFLICT (user_id) DO UPDATE SET
			enabled = TRUE,
			latitude = EXCLUDED.latitude,
			longitude = EXCLUDED.longitude,
			accuracy_m = EXCLUDED.accuracy_m,
			activity_type = EXCLUDED.activity_type,
			label = EXCLUDED.label,
			expires_at = NULL,
			updated_at = EXCLUDED.updated_at
	`, userID, startPt.Latitude, startPt.Longitude, startPt.AccuracyM, act, journeyLabel, now); err != nil {
		return nil, nil, false, err
	}

	if err := insertLocationPointTx(ctx, tx, userID, startPt); err != nil {
		return nil, nil, false, err
	}
	if err := upsertLatestForce(ctx, tx, userID, startPt); err != nil {
		return nil, nil, false, err
	}
	_, _ = tx.Exec(ctx, `UPDATE location_refresh_devices SET request_id = NULL, viewer_id = NULL, group_id = NULL WHERE user_id = $1`, userID)

	if err := tx.Commit(ctx); err != nil {
		return nil, nil, false, err
	}

	s.invalidateEncounterCache(userID)
	row := &fakeJourneyRow{
		Status:            "active",
		FromLat:           in.FromLatitude,
		FromLng:           in.FromLongitude,
		FromLabel:         fromLabel,
		ToLat:             in.ToLatitude,
		ToLng:             in.ToLongitude,
		ToLabel:           toLabel,
		ActivityType:      act,
		AvgSpeedKMH:       speedKMH,
		DistanceM:         distM,
		DurationSec:       durSec,
		HoldAtDestination: holdAtDest,
		Waypoints:         waypoints,
		StartedAt:         now,
		ETAAt:             etaAt,
		LastEmittedSec:    0,
	}
	return rowToFakeJourneyStatus(row, now), s.pointToLiveWithPlace(ctx, startPt), jumped, nil
}

// CancelFakeJourney stops an active fake journey at its current en-route position.
// When resumeRealGPS is false (default), it holds stationary at the current spot so there is no
// sudden GPS teleport; when true, it disables the fake location override completely.
func (s *Service) CancelFakeJourney(ctx context.Context, userID uuid.UUID, resumeRealGPS bool) (*FakeJourneyStatus, *LiveLocation, error) {
	now := time.Now().UTC()

	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return nil, nil, err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	row, err := scanFakeJourneyRow(tx.QueryRow(ctx, `
		SELECT status, from_latitude, from_longitude, from_label,
		       to_latitude, to_longitude, to_label,
		       activity_type, avg_speed_kmh, distance_m, duration_sec,
		       hold_at_destination, route_points,
		       started_at, eta_at, last_emitted_sec, completed_at
		FROM user_fake_journeys
		WHERE user_id = $1
		FOR UPDATE
	`, userID))
	if err != nil {
		return nil, nil, err
	}
	if row == nil {
		if resumeRealGPS {
			_, _ = tx.Exec(ctx, `UPDATE user_fake_locations SET enabled = FALSE, expires_at = NULL, updated_at = NOW() WHERE user_id = $1`, userID)
			_ = tx.Commit(ctx)
		}
		return &FakeJourneyStatus{Active: false, Status: "none"}, nil, nil
	}

	var stopPt *PointInput
	if row.Status == "active" {
		seed := fakeJourneySeed(row.FromLat, row.FromLng, row.ToLat, row.ToLng, row.StartedAt)
		elapsed := math.Max(0, math.Min(float64(row.DurationSec), now.Sub(row.StartedAt).Seconds()))
		if _, err := emitJourneyBreadcrumbsTx(ctx, tx, userID, row, elapsed, seed); err != nil {
			return nil, nil, err
		}
		pt := SampleFakeJourneyAt(row.Waypoints, row.ActivityType, row.StartedAt, elapsed, seed)
		pt.RecordedAt = now
		pt.SpeedMPS = 0
		pt.ActivityType = "stationary"
		if err := insertLocationPointTx(ctx, tx, userID, pt); err != nil {
			return nil, nil, err
		}
		if err := upsertLatestForce(ctx, tx, userID, pt); err != nil {
			return nil, nil, err
		}
		stopPt = &pt
		row.Status = "cancelled"
		row.LastEmittedSec = elapsed
		row.CompletedAt = &now

		if _, err := tx.Exec(ctx, `
			UPDATE user_fake_journeys
			SET status = 'cancelled', last_emitted_sec = $2, completed_at = $3, updated_at = $3
			WHERE user_id = $1
		`, userID, elapsed, now); err != nil {
			return nil, nil, err
		}

		if resumeRealGPS {
			_, _ = tx.Exec(ctx, `UPDATE user_fake_locations SET enabled = FALSE, expires_at = NULL, updated_at = $2 WHERE user_id = $1`, userID, now)
		} else {
			_, _ = tx.Exec(ctx, `
				UPDATE user_fake_locations
				SET enabled = TRUE, latitude = $2, longitude = $3, activity_type = 'stationary', expires_at = NULL, updated_at = $4
				WHERE user_id = $1
			`, userID, pt.Latitude, pt.Longitude, now)
		}
	} else if resumeRealGPS {
		_, _ = tx.Exec(ctx, `UPDATE user_fake_locations SET enabled = FALSE, expires_at = NULL, updated_at = $2 WHERE user_id = $1`, userID, now)
	}

	if err := tx.Commit(ctx); err != nil {
		return nil, nil, err
	}
	s.invalidateEncounterCache(userID)
	var live *LiveLocation
	if stopPt != nil {
		live = s.pointToLiveWithPlace(ctx, *stopPt)
	}
	return rowToFakeJourneyStatus(row, now), live, nil
}

// AdvanceFakeJourney advances an admin's active fake journey up to now, writing any due road
// breadcrumb points into location_points, updating user_latest_locations, and completing/holding at
// the destination once elapsed >= duration_sec.
// Returns (liveLocation, historyWritten, activeJourneyFound, error).
func (s *Service) AdvanceFakeJourney(ctx context.Context, userID uuid.UUID) (*LiveLocation, bool, bool, error) {
	tx, err := s.pool.Begin(ctx)
	if err != nil {
		return nil, false, false, err
	}
	defer func() { _ = tx.Rollback(ctx) }()

	pt, histWrote, found, err := advanceFakeJourneyTx(ctx, tx, userID, time.Now().UTC())
	if err != nil {
		return nil, false, false, err
	}
	if !found {
		return nil, false, false, nil
	}
	if err := tx.Commit(ctx); err != nil {
		return nil, false, false, err
	}
	if histWrote {
		s.invalidateEncounterCache(userID)
	}
	return s.pointToLiveWithPlace(ctx, pt), histWrote, true, nil
}

func advanceFakeJourneyTx(ctx context.Context, tx pgx.Tx, userID uuid.UUID, now time.Time) (PointInput, bool, bool, error) {
	row, err := scanFakeJourneyRow(tx.QueryRow(ctx, `
		SELECT fj.status, fj.from_latitude, fj.from_longitude, fj.from_label,
		       fj.to_latitude, fj.to_longitude, fj.to_label,
		       fj.activity_type, fj.avg_speed_kmh, fj.distance_m, fj.duration_sec,
		       fj.hold_at_destination, fj.route_points,
		       fj.started_at, fj.eta_at, fj.last_emitted_sec, fj.completed_at
		FROM user_fake_journeys fj
		JOIN users u ON u.id = fj.user_id
		WHERE fj.user_id = $1
		  AND fj.status = 'active'
		  AND u.role = 'admin'
		  AND u.is_active = TRUE
		FOR UPDATE OF fj
	`, userID))
	if err != nil || row == nil || len(row.Waypoints) < 2 {
		return PointInput{}, false, false, err
	}

	now = now.UTC()
	seed := fakeJourneySeed(row.FromLat, row.FromLng, row.ToLat, row.ToLng, row.StartedAt)
	elapsed := now.Sub(row.StartedAt).Seconds()
	if elapsed < 0 {
		elapsed = 0
	}
	totalSec := float64(row.DurationSec)
	arrived := elapsed >= totalSec
	clampedElapsed := elapsed
	if arrived {
		clampedElapsed = totalSec
	}

	emittedAny, err := emitJourneyBreadcrumbsTx(ctx, tx, userID, row, clampedElapsed, seed)
	if err != nil {
		return PointInput{}, false, false, err
	}

	var latestPt PointInput
	if arrived {
		// Emit final arrival moving fix if not just written, followed by a clean stationary arrival
		// point at the destination so BuildTimeline ends the journey and begins the destination stay.
		if row.LastEmittedSec < totalSec-0.5 {
			endMove := SampleFakeJourneyAt(row.Waypoints, row.ActivityType, row.StartedAt, totalSec, seed)
			if err := insertLocationPointTx(ctx, tx, userID, endMove); err != nil {
				return PointInput{}, false, false, err
			}
			emittedAny = true
		}

		arriveAt := row.StartedAt.Add(time.Duration(row.DurationSec+3) * time.Second)
		if arriveAt.After(now) {
			arriveAt = now
		}
		latestPt = PointInput{
			Latitude:           row.ToLat,
			Longitude:          row.ToLng,
			AccuracyM:          9.0,
			AltitudeM:          0,
			SpeedMPS:           0,
			HeadingDeg:         0,
			ActivityType:       "stationary",
			ActivityConfidence: "high",
			RecordedAt:         arriveAt,
		}
		if err := insertLocationPointTx(ctx, tx, userID, latestPt); err != nil {
			return PointInput{}, false, false, err
		}
		emittedAny = true

		if err := upsertLatestForce(ctx, tx, userID, latestPt); err != nil {
			return PointInput{}, false, false, err
		}

		if _, err := tx.Exec(ctx, `
			UPDATE user_fake_journeys
			SET status = 'completed', last_emitted_sec = $2, completed_at = $3, updated_at = $3
			WHERE user_id = $1
		`, userID, totalSec, now); err != nil {
			return PointInput{}, false, false, err
		}

		if row.HoldAtDestination {
			if _, err := tx.Exec(ctx, `
				INSERT INTO user_fake_locations (
					user_id, enabled, latitude, longitude, accuracy_m, altitude_m,
					activity_type, label, started_at, expires_at, updated_at
				) VALUES ($1, TRUE, $2, $3, 10.0, 0, 'stationary', $4, $5, NULL, $5)
				ON CONFLICT (user_id) DO UPDATE SET
					enabled = TRUE,
					latitude = EXCLUDED.latitude,
					longitude = EXCLUDED.longitude,
					activity_type = 'stationary',
					label = EXCLUDED.label,
					expires_at = NULL,
					updated_at = EXCLUDED.updated_at
			`, userID, row.ToLat, row.ToLng, row.ToLabel, now); err != nil {
				return PointInput{}, false, false, err
			}
		} else {
			_, _ = tx.Exec(ctx, `UPDATE user_fake_locations SET enabled = FALSE, expires_at = NULL, updated_at = $2 WHERE user_id = $1`, userID, now)
		}
	} else {
		latestPt = SampleFakeJourneyAt(row.Waypoints, row.ActivityType, row.StartedAt, clampedElapsed, seed)
		latestPt.RecordedAt = now
		if err := upsertLatestForce(ctx, tx, userID, latestPt); err != nil {
			return PointInput{}, false, false, err
		}
		if _, err := tx.Exec(ctx, `
			UPDATE user_fake_journeys
			SET last_emitted_sec = $2, updated_at = $3
			WHERE user_id = $1
		`, userID, row.LastEmittedSec, now); err != nil {
			return PointInput{}, false, false, err
		}
		_, _ = tx.Exec(ctx, `
			UPDATE user_fake_locations
			SET latitude = $2, longitude = $3, accuracy_m = $4, activity_type = $5, updated_at = $6
			WHERE user_id = $1 AND enabled = TRUE
		`, userID, latestPt.Latitude, latestPt.Longitude, latestPt.AccuracyM, row.ActivityType, now)
	}

	return latestPt, emittedAny, true, nil
}

func emitJourneyBreadcrumbsTx(ctx context.Context, tx pgx.Tx, userID uuid.UUID, row *fakeJourneyRow, targetElapsed float64, seed uint64) (bool, error) {
	step := fakeJourneyBreadcrumbStepSec(row.DurationSec)
	emitted := false
	nextT := row.LastEmittedSec + step
	if row.LastEmittedSec < 0 {
		nextT = 0
	}
	for nextT <= targetElapsed {
		pt := SampleFakeJourneyAt(row.Waypoints, row.ActivityType, row.StartedAt, nextT, seed)
		if err := insertLocationPointTx(ctx, tx, userID, pt); err != nil {
			return emitted, err
		}
		row.LastEmittedSec = nextT
		emitted = true
		nextT += step
	}
	return emitted, nil
}

func insertLocationPointTx(ctx context.Context, tx pgx.Tx, userID uuid.UUID, pt PointInput) error {
	_, err := tx.Exec(ctx, `
		INSERT INTO location_points (
			user_id, geom, latitude, longitude, accuracy_m, altitude_m,
			speed_mps, heading_deg, activity_type, activity_confidence, recorded_at
		) VALUES (
			$1, ST_SetSRID(ST_MakePoint($3, $2), 4326)::geography, $2, $3, $4, $5, $6, $7, $8, $9, $10
		)
	`, userID, pt.Latitude, pt.Longitude, pt.AccuracyM, pt.AltitudeM, pt.SpeedMPS, pt.HeadingDeg, pt.ActivityType, pt.ActivityConfidence, pt.RecordedAt)
	return err
}

// AdvanceActiveFakeJourneys ticks every active admin fake journey and returns fresh LiveLocations
// keyed by user ID so callers can broadcast live movement and evaluate Place Alerts.
func (s *Service) AdvanceActiveFakeJourneys(ctx context.Context) (map[uuid.UUID]*LiveLocation, error) {
	rows, err := s.pool.Query(ctx, `
		SELECT fj.user_id
		FROM user_fake_journeys fj
		JOIN users u ON u.id = fj.user_id
		WHERE fj.status = 'active'
		  AND u.role = 'admin'
		  AND u.is_active = TRUE
	`)
	if err != nil {
		return nil, err
	}
	var uids []uuid.UUID
	for rows.Next() {
		var id uuid.UUID
		if err := rows.Scan(&id); err != nil {
			rows.Close()
			return nil, err
		}
		uids = append(uids, id)
	}
	rows.Close()
	if err := rows.Err(); err != nil {
		return nil, err
	}
	if len(uids) == 0 {
		return nil, nil
	}

	updates := make(map[uuid.UUID]*LiveLocation, len(uids))
	for _, uid := range uids {
		live, _, found, err := s.AdvanceFakeJourney(ctx, uid)
		if err == nil && found && live != nil {
			updates[uid] = live
		}
	}
	return updates, nil
}

// StartFakeJourneyWorker advances active admin fake journeys on a short interval (~10s) so
// moving pins glide along real roads in real time and write smooth Path History breadcrumbs.
func (s *Service) StartFakeJourneyWorker(ctx context.Context, interval time.Duration, onUpdate func(context.Context, uuid.UUID, *LiveLocation)) {
	if interval <= 0 {
		interval = 10 * time.Second
	}
	go func() {
		ticker := time.NewTicker(interval)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
				updates, err := s.AdvanceActiveFakeJourneys(ctx)
				if err != nil || len(updates) == 0 {
					continue
				}
				if onUpdate != nil {
					for uid, live := range updates {
						onUpdate(ctx, uid, live)
					}
				}
			}
		}
	}()
}
