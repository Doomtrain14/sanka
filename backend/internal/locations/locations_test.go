package locations

import (
	"testing"
	"time"

	"github.com/Doomtrain14/sanka/backend/internal/places"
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

func TestSynthesizeFakePointIsRealisticAndCellStable(t *testing.T) {
	// Include a coordinate right on a 55m place cell boundary (n + 0.5 / 2000).
	fl := FakeLocation{
		Enabled:      true,
		Latitude:     35.68125,
		Longitude:    139.76725,
		AccuracyM:    10.0,
		AltitudeM:    14.5,
		ActivityType: "stationary",
	}
	baseCell := places.CellKey(fl.Latitude, fl.Longitude)
	baseTime := time.Date(2026, 12, 27, 10, 0, 0, 0, time.UTC)

	accuracies := map[float64]bool{}
	for i := 0; i < 12; i++ {
		pt := SynthesizeFakePoint(fl, baseTime.Add(time.Duration(i)*time.Minute))
		if dist := HaversineMeters(fl.Latitude, fl.Longitude, pt.Latitude, pt.Longitude); dist > 2.0 {
			t.Fatalf("expected sub-2m micro-drift, got %.2fm", dist)
		}
		if gotCell := places.CellKey(pt.Latitude, pt.Longitude); gotCell != baseCell {
			t.Fatalf("micro-drift crossed place geocoder cell %s -> %s", baseCell, gotCell)
		}
		if pt.AccuracyM < 5.5 || pt.AccuracyM > 25.0 {
			t.Fatalf("unrealistic accuracy_m: %v", pt.AccuracyM)
		}
		if pt.ActivityType != "stationary" || pt.ActivityConfidence != "high" || pt.SpeedMPS != 0 {
			t.Fatalf("unexpected activity fields: %+v", pt)
		}
		accuracies[pt.AccuracyM] = true
	}
	if len(accuracies) < 2 {
		t.Fatalf("expected natural accuracy variation across samples, got %v", accuracies)
	}

	flWalk := fl
	flWalk.ActivityType = "walking"
	walkPt := SynthesizeFakePoint(flWalk, baseTime)
	if walkPt.ActivityType != "walking" || walkPt.SpeedMPS <= 0 {
		t.Fatalf("expected realistic walking speed, got %+v", walkPt)
	}
}

func TestFakeLocationIsActiveAt(t *testing.T) {
	now := time.Date(2026, 12, 27, 10, 0, 0, 0, time.UTC)
	past := now.Add(-time.Minute)
	future := now.Add(time.Hour)

	if (&FakeLocation{Enabled: false}).IsActiveAt(now) {
		t.Fatal("disabled fake location reported active")
	}
	if !(&FakeLocation{Enabled: true}).IsActiveAt(now) {
		t.Fatal("indefinite fake location should be active")
	}
	if (&FakeLocation{Enabled: true, ExpiresAt: &past}).IsActiveAt(now) {
		t.Fatal("expired fake location reported active")
	}
	if !(&FakeLocation{Enabled: true, ExpiresAt: &future}).IsActiveAt(now) {
		t.Fatal("unexpired fake location should be active")
	}
}

func TestFakeJourneyScheduleMatchesAvgSpeedAndFormsNormalTimeline(t *testing.T) {
	// L-shaped city route (~2.2 km with a 90-degree intersection turn).
	raw := []JourneyRoutePoint{
		{Latitude: 14.5500, Longitude: 121.0200},
		{Latitude: 14.5600, Longitude: 121.0200}, // ~1.11 km North
		{Latitude: 14.5600, Longitude: 121.0300}, // ~1.08 km East (90° right turn)
	}
	const targetKMH = 36.0 // 10 m/s
	start := time.Date(2024, 6, 15, 8, 0, 0, 0, time.UTC)
	seed := fakeJourneySeed(raw[0].Latitude, raw[0].Longitude, raw[2].Latitude, raw[2].Longitude, start)

	waypoints, distM, durSec, err := BuildFakeJourneySchedule(raw, "driving", targetKMH, seed)
	if err != nil {
		t.Fatalf("BuildFakeJourneySchedule err = %v", err)
	}
	if distM < 2000 || distM > 2400 {
		t.Fatalf("unexpected route distance: %.1f m", distM)
	}
	gotAvgKMH := (distM / float64(durSec)) * 3.6
	if gotAvgKMH < targetKMH-1.5 || gotAvgKMH > targetKMH+1.5 {
		t.Fatalf("average speed = %.2f km/h, want ~%.1f km/h", gotAvgKMH, targetKMH)
	}

	// Simulate real breadcrumbs along the journey + arrival stay and feed them through the normal
	// FilterLocationBatch -> BuildActivitySegmentsAt -> BuildTimeline pipeline.
	var pts []PointInput
	// Prior stay at origin (15 min)
	pts = append(pts,
		PointInput{Latitude: raw[0].Latitude, Longitude: raw[0].Longitude, AccuracyM: 10, ActivityType: "stationary", ActivityConfidence: "high", RecordedAt: start.Add(-15 * time.Minute)},
		PointInput{Latitude: raw[0].Latitude, Longitude: raw[0].Longitude, AccuracyM: 10, ActivityType: "stationary", ActivityConfidence: "high", RecordedAt: start.Add(-1 * time.Minute)},
	)
	step := fakeJourneyBreadcrumbStepSec(durSec)
	var minSpd, maxSpd float64 = 999, 0
	for elapsed := 0.0; elapsed <= float64(durSec); elapsed += step {
		p := SampleFakeJourneyAt(waypoints, "driving", start, elapsed, seed)
		if elapsed > 15 && elapsed < float64(durSec)-15 {
			if p.SpeedMPS < minSpd {
				minSpd = p.SpeedMPS
			}
			if p.SpeedMPS > maxSpd {
				maxSpd = p.SpeedMPS
			}
		}
		pts = append(pts, p)
	}
	endAt := start.Add(time.Duration(durSec) * time.Second)
	pts = append(pts,
		PointInput{Latitude: raw[2].Latitude, Longitude: raw[2].Longitude, AccuracyM: 9, ActivityType: "stationary", ActivityConfidence: "high", RecordedAt: endAt.Add(3 * time.Second)},
		PointInput{Latitude: raw[2].Latitude, Longitude: raw[2].Longitude, AccuracyM: 9, ActivityType: "stationary", ActivityConfidence: "high", RecordedAt: endAt.Add(15 * time.Minute)},
	)

	if maxSpd <= minSpd+1.0 {
		t.Fatalf("expected organic speed variation across turns/straightaways, got min=%.2f max=%.2f m/s", minSpd, maxSpd)
	}

	cleaned := FilterLocationBatch(pts)
	if len(cleaned) != len(pts) {
		t.Fatalf("FilterLocationBatch dropped synthetic points: got %d, want %d", len(cleaned), len(pts))
	}
	segs, _ := BuildActivitySegmentsAt(cleaned, endAt.Add(16*time.Minute))
	timeline := BuildTimeline(segs, endAt.Add(16*time.Minute))

	var journeys []TimelineEntry
	for _, e := range timeline {
		if e.Kind == TimelineJourney {
			journeys = append(journeys, e)
		}
	}
	if len(journeys) != 1 {
		t.Fatalf("expected exactly 1 normal journey in timeline, got %d: %+v", len(journeys), timeline)
	}
	j := journeys[0]
	if j.PrimaryActivity != "driving" {
		t.Fatalf("journey activity = %q, want driving", j.PrimaryActivity)
	}
	if j.DistanceM < distM*0.92 || j.DistanceM > distM*1.08 {
		t.Fatalf("journey distance = %.1f m, want ~%.1f m", j.DistanceM, distM)
	}
}
