// Package routing estimates how long it takes to drive from one point to another, through an
// OSRM server (the public OpenStreetMap demo by default, or a self-hosted one).
package routing

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math"
	"net/http"
	"strings"
	"sync"
	"time"
)

var (
	ErrDisabled = errors.New("routing disabled")
	ErrNoRoute  = errors.New("no route")
)

const (
	// Requests to the router are spaced out (the public demo allows about one a second).
	minGap = time.Second
	// Answers are reused for nearby ends (~110 m) for a while.
	cacheTTL = 10 * time.Minute
	maxCache = 2000
)

// ETA is the drive between two points: road distance and time without traffic.
type ETA struct {
	DistanceM   float64 `json:"distance_m"`
	DurationSec float64 `json:"duration_sec"`
	Source      string  `json:"source"`
}

// RouteCoord is one geographic vertex along a routed road/path polyline.
type RouteCoord struct {
	Latitude  float64 `json:"latitude"`
	Longitude float64 `json:"longitude"`
}

// RoutePath is a full routed path between two points including geometry.
type RoutePath struct {
	DistanceM   float64      `json:"distance_m"`
	DurationSec float64      `json:"duration_sec"`
	Source      string       `json:"source"`
	Points      []RouteCoord `json:"points"`
}

type cached struct {
	at  time.Time
	eta ETA
}

type cachedRoute struct {
	at    time.Time
	route RoutePath
}

type Service struct {
	base   string
	agent  string
	client *http.Client

	gate     sync.Mutex
	lastCall time.Time

	mu         sync.Mutex
	cache      map[string]cached
	routeCache map[string]cachedRoute
}

// NewService returns nil when routing is off or no server is set.
func NewService(enabled bool, osrmURL, userAgent string) *Service {
	base := strings.TrimRight(strings.TrimSpace(osrmURL), "/")
	if !enabled || base == "" {
		return nil
	}
	return &Service{
		base:       base,
		agent:      userAgent,
		client:     &http.Client{Timeout: 8 * time.Second},
		cache:      map[string]cached{},
		routeCache: map[string]cachedRoute{},
	}
}

func cacheKey(fromLat, fromLng, toLat, toLng float64) string {
	r := func(v float64) float64 { return math.Round(v*1000) / 1000 }
	return fmt.Sprintf("%.3f,%.3f;%.3f,%.3f", r(fromLat), r(fromLng), r(toLat), r(toLng))
}

// Drive asks the router for the drive from one point to another.
func (s *Service) Drive(ctx context.Context, fromLat, fromLng, toLat, toLng float64) (*ETA, error) {
	if s == nil {
		return nil, ErrDisabled
	}
	key := cacheKey(fromLat, fromLng, toLat, toLng)
	now := time.Now()
	s.mu.Lock()
	if c, ok := s.cache[key]; ok && now.Sub(c.at) < cacheTTL {
		s.mu.Unlock()
		eta := c.eta
		return &eta, nil
	}
	s.mu.Unlock()

	if err := s.waitTurn(ctx); err != nil {
		return nil, err
	}
	url := fmt.Sprintf("%s/route/v1/driving/%.6f,%.6f;%.6f,%.6f?overview=false&alternatives=false&steps=false",
		s.base, fromLng, fromLat, toLng, toLat)
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
	if err != nil {
		return nil, err
	}
	if s.agent != "" {
		req.Header.Set("User-Agent", s.agent)
	}
	resp, err := s.client.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if err != nil {
		return nil, err
	}
	// OSRM answers "no route" with a 400 and a JSON code, so read the body either way.
	eta, err := ParseOSRM(body)
	if err != nil {
		if resp.StatusCode >= 500 || resp.StatusCode == http.StatusTooManyRequests {
			return nil, fmt.Errorf("router answered %d", resp.StatusCode)
		}
		return nil, err
	}

	s.mu.Lock()
	if len(s.cache) >= maxCache {
		for k, c := range s.cache {
			if now.Sub(c.at) >= cacheTTL {
				delete(s.cache, k)
			}
		}
		if len(s.cache) >= maxCache {
			s.cache = map[string]cached{}
		}
	}
	s.cache[key] = cached{at: now, eta: *eta}
	s.mu.Unlock()
	return eta, nil
}

// waitTurn spaces requests to the router out by minGap.
func (s *Service) waitTurn(ctx context.Context) error {
	s.gate.Lock()
	defer s.gate.Unlock()
	if wait := minGap - time.Since(s.lastCall); wait > 0 {
		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-time.After(wait):
		}
	}
	s.lastCall = time.Now()
	return nil
}

// ParseOSRM reads an OSRM /route answer.
func ParseOSRM(body []byte) (*ETA, error) {
	var r struct {
		Code   string `json:"code"`
		Routes []struct {
			Distance float64 `json:"distance"`
			Duration float64 `json:"duration"`
		} `json:"routes"`
	}
	if err := json.Unmarshal(body, &r); err != nil {
		return nil, fmt.Errorf("unreadable router answer: %w", err)
	}
	if r.Code != "Ok" || len(r.Routes) == 0 {
		return nil, ErrNoRoute
	}
	return &ETA{DistanceM: r.Routes[0].Distance, DurationSec: r.Routes[0].Duration, Source: "osrm"}, nil
}

// Route asks OSRM for a full road/path geometry between two points.
// Activity "walking" / "running" tries the OSRM "foot" profile first and falls back to "driving"
// if the configured router only serves car routing.
func (s *Service) Route(ctx context.Context, activity string, fromLat, fromLng, toLat, toLng float64) (*RoutePath, error) {
	if s == nil {
		return nil, ErrDisabled
	}
	profiles := []string{"driving"}
	switch strings.ToLower(strings.TrimSpace(activity)) {
	case "walking", "running", "foot":
		profiles = []string{"foot", "driving"}
	}

	var lastErr error
	for _, prof := range profiles {
		rp, err := s.fetchRouteProfile(ctx, prof, fromLat, fromLng, toLat, toLng)
		if err == nil && rp != nil && len(rp.Points) >= 2 {
			return rp, nil
		}
		lastErr = err
	}
	if lastErr == nil {
		lastErr = ErrNoRoute
	}
	return nil, lastErr
}

func (s *Service) fetchRouteProfile(ctx context.Context, profile string, fromLat, fromLng, toLat, toLng float64) (*RoutePath, error) {
	key := profile + ":" + cacheKey(fromLat, fromLng, toLat, toLng)
	now := time.Now()
	s.mu.Lock()
	if c, ok := s.routeCache[key]; ok && now.Sub(c.at) < cacheTTL {
		s.mu.Unlock()
		pts := make([]RouteCoord, len(c.route.Points))
		copy(pts, c.route.Points)
		out := c.route
		out.Points = pts
		return &out, nil
	}
	s.mu.Unlock()

	if err := s.waitTurn(ctx); err != nil {
		return nil, err
	}
	url := fmt.Sprintf("%s/route/v1/%s/%.6f,%.6f;%.6f,%.6f?overview=full&geometries=geojson&alternatives=false&steps=false",
		s.base, profile, fromLng, fromLat, toLng, toLat)
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
	if err != nil {
		return nil, err
	}
	if s.agent != "" {
		req.Header.Set("User-Agent", s.agent)
	}
	resp, err := s.client.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(io.LimitReader(resp.Body, 4<<20))
	if err != nil {
		return nil, err
	}
	rp, err := ParseOSRMRoute(body)
	if err != nil {
		if resp.StatusCode >= 500 || resp.StatusCode == http.StatusTooManyRequests {
			return nil, fmt.Errorf("router answered %d", resp.StatusCode)
		}
		return nil, err
	}

	s.mu.Lock()
	if len(s.routeCache) >= 256 {
		for k, c := range s.routeCache {
			if now.Sub(c.at) >= cacheTTL {
				delete(s.routeCache, k)
			}
		}
		if len(s.routeCache) >= 256 {
			s.routeCache = map[string]cachedRoute{}
		}
	}
	stored := make([]RouteCoord, len(rp.Points))
	copy(stored, rp.Points)
	s.routeCache[key] = cachedRoute{at: now, route: RoutePath{
		DistanceM:   rp.DistanceM,
		DurationSec: rp.DurationSec,
		Source:      rp.Source,
		Points:      stored,
	}}
	s.mu.Unlock()
	return rp, nil
}

// ParseOSRMRoute reads an OSRM /route answer with geometries=geojson.
func ParseOSRMRoute(body []byte) (*RoutePath, error) {
	var r struct {
		Code   string `json:"code"`
		Routes []struct {
			Distance float64 `json:"distance"`
			Duration float64 `json:"duration"`
			Geometry struct {
				Type        string      `json:"type"`
				Coordinates [][]float64 `json:"coordinates"`
			} `json:"geometry"`
		} `json:"routes"`
	}
	if err := json.Unmarshal(body, &r); err != nil {
		return nil, fmt.Errorf("unreadable router answer: %w", err)
	}
	if r.Code != "Ok" || len(r.Routes) == 0 {
		return nil, ErrNoRoute
	}
	rawCoords := r.Routes[0].Geometry.Coordinates
	pts := make([]RouteCoord, 0, len(rawCoords))
	for _, pair := range rawCoords {
		if len(pair) < 2 {
			continue
		}
		lng, lat := pair[0], pair[1]
		if math.IsNaN(lat) || math.IsNaN(lng) || lat < -90 || lat > 90 || lng < -180 || lng > 180 {
			continue
		}
		pts = append(pts, RouteCoord{Latitude: lat, Longitude: lng})
	}
	if len(pts) < 2 {
		return nil, ErrNoRoute
	}
	return &RoutePath{
		DistanceM:   r.Routes[0].Distance,
		DurationSec: r.Routes[0].Duration,
		Source:      "osrm",
		Points:      pts,
	}, nil
}
