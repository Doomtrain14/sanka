package locations

import (
	"context"
	"testing"
	"time"

	"github.com/Doomtrain14/sanka/backend/internal/places"
)

// track builds points moving north from (lat, lng) every step seconds.
func track(start time.Time, lat, lng, dLat float64, n int, step time.Duration, act string, speed float64) []PointInput {
	out := make([]PointInput, 0, n)
	for i := 0; i < n; i++ {
		out = append(out, PointInput{
			Latitude: lat + float64(i)*dLat, Longitude: lng, SpeedMPS: speed, AccuracyM: 8,
			ActivityType: act, RecordedAt: start.Add(time.Duration(i) * step),
		})
	}
	return out
}

func TestSmoothingAbsorbsRedLightIntoDrive(t *testing.T) {
	base := time.Now().UTC().Add(-time.Hour)
	pts := track(base, 14.60, 121.0, 0.002, 4, 20*time.Second, "driving", 12)
	pts = append(pts, track(base.Add(80*time.Second), 14.606, 121.0, 0, 3, 40*time.Second, "stationary", 0)...)
	pts = append(pts, track(base.Add(200*time.Second), 14.606, 121.0, 0.002, 4, 20*time.Second, "driving", 12)...)

	segs, summary := BuildActivitySegments(pts)
	if len(segs) != 1 || segs[0].ActivityType != "driving" {
		t.Fatalf("expected one continuous drive, got %d segments: %+v", len(segs), segs)
	}
	if summary.StopCount != 0 {
		t.Fatalf("a red light is not a stop")
	}
}

func TestNormalizeActivityUsesFourBuckets(t *testing.T) {
	cases := map[string]string{"cycling": "driving", "on_bicycle": "driving", "transit": "driving", "automotive": "driving", "on_foot": "walking", "still": "stationary"}
	for in, want := range cases {
		if got := NormalizeActivity(in, 0); got != want {
			t.Errorf("NormalizeActivity(%q) = %q, want %q", in, got, want)
		}
	}
	if got := NormalizeActivity("unknown", 6.0); got != "driving" {
		t.Errorf("6 m/s without a label should be driving, got %q", got)
	}
}

func TestSmoothingKeepsSparseButRealActivityChanges(t *testing.T) {
	base := time.Now().UTC().Add(-time.Hour)
	pts := []PointInput{
		{Latitude: 14.5950, Longitude: 120.9842, AccuracyM: 8, SpeedMPS: 1.4, ActivityType: "walking", RecordedAt: base},
		{Latitude: 14.5980, Longitude: 120.9842, AccuracyM: 8, SpeedMPS: 12, ActivityType: "driving", RecordedAt: base.Add(2 * time.Minute)},
		{Latitude: 14.6015, Longitude: 120.9842, AccuracyM: 8, SpeedMPS: 1.2, ActivityType: "walking", RecordedAt: base.Add(4 * time.Minute)},
	}
	segs, _ := BuildActivitySegments(pts)
	if len(segs) != 3 {
		t.Fatalf("a 4 minute interruption is not noise; expected 3 segments, got %d", len(segs))
	}
}

func TestTimelineGroupsJourneyBetweenStays(t *testing.T) {
	base := time.Now().UTC().Add(-3 * time.Hour)
	var pts []PointInput
	// At home for 30 minutes.
	pts = append(pts, track(base, 14.6000, 121.0000, 0, 16, 2*time.Minute, "stationary", 0)...)
	t0 := base.Add(31 * time.Minute)
	// Walk ~330 m to the car, drive ~4.4 km, a 5 minute stop for coffee, drive on, park.
	pts = append(pts, track(t0, 14.6000, 121.0000, 0.0005, 7, 40*time.Second, "walking", 1.4)...)
	t1 := t0.Add(5 * time.Minute)
	pts = append(pts, track(t1, 14.6035, 121.0000, 0.004, 11, 30*time.Second, "driving", 14)...)
	t2 := t1.Add(6 * time.Minute)
	pts = append(pts, track(t2, 14.6435, 121.0000, 0, 6, time.Minute, "stationary", 0)...)
	t3 := t2.Add(6 * time.Minute)
	pts = append(pts, track(t3, 14.6435, 121.0000, 0.004, 6, 30*time.Second, "driving", 14)...)
	// At the office for 40 minutes.
	t4 := t3.Add(3 * time.Minute)
	pts = append(pts, track(t4, 14.6635, 121.0000, 0, 21, 2*time.Minute, "stationary", 0)...)

	segs, _ := BuildActivitySegments(pts)
	tl := BuildTimeline(segs, t4.Add(41*time.Minute))
	if len(tl) != 3 {
		t.Fatalf("expected stay, journey, stay; got %d entries: %+v", len(tl), tl)
	}
	if tl[0].Kind != TimelineStay || tl[1].Kind != TimelineJourney || tl[2].Kind != TimelineStay {
		t.Fatalf("unexpected kinds: %s %s %s", tl[0].Kind, tl[1].Kind, tl[2].Kind)
	}
	j := tl[1]
	if len(j.Segments) != 4 {
		t.Fatalf("journey should hold walk, drive, coffee stop, drive; got %d segments", len(j.Segments))
	}
	if j.PrimaryActivity != "driving" || len(j.Activities) != 2 || j.Activities[0] != "walking" {
		t.Fatalf("unexpected journey activities: primary=%s all=%v", j.PrimaryActivity, j.Activities)
	}
	if HaversineMeters(j.StartLat, j.StartLng, 14.6000, 121.0) > 30 || HaversineMeters(j.EndLat, j.EndLng, 14.6635, 121.0) > 30 {
		t.Fatalf("journey should run from the home stay to the office stay: %+v", j)
	}
	if j.Ongoing {
		t.Fatalf("journey ending at a stay is finished")
	}
}

func TestTimelineFoldsPotteringIntoStay(t *testing.T) {
	base := time.Now().UTC().Add(-2 * time.Hour)
	var pts []PointInput
	pts = append(pts, track(base, 14.6000, 121.0000, 0, 11, 2*time.Minute, "stationary", 0)...)
	// A 60 m walk to the gate and back.
	pts = append(pts, track(base.Add(21*time.Minute), 14.6000, 121.0000, 0.0002, 3, 30*time.Second, "walking", 1.2)...)
	pts = append(pts, track(base.Add(23*time.Minute), 14.6001, 121.0000, 0, 11, 2*time.Minute, "stationary", 0)...)

	segs, _ := BuildActivitySegments(pts)
	tl := BuildTimeline(segs, base.Add(2*time.Hour))
	if len(tl) != 1 || tl[0].Kind != TimelineStay {
		t.Fatalf("expected a single stay, got %+v", tl)
	}
}

func TestTimelineMarksJourneyInProgress(t *testing.T) {
	now := time.Now().UTC()
	base := now.Add(-50 * time.Minute)
	pts := track(base, 14.6000, 121.0000, 0, 16, 2*time.Minute, "stationary", 0)
	pts = append(pts, track(now.Add(-15*time.Minute), 14.6000, 121.0000, 0.003, 15, time.Minute, "driving", 10)...)

	segs, _ := BuildActivitySegments(pts)
	tl := BuildTimeline(segs, now)
	last := tl[len(tl)-1]
	if last.Kind != TimelineJourney || !last.Ongoing {
		t.Fatalf("expected an ongoing journey at the end, got %+v", last)
	}
}

type fakeResolver struct{ calls int }

func (f *fakeResolver) Resolve(_ context.Context, coords []places.LatLng, _ time.Duration) (map[string]*places.Place, bool) {
	f.calls++
	out := map[string]*places.Place{}
	for _, c := range coords {
		out[places.CellKey(c.Lat, c.Lng)] = &places.Place{Name: "Cafe", City: "Quezon City"}
	}
	return out, true
}

func TestAnnotatePlacesSkipsDrivesAndReportsPending(t *testing.T) {
	base := time.Now().UTC().Add(-2 * time.Hour)
	pts := track(base, 14.6000, 121.0000, 0, 11, 2*time.Minute, "stationary", 0)
	pts = append(pts, track(base.Add(21*time.Minute), 14.6000, 121.0000, 0.003, 10, 30*time.Second, "driving", 12)...)
	pts = append(pts, track(base.Add(26*time.Minute), 14.6270, 121.0000, 0, 11, 2*time.Minute, "stationary", 0)...)
	segs, summary := BuildActivitySegments(pts)
	hist := &MemberHistoryResponse{Summary: summary, Segments: segs, Timeline: BuildTimeline(segs, base.Add(3*time.Hour))}

	res := &fakeResolver{}
	svc := &Service{places: res}
	svc.annotatePlaces(context.Background(), hist)
	if res.calls != 1 || !hist.PlacesPending {
		t.Fatalf("expected one batched lookup reporting pending places")
	}
	for _, e := range hist.Timeline {
		if e.StartPlace == nil || e.EndPlace == nil {
			t.Fatalf("every entry should be named: %+v", e)
		}
	}
	for _, s := range hist.Segments {
		if s.ActivityType == "driving" && s.Place != nil {
			t.Fatalf("drives are described by their journey, not a place")
		}
	}
}

func TestMallVisitCapturedWhenPhoneSleepsIndoors(t *testing.T) {
	now := time.Now().UTC()
	base := now.Add(-3 * time.Hour)
	var pts []PointInput
	// Drive to SM Aura (14.5454, 121.0537), then iOS settles and emits ONE stationary point before
	// turning GPS off for 70 minutes until geofence exit wakes it 120 m away.
	pts = append(pts, track(base, 14.5200, 121.0537, 0.0025, 11, 30*time.Second, "driving", 12)...)
	arrive := base.Add(6 * time.Minute)
	pts = append(pts, PointInput{Latitude: 14.5454, Longitude: 121.0537, AccuracyM: 35, ActivityType: "stationary", RecordedAt: arrive})
	leave := arrive.Add(70 * time.Minute)
	pts = append(pts, track(leave, 14.5464, 121.0537, -0.0025, 11, 30*time.Second, "driving", 12)...)

	segs, _ := BuildActivitySegmentsAt(pts, now)
	tl := BuildTimeline(segs, now)
	if len(tl) != 3 || tl[0].Kind != TimelineJourney || tl[1].Kind != TimelineStay || tl[2].Kind != TimelineJourney {
		t.Fatalf("expected [journey, mall stay, journey], got %+v", tl)
	}
	if tl[1].DurationSec < 60*60 {
		t.Fatalf("expected ~70 min mall stay, got %ds", tl[1].DurationSec)
	}
}

func TestOngoingSettledVisitAndUndergroundMallGapAreCaptured(t *testing.T) {
	now := time.Now().UTC()
	base := now.Add(-2 * time.Hour)
	// Underground mall with zero indoor fixes for 40 min, then drive to a second place and settle 25 min ago.
	var pts []PointInput
	pts = append(pts, track(base, 14.5300, 121.0537, 0.0015, 10, 20*time.Second, "driving", 11)...)
	enterMall := base.Add(4 * time.Minute)
	pts = append(pts, PointInput{Latitude: 14.5454, Longitude: 121.0537, AccuracyM: 15, SpeedMPS: 3, ActivityType: "driving", RecordedAt: enterMall})
	exitMall := enterMall.Add(40 * time.Minute)
	pts = append(pts, track(exitMall, 14.5459, 121.0540, 0.002, 8, 25*time.Second, "driving", 11)...)
	settledAt := now.Add(-25 * time.Minute)
	pts = append(pts, PointInput{Latitude: 14.5610, Longitude: 121.0540, AccuracyM: 140, ActivityType: "stationary", RecordedAt: settledAt})

	cleaned := FilterLocationBatch(pts)
	segs, _ := BuildActivitySegmentsAt(cleaned, now)
	tl := BuildTimeline(segs, now)
	if len(tl) != 4 || tl[1].Kind != TimelineStay || tl[3].Kind != TimelineStay || !tl[3].Ongoing {
		t.Fatalf("expected [journey, underground mall stay, journey, ongoing stay], got %+v", tl)
	}
}

func TestDrivingSlowdownAndFlyingGapHandling(t *testing.T) {
	base := time.Now().UTC().Add(-time.Hour)
	// Slowing down in traffic: driving -> running -> walking -> stationary -> driving, then ramp slowdown at end.
	var pts []PointInput
	pts = append(pts, track(base, 14.5500, 121.0200, 0.002, 5, 15*time.Second, "driving", 13)...)
	pts = append(pts, PointInput{Latitude: 14.5585, Longitude: 121.0200, AccuracyM: 10, SpeedMPS: 3.5, ActivityType: "running", RecordedAt: base.Add(75 * time.Second)})
	pts = append(pts, PointInput{Latitude: 14.5588, Longitude: 121.0200, AccuracyM: 10, SpeedMPS: 1.6, ActivityType: "walking", RecordedAt: base.Add(95 * time.Second)})
	pts = append(pts, PointInput{Latitude: 14.5589, Longitude: 121.0200, AccuracyM: 10, SpeedMPS: 0, ActivityType: "stationary", RecordedAt: base.Add(125 * time.Second)})
	pts = append(pts, track(base.Add(160*time.Second), 14.5592, 121.0200, 0.002, 5, 15*time.Second, "driving", 12)...)
	pts = append(pts, PointInput{Latitude: 14.5680, Longitude: 121.0200, AccuracyM: 10, SpeedMPS: 3.2, ActivityType: "running", RecordedAt: base.Add(240 * time.Second)})

	segs, _ := BuildActivitySegments(pts)
	if len(segs) != 1 || segs[0].ActivityType != "driving" {
		t.Fatalf("traffic slowdown and parking ramp should stay one drive, got %+v", segs)
	}

	// Sparse signal loss across 1.5 km in 3 minutes splits the segment so no straight line flies over blocks,
	// while BuildTimeline keeps them in one journey.
	gapPts := append([]PointInput{}, track(base, 14.5500, 121.0200, 0.001, 4, 15*time.Second, "driving", 10)...)
	gapPts = append(gapPts, track(base.Add(4*time.Minute), 14.5650, 121.0350, 0.001, 4, 15*time.Second, "driving", 10)...)
	gSegs, _ := BuildActivitySegments(gapPts)
	if len(gSegs) != 2 {
		t.Fatalf("expected 2 segments across 1.5 km / 3 min signal gap, got %d", len(gSegs))
	}
	gTl := BuildTimeline(gSegs, base.Add(30*time.Minute))
	if len(gTl) != 1 || gTl[0].Kind != TimelineJourney {
		t.Fatalf("split segments should still belong to one journey, got %+v", gTl)
	}
}
