package places

import (
	"context"
	"net/http"
	"net/http/httptest"
	"sync/atomic"
	"testing"
	"time"
)

const photonSample = `{"type":"FeatureCollection","features":[
 {"type":"Feature","geometry":{"type":"Point","coordinates":[121.07505,14.63990]},
  "properties":{"name":"Katipunan Avenue","osm_key":"highway","osm_value":"primary","type":"street","district":"Loyola Heights","city":"Quezon City","state":"Metro Manila"}},
 {"type":"Feature","geometry":{"type":"Point","coordinates":[121.07520,14.64010]},
  "properties":{"name":"Parking Lot","osm_key":"amenity","osm_value":"parking","type":"house","district":"Loyola Heights","city":"Quezon City"}},
 {"type":"Feature","geometry":{"type":"Point","coordinates":[121.07540,14.64030]},
  "properties":{"name":"Jollibee","osm_key":"amenity","osm_value":"fast_food","type":"house","street":"Katipunan Avenue","district":"Loyola Heights","city":"Quezon City"}},
 {"type":"Feature","geometry":{"type":"Point","coordinates":[121.08500,14.65000]},
  "properties":{"name":"Far Mall","osm_key":"shop","osm_value":"mall","type":"house","city":"Quezon City"}}
]}`

func TestParsePhotonPicksNearestEstablishmentAndArea(t *testing.T) {
	p, err := ParsePhoton([]byte(photonSample), 14.6400, 121.0751)
	if err != nil {
		t.Fatal(err)
	}
	if p.Name != "Jollibee" || p.Kind != "fast_food" {
		t.Fatalf("expected nearby Jollibee (parking skipped, far mall ignored), got %+v", p)
	}
	if p.Street != "Katipunan Avenue" || p.Area != "Loyola Heights" || p.City != "Quezon City" {
		t.Fatalf("unexpected address parts: %+v", p)
	}
}

func TestParseNominatimEstablishmentAndAddress(t *testing.T) {
	body := `{"category":"amenity","type":"cafe","name":"Starbucks","address":{"road":"Ayala Avenue","suburb":"Bel-Air","city":"Makati"}}`
	p, err := ParseNominatim([]byte(body))
	if err != nil {
		t.Fatal(err)
	}
	if p.Name != "Starbucks" || p.Street != "Ayala Avenue" || p.Area != "Bel-Air" || p.City != "Makati" {
		t.Fatalf("unexpected place: %+v", p)
	}
	house, _ := ParseNominatim([]byte(`{"category":"building","type":"house","name":"","address":{"road":"Mabini St","city":"Manila"}}`))
	if house.Name != "" || house.Street != "Mabini St" {
		t.Fatalf("plain houses must not become establishments: %+v", house)
	}
}

func TestCellKeyRoundTrip(t *testing.T) {
	a := CellKey(14.64001, 121.07512)
	b := CellKey(14.64009, 121.07519)
	if a != b {
		t.Fatalf("points ~10 m apart should share a cell: %s vs %s", a, b)
	}
	lat, lng, ok := CellCenter(a)
	if !ok || haversineMeters(lat, lng, 14.64001, 121.07512) > 40 {
		t.Fatalf("cell center too far from point: %v %v", lat, lng)
	}
	if CellKey(14.6400, 121.0751) == CellKey(14.6420, 121.0751) {
		t.Fatalf("points ~220 m apart must not share a cell")
	}
}

func TestChainFallsBackWhenPrimaryFails(t *testing.T) {
	var photonCalls, nominatimCalls atomic.Int32
	photon := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		photonCalls.Add(1)
		w.WriteHeader(http.StatusServiceUnavailable)
	}))
	defer photon.Close()
	nominatim := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		nominatimCalls.Add(1)
		if r.Header.Get("User-Agent") == "" {
			t.Errorf("geocoder requests must identify the app")
		}
		_, _ = w.Write([]byte(`{"category":"shop","type":"mall","name":"SM North EDSA","address":{"suburb":"Bagong Pag-asa","city":"Quezon City"}}`))
	}))
	defer nominatim.Close()

	svc := NewService(nil, Config{Enabled: true, PhotonURL: photon.URL, NominatimURL: nominatim.URL, UserAgent: "SankaTest/1"})
	got, pending := svc.Resolve(context.Background(), []LatLng{{14.6567, 121.0298}}, 5*time.Second)
	if pending {
		t.Fatalf("lookup should finish within budget")
	}
	p := got[CellKey(14.6567, 121.0298)]
	if p == nil || p.Name != "SM North EDSA" {
		t.Fatalf("expected Nominatim fallback result, got %+v", p)
	}
	if photonCalls.Load() != 1 || nominatimCalls.Load() != 1 {
		t.Fatalf("unexpected call counts photon=%d nominatim=%d", photonCalls.Load(), nominatimCalls.Load())
	}

	// Photon is backing off after the 503, so the next lookup goes straight to Nominatim.
	svc.Resolve(context.Background(), []LatLng{{14.70, 121.05}}, 5*time.Second)
	if photonCalls.Load() != 1 {
		t.Fatalf("failing provider should be skipped while backing off")
	}
}

func TestResolveDefersLookupsBeyondBudget(t *testing.T) {
	slow := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_, _ = w.Write([]byte(`{"features":[]}`))
	}))
	defer slow.Close()
	svc := NewService(nil, Config{Enabled: true, PhotonURL: slow.URL, NominatimURL: "off"})
	coords := []LatLng{{14.60, 121.00}, {14.61, 121.00}, {14.62, 121.00}, {14.63, 121.00}}
	// Requests are spaced 700 ms apart, so a 1 s budget can't cover all four cells.
	_, pending := svc.Resolve(context.Background(), coords, time.Second)
	if !pending {
		t.Fatalf("expected remaining cells to be queued for the background worker")
	}
}

func TestDisabledServiceNeverCallsOut(t *testing.T) {
	svc := NewService(nil, Config{Enabled: false, PhotonURL: "http://127.0.0.1:1"})
	got, pending := svc.Resolve(context.Background(), []LatLng{{14.6, 121.0}}, time.Second)
	if len(got) != 0 || pending || svc.Enabled() {
		t.Fatalf("disabled geocoder must return nothing and not be pending")
	}
}
