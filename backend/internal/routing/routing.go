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

type cached struct {
	at  time.Time
	eta ETA
}

type Service struct {
	base   string
	agent  string
	client *http.Client

	gate     sync.Mutex
	lastCall time.Time

	mu    sync.Mutex
	cache map[string]cached
}

// NewService returns nil when routing is off or no server is set.
func NewService(enabled bool, osrmURL, userAgent string) *Service {
	base := strings.TrimRight(strings.TrimSpace(osrmURL), "/")
	if !enabled || base == "" {
		return nil
	}
	return &Service{
		base:   base,
		agent:  userAgent,
		client: &http.Client{Timeout: 5 * time.Second},
		cache:  map[string]cached{},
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
