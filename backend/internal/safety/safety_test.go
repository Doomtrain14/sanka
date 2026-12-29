package safety

import (
	"testing"
	"time"

	"github.com/Doomtrain14/sanka/backend/internal/locations"
)

func TestComputeDrivingSummaryDetectsSpeedingAndHarshEvents(t *testing.T) {
	t0 := time.Date(2025, 4, 1, 8, 0, 0, 0, time.UTC)
	pts := []locations.PointInput{
		{Latitude: 14.5500, Longitude: 121.0200, AccuracyM: 8, SpeedMPS: 10, ActivityType: "driving", RecordedAt: t0},
		// Hard acceleration (+20 m/s in 4s = +5 m/s^2)
		{Latitude: 14.5508, Longitude: 121.0200, AccuracyM: 8, SpeedMPS: 30, ActivityType: "driving", RecordedAt: t0.Add(4 * time.Second)},
		// Exceeds 120 km/h (36 m/s = 129.6 km/h)
		{Latitude: 14.5522, Longitude: 121.0200, AccuracyM: 8, SpeedMPS: 36, ActivityType: "driving", RecordedAt: t0.Add(8 * time.Second)},
		// Hard brake (-24 m/s in 5s = -4.8 m/s^2)
		{Latitude: 14.5535, Longitude: 121.0200, AccuracyM: 8, SpeedMPS: 12, ActivityType: "driving", RecordedAt: t0.Add(13 * time.Second)},
		{Latitude: 14.5550, Longitude: 121.0200, AccuracyM: 8, SpeedMPS: 10, ActivityType: "driving", RecordedAt: t0.Add(60 * time.Second)},
	}

	res := ComputeDrivingSummary(pts, 120, 90)
	if res.TripCount != 1 {
		t.Fatalf("TripCount = %d, want 1", res.TripCount)
	}
	if res.HighSpeedEvents != 1 {
		t.Fatalf("HighSpeedEvents = %d, want 1", res.HighSpeedEvents)
	}
	if res.HardAccelEvents != 1 || res.HardBrakeEvents != 1 {
		t.Fatalf("expected 1 hard accel & 1 hard brake, got accel=%d brake=%d", res.HardAccelEvents, res.HardBrakeEvents)
	}
	if res.TopSpeedKMH < 129.0 || res.TopSpeedKMH > 130.0 {
		t.Fatalf("TopSpeedKMH = %.1f, want ~129.6", res.TopSpeedKMH)
	}
	if res.Score != 85 {
		t.Fatalf("Score = %d, want 85 (100 - 8 - 4 - 3)", res.Score)
	}
	if len(res.RecentTrips) != 1 || !res.RecentTrips[0].HighSpeedHit {
		t.Fatalf("unexpected RecentTrips: %+v", res.RecentTrips)
	}
}

func TestClampAlertPrefsBoundsValues(t *testing.T) {
	p := clampPrefs(AlertPrefs{
		LowBatteryEnabled:   true,
		LowBatteryThreshold: 2,
		InactivityEnabled:   true,
		InactivityHours:     999,
		HighSpeedEnabled:    true,
		HighSpeedKMH:        10,
	})
	if p.LowBatteryThreshold != 5 || p.InactivityHours != 72 || p.HighSpeedKMH != 40 {
		t.Fatalf("unexpected clamped prefs: %+v", p)
	}
}
