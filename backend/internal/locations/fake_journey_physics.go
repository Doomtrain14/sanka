package locations

import (
	"context"
	"hash/fnv"
	"math"
	"sort"
	"strings"
	"time"

	"github.com/Doomtrain14/sanka/backend/internal/routing"
)

// DEBUGGING / TESTING ONLY: Physics and speed-profile modeling for server-side
// fake journey simulation, retained for debugging, QA testing, and backward
// compatibility with earlier debug app builds (<= v0.1.71).
const (
	minFakeJourneyDistanceM   = 50.0
	maxFakeJourneyDistanceM   = 2_000_000.0
	minFakeJourneySpeedKMH    = 1.0
	maxFakeJourneySpeedKMH    = 180.0
	minFakeJourneyDurationSec = 15
	maxFakeJourneyDurationSec = 24 * 3600
	maxJourneyPreviewPoints   = 180
)

// RouteProvider resolves street-level paths between two points (implemented by routing.Service).
type RouteProvider interface {
	Route(ctx context.Context, activity string, fromLat, fromLng, toLat, toLng float64) (*routing.RoutePath, error)
}

// JourneyRoutePoint is a lightweight geographic coordinate for route previews.
type JourneyRoutePoint struct {
	Latitude  float64 `json:"latitude"`
	Longitude float64 `json:"longitude"`
}

// FakeJourneyWaypoint is a precomputed timed vertex along a road-following fake journey.
type FakeJourneyWaypoint struct {
	Latitude   float64 `json:"lat"`
	Longitude  float64 `json:"lng"`
	ElapsedSec float64 `json:"t"`
	SpeedMPS   float64 `json:"spd"`
	HeadingDeg float64 `json:"hdg"`
}

// StartFakeJourneyInput configures a realistic road-following fake journey for the calling admin.
type StartFakeJourneyInput struct {
	FromLatitude      float64  `json:"from_latitude"`
	FromLongitude     float64  `json:"from_longitude"`
	FromLabel         string   `json:"from_label"`
	ToLatitude        float64  `json:"to_latitude"`
	ToLongitude       float64  `json:"to_longitude"`
	ToLabel           string   `json:"to_label"`
	ActivityType      string   `json:"activity_type"`
	AvgSpeedKMH       *float64 `json:"avg_speed_kmh"`
	HoldAtDestination *bool    `json:"hold_at_destination"`
}

// FakeJourneyPreview returns the road-following preview before starting a fake journey.
type FakeJourneyPreview struct {
	DistanceM    float64             `json:"distance_m"`
	DurationSec  int                 `json:"duration_sec"`
	AvgSpeedKMH  float64             `json:"avg_speed_kmh"`
	ActivityType string              `json:"activity_type"`
	RouteSource  string              `json:"route_source"`
	Points       []JourneyRoutePoint `json:"points"`
}

// FakeJourneyStatus describes the admin's current (or most recent) fake journey.
type FakeJourneyStatus struct {
	Active            bool                `json:"active"`
	Status            string              `json:"status"`
	FromLatitude      float64             `json:"from_latitude"`
	FromLongitude     float64             `json:"from_longitude"`
	FromLabel         string              `json:"from_label,omitempty"`
	ToLatitude        float64             `json:"to_latitude"`
	ToLongitude       float64             `json:"to_longitude"`
	ToLabel           string              `json:"to_label,omitempty"`
	ActivityType      string              `json:"activity_type"`
	AvgSpeedKMH       float64             `json:"avg_speed_kmh"`
	DistanceM         float64             `json:"distance_m"`
	DurationSec       int                 `json:"duration_sec"`
	HoldAtDestination bool                `json:"hold_at_destination"`
	StartedAt         *time.Time          `json:"started_at,omitempty"`
	ETAAt             *time.Time          `json:"eta_at,omitempty"`
	CompletedAt       *time.Time          `json:"completed_at,omitempty"`
	Progress          float64             `json:"progress"`
	RemainingSec      int                 `json:"remaining_sec"`
	CurrentLatitude   float64             `json:"current_latitude,omitempty"`
	CurrentLongitude  float64             `json:"current_longitude,omitempty"`
	CurrentSpeedMPS   float64             `json:"current_speed_mps,omitempty"`
	CurrentHeadingDeg float64             `json:"current_heading_deg,omitempty"`
	RoutePreview      []JourneyRoutePoint `json:"route_preview,omitempty"`
}

type fakeJourneyRow struct {
	Status            string
	FromLat           float64
	FromLng           float64
	FromLabel         string
	ToLat             float64
	ToLng             float64
	ToLabel           string
	ActivityType      string
	AvgSpeedKMH       float64
	DistanceM         float64
	DurationSec       int
	HoldAtDestination bool
	Waypoints         []FakeJourneyWaypoint
	StartedAt         time.Time
	ETAAt             time.Time
	LastEmittedSec    float64
	CompletedAt       *time.Time
}

func normalizeFakeJourneyActivity(raw string, avgSpeedKMH float64) string {
	switch strings.ToLower(strings.TrimSpace(raw)) {
	case "", "auto":
		if avgSpeedKMH > 0 {
			if avgSpeedKMH < 8.5 {
				return "walking"
			}
			if avgSpeedKMH < 17.0 {
				return "running"
			}
		}
		return "driving"
	case "walking", "on_foot":
		return "walking"
	case "running":
		return "running"
	case "driving", "automotive", "in_vehicle", "cycling", "on_bicycle", "transit":
		return "driving"
	default:
		return ""
	}
}

func defaultFakeJourneySpeedKMH(act string) float64 {
	switch act {
	case "walking":
		return 5.0
	case "running":
		return 10.0
	default:
		return 40.0
	}
}

func validLatLng(lat, lng float64) bool {
	return !math.IsNaN(lat) && !math.IsInf(lat, 0) && lat >= -90 && lat <= 90 &&
		!math.IsNaN(lng) && !math.IsInf(lng, 0) && lng >= -180 && lng <= 180
}

// CompassBearingDeg returns the initial true compass bearing in [0, 360) from (lat1,lng1) to (lat2,lng2).
func CompassBearingDeg(lat1, lng1, lat2, lng2 float64) float64 {
	phi1 := lat1 * math.Pi / 180.0
	phi2 := lat2 * math.Pi / 180.0
	dLon := (lng2 - lng1) * math.Pi / 180.0
	y := math.Sin(dLon) * math.Cos(phi2)
	x := math.Cos(phi1)*math.Sin(phi2) - math.Sin(phi1)*math.Cos(phi2)*math.Cos(dLon)
	if x == 0 && y == 0 {
		return 0
	}
	brng := math.Atan2(y, x) * 180.0 / math.Pi
	return math.Mod(brng+360.0, 360.0)
}

func angleDiffDeg(a, b float64) float64 {
	d := math.Mod(math.Abs(a-b), 360.0)
	if d > 180.0 {
		d = 360.0 - d
	}
	return d
}

func interpolateHeadingDeg(a, b, frac float64) float64 {
	diff := math.Mod(b-a+540.0, 360.0) - 180.0
	return math.Mod(a+diff*frac+360.0, 360.0)
}

func smoothstep(t float64) float64 {
	if t <= 0 {
		return 0
	}
	if t >= 1 {
		return 1
	}
	return t * t * (3.0 - 2.0*t)
}

func fakeJourneySeed(fromLat, fromLng, toLat, toLng float64, startedAt time.Time) uint64 {
	h := fnv.New64a()
	var buf [40]byte
	vals := [5]uint64{
		math.Float64bits(fromLat),
		math.Float64bits(fromLng),
		math.Float64bits(toLat),
		math.Float64bits(toLng),
		uint64(startedAt.Unix()),
	}
	for idx, v := range vals {
		for b := 0; b < 8; b++ {
			buf[idx*8+b] = byte(v >> (b * 8))
		}
	}
	_, _ = h.Write(buf[:])
	return h.Sum64()
}

// buildFallbackPolyline subdivides a direct line when OSRM routing is disabled or unavailable.
func buildFallbackPolyline(fromLat, fromLng, toLat, toLng float64) []JourneyRoutePoint {
	dist := HaversineMeters(fromLat, fromLng, toLat, toLng)
	steps := int(math.Ceil(dist / 80.0))
	if steps < 4 {
		steps = 4
	}
	if steps > 120 {
		steps = 120
	}
	pts := make([]JourneyRoutePoint, 0, steps+1)
	for i := 0; i <= steps; i++ {
		f := float64(i) / float64(steps)
		pts = append(pts, JourneyRoutePoint{
			Latitude:  fromLat + (toLat-fromLat)*f,
			Longitude: fromLng + (toLng-fromLng)*f,
		})
	}
	return pts
}

// BuildFakeJourneySchedule turns a raw road polyline and desired average speed into a realistic
// timed waypoint schedule: smooth departure acceleration, corner deceleration at turns, subtle
// organic pace variation, smooth arrival braking, and exact normalization so overall average speed
// matches avgSpeedKMH.
func BuildFakeJourneySchedule(rawCoords []JourneyRoutePoint, activity string, avgSpeedKMH float64, seed uint64) ([]FakeJourneyWaypoint, float64, int, error) {
	if len(rawCoords) < 2 || avgSpeedKMH < minFakeJourneySpeedKMH || avgSpeedKMH > maxFakeJourneySpeedKMH {
		return nil, 0, 0, ErrInvalid
	}

	// 1. Remove zero/near-zero duplicate consecutive vertices while keeping exact start & end.
	dedup := make([]JourneyRoutePoint, 0, len(rawCoords))
	dedup = append(dedup, rawCoords[0])
	for i := 1; i < len(rawCoords); i++ {
		last := dedup[len(dedup)-1]
		if i == len(rawCoords)-1 || HaversineMeters(last.Latitude, last.Longitude, rawCoords[i].Latitude, rawCoords[i].Longitude) >= 1.5 {
			dedup = append(dedup, rawCoords[i])
		}
	}
	if len(dedup) < 2 {
		return nil, 0, 0, ErrInvalid
	}

	var rawTotalDist float64
	for i := 1; i < len(dedup); i++ {
		rawTotalDist += HaversineMeters(dedup[i-1].Latitude, dedup[i-1].Longitude, dedup[i].Latitude, dedup[i].Longitude)
	}
	if rawTotalDist < minFakeJourneyDistanceM || rawTotalDist > maxFakeJourneyDistanceM {
		return nil, 0, 0, ErrInvalid
	}

	// 2. Subdivide long straight stretches so acceleration, deceleration, and sampling stay smooth
	//    while bounding total stored vertices well below ~900.
	baseMaxSegM := 120.0
	if activity == "walking" || activity == "running" {
		baseMaxSegM = 40.0
	}
	maxSegM := math.Max(baseMaxSegM, rawTotalDist/700.0)
	coords := make([]JourneyRoutePoint, 0, len(dedup)+64)
	coords = append(coords, dedup[0])
	for i := 1; i < len(dedup); i++ {
		a, b := dedup[i-1], dedup[i]
		d := HaversineMeters(a.Latitude, a.Longitude, b.Latitude, b.Longitude)
		if d > maxSegM {
			sub := int(math.Ceil(d / maxSegM))
			for k := 1; k < sub; k++ {
				f := float64(k) / float64(sub)
				coords = append(coords, JourneyRoutePoint{
					Latitude:  a.Latitude + (b.Latitude-a.Latitude)*f,
					Longitude: a.Longitude + (b.Longitude-a.Longitude)*f,
				})
			}
		}
		coords = append(coords, b)
	}

	// If OSRM returned a hyper-dense polyline (>1200 vertices), thin slightly while keeping turns.
	if len(coords) > 1200 {
		pathCoords := make([]PathCoordinate, len(coords))
		for i, c := range coords {
			pathCoords[i] = PathCoordinate{Latitude: c.Latitude, Longitude: c.Longitude}
		}
		thinned := SimplifyPath(pathCoords, 3.0)
		if len(thinned) >= 2 {
			coords = make([]JourneyRoutePoint, len(thinned))
			for i, c := range thinned {
				coords[i] = JourneyRoutePoint{Latitude: c.Latitude, Longitude: c.Longitude}
			}
		}
	}

	nSeg := len(coords) - 1
	segDist := make([]float64, nSeg)
	segBearing := make([]float64, nSeg)
	var totalDist float64
	for i := 0; i < nSeg; i++ {
		d := HaversineMeters(coords[i].Latitude, coords[i].Longitude, coords[i+1].Latitude, coords[i+1].Longitude)
		if d < 0.25 {
			d = 0.25
		}
		segDist[i] = d
		segBearing[i] = CompassBearingDeg(coords[i].Latitude, coords[i].Longitude, coords[i+1].Latitude, coords[i+1].Longitude)
		totalDist += d
	}

	targetAvgMPS := avgSpeedKMH / 3.6
	targetDurSec := math.Round(totalDist / targetAvgMPS)
	if targetDurSec < float64(minFakeJourneyDurationSec) {
		targetDurSec = float64(minFakeJourneyDurationSec)
	}
	if targetDurSec > float64(maxFakeJourneyDurationSec) {
		return nil, 0, 0, ErrInvalid
	}

	rampDist := math.Min(180.0, totalDist*0.09)
	if activity == "walking" || activity == "running" {
		rampDist = math.Min(40.0, totalDist*0.09)
	}
	phase1 := float64(seed&0xFFFF) / 65535.0 * 2.0 * math.Pi
	phase2 := float64((seed>>16)&0xFFFF) / 65535.0 * 2.0 * math.Pi

	rawTimes := make([]float64, nSeg)
	var rawTotalTime float64
	var cumDist float64
	for i := 0; i < nSeg; i++ {
		midDist := cumDist + segDist[i]*0.5
		frac := midDist / totalDist

		// Departure acceleration and arrival braking envelopes.
		factor := 1.0
		if rampDist > 1 && midDist < rampDist {
			factor *= 0.42 + 0.58*smoothstep(midDist/rampDist)
		}
		remDist := totalDist - midDist
		if rampDist > 1 && remDist < rampDist {
			factor *= 0.38 + 0.62*smoothstep(remDist/rampDist)
		}

		// Corner slowing at bends and intersections.
		maxTurn := 0.0
		if i > 0 {
			if t := angleDiffDeg(segBearing[i-1], segBearing[i]); t > maxTurn {
				maxTurn = t
			}
		}
		if i+1 < nSeg {
			if t := angleDiffDeg(segBearing[i], segBearing[i+1]); t > maxTurn {
				maxTurn = t
			}
		}
		if maxTurn > 15.0 {
			// Slow smoothly for tighter corners (down to ~0.46x for 90°+ turns when driving).
			turnNorm := math.Min(1.0, (maxTurn-15.0)/75.0)
			drop := 0.52
			if activity == "walking" {
				drop = 0.20
			} else if activity == "running" {
				drop = 0.28
			}
			factor *= 1.0 - drop*turnNorm
		}

		// Gentle organic speed wave (traffic flow / stride variation).
		waveAmp := 0.11
		if activity == "walking" {
			waveAmp = 0.06
		}
		wave := 1.0 + waveAmp*math.Sin(2*math.Pi*frac*3.3+phase1) + (waveAmp*0.55)*math.Sin(2*math.Pi*frac*7.1+phase2)
		factor *= wave

		if factor < 0.30 {
			factor = 0.30
		} else if factor > 1.35 {
			factor = 1.35
		}

		localMPS := targetAvgMPS * factor
		if localMPS > 100.0 {
			localMPS = 100.0
		}
		dt := segDist[i] / localMPS
		rawTimes[i] = dt
		rawTotalTime += dt
		cumDist += segDist[i]
	}

	scale := targetDurSec / rawTotalTime
	waypoints := make([]FakeJourneyWaypoint, len(coords))
	segSpeeds := make([]float64, nSeg)
	var elapsed float64
	for i := 0; i < nSeg; i++ {
		dt := rawTimes[i] * scale
		if dt < 0.05 {
			dt = 0.05
		}
		spd := segDist[i] / dt
		if spd > 104.0 {
			spd = 104.0
		}
		segSpeeds[i] = spd
		waypoints[i] = FakeJourneyWaypoint{
			Latitude:   coords[i].Latitude,
			Longitude:  coords[i].Longitude,
			ElapsedSec: math.Round(elapsed*100) / 100,
			HeadingDeg: math.Round(segBearing[i]*10) / 10,
		}
		elapsed += dt
	}

	// Fill vertex speeds smoothly from adjacent segment velocities.
	for i := 0; i < nSeg; i++ {
		if i == 0 {
			waypoints[i].SpeedMPS = math.Round(math.Max(0.6, segSpeeds[0]*0.65)*100) / 100
		} else {
			waypoints[i].SpeedMPS = math.Round(((segSpeeds[i-1]+segSpeeds[i])*0.5)*100) / 100
		}
	}
	finalDur := int(math.Round(elapsed))
	if finalDur < minFakeJourneyDurationSec {
		finalDur = minFakeJourneyDurationSec
	}
	waypoints[len(coords)-1] = FakeJourneyWaypoint{
		Latitude:   coords[len(coords)-1].Latitude,
		Longitude:  coords[len(coords)-1].Longitude,
		ElapsedSec: float64(finalDur),
		SpeedMPS:   0,
		HeadingDeg: math.Round(segBearing[nSeg-1]*10) / 10,
	}

	return waypoints, math.Round(totalDist*10) / 10, finalDur, nil
}

// SampleFakeJourneyAt interpolates a realistic GNSS fix along waypoints at elapsedSec since startedAt.
func SampleFakeJourneyAt(waypoints []FakeJourneyWaypoint, activity string, startedAt time.Time, elapsedSec float64, seed uint64) PointInput {
	if len(waypoints) == 0 {
		return PointInput{ActivityType: activity, ActivityConfidence: "high", RecordedAt: startedAt.UTC()}
	}
	totalSec := waypoints[len(waypoints)-1].ElapsedSec
	if elapsedSec <= 0 {
		elapsedSec = 0
	}
	if elapsedSec >= totalSec {
		elapsedSec = totalSec
	}

	// Binary search the segment containing elapsedSec.
	idx := sort.Search(len(waypoints), func(i int) bool {
		return waypoints[i].ElapsedSec >= elapsedSec
	})

	var lat, lng, spd, hdg float64
	if idx <= 0 {
		w := waypoints[0]
		lat, lng, spd, hdg = w.Latitude, w.Longitude, w.SpeedMPS, w.HeadingDeg
	} else if idx >= len(waypoints) {
		w := waypoints[len(waypoints)-1]
		lat, lng, spd, hdg = w.Latitude, w.Longitude, w.SpeedMPS, w.HeadingDeg
	} else {
		a, b := waypoints[idx-1], waypoints[idx]
		span := b.ElapsedSec - a.ElapsedSec
		frac := 0.0
		if span > 0 {
			frac = (elapsedSec - a.ElapsedSec) / span
		}
		lat = a.Latitude + (b.Latitude-a.Latitude)*frac
		lng = a.Longitude + (b.Longitude-a.Longitude)*frac
		spd = a.SpeedMPS + (b.SpeedMPS-a.SpeedMPS)*frac
		hdg = interpolateHeadingDeg(a.HeadingDeg, b.HeadingDeg, frac)
	}

	// Smooth correlated lateral GNSS micro-drift (~1.6 m) mid-trip while keeping departure/arrival exact.
	if elapsedSec > 5 && elapsedSec < totalSec-5 {
		phase := float64((seed>>32)&0xFFFF) / 65535.0 * 2.0 * math.Pi
		offsetM := 1.6 * math.Sin(elapsedSec*0.17+phase)
		perpRad := (hdg + 90.0) * math.Pi / 180.0
		dLat := (offsetM * math.Cos(perpRad)) / 111320.0
		cosLat := math.Max(0.01, math.Cos(lat*math.Pi/180.0))
		dLng := (offsetM * math.Sin(perpRad)) / (111320.0 * cosLat)
		lat = math.Max(-90, math.Min(90, lat+dLat))
		lng = math.Max(-180, math.Min(180, lng+dLng))
	}

	// Natural GNSS horizontal accuracy between 6.5m and 14.5m.
	accPhase := float64((seed>>48)&0xFFFF) / 65535.0 * 2.0 * math.Pi
	acc := 9.8 + 3.2*math.Sin(elapsedSec*0.11+accPhase) + 1.3*math.Cos(elapsedSec*0.29+accPhase*0.7)
	acc = math.Round(math.Max(6.0, math.Min(16.0, acc))*10) / 10

	act := activity
	if act == "" {
		act = "driving"
	}

	recAt := startedAt.UTC().Add(time.Duration(elapsedSec * float64(time.Second)))
	return PointInput{
		Latitude:           lat,
		Longitude:          lng,
		AccuracyM:          acc,
		AltitudeM:          0,
		SpeedMPS:           math.Round(math.Max(0, spd)*100) / 100,
		HeadingDeg:         math.Round(hdg*10) / 10,
		ActivityType:       act,
		ActivityConfidence: "high",
		RecordedAt:         recAt,
	}
}

func fakeJourneyBreadcrumbStepSec(durationSec int) float64 {
	if durationSec <= 900 {
		return 10.0
	}
	if durationSec <= 3600 {
		return 12.0
	}
	step := float64(durationSec) / 320.0
	if step < 15.0 {
		return 15.0
	}
	if step > 45.0 {
		return 45.0
	}
	return math.Round(step)
}

func downsampleJourneyPreview(waypoints []FakeJourneyWaypoint, maxPts int) []JourneyRoutePoint {
	if len(waypoints) == 0 {
		return nil
	}
	if len(waypoints) <= maxPts || maxPts < 2 {
		out := make([]JourneyRoutePoint, len(waypoints))
		for i, w := range waypoints {
			out[i] = JourneyRoutePoint{Latitude: w.Latitude, Longitude: w.Longitude}
		}
		return out
	}
	out := make([]JourneyRoutePoint, 0, maxPts)
	step := float64(len(waypoints)-1) / float64(maxPts-1)
	for i := 0; i < maxPts-1; i++ {
		w := waypoints[int(math.Round(float64(i)*step))]
		out = append(out, JourneyRoutePoint{Latitude: w.Latitude, Longitude: w.Longitude})
	}
	last := waypoints[len(waypoints)-1]
	out = append(out, JourneyRoutePoint{Latitude: last.Latitude, Longitude: last.Longitude})
	return out
}

