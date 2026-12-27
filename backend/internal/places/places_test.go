package places

import (
	"context"
	"net/http"
	"net/http/httptest"
	"strings"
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

func TestParseOverpassEnclosingPrefersTheMall(t *testing.T) {
	// Inside SM Aura: a maritime boundary, the mall and the rooftop park on top of it.
	aura := []byte(`{"elements":[
		{"type":"way","tags":{"boundary":"maritime","name":"Baselines of the Philippines"}},
		{"type":"way","tags":{"landuse":"retail","name":"SM Aura","shop":"mall"}},
		{"type":"way","tags":{"leisure":"park","name":"Sky Park","layer":"3"}},
		{"type":"area","tags":{"admin_level":"8","boundary":"administrative","name":"Taguig"}}]}`)
	name, kind, err := ParseOverpassEnclosing(aura)
	if err != nil || name != "SM Aura" || kind != "mall" {
		t.Fatalf("want the mall, got %q %q %v", name, kind, err)
	}
	// The mall beats the building of it the point is in.
	mega := []byte(`{"elements":[{"tags":{"building":"retail","name":"SM Megamall Building A"}},{"tags":{"landuse":"retail","name":"SM Megamall","shop":"mall"}}]}`)
	if name, _, _ := ParseOverpassEnclosing(mega); name != "SM Megamall" {
		t.Fatalf("want SM Megamall, got %q", name)
	}
	// Houses and parking lots are not places; nothing named is fine.
	plain := []byte(`{"elements":[{"tags":{"building":"house","name":"12"}},{"tags":{"amenity":"parking","name":"Lot B"}}]}`)
	if name, _, err := ParseOverpassEnclosing(plain); name != "" || err != nil {
		t.Fatalf("want nothing, got %q %v", name, err)
	}
	if _, _, err := ParseOverpassEnclosing([]byte(`{"remark":"runtime error: Query timed out","elements":[]}`)); err == nil {
		t.Fatalf("a timed-out query must count as a failure")
	}
}

func TestResolverNamesTheMallThePointIsIn(t *testing.T) {
	// The nearby lookup only knows the shops inside the mall; the area lookup (osm_tag filters)
	// knows the mall's outline and the one next door.
	var areasDown atomic.Bool
	photon := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if len(r.URL.Query()["osm_tag"]) > 0 {
			if areasDown.Load() {
				w.WriteHeader(http.StatusBadGateway)
				return
			}
			_, _ = w.Write([]byte(`{"features":[
				{"geometry":{"coordinates":[121.0560,14.5490]},"properties":{"name":"Market! Market!","osm_key":"shop","osm_value":"mall","extent":[121.0544548,14.5517023,121.0581565,14.546937]}},
				{"geometry":{"coordinates":[121.0538,14.5456]},"properties":{"name":"SM Aura","osm_key":"shop","osm_value":"mall","extent":[121.0522193,14.5472742,121.0553965,14.5439107]}},
				{"geometry":{"coordinates":[121.0544,14.5467]},"properties":{"name":"Sky Park","osm_key":"leisure","osm_value":"park","extent":[121.0540,14.5470,121.0550,14.5460]}}]}`))
			return
		}
		_, _ = w.Write([]byte(`{"features":[{"geometry":{"coordinates":[121.05445,14.54659]},"properties":{"name":"Uniqlo","osm_key":"shop","osm_value":"clothes","street":"McKinley Parkway","city":"Taguig"}}]}`))
	}))
	defer photon.Close()

	svc := NewService(nil, Config{Enabled: true, PhotonURL: photon.URL, UserAgent: "SankaTest/1"})
	p, err := svc.provider.Reverse(context.Background(), 14.5466, 121.0545)
	if err != nil || p.Name != "SM Aura" || p.Kind != "mall" || !p.Inside || p.DistM != 0 || p.Partial {
		t.Fatalf("want inside SM Aura (not its rooftop park), got %+v %v", p, err)
	}
	if p.Street != "McKinley Parkway" || p.City != "Taguig" {
		t.Fatalf("the nearby lookup's address should be kept: %+v", p)
	}

	// A configured Overpass knows the exact outlines and is asked first.
	overpass := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if !strings.Contains(r.URL.Query().Get("data"), "is_in(14.546") {
			t.Errorf("unexpected query %q", r.URL.Query().Get("data"))
		}
		_, _ = w.Write([]byte(`{"elements":[{"tags":{"landuse":"retail","name":"SM Aura Premier","shop":"mall"}}]}`))
	}))
	defer overpass.Close()
	svc = NewService(nil, Config{Enabled: true, PhotonURL: photon.URL, OverpassURL: overpass.URL, UserAgent: "SankaTest/1"})
	if p, _ = svc.provider.Reverse(context.Background(), 14.5466, 121.0545); p.Name != "SM Aura Premier" || !p.Inside {
		t.Fatalf("want Overpass's answer, got %+v", p)
	}

	// No one can say what encloses the point: the nearest shop will do for now, asked again soon.
	areasDown.Store(true)
	svc = NewService(nil, Config{Enabled: true, PhotonURL: photon.URL, UserAgent: "SankaTest/1"})
	p, err = svc.provider.Reverse(context.Background(), 14.5466, 121.0545)
	if err != nil || p.Name != "Uniqlo" || p.Inside || !p.Partial {
		t.Fatalf("want Uniqlo for now, to be retried, got %+v %v", p, err)
	}
}

func TestParsePhotonEnclosingHandlesRetailBuildingsLanduseMarginAndNodeMalls(t *testing.T) {
	// Uptown Mall is tagged building=retail with a rooftop leisure=park ("Uptown Mall Sky Park").
	uptown := []byte(`{"features":[
		{"geometry":{"coordinates":[121.0544,14.5563]},"properties":{"name":"Uptown Mall","osm_key":"building","osm_value":"retail","extent":[121.0535,14.5569,121.0552,14.5554]}},
		{"geometry":{"coordinates":[121.0543,14.5565]},"properties":{"name":"Uptown Mall Sky Park","osm_key":"leisure","osm_value":"park","extent":[121.0539,14.5568,121.0547,14.5562]}}]}`)
	if name, kind, _ := ParsePhotonEnclosing(uptown, 14.5566, 121.0542); name != "Uptown Mall" || kind != "mall" {
		t.Fatalf("want Uptown Mall (mall) over its rooftop park, got %q (%s)", name, kind)
	}

	// Courtyard walkway 4 m outside Greenbelt 3's building box, inside Greenbelt's retail landuse:
	// the mall wing within ~20 m margin still wins over the broader landuse.
	greenbelt := []byte(`{"features":[
		{"geometry":{"coordinates":[121.0219,14.5519]},"properties":{"name":"Greenbelt 3","osm_key":"shop","osm_value":"mall","extent":[121.02103,14.55229,121.02284,14.5515323]}},
		{"geometry":{"coordinates":[121.0214,14.5530]},"properties":{"name":"Greenbelt","osm_key":"landuse","osm_value":"retail","extent":[121.0193,14.5540,121.0236,14.5514]}}]}`)
	if name, kind, _ := ParsePhotonEnclosing(greenbelt, 14.5515, 121.0215); name != "Greenbelt 3" || kind != "mall" {
		t.Fatalf("want Greenbelt 3 near its courtyard edge, got %q (%s)", name, kind)
	}

	// Festival Alabang mapped as landuse=retail without a shop=mall polygon.
	festival := []byte(`{"features":[
		{"geometry":{"coordinates":[121.0408,14.4167]},"properties":{"name":"Festival Alabang","osm_key":"landuse","osm_value":"retail","extent":[121.0382,14.4197,121.0434,14.4137]}}]}`)
	if name, kind, _ := ParsePhotonEnclosing(festival, 14.4173, 121.0408); name != "Festival Alabang" || kind != "mall" {
		t.Fatalf("want Festival Alabang (mall), got %q (%s)", name, kind)
	}

	// Mall mapped only as a point node (no extent) within 90 m.
	nodeMall := []byte(`{"features":[
		{"geometry":{"coordinates":[121.0449,14.4207]},"properties":{"name":"Victory Shopping Center","osm_key":"shop","osm_value":"mall"}}]}`)
	if name, kind, _ := ParsePhotonEnclosing(nodeMall, 14.4204, 121.0449); name != "Victory Shopping Center" || kind != "mall" {
		t.Fatalf("want point-node mall within 90 m, got %q (%s)", name, kind)
	}
}

func TestForwardPlaceSearchPhotonAndNominatimFallback(t *testing.T) {
	photonBody := []byte(`{"features":[
		{"geometry":{"coordinates":[121.0305,14.6565]},"properties":{"name":"SM City North EDSA","street":"North Avenue","district":"Bagong Pag-asa","city":"Quezon City","country":"Philippines"}},
		{"geometry":{"coordinates":[121.0305,14.6565]},"properties":{"name":"SM City North EDSA","street":"North Avenue","district":"Bagong Pag-asa","city":"Quezon City","country":"Philippines"}}
	]}`)
	got, err := ParsePhotonSearch(photonBody, 6)
	if err != nil || len(got) != 1 || got[0].Name != "SM City North EDSA" || !strings.Contains(got[0].Subtitle, "Quezon City") {
		t.Fatalf("unexpected photon search parse: %+v %v", got, err)
	}

	nomBody := []byte(`[
		{"lat":"35.6812","lon":"139.7671","name":"Tokyo Station","display_name":"Tokyo Station, Marunouchi, Chiyoda, Tokyo, Japan","address":{"suburb":"Marunouchi","city":"Tokyo","country":"Japan"}}
	]`)
	gotNom, err := ParseNominatimSearch(nomBody, 6)
	if err != nil || len(gotNom) != 1 || gotNom[0].Name != "Tokyo Station" || gotNom[0].Subtitle != "Marunouchi, Tokyo, Japan" {
		t.Fatalf("unexpected nominatim search parse: %+v %v", gotNom, err)
	}

	// End-to-end fallback when Photon returns 502.
	photon := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusBadGateway)
	}))
	defer photon.Close()
	nom := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_, _ = w.Write(nomBody)
	}))
	defer nom.Close()

	svc := NewService(nil, Config{Enabled: true, PhotonURL: photon.URL, NominatimURL: nom.URL, UserAgent: "SankaTest/1"})
	res, err := svc.Search(context.Background(), "Tokyo Station", 35.68, 139.76, true, 5)
	if err != nil || len(res) != 1 || res[0].Name != "Tokyo Station" {
		t.Fatalf("expected Nominatim fallback search result, got %+v %v", res, err)
	}
}
