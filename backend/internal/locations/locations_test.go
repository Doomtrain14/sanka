package locations

import (
	"testing"
	"time"
)

func TestRefreshRequiresFreshMeasuredFields(t *testing.T) {
	now := time.Now().UTC()
	start := now.Add(-time.Second)
	point := PointInput{Latitude: 14.6, Longitude: 121, AccuracyM: 6, ActivityType: "unknown", RecordedAt: now}
	if err := (RefreshReport{Point: &point}).validate(start, now); err != nil || point.ActivityType != "unknown" {
		t.Fatalf("missing motion evidence should not imply a stop: %v", err)
	}
	skewed := point
	skewed.RecordedAt = start.Add(-5 * time.Second)
	if err := (RefreshReport{Point: &skewed}).validate(start, now); err != nil {
		t.Fatalf("minor device clock skew should be accepted: %v", err)
	}
	indoor := point
	indoor.AccuracyM = 165
	indoor.ActivityType = "stationary"
	if err := (RefreshReport{Point: &indoor}).validate(start, now); err != nil {
		t.Fatalf("indoor stationary Wi-Fi/cell fix up to 200m should be accepted: %v", err)
	}
	level := 80
	for _, report := range []RefreshReport{
		{},
		{Battery: &BatterySample{Level: &level, RecordedAt: now}},
		{Point: &PointInput{AccuracyM: 5, ActivityType: "walking"}},
		{Point: &PointInput{AccuracyM: 5, ActivityType: "walking", RecordedAt: start.Add(-16 * time.Second)}},
		{Point: &PointInput{AccuracyM: 5, ActivityType: "walking", RecordedAt: now.Add(11 * time.Second)}},
		{Point: &PointInput{AccuracyM: 121, ActivityType: "walking", RecordedAt: now}},
		{Point: &PointInput{AccuracyM: 201, ActivityType: "stationary", RecordedAt: now}},
		{Point: &PointInput{AccuracyM: 5, Latitude: 95, ActivityType: "driving", RecordedAt: now}},
	} {
		if err := report.validate(start, now); err != ErrInvalid {
			t.Fatalf("invalid report accepted: %+v", report)
		}
	}
}

func TestFilterLocationBatchDropsNoiseAndTeleports(t *testing.T) {
	base := time.Now().UTC().Add(-10 * time.Minute)
	input := []PointInput{
		{Latitude: 14.5995, Longitude: 120.9842, AccuracyM: 10, SpeedMPS: 1.4, ActivityType: "walking", RecordedAt: base},
		// Extreme GPS accuracy spike should be dropped
		{Latitude: 14.6000, Longitude: 120.9845, AccuracyM: 250, SpeedMPS: 1.4, ActivityType: "walking", RecordedAt: base.Add(10 * time.Second)},
		// Impossible teleport jump (~50km in 5 seconds) should be dropped
		{Latitude: 15.0500, Longitude: 120.9842, AccuracyM: 12, SpeedMPS: 10, ActivityType: "driving", RecordedAt: base.Add(15 * time.Second)},
		// Valid next walking point (~35m away after 25s)
		{Latitude: 14.5998, Longitude: 120.9842, AccuracyM: 8, SpeedMPS: 1.3, ActivityType: "walking", RecordedAt: base.Add(25 * time.Second)},
	}

	filtered := FilterLocationBatch(input)
	if len(filtered) != 2 {
		t.Fatalf("expected 2 valid points after filtering, got %d", len(filtered))
	}
	if filtered[0].ActivityType != "walking" || filtered[1].ActivityType != "walking" {
		t.Fatalf("expected walking activity preserved")
	}
}

func TestBuildActivitySegmentsWalkThenDriveAndStop(t *testing.T) {
	base := time.Now().UTC().Add(-1 * time.Hour)
	pts := []PointInput{
		// Walking segment (3 points)
		{Latitude: 14.5995, Longitude: 120.9842, SpeedMPS: 1.4, ActivityType: "walking", RecordedAt: base},
		{Latitude: 14.6005, Longitude: 120.9842, SpeedMPS: 1.5, ActivityType: "walking", RecordedAt: base.Add(80 * time.Second)},
		{Latitude: 14.6015, Longitude: 120.9842, SpeedMPS: 1.3, ActivityType: "walking", RecordedAt: base.Add(160 * time.Second)},
		// Driving segment (3 points)
		{Latitude: 14.6020, Longitude: 120.9845, SpeedMPS: 14.0, ActivityType: "driving", RecordedAt: base.Add(200 * time.Second)},
		{Latitude: 14.6120, Longitude: 120.9845, SpeedMPS: 16.0, ActivityType: "driving", RecordedAt: base.Add(270 * time.Second)},
		{Latitude: 14.6220, Longitude: 120.9845, SpeedMPS: 15.0, ActivityType: "driving", RecordedAt: base.Add(340 * time.Second)},
		// Stationary stop >= 3 min (5 min dwell)
		{Latitude: 14.6221, Longitude: 120.9846, SpeedMPS: 0.0, ActivityType: "stationary", RecordedAt: base.Add(360 * time.Second)},
		{Latitude: 14.6221, Longitude: 120.9846, SpeedMPS: 0.0, ActivityType: "stationary", RecordedAt: base.Add(660 * time.Second)},
	}

	segs, summary := BuildActivitySegments(pts)
	if len(segs) != 3 {
		t.Fatalf("expected 3 segments (walking, driving, stop), got %d", len(segs))
	}
	if segs[0].ActivityType != "walking" || segs[1].ActivityType != "driving" || !segs[2].IsStop {
		t.Fatalf("unexpected segment sequence: %+v", segs)
	}
	if summary.WalkingDistanceM < 200 || summary.DrivingDistanceM < 2000 {
		t.Fatalf("unexpected distances in summary: %+v", summary)
	}
	if summary.StopCount != 1 {
		t.Fatalf("expected 1 stop, got %d", summary.StopCount)
	}
}

func TestHistoryWindowKeepsTheAdminsRetentionPeriod(t *testing.T) {
	now := time.Date(2026, 12, 18, 9, 0, 0, 0, time.UTC)

	// No start, or one further back than the server keeps: the whole retention period.
	from, to := HistoryWindow(time.Time{}, time.Time{}, now, 45)
	if !to.Equal(now) || !from.Equal(now.AddDate(0, 0, -45)) {
		t.Fatalf("default window = %v..%v, want the last 45 days", from, to)
	}
	from, _ = HistoryWindow(now.AddDate(-5, 0, 0), now, now, 45)
	if !from.Equal(now.AddDate(0, 0, -45)) {
		t.Fatalf("window reaching back 5 years should be clamped to 45 days, got from %v", from)
	}

	// A shorter range (older apps ask for 24h) is left alone, and the future is cut off.
	from, to = HistoryWindow(now.Add(-24*time.Hour), now.Add(time.Hour), now, 45)
	if !to.Equal(now) || !from.Equal(now.Add(-24*time.Hour)) {
		t.Fatalf("24h window = %v..%v", from, to)
	}
}
