// Package places turns coordinates into human place names ("Jollibee, Loyola Heights") for the
// activity timeline. Lookups go to OpenStreetMap geocoders (Photon, with Nominatim as fallback),
// are rate limited per provider, and cached in Postgres by ~55 m grid cell.
package places

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math"
	"net/http"
	"net/url"
	"sort"
	"strings"
	"sync"
	"time"
)

// Place is a reverse-geocoded location. Name is a nearby establishment (shop, cafe, school...),
// Area is the neighbourhood/district and City the municipality.
type Place struct {
	Name   string `json:"name,omitempty"`
	Kind   string `json:"kind,omitempty"`
	Street string `json:"street,omitempty"`
	Area   string `json:"area,omitempty"`
	City   string `json:"city,omitempty"`
}

// IsEmpty reports whether nothing useful is known about the place.
func (p *Place) IsEmpty() bool {
	return p == nil || (p.Name == "" && p.Street == "" && p.Area == "" && p.City == "")
}

type LatLng struct {
	Lat float64
	Lng float64
}

// cellScale groups coordinates into ~55 m cells so nearby stops share one lookup.
const cellScale = 2000.0

// CellKey is the cache key for the grid cell containing the coordinate.
func CellKey(lat, lng float64) string {
	return fmt.Sprintf("%d:%d", int64(math.Round(lat*cellScale)), int64(math.Round(lng*cellScale)))
}

// CellCenter returns the coordinate looked up for a cell, so every point in it resolves the same way.
func CellCenter(key string) (float64, float64, bool) {
	var i, j int64
	if _, err := fmt.Sscanf(key, "%d:%d", &i, &j); err != nil {
		return 0, 0, false
	}
	return float64(i) / cellScale, float64(j) / cellScale, true
}

func haversineMeters(lat1, lng1, lat2, lng2 float64) float64 {
	const r = 6371000.0
	dLat := (lat2 - lat1) * math.Pi / 180
	dLng := (lng2 - lng1) * math.Pi / 180
	a := math.Sin(dLat/2)*math.Sin(dLat/2) +
		math.Cos(lat1*math.Pi/180)*math.Cos(lat2*math.Pi/180)*math.Sin(dLng/2)*math.Sin(dLng/2)
	return 2 * r * math.Atan2(math.Sqrt(a), math.Sqrt(1-a))
}

// Provider reverse-geocodes one coordinate. An empty Place (no error) means "nothing here".
type Provider interface {
	Name() string
	Reverse(ctx context.Context, lat, lng float64) (*Place, error)
}

// poiMaxDistanceM is how far an establishment may be from the point and still be "at"/"near" it.
const poiMaxDistanceM = 120.0

var poiKeys = map[string]bool{
	"amenity": true, "shop": true, "tourism": true, "leisure": true, "office": true,
	"healthcare": true, "craft": true, "historic": true, "building": true, "club": true,
}

// Transport keys only count for real stations, not every platform or signal.
var poiTransportValues = map[string]map[string]bool{
	"railway":          {"station": true, "halt": true, "tram_stop": true},
	"public_transport": {"station": true},
	"aeroway":          {"aerodrome": true, "terminal": true},
}

var poiSkipValues = map[string]bool{
	"parking": true, "parking_space": true, "parking_entrance": true, "bench": true,
	"waste_basket": true, "toilets": true, "vending_machine": true, "bicycle_parking": true,
	"drinking_water": true, "post_box": true, "telephone": true, "shelter": true,
	"recycling": true, "waste_disposal": true, "fountain": true, "clock": true,
	"pitch": true, "track": true, "picnic_table": true, "garage": true, "garages": true,
	"shed": true, "roof": true, "house": true, "residential": true, "detached": true,
	"construction": true, "ruins": true, "hut": true, "atm": true, "loading_dock": true,
}

// IsEstablishment reports whether an OSM tag pair describes somewhere people go (shop, cafe,
// school, station...) rather than street furniture or a plain house.
func IsEstablishment(key, value string) bool {
	if allowed, ok := poiTransportValues[key]; ok {
		return allowed[value]
	}
	return poiKeys[key] && !poiSkipValues[value]
}

// ---- Photon (komoot) ----

type photonFeature struct {
	Geometry struct {
		Coordinates []float64 `json:"coordinates"`
	} `json:"geometry"`
	Properties struct {
		Name     string `json:"name"`
		OSMKey   string `json:"osm_key"`
		OSMValue string `json:"osm_value"`
		Type     string `json:"type"`
		Street   string `json:"street"`
		District string `json:"district"`
		Locality string `json:"locality"`
		City     string `json:"city"`
		County   string `json:"county"`
		State    string `json:"state"`
	} `json:"properties"`
}

// ParsePhoton picks the nearest named establishment within reach and the area of the nearest
// feature from a Photon /reverse response.
func ParsePhoton(body []byte, lat, lng float64) (*Place, error) {
	var res struct {
		Features []photonFeature `json:"features"`
	}
	if err := json.Unmarshal(body, &res); err != nil {
		return nil, fmt.Errorf("decode photon: %w", err)
	}
	type ranked struct {
		f    photonFeature
		dist float64
	}
	items := make([]ranked, 0, len(res.Features))
	for _, f := range res.Features {
		if len(f.Geometry.Coordinates) < 2 {
			continue
		}
		items = append(items, ranked{f, haversineMeters(lat, lng, f.Geometry.Coordinates[1], f.Geometry.Coordinates[0])})
	}
	sort.SliceStable(items, func(i, j int) bool { return items[i].dist < items[j].dist })

	p := &Place{}
	for _, it := range items {
		pr := it.f.Properties
		if p.Name == "" && pr.Name != "" && it.dist <= poiMaxDistanceM && IsEstablishment(pr.OSMKey, pr.OSMValue) {
			p.Name = strings.TrimSpace(pr.Name)
			p.Kind = pr.OSMValue
		}
		if p.Street == "" {
			if pr.Street != "" {
				p.Street = strings.TrimSpace(pr.Street)
			} else if pr.Type == "street" && pr.Name != "" {
				p.Street = strings.TrimSpace(pr.Name)
			}
		}
		if p.Area == "" {
			p.Area = firstNonEmpty(pr.District, pr.Locality)
		}
		if p.City == "" {
			p.City = firstNonEmpty(pr.City, pr.County, pr.State)
		}
	}
	if p.Area == p.City {
		p.Area = ""
	}
	return p, nil
}

type photonProvider struct {
	base string
	http *httpGetter
}

func (p *photonProvider) Name() string { return "photon" }

func (p *photonProvider) Reverse(ctx context.Context, lat, lng float64) (*Place, error) {
	q := url.Values{}
	q.Set("lat", fmt.Sprintf("%.6f", lat))
	q.Set("lon", fmt.Sprintf("%.6f", lng))
	q.Set("limit", "12")
	q.Set("radius", "0.15")
	body, err := p.http.get(ctx, p.base+"/reverse?"+q.Encode())
	if err != nil {
		return nil, err
	}
	return ParsePhoton(body, lat, lng)
}

// ---- Nominatim ----

// ParseNominatim reads a Nominatim jsonv2 /reverse response.
func ParseNominatim(body []byte) (*Place, error) {
	var res struct {
		Category string            `json:"category"`
		Type     string            `json:"type"`
		Name     string            `json:"name"`
		Error    string            `json:"error"`
		Address  map[string]string `json:"address"`
	}
	if err := json.Unmarshal(body, &res); err != nil {
		return nil, fmt.Errorf("decode nominatim: %w", err)
	}
	p := &Place{}
	if res.Error != "" {
		return p, nil
	}
	if res.Name != "" && IsEstablishment(res.Category, res.Type) {
		p.Name = strings.TrimSpace(res.Name)
		p.Kind = res.Type
	}
	a := res.Address
	p.Street = firstNonEmpty(a["road"], a["pedestrian"], a["footway"])
	p.Area = firstNonEmpty(a["neighbourhood"], a["quarter"], a["suburb"], a["village"], a["hamlet"], a["city_district"])
	p.City = firstNonEmpty(a["city"], a["town"], a["municipality"], a["county"], a["state"])
	if p.Area == p.City {
		p.Area = ""
	}
	return p, nil
}

type nominatimProvider struct {
	base string
	http *httpGetter
}

func (p *nominatimProvider) Name() string { return "nominatim" }

func (p *nominatimProvider) Reverse(ctx context.Context, lat, lng float64) (*Place, error) {
	q := url.Values{}
	q.Set("format", "jsonv2")
	q.Set("lat", fmt.Sprintf("%.6f", lat))
	q.Set("lon", fmt.Sprintf("%.6f", lng))
	q.Set("zoom", "18")
	q.Set("addressdetails", "1")
	body, err := p.http.get(ctx, p.base+"/reverse?"+q.Encode())
	if err != nil {
		return nil, err
	}
	return ParseNominatim(body)
}

// ---- Shared HTTP plumbing ----

var errUnavailable = errors.New("geocoder temporarily unavailable")

// httpGetter spaces requests out (public OSM geocoders ask for about one per second) and backs
// off for a while after failures instead of hammering a struggling service.
type httpGetter struct {
	client    *http.Client
	userAgent string
	gap       time.Duration

	mu        sync.Mutex
	next      time.Time
	downUntil time.Time
}

func newHTTPGetter(userAgent string, gap time.Duration) *httpGetter {
	return &httpGetter{client: &http.Client{Timeout: 8 * time.Second}, userAgent: userAgent, gap: gap}
}

func (g *httpGetter) get(ctx context.Context, rawURL string) ([]byte, error) {
	g.mu.Lock()
	now := time.Now()
	if now.Before(g.downUntil) {
		g.mu.Unlock()
		return nil, errUnavailable
	}
	slot := g.next
	if slot.Before(now) {
		slot = now
	}
	g.next = slot.Add(g.gap)
	g.mu.Unlock()

	if wait := time.Until(slot); wait > 0 {
		t := time.NewTimer(wait)
		select {
		case <-ctx.Done():
			t.Stop()
			return nil, ctx.Err()
		case <-t.C:
		}
	}

	req, err := http.NewRequestWithContext(ctx, http.MethodGet, rawURL, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("User-Agent", g.userAgent)
	req.Header.Set("Accept", "application/json")
	resp, err := g.client.Do(req)
	if err != nil {
		if ctx.Err() == nil {
			g.backoff(time.Minute)
		}
		return nil, err
	}
	defer resp.Body.Close()
	if resp.StatusCode == http.StatusTooManyRequests || resp.StatusCode >= 500 {
		g.backoff(2 * time.Minute)
		return nil, fmt.Errorf("geocoder HTTP %d", resp.StatusCode)
	}
	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("geocoder HTTP %d", resp.StatusCode)
	}
	return io.ReadAll(io.LimitReader(resp.Body, 2<<20))
}

func (g *httpGetter) backoff(d time.Duration) {
	g.mu.Lock()
	g.downUntil = time.Now().Add(d)
	g.mu.Unlock()
}

// chain tries providers in order and returns the first non-empty answer.
type chain []Provider

func (c chain) Name() string { return "chain" }

func (c chain) Reverse(ctx context.Context, lat, lng float64) (*Place, error) {
	var lastErr error
	var empty *Place
	for _, p := range c {
		place, err := p.Reverse(ctx, lat, lng)
		if err != nil {
			lastErr = err
			continue
		}
		if !place.IsEmpty() {
			return place, nil
		}
		empty = place
	}
	if empty != nil {
		return empty, nil
	}
	return nil, lastErr
}

func firstNonEmpty(values ...string) string {
	for _, v := range values {
		if v = strings.TrimSpace(v); v != "" {
			return v
		}
	}
	return ""
}
