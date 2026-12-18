// Package places turns coordinates into human place names ("Jollibee, Loyola Heights") for the
// activity timeline. Photon supplies the address and nearby establishments, and a second Photon
// query, filtered to malls, campuses, stations and parks over a wider radius, says which one the
// point is inside of (inside a big mall the nearest results are only its shops, and the mall's
// center can be far away). A self-hosted Overpass can answer that exactly instead. When nothing is
// named close by, Nominatim's POI layer is asked too (the approach Piks uses for photo places).
// Lookups are rate limited per provider and cached in Postgres by ~55 m grid cell.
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
	// Inside: the point is within the establishment's area (a mall, campus, park).
	Inside bool `json:"inside,omitempty"`
	// Partial: a geocoder was unavailable, so the answer may improve; it is cached only briefly.
	Partial bool `json:"-"`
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

// extentContainsMargin reports whether a Photon extent (padded by marginDeg) covers the point.
func extentContainsMargin(ext []float64, lat, lng, marginDeg float64) (bool, float64) {
	if len(ext) != 4 {
		return false, 0
	}
	minLon, maxLat, maxLon, minLat := ext[0]-marginDeg, ext[1]+marginDeg, ext[2]+marginDeg, ext[3]-marginDeg
	if lat < minLat || lat > maxLat || lng < minLon || lng > maxLon {
		return false, 0
	}
	return true, (ext[1] - ext[3]) * (ext[2] - ext[0])
}

// extentContains reports whether a Photon extent covers the point; the smaller the area, the
// more specific it is (a shop inside a mall beats the mall).
func extentContains(ext []float64, lat, lng float64) (bool, float64) {
	return extentContainsMargin(ext, lat, lng, 0)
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
			p.Inside = true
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
			p.Name, p.Kind, p.Inside = name, kind, true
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

// ---- What the point is inside of ----

// photonAreaTags are the kinds of areas a person can be "in", asked from Photon over a wider
// radius than the nearby lookup. Many malls in OpenStreetMap are tagged building=retail,
// building=mall or landuse=retail rather than shop=mall.
var photonAreaTags = []string{
	"shop:mall", "building:mall", "building:retail", "landuse:retail",
	"shop:department_store", "amenity:university", "amenity:college", "amenity:school",
	"amenity:hospital", "amenity:marketplace", "aeroway:aerodrome", "aeroway:terminal", "railway:station",
	"leisure:stadium", "leisure:sports_centre", "leisure:park", "tourism:theme_park", "tourism:zoo",
	"tourism:museum", "tourism:attraction", "building:commercial",
}

// mallEdgeMarginDeg (~20 m) catches courtyard walkways, mall drop-offs and indoor GPS drift
// just outside a mall building's roof outline.
const mallEdgeMarginDeg = 0.00018

// ParsePhotonEnclosing picks, from a Photon /reverse response, the most telling area (see
// enclosingRank; exact outline before padded, then smallest area) containing the point.
// Point-node malls (shop=mall with no extent) within 90 m also count.
func ParsePhotonEnclosing(body []byte, lat, lng float64) (name, kind string, err error) {
	var res struct {
		Features []photonFeature `json:"features"`
	}
	if err := json.Unmarshal(body, &res); err != nil {
		return "", "", fmt.Errorf("decode photon: %w", err)
	}
	bestRank, bestExact, bestArea := 0, false, math.Inf(1)
	for _, f := range res.Features {
		pr := f.Properties
		n := usableName(pr.Name, nil)
		if n == "" {
			continue
		}
		rank, k := enclosingRank(map[string]string{pr.OSMKey: pr.OSMValue})
		if rank == 0 {
			continue
		}
		inside, area := extentContains(pr.Extent, lat, lng)
		exact := inside
		if !inside && rank <= 2 && len(pr.Extent) == 4 {
			inside, area = extentContainsMargin(pr.Extent, lat, lng, mallEdgeMarginDeg)
		}
		if !inside && len(pr.Extent) == 0 && pr.OSMKey == "shop" && pr.OSMValue == "mall" && len(f.Geometry.Coordinates) >= 2 {
			if d := haversineMeters(lat, lng, f.Geometry.Coordinates[1], f.Geometry.Coordinates[0]); d <= 90 {
				inside, area = true, 0.002*0.002
			}
		}
		if !inside {
			continue
		}
		better := bestRank == 0 ||
			rank < bestRank ||
			(rank == bestRank && exact && !bestExact) ||
			(rank == bestRank && exact == bestExact && area < bestArea)
		if better {
			bestRank, bestExact, bestArea, name, kind = rank, exact, area, n, k
		}
	}
	return name, kind, nil
}

func (p *photonProvider) enclosing(ctx context.Context, lat, lng float64) (string, string, error) {
	q := url.Values{}
	q.Set("lat", fmt.Sprintf("%.6f", lat))
	q.Set("lon", fmt.Sprintf("%.6f", lng))
	q.Set("limit", "40")
	q.Set("radius", "1")
	for _, t := range photonAreaTags {
		q.Add("osm_tag", t)
	}
	body, err := p.http.get(ctx, p.base+"/reverse?"+q.Encode())
	if err != nil {
		return "", "", err
	}
	return ParsePhotonEnclosing(body, lat, lng)
}

// Overpass (optional, best self-hosted) knows the exact outlines.

// OverpassQuery asks for the named malls, campuses, stations, parks, buildings and shopping
// districts whose area contains the point.
func OverpassQuery(lat, lng float64) string {
	return fmt.Sprintf(`[out:json][timeout:8];is_in(%.6f,%.6f)->.a;(`+
		`area.a[name][shop];area.a[name][amenity];area.a[name][aeroway];area.a[name][railway];`+
		`area.a[name][public_transport];area.a[name][tourism];area.a[name][leisure];area.a[name][building];`+
		`area.a[name][landuse~"^(retail|commercial)$"];);out tags;`, lat, lng)
}

var enclosingTransport = map[string]map[string]bool{
	"aeroway":          {"aerodrome": true, "terminal": true},
	"railway":          {"station": true},
	"public_transport": {"station": true},
}

var genericBuildings = map[string]bool{
	"house": true, "detached": true, "residential": true, "garage": true, "garages": true,
	"shed": true, "roof": true, "hut": true, "construction": true, "ruins": true,
}

// enclosingRank orders what a point can be inside of, most telling first (0: not a place): a mall
// beats the department store, retail wing, building and rooftop park inside it, a campus beats its grounds.
func enclosingRank(tags map[string]string) (int, string) {
	switch {
	case tags["shop"] == "mall" || tags["building"] == "mall":
		return 1, "mall"
	case tags["building"] == "retail":
		return 2, "mall"
	case tags["shop"] != "" && !poiSkipValues[tags["shop"]]:
		return 2, tags["shop"]
	case tags["amenity"] != "" && !poiSkipValues[tags["amenity"]]:
		return 2, tags["amenity"]
	}
	for key, values := range enclosingTransport {
		if values[tags[key]] {
			return 2, tags[key]
		}
	}
	switch {
	case tags["landuse"] == "retail":
		return 3, "mall"
	case tags["tourism"] != "" && !poiSkipValues[tags["tourism"]]:
		return 3, tags["tourism"]
	case tags["leisure"] != "" && !poiSkipValues[tags["leisure"]]:
		return 3, tags["leisure"]
	case tags["building"] != "" && !genericBuildings[tags["building"]]:
		return 4, "building"
	case tags["landuse"] == "commercial":
		return 5, tags["landuse"]
	}
	return 0, ""
}

// ParseOverpassEnclosing picks the most telling named area from an Overpass is_in response.
func ParseOverpassEnclosing(body []byte) (name, kind string, err error) {
	var res struct {
		Remark   string `json:"remark"`
		Elements []struct {
			Tags map[string]string `json:"tags"`
		} `json:"elements"`
	}
	if err := json.Unmarshal(body, &res); err != nil {
		return "", "", fmt.Errorf("decode overpass: %w", err)
	}
	if strings.Contains(strings.ToLower(res.Remark), "error") {
		return "", "", fmt.Errorf("overpass: %s", res.Remark)
	}
	best := 0
	for _, e := range res.Elements {
		n := usableName(e.Tags["name"], nil)
		if n == "" {
			continue
		}
		if rank, k := enclosingRank(e.Tags); rank > 0 && (best == 0 || rank < best) {
			best, name, kind = rank, n, k
		}
	}
	return name, kind, nil
}

type overpassProvider struct {
	base string
	http *httpGetter
}

func (p *overpassProvider) enclosing(ctx context.Context, lat, lng float64) (string, string, error) {
	body, err := p.http.get(ctx, p.base+"?data="+url.QueryEscape(OverpassQuery(lat, lng)))
	if err != nil {
		return "", "", err
	}
	return ParseOverpassEnclosing(body)
}

// osmResolver combines the geocoders: Photon for the address and close-by establishments, Photon
// (or Overpass) for the mall, campus or park the point is inside of, then Nominatim's POI layer
// when nothing is named right there (or Photon is unavailable).
type osmResolver struct {
	photon    *photonProvider
	overpass  *overpassProvider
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
	// The ranked enclosing answer (a mall over the rooftop park or the building the nearby lookup
	// may report) wins; if no one could answer, try again before long.
	name, kind, failed := r.enclosing(ctx, lat, lng)
	if name != "" {
		if place == nil {
			place = &Place{}
		}
		place.Name, place.Kind, place.DistM, place.Inside = name, kind, 0, true
	}
	partial := failed
	p, err := r.nearby(ctx, lat, lng, place, lastErr)
	if p != nil && partial {
		p.Partial = true
	}
	return p, err
}

// enclosing names the mall, campus or park the point is inside of: Overpass when configured
// (exact outlines), else Photon's areas around (outline boxes). failed: no one could answer.
func (r *osmResolver) enclosing(ctx context.Context, lat, lng float64) (name, kind string, failed bool) {
	if r.overpass != nil {
		if n, k, err := r.overpass.enclosing(ctx, lat, lng); err == nil {
			return n, k, false
		}
		failed = true
	}
	if r.photon != nil {
		if n, k, err := r.photon.enclosing(ctx, lat, lng); err == nil {
			return n, k, false
		}
		failed = true
	}
	return "", "", failed
}

// nearby completes the answer when nothing encloses the point: an establishment Photon found
// close by, else Nominatim's POI layer, else just the address.
func (r *osmResolver) nearby(ctx context.Context, lat, lng float64, place *Place, lastErr error) (*Place, error) {
	if place != nil && place.Name != "" && (place.Inside || float64(place.DistM) <= atDistanceM) {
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
