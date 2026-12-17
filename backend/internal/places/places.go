// Package places turns coordinates into human place names ("Jollibee, Loyola Heights") for the
// activity timeline. Photon supplies the address and nearby establishments; when it finds none
// close by, Nominatim's POI layer is asked too (the approach Piks uses for photo places). Lookups
// are rate limited per provider and cached in Postgres by ~55 m grid cell.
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
	// DistM is how far the establishment is from the point, in meters; 0 means at or inside it.
	DistM int `json:"dist_m,omitempty"`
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

const (
	// atDistanceM: an establishment this close (or whose area contains the point) is where the
	// person is, so no second geocoder is asked.
	atDistanceM = 120.0
	// nearDistanceM: the farthest an establishment may be to still name the spot ("near X").
	nearDistanceM = 350.0
)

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
		// Extent of areas (malls, campuses, parks): [minLon, maxLat, maxLon, minLat].
		Extent []float64 `json:"extent"`
	} `json:"properties"`
}

// extentContains reports whether a Photon extent covers the point; the smaller the area, the
// more specific it is (a shop inside a mall beats the mall).
func extentContains(ext []float64, lat, lng float64) (bool, float64) {
	if len(ext) != 4 {
		return false, 0
	}
	minLon, maxLat, maxLon, minLat := ext[0], ext[1], ext[2], ext[3]
	if lat < minLat || lat > maxLat || lng < minLon || lng > maxLon {
		return false, 0
	}
	return true, (maxLat - minLat) * (maxLon - minLon)
}

// ParsePhoton picks the establishment the point is inside of, or else the nearest named one
// within nearDistanceM, and the address of the nearest feature from a Photon /reverse response.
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
	// Inside a mall, campus or park: that is the place, wherever its center is.
	bestArea := math.Inf(1)
	for _, it := range items {
		pr := it.f.Properties
		if pr.Name == "" || !IsEstablishment(pr.OSMKey, pr.OSMValue) {
			continue
		}
		if inside, area := extentContains(pr.Extent, lat, lng); inside && area < bestArea {
			bestArea = area
			p.Name = strings.TrimSpace(pr.Name)
			p.Kind = pr.OSMValue
		}
	}
	for _, it := range items {
		pr := it.f.Properties
		if p.Name == "" && pr.Name != "" && it.dist <= nearDistanceM && IsEstablishment(pr.OSMKey, pr.OSMValue) {
			p.Name = strings.TrimSpace(pr.Name)
			p.Kind = pr.OSMValue
			p.DistM = int(math.Round(it.dist))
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
	q.Set("limit", "20")
	q.Set("radius", "0.35")
	body, err := p.http.get(ctx, p.base+"/reverse?"+q.Encode())
	if err != nil {
		return nil, err
	}
	return ParsePhoton(body, lat, lng)
}

// ---- Nominatim ----

// nominatimAddressKeys name the establishment a point belongs to when the result itself is
// unnamed (an entrance, a parking aisle): Nominatim lists the enclosing shop, mall or school in
// the address. Checked in this order.
var nominatimAddressKeys = []string{
	"amenity", "shop", "mall", "tourism", "leisure", "healthcare", "office", "historic",
	"club", "craft", "aeroway", "railway", "building",
}

var genericNames = map[string]bool{"yes": true, "no": true, "building": true, "unnamed": true, "unknown": true}

// usableName rejects bare house numbers, placeholder values and names that are really the
// street or the town.
func usableName(v string, exclude map[string]bool) string {
	v = strings.TrimSpace(v)
	if len([]rune(v)) < 2 {
		return ""
	}
	lower := strings.ToLower(v)
	if genericNames[lower] || exclude[lower] {
		return ""
	}
	digits := 0
	for _, r := range v {
		if r >= '0' && r <= '9' {
			digits++
		}
	}
	if digits >= len([]rune(v))-1 {
		return ""
	}
	return v
}

// ParseNominatim reads a Nominatim jsonv2 /reverse response for the point (lat, lng). An
// establishment is kept only when the point lies inside its bounding box or within
// nearDistanceM of it; when the result has no usable name, the enclosing one from the address
// is used.
func ParseNominatim(body []byte, lat, lng float64) (*Place, error) {
	var res struct {
		Category    string            `json:"category"`
		Type        string            `json:"type"`
		Name        string            `json:"name"`
		Error       string            `json:"error"`
		Lat         string            `json:"lat"`
		Lon         string            `json:"lon"`
		BoundingBox []string          `json:"boundingbox"`
		Address     map[string]string `json:"address"`
	}
	if err := json.Unmarshal(body, &res); err != nil {
		return nil, fmt.Errorf("decode nominatim: %w", err)
	}
	p := &Place{}
	if res.Error != "" {
		return p, nil
	}
	a := res.Address
	p.Street = firstNonEmpty(a["road"], a["pedestrian"], a["footway"])
	p.Area = firstNonEmpty(a["neighbourhood"], a["quarter"], a["suburb"], a["village"], a["hamlet"], a["city_district"])
	p.City = firstNonEmpty(a["city"], a["town"], a["municipality"], a["county"], a["state"])
	if p.Area == p.City {
		p.Area = ""
	}

	exclude := map[string]bool{}
	for _, v := range []string{p.Street, p.Area, p.City, a["state"], a["region"], a["country"], a["postcode"], a["house_number"]} {
		if v != "" {
			exclude[strings.ToLower(strings.TrimSpace(v))] = true
		}
	}
	name, kind := "", ""
	if IsEstablishment(res.Category, res.Type) {
		name, kind = usableName(res.Name, exclude), res.Type
	}
	if name == "" {
		for _, key := range nominatimAddressKeys {
			if v := usableName(a[key], exclude); v != "" {
				name, kind = v, key
				if key == res.Category {
					kind = res.Type
				}
				break
			}
		}
	}
	if name == "" {
		return p, nil
	}

	// Inside the establishment's bounding box: it is where the person is.
	if len(res.BoundingBox) == 4 {
		var south, north, west, east float64
		_, e1 := fmt.Sscan(res.BoundingBox[0], &south)
		_, e2 := fmt.Sscan(res.BoundingBox[1], &north)
		_, e3 := fmt.Sscan(res.BoundingBox[2], &west)
		_, e4 := fmt.Sscan(res.BoundingBox[3], &east)
		if e1 == nil && e2 == nil && e3 == nil && e4 == nil && lat >= south && lat <= north && lng >= west && lng <= east {
			p.Name, p.Kind = name, kind
			return p, nil
		}
	}
	var pLat, pLng float64
	if _, err := fmt.Sscan(res.Lat, &pLat); err != nil {
		// No coordinates to check against: trust the geocoder.
		p.Name, p.Kind = name, kind
		return p, nil
	}
	if _, err := fmt.Sscan(res.Lon, &pLng); err != nil {
		p.Name, p.Kind = name, kind
		return p, nil
	}
	if d := haversineMeters(lat, lng, pLat, pLng); d <= nearDistanceM {
		p.Name, p.Kind = name, kind
		if d > 25 {
			p.DistM = int(math.Round(d))
		}
	}
	return p, nil
}

type nominatimProvider struct {
	base string
	http *httpGetter
}

// lookup asks Nominatim's POI layer (nearest shop, cafe, school...) or, with poi false, the
// plain address lookup.
func (p *nominatimProvider) lookup(ctx context.Context, lat, lng float64, poi bool) (*Place, error) {
	q := url.Values{}
	q.Set("format", "jsonv2")
	q.Set("lat", fmt.Sprintf("%.6f", lat))
	q.Set("lon", fmt.Sprintf("%.6f", lng))
	q.Set("zoom", "18")
	q.Set("addressdetails", "1")
	q.Set("accept-language", "en")
	if poi {
		q.Set("layer", "poi")
	}
	body, err := p.http.get(ctx, p.base+"/reverse?"+q.Encode())
	if err != nil {
		return nil, err
	}
	return ParseNominatim(body, lat, lng)
}

// osmResolver combines the two geocoders: Photon for the address and close-by establishments,
// then Nominatim's POI layer when Photon found nothing right there (or is unavailable).
type osmResolver struct {
	photon    *photonProvider
	nominatim *nominatimProvider
}

func (r *osmResolver) Name() string { return "osm" }

func (r *osmResolver) Reverse(ctx context.Context, lat, lng float64) (*Place, error) {
	var place *Place
	var lastErr error
	if r.photon != nil {
		p, err := r.photon.Reverse(ctx, lat, lng)
		if err != nil {
			lastErr = err
		} else {
			place = p
		}
	}
	if place != nil && place.Name != "" && float64(place.DistM) <= atDistanceM {
		return place, nil
	}
	if r.nominatim == nil {
		if place == nil {
			return nil, lastErr
		}
		return place, nil
	}

	poi, err := r.nominatim.lookup(ctx, lat, lng, true)
	if err != nil {
		lastErr = err
	}
	switch {
	case place != nil:
		if poi != nil && poi.Name != "" && (place.Name == "" || poi.DistM < place.DistM) {
			place.Name, place.Kind, place.DistM = poi.Name, poi.Kind, poi.DistM
		}
		return place, nil
	case poi != nil && poi.Name != "":
		return poi, nil
	case lastErr != nil && poi == nil:
		return nil, lastErr
	}
	// Photon is unavailable and no establishment is near: the plain address lookup still
	// names the street and area.
	addr, err := r.nominatim.lookup(ctx, lat, lng, false)
	if err != nil {
		if poi != nil {
			return poi, nil
		}
		return nil, err
	}
	return addr, nil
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

func firstNonEmpty(values ...string) string {
	for _, v := range values {
		if v = strings.TrimSpace(v); v != "" {
			return v
		}
	}
	return ""
}
