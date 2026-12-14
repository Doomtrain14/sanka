package places

import (
	"context"
	"log/slog"
	"strings"
	"sync"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"
)

type Config struct {
	Enabled      bool
	PhotonURL    string
	NominatimURL string
	UserAgent    string
}

// refreshAfter re-resolves cached cells now and then, since shops open and close.
const refreshAfter = 60 * 24 * time.Hour

// Service resolves coordinates through the Postgres cache, looking up missing cells within a
// request's time budget and leaving the rest to a background worker.
type Service struct {
	pool     *pgxpool.Pool
	provider Provider

	queue  chan string
	mu     sync.Mutex
	queued map[string]bool
}

func NewService(pool *pgxpool.Pool, cfg Config) *Service {
	s := &Service{pool: pool, queue: make(chan string, 512), queued: map[string]bool{}}
	if !cfg.Enabled {
		return s
	}
	ua := cfg.UserAgent
	if ua == "" {
		ua = "Sanka (self-hosted; https://github.com/Doomtrain14/sanka)"
	}
	var providers chain
	if u := normalizeURL(cfg.PhotonURL); u != "" {
		providers = append(providers, &photonProvider{base: u, http: newHTTPGetter(ua, 700*time.Millisecond)})
	}
	if u := normalizeURL(cfg.NominatimURL); u != "" {
		providers = append(providers, &nominatimProvider{base: u, http: newHTTPGetter(ua, 1100*time.Millisecond)})
	}
	if len(providers) > 0 {
		s.provider = providers
	}
	return s
}

// NewServiceWithProvider is used by tests to plug in a fake geocoder.
func NewServiceWithProvider(pool *pgxpool.Pool, p Provider) *Service {
	return &Service{pool: pool, provider: p, queue: make(chan string, 512), queued: map[string]bool{}}
}

func normalizeURL(raw string) string {
	raw = strings.TrimRight(strings.TrimSpace(raw), "/")
	switch strings.ToLower(raw) {
	case "", "off", "false", "none", "disabled":
		return ""
	}
	return raw
}

// Enabled reports whether any geocoder is configured.
func (s *Service) Enabled() bool { return s != nil && s.provider != nil }

// Start runs the background resolver until ctx is cancelled.
func (s *Service) Start(ctx context.Context) {
	if !s.Enabled() {
		return
	}
	go func() {
		for {
			select {
			case <-ctx.Done():
				return
			case key := <-s.queue:
				lookupCtx, cancel := context.WithTimeout(ctx, 20*time.Second)
				if _, err := s.resolveAndStore(lookupCtx, key); err != nil && ctx.Err() == nil {
					slog.Debug("place lookup failed", "cell", key, "error", err)
				}
				cancel()
				s.mu.Lock()
				delete(s.queued, key)
				s.mu.Unlock()
			}
		}
	}()
}

// Resolve returns places keyed by CellKey for the given coordinates. Cached cells come back
// immediately; missing ones are looked up until budget runs out, then queued for the background
// worker. pending is true when some places are still being looked up.
func (s *Service) Resolve(ctx context.Context, coords []LatLng, budget time.Duration) (map[string]*Place, bool) {
	out := map[string]*Place{}
	if s == nil || len(coords) == 0 {
		return out, false
	}
	keys := make([]string, 0, len(coords))
	seen := map[string]bool{}
	for _, c := range coords {
		k := CellKey(c.Lat, c.Lng)
		if !seen[k] {
			seen[k] = true
			keys = append(keys, k)
		}
	}

	cached := map[string]bool{}
	if s.pool != nil {
		rows, err := s.pool.Query(ctx, `
			SELECT cell, name, kind, street, area, city, resolved_at
			FROM place_cache WHERE cell = ANY($1)
		`, keys)
		if err == nil {
			for rows.Next() {
				var key string
				var p Place
				var resolvedAt time.Time
				if err := rows.Scan(&key, &p.Name, &p.Kind, &p.Street, &p.Area, &p.City, &resolvedAt); err != nil {
					continue
				}
				cached[key] = true
				if !p.IsEmpty() {
					out[key] = &p
				}
				if time.Since(resolvedAt) > refreshAfter {
					s.enqueue(key)
				}
			}
			rows.Close()
		}
	}

	if !s.Enabled() {
		return out, false
	}
	deadline := time.Now().Add(budget)
	pending := false
	for _, key := range keys {
		if cached[key] {
			continue
		}
		remaining := time.Until(deadline)
		if remaining < 150*time.Millisecond {
			s.enqueue(key)
			pending = true
			continue
		}
		lookupCtx, cancel := context.WithTimeout(ctx, remaining)
		p, err := s.resolveAndStore(lookupCtx, key)
		cancel()
		if err != nil {
			s.enqueue(key)
			pending = true
			continue
		}
		if !p.IsEmpty() {
			out[key] = p
		}
	}
	return out, pending
}

func (s *Service) enqueue(key string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.queued[key] {
		return
	}
	select {
	case s.queue <- key:
		s.queued[key] = true
	default:
	}
}

func (s *Service) resolveAndStore(ctx context.Context, key string) (*Place, error) {
	lat, lng, ok := CellCenter(key)
	if !ok || s.provider == nil {
		return &Place{}, nil
	}
	p, err := s.provider.Reverse(ctx, lat, lng)
	if err != nil {
		return nil, err
	}
	if p == nil {
		p = &Place{}
	}
	if s.pool != nil {
		_, _ = s.pool.Exec(context.WithoutCancel(ctx), `
			INSERT INTO place_cache (cell, name, kind, street, area, city, resolved_at)
			VALUES ($1, $2, $3, $4, $5, $6, NOW())
			ON CONFLICT (cell) DO UPDATE SET
				name = EXCLUDED.name, kind = EXCLUDED.kind, street = EXCLUDED.street,
				area = EXCLUDED.area, city = EXCLUDED.city, resolved_at = NOW()
		`, key, p.Name, p.Kind, p.Street, p.Area, p.City)
	}
	return p, nil
}
