package places

import (
	"context"
	"encoding/json"
	"fmt"
	"net/url"
	"strconv"
	"strings"
	"time"
)

// SearchResult is a single forward-geocoded match for a user place/address query.
type SearchResult struct {
	Name      string  `json:"name"`
	Subtitle  string  `json:"subtitle,omitempty"`
	Latitude  float64 `json:"latitude"`
	Longitude float64 `json:"longitude"`
}

// SearchProvider is optionally implemented by Providers that support forward text search.
type SearchProvider interface {
	Search(ctx context.Context, query string, biasLat, biasLng float64, hasBias bool, limit int) ([]SearchResult, error)
}

func joinUnique(parts ...string) string {
	seen := map[string]bool{}
	out := make([]string, 0, len(parts))
	for _, raw := range parts {
		p := strings.TrimSpace(raw)
		if p == "" {
			continue
		}
		key := strings.ToLower(p)
		if seen[key] {
			continue
		}
		seen[key] = true
		out = append(out, p)
	}
	return strings.Join(out, ", ")
}

// ParsePhotonSearch parses a Photon /api/?q=... GeoJSON response into clean SearchResults.
func ParsePhotonSearch(body []byte, limit int) ([]SearchResult, error) {
	var res struct {
		Features []struct {
			Geometry struct {
				Coordinates []float64 `json:"coordinates"`
			} `json:"geometry"`
			Properties struct {
				Name     string `json:"name"`
				Street   string `json:"street"`
				House    string `json:"housenumber"`
				District string `json:"district"`
				Locality string `json:"locality"`
				City     string `json:"city"`
				County   string `json:"county"`
				State    string `json:"state"`
				Country  string `json:"country"`
			} `json:"properties"`
		} `json:"features"`
	}
	if err := json.Unmarshal(body, &res); err != nil {
		return nil, fmt.Errorf("decode photon search: %w", err)
	}
	out := make([]SearchResult, 0, len(res.Features))
	seen := map[string]bool{}
	for _, f := range res.Features {
		if len(f.Geometry.Coordinates) < 2 {
			continue
		}
		lng, lat := f.Geometry.Coordinates[0], f.Geometry.Coordinates[1]
		if lat < -90 || lat > 90 || lng < -180 || lng > 180 {
			continue
		}
		pr := f.Properties
		streetLine := strings.TrimSpace(strings.TrimSpace(pr.House + " " + pr.Street))
		name := firstNonEmpty(pr.Name, streetLine, pr.District, pr.Locality, pr.City, pr.State, pr.Country)
		if name == "" {
			continue
		}
		subParts := []string{}
		if !strings.EqualFold(streetLine, name) {
			subParts = append(subParts, streetLine)
		}
		area := firstNonEmpty(pr.District, pr.Locality)
		if !strings.EqualFold(area, name) {
			subParts = append(subParts, area)
		}
		city := firstNonEmpty(pr.City, pr.County)
		if !strings.EqualFold(city, name) {
			subParts = append(subParts, city)
		}
		if !strings.EqualFold(pr.State, name) && !strings.EqualFold(pr.State, city) {
			subParts = append(subParts, pr.State)
		}
		if !strings.EqualFold(pr.Country, name) {
			subParts = append(subParts, pr.Country)
		}
		subtitle := joinUnique(subParts...)
		dedupKey := fmt.Sprintf("%s|%s|%d|%d", strings.ToLower(name), strings.ToLower(subtitle), int(lat*500), int(lng*500))
		if seen[dedupKey] {
			continue
		}
		seen[dedupKey] = true
		out = append(out, SearchResult{
			Name:      name,
			Subtitle:  subtitle,
			Latitude:  lat,
			Longitude: lng,
		})
		if limit > 0 && len(out) >= limit {
			break
		}
	}
	return out, nil
}

// ParseNominatimSearch parses a Nominatim /search?format=jsonv2 response into clean SearchResults.
func ParseNominatimSearch(body []byte, limit int) ([]SearchResult, error) {
	var items []struct {
		Lat         string            `json:"lat"`
		Lon         string            `json:"lon"`
		Name        string            `json:"name"`
		DisplayName string            `json:"display_name"`
		Address     map[string]string `json:"address"`
	}
	if err := json.Unmarshal(body, &items); err != nil {
		return nil, fmt.Errorf("decode nominatim search: %w", err)
	}
	out := make([]SearchResult, 0, len(items))
	for _, it := range items {
		lat, err1 := strconv.ParseFloat(strings.TrimSpace(it.Lat), 64)
		lng, err2 := strconv.ParseFloat(strings.TrimSpace(it.Lon), 64)
		if err1 != nil || err2 != nil || lat < -90 || lat > 90 || lng < -180 || lng > 180 {
			continue
		}
		name := strings.TrimSpace(it.Name)
		subtitle := ""
		if name == "" {
			parts := strings.SplitN(it.DisplayName, ",", 2)
			name = strings.TrimSpace(parts[0])
			if len(parts) > 1 {
				subtitle = strings.TrimSpace(parts[1])
			}
		} else if a := it.Address; len(a) > 0 {
			road := strings.TrimSpace(a["road"])
			area := firstNonEmpty(a["neighbourhood"], a["suburb"], a["quarter"], a["village"])
			city := firstNonEmpty(a["city"], a["town"], a["municipality"], a["county"])
			state := strings.TrimSpace(a["state"])
			country := strings.TrimSpace(a["country"])
			var sub []string
			for _, v := range []string{road, area, city, state, country} {
				if v != "" && !strings.EqualFold(v, name) {
					sub = append(sub, v)
				}
			}
			subtitle = joinUnique(sub...)
		} else if parts := strings.SplitN(it.DisplayName, ",", 2); len(parts) > 1 {
			subtitle = strings.TrimSpace(parts[1])
		}
		if name == "" {
			continue
		}
		out = append(out, SearchResult{
			Name:      name,
			Subtitle:  subtitle,
			Latitude:  lat,
			Longitude: lng,
		})
		if limit > 0 && len(out) >= limit {
			break
		}
	}
	return out, nil
}

func (p *photonProvider) Search(ctx context.Context, query string, biasLat, biasLng float64, hasBias bool, limit int) ([]SearchResult, error) {
	q := url.Values{}
	q.Set("q", query)
	q.Set("limit", strconv.Itoa(limit))
	if hasBias {
		q.Set("lat", fmt.Sprintf("%.5f", biasLat))
		q.Set("lon", fmt.Sprintf("%.5f", biasLng))
	}
	body, err := p.http.get(ctx, p.base+"/api/?"+q.Encode())
	if err != nil {
		return nil, err
	}
	return ParsePhotonSearch(body, limit)
}

func (p *nominatimProvider) Search(ctx context.Context, query string, limit int) ([]SearchResult, error) {
	q := url.Values{}
	q.Set("format", "jsonv2")
	q.Set("q", query)
	q.Set("limit", strconv.Itoa(limit))
	q.Set("addressdetails", "1")
	q.Set("accept-language", "en")
	body, err := p.http.get(ctx, p.base+"/search?"+q.Encode())
	if err != nil {
		return nil, err
	}
	return ParseNominatimSearch(body, limit)
}

func (r *osmResolver) Search(ctx context.Context, query string, biasLat, biasLng float64, hasBias bool, limit int) ([]SearchResult, error) {
	var lastErr error
	if r.photon != nil {
		res, err := r.photon.Search(ctx, query, biasLat, biasLng, hasBias, limit)
		if err == nil && len(res) > 0 {
			return res, nil
		}
		if err != nil {
			lastErr = err
		}
	}
	if r.nominatim != nil {
		res, err := r.nominatim.Search(ctx, query, limit)
		if err == nil {
			return res, nil
		}
		lastErr = err
	}
	return []SearchResult{}, lastErr
}

// Search forward-geocodes a free-text place or address query (public map data only).
func (s *Service) Search(ctx context.Context, query string, biasLat, biasLng float64, hasBias bool, limit int) ([]SearchResult, error) {
	q := strings.TrimSpace(query)
	if len([]rune(q)) < 2 {
		return []SearchResult{}, nil
	}
	if len(q) > 120 {
		q = q[:120]
	}
	if limit <= 0 || limit > 10 {
		limit = 6
	}
	if !s.Enabled() {
		return []SearchResult{}, nil
	}
	sp, ok := s.provider.(SearchProvider)
	if !ok {
		return []SearchResult{}, nil
	}
	searchCtx, cancel := context.WithTimeout(ctx, 4*time.Second)
	defer cancel()
	res, err := sp.Search(searchCtx, q, biasLat, biasLng, hasBias, limit)
	if res == nil {
		res = []SearchResult{}
	}
	return res, err
}
