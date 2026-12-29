package locations

import (
	"context"
	"math"
	"sort"
	"strconv"
	"time"

	"github.com/Doomtrain14/sanka/backend/internal/places"
	"github.com/google/uuid"
)

// Encounters: how often two people were together ("hangouts") and how often they nearly met.
// Both tracks are read one minute at a time over the history period:
//   - together: within togetherRadiusM of each other for at least minHangoutMinutes (gaps of up to
//     hangoutGapMinutes inside one hangout are fine). Time at places they share day in, day out
//     (a home or office they are at together for hours on many days) doesn't count, so a family
//     living together isn't "hanging out" every night.
//   - near miss: within nearMissRadiusM at the same time without being together, or at the same
//     spot less than missedByMinutes apart. Arriving at or leaving a hangout doesn't count, and
//     neither do spots where it happens all the time (neighbours, offices next door, a commute).
const (
	togetherRadiusM      = 120.0
	nearMissRadiusM      = 400.0
	minHangoutMinutes    = 10
	hangoutGapMinutes    = 20
	nearMissGapMinutes   = 10
	nearMissClearMinutes = 20
	missedByMinutes      = 30
	// A fix stands for where someone is for this long, or longer while still: phones at rest
	// report little, so a still fix lasts until the next one when that is nearby, or until they
	// must have left to reach it when it is moving away. The newest still fix lasts until now.
	holdMovingSec    = 10 * 60
	holdStillSec     = 12 * 3600
	holdLastStillSec = 3 * 3600
	stillLinkM       = 200.0
	// Places are compared on a grid of about 220 m (cells and their neighbours).
	encounterCellDeg = 0.002
	// A shared place averages this many minutes together a day.
	sharedPlaceMinPerDay = 240
	// How long the encounter numbers are reused before being worked out again.
	encounterCacheTTL = 5 * time.Minute
)

// Encounter is one hangout or near miss.
type Encounter struct {
	StartedAt   time.Time `json:"started_at"`
	EndedAt     time.Time `json:"ended_at"`
	DurationSec int64     `json:"duration_sec"`
	Lat         float64   `json:"lat"`
	Lng         float64   `json:"lng"`
	// Near misses: how close they came at the same moment...
	DistanceM int `json:"distance_m,omitempty"`
	// ...or how many minutes apart they were at the same spot.
	MinutesApart int           `json:"minutes_apart,omitempty"`
	Place        *places.Place `json:"place,omitempty"`
}

// EncounterStats compares the viewer's history with a member's over the history period.
type EncounterStats struct {
	Days          int        `json:"days"`
	TogetherCount int        `json:"together_count"`
	TogetherSec   int64      `json:"together_sec"`
	NearMissCount int        `json:"near_miss_count"`
	LastTogether  *Encounter `json:"last_together,omitempty"`
	LastNearMiss  *Encounter `json:"last_near_miss,omitempty"`
	PlacesPending bool       `json:"places_pending,omitempty"`
}

type trackSample struct {
	ok       bool
	moving   bool
	lat, lng float64
}

func pointMoving(p PointInput) bool {
	return isMovingActivity(p.ActivityType) || p.SpeedMPS > 1.0
}

// sampleTrack says where someone was at each minute from `from` (n minutes, the last being
// "now"), as far as known. pts must be in time order.
func sampleTrack(pts []PointInput, from time.Time, n int) []trackSample {
	now := from.Add(time.Duration(n-1) * time.Minute)
	out := make([]trackSample, n)
	i := -1
	for m := 0; m < n; m++ {
		t := from.Add(time.Duration(m) * time.Minute)
		for i+1 < len(pts) && !pts[i+1].RecordedAt.After(t) {
			i++
		}
		if i < 0 {
			continue
		}
		p := pts[i]
		since := t.Sub(p.RecordedAt).Seconds()
		if i+1 < len(pts) {
			q := pts[i+1]
			gap := q.RecordedAt.Sub(p.RecordedAt).Seconds()
			d := HaversineMeters(p.Latitude, p.Longitude, q.Latitude, q.Longitude)
			switch {
			case gap <= holdMovingSec && gap > 0:
				f := since / gap
				out[m] = trackSample{
					ok:     true,
					moving: pointMoving(p) || d/gap > 0.8,
					lat:    p.Latitude + (q.Latitude-p.Latitude)*f,
					lng:    p.Longitude + (q.Longitude-p.Longitude)*f,
				}
			case !pointMoving(p) && gap <= holdStillSec && d <= stillLinkM:
				out[m] = trackSample{ok: true, lat: p.Latitude, lng: p.Longitude}
			case !pointMoving(p) && gap <= holdStillSec && pointMoving(q):
				// Still here until they had to leave to be at q.
				leave := q.RecordedAt.Add(-time.Duration(d / math.Max(q.SpeedMPS, 1.4) * float64(time.Second)))
				if !t.After(leave) || since <= holdMovingSec {
					out[m] = trackSample{ok: true, lat: p.Latitude, lng: p.Longitude}
				}
			case since <= holdMovingSec:
				out[m] = trackSample{ok: true, moving: pointMoving(p), lat: p.Latitude, lng: p.Longitude}
			}
			continue
		}
		recentStill := !pointMoving(p) && now.Sub(p.RecordedAt).Seconds() <= holdLastStillSec
		if since <= holdMovingSec || recentStill {
			out[m] = trackSample{ok: true, moving: pointMoving(p), lat: p.Latitude, lng: p.Longitude}
		}
	}
	return out
}

type encounterCell struct{ x, y int }

func cellOf(lat, lng float64) encounterCell {
	return encounterCell{int(math.Floor(lat / encounterCellDeg)), int(math.Floor(lng / encounterCellDeg))}
}

// cellSet holds grid cells; a point is "in" it when its cell or a neighbouring one is.
type cellSet map[encounterCell]bool

func (s cellSet) near(lat, lng float64) bool {
	c := cellOf(lat, lng)
	for dx := -1; dx <= 1; dx++ {
		for dy := -1; dy <= 1; dy++ {
			if s[encounterCell{c.x + dx, c.y + dy}] {
				return true
			}
		}
	}
	return false
}

// recurringThreshold is how many days something must happen at a place to be routine there.
func recurringThreshold(days int) int {
	return max(3, int(math.Ceil(float64(days)/5)))
}

// FindEncounters compares two time-ordered tracks between from and to.
func FindEncounters(a, b []PointInput, from, to time.Time, days int) EncounterStats {
	stats := EncounterStats{Days: days}
	n := int(to.Sub(from)/time.Minute) + 1
	if n <= 0 || len(a) == 0 || len(b) == 0 {
		return stats
	}
	sa, sb := sampleTrack(a, from, n), sampleTrack(b, from, n)
	dayOf := func(m int) int64 { return from.Add(time.Duration(m)*time.Minute).Unix() / 86400 }
	minuteAt := func(m int) time.Time { return from.Add(time.Duration(m) * time.Minute) }
	threshold := recurringThreshold(days)

	dist := make([]float64, n)
	together := make([]bool, n)
	togetherDays := map[encounterCell]map[int64]bool{}
	togetherMins := map[encounterCell]int{}
	for m := 0; m < n; m++ {
		dist[m] = -1
		if !sa[m].ok || !sb[m].ok {
			continue
		}
		dist[m] = HaversineMeters(sa[m].lat, sa[m].lng, sb[m].lat, sb[m].lng)
		if dist[m] <= togetherRadiusM {
			together[m] = true
			c := cellOf((sa[m].lat+sb[m].lat)/2, (sa[m].lng+sb[m].lng)/2)
			if togetherDays[c] == nil {
				togetherDays[c] = map[int64]bool{}
			}
			togetherDays[c][dayOf(m)] = true
			togetherMins[c]++
		}
	}
	shared := cellSet{}
	for c, ds := range togetherDays {
		if len(ds) >= threshold && togetherMins[c]/len(ds) >= sharedPlaceMinPerDay {
			shared[c] = true
		}
	}
	mid := func(m int) (float64, float64) { return (sa[m].lat + sb[m].lat) / 2, (sa[m].lng + sb[m].lng) / 2 }

	// Hangouts, and the minutes around any time together (arriving, leaving, a shared home).
	aroundTogether := make([]bool, n)
	var hangouts []Encounter
	for m := 0; m < n; {
		if !together[m] {
			m++
			continue
		}
		start, last := m, m
		for k := m + 1; k < n && k-last <= hangoutGapMinutes; k++ {
			if together[k] {
				last = k
			}
		}
		for k := max(0, start-nearMissClearMinutes); k <= min(n-1, last+nearMissClearMinutes); k++ {
			aroundTogether[k] = true
		}
		counted, first, end := 0, -1, -1
		cells := map[encounterCell][]int{}
		for k := start; k <= last; k++ {
			if !together[k] {
				continue
			}
			lat, lng := mid(k)
			if shared.near(lat, lng) {
				continue
			}
			counted++
			if first < 0 {
				first = k
			}
			end = k
			c := cellOf(lat, lng)
			cells[c] = append(cells[c], k)
		}
		if counted >= minHangoutMinutes {
			e := Encounter{StartedAt: minuteAt(first), EndedAt: minuteAt(end + 1), DurationSec: int64(counted) * 60}
			e.Lat, e.Lng = centerOfBusiestCell(cells, mid)
			hangouts = append(hangouts, e)
		}
		m = last + 1
	}
	stats.TogetherCount = len(hangouts)
	for _, h := range hangouts {
		stats.TogetherSec += h.DurationSec
	}
	if len(hangouts) > 0 {
		last := hangouts[len(hangouts)-1]
		stats.LastTogether = &last
	}

	// Near-miss candidates, minute by minute.
	type nearMinute struct {
		ok           bool
		distM        float64
		minutesApart int
		lat, lng     float64
	}
	near := make([]nearMinute, n)
	nearDays := map[encounterCell]map[int64]bool{}
	for m := 0; m < n; m++ {
		if aroundTogether[m] || together[m] {
			continue
		}
		var nm nearMinute
		if dist[m] >= 0 && dist[m] <= nearMissRadiusM {
			lat, lng := mid(m)
			nm = nearMinute{ok: true, distM: dist[m], lat: lat, lng: lng}
		} else if sa[m].ok && !sa[m].moving {
			// Same spot, a little apart in time.
			for k := 1; k <= missedByMinutes && !nm.ok; k++ {
				for _, m2 := range [2]int{m - k, m + k} {
					// Being there while they were together there isn't missing each other.
					if m2 < 0 || m2 >= n || !sb[m2].ok || sb[m2].moving || together[m2] {
						continue
					}
					if math.Abs(sb[m2].lat-sa[m].lat) > 0.002 || math.Abs(sb[m2].lng-sa[m].lng) > 0.002 {
						continue
					}
					if HaversineMeters(sa[m].lat, sa[m].lng, sb[m2].lat, sb[m2].lng) <= togetherRadiusM {
						nm = nearMinute{ok: true, minutesApart: k, lat: sa[m].lat, lng: sa[m].lng}
						break
					}
				}
			}
		}
		if !nm.ok || shared.near(nm.lat, nm.lng) {
			continue
		}
		near[m] = nm
		c := cellOf(nm.lat, nm.lng)
		if nearDays[c] == nil {
			nearDays[c] = map[int64]bool{}
		}
		nearDays[c][dayOf(m)] = true
	}
	routine := cellSet{}
	for c, ds := range nearDays {
		if len(ds) >= threshold {
			routine[c] = true
		}
	}

	var misses []Encounter
	for m := 0; m < n; {
		if !near[m].ok {
			m++
			continue
		}
		start, last := m, m
		for k := m + 1; k < n && k-last <= nearMissGapMinutes; k++ {
			if near[k].ok {
				last = k
			}
		}
		best := -1
		for k := start; k <= last; k++ {
			nk := near[k]
			if !nk.ok {
				continue
			}
			if best < 0 {
				best = k
				continue
			}
			b := near[best]
			// The closest moment at the same time wins over "a few minutes apart".
			switch {
			case nk.minutesApart == 0 && b.minutesApart != 0:
				best = k
			case nk.minutesApart == 0 && b.minutesApart == 0 && nk.distM < b.distM:
				best = k
			case nk.minutesApart != 0 && b.minutesApart != 0 && nk.minutesApart < b.minutesApart:
				best = k
			}
		}
		b := near[best]
		if !routine.near(b.lat, b.lng) {
			misses = append(misses, Encounter{
				StartedAt:    minuteAt(start),
				EndedAt:      minuteAt(last + 1),
				DurationSec:  int64(last-start+1) * 60,
				Lat:          b.lat,
				Lng:          b.lng,
				DistanceM:    int(math.Round(b.distM)),
				MinutesApart: b.minutesApart,
			})
		}
		m = last + 1
	}
	stats.NearMissCount = len(misses)
	if len(misses) > 0 {
		last := misses[len(misses)-1]
		stats.LastNearMiss = &last
	}
	return stats
}

// centerOfBusiestCell is where most of a hangout happened: the average spot in its busiest cell.
func centerOfBusiestCell(cells map[encounterCell][]int, mid func(int) (float64, float64)) (float64, float64) {
	keys := make([]encounterCell, 0, len(cells))
	for c := range cells {
		keys = append(keys, c)
	}
	sort.Slice(keys, func(i, j int) bool {
		if len(cells[keys[i]]) != len(cells[keys[j]]) {
			return len(cells[keys[i]]) > len(cells[keys[j]])
		}
		return cells[keys[i]][0] < cells[keys[j]][0]
	})
	var lat, lng float64
	ms := cells[keys[0]]
	for _, m := range ms {
		a, b := mid(m)
		lat += a
		lng += b
	}
	return lat / float64(len(ms)), lng / float64(len(ms))
}

type cachedEncounters struct {
	at    time.Time
	stats EncounterStats
}

// GetEncounters says how often the viewer and a member were together, or nearly, over the
// history period. Only someone whose history the viewer may see can be compared.
func (s *Service) GetEncounters(ctx context.Context, viewerID, groupID, subjectID uuid.UUID) (*EncounterStats, error) {
	return s.GetEncountersForDays(ctx, viewerID, groupID, subjectID, s.historyDays)
}

// GetEncountersForDays computes encounters over a specific lookback window (e.g., 1d Free, 30d Plus, 90d Pro).
func (s *Service) GetEncountersForDays(ctx context.Context, viewerID, groupID, subjectID uuid.UUID, days int) (*EncounterStats, error) {
	if viewerID == subjectID {
		return nil, ErrInvalid
	}
	if days < 1 {
		days = s.historyDays
	}
	allowed, err := s.privacy.CanViewUserTelemetry(ctx, viewerID, subjectID, &groupID)
	if err != nil {
		return nil, err
	}
	if !allowed {
		return nil, ErrForbidden
	}
	key := viewerID.String() + "|" + subjectID.String() + "|" + strconv.Itoa(days)
	now := time.Now().UTC()
	s.encMu.Lock()
	if c, ok := s.encCache[key]; ok && now.Sub(c.at) < encounterCacheTTL && !c.stats.PlacesPending {
		s.encMu.Unlock()
		out := c.stats
		return &out, nil
	}
	s.encMu.Unlock()

	from, to := HistoryWindow(time.Time{}, time.Time{}, now, days)
	a, err := s.loadPoints(ctx, viewerID, from, to)
	if err != nil {
		return nil, err
	}
	b, err := s.loadPoints(ctx, subjectID, from, to)
	if err != nil {
		return nil, err
	}
	stats := FindEncounters(a, b, from, to, days)
	s.annotateEncounters(ctx, &stats)

	s.encMu.Lock()
	for k, c := range s.encCache {
		if now.Sub(c.at) >= encounterCacheTTL {
			delete(s.encCache, k)
		}
	}
	s.encCache[key] = cachedEncounters{at: now, stats: stats}
	s.encMu.Unlock()
	return &stats, nil
}

func (s *Service) annotateEncounters(ctx context.Context, stats *EncounterStats) {
	if s.places == nil {
		return
	}
	var coords []places.LatLng
	for _, e := range []*Encounter{stats.LastTogether, stats.LastNearMiss} {
		if e != nil {
			coords = append(coords, places.LatLng{Lat: e.Lat, Lng: e.Lng})
		}
	}
	if len(coords) == 0 {
		return
	}
	found, pending := s.places.Resolve(ctx, coords, liveLookupBudget)
	stats.PlacesPending = pending
	for _, e := range []*Encounter{stats.LastTogether, stats.LastNearMiss} {
		if e != nil {
			e.Place = found[places.CellKey(e.Lat, e.Lng)]
		}
	}
}
