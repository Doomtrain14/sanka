package locations

import (
	"context"
	"time"

	"github.com/Doomtrain14/sanka/backend/internal/places"
)

// PlaceResolver names coordinates for the timeline (implemented by places.Service).
type PlaceResolver interface {
	Resolve(ctx context.Context, coords []places.LatLng, budget time.Duration) (map[string]*places.Place, bool)
}

const (
	// A stop this long ends a journey and becomes a stay ("At Home · 2 h").
	stayMinSec = 600
	// Without data for this long, movement before and after belongs to different journeys.
	journeyGapSec = 1800.0
	// Pottering around a place (moving and ending up within this distance) isn't a journey.
	trivialMoveM = 150.0
	// Stays this close together are one visit, even across a long gap without data.
	sameStayRadiusM   = 250.0
	sameStayMaxGapSec = 6 * 3600.0
	// A journey starts/ends at a neighbouring stay when its first/last point is this close, even if
	// the phone reported nothing for a while (iOS only wakes the app after ~500 m in the background).
	stayLinkRadiusM = 1500.0
	// A journey whose last point is this recent is still in progress.
	ongoingWindow = 10 * time.Minute
	// How long a history request waits for new place lookups before returning.
	placeLookupBudget = 2500 * time.Millisecond
	// The live map refreshes every few seconds, so it waits less and picks up the rest next time.
	liveLookupBudget = 1200 * time.Millisecond
)

// TimelineEntry is either a stay at one place or a journey from one place to another made of
// one or more activity segments (indexes into MemberHistoryResponse.Segments, chronological).
type TimelineEntry struct {
	Kind            string        `json:"kind"`
	StartedAt       time.Time     `json:"started_at"`
	EndedAt         time.Time     `json:"ended_at"`
	DurationSec     int64         `json:"duration_sec"`
	DistanceM       float64       `json:"distance_m"`
	PrimaryActivity string        `json:"primary_activity"`
	Activities      []string      `json:"activities"`
	Segments        []int         `json:"segments"`
	StartLat        float64       `json:"start_lat"`
	StartLng        float64       `json:"start_lng"`
	EndLat          float64       `json:"end_lat"`
	EndLng          float64       `json:"end_lng"`
	StartPlace      *places.Place `json:"start_place,omitempty"`
	EndPlace        *places.Place `json:"end_place,omitempty"`
	Ongoing         bool          `json:"ongoing,omitempty"`
}

const (
	TimelineStay    = "stay"
	TimelineJourney = "journey"
)

func isMovingActivity(act string) bool {
	return act != "stationary" && act != "unknown" && act != ""
}

func isVehicleActivity(act string) bool {
	return act == "driving" || act == "transit" || act == "cycling"
}

// smoothRawSegments absorbs brief activity flips into the surrounding activity: GPS speed noise
// mid-walk, or slowing down / stopping at a red light / crawling in traffic during a drive.
func smoothRawSegments(raw [][]PointInput, maxGapSec float64) [][]PointInput {
	for {
		merged := false

		// 1. Collapse multi-segment slowdowns / red lights (e.g. driving -> running -> walking ->
		// stationary -> driving) when the whole interruption between two drives is <= 4 minutes.
		for i := 0; i < len(raw) && !merged; i++ {
			if !isVehicleActivity(raw[i][0].ActivityType) {
				continue
			}
			outer := raw[i][0].ActivityType
			for j := i + 2; j < len(raw) && j <= i+5; j++ {
				if raw[j][0].ActivityType != outer {
					continue
				}
				span := raw[j][0].RecordedAt.Sub(raw[i][len(raw[i])-1].RecordedAt).Seconds()
				if span < 0 || span > 240.0 {
					continue
				}
				ok := true
				var footDist float64
				for k := i + 1; k < j; k++ {
					prevEnd := raw[k-1][len(raw[k-1])-1].RecordedAt
					if raw[k][0].RecordedAt.Sub(prevEnd).Seconds() > maxGapSec {
						ok = false
						break
					}
					seg := raw[k]
					dur := seg[len(seg)-1].RecordedAt.Sub(seg[0].RecordedAt).Seconds()
					if seg[0].ActivityType == "stationary" && dur >= 180 {
						ok = false
						break
					}
					if seg[0].ActivityType == "walking" || seg[0].ActivityType == "running" {
						for m := 1; m < len(seg); m++ {
							footDist += HaversineMeters(seg[m-1].Latitude, seg[m-1].Longitude, seg[m].Latitude, seg[m].Longitude)
						}
					}
				}
				if !ok || raw[j][0].RecordedAt.Sub(raw[j-1][len(raw[j-1])-1].RecordedAt).Seconds() > maxGapSec || footDist > 300 {
					continue
				}
				var combined []PointInput
				for k := i; k <= j; k++ {
					for _, p := range raw[k] {
						p.ActivityType = outer
						combined = append(combined, p)
					}
				}
				out := make([][]PointInput, 0, len(raw)-(j-i))
				out = append(out, raw[:i]...)
				out = append(out, combined)
				out = append(out, raw[j+1:]...)
				raw = out
				merged = true
				break
			}
		}
		if merged {
			continue
		}

		// 2. General single-segment flip between identical activities (<= 60 s).
		for i := 1; i+1 < len(raw); i++ {
			prev, cur, next := raw[i-1], raw[i], raw[i+1]
			outer := prev[0].ActivityType
			inner := cur[0].ActivityType
			if inner == outer || next[0].ActivityType != outer {
				continue
			}
			if cur[0].RecordedAt.Sub(prev[len(prev)-1].RecordedAt).Seconds() > maxGapSec ||
				next[0].RecordedAt.Sub(cur[len(cur)-1].RecordedAt).Seconds() > maxGapSec {
				continue
			}
			if next[0].RecordedAt.Sub(prev[len(prev)-1].RecordedAt).Seconds() > 60.0 {
				continue
			}
			combined := make([]PointInput, 0, len(prev)+len(cur)+len(next))
			combined = append(combined, prev...)
			for _, p := range cur {
				p.ActivityType = outer
				combined = append(combined, p)
			}
			combined = append(combined, next...)
			out := make([][]PointInput, 0, len(raw)-2)
			out = append(out, raw[:i-1]...)
			out = append(out, combined)
			out = append(out, raw[i+2:]...)
			raw = out
			merged = true
			break
		}
		if merged {
			continue
		}

		// 3. Brief speed-classified "running" (or unconfirmed slowdown <= 45 s) right at the start
		// or end of a real drive (e.g. pulling into a parking ramp or accelerating onto a street).
		for i := 0; i+1 < len(raw); i++ {
			a, b := raw[i], raw[i+1]
			gap := b[0].RecordedAt.Sub(a[len(a)-1].RecordedAt).Seconds()
			if gap < 0 || gap > 30.0 {
				continue
			}
			if isVehicleActivity(a[0].ActivityType) && isBriefDriveTailOrHead(a, b) {
				outer := a[0].ActivityType
				combined := append([]PointInput{}, a...)
				for _, p := range b {
					p.ActivityType = outer
					combined = append(combined, p)
				}
				raw = append(append(raw[:i], combined), raw[i+2:]...)
				merged = true
				break
			}
			if isVehicleActivity(b[0].ActivityType) && isBriefDriveTailOrHead(b, a) {
				outer := b[0].ActivityType
				var combined []PointInput
				for _, p := range a {
					p.ActivityType = outer
					combined = append(combined, p)
				}
				combined = append(combined, b...)
				raw = append(append(raw[:i], combined), raw[i+2:]...)
				merged = true
				break
			}
		}
		if !merged {
			return raw
		}
	}
}

func isBriefDriveTailOrHead(drive, adj []PointInput) bool {
	act := adj[0].ActivityType
	if act != "running" && act != "walking" {
		return false
	}
	driveDur := drive[len(drive)-1].RecordedAt.Sub(drive[0].RecordedAt).Seconds()
	var maxDriveSpeed float64
	for _, p := range drive {
		if p.SpeedMPS > maxDriveSpeed {
			maxDriveSpeed = p.SpeedMPS
		}
	}
	if driveDur < 20 && maxDriveSpeed < 5.5 {
		return false
	}
	adjDur := adj[len(adj)-1].RecordedAt.Sub(adj[0].RecordedAt).Seconds()
	if adjDur > 45.0 {
		return false
	}
	// High-confidence pedometer/coprocessor walking is a real walk to/from the parked car.
	if act == "walking" {
		for _, p := range adj {
			if p.ActivityConfidence == "high" {
				return false
			}
		}
	}
	return true
}

func segmentFirst(s ActivitySegment) (float64, float64) {
	if len(s.Points) > 0 {
		return s.Points[0].Latitude, s.Points[0].Longitude
	}
	return s.CenterLat, s.CenterLng
}

func segmentLast(s ActivitySegment) (float64, float64) {
	if len(s.Points) > 0 {
		p := s.Points[len(s.Points)-1]
		return p.Latitude, p.Longitude
	}
	return s.CenterLat, s.CenterLng
}

type timelineBlock struct {
	stay bool
	idx  []int
}

// BuildTimeline groups chronological activity segments into stays (long stops) and journeys
// between them, e.g. "Home → Office" made of a walk, a drive and a short stop.
func BuildTimeline(segs []ActivitySegment, now time.Time) []TimelineEntry {
	if len(segs) == 0 {
		return []TimelineEntry{}
	}
	gapBetween := func(a, b int) float64 { return segs[b].StartedAt.Sub(segs[a].EndedAt).Seconds() }

	blocks := make([]timelineBlock, 0)
	for i, s := range segs {
		isStay := s.IsStop && s.DurationSec >= stayMinSec
		if n := len(blocks); n > 0 && !isStay && !blocks[n-1].stay {
			last := blocks[n-1].idx[len(blocks[n-1].idx)-1]
			if gapBetween(last, i) <= journeyGapSec {
				blocks[n-1].idx = append(blocks[n-1].idx, i)
				continue
			}
		}
		blocks = append(blocks, timelineBlock{stay: isStay, idx: []int{i}})
	}

	moving := func(b timelineBlock) (float64, float64) {
		var dist float64
		for _, i := range b.idx {
			if isMovingActivity(segs[i].ActivityType) {
				dist += segs[i].DistanceM
			}
		}
		lat1, lng1 := segmentFirst(segs[b.idx[0]])
		lat2, lng2 := segmentLast(segs[b.idx[len(b.idx)-1]])
		return dist, HaversineMeters(lat1, lng1, lat2, lng2)
	}

	// Fold pottering-about into the neighbouring stay so it doesn't show up as a journey.
	folded := make([]timelineBlock, 0, len(blocks))
	for k := 0; k < len(blocks); k++ {
		b := blocks[k]
		if !b.stay {
			dist, disp := moving(b)
			if dist < trivialMoveM && disp < trivialMoveM {
				if n := len(folded); n > 0 && folded[n-1].stay && gapBetween(folded[n-1].idx[len(folded[n-1].idx)-1], b.idx[0]) <= journeyGapSec {
					folded[n-1].idx = append(folded[n-1].idx, b.idx...)
					continue
				}
				if k+1 < len(blocks) && blocks[k+1].stay && gapBetween(b.idx[len(b.idx)-1], blocks[k+1].idx[0]) <= journeyGapSec {
					blocks[k+1].idx = append(append([]int{}, b.idx...), blocks[k+1].idx...)
					continue
				}
				if dist == 0 {
					// Only standing still: show it as a (short) stay rather than an empty journey.
					b.stay = true
				}
			}
		}
		folded = append(folded, b)
	}

	stayCenter := func(b timelineBlock) (float64, float64) {
		best := -1
		for _, i := range b.idx {
			if segs[i].IsStop || !isMovingActivity(segs[i].ActivityType) {
				if best < 0 || segs[i].DurationSec > segs[best].DurationSec {
					best = i
				}
			}
		}
		if best < 0 {
			best = b.idx[0]
		}
		return segs[best].CenterLat, segs[best].CenterLng
	}

	// Two stays at the same place with only pottering in between are one visit.
	merged := make([]timelineBlock, 0, len(folded))
	for _, b := range folded {
		if n := len(merged); n > 0 && b.stay && merged[n-1].stay {
			prev := merged[n-1]
			lat1, lng1 := stayCenter(prev)
			lat2, lng2 := stayCenter(b)
			if HaversineMeters(lat1, lng1, lat2, lng2) <= sameStayRadiusM &&
				gapBetween(prev.idx[len(prev.idx)-1], b.idx[0]) <= sameStayMaxGapSec {
				merged[n-1].idx = append(merged[n-1].idx, b.idx...)
				continue
			}
		}
		merged = append(merged, b)
	}

	entries := make([]TimelineEntry, 0, len(merged))
	for k, b := range merged {
		first, last := segs[b.idx[0]], segs[b.idx[len(b.idx)-1]]
		e := TimelineEntry{
			StartedAt:   first.StartedAt,
			EndedAt:     last.EndedAt,
			DurationSec: int64(last.EndedAt.Sub(first.StartedAt).Seconds()),
			Segments:    append([]int{}, b.idx...),
			Activities:  []string{},
		}
		if b.stay {
			e.Kind = TimelineStay
			e.PrimaryActivity = "stationary"
			e.StartLat, e.StartLng = stayCenter(b)
			e.EndLat, e.EndLng = e.StartLat, e.StartLng
			if k == len(merged)-1 && now.Sub(last.EndedAt) <= ongoingWindow {
				e.Ongoing = true
			}
			entries = append(entries, e)
			continue
		}

		e.Kind = TimelineJourney
		byActivity := map[string]float64{}
		for _, i := range b.idx {
			s := segs[i]
			if !isMovingActivity(s.ActivityType) {
				continue
			}
			e.DistanceM += s.DistanceM
			if _, ok := byActivity[s.ActivityType]; !ok {
				e.Activities = append(e.Activities, s.ActivityType)
			}
			byActivity[s.ActivityType] += s.DistanceM
		}
		e.PrimaryActivity = "stationary"
		best := -1.0
		for _, act := range e.Activities {
			if byActivity[act] > best {
				best = byActivity[act]
				e.PrimaryActivity = act
			}
		}
		e.DistanceM = float64(int64(e.DistanceM*10+0.5)) / 10

		linked := func(stay timelineBlock, gap, lat, lng float64) (float64, float64, bool) {
			sLat, sLng := stayCenter(stay)
			if gap <= journeyGapSec || (gap <= sameStayMaxGapSec && HaversineMeters(sLat, sLng, lat, lng) <= stayLinkRadiusM) {
				return sLat, sLng, true
			}
			return 0, 0, false
		}
		e.StartLat, e.StartLng = segmentFirst(first)
		if k > 0 && merged[k-1].stay {
			if lat, lng, ok := linked(merged[k-1], gapBetween(merged[k-1].idx[len(merged[k-1].idx)-1], b.idx[0]), e.StartLat, e.StartLng); ok {
				e.StartLat, e.StartLng = lat, lng
			}
		}
		e.EndLat, e.EndLng = segmentLast(last)
		endLinked := false
		if k+1 < len(merged) && merged[k+1].stay {
			if lat, lng, ok := linked(merged[k+1], gapBetween(b.idx[len(b.idx)-1], merged[k+1].idx[0]), e.EndLat, e.EndLng); ok {
				e.EndLat, e.EndLng, endLinked = lat, lng, true
			}
		}
		if !endLinked && k == len(merged)-1 && now.Sub(last.EndedAt) <= ongoingWindow {
			e.Ongoing = true
		}
		entries = append(entries, e)
	}
	return entries
}

// placeCoords lists where the timeline needs names, newest first so the top of the list is
// resolved within the request budget.
func placeCoords(segs []ActivitySegment, timeline []TimelineEntry) []places.LatLng {
	coords := make([]places.LatLng, 0, len(timeline)*2+len(segs))
	for k := len(timeline) - 1; k >= 0; k-- {
		e := timeline[k]
		coords = append(coords, places.LatLng{Lat: e.EndLat, Lng: e.EndLng})
		if e.Kind == TimelineJourney {
			coords = append(coords, places.LatLng{Lat: e.StartLat, Lng: e.StartLng})
			for j := len(e.Segments) - 1; j >= 0; j-- {
				if s := segs[e.Segments[j]]; segmentWantsPlace(s) {
					coords = append(coords, places.LatLng{Lat: s.CenterLat, Lng: s.CenterLng})
				}
			}
		}
	}
	return coords
}

// Stops and on-foot/bike segments get "at"/"near" names; drives are described by their journey.
func segmentWantsPlace(s ActivitySegment) bool {
	switch s.ActivityType {
	case "driving", "transit":
		return false
	}
	return true
}

// MaxPlaceLookups caps one LookupPlaces request.
const MaxPlaceLookups = 40

// LookupPlaces names arbitrary points (e.g. along a journey being replayed), in input order; nil
// where nothing is known yet. pending is true while some are still being looked up.
func (s *Service) LookupPlaces(ctx context.Context, coords []places.LatLng) ([]*places.Place, bool) {
	out := make([]*places.Place, len(coords))
	if s.places == nil || len(coords) == 0 {
		return out, false
	}
	found, pending := s.places.Resolve(ctx, coords, placeLookupBudget)
	for i, c := range coords {
		out[i] = found[places.CellKey(c.Lat, c.Lng)]
	}
	return out, pending
}

func (s *Service) annotatePlaces(ctx context.Context, hist *MemberHistoryResponse) {
	if s.places == nil || len(hist.Timeline) == 0 {
		return
	}
	found, pending := s.places.Resolve(ctx, placeCoords(hist.Segments, hist.Timeline), placeLookupBudget)
	hist.PlacesPending = pending
	lookup := func(lat, lng float64) *places.Place { return found[places.CellKey(lat, lng)] }
	for i := range hist.Timeline {
		e := &hist.Timeline[i]
		e.StartPlace = lookup(e.StartLat, e.StartLng)
		e.EndPlace = lookup(e.EndLat, e.EndLng)
		if e.Kind == TimelineJourney {
			for _, j := range e.Segments {
				if seg := &hist.Segments[j]; segmentWantsPlace(*seg) {
					seg.Place = lookup(seg.CenterLat, seg.CenterLng)
				}
			}
		}
	}
}
