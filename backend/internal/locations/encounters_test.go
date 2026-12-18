package locations

import (
	"sort"
	"testing"
	"time"
)

// stay is someone still at one spot from start for dur; sparse fixes (like a phone at rest).
func stay(start time.Time, lat, lng float64, dur time.Duration) []PointInput {
	var out []PointInput
	for t := time.Duration(0); t <= dur; t += 30 * time.Minute {
		out = append(out, PointInput{Latitude: lat, Longitude: lng, AccuracyM: 10, ActivityType: "stationary", RecordedAt: start.Add(t)})
	}
	if last := out[len(out)-1].RecordedAt; last.Before(start.Add(dur)) {
		out = append(out, PointInput{Latitude: lat, Longitude: lng, AccuracyM: 10, ActivityType: "stationary", RecordedAt: start.Add(dur)})
	}
	return out
}

// walk is someone walking east from (lat, lng) for n minutes at about 80 m a minute.
func walk(start time.Time, lat, lng float64, n int) []PointInput {
	var out []PointInput
	for i := 0; i <= n; i++ {
		out = append(out, PointInput{Latitude: lat, Longitude: lng + float64(i)*0.00075, AccuracyM: 8, SpeedMPS: 1.3, ActivityType: "walking", RecordedAt: start.Add(time.Duration(i) * time.Minute)})
	}
	return out
}

func merged(parts ...[]PointInput) []PointInput {
	var out []PointInput
	for _, p := range parts {
		out = append(out, p...)
	}
	sort.Slice(out, func(i, j int) bool { return out[i].RecordedAt.Before(out[j].RecordedAt) })
	return out
}

var (
	encFrom  = time.Date(2026, 12, 1, 0, 0, 0, 0, time.UTC)
	encTo    = encFrom.Add(30 * 24 * time.Hour)
	homeLat  = 14.5560
	homeLng  = 121.0230
	mallLat  = 14.5454
	mallLng  = 121.0537
	cafeLat  = 14.5600
	cafeLng  = 121.0300
	day      = 24 * time.Hour
	fivePast = 5 * time.Minute
)

func TestHangoutsCountTimeOutTogetherButNotTheirSharedHome(t *testing.T) {
	var a, b [][]PointInput
	// They live together: every night at home for 12 hours.
	for d := 0; d < 20; d++ {
		night := encFrom.Add(time.Duration(d)*day + 18*time.Hour)
		a = append(a, stay(night, homeLat, homeLng, 12*time.Hour))
		b = append(b, stay(night.Add(fivePast), homeLat+0.0002, homeLng, 11*time.Hour))
	}
	// And go to the mall together twice.
	for _, d := range []int{5, 12} {
		at := encFrom.Add(time.Duration(d)*day + 13*time.Hour)
		a = append(a, stay(at, mallLat, mallLng, 2*time.Hour))
		b = append(b, stay(at.Add(2*time.Minute), mallLat+0.0003, mallLng, 2*time.Hour))
	}
	s := FindEncounters(merged(a...), merged(b...), encFrom, encTo, 30)
	if s.TogetherCount != 2 {
		t.Fatalf("hangouts = %d, want 2 (the mall trips, not the nights at home)", s.TogetherCount)
	}
	if s.TogetherSec < 7*1800 || s.TogetherSec > 9*1800 {
		t.Fatalf("together for %ds, want about 4 hours", s.TogetherSec)
	}
	if s.LastTogether == nil || HaversineMeters(s.LastTogether.Lat, s.LastTogether.Lng, mallLat, mallLng) > 100 {
		t.Fatalf("last hangout = %+v, want at the mall", s.LastTogether)
	}
	if s.NearMissCount != 0 {
		t.Fatalf("near misses = %d, want 0 (coming home together isn't one)", s.NearMissCount)
	}
}

func TestNearMissWhenWalkingPastOrMissingEachOtherByMinutes(t *testing.T) {
	d1 := encFrom.Add(3*day + 10*time.Hour)
	// B sits in a café; A walks by about 250 m south of it.
	b1 := stay(d1, cafeLat, cafeLng, time.Hour)
	a1 := walk(d1.Add(20*time.Minute), cafeLat-0.00225, cafeLng-0.006, 16)
	// A week later A walks out of the mall a quarter of an hour before B gets there.
	d2 := encFrom.Add(10*day + 15*time.Hour)
	a2 := merged(stay(d2, mallLat, mallLng, 40*time.Minute), walk(d2.Add(42*time.Minute), mallLat, mallLng+0.0015, 16))
	b2 := stay(d2.Add(55*time.Minute), mallLat+0.0002, mallLng, time.Hour)

	s := FindEncounters(merged(a1, a2), merged(b1, b2), encFrom, encTo, 30)
	if s.TogetherCount != 0 {
		t.Fatalf("hangouts = %d, want 0", s.TogetherCount)
	}
	if s.NearMissCount != 2 {
		t.Fatalf("near misses = %d, want 2", s.NearMissCount)
	}
	last := s.LastNearMiss
	if last == nil || last.MinutesApart < 12 || last.MinutesApart > 18 || last.DistanceM != 0 {
		t.Fatalf("last near miss = %+v, want missed by about 15 minutes", last)
	}
	only := FindEncounters(a1, b1, encFrom, encTo, 30)
	if only.LastNearMiss == nil || only.LastNearMiss.DistanceM < 200 || only.LastNearMiss.DistanceM > 300 {
		t.Fatalf("walk-by = %+v, want about 250 m apart", only.LastNearMiss)
	}
}

func TestArrivingToMeetIsAHangoutNotANearMiss(t *testing.T) {
	at := encFrom.Add(7*day + 12*time.Hour)
	a := stay(at, cafeLat, cafeLng, 2*time.Hour)
	// B walks in from 600 m west and stays an hour.
	b := merged(walk(at.Add(30*time.Minute), cafeLat, cafeLng-0.0075, 10), stay(at.Add(40*time.Minute), cafeLat, cafeLng+0.0001, time.Hour))
	s := FindEncounters(a, b, encFrom, encTo, 30)
	if s.TogetherCount != 1 || s.NearMissCount != 0 {
		t.Fatalf("hangouts = %d, near misses = %d; want 1 and 0", s.TogetherCount, s.NearMissCount)
	}
}

func TestNeighboursAreNotANearMissEveryNight(t *testing.T) {
	var a, b [][]PointInput
	for d := 0; d < 20; d++ {
		night := encFrom.Add(time.Duration(d)*day + 19*time.Hour)
		a = append(a, stay(night, homeLat, homeLng, 10*time.Hour))
		b = append(b, stay(night, homeLat+0.0027, homeLng, 10*time.Hour)) // 300 m away
	}
	s := FindEncounters(merged(a...), merged(b...), encFrom, encTo, 30)
	if s.TogetherCount != 0 || s.NearMissCount != 0 {
		t.Fatalf("hangouts = %d, near misses = %d; want none for neighbours", s.TogetherCount, s.NearMissCount)
	}
}
