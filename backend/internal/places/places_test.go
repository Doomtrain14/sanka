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
	p, err := ParseNominatim([]byte(body), 14.5547, 121.0244)
	if err != nil {
		t.Fatal(err)
	}
	if p.Name != "Starbucks" || p.Street != "Ayala Avenue" || p.Area != "Bel-Air" || p.City != "Makati" {
		t.Fatalf("unexpected place: %+v", p)
	}
	house, _ := ParseNominatim([]byte(`{"category":"building","type":"house","name":"","address":{"road":"Mabini St","city":"Manila"}}`), 14.59, 120.98)
	if house.Name != "" || house.Street != "Mabini St" {
		t.Fatalf("plain houses must not become establishments: %+v", house)
	}
}

func TestParsePhotonPrefersTheAreaThePointIsIn(t *testing.T) {
	body := `{"features":[
	 {"geometry":{"coordinates":[121.05720,14.58700]},"properties":{"name":"Cafe Corner","osm_key":"amenity","osm_value":"cafe"}},
	 {"geometry":{"coordinates":[121.05600,14.58520]},"properties":{"name":"SM Megamall","osm_key":"shop","osm_value":"mall","extent":[121.0545,14.5885,121.0580,14.5840]}},
	 {"geometry":{"coordinates":[121.05700,14.58690]},"properties":{"name":"EDSA","osm_key":"highway","osm_value":"trunk","type":"street","city":"Mandaluyong"}}
	]}`
	p, err := ParsePhoton([]byte(body), 14.5869, 121.0570)
	if err != nil {
		t.Fatal(err)
	}
	if p.Name != "SM Megamall" || p.DistM != 0 {
		t.Fatalf("a point inside the mall is at the mall, got %+v", p)
	}
}

func TestParsePhotonNamesFartherPlacesAsNear(t *testing.T) {
	body := `{"features":[
	 {"geometry":{"coordinates":[121.07070,14.67530]},"properties":{"name":"Lava Street","osm_key":"highway","osm_value":"residential","type":"street","district":"Teachers Village","city":"Quezon City"}},
	 {"geometry":{"coordinates":[121.07070,14.67730]},"properties":{"name":"Immaculate Concepcion Chapel","osm_key":"amenity","osm_value":"place_of_worship"}},
	 {"geometry":{"coordinates":[121.07070,14.68100]},"properties":{"name":"Too Far School","osm_key":"amenity","osm_value":"school"}}
	]}`
	p, err := ParsePhoton([]byte(body), 14.6753, 121.0707)
	if err != nil {
		t.Fatal(err)
	}
	if p.Name != "Immaculate Concepcion Chapel" || p.DistM < 200 || p.DistM > 245 {
		t.Fatalf("expected the chapel ~220 m away as a nearby landmark, got %+v", p)
	}
	if p.Street != "Lava Street" || p.Area != "Teachers Village" {
		t.Fatalf("address should come from the nearest feature: %+v", p)
	}
}

func TestParseNominatimChecksDistanceAndEnclosingNames(t *testing.T) {
	// An unnamed entrance inside the mall's bounding box: the address names the mall.
	inside := `{"category":"entrance","type":"main","name":"","lat":"14.5869","lon":"121.0570",
	 "boundingbox":["14.5860","14.5880","121.0560","121.0580"],
	 "address":{"mall":"SM Megamall","road":"EDSA","quarter":"Wack-Wack","city":"Mandaluyong"}}`
	p, _ := ParseNominatim([]byte(inside), 14.5870, 121.0571)
	if p.Name != "SM Megamall" || p.Kind != "mall" || p.DistM != 0 || p.Street != "EDSA" {
		t.Fatalf("expected the enclosing mall, got %+v", p)
	}
	near := `{"category":"amenity","type":"cafe","name":"Kape Tayo","lat":"14.6520","lon":"121.0480","boundingbox":["14.6519","14.6521","121.0479","121.0481"],"address":{"road":"Elliptical Road","city":"Quezon City"}}`
	p, _ = ParseNominatim([]byte(near), 14.6505, 121.0480)
	if p.Name != "Kape Tayo" || p.DistM < 150 || p.DistM > 185 {
		t.Fatalf("expected the cafe ~170 m away, got %+v", p)
	}
	p, _ = ParseNominatim([]byte(near), 14.6450, 121.0480)
	if p.Name != "" || p.Street != "Elliptical Road" {
		t.Fatalf("an establishment ~780 m away must not name the spot: %+v", p)
	}
	numbered, _ := ParseNominatim([]byte(`{"category":"building","type":"yes","name":"","address":{"building":"12A","road":"Mabini St"}}`), 14.59, 120.98)
	if numbered.Name != "" {
		t.Fatalf("house numbers are not establishments: %+v", numbered)
	}
}

func TestResolverAsksNominatimPOIWhenPhotonHasNoEstablishment(t *testing.T) {
	photon := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_, _ = w.Write([]byte(`{"features":[{"geometry":{"coordinates":[121.0707,14.6753]},"properties":{"name":"Lava Street","osm_key":"highway","osm_value":"residential","type":"street","district":"Teachers Village","city":"Quezon City"}}]}`))
	}))
	defer photon.Close()
	var poiLayer atomic.Bool
	nominatim := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		poiLayer.Store(r.URL.Query().Get("layer") == "poi")
		_, _ = w.Write([]byte(`{"category":"amenity","type":"place_of_worship","name":"Immaculate Concepcion Chapel","lat":"14.67597","lon":"121.07041","address":{"road":"Edades Drive","city":"Quezon City"}}`))
	}))
	defer nominatim.Close()

	svc := NewService(nil, Config{Enabled: true, PhotonURL: photon.URL, NominatimURL: nominatim.URL, UserAgent: "SankaTest/1"})
	got, _ := svc.Resolve(context.Background(), []LatLng{{14.6753, 121.0707}}, 5*time.Second)
	p := got[CellKey(14.6753, 121.0707)]
	if p == nil || p.Name != "Immaculate Concepcion Chapel" || p.DistM == 0 {
		t.Fatalf("expected the chapel from Nominatim's POI layer, got %+v", p)
	}
	if p.Street != "Lava Street" || p.Area != "Teachers Village" {
		t.Fatalf("Photon's address should be kept: %+v", p)
	}
	if !poiLayer.Load() {
		t.Fatalf("Nominatim must be asked for points of interest (layer=poi)")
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
